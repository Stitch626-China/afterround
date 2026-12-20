<script setup lang="ts">
/**
 * 全局命令面板（轻量版 Ctrl/⌘+K）：页面跳转、快捷动作、提示词直达、设置 Tab 与主题切换。
 * 只做本地导航与动作，不搜索业务记录；纸张浮层 + 键盘优先，Esc 关闭并归还焦点。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter, type RouteLocationRaw } from 'vue-router'
import { listPrompts } from '@/api/prompts'
import {
  closeCommandPalette,
  commandPaletteOpen,
  toggleCommandPalette,
} from '@/composables/useCommandPalette'
import { createScrollLock } from '@/composables/useScrollLock'
import { openSettings, settingsOpen, type SettingsTab } from '@/composables/useSettings'
import { applyTheme, currentTheme, type Theme } from '@/theme'

type GroupName = '页面' | '快捷动作' | '设置' | '提示词' | '外观'

interface PaletteCommand {
  id: string
  group: GroupName
  label: string
  hint: string
  keywords: string[]
  run: () => void | Promise<void>
}

interface NavSpec {
  id: string
  group: '页面' | '快捷动作'
  label: string
  hint: string
  to: RouteLocationRaw
  keywords: string[]
}

const NAV_SPECS: NavSpec[] = [
  {
    id: 'page-resumes',
    group: '页面',
    label: '简历中心',
    hint: '档案 · 上传、分析与管理简历版本',
    to: '/resumes',
    keywords: ['resume', '简历', '档案'],
  },
  {
    id: 'page-compare',
    group: '页面',
    label: '简历版本对比',
    hint: '档案 · 横向对比两个简历版本',
    to: '/resumes/compare',
    keywords: ['resume', 'compare', '简历', '对比', '版本'],
  },
  {
    id: 'page-jobs',
    group: '页面',
    label: '岗位库',
    hint: '档案 · JD 导入、解析与简历匹配',
    to: '/jobs',
    keywords: ['job', 'jd', '岗位', '职位'],
  },
  {
    id: 'page-applications',
    group: '页面',
    label: '投递进度',
    hint: '岗位库 · 查看投递时间线与状态',
    to: { path: '/jobs', query: { tab: 'applications' } },
    keywords: ['job', 'application', '投递', '进度', '岗位'],
  },
  {
    id: 'page-market',
    group: '页面',
    label: '行情洞察',
    hint: '岗位库 · 技能、薪资与经验分布',
    to: { path: '/jobs', query: { tab: 'market' } },
    keywords: ['job', 'market', '行情', '洞察', '薪资', '岗位'],
  },
  {
    id: 'page-reviews',
    group: '页面',
    label: '面试复盘',
    hint: '复盘 · 录音 / 文本复盘与改进行动',
    to: '/reviews',
    keywords: ['review', '面试', '复盘'],
  },
  {
    id: 'page-improvements',
    group: '页面',
    label: '改进看板',
    hint: '复盘 · 跟进行动状态与验证证据',
    to: { path: '/reviews', query: { tab: 'improvements' } },
    keywords: ['review', 'improvement', '改进', '看板', '复盘'],
  },
  {
    id: 'page-insights',
    group: '页面',
    label: '求职洞察',
    hint: '复盘 · 求职过程数据与趋势',
    to: '/insights',
    keywords: ['insight', '洞察', '数据', '求职'],
  },
  {
    id: 'page-interviews',
    group: '页面',
    label: '模拟面试',
    hint: '练习 · 按方向或岗位 JD 出题',
    to: '/interviews',
    keywords: ['interview', '模拟', '面试', '练习'],
  },
  {
    id: 'page-offers',
    group: '页面',
    label: 'Offer 决策',
    hint: '决策 · Offer 录入与保留组对比',
    to: '/offers',
    keywords: ['offer', '决策', '对比'],
  },
  {
    id: 'page-chat',
    group: '页面',
    label: '模型对话',
    hint: '助手 · 与当前模型对话',
    to: '/chat',
    keywords: ['chat', '助手', '对话', '模型', 'ai'],
  },
  {
    id: 'page-workbench',
    group: '页面',
    label: 'LLM 工作台',
    hint: '工具 · 模型绑定、提示词与评测基线',
    to: '/llm-workbench',
    keywords: ['llm', 'workbench', '工作台', '模型', '提示词', '评测'],
  },
  {
    id: 'action-new-interview',
    group: '快捷动作',
    label: '新建模拟面试',
    hint: '进入模拟面试并打开新建面板',
    to: { path: '/interviews', query: { new: '1' } },
    keywords: ['new', 'create', '新建', '创建', '模拟面试', '面试'],
  },
  {
    id: 'action-new-review',
    group: '快捷动作',
    label: '新建面试复盘',
    hint: '进入面试复盘并打开新建面板',
    to: { path: '/reviews', query: { new: '1' } },
    keywords: ['new', 'create', '新建', '创建', '复盘', '面试'],
  },
  {
    id: 'action-new-offer',
    group: '快捷动作',
    label: '新增 Offer',
    hint: '进入 Offer 决策并打开录入表单',
    to: { path: '/offers', query: { new: '1' } },
    keywords: ['new', 'create', '新增', '创建', 'offer', '决策'],
  },
  {
    id: 'action-import-jd',
    group: '快捷动作',
    label: '导入岗位 JD',
    hint: '进入岗位库并打开导入面板',
    to: { path: '/jobs', query: { new: '1' } },
    keywords: ['import', 'jd', '导入', '岗位', '新增岗位'],
  },
]

const SETTINGS_SPECS: {
  key: SettingsTab
  label: string
  hint: string
  keywords: string[]
}[] = [
  {
    key: 'model',
    label: '模型服务',
    hint: '配置全局模型与场景绑定入口',
    keywords: ['模型', '服务', 'provider', 'model'],
  },
  {
    key: 'usage',
    label: '调用统计',
    hint: '查看 Token 用量与模型调用',
    keywords: ['调用', '统计', 'token', '用量', 'usage'],
  },
  {
    key: 'data',
    label: '数据与本地存储',
    hint: '查看记录条数与磁盘占用',
    keywords: ['数据', '本地存储', '磁盘', '备份', 'storage', 'data'],
  },
  {
    key: 'appearance',
    label: '外观',
    hint: '打开主题与界面偏好设置',
    keywords: ['外观', '主题', '显示', 'appearance', 'theme'],
  },
]

function scoreCommand(command: PaletteCommand, tokens: string[]): number {
  const label = command.label.toLowerCase()
  const group = command.group.toLowerCase()
  const hint = command.hint.toLowerCase()
  const keywords = command.keywords.map((item) => item.toLowerCase())
  let score = 0
  for (const token of tokens) {
    if (label === token) {
      score += 100
    } else if (label.startsWith(token)) {
      score += 60
    } else if (label.includes(token)) {
      score += 40
    } else if (keywords.includes(token)) {
      score += 30
    } else if (keywords.some((item) => item.includes(token))) {
      score += 20
    } else if (group.includes(token)) {
      score += 12
    } else if (hint.includes(token)) {
      score += 8
    } else {
      return -1
    }
  }
  return score
}

const router = useRouter()
const scrollLock = createScrollLock()
const query = ref('')
const activeIndex = ref(0)
const inputRef = ref<HTMLInputElement | null>(null)
const listRef = ref<HTMLElement | null>(null)
const theme = ref<Theme>(currentTheme())
const promptCommands = ref<PaletteCommand[]>([])
const promptsLoading = ref(false)
let previousFocus: HTMLElement | null = null
let promptRequest = 0

const navCommands = computed<PaletteCommand[]>(() => [
  ...NAV_SPECS.filter((spec) => spec.group === '快捷动作'),
  ...NAV_SPECS.filter((spec) => spec.group === '页面'),
].map((spec) => ({
  id: spec.id,
  group: spec.group,
  label: spec.label,
  hint: spec.hint,
  keywords: spec.keywords,
  run: () => {
    void router.push(spec.to)
  },
})))

const settingsCommands = computed<PaletteCommand[]>(() => SETTINGS_SPECS.map((spec) => ({
  id: `settings-${spec.key}`,
  group: '设置',
  label: spec.label,
  hint: spec.hint,
  keywords: ['settings', '设置', spec.key, ...spec.keywords],
  run: () => openSettings(spec.key),
})))

const themeCommand = computed<PaletteCommand>(() => {
  const next: Theme = theme.value === 'dark' ? 'light' : 'dark'
  return {
    id: `theme-${next}`,
    group: '外观',
    label: next === 'dark' ? '切换为深色主题' : '切换为浅色主题',
    hint: `当前${theme.value === 'dark' ? '深色' : '浅色'} · 写入本机主题偏好`,
    keywords: ['theme', 'dark', 'light', '主题', '外观', '深色', '浅色', '暗色', '亮色'],
    run: () => {
      applyTheme(next)
      theme.value = next
    },
  }
})

const allCommands = computed<PaletteCommand[]>(() => [
  ...navCommands.value,
  ...promptCommands.value,
  ...settingsCommands.value,
  themeCommand.value,
])

const filteredCommands = computed<PaletteCommand[]>(() => {
  const tokens = query.value.trim().toLowerCase().split(/\s+/).filter(Boolean)
  const commands = allCommands.value
  if (!tokens.length) {
    return commands
  }
  return commands
    .map((command, index) => ({ command, index, score: scoreCommand(command, tokens) }))
    .filter((item) => item.score >= 0)
    .sort((a, b) => b.score - a.score || a.index - b.index)
    .map((item) => item.command)
})

/** 分组展示，但 activeIndex 始终对应分组后扁平顺序，键盘上下与画面高亮一致。 */
const groupedCommands = computed(() => {
  const map = new Map<GroupName, PaletteCommand[]>()
  for (const command of filteredCommands.value) {
    const list = map.get(command.group)
    if (list) {
      list.push(command)
    } else {
      map.set(command.group, [command])
    }
  }
  let cursor = 0
  return [...map.entries()].map(([name, items]) => ({
    name,
    items: items.map((command) => ({ command, index: cursor++ })),
  }))
})

