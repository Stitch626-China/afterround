<script setup lang="ts">
/**
 * 简历中心：上传（拖拽 / 选择 / 粘贴）→ 留在列表观察进度 → 点击进入报告。
 * 契约见 contracts/openapi.yaml；历史简历分页展示，不自动跳转。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  deleteResume,
  listResumes,
  triggerAnalysis,
  uploadResume,
  type ResumeListItem,
} from '@/api/resumes'
import EmptyState from '@/components/EmptyState.vue'
import { openModelSettings } from '@/composables/useSettings'
import { formatDateTime } from '@/utils/format'

const router = useRouter()

const items = ref<ResumeListItem[]>([])
const total = ref(0)
const page = ref(1)
const size = 20
const loading = ref(true)
const uploading = ref(false)
const dragging = ref(false)
const pasteOpen = ref(false)
const pasteText = ref('')
const deletingId = ref<number | null>(null)
const error = ref('')
const notice = ref('')
const fileInput = ref<HTMLInputElement | null>(null)
let timer: ReturnType<typeof setTimeout> | undefined

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
const running = computed(() => items.value.some((item) => item.analyzeStatus === 'PROCESSING'))
/** 模型未配置时给出直接入口，而不是只显示一段错误文字。 */
const needsModelSetup = computed(() =>
  /模型|Provider/.test(error.value) || notice.value.includes('配置默认模型'),
)
let disposed = false

const STATUS_TEXT: Record<string, string> = {
  PENDING: '待分析',
  PROCESSING: '分析中',
  COMPLETED: '已完成',
  FAILED: '失败',
}

const STATUS_TONE: Record<string, string> = {
  PENDING: 'muted',
  PROCESSING: 'primary',
  COMPLETED: 'success',
  FAILED: 'danger',
}

function clearTimer(): void {
  if (timer) {
    clearTimeout(timer)
    timer = undefined
  }
}

function schedule(): void {
  clearTimer()
  if (!disposed && running.value) {
    timer = setTimeout(() => void load(), 2000)
  }
}

async function load(): Promise<void> {
  try {
    const result = await listResumes(page.value, size)
    items.value = result.items
    total.value = result.total
    error.value = ''
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '加载失败'
  } finally {
    loading.value = false
    schedule()
  }
}

function validFile(file: File): string {
  const ext = file.name.split('.').pop()?.toLowerCase() ?? ''
  if (!['pdf', 'docx', 'doc', 'txt'].includes(ext)) {
    return '仅支持 PDF / DOCX / DOC / TXT 文件'
  }
  if (file.size > 5 * 1024 * 1024) {
    return '文件不能超过 5MB'
  }
  return ''
}

async function submit(input: { file?: File; text?: string }): Promise<void> {
  uploading.value = true
  error.value = ''
  notice.value = ''
  try {
    const result = await uploadResume(input)
    notice.value = result.duplicated
      ? '这份简历之前上传过，已定位到已有记录，未重复分析。'
      : result.resume.analyzeStatus === 'PENDING'
        ? '已上传，正在等待自动分析；若未配置默认模型，请先在设置中配置默认模型。'
        : '已上传，正在自动分析；完成后点击卡片查看报告。'
    pasteOpen.value = false
    pasteText.value = ''
    page.value = 1
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '上传失败'
  } finally {
    uploading.value = false
  }
}

async function onPick(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) {
    return
  }
  const invalid = validFile(file)
  if (invalid) {
    error.value = invalid
    return
  }
  await submit({ file })
}

async function onDrop(event: DragEvent): Promise<void> {
  dragging.value = false
  const file = event.dataTransfer?.files?.[0]
  if (!file) {
    return
  }
  const invalid = validFile(file)
  if (invalid) {
    error.value = invalid
    return
  }
  await submit({ file })
}

async function uploadPaste(): Promise<void> {
  if (!pasteText.value.trim()) {
    error.value = '请先粘贴简历文本'
    return
  }
  await submit({ text: pasteText.value })
}

async function retry(item: ResumeListItem): Promise<void> {
  error.value = ''
  try {
    await triggerAnalysis(item.id)
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '触发分析失败'
  }
}

