<script setup lang="ts">
/**
 * 数据与本地存储（1.29.0）：只读展示业务数据条数与本地磁盘占用。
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
      <button type="button" class="refresh-btn" :disabled="loading || refreshing" @click="load">
        {{ refreshing ? '刷新中…' : '刷新' }}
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
  gap: 14px;
}

.storage-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.storage-lead {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.55;
}

.refresh-btn {
  flex: 0 0 auto;
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--border-strong);
  border-radius: 999px;
  background: var(--surface);
  color: var(--text-2);
  font-family: var(--font-sans);
  font-size: var(--fs-xs);
  white-space: nowrap;
  transition: background var(--dur-1) var(--ease), color var(--dur-1) var(--ease);
}

.refresh-btn:hover:not(:disabled) {
  background: var(--surface-muted);
  color: var(--text);
}

.refresh-btn:disabled {
  opacity: 0.6;
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.summary-card {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 13px 14px;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background: var(--surface-muted);
}

.summary-label {
  color: var(--text-3);
  font-size: 11.5px;
}

.summary-value {
  color: var(--text);
  font-size: 21px;
  font-weight: 600;
  letter-spacing: -0.01em;
  line-height: 1.3;
  font-variant-numeric: tabular-nums;
}

.summary-sub {
  color: var(--text-3);
  font-size: 11px;
  line-height: 1.45;
}

.panel {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background: var(--surface-muted);
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-2);
}

.panel-head h3 {
  margin: 0;
  color: var(--text-2);
  font-size: var(--fs-sm);
  font-weight: 600;
}

.panel-head .meta {
  margin: 3px 0 0;
  font-size: 11.5px;
}

.file-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}

.file-row {
  display: flex;
  flex-direction: column;
  gap: 5px;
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
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-tokens {
  flex: 0 0 auto;
  color: var(--text);
  font-size: var(--fs-sm);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.row-tokens small {
  color: var(--text-3);
  font-size: 10.5px;
  font-weight: 400;
}

.row-track {
  height: 4px;
  border-radius: 2px;
  background: var(--border);
  overflow: hidden;
}

.row-track i {
  display: block;
  height: 100%;
  border-radius: 2px;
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
  gap: 8px;
}

.record-item {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-2);
  padding: 8px 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
  background: var(--surface);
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
  font-size: var(--fs-sm);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.tips {
  margin: 0;
  padding-left: 16px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  color: var(--text-3);
  font-size: var(--fs-xs);
  line-height: 1.6;
}

.tips code {
  font-family: var(--font-mono);
  font-size: 10.5px;
}

@media (max-width: 420px) {
  .summary-grid,
  .record-grid {
    grid-template-columns: 1fr;
  }

  .storage-head {
    flex-direction: column;
  }
}
</style>
