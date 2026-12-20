<script setup lang="ts">
/**
 * 调用统计（NFR6）：只读聚合 llm_call_logs，入口在设置抽屉「调用统计」。
 * 汇总卡片 + Token 柱状图（近 30 天日柱 / 近 90 天按周聚合）+ 按场景 / 按模型分布；无调用时给明确空态而不是 0%。
 */
import { computed, onMounted, ref } from 'vue'
import { getLlmUsage, type LlmUsage } from '@/api/llm'
import { formatDuration } from '@/utils/format'
import { buildUsageBars, formatCompactNumber, niceMax, type UsageBar } from '@/utils/usage'

const WINDOWS = [30, 90] as const

const days = ref(30)
const usage = ref<LlmUsage | null>(null)
const loading = ref(true)
const error = ref('')
const hoverIndex = ref<number | null>(null)

const chart = computed(() => (usage.value ? buildUsageBars(usage.value) : { weekly: false, bars: [] }))
const bars = computed(() => chart.value.bars)
const dailyPeak = computed(() => bars.value.reduce((max, bar) => Math.max(max, bar.totalTokens), 0))
const chartMax = computed(() => niceMax(dailyPeak.value))
const xLabels = computed(() => {
  const list = bars.value
  if (!list.length) {
    return []
  }
  const indexes = [...new Set([
    0,
    Math.round((list.length - 1) / 3),
    Math.round(((list.length - 1) * 2) / 3),
    list.length - 1,
  ])]
  return indexes.map((index) => shortDate(list[index].startDate))
})
const hoverBar = computed(() => (hoverIndex.value == null ? null : bars.value[hoverIndex.value] ?? null))
const sceneMaxTokens = computed(() => Math.max(1, ...(usage.value?.scenes ?? []).map((item) => item.totalTokens)))
const modelMaxTokens = computed(() => Math.max(1, ...(usage.value?.models ?? []).map((item) => item.totalTokens)))

async function load(window: number): Promise<void> {
  days.value = window
  loading.value = true
  error.value = ''
  hoverIndex.value = null
  try {
    usage.value = await getLlmUsage(window)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '调用统计加载失败'
  } finally {
    loading.value = false
  }
}

function shortDate(date: string): string {
  return date.slice(5).replace('-', '/')
}

function barRange(bar: UsageBar): string {
  const start = shortDate(bar.startDate)
  const end = shortDate(bar.endDate)
  return start === end ? start : `${start}–${end}`
}

function percent(rate: number | null | undefined): string {
  return rate == null ? '—' : `${(rate * 100).toFixed(1)}%`
}

function barHeight(totalTokens: number): string {
  if (totalTokens <= 0) {
    return '0%'
  }
  return `${Math.max(4, (totalTokens / chartMax.value) * 100)}%`
}

function shareWidth(tokens: number, max: number): string {
  if (tokens <= 0) {
    return '0%'
  }
  return `${Math.max(4, Math.round((tokens / max) * 100))}%`
}

function failedCalls(summary: LlmUsage['summary']): number {
  return Math.max(0, summary.calls - summary.successCalls)
}

onMounted(() => void load(30))
</script>

