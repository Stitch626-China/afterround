<script setup lang="ts">
/**
 * 设置抽屉（§6.10）：左下角齿轮唤起，右侧滑出，不打断当前页面。
 * 四个 Tab：模型服务 / 调用统计 / 数据与本地存储 / 外观；场景绑定与提示词管理统一在 LLM 工作台。
 * 调用统计、数据与本地存储需要看板 / 分布布局，抽屉加宽到 560px，其余 Tab 保持 480px。
 */
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import ModelSettings from './ModelSettings.vue'
import UsageSettings from './UsageSettings.vue'
import StorageSettings from './StorageSettings.vue'
import AppearanceSettings from './AppearanceSettings.vue'
import SegmentedTabs from '@/components/SegmentedTabs.vue'
import { settingsTab, type SettingsTab } from '@/composables/useSettings'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const SETTINGS_TABS: { key: SettingsTab; label: string }[] = [
  { key: 'model', label: '模型服务' },
  { key: 'usage', label: '调用统计' },
  { key: 'data', label: '数据与本地存储' },
  { key: 'appearance', label: '外观' },
]

function selectTab(tab: SettingsTab): void {
  settingsTab.value = tab
}

function onTabChange(value: string): void {
  if (value === 'model' || value === 'usage' || value === 'data' || value === 'appearance') {
    selectTab(value)
  }
}

/** 场景绑定与提示词管理统一收口到 LLM 工作台。 */
function openWorkbench(): void {
  emit('close')
  void router.push('/llm-workbench')
}

const drawerRef = ref<HTMLElement | null>(null)
const closeBtn = ref<HTMLButtonElement | null>(null)
let previousFocus: HTMLElement | null = null
const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'

/** 打开期间把 Tab 焦点锁在抽屉内，Esc 关闭，关闭后归还焦点。 */
function onKeydown(event: KeyboardEvent): void {
  if (!props.open) {
    return
  }
  if (event.key === 'Escape') {
    event.preventDefault()
    emit('close')
    return
  }
  if (event.key !== 'Tab' || !drawerRef.value) {
    return
  }
  const focusables = Array.from(drawerRef.value.querySelectorAll<HTMLElement>(FOCUSABLE))
    .filter((el) => el.offsetParent !== null)
  if (!focusables.length) {
    return
  }
  const first = focusables[0]
  const last = focusables[focusables.length - 1]
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault()
    last.focus()
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault()
    first.focus()
  }
}

watch(() => props.open, async (open) => {
  document.body.style.overflow = open ? 'hidden' : ''
  if (open) {
    previousFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null
    await nextTick()
    closeBtn.value?.focus()
  } else {
    previousFocus?.focus()
    previousFocus = null
  }
})

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  document.body.style.overflow = ''
})
</script>

<template>
  <Teleport to="body">
    <Transition name="fade">
      <div v-if="open" class="mask" @click.self="emit('close')">
        <aside
          ref="drawerRef"
          class="drawer"
          :class="{ wide: settingsTab === 'usage' || settingsTab === 'data' }"
          role="dialog"
          aria-modal="true"
          aria-label="设置"
        >
          <header class="drawer-head">
            <h2>设置</h2>
            <button ref="closeBtn" type="button" class="close" @click="emit('close')">关闭</button>
          </header>

          <SegmentedTabs
            class="drawer-tabs"
            :model-value="settingsTab"
            :tabs="SETTINGS_TABS"
            @update:model-value="onTabChange"
          />

          <div class="drawer-body">
            <ModelSettings
              v-if="settingsTab === 'model'"
              @open-workbench="openWorkbench"
            />
            <UsageSettings v-else-if="settingsTab === 'usage'" />
            <StorageSettings v-else-if="settingsTab === 'data'" />
            <AppearanceSettings v-else />
          </div>

          <footer class="drawer-foot">
            <button type="button" class="link" @click="openWorkbench">场景绑定与提示词管理在 LLM 工作台</button>
          </footer>
        </aside>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.mask {
  position: fixed;
  inset: 0;
  z-index: 40;
  background: var(--overlay);
  display: flex;
  justify-content: flex-end;
}

.drawer {
  width: 480px;
  max-width: 100vw;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--surface);
  border-left: 1px solid var(--border);
  box-shadow: var(--shadow-float);
  transition: width var(--dur-2) var(--ease);
}

.drawer.wide {
  width: 560px;
}

.drawer-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--space-5) var(--space-5) var(--space-3);
}

.drawer-head h2 {
  font-size: var(--fs-h2);
  font-weight: 600;
}

.close {
  height: 30px;
  padding: 0 10px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface);
  color: var(--text-2);
  font-size: var(--fs-sm);
}

.close:hover {
  background: var(--surface-muted);
  color: var(--text);
}

.drawer-tabs {
  padding: 0 var(--space-5);
}

.drawer-body {
  flex: 1;
  overflow-y: auto;
  padding: var(--space-5);
}

.drawer-foot {
  padding: var(--space-3) var(--space-5);
  border-top: 1px solid var(--border);
  font-size: var(--fs-sm);
}

.fade-enter-active,
.fade-leave-active {
  transition: opacity var(--dur-2) var(--ease);
}

.fade-enter-active .drawer,
.fade-leave-active .drawer {
  transition: transform var(--dur-2) var(--ease);
}

.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

.fade-enter-from .drawer,
.fade-leave-to .drawer {
  transform: translateX(24px);
}
</style>
