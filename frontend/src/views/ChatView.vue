<script setup lang="ts">
/**
 * 模型对话：会话列表、输入框内模型选择（按提供商分组，选中即切换）、SSE 流式回答。
 * 切换守卫以服务端为准：PROCESSING / LOCKED 时选择器禁用，409 时展示原因。
 * 由应用外壳 KeepAlive 缓存：切到其他页面再回来，生成中的回答继续接收。
 */
import { computed, nextTick, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'

defineOptions({ name: 'ChatView' })
import {
  createChatSession,
  getChatSession,
  listChatMessages,
  listChatSessions,
  streamChatMessage,
  switchChatModel,
  type ChatMessage,
  type ChatSession,
} from '@/api/chat'
import { listProviders, type LlmModel, type LlmProvider } from '@/api/llm'
import EmptyState from '@/components/EmptyState.vue'
import { openSettings } from '@/composables/useSettings'

interface ModelGroup {
  providerKey: string
  providerLabel: string
  models: LlmModel[]
}

const sessions = ref<ChatSession[]>([])
const session = ref<ChatSession | null>(null)
const messages = ref<ChatMessage[]>([])
const providers = ref<LlmProvider[]>([])
const total = ref(0)
const page = ref(1)
const size = 20

const input = ref('')
const draft = ref('')
const streaming = ref(false)
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const messageBox = ref<HTMLElement | null>(null)
const modelPicker = ref<HTMLElement | null>(null)
const modelMenuOpen = ref(false)
const modelQuery = ref('')
const searchInput = ref<HTMLInputElement | null>(null)
let controller: AbortController | null = null
/** 会话世代：切换会话 / 翻页 / 离页后让旧请求的迟到响应失效。 */
let epoch = 0
/** 列表请求序号：避免较慢的旧列表响应覆盖新列表。 */
let listSeq = 0

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
const enabledGroups = computed<ModelGroup[]>(() => providers.value
  .filter((provider) => provider.enabled !== false)
  .map((provider) => ({
    providerKey: provider.providerKey,
    providerLabel: provider.label || provider.providerKey,
    models: (provider.models ?? []).filter((model) => model.enabled !== false),
  }))
  .filter((group) => group.models.length > 0))
const filteredGroups = computed<ModelGroup[]>(() => {
  const keyword = modelQuery.value.trim().toLowerCase()
  if (!keyword) {
    return enabledGroups.value
  }
  return enabledGroups.value
    .map((group) => {
      const providerHit = group.providerLabel.toLowerCase().includes(keyword)
        || group.providerKey.toLowerCase().includes(keyword)
      const models = providerHit
        ? group.models
        : group.models.filter((model) => (model.label || '').toLowerCase().includes(keyword)
          || model.modelName.toLowerCase().includes(keyword))
      return { ...group, models }
    })
    .filter((group) => group.models.length > 0)
})
const editable = computed(() => !!session.value && session.value.status === 'IDLE'
  && !streaming.value && !busy.value)
const canSend = computed(() =>
  editable.value && input.value.trim().length > 0,
)
const currentModelLabel = computed(() => {
  const current = session.value
  if (!current?.currentModel) {
    return '选择模型'
  }
  return modelLabelOf(current.currentProviderKey, current.currentModel)
})
const currentModelTitle = computed(() => {
  const current = session.value
  if (!current?.currentModel) {
    return '选择模型'
  }
  return `${providerLabelOf(current.currentProviderKey)} · ${current.currentModel}`
})

const STATUS_TEXT: Record<string, string> = {
  IDLE: '空闲',
  PROCESSING: '生成中',
  LOCKED: '已锁定',
}
const STATUS_TONE: Record<string, string> = {
  IDLE: 'success',
  PROCESSING: 'primary',
  LOCKED: 'muted',
}

function fail(ex: unknown): void {
  error.value = ex instanceof Error ? ex.message : '操作失败'
}

function providerLabelOf(providerKey: string | null | undefined): string {
  if (!providerKey) {
    return '未选择'
  }
  return providers.value.find((item) => item.providerKey === providerKey)?.label || providerKey
}

function modelLabelOf(providerKey: string | null | undefined, modelName: string | null | undefined): string {
  if (!modelName) {
    return '选择模型'
  }
  const provider = providers.value.find((item) => item.providerKey === providerKey)
  const model = provider?.models?.find((item) => item.modelName === modelName)
  return model?.label || modelName
}

function isCurrentModel(providerKey: string, model: LlmModel): boolean {
  return session.value?.currentProviderKey === providerKey
    && session.value?.currentModel === model.modelName
}

function closeModelMenu(): void {
  modelMenuOpen.value = false
  modelQuery.value = ''
}

async function toggleModelMenu(): Promise<void> {
  if (!editable.value) {
    return
  }
  if (modelMenuOpen.value) {
    closeModelMenu()
    return
  }
  modelMenuOpen.value = true
  modelQuery.value = ''
  await nextTick()
  searchInput.value?.focus()
}

/** 选中模型即连同所属提供商一起切换；执行中由 editable 禁用。 */
async function chooseModel(providerKey: string, modelName: string): Promise<void> {
  closeModelMenu()
  if (!session.value || !editable.value) {
    return
  }
  if (session.value.currentProviderKey === providerKey && session.value.currentModel === modelName) {
    return
  }
  const current = epoch
  const id = session.value.id
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const updated = await switchChatModel(id, { providerKey, model: modelName })
    if (current !== epoch || session.value?.id !== id) {
      return
    }
    session.value = updated
    notice.value = `已切换到 ${providerLabelOf(providerKey)} · ${modelLabelOf(providerKey, modelName)}`
  } catch (ex) {
    if (current === epoch) {
      fail(ex)
    }
  } finally {
    busy.value = false
  }
}

