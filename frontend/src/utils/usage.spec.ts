import { describe, expect, it } from 'vitest'
import { buildDailySeries, formatCompactNumber, niceMax } from './usage'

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
