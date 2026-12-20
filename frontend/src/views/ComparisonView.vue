<script setup lang="ts">
/**
 * 简历版本对比（F7）：手动选择两份已完成分析的简历，同步返回。
 * 分数、五维、优势短板与方向差异由后端本地计算；LLM 只生成一段点评，失败会降级。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  compareResumes,
  listResumes,
  type ResumeComparison,
  type ResumeListItem,
} from '@/api/resumes'
import EmptyState from '@/components/EmptyState.vue'
import { formatDateTime } from '@/utils/format'

const route = useRoute()
const router = useRouter()

const resumes = ref<ResumeListItem[]>([])
const loading = ref(true)
const comparing = ref(false)
const error = ref('')
const baseId = ref<number | null>(null)
const targetId = ref<number | null>(null)
const result = ref<ResumeComparison | null>(null)

const completed = computed(() => resumes.value.filter((item) => item.analyzeStatus === 'COMPLETED'))
const canCompare = computed(
  () => baseId.value != null && targetId.value != null && baseId.value !== targetId.value,
)
const maxDelta = computed(() =>
  result.value
    ? Math.max(1, ...result.value.dimensionDeltas.map((item) => Math.abs(item.delta)))
    : 1,
)

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const page = await listResumes(1, 100)
    resumes.value = page.items
    const queryBase = Number(route.query.base)
    const queryTarget = Number(route.query.target)
    const ids = completed.value.map((item) => item.id)
    baseId.value = ids.includes(queryBase) ? queryBase : ids[0] ?? null
    targetId.value = ids.includes(queryTarget)
      ? queryTarget
      : ids.find((id) => id !== baseId.value) ?? null
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '简历加载失败'
  } finally {
    loading.value = false
  }
}

async function run(): Promise<void> {
  if (!canCompare.value || baseId.value == null || targetId.value == null) {
    return
  }
  comparing.value = true
  error.value = ''
  try {
    result.value = await compareResumes(baseId.value, targetId.value)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '对比失败'
    result.value = null
  } finally {
    comparing.value = false
  }
}

function label(item: ResumeListItem): string {
  return `${item.fileName || `简历 #${item.id}`}${item.overallScore != null ? ` · ${item.overallScore} 分` : ''}`
}

function signed(value: number): string {
  return value > 0 ? `+${value}` : `${value}`
}

function deltaTone(value: number): string {
  if (value > 0) return 'up'
  if (value < 0) return 'down'
  return 'flat'
}

function back(): void {
  void router.push('/resumes')
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="head-main">
        <button type="button" class="back" @click="back">← 返回简历中心</button>
        <h1>简历版本对比</h1>
        <p class="lead">
          选择两份已完成分析的简历，查看分数、五维、优势短板与岗位方向的变化；点评由模型生成，失败时只展示本地对比。
        </p>
      </div>
    </header>

    <div v-if="error" class="banner danger">{{ error }}</div>

    <section v-if="loading" class="skeleton">
      <div class="skeleton-row tall" />
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </section>

    <EmptyState
      v-else-if="completed.length < 2"
      title="至少需要两份已完成分析的简历"
      hint="回到简历中心上传并等待分析完成，再回来对比。"
      action-label="返回简历中心"
      @action="back"
    />

    <template v-else>
      <section class="picker">
        <div class="field">
          <label class="field-label" for="compare-base">基准简历（较早版本）</label>
          <select id="compare-base" v-model="baseId" class="select" @change="result = null">
            <option v-for="item in completed" :key="item.id" :value="item.id">{{ label(item) }}</option>
          </select>
        </div>
        <div class="field">
          <label class="field-label" for="compare-target">对比简历（较新版本）</label>
          <select id="compare-target" v-model="targetId" class="select" @change="result = null">
            <option v-for="item in completed" :key="item.id" :value="item.id">{{ label(item) }}</option>
          </select>
        </div>
        <button type="button" class="btn primary compare-btn" :disabled="!canCompare || comparing" @click="run">
          {{ comparing ? '对比中…' : '开始对比' }}
        </button>
      </section>
      <p v-if="baseId != null && baseId === targetId" class="hint danger-text">
        基准简历与对比简历不能相同。
      </p>

      <template v-if="result">
        <div v-if="result.summary.promptVersionMismatch || result.summary.modelMismatch" class="banner warning">
          <span v-if="result.summary.modelMismatch">两份分析使用的模型不同；</span>
          <span v-if="result.summary.promptVersionMismatch">Prompt 版本不同（含一方未记录）；</span>
          结果仅供参考。
        </div>

        <section class="sides">
          <article class="side-card">
            <span class="side-tag">基准</span>
            <strong class="side-name">{{ result.base.fileName || `简历 #${result.base.resumeId}` }}</strong>
            <span class="side-score numeric">{{ result.base.overallScore }}</span>
            <p class="side-meta">{{ formatDateTime(result.base.analyzedAt) }}</p>
            <p class="side-meta">
              {{ result.base.llmProvider }} · {{ result.base.llmModel }}
              <template v-if="result.base.promptVersion"> · {{ result.base.promptVersion }}</template>
            </p>
          </article>
          <article class="side-card target">
            <span class="side-tag target">对比</span>
            <strong class="side-name">{{ result.target.fileName || `简历 #${result.target.resumeId}` }}</strong>
            <span class="side-score numeric">{{ result.target.overallScore }}</span>
            <p class="side-meta">{{ formatDateTime(result.target.analyzedAt) }}</p>
            <p class="side-meta">
              {{ result.target.llmProvider }} · {{ result.target.llmModel }}
              <template v-if="result.target.promptVersion"> · {{ result.target.promptVersion }}</template>
            </p>
          </article>
          <div class="delta-card">
            <span class="delta-label">总分变化</span>
            <span class="delta-value numeric" :class="deltaTone(result.overallScoreDelta)">
              {{ signed(result.overallScoreDelta) }}
            </span>
            <span class="delta-hint">对比 − 基准</span>
          </div>
        </section>

        <section class="card dims-card">
          <h3 class="card-title">五维变化</h3>
          <p class="hint">浅色为基准，深色为对比；右侧为差值。</p>
          <div class="dims">
            <div v-for="item in result.dimensionDeltas" :key="item.key" class="dim">
              <div class="dim-head">
                <span>{{ item.label }}</span>
                <span class="dim-values numeric">
                  {{ item.baseScore }} → {{ item.targetScore }}
                  <em :class="deltaTone(item.delta)">{{ signed(item.delta) }}</em>
                </span>
              </div>
              <div class="track">
                <div class="fill base" :style="{ width: `${item.baseScore}%` }" />
              </div>
              <div class="track">
                <div class="fill target" :style="{ width: `${item.targetScore}%` }" />
              </div>
            </div>
          </div>
        </section>

        <section class="changes">
          <article class="card change-card">
            <h3 class="card-title">优势变化</h3>
            <h4 class="up">新增</h4>
            <ul v-if="result.strengthsAdded?.length" class="plain">
              <li v-for="item in result.strengthsAdded ?? []" :key="item.quote">
                {{ item.quote }}<span v-if="item.comment"> · {{ item.comment }}</span>
              </li>
            </ul>
            <p v-else class="hint">没有新增优势</p>
            <h4 class="down">不再具备</h4>
            <ul v-if="result.strengthsRemoved?.length" class="plain">
              <li v-for="item in result.strengthsRemoved ?? []" :key="item.quote">{{ item.quote }}</li>
            </ul>
            <p v-else class="hint">没有减少的优势</p>
          </article>

          <article class="card change-card">
            <h3 class="card-title">短板变化</h3>
            <h4 class="down">新增短板</h4>
            <ul v-if="result.weaknessesAdded?.length" class="plain">
              <li v-for="item in result.weaknessesAdded ?? []" :key="item.quote">
                {{ item.quote }}<span v-if="item.comment"> · {{ item.comment }}</span>
              </li>
            </ul>
            <p v-else class="hint">没有新增短板</p>
            <h4 class="up">已消除</h4>
            <ul v-if="result.weaknessesRemoved?.length" class="plain">
              <li v-for="item in result.weaknessesRemoved ?? []" :key="item.quote">{{ item.quote }}</li>
            </ul>
            <p v-else class="hint">没有消除的短板</p>
          </article>

          <article class="card change-card">
            <h3 class="card-title">岗位方向变化</h3>
            <h4 class="up">新增方向</h4>
            <p v-if="result.directionsAdded?.length" class="chips">
              <span v-for="direction in result.directionsAdded ?? []" :key="direction" class="tag primary">{{ direction }}</span>
            </p>
            <p v-else class="hint">没有新增方向</p>
            <h4 class="down">不再推荐</h4>
            <p v-if="result.directionsRemoved?.length" class="chips">
              <span v-for="direction in result.directionsRemoved ?? []" :key="direction" class="tag">{{ direction }}</span>
            </p>
            <p v-else class="hint">没有移除的方向</p>
          </article>
        </section>

        <section class="card summary">
          <h3 class="card-title">改动点评</h3>
          <p v-if="result.summary.degraded" class="banner warning">
            模型点评生成失败{{ result.summary.degradeReason ? `：${result.summary.degradeReason}` : '' }}；本地对比结果仍然有效。
          </p>
          <p v-else-if="result.summary.content" class="summary-text">{{ result.summary.content }}</p>
          <p v-else class="hint">本次没有生成点评。</p>
        </section>

        <p class="max-delta-hint">五维最大变化幅度：{{ maxDelta }} 分</p>
      </template>
    </template>
  </div>
</template>

<style scoped>
.page {
  gap: 24px;
}

.head-main {
  min-width: 0;
}

.back {
  align-self: flex-start;
  padding: 0;
  border: none;
  background: none;
  color: var(--text-3);
  font-size: var(--fs-sm);
  cursor: pointer;
  transition: color var(--dur-1) var(--ease);
}

.back:hover {
  color: var(--primary);
}

.head-main h1 {
  margin: 8px 0 0;
  color: var(--text);
  line-height: 1.25;
}

.head-main .lead {
  margin: 6px 0 0;
  line-height: 1.7;
}

.skeleton-row.tall {
  height: 120px;
}

.picker {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) auto;
  align-items: end;
  gap: 12px 14px;
  padding: 20px 24px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.compare-btn {
  height: 36px;
}

.hint {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.hint.danger-text {
  color: var(--danger);
  font-weight: 500;
}

.sides {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) 200px;
  gap: 14px;
}

.side-card,
.delta-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 20px 22px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.side-tag {
  align-self: flex-start;
  margin-bottom: 6px;
  padding: 1px 8px;
  border-radius: var(--radius-tag);
  background: var(--surface-muted);
  color: var(--text-2);
  font-size: var(--fs-sm);
  font-weight: 500;
  line-height: 1.6;
}

.side-tag.target {
  background: var(--primary-soft);
  color: var(--primary);
}

.side-name {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  line-height: 1.45;
  letter-spacing: -0.01em;
  overflow-wrap: anywhere;
}

.side-score {
  margin-top: 6px;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 40px;
  font-weight: 600;
  line-height: 1.05;
  letter-spacing: -0.02em;
  font-variant-numeric: lining-nums tabular-nums;
}

.side-meta {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.55;
}

.side-card.target .side-score {
  color: var(--primary);
}

.delta-card {
  justify-content: center;
  align-items: flex-start;
  background: var(--surface-muted);
  border-color: var(--border);
  box-shadow: none;
}

.delta-label {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.delta-value {
  margin-top: 4px;
  font-family: var(--font-serif);
  font-size: 56px;
  font-weight: 600;
  line-height: 1;
  letter-spacing: -0.03em;
  font-variant-numeric: lining-nums tabular-nums;
}

.delta-hint {
  margin-top: 6px;
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.up {
  color: var(--success);
}

.down {
  color: var(--danger);
}

.flat {
  color: var(--text-3);
}

.card {
  padding: 24px 26px;
}

.card .card-title {
  margin: 0 0 8px;
}

.card h4 {
  margin: 16px 0 6px;
  font-size: var(--fs-sm);
  font-weight: 600;
}

.card h4:first-of-type {
  margin-top: 10px;
}

.dims {
  display: flex;
  flex-direction: column;
  gap: 18px;
  margin-top: 16px;
}

.dim {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.dim-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 12px;
  color: var(--text-2);
  font-size: var(--fs-sm);
}

.dim-values {
  color: var(--text);
  font-weight: 500;
}

.dim-values em {
  margin-left: 8px;
  font-style: normal;
  font-weight: 600;
}

.track {
  height: 6px;
  border-radius: 999px;
  background: var(--surface-muted);
  overflow: hidden;
}

.fill {
  height: 100%;
  border-radius: 999px;
  transition: width var(--dur-3) var(--ease);
}

.fill.base {
  background: var(--border-strong);
}

.fill.target {
  background: var(--primary);
}

.changes {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}

.change-card {
  padding: 22px 24px;
}

.plain {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.7;
}

.plain li {
  position: relative;
  padding-left: 12px;
}

.plain li::before {
  content: '·';
  position: absolute;
  left: 0;
  color: var(--text-3);
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0;
}

.summary .summary-text {
  margin: 4px 0 0;
  max-width: var(--measure-read);
  padding: 4px 0 4px 14px;
  border-left: 2px solid var(--accent);
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 16px;
  font-weight: 500;
  line-height: 1.8;
  white-space: pre-wrap;
}

.summary .banner {
  margin-top: 4px;
}

.max-delta-hint {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
}
</style>

