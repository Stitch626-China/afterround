<script setup lang="ts">
/**
 * 分析报告内容（纸墨 2.0 · 编辑台样板）：
 * 档案封面评分 → 无卡信息带 → 批注式优劣势 → 改稿式优化对照 → 方向索引。
 * 传入 salaryEditable 时可在基本信息区修改薪资，用户值优先于 LLM 提取值。
 */
import { computed, ref, watch } from 'vue'
import type { ResumeAnalysisReport } from '@/api/resumes'
import ScoreBar from './ScoreBar.vue'

const props = defineProps<{
  report: ResumeAnalysisReport
  salaryEditable?: boolean
  saving?: boolean
}>()

const emit = defineEmits<{
  (event: 'save-salary', payload: { currentMonthlySalary: number | null; expectedMonthlySalary: number | null }): void
}>()

const editingSalary = ref(false)
const currentInput = ref<number | string | null>(null)
const expectedInput = ref<number | string | null>(null)

/** 从现有五维分数中提炼事实性的阅读线索，不引入额外模型判断。 */
const dimensionHighlights = computed(() => {
  const dimensions = props.report.dimensions ?? []
  if (!dimensions.length) return []
  const sorted = [...dimensions].sort((a, b) => b.score - a.score)
  const best = sorted[0]
  const weakest = sorted[sorted.length - 1]
  const rows = [{ label: '最高', name: best.label, score: best.score }]
  if (dimensions.length > 1) {
    rows.push({ label: '待补强', name: weakest.label, score: weakest.score })
  }
  return rows
})

const strengthCount = computed(() => props.report.strengths?.length ?? 0)
const weaknessCount = computed(() => props.report.weaknesses?.length ?? 0)
const suggestionCount = computed(() => props.report.suggestions?.length ?? 0)
const directionCount = computed(() => props.report.careerDirections?.length ?? 0)

function years(value?: number | null): string {
  return value == null ? '—' : `${value} 年`
}

function money(value?: number | null): string {
  return value == null ? '未填写' : `¥${value.toLocaleString('zh-CN')}/月`
}

/** 空输入或非法值统一转为 null（后端按「未填写」处理）。 */
function normalize(value: number | string | null | undefined): number | null {
  if (value === '' || value == null) return null
  const parsed = Number(value)
  return Number.isFinite(parsed) ? Math.max(0, Math.trunc(parsed)) : null
}

function beginEditSalary(): void {
  currentInput.value = props.report.basicInfo?.currentMonthlySalary ?? null
  expectedInput.value = props.report.basicInfo?.expectedMonthlySalary ?? null
  editingSalary.value = true
}

function cancelSalary(): void {
  editingSalary.value = false
}

function submitSalary(): void {
  emit('save-salary', {
    currentMonthlySalary: normalize(currentInput.value),
    expectedMonthlySalary: normalize(expectedInput.value),
  })
}

// 保存结束（无论成败）回到展示态；失败信息由父组件错误横幅承担。
watch(() => props.saving, (now, before) => {
  if (before && !now) {
    editingSalary.value = false
  }
})
</script>