async function remove(item: ResumeListItem): Promise<void> {
  error.value = ''
  try {
    await deleteResume(item.id)
    deletingId.value = null
    if (items.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除失败'
  }
}

function go(delta: number): void {
  const next = page.value + delta
  if (next < 1 || next > pages.value) {
    return
  }
  page.value = next
  loading.value = true
  void load()
}

function openReport(item: ResumeListItem): void {
  void router.push(`/resumes/${item.id}/report`)
}

function formatSize(value?: number | null): string {
  if (!value) {
    return ''
  }
  return value >= 1024 * 1024
    ? `${(value / 1024 / 1024).toFixed(1)} MB`
    : `${Math.max(1, Math.round(value / 1024))} KB`
}

function meta(item: ResumeListItem): string {
  return [item.fileType, formatSize(item.fileSize), formatDateTime(item.createdAt)]
    .filter(Boolean)
    .join(' · ')
}

onMounted(load)
onBeforeUnmount(() => {
  disposed = true
  clearTimer()
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="head-main">
        <h1>简历中心</h1>
        <p class="lead">上传简历，获得五维评分、短板分析与岗位方向推荐；历史上传的记录都会保留。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn ghost" @click="router.push('/resumes/compare')">对比简历</button>
        <button type="button" class="btn ghost" @click="pasteOpen = !pasteOpen">
          {{ pasteOpen ? '收起粘贴' : '粘贴文本' }}
        </button>
      </div>
    </header>

    <!-- 上传区：拖拽 / 点击；使用 button 支持键盘触发 -->
    <input ref="fileInput" type="file" accept=".pdf,.docx,.doc,.txt" hidden @change="onPick" />
    <button
      type="button"
      class="dropzone"
      :class="{ dragging }"
      @click="fileInput?.click()"
      @dragover.prevent="dragging = true"
      @dragleave.prevent="dragging = false"
      @drop.prevent="onDrop"
    >
      <svg
        class="drop-icon"
        viewBox="0 0 24 24"
        width="24"
        height="24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.7"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M12 16V4M7 9l5-5 5 5M4 20h16" />
      </svg>
      <span class="drop-title"><strong>拖入简历文件</strong>，或点击选择</span>
      <span class="drop-hint">PDF / DOCX / DOC / TXT · 单文件不超过 5MB</span>
      <span v-if="uploading" class="drop-busy">上传中…</span>
    </button>

    <!-- 粘贴文本 -->
    <section v-if="pasteOpen" class="paste">
      <textarea v-model="pasteText" class="textarea" rows="6" placeholder="把简历纯文本粘贴到这里…" />
      <div class="paste-actions">
        <button type="button" class="btn primary" :disabled="uploading" @click="uploadPaste">上传并分析</button>
        <button type="button" class="btn ghost" @click="pasteOpen = false; pasteText = ''">取消</button>
      </div>
    </section>

    <div v-if="error" class="banner danger">
      <span>{{ error }}</span>
      <button v-if="needsModelSetup" type="button" class="link" @click="openModelSettings">打开模型设置</button>
    </div>
    <div v-else-if="notice" class="banner success">
      <span>{{ notice }}</span>
      <button v-if="needsModelSetup" type="button" class="link" @click="openModelSettings">打开模型设置</button>
    </div>

    <section v-if="loading" class="skeleton">
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </section>

    <EmptyState
      v-else-if="!items.length"
      title="还没有简历"
      hint="支持 PDF / DOCX / DOC / TXT，单文件不超过 5MB；也可以直接粘贴纯文本。"
      action-label="上传简历"
      @action="fileInput?.click()"
    />

    <section v-else class="resume-sheet" aria-label="简历列表">
      <div class="list-head" aria-hidden="true">
        <span>简历</span>
        <span>状态</span>
        <span class="head-score">评分</span>
        <span class="head-actions-cell">操作</span>
      </div>
      <ul class="list">
        <li v-for="item in items" :key="item.id" class="row">
          <div class="row-main">
            <RouterLink :to="`/resumes/${item.id}/report`" class="row-title">
              {{ item.fileName || '粘贴文本简历' }}
            </RouterLink>
            <p class="row-meta">{{ meta(item) }}</p>
          </div>

          <span class="status" :class="STATUS_TONE[item.analyzeStatus]">
            {{ STATUS_TEXT[item.analyzeStatus] ?? item.analyzeStatus }}
          </span>

          <span class="score-wrap">
            <span v-if="item.overallScore != null" class="score numeric">{{ item.overallScore }}</span>
            <span v-else class="score placeholder">—</span>
          </span>

          <div class="row-actions">
            <template v-if="deletingId === item.id">
              <button type="button" class="link danger" @click="remove(item)">确认删除</button>
              <button type="button" class="link" @click="deletingId = null">取消</button>
            </template>
            <template v-else>
              <button v-if="item.analyzeStatus === 'FAILED'" type="button" class="link" @click="retry(item)">
                重试
              </button>
              <button v-else-if="item.analyzeStatus === 'PENDING'" type="button" class="link" @click="retry(item)">
                手动触发分析
              </button>
              <button type="button" class="link" @click="openReport(item)">查看报告</button>
              <button type="button" class="link danger" @click="deletingId = item.id">删除</button>
            </template>
          </div>
        </li>
      </ul>
    </section>

    <footer v-if="total > size" class="pager">
      <span>共 {{ total }} 份 · 第 {{ page }} / {{ pages }} 页</span>
      <div class="pager-actions">
        <button type="button" class="btn ghost" :disabled="page <= 1" @click="go(-1)">上一页</button>
        <button type="button" class="btn ghost" :disabled="page >= pages" @click="go(1)">下一页</button>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.page {
  gap: 32px;
}

.head-main {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.head-actions {
  display: flex;
  gap: var(--space-2);
  flex: 0 0 auto;
}

.lead {
  margin: 0;
  max-width: 680px;
  color: var(--text-2);
}

.dropzone {
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 100%;
  padding: 36px 32px;
  border: 1px dashed var(--border-strong);
  border-radius: 16px;
  background: var(--surface);
  color: inherit;
  font-family: inherit;
  text-align: center;
  cursor: pointer;
  box-shadow: var(--shadow-rest);
  transition: border-color var(--dur-1) var(--ease), background var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}

.dropzone:hover,
.dropzone.dragging {
  border-color: var(--primary);
  background: var(--surface);
  box-shadow: var(--shadow-hover);
}

.drop-icon {
  margin-bottom: 10px;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease), transform var(--dur-1) var(--ease);
}

.dropzone:hover .drop-icon,
.dropzone.dragging .drop-icon {
  color: var(--primary);
  transform: translateY(-2px);
}

.drop-title {
  color: var(--text-2);
  font-size: 15px;
  line-height: 1.6;
}

.drop-title strong {
  color: var(--text);
  font-weight: 600;
}

.drop-hint {
  margin-top: 4px;
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.drop-busy {
  margin-top: 10px;
  color: var(--primary);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.paste {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  padding: 24px;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background: var(--surface);
  box-shadow: var(--shadow-rest);
}

.paste-actions {
  display: flex;
  gap: var(--space-2);
}

.resume-sheet {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
  overflow: hidden;
}

.list-head,
.row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 84px 72px 196px;
  align-items: center;
  gap: var(--space-4);
  padding: 0 24px;
}

.list-head {
  height: 42px;
  border-bottom: 1px solid var(--border-strong);
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.head-score,
.head-actions-cell {
  text-align: right;
}

.list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.row {
  padding-top: 16px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--border);
  transition: background var(--dur-1) var(--ease);
}

.row:last-child {
  border-bottom: none;
}

.row:hover {
  background: var(--surface-muted);
}

.row-main {
  min-width: 0;
}

.row-title {
  display: inline-block;
  max-width: 100%;
  color: var(--text);
  font-size: 15px;
  font-weight: 500;
  line-height: 1.5;
  overflow-wrap: anywhere;
  transition: color var(--dur-1) var(--ease);
}

.row-title:hover {
  color: var(--primary);
}

.row-meta {
  margin: 4px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-variant-numeric: tabular-nums;
}

.score-wrap {
  text-align: right;
}

.score {
  font-family: var(--font-serif);
  font-size: 28px;
  font-weight: 600;
  line-height: 1;
  letter-spacing: -0.02em;
  color: var(--text);
}

.score.placeholder {
  color: var(--text-3);
  font-weight: 500;
}

.row-actions {
  display: flex;
  gap: var(--space-3);
  justify-content: flex-end;
  white-space: nowrap;
}

.pager-actions {
  display: flex;
  gap: var(--space-2);
}
</style>
