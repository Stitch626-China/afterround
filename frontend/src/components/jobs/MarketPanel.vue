<script setup lang="ts">
/**
 * 行情洞察（FR2.4）：基于已解析完成的 JD 实时聚合，不落快照。
 * 技能词频取 Top20；薪资按中位数分桶；经验与方向按原文统计（契约明确不归一化）。
 */
import { computed, onMounted, ref } from 'vue'
import { getMarketInsights, type CountItem, type JobMarketInsights, type SkillCountItem } from '@/api/jobs'
import EmptyState from '@/components/EmptyState.vue'
import { formatDateTime } from '@/utils/format'

const data = ref<JobMarketInsights | null>(null)
const loading = ref(true)
const error = ref('')

const empty = computed(() => !loading.value && (!data.value || data.value.sampleSize === 0))

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    data.value = await getMarketInsights()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '行情加载失败'
  } finally {
    loading.value = false
  }
}

function maxOf(items: Array<{ count: number }>): number {
  return items.reduce((max, item) => Math.max(max, item.count), 0)
}

function pct(count: number, max: number): number {
  return max > 0 ? Math.round((count / max) * 100) : 0
}

function barStyle(count: number, max: number, index: number): Record<string, string> {
  return {
    width: `${pct(count, max)}%`,
    animationDelay: `${Math.min(index, 12) * 24}ms`,
  }
}

function skillRows(): SkillCountItem[] {
  return data.value?.skillTop ?? []
}

function top(items: CountItem[], size = 10): CountItem[] {
  return items.slice(0, size)
}

onMounted(load)
</script>

<template>
  <section class="market">
    <header class="market-head">
      <p class="lead">
        基于已解析完成的 JD 实时统计；导入或删除岗位后结果立即变化。
      </p>
      <div class="head-actions">
        <span v-if="data" class="meta numeric">
          样本 {{ data.sampleSize }} 份 · {{ formatDateTime(data.generatedAt) }}
        </span>
        <button type="button" class="btn ghost" :disabled="loading" @click="load">刷新</button>
      </div>
    </header>

    <div v-if="error" class="banner danger">{{ error }}</div>

    <div v-if="loading" class="skeleton">
      <div class="skeleton-row tall" />
      <div class="skeleton-row tall" />
    </div>

    <EmptyState
      v-else-if="empty"
      title="还没有可统计的 JD"
      hint="先在「岗位列表」导入 JD 并等待解析完成，行情会自动汇总技能、薪资与方向分布。"
    />

    <div v-else class="market-grid">
      <article class="card market-card span-main">
        <div class="card-head">
          <h3 class="card-title">技能词频 Top {{ Math.min(20, skillRows().length) }}</h3>
          <span class="meta">必备与加分合并，小写归一后统计</span>
        </div>
        <ul v-if="skillRows().length" class="metric-list two-col">
          <li v-for="(item, index) in skillRows()" :key="item.skill" class="metric-row">
            <div class="metric-top">
              <span class="metric-name">{{ item.skill }}</span>
              <strong class="metric-value numeric">{{ item.count }}</strong>
            </div>
            <div class="bar">
              <div
                class="bar-fill chart-1"
                :style="barStyle(item.count, maxOf(skillRows()), index)"
              />
            </div>
          </li>
        </ul>
        <p v-else class="empty-line">还没有解析出技能关键词。</p>
      </article>

      <div class="market-side">
        <article class="card market-card">
          <div class="card-head">
            <h3 class="card-title">薪资分布</h3>
            <span class="meta">按 (下限 + 上限) / 2 分桶，缺失薪资不参与</span>
          </div>
          <ul v-if="(data?.salaryDistribution ?? []).length" class="metric-list">
            <li
              v-for="(item, index) in data?.salaryDistribution ?? []"
              :key="item.label"
              class="metric-row"
            >
              <div class="metric-top">
                <span class="metric-name">{{ item.label }}</span>
                <strong class="metric-value numeric">{{ item.count }}</strong>
              </div>
              <div class="bar">
                <div
                  class="bar-fill chart-2"
                  :style="barStyle(item.count, maxOf(data?.salaryDistribution ?? []), index)"
                />
              </div>
            </li>
          </ul>
          <p v-else class="empty-line">暂无薪资分布数据。</p>
        </article>

        <article class="card market-card">
          <div class="card-head">
            <h3 class="card-title">经验要求分布</h3>
            <span class="meta">按 JD 原文统计，同义写法分别计数</span>
          </div>
          <ul v-if="top(data?.experienceDistribution ?? []).length" class="metric-list">
            <li
              v-for="(item, index) in top(data?.experienceDistribution ?? [])"
              :key="item.label"
              class="metric-row"
            >
              <div class="metric-top">
                <span class="metric-name">{{ item.label }}</span>
                <strong class="metric-value numeric">{{ item.count }}</strong>
              </div>
              <div class="bar">
                <div
                  class="bar-fill chart-4"
                  :style="barStyle(item.count, maxOf(data?.experienceDistribution ?? []), index)"
                />
              </div>
            </li>
          </ul>
          <p v-else class="empty-line">没有解析出经验要求</p>
        </article>

        <article class="card market-card">
          <div class="card-head">
            <h3 class="card-title">岗位方向分布</h3>
            <span class="meta">按岗位名原文取 Top 10</span>
          </div>
          <ul v-if="top(data?.directionDistribution ?? []).length" class="metric-list">
            <li
              v-for="(item, index) in top(data?.directionDistribution ?? [])"
              :key="item.label"
              class="metric-row"
            >
              <div class="metric-top">
                <span class="metric-name">{{ item.label }}</span>
                <strong class="metric-value numeric">{{ item.count }}</strong>
              </div>
              <div class="bar">
                <div
                  class="bar-fill chart-5"
                  :style="barStyle(item.count, maxOf(data?.directionDistribution ?? []), index)"
                />
              </div>
            </li>
          </ul>
          <p v-else class="empty-line">没有解析出岗位方向</p>
        </article>
      </div>
    </div>
  </section>
