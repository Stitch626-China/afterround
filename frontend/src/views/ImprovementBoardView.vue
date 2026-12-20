<script setup lang="ts">
/**
 * 改进看板（F4 改进闭环）：汇总复盘生成的行动，维护状态、截止时间与验证证据。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import {
  createImprovementAction,
  deleteImprovementAction,
  listImprovementActions,
  listInterviewEvents,
  updateImprovementAction,
  type ImprovementAction,
  type ImprovementActionStatus,
  type InterviewEventListItem,
} from '@/api/reviews'
import {
  ACTION_STATUSES,
  ACTION_STATUS_TEXT,
  ACTION_STATUS_TONE,
  ROUND_TYPE_TEXT,
} from '@/utils/review'
import EmptyState from '@/components/EmptyState.vue'
import DateTimeField from '@/components/DateTimeField.vue'
import { formatDate } from '@/utils/format'

withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })

const items = ref<ImprovementAction[]>([])
const total = ref(0)
const page = ref(1)
const size = 20
const loading = ref(true)
const saving = ref(false)
const error = ref('')
const notice = ref('')
const statusFilter = ref<ImprovementActionStatus | ''>('')
const formOpen = ref(false)
const confirmId = ref<number | null>(null)
const evidenceId = ref<number | null>(null)
const evidenceDraft = ref('')
const verifyEventId = ref<number | null>(null)
/** FR5.6：按投递缓存的面试轮次，用于「验证于第 N 轮」展示与下拉选择。 */
const eventsByApp = reactive<Record<number, InterviewEventListItem[]>>({})

const draft = reactive<{ action: string; category: string; dueAt: string; sourceReviewId: number | null }>({
  action: '',
  category: '',
  dueAt: '',
  sourceReviewId: null,
})

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))

async function load(): Promise<void> {
  loading.value = true
  try {
    const result = await listImprovementActions({
      page: page.value,
      size,
      status: statusFilter.value || undefined,
    })
    items.value = result.items
    total.value = result.total
    items.value.forEach((item) => {
      if (item.verifiedEventId && item.applicationId) {
        void loadEvents(item.applicationId)
      }
    })
    error.value = ''
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '加载失败'
  } finally {
    loading.value = false
  }
}

/** 按投递懒加载面试轮次（缓存），失败降级为空列表不影响看板。 */
async function loadEvents(applicationId: number | null): Promise<void> {
  if (!applicationId || eventsByApp[applicationId]) {
    return
  }
  try {
    eventsByApp[applicationId] = (await listInterviewEvents({ applicationId, size: 100 })).items
  } catch {
    eventsByApp[applicationId] = []
  }
}

async function create(): Promise<void> {
  if (!draft.action.trim()) {
    error.value = '请填写改进行动'
    return
  }
  saving.value = true
  error.value = ''
  try {
    await createImprovementAction({
      action: draft.action.trim(),
      category: draft.category.trim() || null,
      dueAt: draft.dueAt ? new Date(draft.dueAt).toISOString() : null,
      sourceReviewId: draft.sourceReviewId,
    })
    notice.value = '已添加改进行动'
    draft.action = ''
    draft.category = ''
    draft.dueAt = ''
    draft.sourceReviewId = null
    formOpen.value = false
    page.value = 1
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '新增行动失败'
  } finally {
    saving.value = false
  }
}

async function changeStatus(item: ImprovementAction, event: Event): Promise<void> {
  const status = (event.target as HTMLSelectElement).value as ImprovementActionStatus
  error.value = ''
  try {
    await updateImprovementAction(item.id, { status })
    notice.value = `已更新为「${ACTION_STATUS_TEXT[status] ?? status}」`
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '更新状态失败'
    await load()
  }
}

function editEvidence(item: ImprovementAction): void {
  evidenceId.value = item.id
  evidenceDraft.value = item.evidence ?? ''
  verifyEventId.value = item.verifiedEventId ?? null
  void loadEvents(item.applicationId ?? null)
}

async function saveEvidence(item: ImprovementAction): Promise<void> {
  error.value = ''
  try {
    await updateImprovementAction(item.id, {
      evidence: evidenceDraft.value.trim() || null,
      verifiedEventId: verifyEventId.value,
    })
    evidenceId.value = null
    notice.value = '验证证据已保存'
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存证据失败'
  }
}

