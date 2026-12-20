<script setup lang="ts">
/**
 * 模拟面试房间（F3）：出题轮询 → 逐题作答 / 跳过 → 追问 → 交卷 → 评估报告。
 * 会话内支持 Provider + Model 两级切换，执行中与终态按契约禁用。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  answerInterviewQuestion,
  getInterviewEvaluation,
  getInterviewSession,
  retryInterviewQuestions,
  skipInterviewQuestion,
  submitInterviewSession,
  switchInterviewModel,
  type InterviewEvaluation,
  type InterviewQuestion,
  type InterviewSessionDetail,
} from '@/api/interview'
import { listProviders, type LlmProvider } from '@/api/llm'
import { formatDateTime } from '@/utils/format'
import {
  DIFFICULTY_TEXT,
  QUESTION_TYPE_TEXT,
  SESSION_STATUS_TEXT,
  SESSION_STATUS_TONE,
  evaluationStatusText,
  nextQuestion,
  progressText,
  scoreTone,
} from '@/utils/interview'

const route = useRoute()
const router = useRouter()
const sessionId = Number(route.params.id)

const detail = ref<InterviewSessionDetail | null>(null)
const evaluation = ref<InterviewEvaluation | null>(null)
const providers = ref<LlmProvider[]>([])
const loading = ref(true)
const actionBusy = ref(false)
const error = ref('')
const notice = ref('')
const answerText = ref('')
const submitConfirm = ref(false)
const skipTarget = ref<number | null>(null)
const showAnswered = ref(false)
const modelForm = reactive({ providerKey: '', model: '' })

const questions = computed(() => detail.value?.questions ?? [])
const current = computed(() => nextQuestion(questions.value))
const status = computed(() => detail.value?.status ?? 'PREPARING')
const answered = computed(() =>
  questions.value.filter((item) => item.answerStatus !== 'UNANSWERED'),
)
const unanswered = computed(() =>
  questions.value.filter((item) => item.answerStatus === 'UNANSWERED').length,
)
const running = computed(() => status.value === 'PREPARING' || status.value === 'GENERATING')
const evaluating = computed(
  () =>
    status.value === 'SUBMITTED' &&
    (detail.value?.evaluateStatus === 'PENDING' || detail.value?.evaluateStatus === 'PROCESSING'),
)
const evaluationFailed = computed(
  () => detail.value?.evaluateStatus === 'FAILED' || evaluation.value?.status === 'FAILED',
)
const report = computed(() =>
  evaluation.value?.status === 'COMPLETED' ? evaluation.value : null,
)
const canSwitch = computed(() => status.value === 'IN_PROGRESS' || status.value === 'FAILED')
const canSubmit = computed(() => status.value === 'IN_PROGRESS' && questions.value.length > 0)
const models = computed(
  () =>
    providers.value
      .find((item) => item.providerKey === modelForm.providerKey)
      ?.models?.filter((item) => item.enabled) ?? [],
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
  if (!disposed && (running.value || evaluating.value)) {
    timer = setTimeout(() => void refresh(), 1500)
  }
}

async function refresh(initial = false): Promise<void> {
  if (initial) {
    loading.value = true
  }
  try {
    const data = await getInterviewSession(sessionId)
    detail.value = data
    syncModel()
    if (data.status === 'SUBMITTED' || data.status === 'COMPLETED') {
      await loadEvaluation()
    }
    error.value = ''
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '加载失败'
  } finally {
    loading.value = false
    schedule()
  }
}

async function loadEvaluation(): Promise<void> {
  try {
    evaluation.value = await getInterviewEvaluation(sessionId)
  } catch {
    // 未交卷时评估接口返回 409；此时不展示评估信息
    evaluation.value = null
  }
}

async function loadProviders(): Promise<void> {
  try {
    providers.value = await listProviders()
    syncModel()
  } catch {
    providers.value = []
  }
}

function syncModel(): void {
  const providerKey = detail.value?.currentProviderKey ?? ''
  const model = detail.value?.currentModel ?? ''
  if (!modelForm.providerKey && providerKey) {
    modelForm.providerKey = providerKey
  }
  if (!modelForm.model && model) {
    modelForm.model = model
  }
}

function onProviderChange(): void {
  modelForm.model =
    models.value.find((item) => item.isDefault)?.modelName ?? models.value[0]?.modelName ?? ''
}

async function switchModel(): Promise<void> {
  if (!modelForm.providerKey || !modelForm.model) {
    error.value = '请选择 Provider 与模型'
    return
  }
  actionBusy.value = true
  error.value = ''
  try {
    await switchInterviewModel(sessionId, modelForm.providerKey, modelForm.model)
    notice.value = '会话模型已切换，只影响后续出题、追问与评估'
    await refresh()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '切换失败'
  } finally {
    actionBusy.value = false
  }
}

async function answer(): Promise<void> {
  const question = current.value
  if (!question) {
    return
  }
  const text = answerText.value.trim()
  if (!text) {
    error.value = '请先输入回答'
    return
  }
  actionBusy.value = true
  error.value = ''
  notice.value = ''
  try {
    await answerInterviewQuestion(sessionId, question.questionIndex, text)
    answerText.value = ''
    notice.value = '作答已保存'
    await refresh()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '提交失败'
  } finally {
    actionBusy.value = false
  }
}

async function skip(): Promise<void> {
  const question = current.value
  if (!question) {
    return
  }
  actionBusy.value = true
  error.value = ''
  try {
    await skipInterviewQuestion(sessionId, question.questionIndex)
    skipTarget.value = null
    answerText.value = ''
    notice.value = '已跳过本题，按 0 分计入总分'
    await refresh()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '跳过失败'
  } finally {
    actionBusy.value = false
  }
}

async function submit(): Promise<void> {
  actionBusy.value = true
  error.value = ''
  try {
    await submitInterviewSession(sessionId)
    submitConfirm.value = false
    notice.value = '已交卷，正在生成评估报告…'
    await refresh()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '交卷失败'
  } finally {
    actionBusy.value = false
  }
}

async function retry(): Promise<void> {
  actionBusy.value = true
  error.value = ''
  try {
    await retryInterviewQuestions(sessionId)
    notice.value = '已重新触发出题'
    await refresh()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '重试失败'
  } finally {
    actionBusy.value = false
  }
}

function questionStatusText(item: InterviewQuestion): string {
  if (item.answerStatus === 'ANSWERED') {
    return '已作答'
  }
  return item.answerStatus === 'SKIPPED' ? '已跳过' : '未作答'
}

function questionStatusTone(item: InterviewQuestion): string {
  if (item.answerStatus === 'ANSWERED') {
    return 'success'
  }
  return item.answerStatus === 'SKIPPED' ? 'warning' : 'muted'
}

function difficultyTone(difficulty: string): string {
  if (difficulty === 'EASY') {
    return 'success'
  }
  return difficulty === 'HARD' ? 'danger' : 'warning'
}

function refs(): string {
  const parts = [
    detail.value?.resumeFileName,
    detail.value?.jobPositionTitle,
    detail.value?.companyName,
  ].filter(Boolean)
  return parts.length ? parts.join(' · ') : '仅方向出题'
}

onMounted(async () => {
  await Promise.all([refresh(true), loadProviders()])
})
onBeforeUnmount(() => {
  disposed = true
  clearTimer()
})
</script>

<template>
  <div class="room page">
    <header class="room-head">
      <div class="head-main">
        <button type="button" class="back" @click="router.push('/interviews')">← 返回面试列表</button>
        <h1>{{ detail?.directionLabel ?? '模拟面试' }}</h1>
        <p class="meta">{{ refs() }}</p>
      </div>
      <div class="head-status">
        <span class="status" :class="SESSION_STATUS_TONE[status]">
          {{ SESSION_STATUS_TEXT[status] ?? status }}
        </span>
        <span v-if="detail?.currentProviderKey" class="model-label">
          {{ detail.currentProviderKey }} / {{ detail.currentModel }}
        </span>
      </div>
    </header>

    <section class="model-switch">
      <span class="model-title">会话模型</span>
      <select
        v-model="modelForm.providerKey"
        class="select model-select"
        :disabled="!canSwitch"
        aria-label="会话 Provider"
        @change="onProviderChange"
      >
        <option value="" disabled>选择 Provider</option>
        <option v-for="item in providers" :key="item.providerKey" :value="item.providerKey">
          {{ item.label }}
        </option>
      </select>
      <select
        v-model="modelForm.model"
        class="select model-select"
        :disabled="!canSwitch"
        aria-label="会话模型"
      >
        <option value="" disabled>选择模型</option>
        <option v-for="item in models" :key="item.modelName" :value="item.modelName">
          {{ item.label || item.modelName }}
        </option>
      </select>
      <button type="button" class="btn ghost" :disabled="!canSwitch || actionBusy" @click="switchModel">
        切换模型
      </button>
      <span class="hint">{{ canSwitch ? '仅影响后续出题、追问与评估' : '当前状态不可切换模型' }}</span>
    </section>

    <div v-if="error" class="banner danger">{{ error }}</div>
    <div v-else-if="notice" class="banner success">{{ notice }}</div>

    <section v-if="loading" class="state-card">
      <h3>正在加载面试…</h3>
    </section>

    <section v-else-if="status === 'PREPARING'" class="state-card">
      <h3>正在生成题目…</h3>
      <p>
        共 {{ detail?.questionCount }} 道主问题，每题 {{ detail?.followUpCount }} 个追问；
        生成完成后会自动进入答题。
      </p>
    </section>

    <section v-else-if="status === 'FAILED'" class="state-card danger">
      <h3>出题失败</h3>
      <p>{{ detail?.error || '模型暂时不可用' }}</p>
      <p class="hint">已自动重试 {{ detail?.retryCount ?? 0 }} 次，可切换模型后重新生成。</p>
      <button type="button" class="btn primary" :disabled="actionBusy" @click="retry">重新生成题目</button>
    </section>

    <template v-else-if="status === 'IN_PROGRESS' || status === 'GENERATING'">
      <div class="progress-line">
        <div class="progress-track" aria-hidden="true">
          <div
            class="progress-value"
            :style="{
              width: `${questions.length ? Math.min(100, Math.round(((detail?.answeredCount ?? 0) / questions.length) * 100)) : 0}%`,
            }"
          />
        </div>
        <span class="progress-text numeric">{{ progressText(detail?.answeredCount ?? 0, questions.length) }}</span>
        <span v-if="status === 'GENERATING'" class="tag warning">正在生成追问…</span>
      </div>

      <section v-if="current" class="question-card">
        <div class="q-head">
          <span class="tag primary">第 {{ current.questionIndex }} 题</span>
          <span class="tag">{{ QUESTION_TYPE_TEXT[current.type] ?? current.type }}</span>
          <span class="tag" :class="difficultyTone(current.difficulty)">
            {{ DIFFICULTY_TEXT[current.difficulty] ?? current.difficulty }}
          </span>
          <span v-if="current.topicSummary" class="topic">{{ current.topicSummary }}</span>
        </div>
        <p class="q-content">{{ current.content }}</p>
        <textarea
          v-model="answerText"
          class="textarea answer-box"
          rows="7"
          maxlength="5000"
          placeholder="写下你的回答，尽量包含具体做法、取舍与结果…"
          :disabled="status === 'GENERATING'"
        />
        <div class="q-actions">
          <button
            type="button"
            class="btn primary"
            :disabled="actionBusy || status === 'GENERATING'"
            @click="answer"
          >
            {{ actionBusy ? '提交中…' : '提交作答' }}
          </button>
          <template v-if="skipTarget === current.questionIndex">
            <button type="button" class="link danger" :disabled="actionBusy" @click="skip">
              确认跳过
            </button>
            <button type="button" class="link" @click="skipTarget = null">取消</button>
          </template>
          <button
            v-else
            type="button"
            class="link skip-link"
            :disabled="status === 'GENERATING'"
            @click="skipTarget = current.questionIndex"
          >
            跳过本题
          </button>
        </div>
        <p class="hint">提交后不可修改；主问题提交后会自动生成追问。</p>
      </section>

      <section v-else class="state-card">
        <h3>所有题目都已处理</h3>
        <p>可以交卷生成评估报告。</p>
      </section>

      <section class="answered">
        <button type="button" class="btn ghost quiet answered-toggle" @click="showAnswered = !showAnswered">
          {{ showAnswered ? '收起' : '查看' }}已答题目（{{ answered.length }}）
        </button>
        <ul v-if="showAnswered" class="answered-list">
          <li v-for="item in answered" :key="item.questionIndex">
            <div class="answered-head">
              <span>第 {{ item.questionIndex }} 题 · {{ QUESTION_TYPE_TEXT[item.type] ?? item.type }}</span>
              <span class="status" :class="questionStatusTone(item)">{{ questionStatusText(item) }}</span>
            </div>
            <p class="answered-q">{{ item.content }}</p>
            <p v-if="item.answer" class="answered-a">回答：{{ item.answer }}</p>
          </li>
        </ul>
      </section>

      <section class="submit-bar">
        <span>
          还有 {{ unanswered }} 题未作答；跳过与未答按 0 分计入总分，交卷后答案不可修改。
        </span>
        <div class="submit-actions">
          <template v-if="submitConfirm">
            <button type="button" class="btn danger" :disabled="actionBusy" @click="submit">
              确认交卷
            </button>
            <button type="button" class="btn ghost" @click="submitConfirm = false">取消</button>
          </template>
          <button
            v-else
            type="button"
            class="btn ghost"
            :disabled="!canSubmit || actionBusy"
            @click="submitConfirm = true"
          >
            交卷并评估
          </button>
        </div>
      </section>
    </template>

    <template v-else-if="status === 'SUBMITTED'">
      <section v-if="evaluationFailed" class="state-card danger">
        <h3>评估失败</h3>
        <p>{{ detail?.evaluateError || evaluation?.error || '模型暂时不可用' }}</p>
        <p class="hint">
          已自动重试 {{ detail?.evaluateRetryCount ?? evaluation?.retryCount ?? 0 }} 次；
          逐题作答已保存，可稍后刷新查看。
        </p>
      </section>
      <section v-else class="state-card">
        <h3>已交卷，正在生成评估报告…</h3>
        <p>{{ evaluationStatusText(detail?.evaluateStatus ?? 'PROCESSING') }}；完成后自动展示总分与逐题点评。</p>
      </section>
    </template>

    <section v-else-if="status === 'COMPLETED' && !report" class="state-card">
      <h3>评估报告加载中…</h3>
    </section>

    <section v-if="report" class="report">
      <div class="score-head">
        <div class="score-big num-hero" :class="scoreTone(report.overallScore)">
          {{ report.overallScore ?? '—' }}
        </div>
        <div class="score-summary">
          <h3>评估完成</h3>
          <p>{{ report.summary || '暂无整体评语' }}</p>
        </div>
      </div>

      <div class="categories">
        <div v-for="item in report.categories" :key="item.key" class="cat-row">
          <div class="cat-head">
            <span>{{ item.label }}</span>
            <strong class="numeric">{{ item.score }}</strong>
          </div>
          <div class="track">
            <div
              class="fill"
              :class="scoreTone(item.score)"
              :style="{ width: `${Math.max(0, Math.min(100, item.score))}%` }"
            />
          </div>
        </div>
      </div>

      <div class="two-col">
        <div class="note-col">
          <h4>优势</h4>
          <ul>
            <li v-for="(item, index) in report.strengths" :key="`s-${index}`">{{ item }}</li>
          </ul>
        </div>
        <div class="note-col">
          <h4>改进建议</h4>
          <ul>
            <li v-for="(item, index) in report.improvements" :key="`i-${index}`">{{ item }}</li>
          </ul>
        </div>
      </div>

      <p class="hint report-meta">
        {{ report.llmProvider }} / {{ report.llmModel }} · {{ formatDateTime(report.evaluatedAt) }}
      </p>

      <section class="review">
        <h4>逐题点评</h4>
        <article v-for="item in questions" :key="item.questionIndex" class="review-item">
          <div class="review-head">
            <span>第 {{ item.questionIndex }} 题 · {{ QUESTION_TYPE_TEXT[item.type] ?? item.type }}</span>
            <span class="status" :class="questionStatusTone(item)">{{ questionStatusText(item) }}</span>
            <strong v-if="item.score != null" class="numeric">{{ item.score }} 分</strong>
          </div>
          <p class="review-q">{{ item.content }}</p>
          <p v-if="item.answer" class="review-a">你的回答：{{ item.answer }}</p>
          <p v-if="item.feedback" class="review-feedback">点评：{{ item.feedback }}</p>
          <p v-if="item.referenceAnswer" class="review-ref">参考答案：{{ item.referenceAnswer }}</p>
          <p v-if="item.keyPoints?.length" class="review-key">关键点：{{ item.keyPoints.join('、') }}</p>
          <p v-if="item.answerStatus !== 'ANSWERED'" class="review-skip">未作答，按 0 分计入总分。</p>
        </article>
      </section>
    </section>
  </div>
</template>

<style scoped>
.room {
  gap: 24px;
}

.room-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
}

.head-main {
  min-width: 0;
}

.back {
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

.room-head h1 {
  margin: 8px 0 0;
  color: var(--text);
  line-height: 1.25;
}

.room-head .meta {
  margin: 6px 0 0;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.head-status {
  display: flex;
  flex: 0 0 auto;
  flex-direction: column;
  align-items: flex-end;
  gap: 8px;
  padding-top: 4px;
}

.model-label {
  padding: 2px 8px;
  border: 1px solid var(--border);
  border-radius: var(--radius-tag);
  background: var(--surface-muted);
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  line-height: 1.5;
}

/* 会话模型切换：单行纸带 */
.model-switch {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 12px 16px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.model-title {
  color: var(--text-2);
  font-size: var(--fs-sm);
  font-weight: 600;
}

.model-select {
  width: auto;
  min-width: 170px;
  padding: 0 10px;
}

.model-switch .hint {
  margin-left: auto;
}

.hint {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.state-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 24px 26px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-left: 3px solid var(--primary);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.state-card.danger {
  border-left-color: var(--danger);
}

.state-card h3 {
  margin: 0;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 20px;
  font-weight: 600;
  line-height: 1.4;
}

.state-card p {
  margin: 0;
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
}

.state-card .btn {
  align-self: flex-start;
  margin-top: 4px;
}

.progress-line {
  display: flex;
  align-items: center;
  gap: 12px;
  color: var(--text-2);
  font-size: var(--fs-sm);
}

.progress-track {
  flex: 1;
  height: 4px;
  border-radius: 999px;
  background: var(--border);
  overflow: hidden;
}

.progress-value {
  height: 100%;
  border-radius: 999px;
  background: var(--primary);
  transition: width var(--dur-3) var(--ease);
}

.progress-text {
  flex: 0 0 auto;
  font-weight: 500;
}

.question-card {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 24px 28px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.q-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.topic {
  margin-left: 4px;
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.q-content {
  margin: 0;
  max-width: var(--measure-read);
  color: var(--text);
  font-family: var(--font-serif);
  font-size: var(--fs-title-lg);
  font-weight: 600;
  line-height: 1.62;
  letter-spacing: -0.01em;
}

.answer-box {
  min-height: 190px;
  font-size: var(--fs-body);
  line-height: 1.75;
}

.q-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
}

.skip-link {
  color: var(--text-2);
}

.skip-link:hover:not(:disabled) {
  color: var(--primary);
}

.answered {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
}

.answered-toggle {
  align-self: flex-start;
}

.answered-list {
  width: 100%;
  list-style: none;
  margin: 0;
  padding: 0;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
  overflow: hidden;
}

.answered-list li {
  padding: 14px 20px;
  border-top: 1px solid var(--border);
}

.answered-list li:first-child {
  border-top: none;
}

.answered-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.answered-q {
  margin: 8px 0 0;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 16px;
  font-weight: 600;
  line-height: 1.6;
}

.answered-a {
  margin: 6px 0 0;
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
  white-space: pre-wrap;
}

.submit-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  padding: 14px 18px;
  background: var(--surface-muted);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.submit-actions {
  display: flex;
  flex: 0 0 auto;
  gap: 8px;
}

.report {
  display: flex;
  flex-direction: column;
  gap: 26px;
  padding: 28px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.score-head {
  display: flex;
  align-items: center;
  gap: 28px;
  padding-bottom: 24px;
  border-bottom: 1px solid var(--border);
}

.score-big.high {
  color: var(--score-high);
}

.score-big.mid {
  color: var(--score-mid);
}

.score-big.low {
  color: var(--score-low);
}

.score-summary {
  min-width: 0;
}

.score-summary h3 {
  margin: 0;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: var(--fs-title-lg);
  font-weight: 600;
  line-height: 1.35;
}

.score-summary p {
  margin: 8px 0 0;
  max-width: var(--measure-read);
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.8;
}

.categories {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px 28px;
}

.cat-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.cat-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 12px;
  color: var(--text-2);
  font-size: var(--fs-sm);
}

.cat-head strong {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.track {
  height: 7px;
  border-radius: 999px;
  background: var(--surface-muted);
  box-shadow: inset 0 1px 1px var(--border);
  overflow: hidden;
}

.fill {
  height: 100%;
  border-radius: 999px;
  transition: width var(--dur-3) var(--ease);
}

.fill.high {
  background: var(--score-high);
}

.fill.mid {
  background: var(--score-mid);
}

.fill.low {
  background: var(--score-low);
}

.two-col {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 24px;
  padding-top: 22px;
  border-top: 1px solid var(--border);
}

.note-col {
  padding-left: 16px;
  border-left: 2px solid var(--border-strong);
}

.note-col:first-child {
  border-left-color: var(--success);
}

.note-col:last-child {
  border-left-color: var(--accent);
}

.two-col h4,
.review h4 {
  margin: 0 0 10px;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.two-col ul {
  margin: 0;
  padding-left: 18px;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.85;
}

.report-meta {
  padding-top: 2px;
}

.review {
  display: flex;
  flex-direction: column;
  padding-top: 22px;
  border-top: 1px solid var(--border);
}

.review > h4 {
  margin: 0 0 6px;
  font-size: var(--fs-h2);
}

.review-item {
  padding: 16px 0;
  border-top: 1px solid var(--border);
}

.review-item:first-of-type {
  padding-top: 8px;
  border-top: none;
}

.review-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  color: var(--text-2);
  font-size: var(--fs-sm);
}

.review-head strong {
  margin-left: auto;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.review-q {
  margin: 8px 0 0;
  max-width: var(--measure-read);
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 16px;
  font-weight: 600;
  line-height: 1.7;
}

.review-a,
.review-feedback,
.review-key,
.review-skip {
  margin: 6px 0 0;
  max-width: var(--measure-read);
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.75;
  white-space: pre-wrap;
}

.review-a {
  font-size: var(--fs-body);
}

.review-key {
  color: var(--text-3);
}

.review-ref {
  margin: 8px 0 0;
  max-width: var(--measure-read);
  padding: 10px 14px;
  border-left: 2px solid var(--accent);
  border-radius: 0 var(--radius-btn) var(--radius-btn) 0;
  background: var(--surface-muted);
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.75;
  white-space: pre-wrap;
}

.review-skip {
  color: var(--warning);
  font-weight: 500;
}
</style>
