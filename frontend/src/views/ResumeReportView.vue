<script setup lang="ts">
/**
 * 分析报告页（纸墨 2.0 · 编辑台旗舰样板）：轮询状态、档案封面评分、批注式优劣势与改稿对照。
 * 页面自带返回入口与衬线标题，不再渲染 App 外壳的重复页标题。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  getAnalysis,
  getResume,
  triggerAnalysis,
  updateResumeSalary,
  type ResumeAnalysisStatus,
  type ResumeDetail,
} from '@/api/resumes'
import ReportContent from '@/components/report/ReportContent.vue'
import EmptyState from '@/components/EmptyState.vue'
import { openModelSettings } from '@/composables/useSettings'
import { formatDateTime } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const resumeId = Number(route.params.id)

const resume = ref<ResumeDetail | null>(null)
const analysis = ref<ResumeAnalysisStatus | null>(null)
const loading = ref(true)
const busy = ref(false)
const savingSalary = ref(false)
const error = ref('')
let timer: ReturnType<typeof setTimeout> | undefined
/** 加载序号：触发分析后让更早发出的加载响应失效。 */
let loadSeq = 0

const status = computed(() => analysis.value?.status ?? resume.value?.analyzeStatus ?? 'PENDING')
const report = computed(() => analysis.value?.report ?? null)
const running = computed(() => status.value === 'PROCESSING')
let disposed = false

const actionText = computed(() => {
  if (status.value === 'FAILED') {
    return '重试分析'
  }
  return status.value === 'COMPLETED' ? '重新分析' : '手动触发分析'
})

function isModelIssue(text: string | null | undefined): boolean {
  return /模型|Provider/.test(text ?? '')
}

/** 触发失败或任务失败由模型缺失引起时，直接给设置入口。 */
const modelSetupHint = computed(() =>
  isModelIssue(error.value)
  || isModelIssue(analysis.value?.error)
  || isModelIssue(resume.value?.analyzeError),
)

const statusText = computed(() => {
  switch (status.value) {
    case 'PROCESSING':
      return '分析中'
    case 'COMPLETED':
      return '已完成'
    case 'FAILED':
      return '失败'
    default:
      return '待分析'
  }
})

const statusTone = computed(() => {
  switch (status.value) {
    case 'COMPLETED':
      return 'success'
    case 'FAILED':
      return 'danger'
    case 'PROCESSING':
      return 'primary'
    default:
      return 'muted'
  }
})

function clearTimer(): void {
  if (timer) {
    clearTimeout(timer)
    timer = undefined
  }
}

async function load(): Promise<void> {
  const seq = ++loadSeq
  try {
    const [detail, current] = await Promise.all([getResume(resumeId), getAnalysis(resumeId)])
    if (disposed || seq !== loadSeq) {
      return
    }
    resume.value = detail
    analysis.value = current
    error.value = ''
  } catch (ex) {
    if (!disposed && seq === loadSeq) {
      error.value = ex instanceof Error ? ex.message : '加载失败'
    }
  } finally {
    if (!disposed && seq === loadSeq) {
      loading.value = false
      schedule()
    }
  }
}

function schedule(): void {
  clearTimer()
  if (!disposed && running.value) {
    timer = setTimeout(load, 2000)
  }
}

async function reanalyze(): Promise<void> {
  busy.value = true
  error.value = ''
  try {
    const next = await triggerAnalysis(resumeId)
    if (disposed) {
      return
    }
    // 让触发前发出的加载响应失效，避免旧 PENDING 覆盖 PROCESSING
    loadSeq += 1
    analysis.value = next
    schedule()
  } catch (ex) {
    if (!disposed) {
      error.value = ex instanceof Error ? ex.message : '触发分析失败'
    }
  } finally {
    busy.value = false
  }
}

/** 保存用户填写的薪资：null 表示清空用户值、展示回落为 LLM 提取值。 */
async function saveSalary(payload: {
  currentMonthlySalary: number | null
  expectedMonthlySalary: number | null
}): Promise<void> {
  savingSalary.value = true
  error.value = ''
  try {
    analysis.value = await updateResumeSalary(resumeId, payload)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存薪资失败'
  } finally {
    savingSalary.value = false
  }
}

