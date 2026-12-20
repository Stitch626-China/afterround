<script setup lang="ts">
/**
 * 岗位详情（F2）：修正结构化字段、调整生命周期、重试解析、发起简历匹配。
 * 匹配走场景 JOB_MATCH 绑定模型；执行中重复发起会返回 409。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { createJobApplication, type JobApplicationStatus } from '@/api/applications'
import {
  createJobMatch,
  deleteJobPosition,
  getJobMatch,
  getJobPosition,
  listCompanies,
  listJobMatches,
  retryJobParse,
  updateCompany,
  updateJobPosition,
  type Company,
  type JobMatch,
  type JobPositionDetail,
  type JobPositionStatus,
} from '@/api/jobs'
import { listResumes, type ResumeListItem } from '@/api/resumes'
import ScoreBar from '@/components/report/ScoreBar.vue'
import DateTimeField from '@/components/DateTimeField.vue'
import { useNotice } from '@/composables/useNotice'
import { OWNERSHIP_OPTIONS, type OwnershipType } from '@/utils/company'
import { formatDateTime } from '@/utils/format'
import { JOB_PARSE_TEXT, JOB_PARSE_TONE, JOB_STATUSES, JOB_STATUS_TEXT } from '@/utils/job'

const route = useRoute()
const router = useRouter()
const jobId = Number(route.params.id)

const job = ref<JobPositionDetail | null>(null)
const loading = ref(true)
const { notice, error, showNotice, showError, clear } = useNotice()
const saving = ref(false)
const deleting = ref(false)
const confirmingDelete = ref(false)
const retrying = ref(false)
const formDirty = ref(false)

const form = reactive({
  title: '',
  companyId: null as number | null,
  city: '',
  salaryMin: null as number | null,
  salaryMax: null as number | null,
  experience: '',
  education: '',
  mustHaveSkills: '',
  niceToHaveSkills: '',
  responsibility: '',
  requirements: '',
  status: 'SAVED' as JobPositionStatus,
  remark: '',
})

const companies = ref<Company[]>([])
const companyForm = reactive({
  intro: '',
  business: '',
  industry: '',
  ownershipType: '' as OwnershipType | '',
  tags: '',
})
const companyDirty = ref(false)
const savingCompany = ref(false)
const resumes = ref<ResumeListItem[]>([])
const selectedResumeId = ref<number | null>(null)
const matches = ref<JobMatch[]>([])
const currentMatch = ref<JobMatch | null>(null)
const matching = ref(false)

/** 记录投递：岗位固定为本页岗位，状态可指定用于补录历史。 */
const applyOpen = ref(false)
const applySaving = ref(false)
const applyDraft = reactive<{
  resumeId: number
  channel: string
  appliedAt: string
  status: JobApplicationStatus
  outcome: string
  notes: string
}>({ resumeId: 0, channel: '', appliedAt: '', status: 'APPLIED', outcome: '', notes: '' })
const APPLY_STATUSES: { value: JobApplicationStatus; text: string }[] = [
  { value: 'APPLIED', text: '已投递' },
  { value: 'INTERVIEWING', text: '面试中' },
  { value: 'OFFERED', text: '已录用' },
  { value: 'REJECTED', text: '已淘汰' },
  { value: 'WITHDRAWN', text: '已撤回' },
]

const parseRunning = computed(
  () => job.value?.parseStatus === 'PENDING' || job.value?.parseStatus === 'PROCESSING',
)
const matchRunning = computed(
  () => currentMatch.value?.status === 'PENDING' || currentMatch.value?.status === 'PROCESSING',
)
const completedResumes = computed(() => resumes.value.filter((item) => item.analyzeStatus === 'COMPLETED'))
const canMatch = computed(() => job.value?.parseStatus === 'COMPLETED' && selectedResumeId.value != null)
const salaryText = computed(() => {
  const min = job.value?.salaryMin
  const max = job.value?.salaryMax
  if (min == null && max == null) {
    return '薪资未写'
  }
  if (min != null && max != null) {
    return `${Math.round(min / 1000)}-${Math.round(max / 1000)}K`
  }
  return min != null ? `${Math.round(min / 1000)}K 起` : `最高 ${Math.round(max! / 1000)}K`
})

