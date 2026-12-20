/** 多个浮层共享 body 滚动锁：按持有者计数，全部关闭后才恢复滚动。 */
const activeLocks = new Set<symbol>()

export interface ScrollLock {
  lock: () => void
  unlock: () => void
}

export function createScrollLock(): ScrollLock {
  const token = Symbol('scroll-lock')
  return {
    lock(): void {
      activeLocks.add(token)
      document.body.style.overflow = 'hidden'
    },
    unlock(): void {
      activeLocks.delete(token)
      if (!activeLocks.size) {
        document.body.style.overflow = ''
      }
    },
  }
}
