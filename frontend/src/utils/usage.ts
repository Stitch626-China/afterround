/**
 * 调用统计展示辅助：补齐时间窗口内无调用的日期、图表坐标轴取整与紧凑数字。
 * 只负责展示口径，不改变接口返回的原始聚合。
 */
import type { LlmUsage } from '@/api/llm'

export interface UsageDayPoint {
  date: string
  calls: number
  totalTokens: number
}

function dateKey(date: Date): string {
  const year = date.getFullYear()
  const month = String(date.getMonth() + 1).padStart(2, '0')
  const day = String(date.getDate()).padStart(2, '0')
  return `${year}-${month}-${day}`
}

/** 把后端只含「有调用日期」的 daily 补齐为连续 days 天（含今天），便于画柱状图。 */
export function buildDailySeries(usage: Pick<LlmUsage, 'days' | 'generatedAt' | 'daily'>): UsageDayPoint[] {
  const lookup = new Map(usage.daily.map((item) => [item.date, item]))
  const anchor = new Date(usage.generatedAt)
  const end = new Date(anchor.getFullYear(), anchor.getMonth(), anchor.getDate())
  const result: UsageDayPoint[] = []
  for (let offset = usage.days - 1; offset >= 0; offset -= 1) {
    const date = new Date(end.getFullYear(), end.getMonth(), end.getDate() - offset)
    const key = dateKey(date)
    const hit = lookup.get(key)
    result.push({ date: key, calls: hit?.calls ?? 0, totalTokens: hit?.totalTokens ?? 0 })
  }
  return result
}

/** 把峰值向上取整到 1 / 2 / 5 × 10^n，画出的坐标轴刻度更整齐。 */
export function niceMax(value: number): number {
  if (value <= 0) {
    return 1
  }
  const magnitude = 10 ** Math.floor(Math.log10(value))
  const normalized = value / magnitude
  const step = normalized <= 1 ? 1 : normalized <= 2 ? 2 : normalized <= 5 ? 5 : 10
  return step * magnitude
}

/** 图表坐标轴紧凑数字：K / M。 */
export function formatCompactNumber(value: number): string {
  if (value >= 1_000_000) {
    return `${(value / 1_000_000).toFixed(value >= 10_000_000 ? 0 : 1).replace(/\.0$/, '')}M`
  }
  if (value >= 1_000) {
    return `${(value / 1_000).toFixed(value >= 10_000 ? 0 : 1).replace(/\.0$/, '')}K`
  }
  return String(Math.round(value))
}
