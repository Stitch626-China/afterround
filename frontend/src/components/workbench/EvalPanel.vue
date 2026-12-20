<script setup lang="ts">
/**
 * 评测与基线面板：选场景发起评测、查看运行结果、自动与基线/可比运行对比、维护基线记录。
 * 评测使用当前生效提示词与模型快照；基线只是被贴标签的运行，不重跑；配置变更不会自动触发评测。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  activateEvalBaseline,
  cancelEvalRun,
  compareEvalRuns,
  createEvalBaseline,
  createEvalRun,
  getEvalRun,
  listEvalBaselines,
  listEvalRuns,
  listEvalScenes,
  type EvalBaselineSummary,
  type EvalRunCompare,
  type EvalRunDetail,
  type EvalRunSummary,
  type EvalSceneSummary,
} from '@/api/eval'
import { shortTime } from '@/utils/prompt'
import {
  caseCounts,
  caseStatusLabel,
  changeLabel,
  compareVerdict,
  formatDuration,
  formatRate,
  formatTokens,
  isTerminal,
  progressPercent,
  runStatusLabel,
} from '@/utils/eval'

const props = withDefaults(defineProps<{ initialScenes?: string[] }>(), { initialScenes: () => [] })
const emit = defineEmits<{ (e: 'go-models'): void }>()

type ChangeFilter = 'CHANGED' | 'FIXED' | 'REGRESSED' | 'SCORE_DRIFT' | 'TAG_CHANGED' | ''

const CHANGE_FILTERS: { value: ChangeFilter; label: string }[] = [
  { value: 'CHANGED', label: '有变化' },
  { value: 'REGRESSED', label: '新增失败' },
  { value: 'FIXED', label: '修复' },
  { value: 'SCORE_DRIFT', label: '分数漂移' },
  { value: 'TAG_CHANGED', label: '标签变化' },
  { value: '', label: '全部' },
]

const scenes = ref<EvalSceneSummary[]>([])
const runs = ref<EvalRunSummary[]>([])
const compareRuns = ref<EvalRunSummary[]>([])
const baselines = ref<EvalBaselineSummary[]>([])
const baselineTotal = ref(0)
const baselinePage = ref(1)
const selected = ref<string[]>([])
const repeat = ref<1 | 2>(1)
const detail = ref<EvalRunDetail | null>(null)
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const startOpen = ref(false)
const cancelOpen = ref(false)
const baselineOpen = ref(false)
const baselineLabel = ref('')
const activating = ref<number | null>(null)
const caseFilter = ref<'PROBLEM' | 'ALL' | 'PASS'>('PROBLEM')
const leftId = ref<number | null>(null)
const rightId = ref<number | null>(null)
const compare = ref<EvalRunCompare | null>(null)
const comparing = ref(false)
const compareError = ref('')
const changeFilter = ref<ChangeFilter>('CHANGED')
let timer: number | undefined
let compareSeq = 0

const selectableScenes = computed(() => scenes.value.filter((scene) => scene.model))
const allSelected = computed(() => selectableScenes.value.length > 0
  && selectableScenes.value.every((scene) => selected.value.includes(scene.scene)))
const selectedScenes = computed(() => scenes.value.filter((scene) => selected.value.includes(scene.scene)))
const totalSelectedCases = computed(() => selectedScenes.value.reduce((sum, scene) => sum + scene.caseCount, 0))
const totalCases = computed(() => scenes.value.reduce((sum, scene) => sum + scene.caseCount, 0))
const activeRun = computed(() => runs.value.find((run) => !isTerminal(run.status)) ?? null)
const canStart = computed(() => selected.value.length > 0 && !busy.value && !activeRun.value)

const errorScenes = computed(() => new Set((detail.value?.cases ?? [])
  .filter((item) => item.status === 'ERROR').map((item) => item.scene)))
const cleanScenes = computed(() => (detail.value?.scenes ?? [])
  .filter((scene) => !errorScenes.value.has(scene)))
const canBaseline = computed(() => detail.value?.status === 'COMPLETED'
  && !detail.value.partial && cleanScenes.value.length > 0)
const canRetry = computed(() => detail.value?.status === 'COMPLETED'
  && detail.value.errorCases > 0 && !activeRun.value)
const metrics = computed(() => detail.value?.metrics ?? null)
const hasMetrics = computed(() => !!metrics.value && (metrics.value.l1Total != null
  || metrics.value.l2Total != null || metrics.value.totalTokens != null || metrics.value.avgElapsedMs != null))
const detailCounts = computed(() => caseCounts(detail.value?.cases ?? []))
const progress = computed(() => (detail.value ? progressPercent(detail.value) : 0))
const selectedRunIsBaseline = computed(() => (detail.value ? isCurrentBaselineRun(detail.value) : false))

const STATUS_ORDER: Record<string, number> = {
  ERROR: 0, FAIL: 1, SKIPPED: 2, PENDING: 2, PASS: 3, GRACEFUL: 3,
}
const filteredCases = computed(() => {
  const sorted = [...(detail.value?.cases ?? [])]
    .sort((a, b) => (STATUS_ORDER[a.status] ?? 4) - (STATUS_ORDER[b.status] ?? 4))
  if (caseFilter.value === 'PROBLEM') {
    return sorted.filter((item) => item.status === 'FAIL' || item.status === 'ERROR')
  }
  if (caseFilter.value === 'PASS') {
    return sorted.filter((item) => item.status === 'PASS' || item.status === 'GRACEFUL')
  }
  return sorted
})

const sameRun = computed(() => leftId.value != null && leftId.value === rightId.value)
const dimensions = computed(() => new Set(compare.value?.applicableDimensions ?? []))
const scoreApplicable = computed(() => dimensions.value.has('SCORE_DRIFT'))
const tagApplicable = computed(() => dimensions.value.has('TAG_CHANGE'))
const changeCounts = computed(() => {
  const cases = compare.value?.cases ?? []
  return {
    fixed: compare.value?.regression?.fixedCases ?? 0,
    regressed: compare.value?.regression?.newFailedCases ?? 0,
    drift: compare.value?.regression?.scoreDriftCases ?? 0,
    tagChanged: compare.value?.regression?.tagChangedCases ?? 0,
    unchanged: cases.filter((item) => item.changes.includes('UNCHANGED')).length,
  }
})
const filteredCompareCases = computed(() => {
  const items = compare.value?.cases ?? []
  const active = changeFilter.value
  if (!active) {
    return items
  }
  if (active === 'CHANGED') {
    return items.filter((item) => item.changes.some((change) => change !== 'UNCHANGED'))
  }
  return items.filter((item) => item.changes.includes(active))
})
const verdict = computed(() => (compare.value ? compareVerdict(compare.value) : null))

const runOptions = computed(() => {
  const map = new Map<number, string>()
  const list = compareRuns.value.length ? compareRuns.value : runs.value
  list.forEach((item) => {
    const baseline = baselines.value.find((candidate) => candidate.runId === item.id)
    const parts = [`#${item.id}`, sceneNames(item.scenes)]
    if (baseline) {
      parts.push(`基线「${baseline.label || baseline.promptVersion}」`)
    }
    parts.push(`${runStatusLabel(item.status)}${item.partial ? '（部分重跑）' : ''}`)
    map.set(item.id, parts.join(' · '))
  })
  baselines.value.forEach((item) => {
    if (!map.has(item.runId)) {
      map.set(item.runId, `#${item.runId} · ${sceneName(item.scene)} · 基线「${item.label || item.promptVersion}」`)
    }
  })
  return [...map.entries()].sort((a, b) => b[0] - a[0]).map(([id, label]) => ({ id, label }))
})

function sceneName(key: string): string {
  return scenes.value.find((item) => item.scene === key)?.name ?? key
}

function sceneNames(keys: string[]): string {
  return keys.map(sceneName).join(' / ')
}

/** 完成且非部分重跑才参与完整对比。 */
function isComparableRun(run: Pick<EvalRunSummary, 'status' | 'partial'>): boolean {
  return run.status === 'COMPLETED' && !run.partial
}

