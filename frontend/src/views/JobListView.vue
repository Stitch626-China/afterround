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
import { formatDateTime } from '@/utils/format'
import { JOB_PARSE_TEXT, JOB_PARSE_TONE, JOB_STATUSES, JOB_STATUS_TEXT, JOB_STATUS_TONE } from '@/utils/job'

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

/** 命令面板快捷动作（?new=1）：切回岗位列表并打开导入面板，随后清掉标记。 */
function consumeNewQuery(): void {
  if (route.query.new !== '1') {
    return
  }
  tab.value = 'list'
  importOpen.value = true
  importError.value = ''
  const nextQuery = { ...route.query }
  delete nextQuery.new
  delete nextQuery.tab
  void router.replace({ path: '/jobs', query: nextQuery })
}

watch(() => route.query.new, consumeNewQuery)
onMounted(() => {
  consumeNewQuery()
  void load()
})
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
  delete nextQuery.new
  if (value === 'list') delete nextQuery.tab
  else nextQuery.tab = value
  if (route.query.tab === nextQuery.tab && route.query.new === undefined) return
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
          :class="importOpen || mergeOpen || (!loading && !items.length) ? 'ghost' : 'primary'"
          :disabled="importing"
          @click="importOpen = !importOpen"
        >
          {{ importOpen ? '收起导入' : '导入 JD' }}
        </button>
      </div>
    </header>

    <section v-if="mergeOpen" class="import">
      <div class="card-head panel-head">
        <h2 class="card-title">合并公司</h2>
        <span class="meta">FR5.3 · 手动合并，避免同一公司重复计数</span>
      </div>
      <div class="merge-grid">
        <label class="field">
          <span class="field-label">源公司（合并后删除）</span>
          <select v-model.number="mergeSource" class="select">
            <option :value="null" disabled>选择源公司</option>
            <option v-for="company in companyOptions" :key="company.id" :value="company.id">
              {{ company.name }}
            </option>
          </select>
        </label>
        <label class="field">
          <span class="field-label">目标公司（保留）</span>
          <select v-model.number="mergeTarget" class="select">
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
        <div class="card-head panel-head">
          <h2 class="card-title">导入 JD</h2>
          <span class="meta">解析在后台异步执行，完成后可发起简历匹配</span>
        </div>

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
          <textarea v-model="importText" class="textarea" rows="6" placeholder="把招聘 JD 粘贴到这里…" />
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
          class="input filter-keyword"
          type="search"
          placeholder="搜索岗位名或公司"
          @keyup.enter="search"
        />
        <select v-model="filters.status" class="select filter-status" @change="search">
          <option value="">全部状态</option>
          <option v-for="status in JOB_STATUSES" :key="status" :value="status">
            {{ JOB_STATUS_TEXT[status] }}
          </option>
        </select>
        <input
          v-model="filters.city"
          class="input filter-city"
          type="search"
          placeholder="城市（精确）"
          @keyup.enter="search"
        />
        <button type="button" class="btn ghost" @click="search">查询</button>
        <button type="button" class="btn quiet" @click="reset">重置</button>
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
        <section class="job-sheet">
          <div class="list-head" aria-hidden="true">
            <span />
            <span>岗位</span>
            <span class="head-actions-cell">操作</span>
          </div>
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
                  <span class="status" :class="JOB_PARSE_TONE[item.parseStatus]">
                    {{ JOB_PARSE_TEXT[item.parseStatus] ?? item.parseStatus }}
                  </span>
                  <span class="status" :class="JOB_STATUS_TONE[item.status]">
                    {{ JOB_STATUS_TEXT[item.status] ?? item.status }}
                  </span>
                </div>
                <p class="row-meta">{{ meta(item) }}</p>
                <p v-if="item.remark" class="row-remark">备注：{{ item.remark }}</p>
                <div v-if="remarkEditingId === item.id" class="remark-editor" @click.stop>
                  <input
                    v-model="remarkDraft"
                    class="input"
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
        </section>

        <div class="bulk-select">
          <label>
            <input type="checkbox" :checked="allSelected" @change="toggleAll" />
            全选本页
          </label>
          <span class="updated numeric">最近更新 {{ formatDateTime(items[0]?.updatedAt ?? '') }}</span>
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
  gap: 24px;
}

.lead {
  margin: 0;
  max-width: 680px;
  color: var(--text-2);
  font-size: var(--fs-body);
  line-height: 1.7;
}

.head-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