const flatCommands = computed<PaletteCommand[]>(() => (
  groupedCommands.value.flatMap((group) => group.items.map((item) => item.command))
))

const activeOptionId = computed(() => {
  const command = flatCommands.value[activeIndex.value]
  return command ? `palette-option-${command.id}` : undefined
})

async function loadPromptCommands(): Promise<void> {
  const request = ++promptRequest
  promptsLoading.value = true
  try {
    const items = await listPrompts()
    if (request !== promptRequest) {
      return
    }
    promptCommands.value = items.map((item) => ({
      id: `prompt-${item.key}`,
      group: '提示词',
      label: item.name,
      hint: `${item.category} · 打开提示词编辑`,
      keywords: ['prompt', '提示词', item.key, item.category, item.description, ...item.affectedFunctions],
      run: () => {
        void router.push({ path: '/llm-workbench', query: { tab: 'prompts', prompt: item.key } })
      },
    }))
  } catch {
    if (request === promptRequest) {
      promptCommands.value = []
    }
  } finally {
    if (request === promptRequest) {
      promptsLoading.value = false
    }
  }
}

async function scrollActiveIntoView(): Promise<void> {
  await nextTick()
  const active = listRef.value?.querySelector<HTMLElement>('[aria-selected="true"]')
  if (active && typeof active.scrollIntoView === 'function') {
    active.scrollIntoView({ block: 'nearest' })
  }
}