const MATCH_TEXT: Record<string, string> = {
  PENDING: '排队中',
  PROCESSING: '匹配中',
  COMPLETED: '已完成',
  FAILED: '失败',
}
const MATCH_TONE: Record<string, string> = {
  PENDING: 'muted',
  PROCESSING: 'primary',
  COMPLETED: 'success',
  FAILED: 'danger',
}

let timer: ReturnType<typeof setTimeout> | undefined
let disposed = false

function clearTimer(): void {
  if (timer) {
    clearTimeout(timer)
    timer = undefined
  }
}

function schedule(): void {
  clearTimer()
  if (disposed) {
    return
  }
  if (parseRunning.value || matchRunning.value) {
    timer = setTimeout(() => void poll(), 2000)
  }
}

async function poll(): Promise<void> {
  await load(false)
  if (currentMatch.value && matchRunning.value) {
    try {
      currentMatch.value = await getJobMatch(currentMatch.value.id)
      if (!matchRunning.value) {
        // 匹配结束后刷新历史列表，避免历史条目仍停留在「匹配中」
        await refreshMatches()
      }
    } catch {
      // 轮询失败保留上一次结果，下一轮继续
    }
  }
  schedule()
}

/** 点击历史匹配时按 id 取最新结果，避免列表快照里的旧状态覆盖已完成结果。 */
async function selectMatch(item: JobMatch): Promise<void> {
  currentMatch.value = item
  schedule()
  try {
    const fresh = await getJobMatch(item.id)
    currentMatch.value = fresh
    matches.value = matches.value.map((match) => (match.id === fresh.id ? fresh : match))
  } catch {
    // 详情获取失败时保留历史列表快照
  }
  schedule()
}

function fillForm(detail: JobPositionDetail): void {
  form.title = detail.title ?? ''
  form.companyId = detail.companyId ?? null
  form.city = detail.city ?? ''
  form.salaryMin = detail.salaryMin ?? null
  form.salaryMax = detail.salaryMax ?? null
  form.experience = detail.experience ?? ''
  form.education = detail.education ?? ''
  form.mustHaveSkills = (detail.mustHaveSkills ?? []).join('、')
  form.niceToHaveSkills = (detail.niceToHaveSkills ?? []).join('、')
  form.responsibility = detail.responsibility ?? ''
  form.requirements = detail.requirements ?? ''
  form.status = detail.status
  form.remark = detail.remark ?? ''
}

/** 公司资料来自详情，避免公司不在下拉前 100 条时无法编辑。 */
function fillCompanyForm(detail: JobPositionDetail): void {
  companyForm.intro = detail.companyIntro ?? ''
  companyForm.business = detail.companyBusiness ?? ''
  companyForm.industry = detail.companyIndustry ?? ''
  companyForm.ownershipType = (detail.companyOwnershipType ?? '') as OwnershipType | ''
  companyForm.tags = (detail.companyTags ?? []).join('、')
  companyDirty.value = false
}

function loadCompanyForm(companyId: number | null): void {
  if (companyId == null) {
    companyForm.intro = ''
    companyForm.business = ''
    companyForm.industry = ''
    companyForm.ownershipType = ''
    companyForm.tags = ''
    companyDirty.value = false
    return
  }
  const company = companies.value.find((item) => item.id === companyId)
  if (company) {
    companyForm.intro = company.intro ?? ''
    companyForm.business = company.business ?? ''
    companyForm.industry = company.industry ?? ''
    companyForm.ownershipType = (company.ownershipType ?? '') as OwnershipType | ''
    companyForm.tags = (company.tags ?? []).join('、')
    companyDirty.value = false
    return
  }
  if (job.value && job.value.companyId === companyId) {
    fillCompanyForm(job.value)
  }
}

async function load(initial = false): Promise<void> {
  try {
    const detail = await getJobPosition(jobId)
    job.value = detail
    if (initial || !formDirty.value) {
      fillForm(detail)
    }
    if (initial || !companyDirty.value) {
      fillCompanyForm(detail)
    }
    error.value = ''
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '加载失败')
  } finally {
    loading.value = false
    schedule()
  }
}

