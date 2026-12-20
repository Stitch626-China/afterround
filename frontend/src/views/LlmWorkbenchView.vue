<script setup lang="ts">
/**
 * LLM 工作台（1.33.0）：模型与绑定 / 提示词 / 评测与基线；调用统计已迁回设置抽屉。
 * 提示词发布只改线上生效版本，不自动跑评测；有未保存修改时统一拦截。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { listPrompts, type PromptSummary } from '@/api/prompts'
import EvalPanel from '@/components/workbench/EvalPanel.vue'
import ModelBindingPanel from '@/components/workbench/ModelBindingPanel.vue'
import PromptEditor from '@/components/workbench/PromptEditor.vue'
import PromptList from '@/components/workbench/PromptList.vue'
import SegmentedTabs from '@/components/SegmentedTabs.vue'

type Tab = 'models' | 'prompts' | 'eval'

const tabs: { key: Tab; label: string }[] = [
  { key: 'models', label: '模型与绑定' },
  { key: 'prompts', label: '提示词' },
  { key: 'eval', label: '评测与基线' },
]

const route = useRoute()
const router = useRouter()
const tab = ref<Tab>('models')
const evalFocus = ref<string[]>([])
const prompts = ref<PromptSummary[]>([])
const selectedKey = ref('')
const loading = ref(true)
const error = ref('')
const dirty = ref(false)
const editorRef = ref<{ saveDraft: () => Promise<boolean> } | null>(null)

const guardOpen = ref(false)
const pendingAction = ref<(() => void) | null>(null)
let bypassGuard = false

/** 命令面板提示词跳转（?prompt=key）：只接受列表里存在的 key。 */
function requestedPrompt(): string {
  const raw = route.query.prompt
  return typeof raw === 'string' ? raw : ''
}

function applyPromptQuery(): void {
  const key = requestedPrompt()
  if (!key || loading.value || !prompts.value.some((item) => item.key === key)) {
    return
  }
  if (key === selectedKey.value) {
    return
  }
  guard(() => {
    selectedKey.value = key
  })
}

async function loadPrompts(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    prompts.value = await listPrompts()
    const requested = requestedPrompt()
    if (requested && prompts.value.some((item) => item.key === requested)) {
      selectedKey.value = requested
    } else if (!selectedKey.value && prompts.value.length) {
      selectedKey.value = prompts.value[0].key
    }
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '提示词列表加载失败'
  } finally {
    loading.value = false
  }
}

/** 有未保存修改时先弹三选一，否则直接执行。 */
function guard(action: () => void): void {
  if (tab.value === 'prompts' && dirty.value) {
    pendingAction.value = action
    guardOpen.value = true
    return
  }
  action()
}

function proceed(): void {
  const action = pendingAction.value
  guardOpen.value = false
  pendingAction.value = null
  dirty.value = false
  if (action) {
    bypassGuard = true
    action()
    window.setTimeout(() => {
      bypassGuard = false
    }, 0)
  }
}

async function saveAndProceed(): Promise<void> {
  const saved = await editorRef.value?.saveDraft()
  if (saved) {
    proceed()
  }
}

function cancelGuard(): void {
  guardOpen.value = false
  pendingAction.value = null
  // 从命令面板跳转提示词时 URL 已带 ?prompt=；取消后把 query 收回当前选中项，避免地址与画面不一致。
  const key = requestedPrompt()
  if (key && key !== selectedKey.value) {
    const nextQuery = { ...route.query }
    delete nextQuery.prompt
    void router.replace({ path: route.path, query: nextQuery })
  }
}

function selectPrompt(key: string): void {
  if (key === selectedKey.value) {
    return
  }
  guard(() => {
    selectedKey.value = key
  })
}

function switchTab(next: Tab): void {
  if (next === tab.value) {
    return
  }
  guard(() => {
    tab.value = next
  })
}

function onTabChange(value: string): void {
  if (tabs.some((item) => item.key === value)) {
    switchTab(value as Tab)
  }
}

/** 提示词详情「去评测」：只切 Tab 并预选受影响场景，不自动开始。 */
function goEval(sceneKeys: string[]): void {
  evalFocus.value = sceneKeys
  guard(() => {
    tab.value = 'eval'
  })
}

