import { describe, expect, it } from 'vitest'
import { formatBytes, formatDate, formatDateTime } from './format'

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

describe('formatBytes', () => {
  it('空值与 0 显示 0 B', () => {
    expect(formatBytes(null)).toBe('0 B')
    expect(formatBytes(undefined)).toBe('0 B')
    expect(formatBytes(0)).toBe('0 B')
  })

  it('按 1024 进位并在大数时省略小数', () => {
    expect(formatBytes(1023)).toBe('1023 B')
    expect(formatBytes(1024)).toBe('1 KB')
    expect(formatBytes(1536)).toBe('1.5 KB')
    expect(formatBytes(1_572_864)).toBe('1.5 MB')
    expect(formatBytes(157_286_400)).toBe('150 MB')
    expect(formatBytes(2 * 1024 ** 3)).toBe('2 GB')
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
