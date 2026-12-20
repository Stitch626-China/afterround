<script setup lang="ts">
/** 行级 diff：左侧为基线（当前生效/内置），右侧为编辑中内容。 */
import { computed } from 'vue'
import { lineDiff } from '@/utils/prompt'

const props = defineProps<{
  leftTitle: string
  rightTitle: string
  left: string
  right: string
}>()

const rows = computed(() => lineDiff(props.left, props.right))
const changed = computed(() => rows.value.filter((row) => row.type !== 'same').length)
</script>

<template>
  <section class="diff-block">
    <header class="diff-head">
      <div>
        <strong>{{ leftTitle }}</strong>
        <span class="arrow">→</span>
        <strong>{{ rightTitle }}</strong>
      </div>
      <span class="status" :class="changed ? 'warning' : 'success'">
        {{ changed ? `${changed} 行差异` : '内容一致' }}
      </span>
    </header>
    <div class="diff-scroll">
      <table class="diff">
        <tbody>
          <tr v-for="(row, index) in rows" :key="index" :class="row.type">
            <td class="no">{{ row.leftNo ?? '' }}</td>
            <td class="line">
              <span v-if="row.type === 'remove'" class="mark">−</span>{{ row.type === 'add' ? '' : row.text }}
            </td>
            <td class="no">{{ row.rightNo ?? '' }}</td>
            <td class="line">
              <span v-if="row.type === 'add'" class="mark">+</span>{{ row.type === 'remove' ? '' : row.text }}
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>

<style scoped>
.diff-block {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}

.diff-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: var(--fs-body);
}

.diff-head strong {
  font-weight: 600;
}

.arrow {
  margin: 0 8px;
  color: var(--text-3);
}

.diff-scroll {
  max-height: 380px;
  overflow: auto;
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
  background: var(--surface-muted);
}

.diff {
  width: 100%;
  border-collapse: collapse;
  color: var(--text-2);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  line-height: 1.65;
  table-layout: fixed;
}

.diff td {
  padding: 2px 8px;
  vertical-align: top;
  word-break: break-word;
  white-space: pre-wrap;
}

.no {
  width: 40px;
  color: var(--text-3);
  text-align: right;
  user-select: none;
  font-variant-numeric: tabular-nums;
}

.line {
  width: calc(50% - 40px);
}

.mark {
  display: inline-block;
  width: 14px;
  color: inherit;
  font-weight: 600;
}

tr.remove td {
  background: var(--danger-soft);
  color: var(--danger);
}

tr.add td {
  background: var(--success-soft);
  color: var(--success);
}
</style>
