<script setup lang="ts">
/**
 * 应用外壳（纸墨 2.0 · 编辑台）：桌面侧栏按「档案 / 复盘 / 决策 / 助手 / 练习」分组，
 * 暖纸桌面 + 纸张式内容面 + 朱砂只标当前入口；模型对话保留缓存，切走再切回不中断生成。
 */
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import CommandPalette from '@/components/CommandPalette.vue'
import SettingsDrawer from '@/components/settings/SettingsDrawer.vue'
import { openCommandPalette } from '@/composables/useCommandPalette'
import { openSettings, settingsOpen } from '@/composables/useSettings'

/** 图标统一 24 视窗、1.7 描边，保持线性克制。 */
const groups = [
  {
    label: '档案',
    items: [
      {
        to: '/resumes',
        label: '简历中心',
        icon: 'M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8zM14 3v5h5M9 13h6M9 17h4',
      },
      {
        to: '/jobs',
        label: '岗位库',
        icon: 'M4 8h16v11a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1zM9 8V6a2 2 0 0 1 2-2h2a2 2 0 0 1 2 2v2',
      },
    ],
  },
  {
    label: '复盘',
    items: [
      {
        to: '/reviews',
        label: '面试复盘',
        icon: 'M4 5a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM8 8h8M8 12h8M8 16h5',
      },
      {
        to: '/insights',
        label: '求职洞察',
        icon: 'M3 17l6-6 4 4 7-8M17 7h4v4',
      },
    ],
  },
  {
    label: '决策',
    items: [
      {
        to: '/offers',
        label: 'Offer 决策',
        icon: 'M12 15a6 6 0 1 0 0-12 6 6 0 0 0 0 12zM8.2 13.9 7 22l5-3 5 3-1.2-8.1',
      },
    ],
  },
  {
    label: '助手',
    items: [
      {
        to: '/chat',
        label: '模型对话',
        icon: 'M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z',
      },
    ],
  },
  {
    label: '练习',
    items: [
      {
        to: '/interviews',
        label: '模拟面试',
        icon: 'M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5 11a7 7 0 0 0 14 0M12 18v4',
      },
    ],
  },
]

const route = useRoute()
const isMac = typeof navigator !== 'undefined' && /Mac|iPhone|iPad|iPod/i.test(navigator.userAgent)
const shortcutLabel = isMac ? '⌘K' : 'Ctrl K'
/** 工具入口放在侧栏底部，与业务主线区分。 */
const toolItem = {
  to: '/llm-workbench',
  label: 'LLM 工作台',
  icon: 'M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6',
}
const pageTitle = computed(() => (route.meta.title as string) ?? '面后')
/** 少数页面自带页标题（文件名、对话全屏等），避免重复渲染。 */
const ownTitle = computed(() => route.meta.ownTitle === true)
/** 表单型页面（如岗位详情）放宽内容宽度，避免双栏两侧大片留白。 */
const widePage = computed(() => route.meta.wide === true)
const currentGroup = computed(() => groups.find((group) => group.items.some((item) => isActive(item.to)))?.label
  ?? (isActive(toolItem.to) ? '工具' : ''))

/** 子页面（如 /resumes/:id/report）也要点亮父级入口。 */
function isActive(to: string): boolean {
  return route.path === to || route.path.startsWith(`${to}/`)
}
</script>

<template>
  <div class="layout">
    <aside class="sidebar">
      <div class="brand">
        <span class="brand-mark" aria-hidden="true">面</span>
        <span class="brand-text">
          <strong>面后</strong>
          <small>AfterRound</small>
        </span>
      </div>

      <nav class="nav" aria-label="主导航">
        <div v-for="group in groups" :key="group.label" class="nav-group">
          <p class="nav-label">{{ group.label }}</p>
          <RouterLink
            v-for="item in group.items"
            :key="item.to"
            :to="item.to"
            class="nav-item"
            :class="{ active: isActive(item.to) }"
          >
            <svg
              viewBox="0 0 24 24"
              width="18"
              height="18"
              fill="none"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path :d="item.icon" />
            </svg>
            <span>{{ item.label }}</span>
          </RouterLink>
        </div>
      </nav>

      <div class="sidebar-bottom">
        <RouterLink
          :to="toolItem.to"
          class="nav-item"
          :class="{ active: isActive(toolItem.to) }"
        >
          <svg
            viewBox="0 0 24 24"
            width="18"
            height="18"
            fill="none"
            stroke="currentColor"
            stroke-width="1.7"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path :d="toolItem.icon" />
          </svg>
          <span>{{ toolItem.label }}</span>
        </RouterLink>
        <button type="button" class="nav-item settings-btn" @click="openSettings('model')">
          <svg
            viewBox="0 0 24 24"
            width="18"
            height="18"
            fill="none"
            stroke="currentColor"
            stroke-width="1.7"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <circle cx="12" cy="12" r="3" />
            <path
              d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h.09a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v.09a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z"
            />
          </svg>
          <span>设置</span>
        </button>
        <div class="sidebar-foot">
          <span>v1.1.0</span>
          <span class="foot-sep" aria-hidden="true">·</span>
          <span>个人自用版</span>
        </div>
      </div>
    </aside>

    <main class="main">
      <header class="topbar" :class="{ wide: widePage }">
        <nav class="crumb" aria-label="面包屑">
          <template v-if="currentGroup">
            <span class="crumb-group">{{ currentGroup }}</span>
            <span class="crumb-sep">/</span>
          </template>
          <span class="crumb-current">{{ pageTitle }}</span>
        </nav>
        <button
          type="button"
          class="palette-trigger"
          aria-label="全局跳转与操作"
          @click="openCommandPalette"
        >
          <svg
            viewBox="0 0 24 24"
            width="15"
            height="15"
            fill="none"
            stroke="currentColor"
            stroke-width="1.8"
            stroke-linecap="round"
            aria-hidden="true"
          >
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-3.5-3.5" />
          </svg>
          <span>跳转</span>
          <kbd class="trigger-kbd">{{ shortcutLabel }}</kbd>
        </button>
      </header>
      <section class="content" :class="{ wide: widePage }">
        <h1 v-if="!ownTitle" class="page-title">{{ pageTitle }}</h1>
        <RouterView v-slot="{ Component }">
          <KeepAlive include="ChatView">
            <component :is="Component" />
          </KeepAlive>
        </RouterView>
      </section>
    </main>

    <SettingsDrawer :open="settingsOpen" @close="settingsOpen = false" />
    <CommandPalette />
  </div>
