<script setup lang="ts">
/**
 * Offer 决策（F6）：录入 / 文本图片提取 / 保留淘汰分组 / 固定维度对比 / 前景分析。
 * 对比矩阵的行由后端固定返回，前端只按顺序渲染，保证同一行永远比同一项。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  analyzeOffer,
  createOffer,
  deleteOffer,
  extractOffer,
  getOffer,
  getOfferComparison,
  listOffers,
  updateOffer,
  type Offer,
  type OfferComparison,
  type OfferDetail,
  type OfferGroup,
} from '@/api/offers'
import { listCompanies, listJobPositions, type Company, type JobPositionListItem } from '@/api/jobs'
import { listJobApplications, type JobApplicationListItem } from '@/api/applications'
import EmptyState from '@/components/EmptyState.vue'
import SegmentedTabs from '@/components/SegmentedTabs.vue'
import { formatDateTime } from '@/utils/format'
import {
  emptyOfferForm,
  extractionToForm,
  formToPayload,
  groupText,
  offerToForm,
  salaryText,
  type OfferFormState,
} from '@/utils/offer'

const route = useRoute()
const router = useRouter()
const tab = ref<'list' | 'compare'>('list')
const TABS = [
  { key: 'list', label: 'Offer 列表' },
  { key: 'compare', label: '保留组对比' },
]
const offers = ref<Offer[]>([])
const total = ref(0)
const page = ref(1)
const size = 20
const groupFilter = ref<OfferGroup | ''>('')
const loading = ref(true)
const error = ref('')
const notice = ref('')
const companies = ref<Company[]>([])
const jobs = ref<JobPositionListItem[]>([])
const applications = ref<JobApplicationListItem[]>([])

const formOpen = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const form = reactive<OfferFormState>(emptyOfferForm())
const extractText = ref('')
const extractFile = ref<File | null>(null)
const extractInput = ref<HTMLInputElement | null>(null)
const extracting = ref(false)

const detailId = ref<number | null>(null)
const detail = ref<OfferDetail | null>(null)
const detailLoading = ref(false)
const analyzing = ref(false)
const webSearch = ref(false)
const deletingId = ref<number | null>(null)
const movingId = ref<number | null>(null)

const comparison = ref<OfferComparison | null>(null)
const comparisonLoading = ref(false)

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
const keepCount = computed(() => offers.value.filter((item) => item.group === 'KEEP').length)
const formTitle = computed(() => (editingId.value ? '编辑 Offer' : '新增 Offer'))

const TENDENCY_TEXT: Record<string, string> = {
  ACCEPT: '值得接受',
  CONFIRM: '需要确认',
  DECLINE: '建议放弃',
}
const TENDENCY_TONE: Record<string, string> = {
  ACCEPT: 'success',
  CONFIRM: 'warning',
  DECLINE: 'danger',
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const result = await listOffers({ page: page.value, size, group: groupFilter.value || undefined })
    offers.value = result.items
    total.value = result.total
    error.value = ''
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadOptions(): Promise<void> {
  try {
    const [companyPage, jobPage, applicationPage] = await Promise.all([
      listCompanies('', 100),
      listJobPositions({ page: 1, size: 100 }),
      listJobApplications({ page: 1, size: 100 }),
    ])
    companies.value = companyPage.items
    jobs.value = jobPage.items
    applications.value = applicationPage.items
  } catch {
    // 选项加载失败不阻断列表；保存时会提示未选择公司/岗位
  }
}

function search(): void {
  page.value = 1
  void load()
}

function reset(): void {
  groupFilter.value = ''
  search()
}

function go(delta: number): void {
  const next = page.value + delta
  if (next < 1 || next > pages.value) {
    return
  }
  page.value = next
  void load()
}

function openCreate(): void {
  Object.assign(form, emptyOfferForm())
  editingId.value = null
  extractText.value = ''
  extractFile.value = null
  formOpen.value = true
  error.value = ''
  notice.value = ''
}

/** 命令面板快捷动作（?new=1）：切回列表并打开新增表单，随后清掉标记。 */
function consumeNewQuery(): void {
  if (route.query.new !== '1') {
    return
  }
  tab.value = 'list'
  openCreate()
  const nextQuery = { ...route.query }
  delete nextQuery.new
  void router.replace({ path: '/offers', query: nextQuery })
}

