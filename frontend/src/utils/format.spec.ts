import { describe, expect, it } from 'vitest'
import { formatDate, formatDateTime } from './format'

describe('formatDateTime', () => {
  it('空值返回兜底字符', () => {
    expect(formatDateTime(null)).toBe('—')
    expect(formatDateTime(undefined)).toBe('—')
    expect(formatDateTime('')).toBe('—')
    expect(formatDateTime('', '-')).toBe('-')
  })

  it('按中文本地格式输出日期时间', () => {
    const value = '2026-11-20T10:00:00Z'
    expect(formatDateTime(value)).toBe(new Date(value).toLocaleString('zh-CN', { hour12: false }))
  })
})

describe('formatDate', () => {
  it('空值返回兜底字符', () => {
    expect(formatDate(null)).toBe('—')
    expect(formatDate(undefined, '')).toBe('')
  })

  it('按中文本地格式输出日期', () => {
    const value = '2026-11-20T10:00:00Z'
    expect(formatDate(value)).toBe(new Date(value).toLocaleDateString('zh-CN'))
  })
})
