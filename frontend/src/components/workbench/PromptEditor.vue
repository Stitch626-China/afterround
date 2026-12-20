<script setup lang="ts">
/**
 * 提示词编辑器：system/user 双栏、即时校验、草稿/发布/回滚。
 * 发布只改线上生效版本，不触发任何评测；有未保存修改时由工作台统一拦截。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  discardPromptDraft,
  getPrompt,
  publishPrompt,
  savePromptDraft,
  type PromptDetail,
} from '@/api/prompts'
import PromptDiffView from './PromptDiffView.vue'
import PromptVersionHistory from './PromptVersionHistory.vue'
import {
  hasUnsavedChanges,
  mergeValidation,
  shortTime,
  validatePrompt,
  versionLabel,
  type ValidationMessages,
} from '@/utils/prompt'

const props = defineProps<{ promptKey: string }>()
const emit = defineEmits<{
  'update:dirty': [dirty: boolean]
  changed: []
  'go-eval': [scenes: string[]]
}>()

const detail = ref<PromptDetail | null>(null)
const systemContent = ref('')
const userContent = ref('')
const note = ref('')
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const showDiff = ref(false)
const showHistory = ref(false)
const diffBase = ref<'active' | 'builtIn'>('active')

const dirty = computed(() => hasUnsavedChanges(detail.value, systemContent.value, userContent.value, note.value))
/** 是否要求 user 模板；chat-assistant 等仅 system 模板的提示词不需要。 */
const userRequired = computed(() => detail.value?.userTemplateRequired !== false)
let noticeTimer: number | undefined

/** 操作成功提示自动消失；错误与校验警告保留到问题解除。 */
watch(notice, (value) => {
  window.clearTimeout(noticeTimer)
  if (value) {
    noticeTimer = window.setTimeout(() => {
      notice.value = ''
    }, 4000)
  }
})
onBeforeUnmount(() => window.clearTimeout(noticeTimer))

const localValidation = computed<ValidationMessages>(() => {
  if (!detail.value) {
    return { valid: true, errors: [], warnings: [] }
  }
  const result = validatePrompt(detail.value, systemContent.value, userContent.value)
  const warnings = [...result.warnings]
  if (detail.value.hasDraft) {
    warnings.push('存在未发布草稿；发布后才会生效')
  }
  return { valid: result.valid, errors: result.errors, warnings }
})

const validation = computed(() => mergeValidation(
  localValidation.value,
  {
    valid: true,
    errors: [],
    warnings: detail.value?.validation.warnings ?? [],
  },
))

const baseContent = computed(() => (diffBase.value === 'builtIn'
  ? detail.value?.builtIn
  : detail.value?.active))

const suggestions = computed(() => detail.value?.suggestedEvalScenes ?? [])
const staleScenes = computed(() => suggestions.value.filter((item) => item.currentBaselineId != null))
const noBaselineScenes = computed(() => suggestions.value.filter((item) => item.currentBaselineId == null))
const impactReasons = computed(() => [...new Set(suggestions.value.flatMap((item) => item.reasons))].join('；'))
const impactTargets = computed(() => suggestions.value.map((item) => item.scene))

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  notice.value = ''
  try {
    apply(await getPrompt(props.promptKey))
  } catch (ex) {
    detail.value = null
    error.value = ex instanceof Error ? ex.message : '提示词加载失败'
  } finally {
    loading.value = false
  }
}

function apply(data: PromptDetail): void {
  detail.value = data
  const base = data.draft ?? data.active
  systemContent.value = base.systemContent
  userContent.value = base.userContent
  note.value = data.draft?.note ?? ''
  showDiff.value = false
  showHistory.value = false
  emit('update:dirty', false)
}

/** 保存草稿：允许保存无效草稿，但空模板直接拦截。 */
async function saveDraft(): Promise<boolean> {
  if (!detail.value) {
    return false
  }
  if (!systemContent.value.trim() || (userRequired.value && !userContent.value.trim())) {
    error.value = userRequired.value ? 'system / user 模板不能为空' : 'system 模板不能为空'
    return false
  }
  busy.value = true
  error.value = ''
  try {
    const data = await savePromptDraft(props.promptKey, {
      systemContent: systemContent.value,
      userContent: userRequired.value ? userContent.value : '',
      note: note.value || null,
    })
    apply(data)
    notice.value = '草稿已保存，尚未生效'
    emit('changed')
    return true
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '草稿保存失败'
    return false
  } finally {
    busy.value = false
  }
}

/** 发布：先保存未落库修改，再发布；不自动跑评测。 */
async function publish(): Promise<void> {
  if (!detail.value) {
    return
  }
  if (!localValidation.value.valid) {
    error.value = '仍有校验错误，修正后才能发布'
    return
  }
  busy.value = true
  error.value = ''
  try {
    let current = detail.value
    if (dirty.value) {
      current = await savePromptDraft(props.promptKey, {
        systemContent: systemContent.value,
        userContent: userRequired.value ? userContent.value : '',
        note: note.value || null,
      })
    }
    if (!current.hasDraft) {
      error.value = '没有可发布的草稿'
      return
    }
    const data = await publishPrompt(props.promptKey, { note: note.value || null })
    apply(data)
    notice.value = '发布成功，线上已生效；不会自动跑评测'
    emit('changed')
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '发布失败'
  } finally {
    busy.value = false
  }
}