function sameSceneSet(left: string[], right: string[]): boolean {
  if (left.length !== right.length) {
    return false
  }
  return [...left].sort().join('|') === [...right].sort().join('|')
}

function isCurrentBaselineRun(run: Pick<EvalRunSummary, 'id'>): boolean {
  return baselines.value.some((item) => item.current && item.runId === run.id)
}

function sideLabel(id: number | null): string {
  if (id == null) {
    return '未选择'
  }
  const baseline = baselines.value.find((item) => item.runId === id)
  return baseline ? `#${id}（基线「${baseline.label || baseline.promptVersion}」）` : `#${id}`
}

function runMeta(run: EvalRunDetail): string {
  return [
    sceneNames(run.scenes),
    `创建 ${shortTime(run.createdAt)}`,
    run.startedAt ? `开始 ${shortTime(run.startedAt)}` : '',
    run.finishedAt ? `结束 ${shortTime(run.finishedAt)}` : '',
  ].filter(Boolean).join(' · ')
}

function rateDelta(value: number | null | undefined): string {
  return value == null ? '—' : `${value > 0 ? '+' : ''}${(value * 100).toFixed(1)}pp`
}

/** 分差方向：与 scoreDrift 同一维度，正=右高，负=左高。 */
function scoreDeltaLabel(value: number | null | undefined): string {
  if (value == null) {
    return '—'
  }
  if (Math.abs(value) < 0.05) {
    return '持平'
  }
  return `${value > 0 ? '右高' : '左高'} ${Math.abs(value).toFixed(1)}`
}

function tagLabel(value: number | null | undefined): string {
  return value == null ? '无标签' : value.toFixed(3)
}

function tokenDelta(value: number | null | undefined): string {
  return value == null ? '—' : `${value > 0 ? '+' : ''}${value.toLocaleString('zh-CN')}`
}

function msDelta(value: number | null | undefined): string {
  if (value == null) {
    return '—'
  }
  if (value === 0) {
    return '0ms'
  }
  return `${value > 0 ? '+' : '-'}${formatDuration(Math.abs(value))}`
}

function costPercentDelta(cost: EvalRunCompare['cost'] | null | undefined): string {
  if (!cost || cost.delta == null || !cost.leftTokens) {
    return ''
  }
  const percent = (cost.delta / cost.leftTokens) * 100
  return `${percent > 0 ? '+' : ''}${percent.toFixed(1)}%`
}

function rateTagClass(value: number | null | undefined): string {
  if (value == null || Math.abs(value) < 0.0005) {
    return ''
  }
  return value > 0 ? 'success' : 'danger'
}

function costTagClass(value: number | null | undefined): string {
  if (value == null || value === 0) {
    return ''
  }
  return value > 0 ? 'danger' : 'success'
}

function latencyTagClass(value: number | null | undefined): string {
  if (value == null || value === 0) {
    return ''
  }
  return value > 0 ? 'danger' : 'success'
}

function changeClass(change: string): string {
  if (change === 'FIXED') {
    return 'success'
  }
  if (change === 'REGRESSED') {
    return 'danger'
  }
  return change === 'UNCHANGED' ? '' : 'warning'
}

function caseStatusClass(status: string): string {
  if (status === 'PASS' || status === 'GRACEFUL') {
    return 'success'
  }
  if (status === 'FAIL') {
    return 'danger'
  }
  return status === 'ERROR' ? 'warning' : ''
}

function assertLabel(value: boolean | null | undefined): string {
  return value == null ? '不适用' : value ? '通过' : '失败'
}

/** 只预选传入的受影响场景，仍由用户手动点开始。 */
function applyInitialScenes(keys: string[]): void {
  if (!keys.length) {
    return
  }
  selected.value = scenes.value
    .filter((scene) => scene.model && keys.includes(scene.scene))
    .map((scene) => scene.scene)
}

function toggle(scene: EvalSceneSummary): void {
  if (!scene.model) {
    return
  }
  selected.value = selected.value.includes(scene.scene)
    ? selected.value.filter((key) => key !== scene.scene)
    : [...selected.value, scene.scene]
}

/** 全选 / 取消全选：再次点击同一按钮清空可勾选场景。 */
function toggleSelectAll(): void {
  selected.value = allSelected.value ? [] : selectableScenes.value.map((scene) => scene.scene)
}

function toSummary(run: EvalRunDetail): EvalRunSummary {
  return {
    id: run.id,
    status: run.status,
    scenes: run.scenes,
    totalCases: run.totalCases,
    completedCases: run.completedCases,
    errorCases: run.errorCases,
    partial: run.partial,
    error: run.error,
    createdAt: run.createdAt,
    startedAt: run.startedAt,
    finishedAt: run.finishedAt,
  }
}

function upsertRun(list: EvalRunSummary[], summary: EvalRunSummary): EvalRunSummary[] {
  const index = list.findIndex((item) => item.id === summary.id)
  if (index >= 0) {
    const next = [...list]
    next[index] = summary
    return next
  }
  return [summary, ...list]
}