async function loadOptions(): Promise<void> {
  try {
    const [companyPage, resumePage, matchPage] = await Promise.all([
      listCompanies('', 100),
      listResumes(1, 100),
      listJobMatches({ jobPositionId: jobId, size: 10 }),
    ])
    companies.value = companyPage.items
    const currentId = job.value?.companyId
    if (currentId && job.value && !companies.value.some((item) => item.id === currentId)) {
      companies.value = [...companies.value, {
        id: currentId,
        name: job.value.companyName ?? '未命名公司',
        intro: job.value.companyIntro ?? null,
        business: job.value.companyBusiness ?? null,
        industry: job.value.companyIndustry ?? null,
        ownershipType: (job.value.companyOwnershipType ?? null) as OwnershipType | null,
        tags: job.value.companyTags ?? [],
        jobPositionCount: 0,
        createdAt: job.value.createdAt,
        updatedAt: job.value.updatedAt,
      }]
    }
    resumes.value = resumePage.items
    matches.value = matchPage.items
    selectedResumeId.value =
      completedResumes.value.find((item) => item.id === selectedResumeId.value)?.id ??
      completedResumes.value[0]?.id ??
      null
    currentMatch.value =
      matchPage.items.find((item) => item.status === 'PROCESSING' || item.status === 'PENDING') ??
      matchPage.items[0] ??
      null
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '选项加载失败')
  }
}

function splitSkills(value: string): string[] {
  return value
    .split(/[,，、;；]/)
    .map((item) => item.trim())
    .filter(Boolean)
}

/** 数字输入清空时 v-model.number 会给出空串，提交前统一转 null。 */
function numeric(value: number | null): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null
}

function onCompanyChange(): void {
  if (companyDirty.value && !window.confirm('公司资料有未保存修改，切换公司将丢弃这些修改，继续？')) {
    form.companyId = job.value?.companyId ?? null
    return
  }
  formDirty.value = true
  loadCompanyForm(form.companyId)
}

async function save(): Promise<void> {
  saving.value = true
  clear()
  try {
    await updateJobPosition(jobId, {
      title: form.title.trim() || null,
      companyId: form.companyId,
      city: form.city.trim(),
      salaryMin: numeric(form.salaryMin),
      salaryMax: numeric(form.salaryMax),
      experience: form.experience.trim(),
      education: form.education.trim(),
      mustHaveSkills: splitSkills(form.mustHaveSkills),
      niceToHaveSkills: splitSkills(form.niceToHaveSkills),
      responsibility: form.responsibility.trim(),
      requirements: form.requirements.trim(),
      status: form.status,
      remark: form.remark.trim(),
    })
    formDirty.value = false
    showNotice('已保存')
    await load(false)
    await loadOptions()
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '保存失败')
  } finally {
    saving.value = false
  }
}

/** 公司资料为公司级：保存后该公司下所有岗位同步展示新资料。 */
async function saveCompany(): Promise<void> {
  if (form.companyId == null) {
    showError('请先关联公司')
    return
  }
  savingCompany.value = true
  clear()
  try {
    const updated = await updateCompany(form.companyId, {
      // 公司资料表单每次提交全部字段：空字符串表示清空，null 会被后端当作“不修改”
      intro: companyForm.intro.trim(),
      business: companyForm.business.trim(),
      industry: companyForm.industry.trim(),
      ownershipType: companyForm.ownershipType,
      tags: splitSkills(companyForm.tags),
    })
    companies.value = companies.value.some((item) => item.id === updated.id)
      ? companies.value.map((item) => (item.id === updated.id ? updated : item))
      : [...companies.value, updated]
    if (job.value && job.value.companyId === updated.id) {
      job.value = {
        ...job.value,
        companyName: updated.name,
        companyIntro: updated.intro ?? null,
        companyBusiness: updated.business ?? null,
        companyIndustry: updated.industry ?? null,
        companyOwnershipType: updated.ownershipType ?? null,
        companyTags: updated.tags ?? [],
      }
    }
    companyDirty.value = false
    showNotice('公司资料已保存，已同步到该公司下所有岗位。')
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '保存公司资料失败')
  } finally {
    savingCompany.value = false
  }
}

