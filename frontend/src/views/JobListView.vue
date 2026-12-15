<script setup lang="ts">
/**
 * 岗位库（F2）：JD 导入 → 异步解析轮询 → 生命周期管理 → 批量删除；
 * 投递进度与行情洞察作为同页 Tab，避免一级导航膨胀（§6.10）。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  batchDeleteJobPositions,
  deleteJobPosition,
  importJobPosition,
  listCompanies,
  listJobPositions,
  mergeCompanies,
  retryJobParse,
  updateJobPosition,
  type Company,
  type JobPositionListItem,
  type JobPositionStatus,
} from '@/api/jobs'
import EmptyState from '@/components/EmptyState.vue'
import MarketPanel from '@/components/jobs/MarketPanel.vue'
import SegmentedTabs from '@/components/SegmentedTabs.vue'
import ApplicationListView from '@/views/ApplicationListView.vue'
import { useNotice } from '@/composables/useNotice'

const route = useRoute()
const router = useRouter()

const TAB_KEYS = ['list', 'applications', 'market'] as const
type JobTab = (typeof TAB_KEYS)[number]
const TABS = [
  { key: 'list', label: '岗位列表' },
  { key: 'applications', label: '投递进度' },
  { key: 'market', label: '行情洞察' },
]
const queryTab = typeof route.query.tab === 'string' ? route.query.tab : ''
const tab = ref<string>(TAB_KEYS.includes(queryTab as JobTab) ? queryTab : 'list')
const items = ref<JobPositionListItem[]>([])
const total = ref(0)
const page = ref(1)
const size = 20
const loading = ref(true)
const { notice, error, showNotice, showError, clear } = useNotice()
const filters = reactive<{ status: JobPositionStatus | ''; city: string; keyword: string }>({
  status: '',
  city: '',
  keyword: '',
})
const selected = ref<number[]>([])
const deletingId = ref<number | null>(null)
const batchConfirm = ref(false)
const remarkEditingId = ref<number | null>(null)
const remarkDraft = ref('')
const savingRemark = ref(false)

const importOpen = ref(false)
const importMode = ref<'file' | 'text' | 'image'>('file')
const importText = ref('')
const importing = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)
const imageInput = ref<HTMLInputElement | null>(null)
const companyImageInput = ref<HTMLInputElement | null>(null)
const importImages = ref<{ file: File; url: string }[]>([])
const companyImages = ref<{ file: File; url: string }[]>([])
const importError = ref('')
const retryingId = ref<number | null>(null)

/** 手动合并公司（FR5.3）：源公司并入目标公司后删除，操作不可撤销。 */
const mergeOpen = ref(false)
const mergeSaving = ref(false)
const mergeSource = ref<number | null>(null)
const mergeTarget = ref<number | null>(null)
const companyOptions = ref<Company[]>([])

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
const running = computed(() =>
  items.value.some((item) => item.parseStatus === 'PENDING' || item.parseStatus === 'PROCESSING'),
)
const allSelected = computed(
  () => items.value.length > 0 && items.value.every((item) => selected.value.includes(item.id)),
)
let timer: ReturnType<typeof setTimeout> | undefined
let disposed = false

const STATUS_TEXT: Record<string, string> = {
  SAVED: '待跟进',
  APPLIED: '已投递',
  INTERVIEWING: '面试中',
  OFFERED: '录用',
  REJECTED: '淘汰',
}
const STATUS_TONE: Record<string, string> = {
  SAVED: 'muted',
  APPLIED: 'primary',
  INTERVIEWING: 'warning',
  OFFERED: 'success',
  REJECTED: 'danger',
}
const PARSE_TEXT: Record<string, string> = {
  PENDING: '待解析',
  PROCESSING: '解析中',
  COMPLETED: '已解析',
  FAILED: '解析失败',
}
const PARSE_TONE: Record<string, string> = {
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
    const result = await listJobPositions({
      page: page.value,
      size,
      status: filters.status || undefined,
      city: filters.city.trim() || undefined,
      keyword: filters.keyword.trim() || undefined,
    })
    items.value = result.items
    total.value = result.total
    selected.value = selected.value.filter((id) => result.items.some((item) => item.id === id))
    error.value = ''
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '加载失败')
  } finally {
    loading.value = false
    schedule()
  }
}

