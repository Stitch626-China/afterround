<script setup lang="ts">
/**
 * 数据与本地存储（纸墨 2.0）：只读展示业务数据条数与本地磁盘占用。
 * 数据来自 GET /api/system/storage（单条 SQL 计数 + 目录元信息扫描），不读取文件内容、不修改任何数据。
 */
import { computed, onMounted, ref } from 'vue'
import { getStorageOverview, type StorageOverview } from '@/api/system'
import { formatBytes, formatDateTime } from '@/utils/format'

type RecordGroup = StorageOverview['records'][number]['group']

const GROUP_ORDER: { key: RecordGroup; label: string; hint: string }[] = [
  { key: 'CAREER', label: '求职档案', hint: '简历、公司与投递' },
  { key: 'REVIEW', label: '面试与复盘', hint: '轮次、复盘与改进行动' },
  { key: 'MODEL', label: '模型与评测', hint: '对话、调用日志与评测记录' },
]

const overview = ref<StorageOverview | null>(null)
const loading = ref(true)
const refreshing = ref(false)
const error = ref('')

const groups = computed(() =>
  GROUP_ORDER.map((group) => ({
    ...group,
    items: (overview.value?.records ?? []).filter((item) => item.group === group.key),
  })).filter((group) => group.items.length > 0),
)
const maxCategoryBytes = computed(() =>
  Math.max(1, ...(overview.value?.files.categories ?? []).map((item) => item.totalBytes)),
)

async function load(): Promise<void> {
  if (overview.value) {
    refreshing.value = true
  } else {
    loading.value = true
  }
  error.value = ''
  try {
    overview.value = await getStorageOverview()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '本地数据统计加载失败'
  } finally {
    loading.value = false
    refreshing.value = false
  }
}

function shareWidth(bytes: number): string {
  if (bytes <= 0) {
    return '0%'
  }
  return `${Math.max(4, Math.round((bytes / maxCategoryBytes.value) * 100))}%`
}

function formatCount(value: number): string {
  return value.toLocaleString('zh-CN')
}

onMounted(() => void load())
</script>

<template>
  <section class="storage">
    <div class="storage-head">
      <p class="storage-lead">
        汇总本机业务数据条数与本地磁盘占用，只读统计：不读取文件内容，也不会修改任何数据。
      </p>
      <button
        type="button"
        class="btn ghost quiet refresh-btn"
        :class="{ spinning: refreshing }"
        :disabled="loading || refreshing"
        @click="load"
      >
        <svg
          viewBox="0 0 24 24"
          width="14"
          height="14"
          fill="none"
          stroke="currentColor"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
          aria-hidden="true"
        >
          <path d="M21 12a9 9 0 1 1-2.64-6.36M21 3v6h-6" />
        </svg>
        <span>{{ refreshing ? '刷新中…' : '刷新' }}</span>
      </button>
    </div>

    <div v-if="error" class="banner danger">{{ error }}</div>
    <div v-else-if="loading" class="skeleton">
      <div class="skeleton-row" />
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </div>

    <template v-else-if="overview">
      <div class="summary-grid">
        <article class="summary-card">
          <span class="summary-label">本地文件</span>
          <strong class="summary-value">{{ formatCount(overview.files.totalFiles) }}</strong>
          <span class="summary-sub">{{ overview.files.categories.length }} 个目录 · 仅常规文件</span>
        </article>
        <article class="summary-card">
          <span class="summary-label">磁盘占用</span>
          <strong class="summary-value">{{ formatBytes(overview.files.totalBytes) }}</strong>
          <span class="summary-sub">仅上传文件与音频，不含数据库</span>
        </article>
      </div>

      <section class="panel">
        <header class="panel-head">
          <div>
            <h3>本地磁盘存储</h3>
            <p class="meta">STORAGE_ROOT · 只扫描三个已知目录的元信息</p>
          </div>
        </header>
        <ul class="file-list">
          <li v-for="category in overview.files.categories" :key="category.key" class="file-row">
            <div class="row-top">
              <span class="row-name">{{ category.label }}</span>
              <span class="row-tokens">
                {{ formatBytes(category.totalBytes) }}
                <small>· {{ formatCount(category.fileCount) }} 个</small>
              </span>
            </div>
            <div class="row-track">
              <i :style="{ width: shareWidth(category.totalBytes) }" />
            </div>
          </li>
        </ul>
      </section>

      <section v-for="group in groups" :key="group.key" class="panel">
        <header class="panel-head">
          <div>
            <h3>{{ group.label }}</h3>
            <p class="meta">{{ group.hint }} · {{ group.items.length }} 类数据</p>
          </div>
        </header>
        <dl class="record-grid">
          <div v-for="item in group.items" :key="item.key" class="record-item">
            <dt>{{ item.label }}</dt>
            <dd>{{ formatCount(item.count) }}</dd>
          </div>
        </dl>
      </section>

      <section class="panel">
        <header class="panel-head">
          <div>
            <h3>数据位置与备份</h3>
            <p class="meta">统计于 {{ formatDateTime(overview.generatedAt) }}</p>
          </div>
        </header>
        <ul class="tips">
          <li>业务数据保存在 PostgreSQL；上传文件与面试音频保存在后端本地目录 <code>STORAGE_ROOT</code>。</li>
          <li>备份需同时覆盖数据库、<code>STORAGE_ROOT</code> 目录与 <code>.env</code>（含解密密钥）。</li>
          <li>模型调用日志与评测运行不会自动清理，长期使用可按需归档。</li>
        </ul>
      </section>
    </template>
  </section>