function mergeRun(run: EvalRunDetail): void {
  const summary = toSummary(run)
  runs.value = upsertRun(runs.value, summary)
  compareRuns.value = upsertRun(compareRuns.value, summary)
}

/** 为当前查看的运行匹配对照：单场景优先当前基线，其次同场景最近一次已完成运行。 */
function setPairForRun(run: EvalRunDetail | EvalRunSummary | null): void {
  const target = run && isComparableRun(run) ? run : null
  if (!target) {
    leftId.value = null
    rightId.value = null
    return
  }
  const candidates = (compareRuns.value.length ? compareRuns.value : runs.value)
    .filter((item) => item.id !== target.id && isComparableRun(item) && sameSceneSet(item.scenes, target.scenes))
  if (target.scenes.length === 1) {
    const currentBaseline = scenes.value.find((item) => item.scene === target.scenes[0])?.currentBaseline
    if (currentBaseline && currentBaseline.runId !== target.id) {
      leftId.value = currentBaseline.runId
      rightId.value = target.id
      return
    }
    const other = candidates[0] ?? null
    if (currentBaseline && currentBaseline.runId === target.id) {
      leftId.value = target.id
      rightId.value = other?.id ?? null
      return
    }
    if (other) {
      leftId.value = other.id
      rightId.value = target.id
    } else {
      leftId.value = target.id
      rightId.value = null
    }
    return
  }
  const other = candidates[0] ?? null
  if (other) {
    leftId.value = other.id
    rightId.value = target.id
  } else {
    leftId.value = target.id
    rightId.value = null
  }
}

async function refreshScenes(): Promise<void> {
  scenes.value = await listEvalScenes()
}

async function refreshBaselines(): Promise<void> {
  const page = await listEvalBaselines(undefined, 1, 20)
  baselines.value = page.items
  baselineTotal.value = page.total
  baselinePage.value = page.page
}

async function refreshCompare(): Promise<void> {
  const seq = ++compareSeq
  compareError.value = ''
  if (leftId.value == null || rightId.value == null || leftId.value === rightId.value) {
    compare.value = null
    comparing.value = false
    return
  }
  comparing.value = true
  try {
    const result = await compareEvalRuns(leftId.value, rightId.value)
    if (seq !== compareSeq) {
      return
    }
    compare.value = result
    changeFilter.value = 'CHANGED'
  } catch (ex) {
    if (seq !== compareSeq) {
      return
    }
    compare.value = null
    compareError.value = ex instanceof Error ? ex.message : '运行对比失败'
  } finally {
    if (seq === compareSeq) {
      comparing.value = false
    }
  }
}

async function refreshDetail(): Promise<void> {
  if (!detail.value) {
    return
  }
  const id = detail.value.id
  try {
    const updated = await getEvalRun(id)
    if (detail.value?.id !== id) {
      return
    }
    detail.value = updated
    mergeRun(updated)
    if (isTerminal(updated.status)) {
      stopPolling()
      notice.value = `运行 #${updated.id} ${runStatusLabel(updated.status)}`
      await Promise.allSettled([refreshScenes()])
      const pairTarget = isComparableRun(updated) ? updated : runs.value.find(isComparableRun) ?? null
      setPairForRun(pairTarget)
    }
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '评测进度刷新失败'
    stopPolling()
  }
}

function startPolling(): void {
  stopPolling()
  if (detail.value && !isTerminal(detail.value.status)) {
    timer = window.setInterval(() => void refreshDetail(), 3000)
  }
}

function stopPolling(): void {
  if (timer) {
    window.clearInterval(timer)
    timer = undefined
  }
}

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const [sceneList, historyPage, allRunPage, baselineList] = await Promise.all([
      listEvalScenes(),
      listEvalRuns(1, 50, true),
      listEvalRuns(1, 50),
      listEvalBaselines(undefined, 1, 20),
    ])
    scenes.value = sceneList
    runs.value = historyPage.items
    compareRuns.value = allRunPage.items
    baselines.value = baselineList.items
    baselineTotal.value = baselineList.total
    baselinePage.value = baselineList.page
    applyInitialScenes(props.initialScenes)
    const active = runs.value.find((run) => !isTerminal(run.status))
    const target = active ?? runs.value[0] ?? null
    if (target) {
      detail.value = await getEvalRun(target.id)
      if (!isTerminal(detail.value.status)) {
        startPolling()
      }
    }
    const pairTarget = detail.value && isComparableRun(detail.value)
      ? detail.value
      : runs.value.find(isComparableRun) ?? null
    setPairForRun(pairTarget)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '评测与基线数据加载失败'
  } finally {
    loading.value = false
  }
}

async function openRun(runId: number): Promise<void> {
  if (detail.value?.id === runId) {
    return
  }
  error.value = ''
  try {
    const loaded = await getEvalRun(runId)
    detail.value = loaded
    caseFilter.value = 'PROBLEM'
    startPolling()
    const pairTarget = isComparableRun(loaded) ? loaded : runs.value.find(isComparableRun) ?? null
    setPairForRun(pairTarget)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '运行详情加载失败'
  }
}

async function confirmStart(): Promise<void> {
  startOpen.value = false
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const created = await createEvalRun({
      scenes: selected.value as EvalSceneSummary['scene'][],
      repeat: repeat.value,
      retryErrorsOnly: false,
    })
    detail.value = created
    mergeRun(created)
    caseFilter.value = 'PROBLEM'
    notice.value = '评测已开始，使用启动时的模型与提示词快照'
    startPolling()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '评测启动失败'
  } finally {
    busy.value = false
  }
}

async function confirmCancel(): Promise<void> {
  cancelOpen.value = false
  if (!detail.value) {
    return
  }
  busy.value = true
  try {
    detail.value = await cancelEvalRun(detail.value.id)
    mergeRun(detail.value)
    if (isTerminal(detail.value.status)) {
      stopPolling()
    }
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '取消评测失败'
  } finally {
    busy.value = false
  }
}

/** 设为基线：只贴标签并复用运行结果，不重跑。 */
async function confirmBaseline(): Promise<void> {
  baselineOpen.value = false
  if (!detail.value) {
    return
  }
  busy.value = true
  error.value = ''
  try {
    const results = await createEvalBaseline({
      runId: detail.value.id,
      label: baselineLabel.value.trim() || null,
    })
    const created = results.filter((item) => item.created)
    detail.value = { ...detail.value, baselines: results }
    notice.value = created.length
      ? `已设为基线：${created.map((item) => item.scene).join(' / ')}（复用本次结果，未重跑）`
      : results.map((item) => item.reason).filter(Boolean).join('；') || '没有可设为基线的场景'
    baselineLabel.value = ''
    await Promise.allSettled([refreshScenes(), refreshBaselines()])
    const pairTarget = isComparableRun(detail.value) ? detail.value : runs.value.find(isComparableRun) ?? null
    setPairForRun(pairTarget)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '设为基线失败'
  } finally {
    busy.value = false
  }
}