<template>
  <section class="usage">
    <div class="usage-head">
      <p class="usage-lead">
        汇总全部场景的模型调用与 token 消耗，只读数据来自 <code>llm_call_logs</code>，不会产生模型调用。
      </p>
      <div class="range-switch" role="group" aria-label="统计时间范围">
        <button
          v-for="window in WINDOWS"
          :key="window"
          type="button"
          :class="{ active: days === window }"
          :aria-pressed="days === window"
          :disabled="loading"
          @click="load(window)"
        >
          近 {{ window }} 天
        </button>
      </div>
    </div>

    <div v-if="error" class="banner danger">{{ error }}</div>
    <div v-else-if="loading" class="skeleton">
      <div class="skeleton-row" />
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </div>

    <template v-else-if="usage">
      <div v-if="usage.summary.calls === 0" class="usage-empty">
        <p class="empty-title">近 {{ usage.days }} 天还没有模型调用记录</p>
        <p class="meta">产生调用后这里会自动统计调用次数、成功率与 token 用量。</p>
      </div>

      <template v-else>
        <div class="summary-grid">
          <article class="summary-card">
            <span class="summary-label">调用次数</span>
            <strong class="summary-value">{{ usage.summary.calls.toLocaleString('zh-CN') }}</strong>
            <span class="summary-sub">
              成功 {{ usage.summary.successCalls.toLocaleString('zh-CN') }} · 失败
              {{ failedCalls(usage.summary).toLocaleString('zh-CN') }}
            </span>
          </article>
          <article class="summary-card">
            <span class="summary-label">成功率</span>
            <strong class="summary-value">{{ percent(usage.summary.successRate) }}</strong>
            <span class="summary-sub">失败计入调用总数</span>
          </article>
          <article class="summary-card">
            <span class="summary-label">总 Tokens</span>
            <strong class="summary-value">{{ usage.summary.totalTokens.toLocaleString('zh-CN') }}</strong>
            <span class="summary-sub">
              输入 {{ usage.summary.promptTokens.toLocaleString('zh-CN') }} · 输出
              {{ usage.summary.completionTokens.toLocaleString('zh-CN') }}
            </span>
          </article>
          <article class="summary-card">
            <span class="summary-label">平均耗时</span>
            <strong class="summary-value">{{ formatDuration(usage.summary.avgDurationMs) }}</strong>
            <span class="summary-sub">按单次调用平均</span>
          </article>
        </div>

        <section class="panel chart-panel">
          <header class="panel-head">
            <div>
              <h3>{{ chart.weekly ? '每周 Token' : '每日 Token' }}</h3>
              <p class="meta">
                近 {{ usage.days }} 天{{ chart.weekly ? ' · 按周聚合' : '' }} · 峰值
                {{ formatCompactNumber(dailyPeak) }} tokens
              </p>
            </div>
            <span v-if="hoverBar" class="hover-info">
              {{ barRange(hoverBar) }} · {{ hoverBar.calls }} 次 ·
              {{ hoverBar.totalTokens.toLocaleString('zh-CN') }} tokens
            </span>
            <span v-else class="meta">{{ chart.weekly ? '悬停查看某周' : '悬停查看某天' }}</span>
          </header>

          <p v-if="!dailyPeak" class="meta">该时间窗口内没有 token 消耗记录。</p>
          <div v-else class="chart-body">
            <div class="y-axis" aria-hidden="true">
              <span>{{ formatCompactNumber(chartMax) }}</span>
              <span>{{ formatCompactNumber(chartMax / 2) }}</span>
              <span>0</span>
            </div>
            <div class="chart-area">
              <div
                class="bars"
                role="img"
                :aria-label="`${chart.weekly ? '每周' : '每日'} Token 柱状图，近 ${usage.days} 天`"
              >
                <div class="grid-lines" aria-hidden="true">
                  <i />
                  <i />
                  <i />
                </div>
                <div
                  v-for="(bar, index) in bars"
                  :key="bar.startDate"
                  class="bar-col"
                  :class="{ active: hoverIndex === index }"
                  :title="`${barRange(bar)}：${bar.calls} 次调用，${bar.totalTokens.toLocaleString('zh-CN')} tokens`"
                  @mouseenter="hoverIndex = index"
                  @mouseleave="hoverIndex = null"
                >
                  <i class="bar" :style="{ height: barHeight(bar.totalTokens) }" />
                </div>
              </div>
              <div class="x-axis" aria-hidden="true">
                <span v-for="label in xLabels" :key="label">{{ label }}</span>
              </div>
            </div>
          </div>
        </section>

        <section v-if="usage.scenes.length" class="panel">
          <header class="panel-head">
            <div>
              <h3>按场景</h3>
              <p class="meta">{{ usage.scenes.length }} 个场景 · 按 token 降序</p>
            </div>
          </header>
          <ul class="breakdown-list">
            <li v-for="scene in usage.scenes" :key="scene.scene" class="breakdown-row">
              <div class="row-top">
                <span class="row-name">
                  {{ scene.label }}<code>{{ scene.scene }}</code>
                </span>
                <span class="row-tokens">{{ scene.totalTokens.toLocaleString('zh-CN') }} <small>tokens</small></span>
              </div>
              <div class="row-track">
                <i :style="{ width: shareWidth(scene.totalTokens, sceneMaxTokens) }" />
              </div>
              <div class="row-meta">
                <span>{{ scene.calls }} 次调用</span>
                <span>成功率 {{ percent(scene.successRate) }}</span>
                <span>平均 {{ formatDuration(scene.avgDurationMs) }}</span>
              </div>
            </li>
          </ul>
        </section>

        <section v-if="usage.models.length" class="panel">
          <header class="panel-head">
            <div>
              <h3>按模型</h3>
              <p class="meta">{{ usage.models.length }} 个模型 · 按 token 降序</p>
            </div>
          </header>
          <ul class="breakdown-list">
            <li
              v-for="model in usage.models"
              :key="`${model.providerKey}/${model.model}`"
              class="breakdown-row"
            >
              <div class="row-top">
                <span class="row-name">
                  {{ model.model || '未知模型' }}<code v-if="model.providerKey">{{ model.providerKey }}</code>
                </span>
                <span class="row-tokens">{{ model.totalTokens.toLocaleString('zh-CN') }} <small>tokens</small></span>
              </div>
              <div class="row-track models">
                <i :style="{ width: shareWidth(model.totalTokens, modelMaxTokens) }" />
              </div>
              <div class="row-meta">
                <span>{{ model.calls }} 次调用</span>
                <span>平均 {{ formatCompactNumber(model.calls ? Math.round(model.totalTokens / model.calls) : 0) }} tokens / 次</span>
              </div>
            </li>
          </ul>
        </section>
      </template>
    </template>
  </section>