</template>

<style scoped>
.storage {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.storage-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.storage-lead {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.65;
}

.refresh-btn {
  flex: 0 0 auto;
}

.refresh-btn svg {
  flex: 0 0 14px;
  transition: transform var(--dur-2) var(--ease);
}

.refresh-btn.spinning svg {
  animation: spin 800ms linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.summary-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 16px 18px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--bg);
}

.summary-label {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.summary-value {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 28px;
  font-weight: 600;
  line-height: 1.2;
  letter-spacing: -0.02em;
  font-variant-numeric: lining-nums tabular-nums;
}

.summary-sub {
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.5;
}

/* 面板改用墨线分隔，不再在抽屉里继续套浅底卡片 */
.panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 18px 0 2px;
  border-top: 1px solid var(--border);
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-2);
}

.panel-head h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-h2);
  font-weight: 600;
  letter-spacing: -0.01em;
}

.panel-head .meta {
  margin: 4px 0 0;
  font-size: var(--fs-sm);
  line-height: 1.55;
}

.file-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.file-row {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 10px 0;
  border-bottom: 1px solid var(--border);
}

.file-row:first-child {
  padding-top: 2px;
}

.file-row:last-child {
  padding-bottom: 2px;
  border-bottom: none;
}

.row-top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-2);
}

.row-name {
  min-width: 0;
  color: var(--text);
  font-size: var(--fs-body);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-tokens {
  flex: 0 0 auto;
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.row-tokens small {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 400;
}

.row-track {
  height: 6px;
  border-radius: 999px;
  background: var(--bg);
  overflow: hidden;
}

.row-track i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--chart-1);
  transition: width var(--dur-2) var(--ease);
}

.file-row:nth-child(2) .row-track i {
  background: var(--chart-2);
}

.file-row:nth-child(3) .row-track i {
  background: var(--chart-3);
}

.record-grid {
  margin: 0;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 28px;
}

.record-item {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-2);
  padding: 10px 0;
  border-bottom: 1px solid var(--border);
}

.record-item dt {
  min-width: 0;
  color: var(--text-2);
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.record-item dd {
  margin: 0;
  flex: 0 0 auto;
  color: var(--text);
  font-size: 15px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tips {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.tips li {
  position: relative;
  padding-left: 14px;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.7;
}

.tips li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 8px;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: var(--border-strong);
}

.tips code {
  padding: 1px 6px;
  border: 1px solid var(--border);
  border-radius: 4px;
  background: var(--bg);
  color: var(--text);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
}
</style>