async function retryParse(): Promise<void> {
  retrying.value = true
  clear()
  try {
    await retryJobParse(jobId)
    showNotice('已重新触发解析')
    await load(true)
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '触发解析失败')
  } finally {
    retrying.value = false
  }
}

async function startMatch(): Promise<void> {
  if (!canMatch.value || selectedResumeId.value == null) {
    return
  }
  matching.value = true
  clear()
  try {
    currentMatch.value = await createJobMatch(selectedResumeId.value, jobId)
    await refreshMatches()
    schedule()
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '发起匹配失败')
  } finally {
    matching.value = false
  }
}

async function refreshMatches(): Promise<void> {
  try {
    const page = await listJobMatches({ jobPositionId: jobId, size: 10 })
    matches.value = page.items
  } catch {
    // 列表刷新失败不阻断主流程
  }
}

async function submitApply(): Promise<void> {
  applySaving.value = true
  clear()
  try {
    await createJobApplication({
      jobPositionId: jobId,
      resumeId: applyDraft.resumeId || null,
      channel: applyDraft.channel.trim() || null,
      appliedAt: applyDraft.appliedAt ? new Date(applyDraft.appliedAt).toISOString() : null,
      status: applyDraft.status,
      outcome: applyDraft.outcome.trim() || null,
      notes: applyDraft.notes.trim() || null,
    })
    applyOpen.value = false
    applyDraft.resumeId = 0
    applyDraft.channel = ''
    applyDraft.appliedAt = ''
    applyDraft.status = 'APPLIED'
    applyDraft.outcome = ''
    applyDraft.notes = ''
    showNotice('已记录投递，可在岗位库「投递进度」查看时间线')
    await load(true)
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '记录投递失败')
  } finally {
    applySaving.value = false
  }
}

async function remove(): Promise<void> {
  deleting.value = true
  clear()
  try {
    await deleteJobPosition(jobId)
    await router.push('/jobs')
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '删除失败')
    deleting.value = false
  }
}

function back(): void {
  void router.push('/jobs')
}

function resumeLabel(item: ResumeListItem): string {
  return `${item.fileName || `简历 #${item.id}`}${item.overallScore != null ? ` · ${item.overallScore} 分` : ''}`
}

onMounted(async () => {
  // 先拿岗位详情，loadOptions 才能在“公司不在前 100 条”时补进下拉
  await load(true)
  await loadOptions()
  schedule()
})
onBeforeUnmount(() => {
  disposed = true
  clearTimer()
})
</script>