/** 部分重跑：只重跑当前运行的执行错误用例，新运行不参与完整对比。 */
async function retryErrors(): Promise<void> {
  if (!detail.value) {
    return
  }
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const created = await createEvalRun({
      sourceRunId: detail.value.id,
      retryErrorsOnly: true,
      repeat: 1,
    })
    detail.value = created
    mergeRun(created)
    caseFilter.value = 'PROBLEM'
    notice.value = `只重跑 ${created.totalCases} 个执行错误用例；结果标记为部分重跑`
    startPolling()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '重跑失败用例失败'
  } finally {
    busy.value = false
  }
}

/** 只切换当前基线标记，不重跑、不改历史。 */
async function activate(item: EvalBaselineSummary): Promise<void> {
  activating.value = item.id
  error.value = ''
  try {
    await activateEvalBaseline(item.id)
    await Promise.allSettled([refreshBaselines(), refreshScenes()])
    notice.value = `已将「${item.label || item.promptVersion}」设为当前基线`
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '切换基线失败'
  } finally {
    activating.value = null
  }
}

/** 基线历史按创建时间累计，超出首屏时按页追加。 */
async function loadMoreBaselines(): Promise<void> {
  try {
    const page = await listEvalBaselines(undefined, baselinePage.value + 1, 20)
    baselines.value = [...baselines.value, ...page.items]
    baselineTotal.value = page.total
    baselinePage.value = page.page
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '基线加载失败'
  }
}

watch([leftId, rightId], () => void refreshCompare())
watch(() => props.initialScenes, (keys) => applyInitialScenes(keys))
onMounted(load)
onBeforeUnmount(stopPolling)
</script>