/** 打印 / 存为 PDF：临时把文档标题设为简历名，浏览器默认文件名更可读。 */
function printReport(): void {
  const previous = document.title
  const base = resume.value?.fileName?.replace(/\.[^.]+$/, '') || '简历'
  document.title = `${base} · 分析报告`
  try {
    window.print()
  } finally {
    document.title = previous
  }
}

onMounted(load)
onBeforeUnmount(() => {
  disposed = true
  loadSeq += 1
  clearTimer()
})
</script>

<template>
  <div class="page report-page">
    <header class="report-head">
      <div class="head-main">
        <RouterLink to="/resumes" class="back">
          <svg
            viewBox="0 0 24 24"
            width="14"
            height="14"
            fill="none"
            stroke="currentColor"
            stroke-width="1.8"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M15 18l-6-6 6-6" />
          </svg>
          <span>简历中心</span>
        </RouterLink>
        <div class="title-row">
          <h1>{{ resume?.fileName || '粘贴文本简历' }}</h1>
          <span class="status" :class="statusTone">{{ statusText }}</span>
        </div>
        <p class="meta">
          上传于 {{ formatDateTime(resume?.createdAt) }}
          <template v-if="resume?.fileType"> · {{ resume.fileType }}</template>
          <template v-if="resume?.fileSize">
            · <span class="numeric">{{ (resume.fileSize / 1024).toFixed(0) }} KB</span>
          </template>
        </p>
      </div>
      <div class="head-actions">
        <button v-if="report" type="button" class="btn ghost print-btn" @click="printReport">
          打印 / 存为 PDF
        </button>
        <button type="button" class="btn primary" :disabled="busy || running" @click="reanalyze">
          {{ actionText }}
        </button>
      </div>
    </header>

    <div v-if="error" class="banner danger">
      <span>{{ error }}</span>
      <button v-if="modelSetupHint" type="button" class="link" @click="openModelSettings">打开模型设置</button>
    </div>

    <section v-if="loading" class="report-skeleton" aria-label="正在加载分析报告">
      <div class="sk-cover">
        <div class="sk sk-score" />
        <div class="sk-dims">
          <div v-for="n in 5" :key="n" class="sk sk-line" />
        </div>
      </div>
      <div class="sk-band">
        <div v-for="n in 5" :key="n" class="sk sk-cell" />
      </div>
      <div class="sk-columns">
        <div class="sk sk-panel" />
        <div class="sk sk-panel" />
      </div>
    </section>

    <EmptyState
      v-else-if="!resume"
      title="简历不存在"
      hint="它可能已被删除，返回列表重新上传。"
      action-label="返回简历列表"
      @action="router.push('/resumes')"
    />

    <section v-else-if="running" class="state-panel running" aria-live="polite">
      <span class="pulse" aria-hidden="true" />
      <div>
        <h3>正在分析这份简历</h3>
        <p>通常需要十几秒，本页会自动刷新，无需手动操作。</p>
      </div>
      <span class="state-progress" aria-hidden="true" />
    </section>

    <section v-else-if="status === 'FAILED'" class="state-panel failed">
      <div>
        <h3>分析失败</h3>
        <p>{{ analysis?.error || resume?.analyzeError || '未知原因' }}</p>
        <p class="retry-hint">已自动重试 {{ analysis?.retryCount ?? resume?.retryCount ?? 0 }} 次，可手动重试。</p>
      </div>
      <div class="failed-actions">
        <button v-if="modelSetupHint" type="button" class="btn ghost" @click="openModelSettings">打开模型设置</button>
        <button type="button" class="btn primary" :disabled="busy" @click="reanalyze">重试分析</button>
      </div>
    </section>

    <ReportContent
      v-else-if="report"
      :report="report"
      salary-editable
      :saving="savingSalary"
      @save-salary="saveSalary"
    />

    <EmptyState
      v-else
      title="暂无分析结果"
      hint="简历上传后会自动分析；若长时间停留在待分析，可在此手动触发（需先配置默认模型）。"
      action-label="手动触发分析"
      @action="reanalyze"
    />

    <p class="print-foot" aria-hidden="true">面后 AfterRound · 简历分析报告</p>
  </div>
</template>

<style scoped>
.report-page {
  gap: 32px;
}

