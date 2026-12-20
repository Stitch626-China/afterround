<script setup lang="ts">
/**
 * 空状态（纸墨 2.0）：一段朱砂短线 + 衬线标题，给行动指引，不给装饰插画。
 */
defineProps<{
  title: string
  hint?: string
  actionLabel?: string
}>()

defineEmits<{ action: [] }>()
</script>

<template>
  <div class="empty">
    <span class="empty-mark" aria-hidden="true" />
    <p class="empty-title">{{ title }}</p>
    <p v-if="hint" class="empty-hint">{{ hint }}</p>
    <button v-if="actionLabel" type="button" class="btn primary" @click="$emit('action')">
      {{ actionLabel }}
    </button>
  </div>
</template>

<style scoped>
.empty {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
  padding: 48px 36px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.empty-mark {
  width: 28px;
  height: 3px;
  margin-bottom: 6px;
  border-radius: 3px;
  background: var(--accent);
}

.empty-title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-title-lg);
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: -0.01em;
  color: var(--text);
}

.empty-hint {
  margin: 0;
  max-width: 560px;
  font-size: var(--fs-body);
  line-height: 1.7;
  color: var(--text-3);
}

.empty .btn {
  margin-top: 8px;
}
</style>
