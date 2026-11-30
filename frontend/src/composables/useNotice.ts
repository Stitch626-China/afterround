import { onBeforeUnmount, ref } from 'vue'

/**
 * 操作反馈：成功提示自动消失，错误保留到下一次操作。
 *
 * <p>两个页面共用，避免“已保存”在切换操作后长期残留。
 */
export function useNotice(duration = 4000) {
  const notice = ref('')
  const error = ref('')
  let timer: number | undefined

  function clearTimer(): void {
    if (timer) {
      window.clearTimeout(timer)
      timer = undefined
    }
  }

  function clear(): void {
    clearTimer()
    notice.value = ''
    error.value = ''
  }

  function showNotice(message: string): void {
    clearTimer()
    error.value = ''
    notice.value = message
    timer = window.setTimeout(() => {
      notice.value = ''
    }, duration)
  }

  function showError(message: string): void {
    clearTimer()
    notice.value = ''
    error.value = message
  }

  onBeforeUnmount(clearTimer)

  return { notice, error, showNotice, showError, clear }
}