.report-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 24px;
}

.head-main {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
  min-width: 0;
}

.back {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
  transition: color var(--dur-1) var(--ease);
}

.back:hover {
  color: var(--text);
}

.back svg {
  transition: transform var(--dur-1) var(--ease);
}

.back:hover svg {
  transform: translateX(-2px);
}

.title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 14px;
}

.title-row h1 {
  margin: 0;
  max-width: 820px;
  overflow-wrap: anywhere;
}

.head-actions {
  display: flex;
  gap: var(--space-2);
  flex: 0 0 auto;
  padding-top: 24px;
}

/* ---------- 运行 / 失败状态 ---------- */
.state-panel {
  position: relative;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding: 28px 32px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
  overflow: hidden;
}

.state-panel h3 {
  margin-bottom: 6px;
  font-size: var(--fs-h2);
  font-weight: 600;
}

.state-panel p {
  margin: 0;
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
}

.state-panel.failed {
  border-left: 3px solid var(--danger);
}

.state-panel.failed h3 {
  color: var(--danger);
}

.retry-hint {
  margin-top: 4px !important;
  color: var(--text-3) !important;
  font-size: var(--fs-sm) !important;
}

.failed-actions {
  display: flex;
  gap: var(--space-2);
  flex-wrap: wrap;
  flex: 0 0 auto;
}

.pulse {
  width: 9px;
  height: 9px;
  margin-top: 7px;
  flex: 0 0 9px;
  border-radius: 50%;
  background: var(--accent);
  animation: pulse 1.6s var(--ease) infinite;
}

.state-progress {
  position: absolute;
  left: 0;
  bottom: 0;
  width: 32%;
  height: 2px;
  border-radius: 2px;
  background: var(--accent);
  animation: progress-slide 1.4s var(--ease) infinite;
}

@keyframes pulse {
  0%,
  100% {
    opacity: 0.35;
  }
  50% {
    opacity: 1;
  }
}

@keyframes progress-slide {
  from {
    transform: translateX(-110%);
  }
  to {
    transform: translateX(420%);
  }
}

/* ---------- 骨架：贴合报告版式 ---------- */
.report-skeleton {
  display: flex;
  flex-direction: column;
  gap: 32px;
}

.sk {
  border-radius: 10px;
  background: linear-gradient(
    90deg,
    var(--surface-muted) 25%,
    var(--surface) 37%,
    var(--surface-muted) 63%
  );
  background-size: 400% 100%;
  animation: sk-shimmer 1.6s linear infinite;
}

.sk-cover {
  display: grid;
  grid-template-columns: 248px minmax(0, 1fr);
  gap: 40px;
  padding: 36px 40px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 16px;
}

.sk-score {
  height: 148px;
}

.sk-dims {
  display: grid;
  align-content: center;
  gap: 18px;
}

.sk-line {
  height: 30px;
}

.sk-band {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 24px;
  padding: 22px 0;
  border-top: 1px solid var(--border-strong);
  border-bottom: 1px solid var(--border-strong);
}

.sk-cell {
  height: 42px;
}

.sk-columns {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 40px;
}

.sk-panel {
  height: 220px;
  border-radius: var(--radius-card);
}

@keyframes sk-shimmer {
  from {
    background-position: 100% 0;
  }
  to {
    background-position: 0 0;
  }
}

.print-foot {
  display: none;
}

/* ---------- 打印 / 存为 PDF（P3-lite）：只保留报告抬头与正文 ---------- */
@media print {
  .report-page {
    gap: 16px;
  }

  .report-head {
    gap: 12px;
    padding-bottom: 12px;
    border-bottom: 1px solid var(--border-strong);
  }

  .head-main {
    gap: 6px;
  }

  .back,
  .head-actions,
  .banner {
    display: none !important;
  }

  .title-row h1 {
    max-width: none;
    font-size: 24px;
    line-height: 1.35;
  }

  .report-head .meta {
    color: var(--text-2);
    font-size: 13px;
  }

  .print-foot {
    display: block;
    margin: 4px 0 0;
    padding-top: 10px;
    border-top: 1px solid var(--border);
    color: var(--text-3);
    font-size: 13px;
    text-align: right;
  }
}
</style>