<template>
  <div class="page">
    <button type="button" class="back" @click="back">← 返回岗位库</button>

    <section v-if="loading" class="skeleton">
      <div class="skeleton-row tall" />
    </section>
    <div v-else-if="!job" class="banner danger">{{ error || '岗位不存在' }}</div>

    <template v-else>
      <header class="page-head detail-head">
        <div class="head-main">
          <h1 class="title">{{ job.title || '未命名岗位' }}</h1>
          <p class="head-meta">
            <span>
              {{ [job.companyName, job.city, job.experience, job.education].filter(Boolean).join(' · ') || '结构化信息待补全' }}
            </span>
            <span class="head-salary numeric">{{ salaryText }}</span>
          </p>
        </div>
        <div class="head-side">
          <div class="badges">
            <span v-if="job.sourceType === 'MANUAL'" class="tag">手动录入</span>
            <span class="status" :class="JOB_PARSE_TONE[job.parseStatus]">
              {{ JOB_PARSE_TEXT[job.parseStatus] ?? job.parseStatus }}
            </span>
            <span class="status muted">{{ JOB_STATUS_TEXT[job.status] ?? job.status }}</span>
            <span v-if="job.llmProvider" class="tag">{{ job.llmProvider }} · {{ job.llmModel }}</span>
          </div>
          <button type="button" class="btn ghost" @click="applyOpen = !applyOpen">
            {{ applyOpen ? '收起投递' : '记录投递' }}
          </button>
        </div>
      </header>

      <div v-if="error" class="banner danger">{{ error }}</div>
      <div v-else-if="notice" class="banner success">{{ notice }}</div>

      <div v-if="job.parseStatus === 'FAILED'" class="banner danger split">
        <span>解析失败：{{ job.parseError || '未知原因' }}（已重试 {{ job.retryCount }} 次）</span>
        <button type="button" class="link" :disabled="retrying" @click="retryParse">重试解析</button>
      </div>
      <div v-else-if="parseRunning" class="banner info">正在解析 JD，完成后可发起匹配；本页会自动刷新。</div>

      <section v-if="applyOpen" class="card apply-card">
        <div class="card-head">
          <h3 class="card-title">记录投递</h3>
          <span class="meta">岗位：{{ job.title || '未命名岗位' }}</span>
        </div>
        <div class="form-grid">
          <label class="field">
            <span class="field-label">简历版本</span>
            <select v-model.number="applyDraft.resumeId" class="select">
              <option :value="0">不指定</option>
              <option v-for="resume in resumes" :key="resume.id" :value="resume.id">
                {{ resume.fileName }}
              </option>
            </select>
          </label>
          <label class="field">
            <span class="field-label">投递渠道</span>
            <input v-model="applyDraft.channel" class="input" maxlength="64" placeholder="BOSS / 官网 / 内推" />
          </label>
          <label class="field">
            <span class="field-label">投递时间</span>
            <DateTimeField v-model="applyDraft.appliedAt" />
          </label>
          <label class="field">
            <span class="field-label">状态</span>
            <select v-model="applyDraft.status" class="select">
              <option v-for="item in APPLY_STATUSES" :key="item.value" :value="item.value">{{ item.text }}</option>
            </select>
          </label>
          <label class="field full">
            <span class="field-label">结果备注</span>
            <input v-model="applyDraft.outcome" class="input" maxlength="500" placeholder="如 简历淘汰 / 面试淘汰（可选）" />
          </label>
          <label class="field full">
            <span class="field-label">备注</span>
            <input v-model="applyDraft.notes" class="input" maxlength="2000" placeholder="备注（可选）" />
          </label>
        </div>
        <div class="form-actions">
          <button type="button" class="btn ghost" :disabled="applySaving" @click="submitApply">
            {{ applySaving ? '保存中…' : '保存投递' }}
          </button>
          <button type="button" class="btn quiet" @click="applyOpen = false">取消</button>
        </div>
      </section>

      <div class="detail-grid">
        <section class="card job-card">
          <div class="card-head">
            <h3 class="card-title">岗位信息</h3>
          </div>
          <p class="hint">可直接修正解析结果；保存后行情统计会立即更新。</p>

          <div class="form-grid">
            <label class="field">
              <span class="field-label">岗位名称</span>
              <input v-model="form.title" class="input" type="text" maxlength="128" @input="formDirty = true" />
            </label>
            <label class="field">
              <span class="field-label">公司</span>
              <select v-model="form.companyId" class="select" @change="onCompanyChange">
                <option :value="null">未关联公司</option>
                <option v-for="company in companies" :key="company.id" :value="company.id">
                  {{ company.name }}
                </option>
              </select>
            </label>
            <label class="field">
              <span class="field-label">城市</span>
              <input v-model="form.city" class="input" type="text" maxlength="64" @input="formDirty = true" />
            </label>
            <label class="field">
              <span class="field-label">经验要求</span>
              <input v-model="form.experience" class="input" type="text" maxlength="64" @input="formDirty = true" />
            </label>
            <label class="field">
              <span class="field-label">薪资下限（元/月）</span>
              <input v-model.number="form.salaryMin" class="input" type="number" min="0" max="1000000" @input="formDirty = true" />
            </label>
            <label class="field">
              <span class="field-label">薪资上限（元/月）</span>
              <input v-model.number="form.salaryMax" class="input" type="number" min="0" max="1000000" @input="formDirty = true" />
            </label>
            <label class="field">
              <span class="field-label">学历要求</span>
              <input v-model="form.education" class="input" type="text" maxlength="64" @input="formDirty = true" />
            </label>
            <label class="field">
              <span class="field-label">生命周期</span>
              <select v-model="form.status" class="select" @change="formDirty = true">
                <option v-for="status in JOB_STATUSES" :key="status" :value="status">
                  {{ JOB_STATUS_TEXT[status] }}
                </option>
              </select>
            </label>
            <label class="field full">
              <span class="field-label">备注（如一面 / 二面、简历淘汰 / 面试淘汰）</span>
              <input v-model="form.remark" class="input" type="text" maxlength="200" @input="formDirty = true" />
            </label>
            <label class="field">
              <span class="field-label">必备技能（用顿号或逗号分隔）</span>
              <input v-model="form.mustHaveSkills" class="input" type="text" @input="formDirty = true" />
            </label>
            <label class="field">
              <span class="field-label">加分技能</span>
              <input v-model="form.niceToHaveSkills" class="input" type="text" @input="formDirty = true" />
            </label>
            <label class="field full">
              <span class="field-label">职责摘要</span>
              <textarea v-model="form.responsibility" class="textarea" rows="3" maxlength="5000" @input="formDirty = true" />
            </label>
            <label class="field full">
              <span class="field-label">任职要求摘要</span>
              <textarea
                v-model="form.requirements"
                class="textarea"
                rows="4"
                maxlength="5000"
                placeholder="硬性条件、技能 / 证书 / 语言 / 软性要求等"
                @input="formDirty = true"
              />
            </label>
          </div>

          <div class="form-actions">
            <button type="button" class="btn ghost" :disabled="saving" @click="save">
              {{ saving ? '保存中…' : '保存修改' }}
            </button>
            <button
              v-if="job.parseStatus !== 'PROCESSING'"
              type="button"
              class="btn ghost"
              :disabled="retrying"
              @click="retryParse"
            >
              {{ job.parseStatus === 'FAILED' ? '重试解析' : '重新解析' }}
            </button>
            <template v-if="confirmingDelete">
              <button type="button" class="link danger" :disabled="deleting" @click="remove">确认删除</button>
              <button type="button" class="link" @click="confirmingDelete = false">取消</button>
            </template>
            <button v-else type="button" class="link danger" @click="confirmingDelete = true">删除岗位</button>
          </div>

          <details class="raw">
            <summary>查看 JD 原文</summary>
            <p v-if="job.sourceType === 'MANUAL' && !job.rawText" class="hint">
              该岗位来自复盘快速录入，尚未填写 JD；可在上方编辑或重新导入。
            </p>
            <pre v-else>{{ job.rawText }}</pre>
          </details>
        </section>

        <section class="card match-card">
          <div class="card-head">
            <h3 class="card-title">简历匹配</h3>
            <span class="meta numeric">50 / 30 / 20 加权</span>
          </div>
          <p class="hint">基于简历原文与 JD 结构做三项评分，总分由本地按 50 / 30 / 20 加权。</p>

          <div class="match-form">
            <select v-model="selectedResumeId" class="select" :disabled="!completedResumes.length">
              <option :value="null" disabled>{{ completedResumes.length ? '选择一份已完成分析的简历' : '暂无已完成分析的简历' }}</option>
              <option v-for="resume in completedResumes" :key="resume.id" :value="resume.id">
                {{ resumeLabel(resume) }}
              </option>
            </select>
            <button type="button" class="btn primary" :disabled="!canMatch || matching" @click="startMatch">
              {{ matching ? '发起中…' : currentMatch ? '重新匹配' : '开始匹配' }}
            </button>
          </div>
          <p v-if="!completedResumes.length" class="hint hint-follow">
            先到「简历中心」上传简历并等待分析完成，再回来匹配。
          </p>

          <div v-if="currentMatch" class="match-result">
            <div class="match-head">
              <strong>匹配结果</strong>
              <span class="status" :class="MATCH_TONE[currentMatch.status]">
                {{ MATCH_TEXT[currentMatch.status] ?? currentMatch.status }}
              </span>
            </div>

            <div v-if="currentMatch.status === 'COMPLETED'" class="match-body">
              <p class="match-score numeric">{{ currentMatch.overallScore }}<small>/ 100</small></p>
              <div class="bars">
                <ScoreBar
                  v-for="dimension in currentMatch.detail?.dimensions ?? []"
                  :key="dimension.key"
                  :label="dimension.label"
                  :score="dimension.score"
                  :weight="dimension.weight"
                />
              </div>
              <div class="columns-inner">
                <div>
                  <h4>差距清单</h4>
                  <ul v-if="currentMatch.detail?.gaps?.length" class="plain">
                    <li v-for="gap in currentMatch.detail.gaps" :key="gap">{{ gap }}</li>
                  </ul>
                  <p v-else class="hint">没有明显差距</p>
                </div>
                <div>
                  <h4>准备建议</h4>
                  <ul v-if="currentMatch.detail?.preparationAdvice?.length" class="plain">
                    <li v-for="advice in currentMatch.detail.preparationAdvice" :key="advice">{{ advice }}</li>
                  </ul>
                  <p v-else class="hint">暂无建议</p>
                </div>
              </div>
              <p class="match-meta">
                {{ currentMatch.llmProvider }} · {{ currentMatch.llmModel }} · {{ formatDateTime(currentMatch.updatedAt) }}
              </p>
            </div>

            <p v-else-if="currentMatch.status === 'FAILED'" class="banner danger">
              匹配失败：{{ currentMatch.error || '未知原因' }}（已重试 {{ currentMatch.retryCount }} 次）
            </p>
            <p v-else class="hint">匹配进行中，本页会自动刷新…</p>
          </div>

          <details v-if="matches.length" class="history">
            <summary>历史匹配（{{ matches.length }}）</summary>
            <ul class="plain">
              <li v-for="item in matches" :key="item.id">
                <button type="button" class="link" @click="selectMatch(item)">
                  #{{ item.id }} · {{ MATCH_TEXT[item.status] ?? item.status }}
                  <template v-if="item.overallScore != null"> · {{ item.overallScore }} 分</template>
                  · {{ formatDateTime(item.createdAt) }}
                </button>
              </li>
            </ul>
          </details>
        </section>

        <section class="card company-card">
          <div class="card-head">
            <h3 class="card-title">公司资料</h3>
          </div>
          <p class="hint">公司级信息，保存后同步到该公司下所有岗位；AI 解析只填空白字段。</p>
          <p v-if="!form.companyId" class="hint">先在上方关联公司，才能维护公司简介、业务主体、行业与性质。</p>
          <div v-else class="form-grid">
            <label class="field full">
              <span class="field-label">公司简介</span>
              <textarea
                v-model="companyForm.intro"
                class="textarea"
                rows="3"
                maxlength="10000"
                @input="companyDirty = true"
              />
            </label>
            <label class="field full">
              <span class="field-label">业务主体 / 主营业务</span>
              <input
                v-model="companyForm.business"
                class="input"
                maxlength="2000"
                placeholder="如 企业服务、广告与内容"
                @input="companyDirty = true"
              />
            </label>
            <label class="field">
              <span class="field-label">行业 / 领域</span>
              <input
                v-model="companyForm.industry"
                class="input"
                maxlength="64"
                placeholder="如 互联网、新能源"
                @input="companyDirty = true"
              />
            </label>
            <label class="field">
              <span class="field-label">企业性质</span>
              <select v-model="companyForm.ownershipType" class="select" @change="companyDirty = true">
                <option v-for="option in OWNERSHIP_OPTIONS" :key="option.value" :value="option.value">
                  {{ option.label }}
                </option>
              </select>
            </label>
            <label class="field full">
              <span class="field-label">公司标签（顿号或逗号分隔）</span>
              <input
                v-model="companyForm.tags"
                class="input"
                maxlength="200"
                placeholder="如 上市公司、SaaS"
                @input="companyDirty = true"
              />
            </label>
          </div>
          <div v-if="form.companyId" class="form-actions">
            <button
              type="button"
              class="btn ghost"
              :disabled="savingCompany || !companyDirty"
              @click="saveCompany"
            >
              {{ savingCompany ? '保存中…' : '保存公司资料' }}
            </button>
            <span v-if="companyDirty" class="meta">公司资料有未保存修改</span>
          </div>
          <details v-if="job.companyRawText" class="raw">
            <summary>查看公司介绍原文</summary>
            <pre>{{ job.companyRawText }}</pre>
          </details>
        </section>
      </div>
    </template>
  </div>