<template>
  <div class="report">
    <!-- 档案封面：总分是整页唯一主数字，五维条按顺序展开 -->
    <section class="cover" aria-label="综合评分概览">
      <div class="cover-score">
        <p class="cover-kicker">综合评分</p>
        <div class="cover-number">
          <span class="overall-score num-hero">{{ report.overallScore }}</span>
          <span class="overall-max">/ 100</span>
        </div>
        <p class="overall-note">五维加权 · 满分 100</p>
        <div v-if="dimensionHighlights.length" class="cover-lead">
          <p v-for="item in dimensionHighlights" :key="item.label" class="cover-lead-row">
            <span class="cover-lead-label">{{ item.label }}</span>
            <span class="cover-lead-name">{{ item.name }}</span>
            <span class="cover-lead-score numeric">{{ item.score }}</span>
          </p>
        </div>
      </div>
      <div class="cover-dims">
        <ScoreBar
          v-for="(dimension, index) in report.dimensions"
          :key="dimension.key"
          :label="dimension.label"
          :score="dimension.score"
          :weight="dimension.weight"
          :delay="index * 70"
        />
      </div>
    </section>

    <!-- 基本信息：无卡信息带，用上下墨线与页面分隔 -->
    <section v-if="report.basicInfo" class="meta-band" aria-label="基本信息">
      <div class="meta-grid">
        <div class="basic-item">
          <span class="basic-label">姓名</span>
          <span class="basic-value">{{ report.basicInfo.name || '—' }}</span>
        </div>
        <div class="basic-item">
          <span class="basic-label">工作年限</span>
          <span class="basic-value numeric">{{ years(report.basicInfo.yearsOfExperience) }}</span>
        </div>
        <div class="basic-item">
          <span class="basic-label">技术方向</span>
          <span class="basic-value">{{ report.basicInfo.techDirection || '—' }}</span>
        </div>
        <div class="basic-item">
          <span class="basic-label">当前月薪</span>
          <span class="basic-value numeric">{{ money(report.basicInfo.currentMonthlySalary) }}</span>
        </div>
        <div class="basic-item">
          <span class="basic-label">期望月薪</span>
          <span class="basic-value numeric">{{ money(report.basicInfo.expectedMonthlySalary) }}</span>
        </div>
      </div>

      <div v-if="salaryEditable" class="salary-zone">
        <template v-if="editingSalary">
          <div class="salary-edit">
            <label class="field salary-field">
              <span class="field-label">当前月薪（元）</span>
              <input
                v-model.number="currentInput"
                class="input salary-input numeric"
                type="number"
                min="0"
                max="1000000"
                :disabled="saving"
              />
            </label>
            <label class="field salary-field">
              <span class="field-label">期望月薪（元）</span>
              <input
                v-model.number="expectedInput"
                class="input salary-input numeric"
                type="number"
                min="0"
                max="1000000"
                :disabled="saving"
              />
            </label>
            <div class="salary-buttons">
              <button type="button" class="btn primary quiet" :disabled="saving" @click="submitSalary">
                {{ saving ? '保存中…' : '保存' }}
              </button>
              <button type="button" class="btn ghost quiet" :disabled="saving" @click="cancelSalary">
                取消
              </button>
            </div>
          </div>
        </template>
        <button v-else type="button" class="link edit-salary" @click="beginEditSalary">修改薪资</button>
      </div>
    </section>

    <!-- 优势 / 短板：左右批注栏，不再套卡片 -->
    <div class="evidence-grid">
      <section class="evidence-col strengths">
        <header class="section-head">
          <h3 class="section-title">优势</h3>
          <span v-if="strengthCount" class="section-meta numeric">{{ strengthCount }} 条</span>
        </header>
        <ul v-if="strengthCount" class="quote-list">
          <li v-for="(item, index) in report.strengths" :key="index" class="quote">
            <p class="quote-text">“{{ item.quote }}”</p>
            <p class="quote-comment">{{ item.comment }}</p>
          </li>
        </ul>
        <p v-else class="empty-line">暂无</p>
      </section>

      <section class="evidence-col weaknesses">
        <header class="section-head">
          <h3 class="section-title">短板</h3>
          <span v-if="weaknessCount" class="section-meta numeric">{{ weaknessCount }} 条</span>
        </header>
        <ul v-if="weaknessCount" class="quote-list">
          <li v-for="(item, index) in report.weaknesses" :key="index" class="quote">
            <p class="quote-text">“{{ item.quote }}”</p>
            <p class="quote-comment">{{ item.comment }}</p>
          </li>
        </ul>
        <p v-else class="empty-line">暂无</p>
      </section>
    </div>

    <!-- 优化建议：原句与改写并排的改稿纸 -->
    <section class="sheet suggestions">
      <header class="section-head sheet-head">
        <h3 class="section-title">优化建议</h3>
        <span v-if="suggestionCount" class="section-meta numeric">{{ suggestionCount }} 处可改写</span>
      </header>
      <ul v-if="suggestionCount" class="suggestions">
        <li v-for="(item, index) in report.suggestions" :key="index" class="suggestion">
          <div class="diff-grid">
            <div class="diff-col">
              <span class="diff-label">原句</span>
              <p class="original">{{ item.original }}</p>
            </div>
            <div class="diff-col improved-col">
              <span class="diff-label improved-label">改写</span>
              <p class="improved">{{ item.improved }}</p>
            </div>
          </div>
          <p v-if="item.reason" class="reason">
            <span class="reason-label">为什么</span>
            <span>{{ item.reason }}</span>
          </p>
        </li>
      </ul>
      <p v-else class="empty-line">暂无</p>
    </section>

    <!-- 岗位方向推荐：无卡索引，细线分栏 -->
    <section class="directions-section">
      <header class="section-head">
        <h3 class="section-title">岗位方向推荐</h3>
        <span v-if="directionCount" class="section-meta numeric">{{ directionCount }} 个方向</span>
      </header>
      <p class="directions-note">
        方向在分析时参考岗位库在招行情（岗位名、高频技能、薪资分布），手动录入岗位不计入市场统计。
      </p>
      <div v-if="directionCount" class="directions">
        <article v-for="(item, index) in report.careerDirections" :key="index" class="direction">
          <h4 class="direction-title">{{ item.direction }}</h4>
          <p class="direction-reason">{{ item.matchReason }}</p>
          <div v-if="item.skillGaps?.length" class="direction-meta">
            <span class="meta-label">技能差距</span>
            <span class="meta-values warning-text">{{ item.skillGaps.join(' · ') }}</span>
          </div>
          <div v-if="item.interviewFocus?.length" class="direction-meta">
            <span class="meta-label">面试重点</span>
            <span class="meta-values">{{ item.interviewFocus.join(' · ') }}</span>
          </div>
        </article>
      </div>
      <p v-else class="empty-line">暂无</p>
    </section>
  </div>