</template>

<style scoped>
.layout {
  display: flex;
  height: 100%;
  background: var(--bg);
}

/* ---------- 侧栏：与桌面同纸色，只用墨线分隔 ---------- */
.sidebar {
  width: var(--nav-width);
  flex: 0 0 var(--nav-width);
  display: flex;
  flex-direction: column;
  padding: 28px 16px 20px;
  background: var(--bg);
  border-right: 1px solid var(--border);
}

.brand {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 0 8px 28px;
}

.brand-mark {
  width: 36px;
  height: 36px;
  flex: 0 0 36px;
  display: grid;
  place-items: center;
  border-radius: 8px;
  background: var(--accent);
  color: var(--on-accent);
  font-family: var(--font-serif);
  font-size: 20px;
  font-weight: 700;
  line-height: 1;
  box-shadow: var(--shadow-rest);
}

.brand-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  line-height: 1;
}

.brand-text strong {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 21px;
  font-weight: 700;
  letter-spacing: 0.04em;
  line-height: 1.1;
}

.brand-text small {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
  letter-spacing: 0.04em;
  line-height: 1.25;
}

.nav {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.nav-group {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.nav-label {
  margin: 0 0 6px;
  padding: 0 12px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
  letter-spacing: 0.02em;
}

.nav-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  height: 38px;
  padding: 0 12px;
  border: none;
  border-radius: var(--radius-btn);
  background: transparent;
  color: var(--text-2);
  font-family: var(--font-sans);
  font-size: var(--fs-body);
  font-weight: 400;
  text-align: left;
  transition: background var(--dur-1) var(--ease), color var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}

.nav-item svg {
  flex: 0 0 18px;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}

.nav-item:hover {
  background: var(--surface-muted);
  color: var(--text);
}

.nav-item:hover svg {
  color: var(--text-2);
}

.nav-item.active {
  background: var(--surface);
  color: var(--text);
  font-weight: 600;
  box-shadow: var(--shadow-rest), inset 0 0 0 1px var(--border);
}

.nav-item.active svg {
  color: var(--text);
}

/* 当前页：朱砂短线贴着侧栏左缘，作为唯一精神重音 */
.nav-item.active::before {
  content: '';
  position: absolute;
  left: calc(var(--space-4) * -1);
  top: 10px;
  bottom: 10px;
  width: 2px;
  border-radius: 0 2px 2px 0;
  background: var(--accent);
}

.sidebar-bottom {
  margin-top: auto;
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding-top: 16px;
  border-top: 1px solid var(--border);
}

.settings-btn {
  cursor: pointer;
}

.sidebar-foot {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 10px 12px 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-variant-numeric: tabular-nums;
}

.foot-sep {
  color: var(--border-strong);
}

/* ---------- 主区 ---------- */
.main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.topbar {
  height: 56px;
  flex: 0 0 56px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 0 40px;
  max-width: var(--measure);
  width: 100%;
  margin: 0 auto;
}

.palette-trigger {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  padding: 0 8px 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
  background: var(--surface);
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
  box-shadow: var(--shadow-rest);
  transition: background var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}

.palette-trigger:hover {
  border-color: var(--border-strong);
  background: var(--surface-muted);
  color: var(--text);
}

.palette-trigger svg {
  flex: 0 0 15px;
}

.trigger-kbd {
  padding: 2px 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius-tag);
  background: var(--surface-muted);
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  font-weight: 500;
  line-height: 1.2;
}

.palette-trigger:hover .trigger-kbd {
  border-color: var(--border-strong);
  color: var(--text-2);
}

.topbar.wide {
  max-width: var(--measure-wide);
}

.crumb {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-sm);
}

.crumb-group {
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.crumb-sep {
  color: var(--border-strong);
}

.crumb-current {
  color: var(--text-2);
  font-weight: 500;
}

.content {
  flex: 1;
  width: 100%;
  max-width: var(--measure);
  margin: 0 auto;
  overflow-y: auto;
  padding: 8px 40px 48px;
}

.content.wide {
  max-width: var(--measure-wide);
}

.content::-webkit-scrollbar {
  width: 10px;
}

.content::-webkit-scrollbar-thumb {
  border: 3px solid var(--bg);
  border-radius: 999px;
  background: var(--border-strong);
}

.page-title {
  margin: 0 0 28px;
}
</style>