</template>

<style scoped>
.page {
  gap: 20px;
}

.back {
  align-self: flex-start;
  padding: 0;
  border: none;
  background: none;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
  transition: color var(--dur-1) var(--ease);
}

.back:hover {
  color: var(--text);
}

.detail-head {
  align-items: flex-start;
}

.head-main {
  min-width: 0;
}

.title {
  margin: 0;
  color: var(--text);
}

.head-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px 14px;
  margin: 8px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.head-salary {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  line-height: 1.2;
  letter-spacing: -0.01em;
  font-variant-numeric: lining-nums tabular-nums;
}

.head-side {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-3);
}

.badges {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-3);
}

/* ---------- 三栏工作台：岗位信息 / 公司资料 / 简历匹配 ---------- */
.detail-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr) minmax(300px, 0.9fr);
  grid-template-areas: "job company match";
  gap: 16px;
  align-items: start;
}

.job-card {
  grid-area: job;
}

.company-card {
  grid-area: company;
}

.match-card {
  grid-area: match;
}

.detail-grid .card {
  padding: 18px 22px;
}

.apply-card {
  padding: 24px 26px;
}

.detail-grid .card-head,
.apply-card .card-head {
  margin-bottom: 6px;
}

.hint {
  margin: 0 0 10px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.hint-follow {
  margin: 10px 0 0;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px 12px;
}

.form-grid .field {
  gap: 4px;
}

.form-grid .field-label {
  line-height: 1.45;
}

.field.full {
  grid-column: 1 / -1;
}

.form-grid .textarea {
  line-height: 1.5;
}

.form-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-3);
  margin-top: 12px;
}