function openEdit(offer: Offer): void {
  Object.assign(form, offerToForm(offer))
  editingId.value = offer.id
  extractText.value = ''
  extractFile.value = null
  formOpen.value = true
  detailId.value = null
  error.value = ''
  notice.value = ''
}

function closeForm(): void {
  formOpen.value = false
  editingId.value = null
}

function invalidNumber(value: string | number, min: number, max: number): boolean {
  const raw = String(value).trim()
  if (!raw) {
    return false
  }
  const parsed = Number(raw)
  return !Number.isFinite(parsed) || parsed < min || parsed > max
}

async function save(): Promise<void> {
  if (!form.companyId && !form.jobPositionId) {
    error.value = '公司与岗位至少选择一个'
    return
  }
  if (invalidNumber(form.monthlySalary, 0, 10_000_000)
    || invalidNumber(form.baseSalary, 0, 10_000_000)) {
    error.value = '月薪 / 底薪需在 0 - 10000000 元之间'
    return
  }
  if (invalidNumber(form.performanceRatio, 0, 100)) {
    error.value = '绩效占比需在 0 - 100 之间'
    return
  }
  saving.value = true
  error.value = ''
  try {
    const payload = formToPayload(form)
    if (editingId.value) {
      await updateOffer(editingId.value, payload)
      notice.value = 'Offer 已更新'
    } else {
      await createOffer(payload)
      notice.value = 'Offer 已保存'
    }
    closeForm()
    await load()
    if (tab.value === 'compare') {
      await loadComparison()
    }
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败'
  } finally {
    saving.value = false
  }
}

function pickExtractFile(event: Event): void {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) {
    return
  }
  if (!['image/png', 'image/jpeg', 'image/webp'].includes(file.type)) {
    error.value = '仅支持 PNG / JPEG / WEBP 图片'
    return
  }
  if (file.size > 5 * 1024 * 1024) {
    error.value = '图片不能超过 5MB'
    return
  }
  extractFile.value = file
  error.value = ''
}

async function extract(): Promise<void> {
  if (!extractText.value.trim() && !extractFile.value) {
    error.value = '请粘贴 Offer 文本或选择截图'
    return
  }
  extracting.value = true
  error.value = ''
  notice.value = ''
  try {
    const result = await extractOffer({
      text: extractText.value.trim() || undefined,
      file: extractFile.value ?? undefined,
    })
    Object.assign(form, extractionToForm(result, form))
    const company = companies.value.find((item) => item.name === result.companyName?.trim())
    if (company) {
      form.companyId = String(company.id)
    }
    const job = jobs.value.find((item) => item.title === result.jobPositionTitle?.trim())
    if (job) {
      form.jobPositionId = String(job.id)
      if (job.companyId) {
        form.companyId = String(job.companyId)
      }
    }
    const matched = Boolean(company || job)
    notice.value = matched
      ? '已提取字段并匹配到已有公司 / 岗位，请核对后保存'
      : '已提取字段；公司 / 岗位未匹配，请手动选择后保存'
    extractText.value = ''
    extractFile.value = null
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '提取失败'
  } finally {
    extracting.value = false
  }
}

async function move(offer: Offer, group: OfferGroup): Promise<void> {
  movingId.value = offer.id
  error.value = ''
  try {
    await updateOffer(offer.id, { group })
    notice.value = group === 'KEEP' ? '已移入保留组' : '已移入淘汰组'
    await load()
    if (tab.value === 'compare') {
      await loadComparison()
    }
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '移动失败'
  } finally {
    movingId.value = null
  }
}

