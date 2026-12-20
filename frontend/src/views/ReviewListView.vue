<script setup lang="ts">
/**
 * 真实面试复盘列表（F4）：录音 / 转写文本 / 手动笔记三种输入，异步转写与分析，失败可重试。
 * 状态轮询只在存在处理中的记录时开启，离开页面即清理。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  analyzeReviewSession,
  createReviewSession,
  deleteReviewSession,
  listReviewSessions,
  transcribeReviewSession,
  type InterviewFormat,
  type InterviewRoundType,
  type ReviewInputType,
  type ReviewSessionListItem,
  type ReviewStatus,
} from '@/api/reviews'
import { listJobApplications, type JobApplicationListItem } from '@/api/applications'
import { listCompanies, listJobPositions, type Company, type JobPositionListItem } from '@/api/jobs'
import { listResumes, type ResumeListItem } from '@/api/resumes'
import EmptyState from '@/components/EmptyState.vue'
import DateTimeField from '@/components/DateTimeField.vue'
import SegmentedTabs from '@/components/SegmentedTabs.vue'
import ImprovementBoardView from '@/views/ImprovementBoardView.vue'
import { formatDateTime } from '@/utils/format'
import {
  FORMATS,
  FORMAT_TEXT,
  INPUT_TYPES,
  INPUT_TYPE_TEXT,
  REVIEW_STATUS_TEXT,
  REVIEW_STATUS_TONE,
  ROUND_TYPES,
  ROUND_TYPE_TEXT,
  isProcessing,
} from '@/utils/review'

const route = useRoute()
const router = useRouter()
const TAB_KEYS = ['list', 'improvements'] as const
type ReviewTab = (typeof TAB_KEYS)[number]
const TABS = [
  { key: 'list', label: '复盘列表' },
  { key: 'improvements', label: '改进看板' },
]
const queryTab = typeof route.query.tab === 'string' ? route.query.tab : ''
const tab = ref<string>(TAB_KEYS.includes(queryTab as ReviewTab) ? queryTab : 'list')

const items = ref<ReviewSessionListItem[]>([])
const applications = ref<JobApplicationListItem[]>([])
const jobs = ref<JobPositionListItem[]>([])
const companies = ref<Company[]>([])
const companySuggestions = ref<Company[]>([])
let companyTimer: ReturnType<typeof setTimeout> | undefined
const resumes = ref<ResumeListItem[]>([])
const total = ref(0)
const page = ref(1)
const size = 20
const loading = ref(true)
const saving = ref(false)
const error = ref('')
const notice = ref('')
const statusFilter = ref<ReviewStatus | ''>('')
const keyword = ref('')
const formOpen = ref(false)
const confirmId = ref<number | null>(null)
const sourceMode = ref<'JOB' | 'QUICK'>('JOB')
const SOURCE_TABS = [
  { key: 'JOB', label: '按岗位' },
  { key: 'QUICK', label: '快速新建' },
]
/** 从投递进度跳转带入的投递：保留精确关联，不单独占一种录入模式。 */
const presetApplication = ref<JobApplicationListItem | null>(null)
const INPUT_TABS = INPUT_TYPES.map((type) => ({ key: type, label: INPUT_TYPE_TEXT[type] ?? type }))

const draft = reactive<{
  jobPositionId: number | null
  roundNo: number
  roundType: InterviewRoundType
  interviewerRole: string
  format: InterviewFormat | ''
  interviewTime: string
  inputType: ReviewInputType
  transcript: string
  notes: string
  audio: File | null
}>({
  jobPositionId: null,
  roundNo: 1,
  roundType: 'TECH',
  interviewerRole: '',
  format: '',
  interviewTime: '',
  inputType: 'AUDIO',
  transcript: '',
  notes: '',
  audio: null,
})