.raw {
  margin-top: 10px;
  color: var(--text-2);
  font-size: var(--fs-sm);
}

.raw summary {
  cursor: pointer;
  font-weight: 500;
  color: var(--text-2);
}

.raw pre {
  margin: 8px 0 0;
  padding: 12px;
  max-height: 220px;
  overflow: auto;
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
  background: var(--surface-muted);
  color: var(--text-2);
  white-space: pre-wrap;
  word-break: break-word;
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

/* ---------- 简历匹配 ---------- */
.match-form {
  display: flex;
  gap: var(--space-2);
}

.match-form .select {
  flex: 1;
  min-width: 0;
}

.match-result {
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px solid var(--border);
}

.match-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-2);
}

.match-head strong {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.match-score {
  display: flex;
  align-items: baseline;
  gap: 6px;
  margin: 12px 0 14px;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 48px;
  font-weight: 600;
  line-height: 1;
  letter-spacing: -0.03em;
  font-variant-numeric: lining-nums tabular-nums;
}

.match-score small {
  color: var(--text-3);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
  font-weight: 400;
  letter-spacing: 0;
}

.bars {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.columns-inner {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-4);
  margin-top: 16px;
}

.columns-inner h4 {
  margin: 0 0 6px;
  color: var(--text-2);
  font-size: var(--fs-sm);
  font-weight: 600;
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
  line-height: 1.6;
}

.plain li::before {
  content: '·';
  margin-right: 6px;
  color: var(--text-3);
}

.match-meta {
  margin: 12px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.55;
  font-variant-numeric: tabular-nums;
}

.history {
  margin-top: 12px;
  color: var(--text-2);
  font-size: var(--fs-sm);
}

.history summary {
  cursor: pointer;
  font-weight: 500;
  color: var(--text-2);
}

.history .plain {
  margin-top: 8px;
}

.history .link {
  font-weight: 400;
  text-align: left;
  color: var(--primary);
}

.skeleton-row.tall {
  height: 280px;
}

@media (max-width: 1400px) {
  .detail-grid {
    grid-template-columns: minmax(0, 1fr) minmax(320px, 0.9fr);
    grid-template-areas:
      "job match"
      "company company";
  }
}
</style>
