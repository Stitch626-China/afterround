<script setup lang="ts">
/**
 * 分段导航（纸墨 2.0）：页内多视图切换的统一组件，选中线随页签滑动。
 * 只负责展示与选中态，具体内容由父级按 modelValue 渲染。
 */
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

export interface SegmentedTab {
  key: string
  label: string
}

const props = defineProps<{
  modelValue: string
  tabs: SegmentedTab[]
}>()

const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

const root = ref<HTMLElement | null>(null)
const buttons = ref<HTMLButtonElement[]>([])
const indicator = ref({ left: 0, width: 0, visible: false })
let observer: ResizeObserver | null = null
let disposed = false

function setButtonRef(el: unknown, index: number): void {
  if (el instanceof HTMLButtonElement) {
    buttons.value[index] = el
  }
}

function measure(): void {
  const activeIndex = props.tabs.findIndex((tab) => tab.key === props.modelValue)
  const el = buttons.value[activeIndex]
  if (!el) {
    indicator.value = { ...indicator.value, visible: false }
    return
  }
  indicator.value = { left: el.offsetLeft, width: el.offsetWidth, visible: true }
}

async function remeasure(): Promise<void> {
  await nextTick()
  if (!disposed) {
    measure()
  }
}

watch(
  () => [props.modelValue, props.tabs] as const,
  () => void remeasure(),
  { deep: true },
)

onMounted(() => {
  void remeasure()
  if (document.fonts?.ready) {
    void document.fonts.ready.then(() => {
      if (!disposed) {
        measure()
      }
    })
  }
  if (typeof ResizeObserver !== 'undefined' && root.value) {
    observer = new ResizeObserver(() => measure())
    observer.observe(root.value)
  }
})

onBeforeUnmount(() => {
  disposed = true
  observer?.disconnect()
  observer = null
})
</script>

<template>
  <nav ref="root" class="segmented" role="tablist">
    <button
      v-for="(tab, index) in tabs"
      :key="tab.key"
      :ref="(el) => setButtonRef(el, index)"
      type="button"
      role="tab"
      :aria-selected="modelValue === tab.key"
      :class="{ active: modelValue === tab.key }"
      @click="emit('update:modelValue', tab.key)"
    >
      {{ tab.label }}
    </button>
    <span
      class="indicator"
      :class="{ visible: indicator.visible }"
      :style="{ transform: `translateX(${indicator.left}px)`, width: `${indicator.width}px` }"
      aria-hidden="true"
    />
  </nav>
</template>

<style scoped>
.segmented {
  position: relative;
  display: flex;
  gap: 2px;
  border-bottom: 1px solid var(--border);
  overflow-x: auto;
  overflow-y: hidden;
  scrollbar-width: none;
}

.segmented::-webkit-scrollbar {
  display: none;
}

.segmented button {
  flex: 0 0 auto;
  padding: 10px 14px;
  border: none;
  background: none;
  color: var(--text-3);
  font-family: var(--font-sans);
  font-size: var(--fs-body);
  font-weight: 500;
  cursor: pointer;
  transition: color var(--dur-1) var(--ease);
}

.segmented button:hover {
  color: var(--text-2);
}

.segmented button.active {
  color: var(--text);
  font-weight: 600;
}

.indicator {
  position: absolute;
  left: 0;
  bottom: 0;
  height: 2px;
  border-radius: 2px 2px 0 0;
  background: var(--accent);
  opacity: 0;
  pointer-events: none;
  transition: transform var(--dur-2) var(--ease), width var(--dur-2) var(--ease),
    opacity var(--dur-1) var(--ease);
}

.indicator.visible {
  opacity: 1;
}
</style>