/** 支持深链 /llm-workbench?tab=prompts&prompt=resume-analysis；旧 ?tab=baseline 兼容到「评测与基线」。 */
function applyQuery(): void {
  const target = route.query.tab
  if (target === 'baseline') {
    tab.value = 'eval'
  } else if (typeof target === 'string' && tabs.some((item) => item.key === target)) {
    tab.value = target as Tab
  }
  const raw = Array.isArray(route.query.scenes) ? route.query.scenes.join(',') : route.query.scenes
  if (typeof raw === 'string' && raw) {
    evalFocus.value = raw.split(',').filter(Boolean)
  }
  applyPromptQuery()
}

onBeforeRouteLeave((to) => {
  if (bypassGuard || !dirty.value) {
    return true
  }
  pendingAction.value = () => {
    void router.push(to.fullPath)
  }
  guardOpen.value = true
  return false
})

watch(tab, (value) => {
  if (value !== 'prompts') {
    dirty.value = false
  }
})

const promptCount = computed(() => (loading.value ? '加载中' : `${prompts.value.length} 组`))

watch(() => route.query, applyQuery)
onMounted(() => {
  applyQuery()
  void loadPrompts()
})
</script>

<template>
  <div class="workbench page">
    <header class="page-head">
      <div>
        <h1 class="title">LLM 工作台</h1>
        <p class="lead">
          集中查看与修改所有大模型提示词、全局与场景模型绑定，查看调用观测，并按需手动跑场景级评测、
          把满意的运行设为基线做对比。修改配置不会自动触发评测；跑评测必须由你主动发起。
        </p>
      </div>
      <span class="tag count-tag">{{ promptCount }}提示词</span>
    </header>

    <SegmentedTabs
      :model-value="tab"
      :tabs="tabs"
      aria-label="LLM 工作台"
      @update:model-value="onTabChange"
    />

    <div v-if="error" class="banner danger">{{ error }}</div>

    <ModelBindingPanel v-if="tab === 'models'" />

    <section v-else-if="tab === 'prompts'" class="prompts">
      <PromptList
        :items="prompts"
        :selected-key="selectedKey"
        :loading="loading"
        @select="selectPrompt"
      />
      <PromptEditor
        v-if="selectedKey"
        ref="editorRef"
        :prompt-key="selectedKey"
        @update:dirty="dirty = $event"
        @go-eval="goEval"
      />
      <p v-else-if="!loading" class="meta">还没有提示词。</p>
    </section>

    <EvalPanel
      v-else
      :initial-scenes="evalFocus"
      @go-models="switchTab('models')"
    />
  </div>

  <Teleport to="body">
    <div v-if="guardOpen" class="guard-mask" @click.self="cancelGuard">
      <div class="guard" role="dialog" aria-modal="true" aria-label="未保存修改">
        <h2>有未保存的修改</h2>
        <p>切换后会丢失当前编辑内容。要保存为草稿再继续吗？</p>
        <div class="guard-actions">
          <button type="button" class="btn primary" @click="saveAndProceed">保存草稿</button>
          <button type="button" class="btn ghost" @click="proceed">放弃修改</button>
          <button type="button" class="btn quiet" @click="cancelGuard">取消</button>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.workbench {
  gap: 24px;
}

.title {
  margin: 0 0 10px;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: var(--fs-h1);
  font-weight: 600;
  line-height: 1.25;
}

.count-tag {
  flex: 0 0 auto;
  margin-top: 8px;
  padding: 3px 10px;
}

.prompts {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 24px;
  align-items: start;
}

.guard-mask {
  position: fixed;
  inset: 0;
  z-index: 60;
  display: grid;
  place-items: center;
  background: var(--overlay);
}

.guard {
  width: 420px;
  max-width: calc(100vw - 32px);
  padding: 24px;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background: var(--surface);
  box-shadow: var(--shadow-float);
}

.guard h2 {
  margin: 0 0 10px;
  font-family: var(--font-serif);
  font-size: 19px;
  font-weight: 600;
  line-height: 1.4;
}

.guard p {
  margin: 0 0 20px;
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
}

.guard-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}
</style>