function moveActive(delta: number): void {
  const total = flatCommands.value.length
  if (!total) {
    return
  }
  activeIndex.value = (activeIndex.value + delta + total) % total
}

function setActive(index: number): void {
  if (index >= 0 && index < flatCommands.value.length && activeIndex.value !== index) {
    activeIndex.value = index
  }
}

function executeCommand(command: PaletteCommand): void {
  closeCommandPalette()
  void command.run()
}

function executeActive(): void {
  const command = flatCommands.value[activeIndex.value]
  if (command) {
    executeCommand(command)
  }
}

function onInputKeydown(event: KeyboardEvent): void {
  if (event.isComposing) {
    return
  }
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    moveActive(1)
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    moveActive(-1)
  } else if (event.key === 'Home') {
    event.preventDefault()
    activeIndex.value = 0
  } else if (event.key === 'End') {
    event.preventDefault()
    activeIndex.value = Math.max(0, flatCommands.value.length - 1)
  } else if (event.key === 'Enter') {
    event.preventDefault()
    executeActive()
  } else if (event.key === 'Tab') {
    event.preventDefault()
    inputRef.value?.focus()
  }
}

function onGlobalKeydown(event: KeyboardEvent): void {
  if (event.isComposing) {
    return
  }
  if ((event.ctrlKey || event.metaKey) && !event.shiftKey && !event.altKey
    && event.key.toLowerCase() === 'k') {
    if (event.repeat) {
      return
    }
    event.preventDefault()
    toggleCommandPalette()
    return
  }
  if (commandPaletteOpen.value && event.key === 'Escape') {
    event.preventDefault()
    closeCommandPalette()
  }
}

