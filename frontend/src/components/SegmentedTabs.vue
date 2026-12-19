<script setup lang="ts">
/**
 * 分段导航（纸墨下划线样式）：页面内多视图切换的统一组件。
 * 只负责展示与选中态，具体内容由父级按 modelValue 渲染。
 */
export interface SegmentedTab {
  key: string
  label: string
}

defineProps<{
  modelValue: string
  tabs: SegmentedTab[]
}>()

const emit = defineEmits<{ 'update:modelValue': [value: string] }>()
</script>

<template>
  <nav class="segmented" role="tablist">
    <button
      v-for="tab in tabs"
      :key="tab.key"
      type="button"
      role="tab"
      :aria-selected="modelValue === tab.key"
      :class="{ active: modelValue === tab.key }"
      @click="emit('update:modelValue', tab.key)"
    >
      {{ tab.label }}
    </button>
  </nav>
</template>

<style scoped>
.segmented {
  display: flex;
  gap: var(--space-1);
  border-bottom: 1px solid var(--border);
  overflow-x: auto;
  overflow-y: hidden;
}

.segmented button {
  position: relative;
  flex: 0 0 auto;
  padding: var(--space-2) var(--space-3);
  border: none;
  background: none;
  color: var(--text-3);
  font-family: var(--font-sans);
  font-size: 13px;
  cursor: pointer;
}

.segmented button:hover {
  color: var(--text-2);
}

.segmented button.active {
  color: var(--text);
  font-weight: 500;
}

.segmented button.active::after {
  content: '';
  position: absolute;
  left: var(--space-3);
  right: var(--space-3);
  bottom: 0;
  height: 2px;
  border-radius: 1px;
  background: var(--primary);
}
</style>