/** 已关联的验证轮次：事件尚未加载或已删除时回退显示事件 ID。 */
const verifiedEvents = computed(() => {
  const map: Record<number, InterviewEventListItem> = {}
  items.value.forEach((item) => {
    const event = item.applicationId
      ? eventsByApp[item.applicationId]?.find((candidate) => candidate.id === item.verifiedEventId)
      : undefined
    if (event) {
      map[item.id] = event
    }
  })
  return map
})

async function remove(item: ImprovementAction): Promise<void> {
  error.value = ''
  try {
    await deleteImprovementAction(item.id)
    confirmId.value = null
    if (items.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    notice.value = '改进行动已删除'
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除失败'
  }
}

function search(): void {
  page.value = 1
  void load()
}

function go(delta: number): void {
  const next = page.value + delta
  if (next < 1 || next > pages.value) {
    return
  }
  page.value = next
  void load()
}

function dueText(value: string | null | undefined): string {
  const day = formatDate(value, '')
  return day ? `截止 ${day}` : ''
}

onMounted(load)
</script>

<template>
  <div class="page" :class="{ embedded }">
    <header v-if="!embedded" class="page-head">
      <p class="lead">
        复盘确认后生成的行动会汇总到这里：按「待开始 → 进行中 → 已验证」推进，并在后续面试中记录验证证据。
      </p>
      <button
        type="button"
        class="btn"
        :class="formOpen || evidenceId !== null || (!loading && !items.length) ? 'ghost' : 'primary'"
        @click="formOpen = !formOpen"
      >
        {{ formOpen ? '收起' : '新增行动' }}
      </button>
    </header>

    <section v-if="formOpen" class="form">
      <div class="card-head panel-head">
        <h2 class="card-title">新增改进行动</h2>
        <span class="meta">行动尽量具体、可验证；后续面试中可记录验证证据</span>
      </div>
      <label class="field">
        <span class="field-label">改进行动</span>
        <textarea
          v-model="draft.action"
          class="textarea"
          rows="3"
          maxlength="500"
          placeholder="具体、可执行的行动，如「手写 JVM 内存模型笔记并口述一遍」"
        />
      </label>
      <div class="form-grid">
        <label class="field">
          <span class="field-label">分类</span>
          <input v-model="draft.category" class="input" maxlength="64" placeholder="知识点补强 / 表达结构" />
        </label>
        <label class="field">
          <span class="field-label">截止日期</span>
          <DateTimeField v-model="draft.dueAt" :with-time="false" />
        </label>
      </div>
      <div class="actions">
        <button type="button" class="btn primary" :disabled="saving" @click="create">
          {{ saving ? '保存中…' : '保存' }}
        </button>
        <button type="button" class="btn ghost" @click="formOpen = false">取消</button>
      </div>
    </section>

    <div class="filters">
      <select v-model="statusFilter" class="select filter-status" aria-label="状态筛选" @change="search">
        <option value="">全部状态</option>
        <option v-for="status in ACTION_STATUSES" :key="status" :value="status">
          {{ ACTION_STATUS_TEXT[status] }}
        </option>
      </select>
      <button type="button" class="btn ghost" @click="search">刷新</button>
      <button
        v-if="embedded && (loading || items.length)"
        type="button"
        class="btn add-action"
        :class="formOpen || evidenceId !== null ? 'ghost' : 'primary'"
        @click="formOpen = !formOpen"
      >
        {{ formOpen ? '收起' : '新增行动' }}
      </button>
    </div>

    <div v-if="error" class="banner danger">{{ error }}</div>
    <div v-else-if="notice" class="banner success">{{ notice }}</div>

    <section v-if="loading" class="skeleton">
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </section>

    <EmptyState
      v-else-if="!items.length"
      title="还没有改进行动"
      hint="在复盘详情中确认分析会自动生成行动，也可以在这里手动补充。"
      action-label="新增行动"
      @action="formOpen = true"
    />

    <template v-else>
      <section class="action-sheet">
        <div class="list-head" aria-hidden="true">
          <span>改进行动</span>
          <span class="head-actions-cell">操作</span>
        </div>
        <ul class="list">
          <li v-for="item in items" :key="item.id" class="row">
            <div class="row-main">
              <div class="row-title-line">
                <strong class="row-title">{{ item.action }}</strong>
                <span class="status" :class="ACTION_STATUS_TONE[item.status]">
                  {{ ACTION_STATUS_TEXT[item.status] ?? item.status }}
                </span>
                <span v-if="item.category" class="tag">{{ item.category }}</span>
              </div>
              <p class="row-meta">
                <span v-if="dueText(item.dueAt)" class="numeric">{{ dueText(item.dueAt) }}</span>
                <RouterLink v-if="item.sourceReviewId" :to="`/reviews/${item.sourceReviewId}`" class="link">
                  来源复盘 #{{ item.sourceReviewId }}
                </RouterLink>
              </p>
              <p v-if="item.evidence" class="row-evidence">证据：{{ item.evidence }}</p>
              <p v-if="item.verifiedEventId" class="row-evidence verified">
                <template v-if="verifiedEvents[item.id]">
                  验证于 第 {{ verifiedEvents[item.id].roundNo }} 轮 ·
                  {{ formatDate(verifiedEvents[item.id].interviewTime) }}
                  <RouterLink
                    v-if="verifiedEvents[item.id].reviewSessionId"
                    :to="`/reviews/${verifiedEvents[item.id].reviewSessionId}`"
                    class="link"
                  >
                    复盘 →
                  </RouterLink>
                </template>
                <template v-else>验证于面试 #{{ item.verifiedEventId }}</template>
              </p>
              <div v-if="evidenceId === item.id" class="evidence-editor">
                <label class="field verify-pick">
                  <span class="field-label">验证面试</span>
                  <select v-model.number="verifyEventId" class="select" aria-label="验证面试">
                    <option :value="null">不关联</option>
                    <option
                      v-for="event in eventsByApp[item.applicationId ?? 0] ?? []"
                      :key="event.id"
                      :value="event.id"
                    >
                      第 {{ event.roundNo }} 轮 · {{ ROUND_TYPE_TEXT[event.roundType] ?? event.roundType }} ·
                      {{ formatDate(event.interviewTime) }}
                    </option>
                  </select>
                </label>
                <label class="field">
                  <span class="field-label">验证方式与结果</span>
                  <textarea
                    v-model="evidenceDraft"
                    class="textarea"
                    rows="2"
                    maxlength="2000"
                    placeholder="写下验证方式与结果"
                  />
                </label>
                <div class="actions">
                  <button type="button" class="btn primary" @click="saveEvidence(item)">保存证据</button>
                  <button type="button" class="btn ghost quiet" @click="evidenceId = null">取消</button>
                </div>
              </div>
            </div>
            <div class="row-actions">
              <select
                :value="item.status"
                class="select status-select"
                aria-label="更新行动状态"
                @change="changeStatus(item, $event)"
              >
                <option v-for="status in ACTION_STATUSES" :key="status" :value="status">
                  {{ ACTION_STATUS_TEXT[status] }}
                </option>
              </select>
              <button type="button" class="link" @click="editEvidence(item)">验证证据</button>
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
  </div>
</template>

<style scoped>
.page {
  gap: 24px;
}

.page.embedded {
  gap: 24px;
}

.lead {
  margin: 0;
  max-width: 680px;
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
}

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

.actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.filters .filter-status {
  width: 140px;
}

.filters .add-action {
  margin-left: auto;
}

.action-sheet {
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
  font-size: 16px;
  font-weight: 600;
  line-height: 1.55;
  letter-spacing: -0.005em;
}

.row-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  margin: 4px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.55;
  font-variant-numeric: tabular-nums;
}

/* 证据按批注处理：左侧细墨线；已验证的轮次用松绿线区分 */
.row-evidence {
  margin: 8px 0 0;
  padding-left: 10px;
  border-left: 2px solid var(--border-strong);
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.65;
}

.row-evidence.verified {
  border-left-color: var(--success);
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

.row-actions .status-select {
  width: auto;
  height: 32px;
  padding: 0 10px;
}

.evidence-editor {
  display: grid;
  grid-template-columns: 240px minmax(0, 1fr);
  gap: 12px;
  align-items: start;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px dashed var(--border-strong);
}

.evidence-editor .actions {
  grid-column: 1 / -1;
}

.pager {
  justify-content: center;
}
</style>