function manageModels(): void {
  closeModelMenu()
  openSettings('model')
}

function onDocumentPointerDown(event: MouseEvent): void {
  if (!modelMenuOpen.value) {
    return
  }
  if (modelPicker.value && !modelPicker.value.contains(event.target as Node)) {
    closeModelMenu()
  }
}

async function loadSessions(preferredId?: number): Promise<void> {
  const seq = ++listSeq
  try {
    const result = await listChatSessions(page.value, size)
    if (seq !== listSeq) {
      return
    }
    sessions.value = result.items
    total.value = result.total
    error.value = ''
    const target = preferredId ?? session.value?.id ?? result.items[0]?.id
    if (target && result.items.some((item) => item.id === target)) {
      await selectSession(target)
    } else if (!result.items.length) {
      session.value = null
      messages.value = []
    }
  } catch (ex) {
    if (seq === listSeq) {
      fail(ex)
    }
  } finally {
    if (seq === listSeq) {
      loading.value = false
    }
  }
}

/** 仅刷新左侧列表，不改变当前选中会话（流式结束收尾用，避免切回旧会话）。 */
async function refreshSessionList(): Promise<void> {
  const current = epoch
  try {
    const result = await listChatSessions(page.value, size)
    if (current !== epoch) {
      return
    }
    sessions.value = result.items
    total.value = result.total
  } catch (ex) {
    if (current === epoch) {
      fail(ex)
    }
  }
}

function cancelStream(): void {
  controller?.abort()
  controller = null
  streaming.value = false
  draft.value = ''
}

async function selectSession(id: number): Promise<void> {
  const current = ++epoch
  cancelStream()
  closeModelMenu()
  try {
    const [detail, history] = await Promise.all([getChatSession(id), listChatMessages(id)])
    if (current !== epoch) {
      return
    }
    session.value = detail
    messages.value = history
    error.value = ''
    await scrollToBottom()
  } catch (ex) {
    if (current === epoch) {
      fail(ex)
    }
  }
}