watch(query, () => {
  activeIndex.value = 0
})

watch(flatCommands, (items) => {
  if (activeIndex.value >= items.length) {
    activeIndex.value = Math.max(0, items.length - 1)
  }
})

watch([activeIndex, query], () => {
  void scrollActiveIntoView()
})

watch(commandPaletteOpen, async (open) => {
  if (open) {
    previousFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null
    if (settingsOpen.value) {
      settingsOpen.value = false
    }
    query.value = ''
    activeIndex.value = 0
    theme.value = currentTheme()
    scrollLock.lock()
    void loadPromptCommands()
    await nextTick()
    inputRef.value?.focus()
  } else {
    scrollLock.unlock()
    const target = previousFocus
    previousFocus = null
    if (target?.isConnected) {
      target.focus()
    }
  }
})

onMounted(() => window.addEventListener('keydown', onGlobalKeydown))
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onGlobalKeydown)
  promptRequest += 1
  scrollLock.unlock()
})
</script>

<template>
  <Teleport to="body">
    <Transition name="palette">
      <div v-if="commandPaletteOpen" class="palette-mask" @click.self="closeCommandPalette()">
        <section
          class="palette-panel"
          role="dialog"
          aria-modal="true"
          aria-label="全局跳转与操作"
        >
          <div class="search-row">
            <svg
              class="search-icon"
              viewBox="0 0 24 24"
              width="18"
              height="18"
              fill="none"
              stroke="currentColor"
              stroke-width="1.8"
              stroke-linecap="round"
              aria-hidden="true"
            >
              <circle cx="11" cy="11" r="7" />
              <path d="m20 20-3.5-3.5" />
            </svg>
            <input
              ref="inputRef"
              v-model="query"
              class="search-input"
              type="text"
              role="combobox"
              aria-label="搜索页面、动作、设置或提示词"
              aria-autocomplete="list"
              aria-expanded="true"
              aria-controls="palette-listbox"
              :aria-activedescendant="activeOptionId"
              placeholder="搜索页面、动作、设置或提示词…"
              autocomplete="off"
              spellcheck="false"
              @keydown="onInputKeydown"
            />
            <kbd class="key-chip">Esc</kbd>
          </div>

          <div
            id="palette-listbox"
            ref="listRef"
            class="results"
            role="listbox"
            aria-label="跳转与操作"
          >
            <div v-if="!flatCommands.length" class="empty">
              <p class="empty-title">没有找到匹配的页面或动作</p>
              <p class="empty-hint">试试「简历」「新建」「模型服务」或「主题」</p>
            </div>

            <section
              v-for="group in groupedCommands"
              :key="group.name"
              class="group"
              :aria-label="group.name"
            >
              <p class="group-label">{{ group.name }}</p>
              <button
                v-for="entry in group.items"
                :id="`palette-option-${entry.command.id}`"
                :key="entry.command.id"
                type="button"
                role="option"
                class="option"
                :class="{ active: entry.index === activeIndex }"
                :aria-selected="entry.index === activeIndex"
                tabindex="-1"
                @mouseenter="setActive(entry.index)"
                @click="executeCommand(entry.command)"
              >
                <span class="option-main">
                  <span class="option-label">{{ entry.command.label }}</span>
                  <span class="option-hint">{{ entry.command.hint }}</span>
                </span>
                <span class="option-enter" aria-hidden="true">↵</span>
              </button>
            </section>
          </div>

          <footer class="palette-foot">
            <div class="foot-keys">
              <span class="foot-hint">
                <kbd class="key-chip">↑</kbd><kbd class="key-chip">↓</kbd> 选择
              </span>
              <span class="foot-hint"><kbd class="key-chip">Enter</kbd> 打开</span>
              <span class="foot-hint"><kbd class="key-chip">Esc</kbd> 关闭</span>
            </div>
            <span class="foot-count">
              {{ flatCommands.length }} 项{{ promptsLoading ? ' · 提示词加载中…' : '' }}
            </span>
          </footer>
        </section>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.palette-mask {
  position: fixed;
  inset: 0;
  z-index: 70;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 12vh 24px 32px;
  background: var(--overlay);
}

