<script setup lang="ts">
/**
 * 外观设置：light / dark。默认跟随系统，手动选择后记住（index.html 首屏已应用）。
 */
import { ref } from 'vue'
import { applyTheme, currentTheme, type Theme } from '@/theme'

const theme = ref<Theme>(currentTheme())

function choose(value: Theme): void {
  theme.value = value
  applyTheme(value)
}
</script>

<template>
  <div class="panel">
    <p class="hint">默认跟随系统；手动选择后会记住，下次打开直接生效。</p>

    <div class="themes">
      <button
        type="button"
        class="theme"
        :class="{ active: theme === 'light' }"
        :aria-pressed="theme === 'light'"
        @click="choose('light')"
      >
        <span class="preview" data-theme="light" aria-hidden="true">
          <i class="line title" />
          <i class="line" />
          <i class="line short" />
          <span class="preview-foot">
            <i class="pill" />
            <i class="accent" />
          </span>
        </span>
        <span class="theme-meta">
          <span class="theme-name">Light · 白天</span>
          <span class="theme-sub">暖纸底 · 墨黑主按钮</span>
        </span>
      </button>

      <button
        type="button"
        class="theme"
        :class="{ active: theme === 'dark' }"
        :aria-pressed="theme === 'dark'"
        @click="choose('dark')"
      >
        <span class="preview" data-theme="dark" aria-hidden="true">
          <i class="line title" />
          <i class="line" />
          <i class="line short" />
          <span class="preview-foot">
            <i class="pill" />
            <i class="accent" />
          </span>
        </span>
        <span class="theme-meta">
          <span class="theme-name">Dark · 黑夜</span>
          <span class="theme-sub">炭黑纸桌 · 暖纸反相主按钮</span>
        </span>
      </button>
    </div>
  </div>
</template>

<style scoped>
.panel {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.hint {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.65;
}

.themes {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.theme {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background: var(--surface);
  text-align: left;
  transition: border-color var(--dur-1) var(--ease), box-shadow var(--dur-1) var(--ease);
}

.theme:hover {
  border-color: var(--border-strong);
  box-shadow: var(--shadow-hover);
}

.theme.active {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px var(--primary-soft);
}

.preview {
  display: flex;
  flex-direction: column;
  gap: 6px;
  height: 94px;
  padding: 14px;
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
  background: var(--bg);
}

.line {
  display: block;
  width: 100%;
  height: 6px;
  border-radius: 3px;
  background: var(--border-strong);
}

.line.title {
  width: 52%;
  height: 9px;
  background: var(--text);
  opacity: 0.85;
}

.line.short {
  width: 68%;
}

.preview-foot {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: auto;
}

.pill {
  display: block;
  width: 34%;
  height: 12px;
  border-radius: 4px;
  background: var(--primary-solid);
}

.accent {
  display: block;
  width: 16%;
  height: 4px;
  border-radius: 2px;
  background: var(--accent);
}

.theme-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.theme-name {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.theme-sub {
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.5;
}
</style>