<template>
  <section class="eval-panel">
    <p class="lead">
      评测按当前生效提示词与模型跑一遍语料并打分；基线只是被「设为基线」的那次运行，不会重跑。
      选场景后点「开始运行」才会发生，发布提示词或改模型都不会自动触发。
    </p>

    <div v-if="error" class="banner danger">{{ error }}</div>
    <div v-else-if="notice" class="banner success">{{ notice }}</div>

    <div v-if="loading" class="skeleton">
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </div>

    <template v-else>
      <!-- 发起评测 -->
      <section class="block">
        <div class="block-head">
          <div>
            <h3>发起评测</h3>
            <p class="meta">全量 = {{ scenes.length }} 个场景 {{ totalCases }} 例；未配置模型的场景不可勾选。</p>
          </div>
          <button
            type="button"
            class="btn ghost"
            :aria-pressed="allSelected"
            @click="toggleSelectAll"
          >
            {{ allSelected ? '取消全选' : `全量 ${totalCases} 例` }}
          </button>
        </div>

        <div class="scene-grid">
          <article
            v-for="scene in scenes"
            :key="scene.scene"
            class="scene-card"
            :class="{ disabled: !scene.model, selected: selected.includes(scene.scene) }"
          >
            <label class="scene-check">
              <input
                type="checkbox"
                :checked="selected.includes(scene.scene)"
                :disabled="!scene.model"
                :aria-label="`选择${scene.name}`"
                @change="toggle(scene)"
              />
              <span class="scene-name">{{ scene.name }}</span>
              <span class="tag">{{ scene.caseCount }} 例</span>
              <span v-if="scene.currentBaseline" class="tag success">有基线</span>
            </label>
            <dl class="scene-meta">
              <div>
                <dt>模型</dt>
                <dd v-if="scene.model">{{ scene.providerKey }} · {{ scene.model }}</dd>
                <dd v-else class="missing">未配置模型</dd>
              </div>
              <div>
                <dt>提示词</dt>
                <dd>{{ scene.promptVersion }}</dd>
              </div>
              <div>
                <dt>当前基线</dt>
                <dd>
                  {{ scene.currentBaseline
                    ? (scene.currentBaseline.label || `#${scene.currentBaseline.runId}`)
                    : '尚无基线' }}
                </dd>
              </div>
            </dl>
            <p v-if="!scene.model" class="scene-action">
              <button type="button" class="link" @click="emit('go-models')">去配置</button>
            </p>
            <p v-else-if="scene.rebuildReasons.length" class="scene-reasons">
              {{ scene.rebuildReasons.join('；') }}
            </p>
          </article>
        </div>

        <div class="start-bar">
          <div class="start-info">
            <strong>{{ selectedScenes.length }} 个场景 · {{ totalSelectedCases }} 例</strong>
            <span class="meta">使用当前生效版本与模型快照；重复次数可在开始前选择。</span>
          </div>
          <button type="button" class="btn primary" :disabled="!canStart" @click="startOpen = true">
            {{ activeRun ? '已有运行进行中' : '开始运行' }}
          </button>
        </div>
      </section>

      <!-- 当前运行结果 -->
      <section v-if="detail" class="block detail">
        <div class="block-head">
          <div>
            <h3 class="run-title">
              运行 #{{ detail.id }}
              <span
                class="status"
                :class="detail.status === 'COMPLETED' ? 'success' : isTerminal(detail.status) ? 'warning' : 'primary'"
              >
                {{ runStatusLabel(detail.status) }}
              </span>
              <span v-if="detail.partial" class="tag warning">部分重跑</span>
              <span v-if="selectedRunIsBaseline" class="tag success">当前基线</span>
            </h3>
            <p class="meta">{{ runMeta(detail) }}</p>
          </div>
          <div class="detail-actions">
            <button
              v-if="!isTerminal(detail.status)"
              type="button"
              class="btn danger"
              :disabled="busy"
              @click="cancelOpen = true"
            >
              取消运行
            </button>
            <button
              v-if="detail.status === 'COMPLETED' && detail.errorCases > 0"
              type="button"
              class="btn ghost"
              :disabled="busy || !canRetry"
              title="只重跑执行错误（ERROR）用例；结果标记为部分重跑"
              @click="retryErrors"
            >
              重跑失败用例
            </button>
            <button
              type="button"
              class="btn ghost"
              :disabled="busy || !canBaseline"
              :title="canBaseline ? '只贴标签，复用本次运行结果，不重跑' : (detail.status === 'COMPLETED' && !detail.partial ? '所有场景都有执行错误，暂不可设基线' : '仅完成且非部分重跑可设为基线')"
              @click="baselineOpen = true"
            >
              设为基线
            </button>
          </div>
        </div>

        <div v-if="detail.error" class="banner danger">{{ detail.error }}</div>

        <div v-if="!isTerminal(detail.status)" class="progress-line">
          <div class="progress-track">
            <div class="progress-value" :style="{ width: `${progress}%` }" />
          </div>
          <span class="meta">{{ detail.completedCases }} / {{ detail.totalCases }} 例 · {{ progress }}%</span>
        </div>

        <div v-if="hasMetrics" class="metric-grid">
          <article class="metric">
            <span class="metric-label">L1 通过率</span>
            <strong>{{ formatRate(metrics?.l1PassRate) }}</strong>
            <span class="meta">
              <template v-if="metrics?.l1Total != null">
                {{ metrics.l1Total - (metrics.l1Failed ?? 0) }} / {{ metrics.l1Total }} 例通过
                <template v-if="metrics.l1Failed">（{{ metrics.l1Failed }} 例质量失败）</template>
              </template>
              <template v-else>无 L1 明细</template>
            </span>
          </article>
          <article class="metric">
            <span class="metric-label">L2 断言通过率</span>
            <strong>{{ formatRate(metrics?.l2PassRate) }}</strong>
            <span class="meta">
              <template v-if="metrics?.l2Total != null">
                {{ metrics.l2Total - (metrics.l2Failed ?? 0) }} / {{ metrics.l2Total }} 条断言通过
                <template v-if="metrics.l2Failed">（{{ metrics.l2Failed }} 条失败）</template>
              </template>
              <template v-else>无 L2 明细</template>
            </span>
          </article>
          <article class="metric">
            <span class="metric-label">成本</span>
            <strong>{{ formatTokens(metrics?.totalTokens) }} tokens</strong>
            <span class="meta">平均 {{ formatTokens(metrics?.avgTokens) }} tokens / 例</span>
          </article>
          <article class="metric">
            <span class="metric-label">耗时</span>
            <strong>{{ formatDuration(metrics?.avgElapsedMs) }}</strong>
            <span class="meta">平均耗时 · P95 {{ formatDuration(metrics?.p95ElapsedMs) }}</span>
          </article>
        </div>

        <div v-if="detail.cases.length" class="result-counts">
          <span class="status success">通过 {{ detailCounts.passed }}</span>
          <span class="status danger">质量失败 {{ detailCounts.failed }}</span>
          <span class="status warning">执行错误 {{ detailCounts.errors }}</span>
          <span v-if="detailCounts.skipped" class="status">未完成 / 跳过 {{ detailCounts.skipped }}</span>
        </div>
        <p v-else-if="isTerminal(detail.status)" class="meta">该运行没有逐用例明细（如历史导入基线）。</p>

        <div v-if="detail.cases.length" class="cases">
          <div class="case-head">
            <div class="case-head-left">
              <h4>逐用例结果</h4>
              <span class="meta">共 {{ detailCounts.total }} 例</span>
            </div>
            <label class="filter">
              筛选
              <select v-model="caseFilter" class="select filter-select" aria-label="结果筛选">
                <option value="PROBLEM">问题用例（{{ detailCounts.failed + detailCounts.errors }}）</option>
                <option value="ALL">全部用例（{{ detailCounts.total }}）</option>
                <option value="PASS">通过用例（{{ detailCounts.passed }}）</option>
              </select>
            </label>
          </div>
          <p v-if="!filteredCases.length" class="meta">
            {{ caseFilter === 'PROBLEM' ? '没有未通过或执行错误用例。' : caseFilter === 'PASS' ? '没有通过用例。' : '没有用例。' }}
          </p>
          <div v-else class="table-wrap">
          <table class="table">
            <thead>
              <tr>
                <th>场景</th>
                <th>用例</th>
                <th>结果</th>
                <th>L1</th>
                <th>L2</th>
                <th class="num">tokens</th>
                <th class="num">耗时</th>
                <th>说明</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in filteredCases" :key="`${item.scene}/${item.caseId}`">
                <td>{{ sceneName(item.scene) }}</td>
                <td class="case-id">{{ item.caseId }}</td>
                <td>
                  <span class="status" :class="caseStatusClass(item.status)">
                    {{ caseStatusLabel(item.status) }}
                  </span>
                </td>
                <td :title="item.l1Passed == null ? '该用例没有 L1 断言，或历史基线无明细' : ''">
                  {{ assertLabel(item.l1Passed) }}
                </td>
                <td :title="item.l2Passed == null ? '该用例没有 L2 断言，或历史基线无明细' : ''">
                  {{ assertLabel(item.l2Passed) }}
                </td>
                <td class="num">{{ item.tokens ?? '—' }}</td>
                <td class="num">{{ formatDuration(item.elapsedMs) }}</td>
                <td class="case-error" :title="item.error ?? ''">{{ item.error || '—' }}</td>
              </tr>
            </tbody>
          </table>
          </div>
        </div>

        <details class="snapshot-details">
          <summary>模型与提示词快照</summary>
          <div class="snapshot-grid">
            <section>
              <h4>模型</h4>
              <ul class="snapshot-list">
                <li v-for="item in detail.models" :key="`m-${item.scene}`">
                  <span>{{ sceneName(item.scene) }}</span>
                  <span class="meta">{{ item.providerKey }} · {{ item.model }}</span>
                </li>
              </ul>
            </section>
            <section>
              <h4>提示词</h4>
              <ul class="snapshot-list">
                <li v-for="item in detail.prompts" :key="`p-${item.scene}`">
                  <span>{{ sceneName(item.scene) }}</span>
                  <span class="meta">{{ item.promptKey }} · {{ item.promptVersion }}</span>
                </li>
              </ul>
            </section>
          </div>
        </details>
      </section>

      <!-- 与基线对比 -->
      <section class="block compare-block">
        <div class="block-head">
          <div>
            <h3>与基线对比</h3>
            <p class="meta">默认按当前运行的场景自动匹配基线或最近一次可比运行；也可手动改选两次已完成运行，切换后自动对比。</p>
          </div>
        </div>

        <p v-if="!runOptions.length" class="meta">完成一次评测运行后，可在这里与基线或另一次运行对比。</p>
        <template v-else>
          <p v-if="detail && !isComparableRun(detail)" class="meta">
            当前运行{{ isTerminal(detail.status) ? '为部分重跑，不参与完整对比' : '尚未完成' }}；下方对比使用已完成的运行。
          </p>
          <div class="pick-row">
            <label>
              <span>基准运行（左）</span>
              <select v-model.number="leftId" class="select" aria-label="左侧运行">
                <option :value="null">未选择</option>
                <option v-for="item in runOptions" :key="`l-${item.id}`" :value="item.id">{{ item.label }}</option>
              </select>
            </label>
            <label>
              <span>对比运行（右）</span>
              <select v-model.number="rightId" class="select" aria-label="右侧运行">
                <option :value="null">未选择</option>
                <option v-for="item in runOptions" :key="`r-${item.id}`" :value="item.id">{{ item.label }}</option>
              </select>
            </label>
          </div>
          <p v-if="!baselines.length" class="meta">尚无基线：完成运行后点「设为基线」；也可以直接任选两次运行对比。</p>

          <div v-if="sameRun" class="banner warning">左右选择了同一次运行，请换成两次不同的运行。</div>
          <p v-else-if="comparing" class="meta">对比中…</p>
          <div v-else-if="compareError" class="banner danger">{{ compareError }}</div>
          <template v-else-if="compare">
            <div v-if="!compare.comparable" class="banner warning">
              不可比：{{ compare.reasons.join('；') }}
            </div>
            <template v-else>
              <div class="compare-line">
                <span>左 {{ sideLabel(compare.left.runId) }} · {{ compare.left.model }} · {{ compare.left.promptVersion }}</span>
                <span>右 {{ sideLabel(compare.right.runId) }} · {{ compare.right.model }} · {{ compare.right.promptVersion }}</span>
              </div>
              <div v-if="compare.warnings.length" class="banner warning">{{ compare.warnings.join('；') }}</div>
              <div v-if="verdict" class="banner verdict" :class="verdict.tone === 'neutral' ? '' : verdict.tone">
                <strong>{{ verdict.title }}</strong>
                <span>{{ verdict.items.join(' · ') }}</span>
              </div>

              <div class="metric-grid">
                <article class="metric">
                  <span class="metric-label">质量</span>
                  <strong>{{ formatRate(compare.left.metrics.l1PassRate) }} → {{ formatRate(compare.right.metrics.l1PassRate) }}</strong>
                  <span class="metric-sub">
                    <span class="meta">L1 通过率</span>
                    <span v-if="compare.quality?.l1Delta != null" class="tag" :class="rateTagClass(compare.quality.l1Delta)">
                      {{ rateDelta(compare.quality.l1Delta) }}
                    </span>
                  </span>
                  <span class="meta">
                    L2 {{ formatRate(compare.left.metrics.l2PassRate) }} → {{ formatRate(compare.right.metrics.l2PassRate) }}
                    <template v-if="compare.quality?.l2Delta != null">（{{ rateDelta(compare.quality.l2Delta) }}）</template>
                  </span>
                </article>
                <article class="metric">
                  <span class="metric-label">回归</span>
                  <strong>修复 {{ compare.regression?.fixedCases ?? 0 }} · 新增失败 {{ compare.regression?.newFailedCases ?? 0 }}</strong>
                  <span class="meta">
                    分数漂移 {{ scoreApplicable ? (compare.regression?.scoreDriftCases ?? 0) : '不适用' }} ·
                    标签变化 {{ tagApplicable ? (compare.regression?.tagChangedCases ?? 0) : '不适用' }}
                  </span>
                </article>
                <article class="metric">
                  <span class="metric-label">成本</span>
                  <strong>{{ formatTokens(compare.cost?.leftTokens) }} → {{ formatTokens(compare.cost?.rightTokens) }}</strong>
                  <span class="metric-sub">
                    <span class="meta">tokens</span>
                    <span v-if="compare.cost?.delta != null" class="tag" :class="costTagClass(compare.cost.delta)">
                      Δ {{ tokenDelta(compare.cost.delta) }}{{ costPercentDelta(compare.cost) ? `（${costPercentDelta(compare.cost)}）` : '' }}
                    </span>
                  </span>
                  <span class="meta">平均 {{ formatTokens(compare.cost?.leftAvgTokens) }} → {{ formatTokens(compare.cost?.rightAvgTokens) }}</span>
                </article>
                <article class="metric">
                  <span class="metric-label">耗时</span>
                  <strong>{{ formatDuration(compare.latency?.leftAvgMs) }} → {{ formatDuration(compare.latency?.rightAvgMs) }}</strong>
                  <span class="metric-sub">
                    <span class="meta">平均</span>
                    <span v-if="compare.latency?.avgDelta != null" class="tag" :class="latencyTagClass(compare.latency.avgDelta)">
                      Δ {{ msDelta(compare.latency.avgDelta) }}
                    </span>
                  </span>
                  <span class="meta">
                    P95 {{ formatDuration(compare.latency?.leftP95Ms) }} → {{ formatDuration(compare.latency?.rightP95Ms) }}
                    <template v-if="compare.latency?.p95Delta != null">（{{ msDelta(compare.latency.p95Delta) }}）</template>
                  </span>
                </article>
              </div>

              <div class="case-head">
                <div class="case-head-left">
                  <h4>用例变化</h4>
                  <span class="change-summary">
                    <span class="status success">修复 {{ changeCounts.fixed }}</span>
                    <span class="status" :class="changeCounts.regressed > 0 ? 'danger' : ''">新增失败 {{ changeCounts.regressed }}</span>
                    <span v-if="scoreApplicable" class="status warning">分数漂移 {{ changeCounts.drift }}</span>
                    <span v-if="tagApplicable" class="status warning">标签变化 {{ changeCounts.tagChanged }}</span>
                    <span class="status">无显著变化 {{ changeCounts.unchanged }}</span>
                  </span>
                </div>
                <label class="filter">
                  筛选
                  <select v-model="changeFilter" class="select filter-select" aria-label="用例筛选">
                    <option v-for="item in CHANGE_FILTERS" :key="item.value" :value="item.value">{{ item.label }}</option>
                  </select>
                </label>
              </div>
              <p v-if="!filteredCompareCases.length" class="meta">
                {{ changeFilter === 'CHANGED'
                  ? `无显著变化：全部 ${compare.cases?.length ?? 0} 例保持一致，可在右侧切换「全部」查看明细。`
                  : '当前筛选没有用例。' }}
              </p>
              <div v-else class="table-wrap">
              <table class="table">
                <thead>
                  <tr>
                    <th>用例</th>
                    <th>基准状态</th>
                    <th>对比状态</th>
                    <th>变化</th>
                    <th v-if="scoreApplicable" class="num" title="右减左；取漂移最大的分数字段">分差（右−左）</th>
                    <th v-if="tagApplicable" class="num" title="0=完全不同，1=完全一致；<0.7 记为标签变化">标签相似度</th>
                    <th>说明</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="item in filteredCompareCases" :key="item.caseId">
                    <td class="case-id">{{ item.caseId }}</td>
                    <td>{{ caseStatusLabel(item.leftStatus) }}</td>
                    <td>{{ caseStatusLabel(item.rightStatus) }}</td>
                    <td>
                      <span v-for="change in item.changes" :key="change" class="status" :class="changeClass(change)">
                        {{ changeLabel(change) }}
                      </span>
                    </td>
                    <td v-if="scoreApplicable" class="num">{{ scoreDeltaLabel(item.scoreDelta) }}</td>
                    <td v-if="tagApplicable" class="num">{{ tagLabel(item.tagJaccard) }}</td>
                    <td class="case-detail" :title="item.details ?? ''">{{ item.details ?? '' }}</td>
                  </tr>
                </tbody>
              </table>
              </div>
              <p class="meta legend">
                无显著变化：状态未变，且分数差 ≤10、标签相似度 ≥0.7（不适用维度不参与）。
                <template v-if="tagApplicable">标签相似度 0=完全不同，1=完全一致，低于 0.7 记为标签变化。</template>
              </p>
            </template>
          </template>
          <p v-else-if="leftId == null || rightId == null" class="meta">
            选择两次已完成的运行即可自动对比。
          </p>
        </template>
      </section>

      <!-- 历史运行 -->
      <section class="block">
        <div class="block-head">
          <div>
            <h3>历史运行</h3>
            <p class="meta">按创建时间倒序；点击任一行查看结果，并自动匹配同场景基线或上一次可比运行。</p>
          </div>
        </div>
        <p v-if="!runs.length" class="meta">还没有评测运行。选择场景后点「开始运行」。</p>
        <div v-else class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>#</th>
              <th>场景</th>
              <th>状态</th>
              <th>进度</th>
              <th class="num">执行错误</th>
              <th>创建时间</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="run in runs"
              :key="run.id"
              class="clickable"
              :class="{ selected: detail?.id === run.id }"
              @click="openRun(run.id)"
            >
              <td>#{{ run.id }}</td>
              <td>{{ sceneNames(run.scenes) }}</td>
              <td>
                {{ runStatusLabel(run.status) }}
                <span v-if="run.partial" class="tag warning">部分重跑</span>
                <span v-if="isCurrentBaselineRun(run)" class="tag success">当前基线</span>
              </td>
              <td>{{ run.completedCases }} / {{ run.totalCases }}（{{ progressPercent(run) }}%）</td>
              <td class="num">{{ run.errorCases }}</td>
              <td>{{ shortTime(run.createdAt) }}</td>
            </tr>
          </tbody>
        </table>
        </div>
      </section>

      <!-- 基线记录 -->
      <section class="block">
        <div class="block-head">
          <div>
            <h3>基线记录</h3>
            <p class="meta">每个场景只保留一个当前基线；历史基线可切回当前，切换只改标记、不重跑。</p>
          </div>
        </div>
        <p v-if="!baselines.length" class="meta">还没有基线。完成运行后点「设为基线」。</p>
        <div v-else class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>场景</th>
              <th>标签</th>
              <th>来源运行</th>
              <th>指标</th>
              <th>提示词</th>
              <th>创建时间</th>
              <th>状态</th>
              <th />
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in baselines" :key="item.id">
              <td>{{ sceneName(item.scene) }}</td>
              <td>{{ item.label || '—' }}</td>
              <td>#{{ item.runId }}</td>
              <td class="baseline-metrics">
                <template v-if="item.metrics?.l1PassRate != null || item.metrics?.l2PassRate != null">
                  <span>L1 {{ formatRate(item.metrics.l1PassRate) }} · L2 {{ formatRate(item.metrics.l2PassRate) }}</span>
                  <span class="meta">{{ formatTokens(item.metrics?.totalTokens) }} tokens · 平均 {{ formatDuration(item.metrics?.avgElapsedMs) }}</span>
                </template>
                <span v-else class="meta">
                  {{ formatTokens(item.metrics?.totalTokens) }} tokens · 平均 {{ formatDuration(item.metrics?.avgElapsedMs) }}（无通过率明细）
                </span>
              </td>
              <td>{{ item.promptVersion }}</td>
              <td>{{ shortTime(item.createdAt) }}</td>
              <td>
                <span class="status" :class="item.current ? 'success' : ''">{{ item.current ? '当前基线' : '历史' }}</span>
              </td>
              <td>
                <button
                  type="button"
                  class="btn quiet"
                  :disabled="item.current || activating != null"
                  @click="activate(item)"
                >
                  设为当前
                </button>
              </td>
            </tr>
          </tbody>
        </table>
        </div>
        <button
          v-if="baselines.length < baselineTotal"
          type="button"
          class="btn quiet"
          @click="loadMoreBaselines"
        >
          加载更多（{{ baselines.length }} / {{ baselineTotal }}）
        </button>
      </section>
    </template>

    <Teleport to="body">
      <div v-if="startOpen" class="dialog-mask" @click.self="startOpen = false">
        <div class="dialog" role="dialog" aria-label="开始评测">
          <h2>开始评测？</h2>
          <p>
            将调用真实模型运行 {{ selectedScenes.length }} 个场景共 {{ totalSelectedCases }} 例，
            产生 token 费用；使用当前生效提示词与模型快照。
          </p>
          <p class="dialog-scenes">场景：{{ selectedScenes.map((scene) => scene.name).join(' / ') }}</p>
          <label class="dialog-field">
            重复次数
            <select v-model.number="repeat" class="select" aria-label="重复次数">
              <option :value="1">1 次</option>
              <option :value="2">2 次（稳定性观察）</option>
            </select>
          </label>
          <div class="dialog-actions">
            <button type="button" class="btn primary" :disabled="busy" @click="confirmStart">开始运行</button>
            <button type="button" class="btn quiet" @click="startOpen = false">取消</button>
          </div>
        </div>
      </div>

      <div v-if="cancelOpen" class="dialog-mask" @click.self="cancelOpen = false">
        <div class="dialog" role="dialog" aria-label="取消评测">
          <h2>取消这次评测？</h2>
          <p>当前用例完成后停止，剩余用例标记为已跳过；取消的运行不能设为基线。</p>
          <div class="dialog-actions">
            <button type="button" class="btn danger" :disabled="busy" @click="confirmCancel">确认取消</button>
            <button type="button" class="btn quiet" @click="cancelOpen = false">再想想</button>
          </div>
        </div>
      </div>

      <div v-if="baselineOpen" class="dialog-mask" @click.self="baselineOpen = false">
        <div class="dialog" role="dialog" aria-label="设为基线">
          <h2>设为基线？</h2>
          <p>
            基线只是给运行 #{{ detail?.id }} 贴标签，复用已有结果，不会重跑；
            有执行错误的场景会跳过，同一场景只保留一个当前基线，历史基线仍保留。
          </p>
          <label class="dialog-field">
            备注（可选）
            <input
              v-model="baselineLabel"
              class="input"
              maxlength="100"
              aria-label="基线备注"
              placeholder="例如：v3 发布后的首次运行"
            />
          </label>
          <div class="dialog-actions">
            <button type="button" class="btn primary" :disabled="busy" @click="confirmBaseline">设为基线</button>
            <button type="button" class="btn quiet" @click="baselineOpen = false">取消</button>
          </div>
        </div>
      </div>
    </Teleport>
  </section>