async function refreshActive(id?: number): Promise<void> {
  const target = id ?? session.value?.id
  if (!target) {
    return
  }
  const current = epoch
  try {
    const [detail, history] = await Promise.all([
      getChatSession(target),
      listChatMessages(target),
    ])
    if (current !== epoch || session.value?.id !== target) {
      return
    }
    session.value = detail
    messages.value = history
  } catch (ex) {
    if (current === epoch) {
      fail(ex)
    }
  }
}

async function createSession(): Promise<void> {
  epoch += 1
  cancelStream()
  closeModelMenu()
  busy.value = true
  error.value = ''
  try {
    const created = await createChatSession({})
    page.value = 1
    await loadSessions(created.id)
    notice.value = '已新建会话'
  } catch (ex) {
    fail(ex)
  } finally {
    busy.value = false
  }
}

async function send(): Promise<void> {
  if (!session.value || !canSend.value) {
    return
  }
  const content = input.value.trim()
  const id = session.value.id
  const sendEpoch = epoch
  input.value = ''
  draft.value = ''
  streaming.value = true
  session.value.status = 'PROCESSING'
  error.value = ''
  messages.value.push({
    id: -Date.now(),
    role: 'USER',
    content,
    createdAt: new Date().toISOString(),
  })
  void scrollToBottom()
  controller = new AbortController()
  const signal = controller.signal

  try {
    await streamChatMessage(id, content, (event) => {
      // 慢流期间切换会话时丢弃旧会话的增量，避免串写到当前会话
      if (session.value?.id !== id) {
        return
      }
      if (event.type === 'delta') {
        draft.value += event.content ?? ''
        void scrollToBottom()
      } else if (event.type === 'done') {
        messages.value.push({
          id: event.messageId ?? -Date.now(),
          role: 'ASSISTANT',
          content: draft.value,
          llmProvider: event.providerKey ?? null,
          llmModel: event.model ?? null,
          createdAt: new Date().toISOString(),
        })
        draft.value = ''
      } else if (event.type === 'error') {
        error.value = event.message ?? '生成失败'
      }
    }, signal)
  } catch (ex) {
    if (!signal.aborted) {
      fail(ex)
    }
  } finally {
    controller = null
    streaming.value = false
    draft.value = ''
    // 只有仍停留在本次发送的会话与世代时才回读，避免旧流把新会话顶掉
    if (session.value?.id === id && epoch === sendEpoch) {
      const failure = error.value
      await refreshActive(id)
      if (epoch === sendEpoch) {
        await refreshSessionList()
        // 回读可能覆盖本次流式错误（如 409），这里恢复它
        if (failure && session.value?.id === id) {
          error.value = failure
        }
      }
    }
  }
}

async function scrollToBottom(): Promise<void> {
  await nextTick()
  if (messageBox.value) {
    messageBox.value.scrollTop = messageBox.value.scrollHeight
  }
}

async function go(delta: number): Promise<void> {
  const next = page.value + delta
  if (next < 1 || next > pages.value) {
    return
  }
  cancelStream()
  closeModelMenu()
  epoch += 1
  listSeq += 1
  page.value = next
  session.value = null
  messages.value = []
  loading.value = true
  await loadSessions()
}

watch([() => messages.value.length, draft], () => void scrollToBottom())

onMounted(async () => {
  document.addEventListener('mousedown', onDocumentPointerDown)
  try {
    providers.value = await listProviders()
  } catch (ex) {
    fail(ex)
  }
  await loadSessions()
})

onDeactivated(closeModelMenu)

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocumentPointerDown)
  cancelStream()
})
</script>

