<script setup lang="ts">
/**
 * 投递档案（F8）：记录投递 → 状态流转 → 时间线查看。
 * 状态向前同步岗位状态（只升不降，撤回不影响岗位），由后端保证。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import {
  createJobApplication,
  deleteJobApplication,
  getJobApplicationTimeline,
  listJobApplications,
  updateJobApplication,
  type JobApplicationListItem,
  type JobApplicationStatus,
  type JobApplicationTimeline,
} from '@/api/applications'
import { listJobPositions, type JobPositionListItem } from '@/api/jobs'
import {
  deleteInterviewEvent,
  updateInterviewEvent,
  type InterviewEventListItem,
  type InterviewFormat,
  type InterviewRoundType,
} from '@/api/reviews'
import { listResumes, type ResumeListItem } from '@/api/resumes'
import EmptyState from '@/components/EmptyState.vue'
import DateTimeField from '@/components/DateTimeField.vue'
import { formatDateTime } from '@/utils/format'
import {
  FORMATS,
  FORMAT_TEXT,
  INTERVIEW_RESULT_TEXT,
  REVIEW_STATUS_TEXT,
  ROUND_TYPES,
  ROUND_TYPE_TEXT,
  latestInterviewEvent,
  pendingVerifyActions,
} from '@/utils/review'

const items = ref<JobApplicationListItem[]>([])
const jobs = ref<JobPositionListItem[]>([])
const resumes = ref<ResumeListItem[]>([])
const total = ref(0)
const page = ref(1)
const size = 20
const loading = ref(true)
const error = ref('')
const notice = ref('')

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })
const emit = defineEmits<{ 'switch-list': [] }>()

const filters = reactive<{ status: JobApplicationStatus | ''; keyword: string }>({
  status: '',
  keyword: '',
})
const formOpen = ref(false)
const saving = ref(false)
const draft = reactive<{
  jobPositionId: number | null
  resumeId: number
  channel: string
  appliedAt: string
  status: JobApplicationStatus
  outcome: string
  notes: string
}>({
  jobPositionId: null,
  resumeId: 0,
  channel: '',
  appliedAt: '',
  status: 'APPLIED',
  outcome: '',
  notes: '',
})
const confirmId = ref<number | null>(null)
const timelineId = ref<number | null>(null)
const timeline = ref<JobApplicationTimeline | null>(null)

/** 面试事件编辑（FR5.1）：复用 PATCH /interview-events；无复盘的事件可删除。 */
const eventEditId = ref<number | null>(null)
const eventSaving = ref(false)
const eventDeletingId = ref<number | null>(null)
const eventConfirmId = ref<number | null>(null)
const eventDraft = reactive<{
  roundType: InterviewRoundType
  interviewerRole: string
  format: InterviewFormat | ''
  interviewTime: string
  notes: string
}>({ roundType: 'TECH', interviewerRole: '', format: '', interviewTime: '', notes: '' })
const EVENT_RESULT_TONE: Record<string, string> = {
  PASS: 'success',
  FAIL: 'danger',
  PENDING: 'muted',
}