function search(): void {
  page.value = 1
  selected.value = []
  loading.value = true
  void load()
}

function reset(): void {
  filters.status = ''
  filters.city = ''
  filters.keyword = ''
  search()
}

function go(delta: number): void {
  const next = page.value + delta
  if (next < 1 || next > pages.value) {
    return
  }
  page.value = next
  selected.value = []
  loading.value = true
  void load()
}

function toggleAll(): void {
  selected.value = allSelected.value ? [] : items.value.map((item) => item.id)
}

function toggleItem(id: number): void {
  selected.value = selected.value.includes(id)
    ? selected.value.filter((value) => value !== id)
    : [...selected.value, id]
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

async function submitImport(input: {
  file?: File
  text?: string
  images?: File[]
}): Promise<void> {
  importing.value = true
  importError.value = ''
  clear()
  try {
    await importJobPosition({
      ...input,
      companyImages: companyImages.value.map((image) => image.file),
    })
    showNotice('已导入，正在解析；若列表未显示，请重置筛选。')
    page.value = 1
    await load()
    // 列表刷新成功后才清空输入并收起面板；失败时保留用户已填的文本与截图
    if (!error.value) {
      importText.value = ''
      clearImages()
      importOpen.value = false
    }
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '导入失败')
  } finally {
    importing.value = false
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
    importError.value = invalid
    return
  }
  await submitImport({ file })
}

async function importPasted(): Promise<void> {
  if (!importText.value.trim()) {
    importError.value = '请先粘贴 JD 文本'
    return
  }
  await submitImport({ text: importText.value })
}

/** FR2.8：最多 5 张、单张 ≤5MB、仅 PNG / JPEG / WebP。 */
function validImage(file: File): string {
  if (!['image/png', 'image/jpeg', 'image/webp'].includes(file.type)) {
    return '截图仅支持 PNG / JPEG / WebP'
  }
  if (file.size > 5 * 1024 * 1024) {
    return '单张截图不能超过 5MB'
  }
  return ''
}

function onPickImages(event: Event): void {
  const input = event.target as HTMLInputElement
  const picked = Array.from(input.files ?? [])
  input.value = ''
  importError.value = ''
  for (const file of picked) {
    const invalid = validImage(file)
    if (invalid) {
      importError.value = invalid
      return
    }
    if (importImages.value.length >= 5) {
      importError.value = '岗位 JD 截图最多 5 张'
      return
    }
    importImages.value.push({ file, url: URL.createObjectURL(file) })
  }
}

function onPickCompanyImages(event: Event): void {
  const input = event.target as HTMLInputElement
  const picked = Array.from(input.files ?? [])
  input.value = ''
  importError.value = ''
  for (const file of picked) {
    const invalid = validImage(file)
    if (invalid) {
      importError.value = invalid
      return
    }
    if (companyImages.value.length >= 5) {
      importError.value = '公司介绍截图最多 5 张'
      return
    }
    companyImages.value.push({ file, url: URL.createObjectURL(file) })
  }
}

function removeImage(index: number): void {
  URL.revokeObjectURL(importImages.value[index].url)
  importImages.value.splice(index, 1)
}

function removeCompanyImage(index: number): void {
  URL.revokeObjectURL(companyImages.value[index].url)
  companyImages.value.splice(index, 1)
}

function clearImages(): void {
  importImages.value.forEach((image) => URL.revokeObjectURL(image.url))
  importImages.value = []
  companyImages.value.forEach((image) => URL.revokeObjectURL(image.url))
  companyImages.value = []
}

function cancelImages(): void {
  clearImages()
  importError.value = ''
  importOpen.value = false
}

async function importScreenshots(): Promise<void> {
  if (!importImages.value.length) {
    importError.value = '请先选择岗位 JD 截图'
    return
  }
  await submitImport({ images: importImages.value.map((image) => image.file) })
}

async function retry(item: JobPositionListItem): Promise<void> {
  retryingId.value = item.id
  clear()
  try {
    await retryJobParse(item.id)
    showNotice('已重新触发解析')
    await load()
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '触发解析失败')
  } finally {
    retryingId.value = null
  }
}