<template>
  <div class="chat">
    <!-- 会话列表 -->
    <aside class="sessions">
      <header class="sessions-head">
        <span>会话</span>
        <button type="button" class="btn ghost" :disabled="busy" @click="createSession">新建</button>
      </header>

      <p v-if="loading" class="muted small">加载中…</p>
      <p v-else-if="!sessions.length" class="muted small">还没有会话，点击「新建」开始。</p>

      <ul class="session-list">
        <li v-for="item in sessions" :key="item.id">
          <button
            type="button"
            class="session-item"
            :class="{ active: item.id === session?.id }"
            @click="selectSession(item.id)"
          >
            <span class="session-title">{{ item.title || `会话 ${item.id}` }}</span>
            <span class="session-meta">{{ item.currentModel || '未绑定模型' }}</span>
          </button>
        </li>
      </ul>

      <footer v-if="total > size" class="pager">
        <button type="button" class="btn ghost" :disabled="page <= 1" @click="go(-1)">上一页</button>
        <span>{{ page }} / {{ pages }}</span>
        <button type="button" class="btn ghost" :disabled="page >= pages" @click="go(1)">下一页</button>
      </footer>
    </aside>

    <!-- 对话主区 -->
    <section class="main">
      <template v-if="session">
        <header class="chat-head">
          <div class="chat-title">
            <strong>{{ session.title || `会话 ${session.id}` }}</strong>
            <span class="status" :class="STATUS_TONE[session.status]">
              {{ STATUS_TEXT[session.status] ?? session.status }}
            </span>
          </div>
        </header>

        <p v-if="error" class="banner danger">{{ error }}</p>
        <p v-else-if="notice" class="banner success">{{ notice }}</p>
        <p v-if="!providers.length" class="banner warning">
          还没有配置模型服务商，请先在左下角「设置 → 模型服务」中新增并设置全局默认。
        </p>

        <div ref="messageBox" class="messages">
          <p v-if="!messages.length && !streaming" class="muted">发一条消息开始对话。</p>
          <article v-for="message in messages" :key="message.id" class="message" :class="message.role.toLowerCase()">
            <p class="content">{{ message.content }}</p>
            <p v-if="message.llmModel" class="meta">{{ message.llmProvider }} · {{ message.llmModel }}</p>
          </article>
          <article v-if="streaming" class="message assistant">
            <p class="content">{{ draft || '…' }}</p>
            <p class="meta">生成中</p>
          </article>
        </div>

        <form class="composer" @submit.prevent="send">
          <textarea
            v-model="input"
            rows="2"
            :disabled="!editable"
            placeholder="输入问题，Enter 发送，Shift + Enter 换行"
            @keydown.enter.exact.prevent="send"
          />
          <div class="composer-bar">
            <div ref="modelPicker" class="model-picker">
              <button
                type="button"
                class="model-trigger"
                :disabled="!editable"
                :title="editable ? currentModelTitle : '生成中不可切换模型'"
                aria-label="选择模型"
                aria-haspopup="listbox"
                :aria-expanded="modelMenuOpen"
                @click="toggleModelMenu"
              >
                <svg
                  viewBox="0 0 24 24"
                  width="14"
                  height="14"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="1.6"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                  aria-hidden="true"
                >
                  <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
                </svg>
                <span class="model-trigger-label">{{ currentModelLabel }}</span>
                <svg
                  class="chevron"
                  viewBox="0 0 24 24"
                  width="13"
                  height="13"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                  aria-hidden="true"
                >
                  <path d="M6 9l6 6 6-6" />
                </svg>
              </button>

              <div v-if="modelMenuOpen" class="model-menu" role="menu" aria-label="模型列表">
                <div class="model-search">
                  <svg
                    viewBox="0 0 24 24"
                    width="14"
                    height="14"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.6"
                    stroke-linecap="round"
                    stroke-linejoin="round"
                    aria-hidden="true"
                  >
                    <circle cx="11" cy="11" r="7" />
                    <path d="M21 21l-4.3-4.3" />
                  </svg>
                  <input
                    ref="searchInput"
                    v-model="modelQuery"
                    type="search"
                    placeholder="搜索模型"
                    aria-label="搜索模型"
                    @keydown.esc.stop="closeModelMenu"
                  />
                </div>
                <div class="model-groups">
                  <p v-if="!filteredGroups.length" class="model-empty">
                    {{ modelQuery.trim() ? '没有匹配的模型' : '还没有可用模型，请先在设置中添加' }}
                  </p>
                  <section v-for="group in filteredGroups" :key="group.providerKey" class="model-group">
                    <p class="model-group-label">
                      {{ group.providerLabel }}
                      <code v-if="group.providerLabel !== group.providerKey">{{ group.providerKey }}</code>
                    </p>
                    <button
                      v-for="model in group.models"
                      :key="model.modelName"
                      type="button"
                      class="model-option"
                      :class="{ current: isCurrentModel(group.providerKey, model) }"
                      role="menuitem"
                      :disabled="busy"
                      :aria-label="`${model.label || model.modelName}（${group.providerLabel}）`"
                      @click="chooseModel(group.providerKey, model.modelName)"
                    >
                      <span class="model-option-name">{{ model.label || model.modelName }}</span>
                      <code v-if="model.label && model.label !== model.modelName">{{ model.modelName }}</code>
                      <svg
                        v-if="isCurrentModel(group.providerKey, model)"
                        class="check"
                        viewBox="0 0 24 24"
                        width="14"
                        height="14"
                        fill="none"
                        stroke="currentColor"
                        stroke-width="2"
                        stroke-linecap="round"
                        stroke-linejoin="round"
                        aria-hidden="true"
                      >
                        <path d="M20 6L9 17l-5-5" />
                      </svg>
                    </button>
                  </section>
                </div>
                <button type="button" class="model-manage" @click="manageModels">
                  <svg
                    viewBox="0 0 24 24"
                    width="14"
                    height="14"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.6"
                    stroke-linecap="round"
                    stroke-linejoin="round"
                    aria-hidden="true"
                  >
                    <path d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6" />
                  </svg>
                  管理模型
                </button>
              </div>
            </div>

            <button type="submit" class="send-btn" :disabled="!canSend" aria-label="发送">
              <svg
                viewBox="0 0 24 24"
                width="16"
                height="16"
                fill="none"
                stroke="currentColor"
                stroke-width="1.8"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path d="M12 19V5M5 12l7-7 7 7" />
              </svg>
            </button>
          </div>
        </form>
      </template>

      <EmptyState
        v-else
        title="还没有选中会话"
        hint="新建或选择一个会话并选择模型，即可开始对话。"
        action-label="新建会话"
        @action="createSession"
      />
    </section>
  </div>
