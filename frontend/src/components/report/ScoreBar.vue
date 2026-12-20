<script setup lang="ts">
/**
 * 五维评分条：横向条形 + 数值（§6.10 硬性决策，不用雷达图）。
 * 首次进入按顺序从左侧展开，减少数据突然出现的生硬感。
 */
import { computed } from 'vue'

const props = defineProps<{
  label: string
  score: number
  weight: number
  delay?: number
}>()

const tone = computed(() => {
  if (props.score >= 80) return 'high'
  if (props.score >= 60) return 'mid'
  return 'low'
})

const barWidth = computed(() => `${Math.max(0, Math.min(100, props.score))}%`)
const growDelay = computed(() => `${props.delay ?? 0}ms`)
</script>

<template>
  <div class="score-bar">
    <div class="score-head">
      <span class="score-label">{{ label }}</span>
      <span class="score-meta numeric">
        <strong>{{ score }}</strong>
        <span class="weight">{{ weight }}%</span>
      </span>
    </div>
    <div class="track">
      <div
        class="fill"
        :class="tone"
        :style="{ width: barWidth, animationDelay: growDelay }"
      />
    </div>
  </div>
</template>

<style scoped>
.score-bar {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.score-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 12px;
}

.score-label {
  font-size: var(--fs-body);
  color: var(--text-2);
}

.score-meta {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.score-meta strong {
  font-size: 18px;
  font-weight: 600;
  line-height: 1.2;
  color: var(--text);
}

.weight {
  font-size: var(--fs-sm);
  color: var(--text-3);
}

.track {
  height: 7px;
  border-radius: 999px;
  background: var(--surface-muted);
  box-shadow: inset 0 1px 1px var(--border);
  overflow: hidden;
}

.fill {
  height: 100%;
  border-radius: 999px;
  transform-origin: left center;
  animation: grow-bar 680ms var(--ease) both;
}

.fill.high {
  background: var(--score-high);
}

.fill.mid {
  background: var(--score-mid);
}

.fill.low {
  background: var(--score-low);
}

@keyframes grow-bar {
  from {
    transform: scaleX(0);
  }
  to {
    transform: scaleX(1);
  }
}
</style>
