<script setup lang="ts">
/**
 * 模拟面试列表（F3）：选择方向 / 关联简历或 JD 后创建，异步出题；
 * 列表支持状态与方向筛选、继续未完成面试与删除（§6.10 专业克制）。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  createInterviewSession,
  deleteInterviewSession,
  listInterviewDirections,
  listInterviewSessions,
  type InterviewDirection,
  type InterviewSession,
  type InterviewSessionStatus,
} from '@/api/interview'
import { listJobPositions, type JobPositionListItem } from '@/api/jobs'
import { listResumes, type ResumeListItem } from '@/api/resumes'
import EmptyState from '@/components/EmptyState.vue'
import { formatDateTime } from '@/utils/format'
import { SESSION_STATUS_TEXT, SESSION_STATUS_TONE } from '@/utils/interview'

const route = useRoute()
const router = useRouter()

const directions = ref<InterviewDirection[]>([])
const sessions = ref<InterviewSession[]>([])
const resumes = ref<ResumeListItem[]>([])
const jobs = ref<JobPositionListItem[]>([])
const total = ref(0)
const page = ref(1)
const size = 20
const loading = ref(true)
const error = ref('')
const notice = ref('')
const filters = reactive<{ direction: string; status: InterviewSessionStatus | '' }>({
  direction: '',
  status: '',
})

const createOpen = ref(false)
const creating = ref(false)
const form = reactive({
  direction: '',
  resumeId: '',
  jobPositionId: '',
  questionCount: 8,
  followUpCount: 1,
})
const deletingId = ref<number | null>(null)

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
const running = computed(() =>
  sessions.value.some((item) =>
    ['PREPARING', 'GENERATING', 'SUBMITTED'].includes(item.status),
  ),
)
const completedResumes = computed(() =>
  resumes.value.filter((item) => item.analyzeStatus === 'COMPLETED'),
)
const canCreate = computed(
  () => Boolean(form.direction || form.jobPositionId) && !creating.value,
)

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
  if (!disposed && running.value) {
    timer = setTimeout(() => void load(), 2000)
  }
}

async function load(): Promise<void> {
  try {
    const result = await listInterviewSessions({
      page: page.value,
      size,
      direction: filters.direction || undefined,
      status: filters.status || undefined,
    })
    sessions.value = result.items
    total.value = result.total
    error.value = ''
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '加载失败'
  } finally {
    loading.value = false
    schedule()
  }
}

async function loadOptions(): Promise<void> {
  try {
    const [directionList, resumePage, jobPage] = await Promise.all([
      listInterviewDirections(),
      listResumes(1, 100),
      listJobPositions({ page: 1, size: 100 }),
    ])
    directions.value = directionList
    resumes.value = resumePage.items
    jobs.value = jobPage.items
    if (!form.direction && directionList.length) {
      form.direction = directionList[0].key
    }
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '面试方向加载失败'
  }
}

function search(): void {
  page.value = 1
  loading.value = true
  void load()
}

function reset(): void {
  filters.direction = ''
  filters.status = ''
  search()
}

function go(delta: number): void {
  const next = page.value + delta
  if (next < 1 || next > pages.value) {
    return
  }
  page.value = next
  loading.value = true
  void load()
}

function openCreate(): void {
  createOpen.value = true
  error.value = ''
  notice.value = ''
}

/** 命令面板快捷动作（?new=1）：打开新建面板后清掉标记，允许同页再次触发。 */
function consumeNewQuery(): void {
  if (route.query.new !== '1') {
    return
  }
  openCreate()
  const nextQuery = { ...route.query }
  delete nextQuery.new
  void router.replace({ path: '/interviews', query: nextQuery })
}