async function remove(offer: Offer): Promise<void> {
  error.value = ''
  try {
    await deleteOffer(offer.id)
    deletingId.value = null
    if (detailId.value === offer.id) {
      detailId.value = null
      detail.value = null
    }
    if (offers.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    notice.value = 'Offer 已删除'
    await load()
    if (tab.value === 'compare') {
      await loadComparison()
    }
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '删除失败'
  }
}

async function toggleDetail(offer: Offer): Promise<void> {
  if (detailId.value === offer.id) {
    detailId.value = null
    detail.value = null
    return
  }
  detailId.value = offer.id
  detail.value = null
  detailLoading.value = true
  error.value = ''
  try {
    detail.value = await getOffer(offer.id)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '详情加载失败'
  } finally {
    detailLoading.value = false
  }
}

async function runAnalysis(): Promise<void> {
  if (!detailId.value) {
    return
  }
  analyzing.value = true
  error.value = ''
  try {
    const result = await analyzeOffer(detailId.value, webSearch.value)
    if (detail.value) {
      detail.value = { ...detail.value, analysis: result }
    }
    notice.value = '分析完成，结果已保存'
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '分析失败'
  } finally {
    analyzing.value = false
  }
}

async function loadComparison(): Promise<void> {
  comparisonLoading.value = true
  try {
    comparison.value = await getOfferComparison()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '对比加载失败'
  } finally {
    comparisonLoading.value = false
  }
}

async function switchTab(next: 'list' | 'compare'): Promise<void> {
  tab.value = next
  if (next === 'compare') {
    await loadComparison()
  }
}

function onTabChange(value: string): void {
  if (value === 'list' || value === 'compare') {
    void switchTab(value)
  }
}

function jobLabel(offer: Offer): string {
  return [offer.companyName, offer.jobPositionTitle].filter(Boolean).join(' · ') || '公司 / 岗位未填写'
}

watch(() => route.query.new, consumeNewQuery)

onMounted(() => {
  consumeNewQuery()
  void loadOptions()
  void load()
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <p class="lead">
        记录多个 Offer 的薪资、五险一金与福利，保留组最多 4 个参与同维度对比；前景分析默认只基于你提供的资料。
      </p>
      <button
        type="button"
        class="btn"
        :class="formOpen || detailId !== null || (!loading && !offers.length) ? 'ghost' : 'primary'"
        @click="openCreate"
      >
        新增 Offer
      </button>
    </header>

    <SegmentedTabs :model-value="tab" :tabs="TABS" @update:model-value="onTabChange" />

    <div v-if="error" class="banner danger">{{ error }}</div>
    <div v-else-if="notice" class="banner success">{{ notice }}</div>

    <template v-if="tab === 'list'">
      <section v-if="formOpen" class="form-card">
        <div class="card-head form-head">
          <h2 class="card-title">{{ formTitle }}</h2>
          <span class="meta">字段留空会按「未填写」参与对比；更新时清空即删除该字段。</span>
        </div>

        <section class="extract">
          <div class="extract-head">
            <strong>从文本 / 图片提取</strong>
            <span class="meta">提取只填充表单，不会直接保存</span>
          </div>
          <textarea
            v-model="extractText"
            class="textarea"
            rows="3"
            placeholder="粘贴 Offer 文本，如：字节跳动 Java 后端，月薪 30K，双休，年终 3 个月…"
          />
          <div class="extract-actions">
            <input
              ref="extractInput"
              type="file"
              accept="image/png,image/jpeg,image/webp"
              hidden
              @change="pickExtractFile"
            />
            <button type="button" class="btn ghost" @click="extractInput?.click()">
              {{ extractFile ? extractFile.name : '选择截图' }}
            </button>
            <button type="button" class="btn ghost" :disabled="extracting" @click="extract">
              {{ extracting ? '提取中…' : '提取字段' }}
            </button>
            <button v-if="extractFile" type="button" class="link" @click="extractFile = null">
              移除截图
            </button>
          </div>
        </section>

        <div class="form-section">
          <h3 class="section-title">基础信息</h3>
          <div class="form-grid">
            <label class="field">
              <span class="field-label">公司</span>
              <select v-model="form.companyId" class="select">
                <option value="">未选择</option>
                <option v-for="item in companies" :key="item.id" :value="String(item.id)">
                  {{ item.name }}
                </option>
              </select>
            </label>
            <label class="field">
              <span class="field-label">岗位</span>
              <select v-model="form.jobPositionId" class="select">
                <option value="">未选择</option>
                <option v-for="item in jobs" :key="item.id" :value="String(item.id)">
                  {{ item.title }}{{ item.companyName ? ` · ${item.companyName}` : '' }}
                </option>
              </select>
            </label>
            <label class="field">
              <span class="field-label">关联投递（可选）</span>
              <select v-model="form.applicationId" class="select">
                <option value="">不关联</option>
                <option v-for="item in applications" :key="item.id" :value="String(item.id)">
                  {{ item.companyName || '公司未填' }} · {{ item.jobTitle || '岗位未填' }} ·
                  {{ item.appliedAt.slice(0, 10) }}
                </option>
              </select>
            </label>
            <label class="field">
              <span class="field-label">分组</span>
              <select v-model="form.group" class="select">
                <option value="KEEP">保留组</option>
                <option value="DROP">淘汰组</option>
              </select>
            </label>
          </div>
        </div>

        <div class="form-section">
          <h3 class="section-title">薪资与保障</h3>
          <div class="form-grid">
            <label class="field">
              <span class="field-label">月薪（元/月）</span>
              <input v-model="form.monthlySalary" class="input" type="number" min="0" placeholder="30000" />
            </label>
            <label class="field">
              <span class="field-label">底薪（元/月）</span>
              <input v-model="form.baseSalary" class="input" type="number" min="0" placeholder="24000" />
            </label>
            <label class="field">
              <span class="field-label">绩效占比（%）</span>
              <input v-model="form.performanceRatio" class="input" type="number" min="0" max="100" placeholder="20" />
            </label>
            <label class="field">
              <span class="field-label">五险一金基数</span>
              <input v-model="form.socialInsuranceBase" class="input" placeholder="如 12000 或 按最低基数" />
            </label>
            <label class="field">
              <span class="field-label">五险一金比例</span>
              <input v-model="form.socialInsuranceRatio" class="input" placeholder="如 10.5%" />
            </label>
            <label class="field">
              <span class="field-label">公积金基数</span>
              <input v-model="form.housingFundBase" class="input" placeholder="如 12000" />
            </label>
            <label class="field">
              <span class="field-label">公积金比例</span>
              <input v-model="form.housingFundRatio" class="input" placeholder="如 12%" />
            </label>
          </div>
        </div>

        <div class="form-section">
          <h3 class="section-title">工作节奏与奖金</h3>
          <div class="form-grid">
            <label class="field">
              <span class="field-label">是否双休</span>
              <select v-model="form.twoDayWeekend" class="select">
                <option value="UNSET">未填写</option>
                <option value="YES">双休</option>
                <option value="NO">非双休</option>
              </select>
            </label>
            <label class="field">
              <span class="field-label">上下班时间</span>
              <input v-model="form.workHours" class="input" placeholder="如 10:00-19:00" />
            </label>
            <label class="field">
              <span class="field-label">年终奖</span>
              <input v-model="form.annualBonus" class="input" placeholder="如 3 个月" />
            </label>
            <label class="field">
              <span class="field-label">季度奖</span>
              <input v-model="form.quarterlyBonus" class="input" placeholder="如 0.5 个月" />
            </label>
          </div>
        </div>

        <div class="form-section">
          <h3 class="section-title">福利与备注</h3>
          <div class="form-grid">
            <label class="field wide">
              <span class="field-label">福利（用逗号分隔）</span>
              <input v-model="form.benefits" class="input" placeholder="餐补、房补、免费班车" />
            </label>
            <label class="field wide">
              <span class="field-label">各项补贴（用逗号分隔）</span>
              <input v-model="form.allowances" class="input" placeholder="交通补贴、通讯补贴" />
            </label>
            <label class="field wide">
              <span class="field-label">备注</span>
              <input v-model="form.remark" class="input" maxlength="500" placeholder="如：团队氛围、面试感受、待确认事项" />
            </label>
          </div>
        </div>

        <div class="form-section">
          <h3 class="section-title">决策快照</h3>
          <div class="form-grid">
            <label class="field wide">
              <span class="field-label">当时看重什么（决策依据快照）</span>
              <input
                v-model="form.decisionPriorities"
                class="input"
                maxlength="1000"
                placeholder="如：薪资、稳定性、通勤、成长空间"
              />
            </label>
            <label class="field wide">
              <span class="field-label">最终选择及原因</span>
              <input
                v-model="form.finalChoiceReason"
                class="input"
                maxlength="1000"
                placeholder="如：选了 A，薪资更高且通勤更短"
              />
            </label>
            <label class="field inline wide">
              <input v-model="form.finalChoice" type="checkbox" class="checkbox" />
              <span class="inline-text">标记为最终选择（全局只保留一个）</span>
            </label>
          </div>
        </div>

        <div class="form-actions">
          <button type="button" class="btn primary" :disabled="saving" @click="save">
            {{ saving ? '保存中…' : '保存 Offer' }}
          </button>
          <button type="button" class="btn ghost" @click="closeForm">取消</button>
        </div>
      </section>

      <div class="filters">
        <select v-model="groupFilter" class="select filter-group" aria-label="分组筛选" @change="search">
          <option value="">全部分组</option>
          <option value="KEEP">保留组</option>
          <option value="DROP">淘汰组</option>
        </select>
        <span class="hint numeric">当前页保留组 {{ keepCount }} / 4</span>
        <button type="button" class="btn ghost" @click="search">查询</button>
        <button type="button" class="btn quiet" @click="reset">重置</button>
      </div>

      <section v-if="loading" class="skeleton">
        <div class="skeleton-row" />
        <div class="skeleton-row" />
      </section>

      <EmptyState
        v-else-if="!offers.length"
        title="还没有 Offer"
        hint="录入公司、岗位与薪资条款，或粘贴 Offer 文本 / 截图自动提取；保留组最多 4 个参与对比。"
        action-label="新增 Offer"
        @action="openCreate"
      />

      <template v-else>
        <section class="offer-sheet">
          <div class="list-head" aria-hidden="true">
            <span>Offer</span>
            <span class="head-actions-cell">操作</span>
          </div>
          <ul class="list">
            <li v-for="item in offers" :key="item.id" class="offer-row">
              <div class="offer-main">
                <div class="row-title-line">
                  <strong class="row-title">{{ jobLabel(item) }}</strong>
                  <span class="status" :class="item.group === 'KEEP' ? 'success' : 'muted'">
                    {{ groupText(item.group) }}
                  </span>
                  <span v-if="item.finalChoice" class="tag success">最终选择</span>
                </div>
                <p class="row-salary">{{ salaryText(item) }}</p>
                <p class="row-meta">
                  双休：{{ item.twoDayWeekend == null ? '未填写' : item.twoDayWeekend ? '是' : '否' }}
                  · 更新时间 {{ formatDateTime(item.updatedAt) }}
                </p>
                <p v-if="item.decisionPriorities" class="row-remark">
                  当时看重：{{ item.decisionPriorities }}
                </p>
                <p v-if="item.finalChoice && item.finalChoiceReason" class="row-remark">
                  最终选择：{{ item.finalChoiceReason }}
                </p>
                <p v-if="item.remark" class="row-remark">备注：{{ item.remark }}</p>
              </div>
              <div class="row-actions">
                <button type="button" class="link" @click="toggleDetail(item)">
                  {{ detailId === item.id ? '收起分析' : '分析' }}
                </button>
                <button type="button" class="link" @click="openEdit(item)">编辑</button>
                <button
                  v-if="item.group === 'KEEP'"
                  type="button"
                  class="link warning"
                  :disabled="movingId === item.id"
                  @click="move(item, 'DROP')"
                >
                  移入淘汰
                </button>
                <button
                  v-else
                  type="button"
                  class="link"
                  :disabled="movingId === item.id"
                  @click="move(item, 'KEEP')"
                >
                  移入保留
                </button>
                <template v-if="deletingId === item.id">
                  <button type="button" class="link danger" @click="remove(item)">确认删除</button>
                  <button type="button" class="link" @click="deletingId = null">取消</button>
                </template>
                <button v-else type="button" class="link danger" @click="deletingId = item.id">
                  删除
                </button>
              </div>

              <section v-if="detailId === item.id" class="analysis">
                <p v-if="detailLoading" class="hint">正在加载分析…</p>
                <template v-else>
                  <div class="analysis-actions">
                    <label class="check">
                      <input v-model="webSearch" type="checkbox" />
                      联网搜索（需当前模型支持）
                    </label>
                    <button
                      type="button"
                      class="btn"
                      :class="formOpen ? 'ghost' : 'primary'"
                      :disabled="analyzing"
                      @click="runAnalysis"
                    >
                      {{ analyzing ? '分析中…' : detail?.analysis ? '重新分析' : '生成前景分析' }}
                    </button>
                  </div>

                  <template v-if="detail?.analysis">
                    <div class="analysis-head">
                      <span class="tag" :class="TENDENCY_TONE[detail.analysis.tendency]">
                        {{ TENDENCY_TEXT[detail.analysis.tendency] ?? detail.analysis.tendency }}
                      </span>
                      <span class="meta">
                        {{ detail.analysis.basedOnProvidedMaterials ? '基于所给资料' : '已开启联网' }}
                        · {{ detail.analysis.llmProvider }} / {{ detail.analysis.llmModel }}
                      </span>
                    </div>
                    <div class="analysis-grid">
                      <div>
                        <h4>倾向理由</h4>
                        <ul>
                          <li v-for="(reason, index) in detail.analysis.reasons" :key="`r-${index}`">
                            {{ reason }}
                          </li>
                        </ul>
                      </div>
                      <div>
                        <h4>风险与待确认</h4>
                        <ul>
                          <li v-for="(risk, index) in detail.analysis.risks" :key="`k-${index}`">
                            {{ risk }}
                          </li>
                        </ul>
                      </div>
                    </div>
                    <p class="prospect">{{ detail.analysis.prospect }}</p>
                    <p v-if="detail.analysis.sources.length" class="meta">
                      来源：{{ detail.analysis.sources.join('；') }}
                    </p>
                  </template>
                  <p v-else class="hint">尚未分析。默认只基于你提供的公司与 Offer 资料，不编造外部事实。</p>
                </template>
              </section>
            </li>
          </ul>
        </section>

        <footer v-if="total > size" class="pager">
          <span>共 {{ total }} 个 Offer · 第 {{ page }} / {{ pages }} 页</span>
          <div class="pager-actions">
            <button type="button" class="btn ghost" :disabled="page <= 1" @click="go(-1)">上一页</button>
            <button type="button" class="btn ghost" :disabled="page >= pages" @click="go(1)">下一页</button>
          </div>
        </footer>
      </template>
    </template>

    <template v-else>
      <section v-if="comparisonLoading" class="skeleton">
        <div class="skeleton-row" />
      </section>
      <EmptyState
        v-else-if="!comparison || !comparison.columns.length"
        title="保留组还没有 Offer"
        hint="把想比较的 Offer 移入保留组（最多 4 个），即可按固定维度横向对比。"
        action-label="回到列表"
        @action="switchTab('list')"
      />
      <section v-else class="compare">
        <div class="compare-scroll">
          <table>
            <thead>
              <tr>
                <th class="dim">对比维度</th>
                <th v-for="column in comparison.columns" :key="column.offerId">
                  <strong>{{ column.companyName || '公司未填写' }}</strong>
                  <span>{{ column.jobPositionTitle || '岗位未填写' }}</span>
                </th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in comparison.rows" :key="row.key">
                <th class="dim">{{ row.label }}</th>
                <td v-for="(value, index) in row.values" :key="index">
                  {{ value }}
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p class="hint">缺失字段统一显示「未填写」；行顺序固定，不会因某个 Offer 缺字段而错位。</p>
      </section>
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

.hint,
.meta {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

/* ---------- 新增 / 编辑 Offer：分组纸张表单 ---------- */
.form-card {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  padding: 24px 26px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.form-head {
  margin-bottom: 0;
  align-items: baseline;
}

/* 提取区是纸张内的浅底工具带，不画第二层卡片 */
.extract {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px 18px;
  background: var(--surface-muted);
  border-radius: var(--radius-btn);
}

.extract-head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: baseline;
  gap: var(--space-2);
}

.extract-head strong {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.extract-actions {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex-wrap: wrap;
}

.form-section + .form-section {
  padding-top: 16px;
  border-top: 1px solid var(--border);
}

.section-title {
  margin: 0 0 10px;
  color: var(--text-2);
  font-size: var(--fs-sm);
  font-weight: 600;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 12px 14px;
}

.form-grid label.wide {
  grid-column: 1 / -1;
}

.form-grid label.inline {
  flex-direction: row;
  align-items: center;
  gap: 8px;
}

.checkbox {
  width: 16px;
  height: 16px;
  margin: 0;
  accent-color: var(--primary);
  cursor: pointer;
}

.inline-text {
  color: var(--text-2);
  font-size: var(--fs-sm);
}

.form-actions {
  display: flex;
  gap: var(--space-2);
}

.filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.filters .filter-group {
  width: 140px;
}

.skeleton-row {
  height: 84px;
}

/* ---------- Offer 纸张列表 ---------- */
.offer-sheet {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
  overflow: hidden;
}

.list-head,
.offer-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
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

.offer-row {
  align-items: start;
  padding-top: 16px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--border);
  transition: background var(--dur-1) var(--ease);
}

.offer-row:last-child {
  border-bottom: none;
}

.offer-row:hover {
  background: var(--surface-muted);
}

.offer-main {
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
}

/* 薪资是 Offer 列表的核心数字：宋体加重，便于横向比较 */
.row-salary {
  margin: 6px 0 0;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  line-height: 1.45;
  letter-spacing: -0.01em;
  font-variant-numeric: lining-nums tabular-nums;
}

.row-meta {
  margin: 4px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.55;
  font-variant-numeric: tabular-nums;
}

.row-remark {
  margin: 5px 0 0;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.65;
}

.row-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-3);
  justify-content: flex-end;
  max-width: 360px;
  font-size: var(--fs-sm);
  white-space: nowrap;
}

.link.warning {
  color: var(--warning);
}

/* 分析区是行内展开的浅底带，不画第二层卡片 */
.analysis {
  grid-column: 1 / -1;
  display: flex;
  flex-direction: column;
  gap: 14px;
  margin-top: 2px;
  padding: 18px 20px;
  background: var(--surface-muted);
  border-radius: var(--radius-btn);
}

.analysis-actions {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-3);
  flex-wrap: wrap;
}

.check {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  color: var(--text-2);
  font-size: var(--fs-sm);
  cursor: pointer;
}

.check input {
  width: 16px;
  height: 16px;
  margin: 0;
  accent-color: var(--primary);
}

.analysis-head {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  flex-wrap: wrap;
}

.analysis-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-4);
}