</template>

<style scoped>
.report {
  display: flex;
  flex-direction: column;
  gap: 36px;
}

/* ---------- 封面评分 ---------- */
.cover {
  position: relative;
  display: grid;
  grid-template-columns: 248px minmax(0, 1fr);
  padding: 36px 40px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 16px;
  box-shadow: var(--shadow-rest);
}

.cover-score {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 8px;
  padding-right: 36px;
  border-right: 1px solid var(--border);
}

.cover-kicker {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0;
  color: var(--text-2);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.cover-kicker::before {
  content: '';
  width: 20px;
  height: 2px;
  flex: 0 0 20px;
  border-radius: 2px;
  background: var(--accent);
}

.cover-number {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.overall-score {
  color: var(--text);
}

.overall-max {
  color: var(--text-3);
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 500;
  letter-spacing: 0;
}

.overall-note {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.cover-lead {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 10px 0 0;
  padding-top: 12px;
  border-top: 1px solid var(--border);
}

.cover-lead-row {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin: 0;
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.cover-lead-label {
  flex: 0 0 44px;
  color: var(--text-3);
}

.cover-lead-name {
  color: var(--text-2);
}

.cover-lead-score {
  margin-left: auto;
  color: var(--text);
  font-weight: 600;
}

.cover-dims {
  display: grid;
  align-content: center;
  gap: 18px;
  padding-left: 40px;
}

/* ---------- 基本信息带 ---------- */
.meta-band {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 20px 32px;
  padding: 22px 0;
  border-top: 1px solid var(--border-strong);
  border-bottom: 1px solid var(--border-strong);
}

.meta-grid {
  flex: 1 1 720px;
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 24px;
}

.basic-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.basic-label {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.basic-value {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 500;
  line-height: 1.55;
}

.salary-zone {
  margin-left: auto;
}

.edit-salary {
  line-height: 36px;
}

.salary-edit {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 12px;
}

.salary-field {
  width: 132px;
}

.salary-input {
  width: 132px;
}

.salary-buttons {
  display: flex;
  align-items: center;
  gap: 8px;
}

/* ---------- 通用区块头 ---------- */
.section-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 16px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--border-strong);
}

.section-title {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--fs-title-lg);
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: -0.01em;
  color: var(--text);
}

.section-title::before {
  content: '';
  width: 18px;
  height: 2px;
  flex: 0 0 18px;
  border-radius: 2px;
  background: var(--border-strong);
}

.strengths .section-title::before {
  background: var(--success);
}

.weaknesses .section-title::before {
  background: var(--warning);
}

.suggestions .section-title::before {
  background: var(--accent);
}

.directions-section .section-title::before {
  background: var(--primary);
}

.section-meta {
  color: var(--text-3);
  font-size: var(--fs-sm);
  white-space: nowrap;
}

.empty-line {
  margin: 20px 0 0;
  color: var(--text-3);
  font-size: var(--fs-body);
}

/* ---------- 优势 / 短板 ---------- */
.evidence-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
}

.evidence-col {
  min-width: 0;
  padding: 0 40px;
}

.evidence-col:first-child {
  padding-left: 0;
  border-right: 1px solid var(--border);
}

.evidence-col:last-child {
  padding-right: 0;
}

.quote-list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.quote {
  padding: 22px 0;
  border-bottom: 1px solid var(--border);
}

.quote:last-child {
  padding-bottom: 0;
  border-bottom: none;
}

.quote-text {
  margin: 0;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 16px;
  font-weight: 500;
  line-height: 1.75;
  letter-spacing: -0.005em;
  text-wrap: pretty;
}

.quote-comment {
  margin: 10px 0 0;
  padding-left: 14px;
  border-left: 2px solid var(--border-strong);
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
}

/* ---------- 优化建议：改稿纸 ---------- */
.sheet {
  padding: 32px 36px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 16px;
  box-shadow: var(--shadow-rest);
}

.suggestions {
  list-style: none;
  margin: 0;
  padding: 0;
}

.suggestion {
  padding: 24px 0;
  border-bottom: 1px solid var(--border);
}

.suggestion:last-child {
  padding-bottom: 0;
  border-bottom: none;
}

.diff-grid {
  display: grid;
  grid-template-columns: minmax(0, 0.85fr) minmax(0, 1.35fr);
  gap: 32px;
  align-items: start;
}

.diff-col {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.diff-label {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.improved-col {
  padding-left: 28px;
  border-left: 1px solid var(--border);
}

.improved-label {
  color: var(--success);
}

.original {
  margin: 0;
  padding-left: 16px;
  border-left: 2px solid var(--border-strong);
  color: var(--text-3);
  font-size: var(--fs-body);
  line-height: 1.8;
  text-decoration: line-through;
  text-decoration-color: var(--text-3);
  text-decoration-thickness: 1px;
}

.improved {
  margin: 0;
  padding-left: 16px;
  border-left: 2px solid var(--success);
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 16px;
  font-weight: 500;
  line-height: 1.8;
  text-wrap: pretty;
}

.reason {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
  margin: 14px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.7;
}

.reason-label {
  color: var(--text-2);
  font-weight: 500;
}

/* ---------- 岗位方向推荐 ---------- */
.directions-note {
  margin: 14px 0 0;
  max-width: 760px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.65;
}

.directions {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

.direction {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  padding: 24px 32px 0;
  border-left: 1px solid var(--border);
}

.direction:first-child {
  padding-left: 0;
  border-left: none;
}

.direction:last-child {
  padding-right: 0;
}

.direction-title {
  margin: 0;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: -0.01em;
}

.direction-reason {
  margin: 0;
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
}

.direction-meta {
  display: grid;
  grid-template-columns: 64px minmax(0, 1fr);
  gap: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--border);
  font-size: var(--fs-sm);
  line-height: 1.65;
}

.meta-label {
  color: var(--text-3);
}

.meta-values {
  color: var(--text-2);
}

.warning-text {
  color: var(--warning);
}

/* ---------- 打印 / 存为 PDF（P3-lite）：A4 单栏紧凑排版 ---------- */
@media print {
  .report {
    gap: 20px;
  }

  .cover {
    grid-template-columns: 190px minmax(0, 1fr);
    padding: 18px 22px;
    border-radius: 0;
    box-shadow: none;
    break-inside: avoid;
  }

  .cover-score {
    gap: 4px;
    padding-right: 22px;
  }

  .cover .overall-score {
    font-size: 64px;
  }

  .overall-max {
    font-size: 15px;
  }

  .cover-dims {
    gap: 10px;
    padding-left: 22px;
  }

  .cover-lead {
    gap: 2px;
    margin-top: 4px;
    padding-top: 8px;
  }

  .meta-band {
    gap: 12px 20px;
    padding: 12px 0;
    break-inside: avoid;
  }

  .meta-grid {
    flex: 1 1 100%;
    grid-template-columns: repeat(5, minmax(0, 1fr));
    gap: 12px;
  }

  .salary-zone {
    display: none;
  }

  .section-head {
    padding-bottom: 8px;
  }

  .section-title {
    font-size: 18px;
  }

  .evidence-grid {
    break-inside: avoid;
  }

  .evidence-col {
    padding: 0 20px;
  }

  .quote {
    padding: 12px 0;
    break-inside: avoid;
  }

  .quote-text {
    font-size: 14px;
    line-height: 1.65;
  }

  .quote-comment {
    margin-top: 6px;
    padding-left: 10px;
    font-size: 13px;
    line-height: 1.6;
  }

  .sheet {
    padding: 18px 22px;
    border-radius: 0;
    box-shadow: none;
  }

  .suggestion {
    padding: 14px 0;
    break-inside: avoid;
  }

  .diff-grid {
    gap: 18px;
  }

  .improved-col {
    padding-left: 18px;
  }

  .original,
  .improved {
    padding-left: 10px;
    font-size: 14px;
    line-height: 1.7;
  }

  .reason {
    margin-top: 8px;
    font-size: 13px;
  }

  .directions-section {
    break-inside: avoid;
  }

  .directions-note {
    margin-top: 8px;
    font-size: 13px;
  }

  .directions {
    grid-template-columns: 1fr;
  }

  .direction {
    gap: 6px;
    padding: 12px 0 0;
    border-top: 1px solid var(--border);
    border-left: none;
    break-inside: avoid;
  }

  .direction:first-child {
    padding-top: 12px;
    border-top: none;
  }

  .direction-title {
    font-size: 16px;
  }

  .direction-reason {
    font-size: 13px;
    line-height: 1.65;
  }

  .direction-meta {
    gap: 8px;
    padding-top: 8px;
    font-size: 13px;
  }
}
</style>
