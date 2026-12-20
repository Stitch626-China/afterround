import { ref } from 'vue'

/** 全局命令面板（Ctrl/⌘+K）开关：顶栏触发按钮与面板快捷键共享同一状态。 */
export const commandPaletteOpen = ref(false)

export function openCommandPalette(): void {
  commandPaletteOpen.value = true
}

export function closeCommandPalette(): void {
  commandPaletteOpen.value = false
}

export function toggleCommandPalette(): void {
  commandPaletteOpen.value = !commandPaletteOpen.value
}