</template>

<style scoped>
.chat {
  display: grid;
  grid-template-columns: 240px 1fr;
  gap: var(--space-4);
  height: calc(100vh - 48px - var(--space-6));
  min-height: 460px;
}

/* 会话列表 */
.sessions {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: var(--space-3);
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  overflow: hidden;
}

.sessions-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  color: var(--text-2);
}

.session-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
  overflow-y: auto;
  flex: 1;
}

.session-item {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--space-2) var(--space-3);
  border: none;
  border-radius: var(--radius-btn);
  background: none;
  text-align: left;
}

.session-item:hover {
  background: var(--surface-muted);
}

.session-item.active {
  background: var(--primary-soft);
}

.session-title {
  font-size: 13px;
  color: var(--text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-meta {
  font-size: 11.5px;
  color: var(--text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: var(--fs-xs);
  color: var(--text-3);
}

/* 主区 */
.main {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  min-width: 0;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  padding: var(--space-4);
  overflow: hidden;
}

.chat-head {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding-bottom: var(--space-3);
  border-bottom: 1px solid var(--border);
}

.chat-title {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  font-size: 14px;
}

.composer:focus-within {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px var(--primary-soft);
}

.messages {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: var(--space-1);
}

.message {
  max-width: 76%;
  padding: var(--space-3);
  border-radius: var(--radius-card);
  background: var(--surface-muted);
}

.message.user {
  align-self: flex-end;
  background: var(--primary-soft);
  border-color: transparent;
}

.message .content {
  margin: 0;
  font-size: 13px;
  color: var(--text);
  white-space: pre-wrap;
  word-break: break-word;
}

.message .meta {
  margin: var(--space-1) 0 0;
  font-size: 11px;
  color: var(--text-3);
}

.composer {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding: var(--space-3);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-card);
  background: var(--surface);
  transition: border-color var(--dur-1) var(--ease), box-shadow var(--dur-1) var(--ease);
}

.composer textarea {
  width: 100%;
  min-height: 48px;
  resize: none;
  padding: 0;
  border: none;
  background: transparent;
  color: var(--text);
  font-family: var(--font-sans);
  font-size: 13.5px;
  line-height: 1.6;
}

.composer textarea:focus-visible {
  outline: none;
}

.composer textarea:disabled {
  cursor: not-allowed;
}

.composer-bar {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
}

.model-picker {
  position: relative;
}

.model-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  max-width: 260px;
  padding: 0 10px;
  border: 1px solid transparent;
  border-radius: var(--radius-btn);
  background: var(--surface-muted);
  color: var(--text-2);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
  transition: background var(--dur-1) var(--ease), color var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease);
}

