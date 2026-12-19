/**
 * 评测面板纯函数：进度、状态文案、耗时/成本格式化与质量失败 / 执行错误区分。
 * 口径：FAIL 为质量失败，ERROR 为执行错误，两者分开计数。
 */
import type { EvalCaseResult, EvalRunCompare, EvalRunSummary } from '@/api/eval'

const TERMINAL = ['COMPLETED', 'FAILED', 'CANCELLED']

const RUN_LABELS: Record<string, string> = {
  PENDING: '排队中',
  PROCESSING: '运行中',
  COMPLETED: '已完成',
  FAILED: '失败',
  CANCELLED: '已取消',
}

const CASE_LABELS: Record<string, string> = {
  PENDING: '待执行',
  PASS: '通过',
  FAIL: '未通过',
  GRACEFUL: '优雅降级',
  ERROR: '执行错误',
  SKIPPED: '已跳过',
}

const CHANGE_LABELS: Record<string, string> = {
  FIXED: '修复',
  REGRESSED: '新增失败',
  SCORE_DRIFT: '分数漂移',
  TAG_CHANGED: '标签变化',
  UNCHANGED: '无显著变化',
}

export function isTerminal(status: string): boolean {
  return TERMINAL.includes(status)
}

/** 进度百分比 0~100；总数为 0 时返回 0。 */
export function progressPercent(run: Pick<EvalRunSummary, 'completedCases' | 'totalCases'>): number {
  if (!run.totalCases) {
    return 0
  }
  return Math.min(100, Math.round((run.completedCases / run.totalCases) * 100))
}

export function runStatusLabel(status: string): string {
  return RUN_LABELS[status] ?? status
}

export function caseStatusLabel(status: string): string {
  return CASE_LABELS[status] ?? status
}

/** 对比变化文案：FIXED / REGRESSED / SCORE_DRIFT / TAG_CHANGED。 */
export function changeLabel(change: string): string {
  return CHANGE_LABELS[change] ?? change
}

/** 耗时：ms / s / m s，缺失显示短横线。 */
export function formatDuration(ms: number | null | undefined): string {
  if (ms == null) {
    return '—'
  }
  if (ms < 1000) {
    return `${Math.round(ms)}ms`
  }
  const seconds = ms / 1000
  if (seconds < 60) {
    return `${seconds.toFixed(seconds < 10 ? 1 : 0)}s`
  }
  const minutes = Math.floor(seconds / 60)
  const rest = Math.round(seconds % 60)
  return rest ? `${minutes}m ${rest}s` : `${minutes}m`
}

export function formatTokens(value: number | null | undefined): string {
  return value == null ? '—' : value.toLocaleString('zh-CN')
}

/** 通过率 0~1 → 百分比；无数据显示短横线，不伪造 0%。 */
export function formatRate(value: number | null | undefined): string {
  return value == null ? '—' : `${(value * 100).toFixed(1)}%`
}

export interface EvalCaseCounts {
  total: number
  passed: number
  failed: number
  errors: number
  skipped: number
}

/** 通过（含优雅降级）/ 质量失败 / 执行错误 / 未完成或跳过 分开计数。 */
export function caseCounts(cases: EvalCaseResult[]): EvalCaseCounts {
  const passed = cases.filter((item) => item.status === 'PASS' || item.status === 'GRACEFUL').length
  const failed = cases.filter((item) => item.status === 'FAIL').length
  const errors = cases.filter((item) => item.status === 'ERROR').length
  return { total: cases.length, passed, failed, errors, skipped: cases.length - passed - failed - errors }
}

export function failureCounts(cases: EvalCaseResult[]): { failed: number; errors: number } {
  const counts = caseCounts(cases)
  return { failed: counts.failed, errors: counts.errors }
}

export interface EvalCompareVerdict {
  tone: 'neutral' | 'success' | 'warning' | 'danger'
  title: string
  items: string[]
}

/** 把四维对比压成一句人读结论；不可比时返回 null，由页面只展示原因。 */
export function compareVerdict(compare: EvalRunCompare): EvalCompareVerdict | null {
  if (!compare.comparable) {
    return null
  }
  const fixed = compare.regression?.fixedCases ?? 0
  const regressed = compare.regression?.newFailedCases ?? 0
  const l1 = compare.quality?.l1Delta ?? null
  const l1Changed = l1 !== null && Math.abs(l1) >= 0.0005
  const items: string[] = []
  if (fixed > 0) {
    items.push(`修复 ${fixed} 例`)
  }
  if (regressed > 0) {
    items.push(`新增失败 ${regressed} 例`)
  }
  if (l1 !== null && l1Changed) {
    items.push(`L1 通过率 ${l1 > 0 ? '+' : ''}${(l1 * 100).toFixed(1)}pp`)
  }
  let tone: EvalCompareVerdict['tone'] = 'neutral'
  let title = '质量持平'
  if (regressed > 0 && fixed > 0) {
    tone = 'warning'
    title = '有修复也有回归'
  } else if (regressed > 0) {
    tone = 'danger'
    title = '出现回归'
  } else if (fixed > 0 || (l1 !== null && l1 > 0.0005)) {
    tone = 'success'
    title = '质量提升'
  } else if (l1 !== null && l1 < -0.0005) {
    tone = 'danger'
    title = '质量下降'
  }
  if (!fixed && !regressed && !l1Changed) {
    items.push('质量无显著变化')
  }
  const tokens = compare.cost?.delta ?? null
  if (tokens != null && tokens !== 0) {
    items.push(`成本 ${tokens > 0 ? '+' : ''}${tokens.toLocaleString('zh-CN')} tokens`)
  }
  const avg = compare.latency?.avgDelta ?? null
  if (avg != null && avg !== 0) {
    items.push(`平均耗时 ${avg > 0 ? '+' : '-'}${formatDuration(Math.abs(avg))}`)
  }
  return { tone, title, items }
}
