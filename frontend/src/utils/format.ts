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