/** 快速新建：公司 + 岗位名，后端按精确同名复用或新建；可选补充分析背景。 */
const quick = reactive({
  companyName: '',
  jobTitle: '',
  companyIntro: '',
  jdText: '',
  resumeId: 0,
})
const matchedRounds = ref<number | null>(null)

/** 同名公司与岗位都命中时提示复用，避免重复创建。 */
const matchedCompany = computed(() => {
  const name = quick.companyName.trim()
  if (!name) {
    return null
  }
  return [...companySuggestions.value, ...companies.value]
    .find((company) => company.name === name) ?? null
})
const matchedJob = computed(() => {
  const name = quick.companyName.trim()
  const title = quick.jobTitle.trim()
  if (!name || !title) {
    return null
  }
  return jobs.value.find((job) => job.title === title && (job.companyName ?? '').trim() === name) ?? null
})

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
const hasProcessing = computed(() => items.value.some((item) => isProcessing(item.status)))
let timer: ReturnType<typeof setInterval> | null = null

async function load(silent = false): Promise<void> {
  if (!silent) {
    loading.value = true
  }
  try {
    const result = await listReviewSessions({
      page: page.value,
      size,
      status: statusFilter.value || undefined,
      keyword: keyword.value.trim() || undefined,
    })
    items.value = result.items
    total.value = result.total
    error.value = ''
    syncPolling()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function syncPolling(): void {
  if (hasProcessing.value && !timer) {
    timer = setInterval(() => void load(true), 3000)
  } else if (!hasProcessing.value && timer) {
    clearInterval(timer)
    timer = null
  }
}

async function loadOptions(): Promise<void> {
  const [applicationResult, jobResult, companyResult, resumeResult] = await Promise.allSettled([
    listJobApplications({ page: 1, size: 100 }),
    listJobPositions({ page: 1, size: 100 }),
    listCompanies('', 100),
    listResumes(1, 100),
  ])
  if (applicationResult.status === 'fulfilled') {
    applications.value = applicationResult.value.items
  }
  if (jobResult.status === 'fulfilled') {
    jobs.value = jobResult.value.items
  }
  if (companyResult.status === 'fulfilled') {
    companies.value = companyResult.value.items
    companySuggestions.value = companyResult.value.items
  }
  if (resumeResult.status === 'fulfilled') {
    resumes.value = resumeResult.value.items
  }
  applyPresetApplication()
}

/** 从投递时间线跳转（?applicationId=）时自动带入岗位、打开表单并关联该投递。 */
function applyPresetApplication(): void {
  const raw = route.query.applicationId
  const id = typeof raw === 'string' ? Number(raw) : NaN
  if (!Number.isInteger(id) || id <= 0) {
    return
  }
  const application = applications.value.find((item) => item.id === id)
  if (!application) {
    return
  }
  presetApplication.value = application
  sourceMode.value = 'JOB'
  draft.jobPositionId = application.jobPositionId
  formOpen.value = true
  void onJobChange()
}

/** 公司联想（FR5.3）：输入时远端检索候选，只提示复用，不自动合并。 */
function searchCompanySuggestions(): void {
  if (companyTimer) {
    clearTimeout(companyTimer)
  }
  companyTimer = setTimeout(async () => {
    const keyword = quick.companyName.trim()
    if (!keyword) {
      companySuggestions.value = companies.value
      return
    }
    try {
      companySuggestions.value = (await listCompanies(keyword, 10)).items
    } catch {
      // 联想失败保留上一次候选，不阻断手输
    }
  }, 250)
}

function switchSource(mode: 'JOB' | 'QUICK'): void {
  if (sourceMode.value === mode) {
    return
  }
  sourceMode.value = mode
  presetApplication.value = null
  draft.jobPositionId = null
  draft.roundNo = 1
  matchedRounds.value = null
}

function onSourceChange(value: string): void {
  if (value === 'JOB' || value === 'QUICK') {
    switchSource(value)
  }
}

function onInputTypeChange(value: string): void {
  if (INPUT_TYPES.includes(value as ReviewInputType)) {
    draft.inputType = value as ReviewInputType
  }
}

/** 命中已有岗位时自动带出下一轮；切到「按岗位」后复用同一套轮次逻辑。 */
watch(
  () => matchedJob.value?.id,
  async (jobId) => {
    matchedRounds.value = null
    if (!jobId) {
      return
    }
    try {
      const result = await listJobApplications({ jobPositionId: jobId, page: 1, size: 100 })
      if (matchedJob.value?.id !== jobId) {
        return
      }
      const latest = result.items.reduce((max, item) => Math.max(max, item.latestRoundNo ?? 0), 0)
      matchedRounds.value = latest
      if (sourceMode.value === 'QUICK') {
        draft.roundNo = latest + 1
      }
    } catch {
      matchedRounds.value = null
    }
  },
)

/** 从快速新建切到已有岗位，保留轮次与输入材料。 */
function useMatchedJob(): void {
  const job = matchedJob.value
  if (!job) {
    return
  }
  sourceMode.value = 'JOB'
  presetApplication.value = null
  draft.jobPositionId = job.id
  void onJobChange()
}

/** 用户手动切换岗位：清除投递带入的精确关联，改按岗位最近一条投递关联。 */
function onJobSelect(): void {
  presetApplication.value = null
  void onJobChange()
}

async function onJobChange(): Promise<void> {
  const jobPositionId = draft.jobPositionId
  if (!jobPositionId) {
    draft.roundNo = 1
    return
  }
  try {
    const page = await listJobApplications({ jobPositionId, page: 1, size: 100 })
    if (sourceMode.value !== 'JOB' || draft.jobPositionId !== jobPositionId) {
      return
    }
    const latest = page.items.reduce((max, item) => Math.max(max, item.latestRoundNo ?? 0), 0)
    draft.roundNo = latest + 1
  } catch {
    draft.roundNo = 1
  }
}

function onFile(event: Event): void {
  const file = (event.target as HTMLInputElement).files?.[0] ?? null
  if (file && file.size > 100 * 1024 * 1024) {
    error.value = '音频不能超过 100MB'
    draft.audio = null
    return
  }
  draft.audio = file
  error.value = ''
}

function resetDraft(): void {
  sourceMode.value = 'JOB'
  presetApplication.value = null
  draft.jobPositionId = null
  draft.roundNo = 1
  draft.roundType = 'TECH'
  draft.interviewerRole = ''
  draft.format = ''
  draft.interviewTime = ''
  draft.inputType = 'AUDIO'
  draft.transcript = ''
  draft.notes = ''
  draft.audio = null
  quick.companyName = ''
  quick.jobTitle = ''
  quick.companyIntro = ''
  quick.jdText = ''
  quick.resumeId = 0
  matchedRounds.value = null
}

async function create(): Promise<void> {
  if (sourceMode.value === 'JOB' && !draft.jobPositionId) {
    error.value = '请选择岗位'
    return
  }
  if (sourceMode.value === 'QUICK' && !quick.companyName.trim()) {
    error.value = '请选择或填写公司'
    return
  }
  if (sourceMode.value === 'QUICK' && !quick.jobTitle.trim()) {
    error.value = '请填写岗位名称'
    return
  }
  if (!draft.roundNo || draft.roundNo < 1) {
    error.value = '轮次号需大于 0'
    return
  }
  if (draft.inputType === 'AUDIO' && !draft.audio) {
    error.value = '请选择面试录音'
    return
  }
  if (draft.inputType === 'TEXT' && !draft.transcript.trim()) {
    error.value = '请填写转写文本'
    return
  }
  if (draft.inputType === 'NOTES' && !draft.notes.trim()) {
    error.value = '请填写手动笔记'
    return
  }
  saving.value = true
  error.value = ''
  try {
    const quickMode = sourceMode.value === 'QUICK'
    await createReviewSession({
      audio: draft.inputType === 'AUDIO' ? draft.audio : null,
      transcript: draft.inputType === 'TEXT' ? draft.transcript.trim() : undefined,
      notes: draft.inputType === 'NOTES' ? draft.notes.trim() : undefined,
      applicationId: presetApplication.value?.id ?? null,
      jobPositionId: sourceMode.value === 'JOB' ? draft.jobPositionId : null,
      companyId: quickMode ? matchedCompany.value?.id ?? null : null,
      companyName: quickMode && !matchedCompany.value ? quick.companyName.trim() : undefined,
      companyIntro: quickMode ? quick.companyIntro.trim() || undefined : undefined,
      jobTitle: quickMode ? quick.jobTitle.trim() : undefined,
      jdText: quickMode ? quick.jdText.trim() || undefined : undefined,
      resumeId: quickMode && quick.resumeId ? quick.resumeId : null,
      roundNo: draft.roundNo,
      roundType: draft.roundType,
      interviewerRole: draft.interviewerRole.trim() || undefined,
      format: draft.format || null,
      interviewTime: draft.interviewTime ? new Date(draft.interviewTime).toISOString() : null,
      idempotencyKey: crypto.randomUUID(),
    })
    notice.value = draft.inputType === 'AUDIO' ? '已上传录音，转写与分析进行中' : '已创建复盘，分析进行中'
    formOpen.value = false
    resetDraft()
    page.value = 1
    await load()
    void loadOptions()
  } catch (ex) {
    // 失败时保留已填写内容，避免用户重输
    error.value = ex instanceof Error ? ex.message : '创建复盘失败'
  } finally {
    saving.value = false
  }
}

async function retryAsr(item: ReviewSessionListItem): Promise<void> {
  error.value = ''
  try {
    await transcribeReviewSession(item.id)
    notice.value = '已重新触发转写'
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '触发转写失败'
  }
}

async function reanalyze(item: ReviewSessionListItem): Promise<void> {
  error.value = ''
  try {
    await analyzeReviewSession(item.id)
    notice.value = '已触发重新分析'
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '触发分析失败'
  }
}

async function remove(item: ReviewSessionListItem): Promise<void> {
  error.value = ''
  try {
    await deleteReviewSession(item.id)
    confirmId.value = null
    if (items.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    notice.value = '复盘记录已删除（含转写、分析与生成的改进行动）'
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除失败'
  }
}

function search(): void {
  page.value = 1
  void load()
}

/** 搜索无结果时一键回到全部复盘。 */
function clearSearch(): void {
  keyword.value = ''
  search()
}

function go(delta: number): void {
  const next = page.value + delta
  if (next < 1 || next > pages.value) {
    return
  }
  page.value = next
  void load()
}

function title(item: ReviewSessionListItem): string {
  return item.jobTitle || item.companyName || '未关联岗位'
}

function meta(item: ReviewSessionListItem): string {
  return [
    item.companyName && item.jobTitle ? item.companyName : '',
    item.roundNo ? `第 ${item.roundNo} 轮` : '',
    item.roundType ? (ROUND_TYPE_TEXT[item.roundType] ?? item.roundType) : '',
    INPUT_TYPE_TEXT[item.inputType] ?? item.inputType,
    formatDateTime(item.createdAt),
  ]
    .filter(Boolean)
    .join(' · ')
}

/** 命中片段高亮：按关键词切分后再转义，避免 v-html 注入。 */
function highlight(text: string, term: string): string {
  const escape = (part: string): string =>
    part.replace(/[&<>"']/g, (char) => `&#${char.charCodeAt(0)};`)
  const value = term.trim()
  const index = value ? text.toLowerCase().indexOf(value.toLowerCase()) : -1
  if (index < 0) {
    return escape(text)
  }
  const hit = text.slice(index, index + value.length)
  return `${escape(text.slice(0, index))}<mark>${escape(hit)}</mark>${escape(text.slice(index + hit.length))}`
}

/** 命令面板快捷动作（?new=1）：回到列表页签并打开新建面板，随后清掉标记。 */
function consumeNewQuery(): void {
  if (route.query.new !== '1') {
    return
  }
  tab.value = 'list'
  formOpen.value = true
  error.value = ''
  notice.value = ''
  const nextQuery = { ...route.query }
  delete nextQuery.new
  delete nextQuery.tab
  void router.replace({ path: '/reviews', query: nextQuery })
}

onMounted(() => {
  consumeNewQuery()
  void load()
  void loadOptions()
})
watch(() => route.query.new, consumeNewQuery)

/** 页签与 URL query 双向同步：刷新、分享、浏览器前进后退都能回到当前页签。 */
watch(
  () => route.query.tab,
  (value) => {
    tab.value = typeof value === 'string' && TAB_KEYS.includes(value as ReviewTab)
      ? (value as ReviewTab)
      : 'list'
  },
)
watch(tab, (value) => {
  const nextQuery = { ...route.query }
  delete nextQuery.new
  if (value === 'list') delete nextQuery.tab
  else nextQuery.tab = value
  if (route.query.tab === nextQuery.tab && route.query.new === undefined) return
  void router.replace({ path: '/reviews', query: nextQuery })
})

onBeforeUnmount(() => {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
  if (companyTimer) {
    clearTimeout(companyTimer)
  }
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <p class="lead">
        {{
          tab === 'improvements'
            ? '复盘确认后生成的行动会汇总到这里：按「待开始 → 进行中 → 已验证」推进，并在后续面试中记录验证证据。'
            : '把真实面试变成可复盘的证据：上传录音走语音转写，或直接粘贴转写文本 / 手写笔记；分析完成后确认改进行动。'
        }}
      </p>
      <button
        v-if="tab === 'list'"
        type="button"
        class="btn"
        :class="formOpen || (!loading && !items.length) ? 'ghost' : 'primary'"
        @click="formOpen = !formOpen"
      >
        {{ formOpen ? '收起' : '新建复盘' }}
      </button>
    </header>

    <SegmentedTabs v-model="tab" :tabs="TABS" />

    <template v-if="tab === 'list'">
      <section v-if="formOpen" class="form">
        <div class="card-head panel-head">
          <h2 class="card-title">新建复盘</h2>
          <span class="meta">面试后 ≤5 分钟录入；确认分析后自动生成改进行动</span>
        </div>
        <p class="hint">
          面试结束后直接选岗位即可，系统会自动复用或补建投递与面试轮次；岗位还没入库时用「快速新建」，不用先导入 JD。
        </p>
        <SegmentedTabs
          :model-value="sourceMode"
          :tabs="SOURCE_TABS"
          @update:model-value="onSourceChange"
        />
        <div class="form-grid">
          <template v-if="sourceMode === 'QUICK'">
            <label class="field">
              <span class="field-label">公司</span>
              <input
                v-model="quick.companyName"
                class="input"
                list="review-company-options"
                maxlength="128"
                placeholder="输入公司名称，如 字节跳动"
                aria-label="填写公司"
                @input="searchCompanySuggestions"
              />
              <datalist id="review-company-options">
                <option v-for="company in companySuggestions" :key="company.id" :value="company.name" />
              </datalist>
            </label>
            <label class="field">
              <span class="field-label">岗位名称</span>
              <input
                v-model="quick.jobTitle"
                class="input"
                maxlength="128"
                placeholder="如 Java 后端开发工程师"
                aria-label="填写岗位名称"
              />
            </label>
          </template>
          <label v-else class="field">
            <span class="field-label">岗位</span>
            <select v-model.number="draft.jobPositionId" class="select" aria-label="选择岗位" @change="onJobSelect">
              <option :value="null" disabled>选择岗位</option>
              <option v-for="job in jobs" :key="job.id" :value="job.id">
                {{ job.title || '未命名岗位' }}{{ job.companyName ? ` · ${job.companyName}` : '' }}
              </option>
            </select>
          </label>
          <label class="field">
            <span class="field-label">轮次号</span>
            <input v-model.number="draft.roundNo" class="input" type="number" min="1" max="99" />
          </label>
          <label class="field">
            <span class="field-label">轮次类型</span>
            <select v-model="draft.roundType" class="select">
              <option v-for="type in ROUND_TYPES" :key="type" :value="type">
                {{ ROUND_TYPE_TEXT[type] }}
              </option>
            </select>
          </label>
          <label class="field">
            <span class="field-label">面试形式</span>
            <select v-model="draft.format" class="select">
              <option value="">未填写</option>
              <option v-for="format in FORMATS" :key="format" :value="format">
                {{ FORMAT_TEXT[format] }}
              </option>
            </select>
          </label>
          <label class="field">
            <span class="field-label">面试官角色</span>
            <input v-model="draft.interviewerRole" class="input" maxlength="64" placeholder="技术负责人 / HRBP" />
          </label>
          <label class="field">
            <span class="field-label">面试时间</span>
            <DateTimeField v-model="draft.interviewTime" />
          </label>
        </div>

        <p v-if="sourceMode === 'JOB' && presetApplication" class="banner info preset-hint">
          已从投递进度带入「{{ presetApplication.companyName || '未填公司' }} ·
          {{ presetApplication.jobTitle || '未命名岗位' }}」，将关联到该投递（第 {{ draft.roundNo }} 轮）；
          切换岗位则改为关联该岗位最近一条投递。
        </p>

        <div v-if="sourceMode === 'QUICK'" class="quick-hint">
          <div v-if="matchedJob" class="banner info split">
            <span>
              已存在岗位「{{ matchedJob.companyName }} · {{ matchedJob.title }}」{{
                matchedRounds !== null ? `（已录入 ${matchedRounds} 轮）` : ''
              }}，将复用该岗位并新增下一轮。
            </span>
            <button type="button" class="link" @click="useMatchedJob">改用该岗位</button>
          </div>
          <p v-else-if="matchedCompany" class="hint">
            公司「{{ matchedCompany.name }}」已存在，将复用；岗位不存在，将新建并标记「手动录入」。
          </p>
          <p v-else class="hint">
            公司和岗位不存在时会自动新建，岗位标记「手动录入」，不参与行情统计；之后可在岗位库补充 JD。
          </p>
        </div>

        <details v-if="sourceMode === 'QUICK'" class="quick-extra">
          <summary>补充背景（可选）：公司介绍 / JD / 简历，填了会让分析更有针对性</summary>
          <div class="form-grid">
            <label class="field full">
              <span class="field-label">公司介绍</span>
              <textarea
                v-model="quick.companyIntro"
                class="textarea"
                rows="3"
                maxlength="10000"
                placeholder="公司业务、团队规模、面试风格等"
              />
            </label>
            <label class="field full">
              <span class="field-label">岗位 JD</span>
              <textarea
                v-model="quick.jdText"
                class="textarea"
                rows="4"
                maxlength="200000"
                placeholder="粘贴 JD 文本；会保存到岗位库并用于本次分析"
              />
            </label>
            <label class="field">
              <span class="field-label">简历版本</span>
              <select v-model.number="quick.resumeId" class="select" aria-label="选择简历版本">
                <option :value="0">不指定</option>
                <option v-for="resume in resumes" :key="resume.id" :value="resume.id">
                  {{ resume.fileName || `简历 #${resume.id}` }}
                </option>
              </select>
            </label>
          </div>
        </details>

        <SegmentedTabs
          :model-value="draft.inputType"
          :tabs="INPUT_TABS"
          @update:model-value="onInputTypeChange"
        />

        <div v-if="draft.inputType === 'AUDIO'" class="input-block">
          <input
            type="file"
            class="file-input"
            accept=".mp3,.wav,.m4a,audio/mpeg,audio/wav,audio/mp4"
            @change="onFile"
          />
          <p class="hint">支持 mp3 / wav / m4a，≤100MB 或 2 小时；音频仅存本机。</p>
        </div>
        <textarea
          v-else-if="draft.inputType === 'TEXT'"
          v-model="draft.transcript"
          class="textarea"
          rows="6"
          maxlength="200000"
          placeholder="粘贴完整转写文本（建议保留面试官 / 候选人说话人标记）"
        />
        <textarea
          v-else
          v-model="draft.notes"
          class="textarea"
          rows="6"
          maxlength="20000"
          placeholder="记录题目、你的回答要点与当场感受"
        />

        <div v-if="sourceMode === 'JOB' && !jobs.length" class="banner warning">
          还没有岗位；请先到「岗位库」导入 JD，再回来创建复盘。
          <RouterLink to="/jobs" class="link">去岗位库 →</RouterLink>
        </div>

        <div class="actions">
          <button type="button" class="btn primary" :disabled="saving" @click="create">
            {{ saving ? '提交中…' : '创建复盘' }}
          </button>
          <button type="button" class="btn ghost" @click="formOpen = false">取消</button>
        </div>
      </section>

      <div class="filters">
        <select v-model="statusFilter" class="select" aria-label="状态筛选" @change="search">
          <option value="">全部状态</option>
          <option v-for="(text, status) in REVIEW_STATUS_TEXT" :key="status" :value="status">
            {{ text }}
          </option>
        </select>
        <input
          v-model="keyword"
          class="input"
          type="search"
          maxlength="64"
          placeholder="搜索转写 / 笔记 / 公司 / 岗位"
          aria-label="搜索复盘"
          @keyup.enter="search"
        />
        <button type="button" class="btn ghost" @click="search">查询</button>
        <span v-if="hasProcessing" class="polling">处理中，每 3 秒自动刷新</span>
      </div>

      <div v-if="error" class="banner danger">{{ error }}</div>
      <div v-else-if="notice" class="banner success">{{ notice }}</div>

      <section v-if="loading" class="skeleton">
        <div class="skeleton-row" />
        <div class="skeleton-row" />
      </section>

      <EmptyState
        v-else-if="!items.length && keyword.trim()"
        title="没有匹配的复盘"
        hint="换个关键词试试，或清空搜索查看全部复盘。"
        action-label="清空搜索"
        @action="clearSearch"
      />

      <EmptyState
        v-else-if="!items.length"
        title="还没有复盘记录"
        hint="面试结束后上传录音或粘贴转写文本，系统会提取问题、知识点与失分原因，并生成改进行动。"
        action-label="新建复盘"
        @action="formOpen = true"
      />

      <template v-else>
        <section class="review-sheet">
          <div class="list-head" aria-hidden="true">
            <span>复盘</span>
            <span class="head-actions-cell">操作</span>
          </div>
          <ul class="list">
            <li v-for="item in items" :key="item.id" class="row">
              <div class="row-main">
                <div class="row-title-line">
                  <strong class="row-title">{{ title(item) }}</strong>
                  <span class="status" :class="REVIEW_STATUS_TONE[item.status]">
                    {{ REVIEW_STATUS_TEXT[item.status] ?? item.status }}
                  </span>
                  <span class="tag">{{ INPUT_TYPE_TEXT[item.inputType] }}</span>
                </div>
                <p class="row-meta">{{ meta(item) }}</p>
                <p v-if="item.matchSnippet" class="row-snippet" v-html="highlight(item.matchSnippet, keyword)" />
              </div>
              <div class="row-actions">
                <RouterLink :to="`/reviews/${item.id}`" class="link">查看详情</RouterLink>
                <button
                  v-if="item.inputType === 'AUDIO' && item.asrStatus === 'FAILED'"
                  type="button"
                  class="link"
                  @click="retryAsr(item)"
                >
                  重试转写
                </button>
                <button
                  v-if="item.asrStatus === 'COMPLETED' && !isProcessing(item.status)"
                  type="button"
                  class="link"
                  @click="reanalyze(item)"
                >
                  重新分析
                </button>
                <template v-if="confirmId === item.id">
                  <button type="button" class="link danger" @click="remove(item)">确认删除</button>
                  <button type="button" class="link" @click="confirmId = null">取消</button>
                </template>
                <button v-else type="button" class="link danger" @click="confirmId = item.id">删除</button>
              </div>
            </li>
          </ul>
        </section>

        <div v-if="pages > 1" class="pager">
          <button type="button" class="btn ghost" :disabled="page <= 1" @click="go(-1)">上一页</button>
          <span class="numeric">{{ page }} / {{ pages }}</span>
          <button type="button" class="btn ghost" :disabled="page >= pages" @click="go(1)">下一页</button>
        </div>
      </template>
    </template>

    <ImprovementBoardView v-else embedded />
  </div>
</template>

<style scoped>
.page {
  gap: 24px;
}

.lead {
  margin: 0;
  max-width: 680px;
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
}

/* ---------- 新建复盘面板：纸张容器，不嵌套卡片 ---------- */
.form {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  padding: 24px 26px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.panel-head {
  margin-bottom: 0;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 12px 14px;
}

.full {
  grid-column: 1 / -1;
}

.preset-hint {
  margin: 0;
}

.quick-hint {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.quick-extra {
  padding-top: var(--space-3);
  border-top: 1px solid var(--border);
}

.quick-extra summary {
  cursor: pointer;
  color: var(--text-2);
  font-size: var(--fs-sm);
  font-weight: 500;
  transition: color var(--dur-1) var(--ease);
}

.quick-extra summary:hover {
  color: var(--primary);
}

.quick-extra .form-grid {
  margin-top: 12px;
}

.input-block {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.file-input {
  max-width: 100%;
  color: var(--text-2);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
}

.file-input::file-selector-button {
  height: 32px;
  margin-right: 12px;
  padding: 0 12px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface);
  color: var(--text-2);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
  cursor: pointer;
  transition: background var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}

.file-input::file-selector-button:hover {
  border-color: var(--text-3);
  background: var(--surface-muted);
  color: var(--text);
}

.hint,
.polling {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.polling {
  white-space: nowrap;
}

.actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

/* ---------- 筛选与纸张列表 ---------- */
.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.filters .select {
  width: 140px;
}

.filters .input {
  flex: 1 1 260px;
  max-width: 420px;
}

.review-sheet {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
  overflow: hidden;
}

.list-head,
.row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-4);
  padding: 0 24px;
}

.list-head {
  height: 42px;
  border-bottom: 1px solid var(--border-strong);
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.head-actions-cell {
  text-align: right;
}

.list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.row {
  padding-top: 16px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--border);
  transition: background var(--dur-1) var(--ease);
}

.row:last-child {
  border-bottom: none;
}

.row:hover {
  background: var(--surface-muted);
}

.row-main {
  min-width: 0;
}

.row-title-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.row-title {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 17px;
  font-weight: 600;
  line-height: 1.45;
  letter-spacing: -0.01em;
}

.row-meta {
  margin: 4px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.55;
  font-variant-numeric: tabular-nums;
}

/* 命中片段按引用处理：左侧细墨线，与正文区分 */
.row-snippet {
  margin: 8px 0 0;
  max-width: 760px;
  padding-left: 10px;
  border-left: 2px solid var(--border-strong);
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.65;
}

.row-snippet mark {
  padding: 0 2px;
  border-radius: 2px;
  background: var(--primary-soft);
  color: var(--primary);
}

.row-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-3);
  font-size: var(--fs-sm);
  white-space: nowrap;
}

.pager {
  justify-content: center;
}
</style>
