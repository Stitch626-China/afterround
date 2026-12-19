import { describe, expect, it } from 'vitest'
import { buildDailySeries, buildUsageBars, formatCompactNumber, niceMax } from './usage'

describe('usage 展示辅助', () => {
  it('把 daily 补齐为连续窗口，无调用的日期填 0', () => {
    const series = buildDailySeries({
      days: 4,
      generatedAt: '2026-12-20T12:00:00Z',
      daily: [
        { date: '2026-12-18', calls: 2, totalTokens: 3000 },
        { date: '2026-12-20', calls: 5, totalTokens: 9000 },
      ],
    })
    expect(series.map((item) => item.date)).toEqual(['2026-12-17', '2026-12-18', '2026-12-19', '2026-12-20'])
    expect(series.map((item) => item.totalTokens)).toEqual([0, 3000, 0, 9000])
  })

  it('30 天保持日柱，90 天从最新一天向前按周合并为 13 根', () => {
    const daily = [
      { date: '2026-11-25', calls: 3, totalTokens: 300 },
      { date: '2026-12-14', calls: 1, totalTokens: 100 },
      { date: '2026-12-20', calls: 2, totalTokens: 200 },
    ]
    const monthly = buildUsageBars({ days: 30, generatedAt: '2026-12-20T12:00:00Z', daily })
    expect(monthly.weekly).toBe(false)
    expect(monthly.bars).toHaveLength(30)
    expect(monthly.bars[29]).toEqual({ startDate: '2026-12-20', endDate: '2026-12-20', calls: 2, totalTokens: 200 })

    const quarterly = buildUsageBars({ days: 90, generatedAt: '2026-12-20T12:00:00Z', daily })
    expect(quarterly.weekly).toBe(true)
    expect(quarterly.bars).toHaveLength(13)
    expect(quarterly.bars[0]).toMatchObject({ startDate: '2026-09-22', endDate: '2026-09-27' })
    expect(quarterly.bars[12]).toEqual({ startDate: '2026-12-14', endDate: '2026-12-20', calls: 3, totalTokens: 300 })
    expect(quarterly.bars.reduce((sum, bar) => sum + bar.totalTokens, 0)).toBe(600)
  })

  it('坐标轴峰值向上取整到 1/2/5 × 10^n', () => {
    expect(niceMax(0)).toBe(1)
    expect(niceMax(9)).toBe(10)
    expect(niceMax(13)).toBe(20)
    expect(niceMax(31_000)).toBe(50_000)
    expect(niceMax(90)).toBe(100)
  })

  it('紧凑数字按 K / M 展示并去掉多余的 .0', () => {
    expect(formatCompactNumber(0)).toBe('0')
    expect(formatCompactNumber(950)).toBe('950')
    expect(formatCompactNumber(1500)).toBe('1.5K')
    expect(formatCompactNumber(20_000)).toBe('20K')
    expect(formatCompactNumber(25_726_354)).toBe('26M')
  })
})