.model-trigger:hover:not(:disabled) {
  border-color: var(--border);
  color: var(--text);
}

.model-trigger:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.model-trigger .chevron {
  flex: 0 0 auto;
  color: var(--text-3);
}

.model-trigger-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.model-menu {
  position: absolute;
  right: 0;
  bottom: calc(100% + 8px);
  z-index: 20;
  width: 320px;
  max-width: calc(100vw - 48px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background: var(--surface);
  box-shadow: var(--shadow-float);
}

.model-search {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--border);
  color: var(--text-3);
}

.model-search input {
  flex: 1;
  min-width: 0;
  height: 26px;
  padding: 0;
  border: none;
  background: transparent;
  color: var(--text);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
}

.model-search input:focus-visible {
  outline: none;
}

.model-groups {
  max-height: 260px;
  overflow-y: auto;
  padding: 6px;
}

.model-empty {
  margin: 0;
  padding: 12px 8px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  text-align: center;
}

.model-group + .model-group {
  margin-top: 6px;
  padding-top: 6px;
  border-top: 1px solid var(--border);
}

.model-group-label {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  padding: 4px 8px;
  color: var(--text-3);
  font-size: var(--fs-xs);
  font-weight: 500;
}

.model-group-label code {
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--text-3);
}

.model-option {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px;
  border: none;
  border-radius: var(--radius-btn);
  background: none;
  color: var(--text);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
  text-align: left;
  transition: background var(--dur-1) var(--ease);
}

.model-option:hover:not(:disabled) {
  background: var(--surface-muted);
}

.model-option.current {
  background: var(--primary-soft);
  color: var(--primary);
  font-weight: 500;
}

.model-option:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.model-option-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.model-option code {
  flex: 0 0 auto;
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--text-3);
}

.model-option .check {
  flex: 0 0 auto;
  margin-left: auto;
  color: var(--primary);
}

.model-manage {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border: none;
  border-top: 1px solid var(--border);
  background: var(--surface);
  color: var(--text-2);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
  text-align: left;
}

.model-manage:hover {
  background: var(--surface-muted);
  color: var(--text);
}

.send-btn {
  display: inline-grid;
  place-items: center;
  width: 32px;
  height: 32px;
  flex: 0 0 32px;
  padding: 0;
  border: none;
  border-radius: 10px;
  background: var(--primary-solid);
  color: var(--on-primary);
  transition: background var(--dur-1) var(--ease), opacity var(--dur-1) var(--ease);
}

.send-btn:hover:not(:disabled) {
  background: var(--primary-solid-hover);
}

.send-btn:disabled {
  background: var(--border);
  color: var(--text-3);
  opacity: 0.8;
  cursor: not-allowed;
}

.muted {
  margin: 0;
  color: var(--text-3);
  font-size: 12.5px;
}

.small {
  font-size: 11.5px;
}

@media (max-width: 860px) {
  .chat {
    grid-template-columns: 1fr;
    height: auto;
  }

  .sessions {
    max-height: 220px;
  }

  .main {
    min-height: 520px;
  }
}
</style>
