/**
 * 时间格式化：全站统一中文本地格式与空值兜底（「—」）。
 * 只负责展示，不改变后端返回的 ISO 时间。
 */
export function formatDateTime(value: string | null | undefined, fallback = '—'): string {
  if (!value) {
    return fallback
  }
  return new Date(value).toLocaleString('zh-CN', { hour12: false })
}

export function formatDate(value: string | null | undefined, fallback = '—'): string {
  if (!value) {
    return fallback
  }
  return new Date(value).toLocaleDateString('zh-CN')
}

/** 文件大小：按 1024 进位输出 B / KB / MB / GB，空值与 0 显示 0 B。 */
export function formatBytes(value: number | null | undefined): string {
  if (value == null || value <= 0) {
    return '0 B'
  }
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let size = value
  let unit = 0
  while (size >= 1024 && unit < units.length - 1) {
    size /= 1024
    unit += 1
  }
  if (unit === 0) {
    return `${Math.round(size)} B`
  }
  const text = size >= 100 ? size.toFixed(0) : size.toFixed(1).replace(/\.0$/, '')
  return `${text} ${units[unit]}`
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