.analysis-grid h4 {
  margin: 0 0 6px;
  color: var(--text-2);
  font-size: var(--fs-sm);
  font-weight: 600;
}

.analysis-grid ul {
  margin: 0;
  padding-left: 18px;
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.8;
}

/* 前景结论：宋体引用 + 朱砂左边线，与洞察结论块一致 */
.prospect {
  margin: 0;
  max-width: var(--measure-read);
  padding: 4px 0 4px 14px;
  border-left: 2px solid var(--accent);
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 16px;
  font-weight: 500;
  line-height: 1.8;
}

.pager-actions {
  display: flex;
  gap: var(--space-2);
}

/* ---------- 保留组对比矩阵 ---------- */
.compare {
  display: flex;
  flex-direction: column;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
  overflow: hidden;
}

.compare-scroll {
  overflow-x: auto;
}

.compare table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--fs-sm);
}

.compare th,
.compare td {
  padding: 12px 18px;
  border-bottom: 1px solid var(--border);
  text-align: left;
  vertical-align: top;
}

.compare thead th {
  padding-top: 18px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--border-strong);
  color: var(--text-2);
  font-weight: 500;
  white-space: nowrap;
  vertical-align: bottom;
}

.compare thead th strong {
  display: block;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 17px;
  font-weight: 600;
  line-height: 1.45;
  letter-spacing: -0.01em;
}

.compare thead th span {
  display: block;
  margin-top: 2px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 400;
}

.compare .dim {
  width: 160px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
  white-space: nowrap;
}

.compare tbody td {
  color: var(--text);
  line-height: 1.6;
  font-variant-numeric: tabular-nums;
}

.compare tbody tr {
  transition: background var(--dur-1) var(--ease);
}

.compare tbody tr:hover {
  background: var(--surface-muted);
}

/* 首行固定为月薪：用宋体大数字突出最关键的一行 */
.compare tbody tr:first-child td {
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  letter-spacing: -0.01em;
}

.compare tbody tr:last-child th,
.compare tbody tr:last-child td {
  border-bottom: none;
}

.compare .hint {
  padding: 14px 24px 18px;
  border-top: 1px solid var(--border);
}
</style>