async function remove(item: JobPositionListItem): Promise<void> {
  clear()
  try {
    await deleteJobPosition(item.id)
    deletingId.value = null
    if (items.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    showNotice('岗位已删除，行情统计已同步更新')
    await load()
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '删除失败')
  }
}

async function removeSelected(): Promise<void> {
  if (!selected.value.length) {
    return
  }
  clear()
  try {
    await batchDeleteJobPositions(selected.value)
    showNotice(`已删除 ${selected.value.length} 个岗位`)
    selected.value = []
    batchConfirm.value = false
    if (items.value.length === 0 && page.value > 1) {
      page.value -= 1
    }
    await load()
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '批量删除失败')
  }
}

function openDetail(item: JobPositionListItem): void {
  void router.push(`/jobs/${item.id}`)
}

function startRemark(item: JobPositionListItem): void {
  remarkEditingId.value = item.id
  remarkDraft.value = item.remark ?? ''
}

function cancelRemark(): void {
  remarkEditingId.value = null
  remarkDraft.value = ''
}

/** 列表内快速备注：传空字符串即清空（契约约定）。 */
async function saveRemark(item: JobPositionListItem): Promise<void> {
  savingRemark.value = true
  clear()
  try {
    await updateJobPosition(item.id, { remark: remarkDraft.value.trim() })
    cancelRemark()
    showNotice('备注已保存')
    await load()
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '备注保存失败')
  } finally {
    savingRemark.value = false
  }
}

function salary(item: JobPositionListItem): string {
  const min = item.salaryMin
  const max = item.salaryMax
  if (min == null && max == null) {
    return '薪资未写'
  }
  if (min != null && max != null) {
    return `${Math.round(min / 1000)}-${Math.round(max / 1000)}K`
  }
  return min != null ? `${Math.round(min / 1000)}K 起` : `最高 ${Math.round(max! / 1000)}K`
}

function title(item: JobPositionListItem): string {
  if (item.title) {
    return item.title
  }
  return item.parseStatus === 'FAILED' ? '解析失败' : '解析中…'
}

function meta(item: JobPositionListItem): string {
  return [item.companyName, item.city, item.experience, item.education, salary(item)]
    .filter(Boolean)
    .join(' · ')
}

function formatTime(value: string): string {
  return new Date(value).toLocaleString('zh-CN', { hour12: false })
}

async function toggleMerge(): Promise<void> {
  mergeOpen.value = !mergeOpen.value
  if (!mergeOpen.value) {
    return
  }
  clear()
  try {
    companyOptions.value = (await listCompanies('', 100)).items
  } catch {
    companyOptions.value = []
  }
}

async function submitMerge(): Promise<void> {
  if (!mergeSource.value || !mergeTarget.value) {
    showError('请选择源公司与目标公司')
    return
  }
  if (mergeSource.value === mergeTarget.value) {
    showError('不能合并到自身')
    return
  }
  mergeSaving.value = true
  clear()
  try {
    const merged = await mergeCompanies({
      sourceCompanyId: mergeSource.value,
      targetCompanyId: mergeTarget.value,
    })
    showNotice(`已合并到「${merged.name}」，岗位与 Offer 已同步归并`)
    mergeOpen.value = false
    mergeSource.value = null
    mergeTarget.value = null
    await load()
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '合并公司失败')
  } finally {
    mergeSaving.value = false
  }
}