</template>

<style scoped>
.eval-panel {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.block {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 22px 26px 24px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.block-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.block-head h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-h2);
  font-weight: 600;
  letter-spacing: -0.01em;
}

.block-head h3.run-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-family: var(--font-serif);
  font-size: 19px;
  font-weight: 600;
  line-height: 1.4;
}

.run-title .status,
.run-title .tag {
  font-family: var(--font-sans);
  letter-spacing: 0;
}

.block-head .meta {
  margin: 4px 0 0;
  line-height: 1.6;
}

.scene-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.scene-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px 16px;
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
  background: var(--surface-muted);
  transition: border-color var(--dur-1) var(--ease), background var(--dur-1) var(--ease);
}

.scene-card.selected {
  border-color: var(--primary);
  background: var(--primary-soft);
}

.scene-card.disabled {
  opacity: 0.65;
}

.scene-check {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  cursor: pointer;
}

.scene-check input {
  width: 16px;
  height: 16px;
  margin: 0;
  accent-color: var(--primary);
  cursor: pointer;
}

.scene-name {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.scene-meta {
  display: grid;
  gap: 4px;
  margin: 0;
  font-size: var(--fs-sm);
  line-height: 1.55;
}

.scene-meta div {
  display: flex;
  justify-content: space-between;
  gap: 12px;
}

.scene-meta dt {
  flex: 0 0 auto;
  color: var(--text-3);
}

.scene-meta dd {
  margin: 0;
  min-width: 0;
  color: var(--text-2);
  text-align: right;
  overflow-wrap: anywhere;
}

.missing {
  color: var(--danger);
  font-weight: 500;
}

.scene-action {
  margin: 0;
}

.scene-reasons {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.start-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-top: 16px;
  border-top: 1px solid var(--border);
}

.start-info {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px 12px;
}

.start-info strong {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  justify-content: flex-end;
}

.progress-line {
  display: flex;
  align-items: center;
  gap: 12px;
}

.progress-track {
  flex: 1;
  height: 6px;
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

.metric-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0;
  border-top: 1px solid var(--border);
  border-bottom: 1px solid var(--border);
}

.metric {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: 12px 18px;
  border-left: 1px solid var(--border);
}

.metric:first-child {
  padding-left: 0;
  border-left: none;
}

.metric:last-child {
  padding-right: 0;
}

.metric-label {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.metric strong {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 20px;
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: -0.01em;
  font-variant-numeric: lining-nums tabular-nums;
  overflow-wrap: anywhere;
}

.compare-block .metric strong {
  font-size: 18px;
}

.metric-sub {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}

.metric .meta {
  line-height: 1.55;
}

.result-counts {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 18px;
}

.case-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 16px;
  border-top: 1px solid var(--border);
}

.case-head-left {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
}

.case-head h4 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.change-summary {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 14px;
}

.filter {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.filter-select {
  width: auto;
  height: 34px;
  padding: 0 10px;
}

.table-wrap {
  overflow-x: auto;
}

.table-wrap .table td {
  vertical-align: top;
}

.case-id {
  color: var(--text-2);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  white-space: nowrap;
}

.case-error {
  max-width: 300px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.case-detail {
  max-width: 360px;
  color: var(--text-2);
  font-size: var(--fs-sm);
}

.snapshot-details {
  padding-top: 14px;
  border-top: 1px solid var(--border);
}

.snapshot-details summary {
  cursor: pointer;
  color: var(--text-2);
  font-size: var(--fs-body);
  font-weight: 500;
}

.snapshot-details summary:hover {
  color: var(--primary);
}

.snapshot-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin-top: 14px;
}

.snapshot-grid h4 {
  margin: 0 0 8px;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.snapshot-list {
  list-style: none;
  margin: 0;
  padding: 0;
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
  background: var(--surface-muted);
  overflow: hidden;
}

.snapshot-list li {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 9px 12px;
  border-top: 1px solid var(--border);
  font-size: var(--fs-sm);
}

.snapshot-list li:first-child {
  border-top: none;
}

.snapshot-list li > span:first-child {
  color: var(--text);
}

.pick-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 12px 16px;
}

.pick-row label {
  display: flex;
  flex: 1 1 280px;
  flex-direction: column;
  gap: 6px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.compare-line {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 18px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
  font-variant-numeric: tabular-nums;
}

.verdict {
  align-items: baseline;
  justify-content: flex-start;
  flex-wrap: wrap;
  gap: 6px 12px;
}

.verdict strong {
  font-family: var(--font-serif);
  font-size: 16px;
  font-weight: 600;
}

td .status {
  margin-right: 6px;
}

td .tag {
  margin-left: 4px;
}

.baseline-metrics {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-variant-numeric: tabular-nums;
}

.clickable {
  cursor: pointer;
}

.clickable.selected {
  background: var(--primary-soft);
}

.clickable.selected td:first-child {
  box-shadow: inset 2px 0 0 var(--accent);
}

.legend {
  line-height: 1.65;
}

.dialog-mask {
  position: fixed;
  inset: 0;
  z-index: 60;
  display: grid;
  place-items: center;
  background: var(--overlay);
}

.dialog {
  width: 440px;
  max-width: calc(100vw - 32px);
  padding: 24px;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background: var(--surface);
  box-shadow: var(--shadow-float);
}

.dialog h2 {
  margin: 0 0 10px;
  font-family: var(--font-serif);
  font-size: 19px;
  font-weight: 600;
  line-height: 1.4;
}

.dialog p {
  margin: 0 0 16px;
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
}

.dialog-scenes {
  color: var(--text-3) !important;
  font-size: var(--fs-sm) !important;
}

.dialog-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 18px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.dialog-actions {
  display: flex;
  gap: 8px;
}
</style>