/** 丢弃草稿：有服务端草稿时删除；仅本地修改时恢复为当前生效内容。 */
async function discard(): Promise<void> {
  if (!detail.value) {
    return
  }
  if (!window.confirm(detail.value.hasDraft ? '丢弃未发布的草稿？' : '放弃当前修改？')) {
    return
  }
  if (!detail.value.hasDraft) {
    apply(detail.value)
    notice.value = '已恢复到当前生效版本'
    return
  }
  busy.value = true
  error.value = ''
  try {
    await discardPromptDraft(props.promptKey)
    await load()
    notice.value = '草稿已丢弃，线上版本未变'
    emit('changed')
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '草稿丢弃失败'
  } finally {
    busy.value = false
  }
}

/** 把内置默认填入编辑器；保存并发布后才生效。 */
function restoreBuiltin(): void {
  if (!detail.value) {
    return
  }
  if (dirty.value && !window.confirm('用内置默认覆盖当前编辑内容？')) {
    return
  }
  systemContent.value = detail.value.builtIn.systemContent
  userContent.value = detail.value.builtIn.userContent
  note.value = '恢复内置默认'
  notice.value = '已填入编辑器；保存并发布后才会生效'
}

function toggleHistory(): void {
  if (!showHistory.value && dirty.value && !window.confirm('有未保存修改，打开版本历史会丢失；继续？')) {
    return
  }
  showHistory.value = !showHistory.value
  if (showHistory.value) {
    showDiff.value = false
  }
}

/** 模板里不能直接写双大括号字面量，交给函数拼接。 */
function placeholderLabel(name: string): string {
  return `{{${name}}}`
}

/** 对比展示：仅 system 模板时不拼接空的 user 段。 */
function joinedContent(system: string, user: string): string {
  return userRequired.value ? `${system}\n---\n${user}` : system
}

async function onHistoryChanged(): Promise<void> {
  await load()
  notice.value = '已切换生效版本，下一次调用立即使用新内容'
  emit('changed')
}

watch(() => props.promptKey, load)
watch(dirty, (value) => emit('update:dirty', value), { immediate: true })
onMounted(load)

defineExpose({ saveDraft })
</script>