onMounted(load)
watch(
  () => route.query.tab,
  (value) => {
    if (typeof value === 'string' && TAB_KEYS.includes(value as JobTab)) {
      tab.value = value as JobTab
    }
  },
)
// Tab 与 URL 双向同步：刷新、分享、浏览器前进后退都能回到当前 Tab。
watch(tab, (value) => {
  const nextQuery = { ...route.query }
  if (value === 'list') delete nextQuery.tab
  else nextQuery.tab = value
  if (route.query.tab === nextQuery.tab) return
  void router.replace({ path: '/jobs', query: nextQuery })
})
onBeforeUnmount(() => {
  disposed = true
  clearTimer()
  clearImages()
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <p class="lead">
        导入 JD 后自动结构化解析，支持生命周期跟踪、简历匹配、投递时间线与行情统计；解析与匹配都在后台异步执行。
      </p>
      <div class="head-actions">
        <button type="button" class="btn ghost" @click="toggleMerge">
          {{ mergeOpen ? '收起合并' : '合并公司' }}
        </button>
        <button
          type="button"
          class="btn"
          :class="importOpen ? 'ghost' : 'primary'"
          :disabled="importing"
          @click="importOpen = !importOpen"
        >
          {{ importOpen ? '收起导入' : '导入 JD' }}
        </button>
      </div>
    </header>

    <section v-if="mergeOpen" class="import">
      <div class="merge-grid">
        <label>
          源公司（合并后删除）
          <select v-model.number="mergeSource">
            <option :value="null" disabled>选择源公司</option>
            <option v-for="company in companyOptions" :key="company.id" :value="company.id">
              {{ company.name }}
            </option>
          </select>
        </label>
        <label>
          目标公司（保留）
          <select v-model.number="mergeTarget">
            <option :value="null" disabled>选择目标公司</option>
            <option v-for="company in companyOptions" :key="company.id" :value="company.id">
              {{ company.name }}
            </option>
          </select>
        </label>
      </div>
      <p class="meta">源公司名下的岗位与 Offer 会归并到目标公司，随后删除源公司；操作不可撤销。</p>
      <div class="import-actions">
        <button
          type="button"
          class="btn primary"
          :disabled="mergeSaving || !mergeSource || !mergeTarget"
          @click="submitMerge"
        >
          {{ mergeSaving ? '合并中…' : '确认合并' }}
        </button>
        <button type="button" class="btn ghost" @click="mergeOpen = false">取消</button>
      </div>
    </section>

    <SegmentedTabs v-model="tab" :tabs="TABS" />

    <MarketPanel v-if="tab === 'market'" />
    <ApplicationListView
      v-else-if="tab === 'applications'"
      embedded
      @switch-list="tab = 'list'"
    />

    <template v-if="tab === 'list'">
      <section v-if="importOpen" class="import">
        <div class="import-switch">
          <button type="button" :class="{ active: importMode === 'file' }" :disabled="importing" @click="importMode = 'file'">文件</button>
          <button type="button" :class="{ active: importMode === 'text' }" :disabled="importing" @click="importMode = 'text'">粘贴文本</button>
          <button type="button" :class="{ active: importMode === 'image' }" :disabled="importing" @click="importMode = 'image'">截图</button>
        </div>

        <div class="company-shots">
          <div class="company-shots-head">
            <strong>公司介绍截图（可选）</strong>
            <span class="meta">只用于提取公司简介 / 业务主体 / 行业 / 企业性质，不写入 JD 原文</span>
          </div>
          <input
            ref="companyImageInput"
            type="file"
            accept="image/png,image/jpeg,image/webp"
            multiple
            hidden
            @change="onPickCompanyImages"
          />
          <div class="shots">
            <figure v-for="(image, index) in companyImages" :key="image.url" class="shot">
              <img :src="image.url" :alt="`公司介绍截图 ${index + 1}`" />
              <button type="button" class="shot-remove" @click="removeCompanyImage(index)">移除</button>
            </figure>
            <button
              v-if="companyImages.length < 5"
              type="button"
              class="dropzone shot-add"
              :disabled="importing"
              @click="companyImageInput?.click()"
            >
              <strong>{{ importing ? '正在识别…' : '添加公司介绍截图' }}</strong>
              <span>PNG / JPEG / WebP · 最多 5 张 · 单张 ≤5MB</span>
            </button>
          </div>
        </div>

        <p v-if="importError" class="banner danger">{{ importError }}</p>

        <template v-if="importMode === 'file'">
          <input ref="fileInput" type="file" accept=".pdf,.docx,.doc,.txt" hidden @change="onPick" />
          <button type="button" class="dropzone" :disabled="importing" @click="fileInput?.click()">
            <strong>{{ importing ? '正在导入…' : '选择 JD 文件' }}</strong>
            <span>PDF / DOCX / DOC / TXT · 单文件不超过 5MB</span>
          </button>
        </template>
        <template v-else-if="importMode === 'text'">
          <textarea v-model="importText" rows="6" placeholder="把招聘 JD 粘贴到这里…" />
          <div class="import-actions">
            <button type="button" class="btn primary" :disabled="importing" @click="importPasted">
              {{ importing ? '导入中…' : '导入并解析' }}
            </button>
            <button type="button" class="btn ghost" :disabled="importing" @click="importText = ''; cancelImages()">取消</button>
          </div>
        </template>
        <template v-else>
          <input
            ref="imageInput"
            type="file"
            accept="image/png,image/jpeg,image/webp"
            multiple
            hidden
            @change="onPickImages"
          />
          <div class="shots">
            <figure v-for="(image, index) in importImages" :key="image.url" class="shot">
              <img :src="image.url" :alt="`JD 截图 ${index + 1}`" />
              <button type="button" class="shot-remove" @click="removeImage(index)">移除</button>
            </figure>
            <button
              v-if="importImages.length < 5"
              type="button"
              class="dropzone shot-add"
              :disabled="importing"
              @click="imageInput?.click()"
            >
              <strong>{{ importing ? '正在识别…' : '添加岗位 JD 截图' }}</strong>
              <span>PNG / JPEG / WebP · 最多 5 张 · 单张 ≤5MB</span>
            </button>
          </div>
          <div class="import-actions">
            <button
              type="button"
              class="btn primary"
              :disabled="importing || !importImages.length"
              @click="importScreenshots"
            >
              {{ importing ? '识别中…' : '导入并解析' }}
            </button>
            <button type="button" class="btn ghost" :disabled="importing" @click="cancelImages">取消</button>
          </div>
        </template>
      </section>

      <div class="filters">
        <input
          v-model="filters.keyword"
          type="search"
          placeholder="搜索岗位名或公司"
          @keyup.enter="search"
        />
        <select v-model="filters.status" @change="search">
          <option value="">全部状态</option>
          <option value="SAVED">待跟进</option>
          <option value="APPLIED">已投递</option>
          <option value="INTERVIEWING">面试中</option>
          <option value="OFFERED">录用</option>
          <option value="REJECTED">淘汰</option>
        </select>
        <input v-model="filters.city" type="search" placeholder="城市（精确）" @keyup.enter="search" />
        <button type="button" class="btn ghost" @click="search">查询</button>
        <button type="button" class="btn ghost" @click="reset">重置</button>
      </div>

      <div v-if="error" class="banner danger">{{ error }}</div>
      <div v-else-if="notice" class="banner success">{{ notice }}</div>

      <Transition name="bulk">
        <div v-if="selected.length" class="bulk" role="status" aria-live="polite">
          <span>已选 {{ selected.length }} 个岗位</span>
          <div class="bulk-actions">
            <template v-if="batchConfirm">
              <button type="button" class="link danger" @click="removeSelected">确认删除</button>
              <button type="button" class="link" @click="batchConfirm = false">取消</button>
            </template>
            <button v-else type="button" class="link danger" @click="batchConfirm = true">批量删除</button>
          </div>
        </div>
      </Transition>

      <section v-if="loading" class="skeleton">
        <div class="skeleton-row" />
        <div class="skeleton-row" />
      </section>

      <EmptyState
        v-else-if="!items.length"
        title="还没有岗位"
        hint="导入 PDF / DOCX / DOC / TXT、粘贴 JD 文本或上传截图；解析完成后可发起简历匹配。"
        action-label="导入 JD"
        @action="importOpen = true"
      />

      <template v-else>
        <ul class="list">
          <li v-for="item in items" :key="item.id" class="row">
            <input
              type="checkbox"
              class="check"
              :checked="selected.includes(item.id)"
              :aria-label="`选择 ${title(item)}`"
              @change="toggleItem(item.id)"
            />
            <div class="row-main" @click="openDetail(item)">
              <div class="row-title-line">
                <strong class="row-title">{{ title(item) }}</strong>
                <span v-if="item.sourceType === 'MANUAL'" class="tag">手动录入</span>
                <span class="status" :class="PARSE_TONE[item.parseStatus]">
                  {{ PARSE_TEXT[item.parseStatus] ?? item.parseStatus }}
                </span>
                <span class="status" :class="STATUS_TONE[item.status]">
                  {{ STATUS_TEXT[item.status] ?? item.status }}
                </span>
              </div>
              <p class="row-meta">{{ meta(item) }}</p>
              <p v-if="item.remark" class="row-remark">备注：{{ item.remark }}</p>
              <div v-if="remarkEditingId === item.id" class="remark-editor" @click.stop>
                <input
                  v-model="remarkDraft"
                  type="text"
                  maxlength="200"
                  placeholder="如：一面 / 二面、简历淘汰 / 面试淘汰"
                  @keyup.enter="saveRemark(item)"
                />
                <button type="button" class="link" :disabled="savingRemark" @click="saveRemark(item)">
                  {{ savingRemark ? '保存中…' : '保存' }}
                </button>
                <button type="button" class="link" @click="cancelRemark">取消</button>
              </div>
              <p v-if="item.parseStatus === 'FAILED'" class="row-error">
                解析失败，可重试；已重试 {{ item.retryCount }} 次
              </p>
            </div>
            <div class="row-actions">
              <template v-if="deletingId === item.id">
                <button type="button" class="link danger" @click="remove(item)">确认删除</button>
                <button type="button" class="link" @click="deletingId = null">取消</button>
              </template>
              <template v-else>
                <button
                  v-if="item.parseStatus === 'FAILED' || item.parseStatus === 'PENDING'"
                  type="button"
                  class="link"
                  :disabled="retryingId === item.id"
                  @click="retry(item)"
                >
                  {{ retryingId === item.id ? '触发中…' : item.parseStatus === 'FAILED' ? '重试解析' : '开始解析' }}
                </button>
                <button type="button" class="link" @click="startRemark(item)">
                  {{ item.remark ? '改备注' : '备注' }}
                </button>
                <button type="button" class="link" @click="openDetail(item)">详情</button>
                <button type="button" class="link danger" @click="deletingId = item.id">删除</button>
              </template>
            </div>
          </li>
        </ul>

        <div class="bulk-select">
          <label>
            <input type="checkbox" :checked="allSelected" @change="toggleAll" />
            全选本页
          </label>
          <span class="updated">最近更新 {{ formatTime(items[0]?.updatedAt ?? '') }}</span>
        </div>
      </template>

      <footer v-if="total > size" class="pager">
        <span>共 {{ total }} 个岗位 · 第 {{ page }} / {{ pages }} 页</span>
        <div class="pager-actions">
          <button type="button" class="btn ghost" :disabled="page <= 1" @click="go(-1)">上一页</button>
          <button type="button" class="btn ghost" :disabled="page >= pages" @click="go(1)">下一页</button>
        </div>
      </footer>
    </template>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.page-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: var(--space-3);
}

.lead {
  margin: 0;
  color: var(--text-2);
  font-size: 13.5px;
}

.import {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: var(--space-5);
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
}

.import-switch {
  display: flex;
  gap: var(--space-2);
}

.import-switch button {
  padding: 3px 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-tag);
  background: var(--surface);
  color: var(--text-3);
  font-size: 12px;
}