async function create(): Promise<void> {
  if (!form.direction && !form.jobPositionId) {
    error.value = '请选择面试方向，或关联一个岗位 JD'
    return
  }
  creating.value = true
  error.value = ''
  notice.value = ''
  try {
    const session = await createInterviewSession({
      direction: form.direction || undefined,
      resumeId: form.resumeId ? Number(form.resumeId) : null,
      jobPositionId: form.jobPositionId ? Number(form.jobPositionId) : null,
      questionCount: Math.min(15, Math.max(5, Number(form.questionCount) || 8)),
      followUpCount: Math.min(3, Math.max(0, Number(form.followUpCount) || 0)),
    })
    notice.value = '面试已创建，正在生成题目…'
    await router.push(`/interviews/${session.id}`)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '创建失败'
  } finally {
    creating.value = false
  }
}

async function remove(item: InterviewSession): Promise<void> {
  error.value = ''
  try {
    await deleteInterviewSession(item.id)
    deletingId.value = null
    if (sessions.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    notice.value = '面试记录已删除'
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除失败'
  }
}

function open(item: InterviewSession): void {
  void router.push(`/interviews/${item.id}`)
}

function refs(item: InterviewSession): string {
  const parts = [item.resumeFileName, item.jobPositionTitle, item.companyName].filter(Boolean)
  return parts.length ? parts.join(' · ') : '仅方向出题'
}

watch(() => route.query.new, consumeNewQuery)

onMounted(() => {
  consumeNewQuery()
  void loadOptions()
  void load()
})
onBeforeUnmount(() => {
  disposed = true
  clearTimer()
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <p class="lead">
        按方向或岗位 JD 生成模拟面试；关联简历后约 60% 的题目会深挖项目。出题、追问与评估均在后台异步执行。
      </p>
      <button
        type="button"
        class="btn"
        :class="createOpen || (!loading && !sessions.length) ? 'ghost' : 'primary'"
        @click="openCreate"
      >
        新建面试
      </button>
    </header>

    <section v-if="createOpen" class="create">
      <div class="create-head">
        <h2 class="card-title">新建模拟面试</h2>
        <span class="meta">按方向或岗位 JD 出题；可选关联简历，进入面试后仍可切换模型</span>
      </div>
      <div class="create-grid">
        <div class="field">
          <label class="field-label" for="interview-direction">面试方向</label>
          <select id="interview-direction" v-model="form.direction" class="select">
            <option value="">由岗位 JD 自动匹配</option>
            <option v-for="item in directions" :key="item.key" :value="item.key">
              {{ item.label }}
            </option>
          </select>
        </div>
        <div class="field">
          <label class="field-label" for="interview-job">关联岗位（可选）</label>
          <select id="interview-job" v-model="form.jobPositionId" class="select">
            <option value="">不关联</option>
            <option v-for="item in jobs" :key="item.id" :value="String(item.id)">
              {{ item.title }}{{ item.companyName ? ` · ${item.companyName}` : '' }}
            </option>
          </select>
        </div>
        <div class="field">
          <label class="field-label" for="interview-resume">关联简历（可选）</label>
          <select id="interview-resume" v-model="form.resumeId" class="select">
            <option value="">不关联（全部方向题）</option>
            <option v-for="item in completedResumes" :key="item.id" :value="String(item.id)">
              {{ item.fileName }}
            </option>
          </select>
        </div>
        <div class="field">
          <label class="field-label" for="interview-question-count">主问题数量</label>
          <input
            id="interview-question-count"
            v-model.number="form.questionCount"
            class="input"
            type="number"
            min="5"
            max="15"
          />
        </div>
        <div class="field">
          <label class="field-label" for="interview-followup-count">每题追问数</label>
          <select id="interview-followup-count" v-model.number="form.followUpCount" class="select">
            <option :value="0">不追问</option>
            <option :value="1">1 个</option>
            <option :value="2">2 个</option>
            <option :value="3">3 个</option>
          </select>
        </div>
      </div>
      <p class="hint">
        模型按「场景模型 → INTERVIEW_QUESTION」绑定，未绑定则使用全局默认；进入面试后可随时两级切换。
      </p>
      <div class="create-actions">
        <button type="button" class="btn primary" :disabled="!canCreate" @click="create">
          {{ creating ? '创建中…' : '开始面试' }}
        </button>
        <button type="button" class="btn ghost" @click="createOpen = false">取消</button>
      </div>
    </section>

    <div class="filters">
      <select v-model="filters.direction" class="select filter-select" aria-label="按方向筛选" @change="search">
        <option value="">全部方向</option>
        <option v-for="item in directions" :key="item.key" :value="item.key">
          {{ item.label }}
        </option>
      </select>
      <select v-model="filters.status" class="select filter-select" aria-label="按状态筛选" @change="search">
        <option value="">全部状态</option>
        <option value="PREPARING">出题中</option>
        <option value="IN_PROGRESS">进行中</option>
        <option value="GENERATING">追问生成中</option>
        <option value="SUBMITTED">评估中</option>
        <option value="COMPLETED">已完成</option>
        <option value="FAILED">出题失败</option>
      </select>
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
      v-else-if="!sessions.length"
      title="还没有模拟面试"
      hint="选择方向或关联岗位 JD，系统会按知识体系生成题目；关联简历后会更贴近你的项目经历。"
      action-label="新建面试"
      @action="openCreate"
    />

    <template v-else>
      <section class="list-sheet">
        <div class="list-head">
          <span>模拟面试</span>
          <span class="head-actions">操作</span>
        </div>
        <ul class="list">
          <li v-for="item in sessions" :key="item.id" class="row">
            <div class="row-main" @click="open(item)">
              <div class="row-title-line">
                <strong class="row-title">{{ item.directionLabel ?? item.direction ?? '模拟面试' }}</strong>
                <span class="status" :class="SESSION_STATUS_TONE[item.status]">
                  {{ SESSION_STATUS_TEXT[item.status] ?? item.status }}
                </span>
                <span
                  v-if="item.status === 'SUBMITTED' || item.status === 'COMPLETED'"
                  class="tag"
                  :class="item.evaluateStatus === 'FAILED' ? 'danger' : item.evaluateStatus === 'COMPLETED' ? 'success' : 'warning'"
                >
                  评估 {{ item.evaluateStatus }}
                </span>
              </div>
              <p class="row-meta">{{ refs(item) }}</p>
              <p class="row-progress numeric">
                已答 {{ item.answeredCount }} / 主问题 {{ item.questionCount }} · 每题追问 {{ item.followUpCount }}
                · {{ formatDateTime(item.createdAt) }}
              </p>
              <p v-if="item.status === 'FAILED'" class="row-error">出题失败，可进入详情重试。</p>
            </div>
            <div class="row-actions">
              <template v-if="deletingId === item.id">
                <button type="button" class="link danger" @click="remove(item)">确认删除</button>
                <button type="button" class="link" @click="deletingId = null">取消</button>
              </template>
              <template v-else>
                <button type="button" class="link" @click="open(item)">
                  {{ item.status === 'COMPLETED' ? '查看报告' : '继续面试' }}
                </button>
                <button type="button" class="link danger" @click="deletingId = item.id">删除</button>
              </template>
            </div>
          </li>
        </ul>
      </section>

      <footer v-if="total > size" class="pager">
        <span>共 {{ total }} 场面试 · 第 {{ page }} / {{ pages }} 页</span>
        <div class="pager-actions">
          <button type="button" class="btn ghost" :disabled="page <= 1" @click="go(-1)">上一页</button>
          <button type="button" class="btn ghost" :disabled="page >= pages" @click="go(1)">下一页</button>
        </div>
      </footer>
    </template>
  </div>
</template>

<style scoped>
.page {
  gap: 24px;
}

.create {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 22px 26px 24px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.create-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 0;
}

.create-head .card-title {
  margin: 0;
}

.create-head .meta {
  line-height: 1.6;
}

.create-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px 14px;
}

.hint {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.create-actions {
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
  width: 160px;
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
  list-style: none;
  margin: 0;
  padding: 0;
}

.row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  gap: 16px;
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

.row-main {
  min-width: 0;
  cursor: pointer;
}

.row-title-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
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
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.row-progress {
  margin: 3px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.55;
}

.row-error {
  margin: 5px 0 0;
  color: var(--danger);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.row-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 14px;
  padding-top: 4px;
  white-space: nowrap;
}

.pager-actions {
  display: flex;
  gap: 8px;
}
</style>