/** FR5.6：最近一轮面试后仍未验证的旧行动，用于时间线提示。 */
const pendingVerifyCount = computed(() =>
  timeline.value ? pendingVerifyActions(timeline.value.actions, timeline.value.events).length : 0,
)
const latestRoundNo = computed(() => {
  const latest = timeline.value ? latestInterviewEvent(timeline.value.events) : null
  return latest?.roundNo ?? 0
})

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
const STATUSES: JobApplicationStatus[] = ['APPLIED', 'INTERVIEWING', 'OFFERED', 'REJECTED', 'WITHDRAWN']
const STATUS_TEXT: Record<string, string> = {
  APPLIED: '已投递',
  INTERVIEWING: '面试中',
  OFFERED: '已录用',
  REJECTED: '已淘汰',
  WITHDRAWN: '已撤回',
}
const STATUS_TONE: Record<string, string> = {
  APPLIED: 'primary',
  INTERVIEWING: 'warning',
  OFFERED: 'success',
  REJECTED: 'danger',
  WITHDRAWN: 'muted',
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const result = await listJobApplications({
      page: page.value,
      size,
      status: filters.status || undefined,
      keyword: filters.keyword.trim() || undefined,
    })
    items.value = result.items
    total.value = result.total
    error.value = ''
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadOptions(): Promise<void> {
  try {
    const [jobPage, resumePage] = await Promise.all([
      listJobPositions({ page: 1, size: 100 }),
      listResumes(1, 100),
    ])
    jobs.value = jobPage.items
    resumes.value = resumePage.items
  } catch {
    // 选项加载失败不阻断列表：创建面板会显示「暂无可选岗位」
  }
}

function search(): void {
  page.value = 1
  void load()
}

function reset(): void {
  filters.status = ''
  filters.keyword = ''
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

async function create(): Promise<void> {
  if (!draft.jobPositionId) {
    error.value = '请选择岗位'
    return
  }
  saving.value = true
  error.value = ''
  try {
    await createJobApplication({
      jobPositionId: draft.jobPositionId,
      resumeId: draft.resumeId || null,
      channel: draft.channel.trim() || null,
      appliedAt: draft.appliedAt ? new Date(draft.appliedAt).toISOString() : null,
      status: draft.status,
      outcome: draft.outcome.trim() || null,
      notes: draft.notes.trim() || null,
    })
    notice.value = '已记录投递，岗位状态已同步'
    formOpen.value = false
    draft.jobPositionId = null
    draft.resumeId = 0
    draft.channel = ''
    draft.appliedAt = ''
    draft.status = 'APPLIED'
    draft.outcome = ''
    draft.notes = ''
    page.value = 1
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '记录投递失败'
  } finally {
    saving.value = false
  }
}

async function changeStatus(item: JobApplicationListItem, event: Event): Promise<void> {
  const status = (event.target as HTMLSelectElement).value as JobApplicationStatus
  error.value = ''
  try {
    await updateJobApplication(item.id, { status })
    notice.value = `已更新为「${STATUS_TEXT[status] ?? status}」`
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '更新状态失败'
    await load()
  }
}

async function remove(item: JobApplicationListItem): Promise<void> {
  error.value = ''
  try {
    await deleteJobApplication(item.id)
    confirmId.value = null
    if (items.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    notice.value = '投递记录已删除'
    if (timelineId.value === item.id) {
      timelineId.value = null
      timeline.value = null
    }
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除失败'
  }
}

async function toggleTimeline(item: JobApplicationListItem): Promise<void> {
  if (timelineId.value === item.id) {
    timelineId.value = null
    timeline.value = null
    eventEditId.value = null
    eventConfirmId.value = null
    return
  }
  error.value = ''
  try {
    timeline.value = await getJobApplicationTimeline(item.id)
    timelineId.value = item.id
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '加载时间线失败'
  }
}

/** ISO 时间转 datetime-local（本地时区，精确到分钟）。 */
function toLocalInput(value: string): string {
  const date = new Date(value)
  const pad = (part: number): string => String(part).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`
}

function startEventEdit(event: InterviewEventListItem): void {
  eventEditId.value = event.id
  eventConfirmId.value = null
  eventDraft.roundType = event.roundType
  eventDraft.interviewerRole = event.interviewerRole ?? ''
  eventDraft.format = event.format ?? ''
  eventDraft.interviewTime = toLocalInput(event.interviewTime)
  eventDraft.notes = event.notes ?? ''
}

async function reloadTimeline(): Promise<void> {
  const applicationId = timelineId.value
  if (!applicationId) {
    return
  }
  try {
    timeline.value = await getJobApplicationTimeline(applicationId)
  } catch {
    // 刷新失败保留当前时间线，避免打断编辑
  }
}

async function saveEvent(event: InterviewEventListItem): Promise<void> {
  eventSaving.value = true
  error.value = ''
  try {
    await updateInterviewEvent(event.id, {
      roundType: eventDraft.roundType,
      interviewerRole: eventDraft.interviewerRole.trim() || null,
      format: eventDraft.format || null,
      interviewTime: eventDraft.interviewTime
        ? new Date(eventDraft.interviewTime).toISOString()
        : null,
      notes: eventDraft.notes.trim() || null,
    })
    eventEditId.value = null
    notice.value = '面试信息已更新'
    await reloadTimeline()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '更新面试信息失败'
  } finally {
    eventSaving.value = false
  }
}

async function removeEvent(event: InterviewEventListItem): Promise<void> {
  eventDeletingId.value = event.id
  error.value = ''
  try {
    await deleteInterviewEvent(event.id)
    eventConfirmId.value = null
    notice.value = '面试轮次已删除'
    await reloadTimeline()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除面试轮次失败'
  } finally {
    eventDeletingId.value = null
  }
}

function meta(item: JobApplicationListItem): string {
  return [item.companyName, item.channel, formatDateTime(item.appliedAt), item.resumeFileName]
    .filter(Boolean)
    .join(' · ')
}

function statusText(status: string): string {
  return REVIEW_STATUS_TEXT[status] ?? status
}

function salary(value: number | null | undefined): string {
  return value == null ? '薪资未填' : `${Math.round(value / 1000)}K`
}

onMounted(() => {
  void load()
  void loadOptions()
})

function onEmptyAction(): void {
  if (props.embedded) {
    emit('switch-list')
    return
  }
  formOpen.value = true
}
</script>

<template>
  <div class="page applications-view" :class="{ embedded }">
    <header v-if="!embedded" class="page-head">
      <p class="lead">
        一次投递 = 岗位 + 简历版本；状态向前同步岗位，投递时间线串起后续面试与 Offer。
      </p>
      <button type="button" class="btn" :class="formOpen ? 'ghost' : 'primary'" @click="formOpen = !formOpen">
        {{ formOpen ? '收起' : '记录投递' }}
      </button>
    </header>
    <p v-else class="embedded-hint">
      在岗位列表打开岗位详情，点「记录投递」新增；这里统一查看进度、面试与 Offer 时间线。
    </p>

    <section v-if="formOpen && !embedded" class="form-card">
      <div class="card-head form-head">
        <h2 class="card-title">记录投递</h2>
        <span class="meta">一次投递 = 岗位 + 简历版本；状态向前同步岗位</span>
      </div>
      <div class="form-grid">
        <div class="field">
          <label class="field-label" for="application-job">岗位</label>
          <select id="application-job" v-model.number="draft.jobPositionId" class="select">
            <option :value="null" disabled>选择岗位</option>
            <option v-for="job in jobs" :key="job.id" :value="job.id">
              {{ job.title || '解析中…' }}{{ job.companyName ? ` · ${job.companyName}` : '' }}
            </option>
          </select>
        </div>
        <div class="field">
          <label class="field-label" for="application-resume">简历版本</label>
          <select id="application-resume" v-model.number="draft.resumeId" class="select">
            <option :value="0">不指定</option>
            <option v-for="resume in resumes" :key="resume.id" :value="resume.id">
              {{ resume.fileName }}
            </option>
          </select>
        </div>
        <div class="field">
          <label class="field-label" for="application-channel">投递渠道</label>
          <input
            id="application-channel"
            v-model="draft.channel"
            class="input"
            maxlength="64"
            placeholder="BOSS / 官网 / 内推"
          />
        </div>
        <div class="field">
          <span class="field-label">投递时间</span>
          <DateTimeField v-model="draft.appliedAt" />
        </div>
        <div class="field">
          <label class="field-label" for="application-status">初始状态</label>
          <select id="application-status" v-model="draft.status" class="select">
            <option v-for="status in STATUSES" :key="status" :value="status">{{ STATUS_TEXT[status] }}</option>
          </select>
        </div>
        <div class="field">
          <label class="field-label" for="application-outcome">结果备注</label>
          <input
            id="application-outcome"
            v-model="draft.outcome"
            class="input"
            maxlength="500"
            placeholder="如 简历淘汰 / 面试淘汰（可选）"
          />
        </div>
      </div>
      <div class="field">
        <label class="field-label" for="application-notes">备注</label>
        <textarea
          id="application-notes"
          v-model="draft.notes"
          class="textarea"
          rows="2"
          maxlength="2000"
          placeholder="备注（可选）"
        />
      </div>
      <div class="actions">
        <button type="button" class="btn primary" :disabled="saving" @click="create">
          {{ saving ? '保存中…' : '保存' }}
        </button>
        <button type="button" class="btn ghost" @click="formOpen = false">取消</button>
      </div>
    </section>

    <div class="filters">
      <select
        v-model="filters.status"
        class="select filter-select"
        aria-label="按投递状态筛选"
        @change="search"
      >
        <option value="">全部状态</option>
        <option v-for="status in STATUSES" :key="status" :value="status">{{ STATUS_TEXT[status] }}</option>
      </select>
      <input
        v-model="filters.keyword"
        class="input filter-input"
        type="search"
        placeholder="公司名或岗位名"
        aria-label="搜索公司名或岗位名"
        @keyup.enter="search"
      />
      <button type="button" class="btn ghost" @click="search">查询</button>
      <button type="button" class="btn ghost" @click="reset">重置</button>
    </div>

    <div v-if="error" class="banner danger">{{ error }}</div>
    <div v-else-if="notice" class="banner success">{{ notice }}</div>

    <section v-if="loading" class="skeleton">
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </section>

    <EmptyState
      v-else-if="!items.length"
      title="还没有投递记录"
      :hint="embedded
        ? '在岗位列表打开岗位详情，点「记录投递」即可新增。'
        : '从岗位库选择一个岗位记录投递；后续真实面试与 Offer 都会挂在这条投递上。'"
      :action-label="embedded ? '去岗位列表' : '记录投递'"
      @action="onEmptyAction"
    />

    <template v-else>
      <section class="list-sheet">
        <div class="list-head">
          <span>投递岗位</span>
          <span class="head-actions">状态与操作</span>
        </div>
        <ul class="list">
          <li v-for="item in items" :key="item.id" class="row">
            <div class="row-top">
              <div class="row-main">
                <div class="row-title-line">
                  <strong class="row-title">{{ item.jobTitle || '未命名岗位' }}</strong>
                  <span class="status" :class="STATUS_TONE[item.status]">
                    {{ STATUS_TEXT[item.status] ?? item.status }}
                  </span>
                  <span v-if="item.interviewCount" class="tag">{{ item.interviewCount }} 轮面试</span>
                </div>
                <p class="row-meta">{{ meta(item) }}</p>
                <p v-if="item.outcome" class="row-outcome">结果：{{ item.outcome }}</p>
              </div>
              <div class="row-actions">
                <select
                  :value="item.status"
                  class="select status-select"
                  aria-label="更新投递状态"
                  @change="changeStatus(item, $event)"
                >
                  <option v-for="status in STATUSES" :key="status" :value="status">
                    {{ STATUS_TEXT[status] }}
                  </option>
                </select>
                <button type="button" class="link" @click="toggleTimeline(item)">
                  {{ timelineId === item.id ? '收起时间线' : '时间线' }}
                </button>
                <template v-if="confirmId === item.id">
                  <button type="button" class="link danger" @click="remove(item)">确认删除</button>
                  <button type="button" class="link" @click="confirmId = null">取消</button>
                </template>
                <button v-else type="button" class="link danger" @click="confirmId = item.id">删除</button>
              </div>
            </div>
            <div v-if="timelineId === item.id && timeline" class="timeline">
              <div v-if="pendingVerifyCount" class="banner warning">
                第 {{ latestRoundNo }} 轮面试已记录，有 {{ pendingVerifyCount }} 条旧行动待验证
                <RouterLink to="/reviews?tab=improvements" class="link">去验证 →</RouterLink>
              </div>
              <p class="timeline-line">
                投递于 {{ formatDateTime(timeline.application.appliedAt) }}
                <span v-if="timeline.application.channel"> · {{ timeline.application.channel }}</span>
              </p>
              <div v-if="timeline.offer" class="timeline-offer">
                <strong>Offer</strong>
                <span>
                  {{ timeline.offer.companyName || '公司未填' }} ·
                  {{ timeline.offer.jobPositionTitle || '岗位未填' }} ·
                  {{ salary(timeline.offer.monthlySalary) }} ·
                  {{ timeline.offer.group === 'KEEP' ? '保留' : '淘汰' }}
                </span>
              </div>
              <p v-else class="timeline-empty">暂无关联 Offer；可在 Offer 决策中关联这条投递。</p>
              <p class="timeline-empty">
                面试轮次 {{ timeline.events.length }} 条、改进行动 {{ timeline.actions.length }} 条。
              </p>
              <ul v-if="timeline.events.length" class="timeline-events">
                <li v-for="event in timeline.events" :key="event.id" class="timeline-event">
                  <div class="timeline-event-line">
                    <span class="round-label">第 {{ event.roundNo }} 轮</span>
                    <span class="tag">{{ ROUND_TYPE_TEXT[event.roundType] ?? event.roundType }}</span>
                    <span class="status" :class="EVENT_RESULT_TONE[event.result]">
                      {{ INTERVIEW_RESULT_TEXT[event.result] ?? event.result }}
                    </span>
                    <span class="meta">{{ formatDateTime(event.interviewTime) }}</span>
                    <span v-if="event.interviewerRole" class="meta">{{ event.interviewerRole }}</span>
                    <span v-if="event.format" class="meta">{{ FORMAT_TEXT[event.format] ?? event.format }}</span>
                    <span class="event-actions-inline">
                      <button
                        v-if="eventEditId !== event.id"
                        type="button"
                        class="link"
                        @click="startEventEdit(event)"
                      >
                        编辑
                      </button>
                      <template v-if="!event.reviewSessionId">
                        <template v-if="eventConfirmId === event.id">
                          <button
                            type="button"
                            class="link danger"
                            :disabled="eventDeletingId === event.id"
                            @click="removeEvent(event)"
                          >
                            确认删除
                          </button>
                          <button type="button" class="link" @click="eventConfirmId = null">取消</button>
                        </template>
                        <button v-else type="button" class="link danger" @click="eventConfirmId = event.id">
                          删除
                        </button>
                      </template>
                      <RouterLink v-else :to="`/reviews/${event.reviewSessionId}`" class="link">
                        复盘 →
                      </RouterLink>
                    </span>
                  </div>
                  <div v-if="eventEditId === event.id" class="event-edit">
                    <label class="field">
                      <span class="field-label">轮次类型</span>
                      <select v-model="eventDraft.roundType" class="select">
                        <option v-for="type in ROUND_TYPES" :key="type" :value="type">
                          {{ ROUND_TYPE_TEXT[type] }}
                        </option>
                      </select>
                    </label>
                    <label class="field">
                      <span class="field-label">面试官</span>
                      <input
                        v-model="eventDraft.interviewerRole"
                        class="input"
                        maxlength="64"
                        placeholder="如 技术负责人"
                      />
                    </label>
                    <label class="field">
                      <span class="field-label">形式</span>
                      <select v-model="eventDraft.format" class="select">
                        <option value="">未填写</option>
                        <option v-for="format in FORMATS" :key="format" :value="format">
                          {{ FORMAT_TEXT[format] }}
                        </option>
                      </select>
                    </label>
                    <div class="field">
                      <span class="field-label">时间</span>
                      <DateTimeField v-model="eventDraft.interviewTime" />
                    </div>
                    <label class="field wide">
                      <span class="field-label">备注</span>
                      <input
                        v-model="eventDraft.notes"
                        class="input"
                        maxlength="1000"
                        placeholder="备注（可选）"
                      />
                    </label>
                    <div class="event-actions">
                      <button
                        type="button"
                        class="btn ghost"
                        :disabled="eventSaving"
                        @click="saveEvent(event)"
                      >
                        {{ eventSaving ? '保存中…' : '保存' }}
                      </button>
                      <button type="button" class="btn quiet" @click="eventEditId = null">取消</button>
                    </div>
                  </div>
                </li>
              </ul>
              <ul v-if="timeline.reviews.length" class="timeline-reviews">
                <li v-for="review in timeline.reviews" :key="review.id">
                  <RouterLink :to="`/reviews/${review.id}`" class="link">
                    第 {{ review.roundNo }} 轮复盘 · {{ statusText(review.status) }} →
                  </RouterLink>
                </li>
              </ul>
              <RouterLink
                v-else
                :to="{ path: '/reviews', query: { applicationId: String(item.id) } }"
                class="link"
              >
                还没有复盘，去创建 →
              </RouterLink>
            </div>
          </li>
        </ul>
      </section>

      <div v-if="pages > 1" class="pager">
        <button type="button" class="btn ghost" :disabled="page <= 1" @click="go(-1)">上一页</button>
        <span>第 {{ page }} / {{ pages }} 页</span>
        <button type="button" class="btn ghost" :disabled="page >= pages" @click="go(1)">下一页</button>
      </div>
    </template>
  </div>
</template>

<style scoped>
.page {
  gap: 16px;
}

.page.embedded {
  gap: 16px;
}

.embedded-hint {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.65;
}

.form-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 22px 26px 24px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.form-head {
  margin-bottom: 0;
  align-items: baseline;
}

.form-head .card-title {
  margin: 0;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px 14px;
}

.actions {
  display: flex;
  gap: 8px;
  padding-top: 2px;
}

.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.filter-select {
  width: 150px;
}

.filter-input {
  width: 220px;
}

.list-sheet {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
  overflow: hidden;
}

.list-head {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 16px;
  height: 42px;
  padding: 0 24px;
  border-bottom: 1px solid var(--border-strong);
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.head-actions {
  text-align: right;
}

.list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.row {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px 24px;
  border-bottom: 1px solid var(--border);
  transition: background var(--dur-1) var(--ease);
}

.row:last-child {
  border-bottom: none;
}

.row:hover {
  background: var(--surface-muted);
}

.row-top {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  gap: 16px;
}

.row-main {
  min-width: 0;
}

.row-title-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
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
  margin: 5px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.row-outcome {
  margin: 4px 0 0;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.row-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 8px 14px;
  padding-top: 2px;
  white-space: nowrap;
}

.status-select {
  width: auto;
  min-width: 108px;
  height: 34px;
  padding: 0 10px;
}

.timeline {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px 18px;
  background: var(--surface-muted);
  border-radius: var(--radius-btn);
}

.timeline .banner {
  align-items: center;
}

.timeline-line,
.timeline-empty {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.timeline-offer {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  padding-left: 12px;
  border-left: 2px solid var(--primary);
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.timeline-offer strong {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 15px;
  font-weight: 600;
}

.timeline-events {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.timeline-event {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 10px 0;
  border-top: 1px solid var(--border);
}

.timeline-event:first-child {
  padding-top: 2px;
  border-top: none;
}

.timeline-event:last-child {
  padding-bottom: 2px;
}

.timeline-event-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.round-label {
  color: var(--text);
  font-weight: 600;
}

.event-actions-inline {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-left: auto;
}

.event-edit {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px 12px;
  padding: 14px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
}

.event-edit .wide,
.event-actions {
  grid-column: 1 / -1;
}

.event-actions {
  display: flex;
  gap: 8px;
}

.timeline-reviews {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 10px 0 0;
  border-top: 1px solid var(--border);
  list-style: none;
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.pager {
  justify-content: center;
  gap: 12px;
}
</style>