.import-switch button.active {
  border-color: var(--primary);
  color: var(--primary);
  background: var(--primary-soft);
}

.dropzone {
  display: flex;
  flex-direction: column;
  gap: 4px;
  align-items: center;
  padding: var(--space-5);
  border: 1px dashed var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface-muted);
  color: var(--text-2);
  font-size: 13px;
}

.dropzone span {
  color: var(--text-3);
  font-size: 12px;
}

.dropzone:hover:not(:disabled) {
  border-color: var(--primary);
  color: var(--primary);
}

.import textarea {
  width: 100%;
  resize: vertical;
  padding: var(--space-3);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface);
  color: var(--text);
  font-family: var(--font-sans);
  font-size: 13px;
}

.import-actions {
  display: flex;
  gap: var(--space-2);
}

.head-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.merge-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: var(--space-3);
}

.merge-grid label {
  display: flex;
  flex-direction: column;
  gap: 4px;
  color: var(--text-3);
  font-size: var(--fs-overline);
  font-weight: 500;
  letter-spacing: 0.04em;
}

.merge-grid select {
  height: 34px;
  padding: 0 var(--space-3);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface);
  color: var(--text);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
}

.shots {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
  gap: var(--space-2);
}

.company-shots {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding: var(--space-3);
  border: 1px dashed var(--border);
  border-radius: var(--radius-card);
  background: var(--surface-muted);
}