</template>

<style scoped>
.market {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.market-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
}

.head-actions {
  display: flex;
  align-items: center;
  gap: var(--space-3);
}

.skeleton-row.tall {
  height: 180px;
}

.market-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.market-side {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.market-card {
  min-width: 0;
  padding: 24px 26px;
}

.market-card .card-head {
  align-items: flex-start;
  margin-bottom: 8px;
}

.market-card .card-head .meta {
  max-width: 280px;
  text-align: right;
  line-height: 1.5;
}

.metric-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.metric-list.two-col {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 32px;
}

.metric-row {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 11px 0;
  border-bottom: 1px solid var(--border);
}

.metric-row:first-child {
  padding-top: 4px;
}

.metric-row:last-child {
  padding-bottom: 0;
  border-bottom: none;
}

.metric-list.two-col .metric-row:nth-last-child(-n + 2) {
  padding-bottom: 0;
  border-bottom: none;
}

.metric-top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
}

.metric-name {
  min-width: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 500;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.metric-value {
  flex: 0 0 auto;
  color: var(--text-2);
  font-size: var(--fs-body);
  font-weight: 600;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}

.bar {
  height: 6px;
  border-radius: 999px;
  background: var(--bg);
  overflow: hidden;
}

.bar-fill {
  height: 100%;
  border-radius: 999px;
  transform-origin: left center;
  animation: grow-bar 640ms var(--ease) both;
}

.bar-fill.chart-1 {
  background: var(--chart-1);
}

.bar-fill.chart-2 {
  background: var(--chart-2);
}

.bar-fill.chart-4 {
  background: var(--chart-4);
}

.bar-fill.chart-5 {
  background: var(--chart-5);
}

.empty-line {
  margin: 12px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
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