</template>

<style scoped>
.usage {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.usage-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.usage-lead {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.65;
}

.usage-lead code {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--surface-muted);
  color: var(--text-2);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
}

.range-switch {
  display: inline-flex;
  flex: 0 0 auto;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface);
}

.range-switch button {
  height: 30px;
  padding: 0 12px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--text-3);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
  font-weight: 500;
  white-space: nowrap;
  transition: background var(--dur-1) var(--ease), color var(--dur-1) var(--ease);
}

.range-switch button:hover:not(:disabled) {
  color: var(--text);
  background: var(--surface-muted);
}

.range-switch button.active {
  background: var(--primary-soft);
  color: var(--primary);
  font-weight: 600;
}

.range-switch button:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.usage-empty {
  padding: 24px 18px;
  border: 1px dashed var(--border-strong);
  border-radius: var(--radius-card);
  background: var(--surface-muted);
  text-align: center;
}

.empty-title {
  margin: 0 0 4px;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 17px;
  font-weight: 600;
  line-height: 1.45;
}

.empty-title + .meta {
  font-size: var(--fs-sm);
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background: var(--surface);
  overflow: hidden;
}

.summary-card {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 14px 18px;
  border-top: 1px solid var(--border);
  border-right: 1px solid var(--border);
}

.summary-card:nth-child(1),
.summary-card:nth-child(2) {
  border-top: none;
}

.summary-card:nth-child(even) {
  border-right: none;
}

.summary-label {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.summary-value {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 26px;
  font-weight: 600;
  letter-spacing: -0.02em;
  line-height: 1.25;
  font-variant-numeric: lining-nums tabular-nums;
}

.summary-sub {
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.5;
}

/* 抽屉内面板用墨线分隔，不再套第二层浅底卡片 */
.panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 18px 0 2px;
  border-top: 1px solid var(--border);
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.panel-head h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-h2);
  font-weight: 600;
  letter-spacing: -0.01em;
}

.panel-head .meta {
  margin: 4px 0 0;
  font-size: var(--fs-sm);
  line-height: 1.55;
}

.hover-info {
  flex: 0 0 auto;
  padding-top: 2px;
  color: var(--primary);
  font-size: var(--fs-sm);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.chart-body {
  display: flex;
  gap: 10px;
}

.y-axis {
  display: flex;
  flex: 0 0 42px;
  flex-direction: column;
  justify-content: space-between;
  align-items: flex-end;
  height: 160px;
  padding-right: 2px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1;
  font-variant-numeric: tabular-nums;
}

.chart-area {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.bars {
  position: relative;
  display: flex;
  align-items: flex-end;
  gap: 2px;
  height: 160px;
}

.grid-lines {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  pointer-events: none;
}

.grid-lines i {
  display: block;
  height: 1px;
  background: var(--border);
  opacity: 0.85;
}

.bar-col {
  position: relative;
  z-index: 1;
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  align-items: flex-end;
}

.bar {
  display: block;
  width: 100%;
  border-radius: 3px 3px 1px 1px;
  background: var(--chart-1);
  opacity: 0.78;
  transition: opacity var(--dur-1) var(--ease), height var(--dur-2) var(--ease),
    background var(--dur-1) var(--ease);
}

.bar-col:hover .bar,
.bar-col.active .bar {
  opacity: 1;
  background: var(--primary);
}

.x-axis {
  display: flex;
  justify-content: space-between;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-variant-numeric: tabular-nums;
}

.breakdown-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.breakdown-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.row-top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
}

.row-name {
  display: inline-flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-name code {
  flex: 0 0 auto;
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
}

.row-tokens {
  flex: 0 0 auto;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.row-tokens small {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 400;
}

.row-track {
  height: 6px;
  border-radius: 999px;
  background: var(--surface-muted);
  overflow: hidden;
}

.row-track i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--chart-1);
  transition: width var(--dur-2) var(--ease);
}

.row-track.models i {
  background: var(--chart-2);
}

.row-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 2px 10px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-variant-numeric: tabular-nums;
}
</style>