.company-shots-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--space-2);
}

.shot {
  position: relative;
  margin: 0;
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
  overflow: hidden;
  background: var(--surface-muted);
}

.shot img {
  display: block;
  width: 100%;
  height: 140px;
  object-fit: cover;
}

.shot-remove {
  position: absolute;
  top: 4px;
  right: 4px;
  padding: 1px 6px;
  border: 1px solid var(--border);
  border-radius: var(--radius-tag);
  background: var(--surface);
  color: var(--danger);
  font-size: 12px;
}

.shot-add {
  height: 140px;
  justify-content: center;
  padding: var(--space-3);
}

.filters {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.filters input,
.filters select {
  height: 34px;
  padding: 0 var(--space-3);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface);
  color: var(--text);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
}

.filters input:focus-visible,
.filters select:focus-visible,
.import textarea:focus-visible,
.remark-editor input:focus-visible {
  outline: 1px solid var(--primary);
  outline-offset: 0;
  box-shadow: 0 0 0 3px var(--primary-soft);
}

.filters input {
  min-width: 160px;
}

.bulk {
  position: fixed;
  left: 50%;
  bottom: var(--space-5);
  z-index: 30;
  transform: translateX(-50%);
  display: flex;
  align-items: center;
  gap: var(--space-4);
  max-width: calc(100vw - var(--space-6));
  padding: var(--space-2) var(--space-4);
  border: 1px solid var(--border-strong);
  border-radius: 999px;
  background: var(--surface);
  box-shadow: var(--shadow-hover);
  color: var(--text);
  font-size: 12.5px;
  white-space: nowrap;
}