/* ---------- 导入 / 合并面板：独立纸张，不嵌套卡片 ---------- */
.import {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  padding: 24px 26px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.panel-head {
  margin-bottom: 0;
}

.import-switch {
  align-self: flex-start;
  display: inline-flex;
  gap: 2px;
  padding: 3px;
  border: 1px solid var(--border);
  border-radius: 999px;
  background: var(--surface-muted);
}

.import-switch button {
  height: 30px;
  padding: 0 14px;
  border: none;
  border-radius: 999px;
  background: transparent;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
  line-height: 1;
  transition: background var(--dur-1) var(--ease), color var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}

.import-switch button:hover:not(:disabled) {
  color: var(--text);
}

.import-switch button.active {
  background: var(--surface);
  color: var(--text);
  box-shadow: var(--shadow-rest), 0 0 0 1px var(--border);
}

.import-switch button:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.dropzone {
  display: flex;
  flex-direction: column;
  gap: 4px;
  align-items: center;
  justify-content: center;
  padding: 24px 20px;
  border: 1px dashed var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface-muted);
  color: var(--text-2);
  font-size: var(--fs-body);
  transition: border-color var(--dur-1) var(--ease), background var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}

.dropzone strong {
  font-size: var(--fs-body);
  font-weight: 600;
}

.dropzone span {
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.dropzone:hover:not(:disabled) {
  border-color: var(--primary);
  background: var(--surface);
  color: var(--primary);
}

.dropzone:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.import-actions {
  display: flex;
  gap: var(--space-2);
}

.merge-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-4);
  max-width: 720px;
}

.company-shots {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: 16px 18px;
  border: 1px dashed var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface-muted);
}

.company-shots-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--space-2);
}

.company-shots-head strong {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.shots {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: 10px;
}

.shot {
  position: relative;
  margin: 0;
  border: 1px solid var(--border);
  border-radius: var(--radius-btn);
  overflow: hidden;
  background: var(--surface);
}

.shot img {
  display: block;
  width: 100%;
  height: 148px;
  object-fit: cover;
}

.shot-remove {
  position: absolute;
  top: 6px;
  right: 6px;
  padding: 2px 8px;
  border: 1px solid var(--border);
  border-radius: var(--radius-tag);
  background: var(--surface);
  color: var(--danger);
  font-size: var(--fs-sm);
  line-height: 1.5;
  transition: background var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease);
}

.shot-remove:hover {
  border-color: var(--danger);
  background: var(--danger-soft);
}

.shot-add {
  height: 148px;
  padding: 12px;
}

/* ---------- 筛选栏 ---------- */
.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.filters .filter-keyword {
  flex: 1 1 240px;
  max-width: 360px;
}

.filters .filter-status {
  width: 140px;
}

.filters .filter-city {
  width: 160px;
}

/* ---------- 批量操作条 ---------- */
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
  padding: 10px 20px;
  border: 1px solid var(--border-strong);
  border-radius: 999px;
  background: var(--surface);
  box-shadow: var(--shadow-hover);
  color: var(--text);
  font-size: var(--fs-sm);
  white-space: nowrap;
}

.bulk-actions {
  display: flex;
  gap: var(--space-3);
}

.bulk-enter-active,
.bulk-leave-active {
  transition: opacity 180ms var(--ease), transform 180ms var(--ease);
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

/* ---------- 岗位纸张列表 ---------- */
.job-sheet {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
  overflow: hidden;
}

.list-head,
.row {
  display: grid;
  grid-template-columns: 18px minmax(0, 1fr) auto;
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

.check {
  width: 16px;
  height: 16px;
  margin: 0;
  accent-color: var(--primary);
  cursor: pointer;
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
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 17px;
  font-weight: 600;
  line-height: 1.45;
  letter-spacing: -0.01em;
  transition: color var(--dur-1) var(--ease);
}

.row:hover .row-title {
  color: var(--primary);
}

.row-meta {
  margin: 4px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.55;
  font-variant-numeric: tabular-nums;
}

.row-remark {
  margin: 4px 0 0;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.55;
}

.row-error {
  margin: 4px 0 0;
  color: var(--danger);
  font-size: var(--fs-sm);
  line-height: 1.55;
}

.remark-editor {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  margin-top: 10px;
}

.remark-editor .input {
  flex: 1;
  min-width: 0;
  max-width: 420px;
}

.row-actions {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  font-size: var(--fs-sm);
  white-space: nowrap;
}

.bulk-select {
  display: flex;
  justify-content: space-between;
  align-items: center;
  color: var(--text-3);
  font-size: var(--fs-sm);
}

.bulk-select label {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  cursor: pointer;
}

.bulk-select input {
  width: 15px;
  height: 15px;
  margin: 0;
  accent-color: var(--primary);
  cursor: pointer;
}

.updated {
  font-variant-numeric: tabular-nums;
}

.pager-actions {
  display: flex;
  gap: var(--space-2);
}
</style>