.palette-panel {
  width: min(640px, 100%);
  max-height: min(620px, 78vh);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--surface);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-float);
}

.search-row {
  flex: 0 0 60px;
  height: 60px;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 0 18px;
  border-bottom: 1px solid var(--border);
}

.search-icon {
  flex: 0 0 18px;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}

.search-row:focus-within .search-icon {
  color: var(--text);
}

.search-input {
  flex: 1;
  min-width: 0;
  height: 100%;
  padding: 0;
  border: none;
  outline: none;
  background: transparent;
  color: var(--text);
  font-family: var(--font-sans);
  font-size: 16px;
  font-weight: 400;
  line-height: 1.5;
}

.search-input::placeholder {
  color: var(--text-3);
  opacity: 0.85;
}

.key-chip {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 24px;
  padding: 2px 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius-tag);
  background: var(--surface-muted);
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  font-weight: 500;
  line-height: 1.35;
  white-space: nowrap;
}

.results {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 8px 8px 12px;
}

.results::-webkit-scrollbar {
  width: 10px;
}

.results::-webkit-scrollbar-thumb {
  border: 3px solid var(--surface);
  border-radius: 999px;
  background: var(--border-strong);
}

.group + .group {
  margin-top: 6px;
  padding-top: 6px;
  border-top: 1px solid var(--border);
}

.group-label {
  margin: 0;
  padding: 8px 12px 4px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
  letter-spacing: 0;
}

.option {
  position: relative;
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 9px 12px 9px 14px;
  border: none;
  border-radius: var(--radius-btn);
  background: transparent;
  color: var(--text-2);
  text-align: left;
  transition: background var(--dur-1) var(--ease), color var(--dur-1) var(--ease);
}

.option:hover,
.option.active {
  background: var(--surface-muted);
  color: var(--text);
}

.option.active::before {
  content: '';
  position: absolute;
  left: 4px;
  top: 10px;
  bottom: 10px;
  width: 2px;
  border-radius: 2px;
  background: var(--accent);
}

.option-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.option-label {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 500;
  line-height: 1.5;
}

.option.active .option-label {
  font-weight: 600;
}

.option-hint {
  overflow: hidden;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.45;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.option-enter {
  flex: 0 0 auto;
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  opacity: 0;
  transition: opacity var(--dur-1) var(--ease);
}

.option.active .option-enter {
  opacity: 1;
}

.empty {
  padding: 32px 20px 36px;
  text-align: center;
}

.empty-title {
  margin: 0 0 6px;
  color: var(--text-2);
  font-size: var(--fs-body);
  font-weight: 500;
}

.empty-hint {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.palette-foot {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 10px 16px;
  border-top: 1px solid var(--border);
  background: var(--surface-muted);
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.foot-keys {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}

.foot-hint {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
}

.palette-foot .key-chip {
  background: var(--surface);
}

.foot-count {
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.palette-enter-active,
.palette-leave-active {
  transition: opacity var(--dur-2) var(--ease);
}

.palette-enter-from,
.palette-leave-to {
  opacity: 0;
}

.palette-enter-active .palette-panel,
.palette-leave-active .palette-panel {
  transition: transform var(--dur-2) var(--ease), opacity var(--dur-2) var(--ease);
}

.palette-enter-from .palette-panel,
.palette-leave-to .palette-panel {
  opacity: 0;
  transform: translateY(-8px) scale(0.99);
}
</style>