.bulk-enter-active,
.bulk-leave-active {
  transition: opacity 0.18s ease, transform 0.18s ease;
}

.bulk-enter-from,
.bulk-leave-to {
  opacity: 0;
  transform: translateX(-50%) translateY(10px);
}

@media (prefers-reduced-motion: reduce) {
  .bulk-enter-active,
  .bulk-leave-active {
    transition: none;
  }
}

.bulk-actions {
  display: flex;
  gap: var(--space-3);
}

.list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  overflow: hidden;
}

.row {
  display: grid;
  grid-template-columns: 20px 1fr auto;
  align-items: center;
  gap: var(--space-3);
  padding: 12px 20px;
  border-bottom: 1px solid var(--border);
  transition: background var(--dur-1) var(--ease);
}

.row:last-child {
  border-bottom: none;
}

.row:hover {
  background: var(--surface-muted);
}

.check {
  margin: 0;
}

.row-main {
  cursor: pointer;
  min-width: 0;
}

.row-title-line {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex-wrap: wrap;
}

.row-title {
  font-size: 13.5px;
  font-weight: 500;
}

.row-meta {
  margin: 3px 0 0;
  font-size: 12px;
  color: var(--text-3);
}

.row-error {
  margin: 3px 0 0;
  font-size: 12px;
  color: var(--danger);
}

.row-remark {
  margin: 3px 0 0;
  font-size: 12px;
  color: var(--text-2);
}

.remark-editor {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  margin-top: 6px;
}

.remark-editor input {
  flex: 1;
  min-width: 0;
  max-width: 420px;
  padding: 4px var(--space-2);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface);
  color: var(--text);
  font-family: var(--font-sans);
  font-size: 12px;
}

.row-actions {
  display: flex;
  gap: var(--space-3);
  white-space: nowrap;
}

.bulk-select {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  color: var(--text-3);
}

.bulk-select label {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  cursor: pointer;
}

.pager-actions {
  display: flex;
  gap: var(--space-2);
}

@media (max-width: 760px) {
  .page-head,
  .bulk-select {
    flex-direction: column;
    align-items: flex-start;
  }

  .row {
    grid-template-columns: 20px 1fr;
  }

  .row-actions {
    grid-column: 1 / -1;
  }
}
</style>