<template>
  <section class="editor">
    <div v-if="error" class="banner danger">{{ error }}</div>
    <div v-if="notice" class="banner success">{{ notice }}</div>

    <div v-if="loading" class="skeleton">
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </div>

    <template v-else-if="detail">
      <header class="head">
        <div class="head-main">
          <h2>{{ detail.name }}</h2>
          <p class="meta">{{ detail.key }} · {{ detail.category }} · {{ detail.description }}</p>
        </div>
        <div class="badges">
          <span class="tag primary">{{ versionLabel(detail.activeVersion, detail.builtinVersion) }}</span>
          <span v-if="detail.hasDraft" class="tag warning">草稿未发布</span>
          <span v-if="dirty" class="tag">未保存</span>
          <span v-if="staleScenes.length" class="tag warning" :title="impactReasons">基线已过期</span>
          <span v-else-if="noBaselineScenes.length" class="tag" :title="impactReasons">尚无基线</span>
        </div>
      </header>

      <div class="facts">
        <span>输出 {{ detail.outputMode }}</span>
        <span>模型 {{ detail.modelScope }}{{ detail.scene ? ` · ${detail.scene}` : '' }}</span>
        <span v-if="detail.evalScene">评测场景 {{ detail.evalScene }}</span>
        <span v-else>无评测语料</span>
        <span>更新 {{ shortTime(detail.updatedAt) }}</span>
      </div>

      <p v-if="suggestions.length" class="impact" :class="{ stale: staleScenes.length }">
        <span class="impact-text">{{ impactReasons }}。</span>
        <button type="button" class="link" @click="emit('go-eval', impactTargets)">去评测</button>
      </p>

      <div class="spec">
        <p class="functions">
          <span class="spec-label">影响功能</span>
          <span v-for="name in detail.affectedFunctions" :key="name" class="tag">{{ name }}</span>
        </p>
        <p class="placeholders">
          <span class="spec-label">占位符</span>
          <code v-for="name in detail.placeholders" :key="name">{{ placeholderLabel(name) }}</code>
          <span v-if="!detail.placeholders.length" class="meta">无</span>
        </p>
        <p v-if="detail.requiredFields.length" class="placeholders">
          <span class="spec-label">发布必须保留的 JSON 字段</span>
          <code v-for="field in detail.requiredFields" :key="field">{{ field }}</code>
        </p>
      </div>

      <div v-if="detail.active.source === 'DB'" class="banner warning">
        <span>当前使用 DB 覆盖版本；内置默认 {{ detail.builtinVersion }} 可随时恢复。</span>
        <button type="button" class="link" @click="restoreBuiltin">恢复内置默认</button>
      </div>

      <div v-if="validation.errors.length" class="banner danger">
        <span>{{ validation.errors.join('；') }}</span>
      </div>
      <div v-if="validation.warnings.length" class="banner warning">
        <span>{{ validation.warnings.join('；') }}</span>
      </div>

      <p v-if="!userRequired" class="meta system-only-hint">该提示词仅使用 system 模板（对话历史由消息列表提供），user 模板固定为空。</p>
      <div class="grid" :class="{ single: !userRequired }">
        <label class="field">
          <span class="field-label">system</span>
          <textarea
            v-model="systemContent"
            class="textarea code-area"
            aria-label="system 模板"
            rows="14"
            spellcheck="false"
          />
        </label>
        <label v-if="userRequired" class="field">
          <span class="field-label">user</span>
          <textarea
            v-model="userContent"
            class="textarea code-area"
            aria-label="user 模板"
            rows="14"
            spellcheck="false"
          />
        </label>
      </div>

      <label class="field note-field">
        <span class="field-label">版本备注（可选）</span>
        <input
          v-model="note"
          class="input"
          aria-label="版本备注"
          maxlength="200"
          placeholder="例如：补强引用原文约束"
        />
      </label>

      <div class="actions">
        <div class="action-main">
          <button type="button" class="btn primary" :disabled="busy || !validation.valid" @click="publish">
            发布
          </button>
          <button type="button" class="btn ghost" :disabled="busy" @click="saveDraft">保存草稿</button>
          <button
            v-if="detail.hasDraft || dirty"
            type="button"
            class="btn quiet"
            :disabled="busy"
            @click="discard"
          >
            丢弃草稿
          </button>
        </div>
        <div class="action-tools">
          <button type="button" class="btn quiet" :disabled="busy" @click="restoreBuiltin">恢复内置默认</button>
          <button type="button" class="btn quiet" :disabled="busy" @click="showDiff = !showDiff">
            {{ showDiff ? '收起对比' : '与当前生效对比' }}
          </button>
          <button type="button" class="btn quiet" :disabled="busy" @click="toggleHistory">
            {{ showHistory ? '收起版本历史' : '版本历史' }}
          </button>
        </div>
      </div>
      <p class="meta action-hint">发布会立即生效，但不会自动跑评测。</p>

      <div v-if="showDiff && baseContent" class="panel">
        <div class="panel-head">
          <span>对比基线</span>
          <select v-model="diffBase" class="select compact-select" aria-label="对比基线">
            <option value="active">当前生效版本</option>
            <option value="builtIn">代码内置默认</option>
          </select>
        </div>
        <PromptDiffView
          :left-title="diffBase === 'builtIn' ? `内置 ${detail.builtinVersion}` : versionLabel(detail.activeVersion, detail.builtinVersion)"
          right-title="编辑中"
          :left="joinedContent(baseContent.systemContent, baseContent.userContent)"
          :right="joinedContent(systemContent, userContent)"
        />
      </div>

      <PromptVersionHistory
        v-if="showHistory"
        :prompt-key="detail.key"
        @changed="onHistoryChanged"
        @close="showHistory = false"
      />
    </template>
  </section>
</template>

<style scoped>
.editor {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
  padding: 22px 26px 24px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.head-main {
  min-width: 0;
}

.head h2 {
  margin: 0 0 4px;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 22px;
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: -0.01em;
}

.head .meta {
  line-height: 1.6;
}

.badges {
  display: flex;
  flex: 0 0 auto;
  flex-wrap: wrap;
  gap: 6px;
  justify-content: flex-end;
  max-width: 360px;
  padding-top: 5px;
}

.facts {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 18px;
  padding: 10px 0;
  border-top: 1px solid var(--border);
  border-bottom: 1px solid var(--border);
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.impact {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  margin: 0;
  padding: 10px 14px;
  border-left: 2px solid var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface-muted);
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.impact.stale {
  border-left-color: var(--warning);
  background: var(--warning-soft);
  color: var(--warning);
}

.impact.stale .link {
  color: var(--warning);
}

.spec {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.functions,
.placeholders {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  margin: 0;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.7;
}

.spec-label {
  color: var(--text-3);
}

.functions .tag {
  margin-right: 0;
}

code {
  padding: 1px 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius-tag);
  background: var(--surface-muted);
  color: var(--text-2);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  line-height: 1.5;
}

.grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

.grid.single {
  grid-template-columns: minmax(0, 1fr);
}

.system-only-hint {
  margin: -6px 0 0;
}

.code-area {
  min-height: 300px;
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  line-height: 1.7;
}

.note-field {
  max-width: 560px;
}

.actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  padding-top: 2px;
}

.action-main,
.action-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.action-tools {
  gap: 2px;
}

.action-tools .btn.quiet:hover:not(:disabled) {
  background: var(--surface-muted);
  color: var(--text);
}

.action-hint {
  margin: -6px 0 0;
}

.panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-top: 16px;
  border-top: 1px solid var(--border);
}

.panel-head {
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.compact-select {
  width: auto;
  height: 32px;
  padding: 0 10px;
}
</style>
