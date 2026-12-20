<script setup lang="ts">
/**
 * 跨场洞察（F5）：按「归因分析 / 漏斗与渠道 / 面试明细 / 改进闭环」四个页签分组，
 * 页签写入地址 query；样本不足时只展示原始统计，不输出因果结论。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  getInsights,
  listInsightInterviewEvents,
  summarizeInsights,
  type InsightEventItem,
  type InsightsOverview,
  type InsightsSummaryResponse,
} from '@/api/insights'
import { listCompanies, type Company } from '@/api/jobs'
import { getReviewTaxonomy, type ReviewTaxonomy } from '@/api/reviews'
import EmptyState from '@/components/EmptyState.vue'
import SegmentedTabs from '@/components/SegmentedTabs.vue'
import { formatDate } from '@/utils/format'
import {
  INSIGHT_WINDOWS,
  barWidth,
  deltaText,
  failTone,
  pct,
  sampleHint,
  sampleText,
} from '@/utils/insights'
import { ACTION_STATUS_TEXT, INTERVIEW_RESULT_TEXT, ROUND_TYPE_TEXT } from '@/utils/review'

const route = useRoute()
const router = useRouter()
const TAB_KEYS = ['attribution', 'funnel', 'detail', 'improvements'] as const
type InsightTab = (typeof TAB_KEYS)[number]
const TABS = [
  { key: 'attribution', label: '归因分析' },
  { key: 'funnel', label: '漏斗与渠道' },
  { key: 'detail', label: '面试明细' },
  { key: 'improvements', label: '改进闭环' },
]
const queryTab = typeof route.query.tab === 'string' ? route.query.tab : ''
const tab = ref<string>(TAB_KEYS.includes(queryTab as InsightTab) ? queryTab : 'attribution')

const data = ref<InsightsOverview | null>(null)
const companies = ref<Company[]>([])
const loading = ref(true)
const error = ref('')
const days = ref(90)
const companyFilter = ref('')

/** AI 总结（FR5.8 可选）：为空时展示本地规则总结。 */
const aiSummary = ref<InsightsSummaryResponse | null>(null)
const aiLoading = ref(false)
const aiError = ref('')

const detailItems = ref<InsightEventItem[]>([])
const detailTotal = ref(0)
const detailPage = ref(1)
const detailSize = 8
const detailLoading = ref(false)
const detailError = ref('')
const detailResult = ref('')
const detailRoundType = ref('')
const detailTopic = ref('')
const taxonomy = ref<ReviewTaxonomy | null>(null)

const RESULT_TONE: Record<string, string> = {
  PASS: 'success',
  FAIL: 'danger',
  PENDING: 'muted',
}
const RESULT_OPTIONS = ['PASS', 'FAIL', 'PENDING']

const detailPages = computed(() => Math.max(1, Math.ceil(detailTotal.value / detailSize)))
/** 三层浏览：公司 → 岗位 → 轮次（当前页内分组，顺序沿用事件时间倒序）。 */
const detailGroups = computed(() => {
  const groups = new Map<string, { key: string; companyName: string; jobTitle: string; items: InsightEventItem[] }>()
  detailItems.value.forEach((item) => {
    const key = `${item.companyId ?? item.companyName ?? 0}-${item.jobPositionId ?? item.jobTitle ?? 0}`
    const group = groups.get(key) ?? {
      key,
      companyName: item.companyName ?? '未关联公司',
      jobTitle: item.jobTitle ?? '未命名岗位',
      items: [],
    }
    group.items.push(item)
    groups.set(key, group)
  })
  return [...groups.values()]
})

const maxLossCount = computed(() => {
  const counts = data.value?.lossTags.map((item) => item.count) ?? [1]
  return Math.max(1, ...counts)
})

async function load(): Promise<void> {
  loading.value = true
  aiSummary.value = null
  aiError.value = ''
  try {
    data.value = await getInsights({
      days: days.value,
      companyId: companyFilter.value ? Number(companyFilter.value) : null,
    })
    error.value = ''
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '加载洞察失败'
  } finally {
    loading.value = false
  }
  void loadDetail(true)
}

/** 让模型基于当前筛选的聚合结果生成总结；失败保留本地统计并提示。 */
async function summarize(): Promise<void> {
  aiLoading.value = true
  aiError.value = ''
  try {
    aiSummary.value = await summarizeInsights({
      days: days.value,
      companyId: companyFilter.value ? Number(companyFilter.value) : null,
    })
  } catch (ex) {
    aiError.value = ex instanceof Error ? ex.message : 'AI 总结失败，可继续查看本地统计'
  } finally {
    aiLoading.value = false
  }
}

async function loadDetail(reset = false): Promise<void> {
  if (reset) {
    detailPage.value = 1
  }
  detailLoading.value = true
  try {
    const result = await listInsightInterviewEvents({
      page: detailPage.value,
      size: detailSize,
      days: days.value,
      companyId: companyFilter.value ? Number(companyFilter.value) : null,
      result: detailResult.value || undefined,
      roundType: detailRoundType.value || undefined,
      topic: detailTopic.value || undefined,
    })
    detailItems.value = result.items
    detailTotal.value = result.total
    detailError.value = ''
  } catch (ex) {
    detailError.value = ex instanceof Error ? ex.message : '加载面试明细失败'
  } finally {
    detailLoading.value = false
  }
}

function goDetail(delta: number): void {
  const next = detailPage.value + delta
  if (next < 1 || next > detailPages.value) {
    return
  }
  detailPage.value = next
  void loadDetail()
}

async function loadCompanies(): Promise<void> {
  try {
    const page = await listCompanies('', 100)
    companies.value = page.items
  } catch {
    // 公司筛选失败不阻断洞察
  }
}

async function loadTaxonomy(): Promise<void> {
  try {
    taxonomy.value = await getReviewTaxonomy()
  } catch {
    // 词表加载失败时知识点筛选降级为无选项
  }
}

onMounted(() => {
  void load()
  void loadCompanies()
  void loadTaxonomy()
})

/** 页签与 URL query 双向同步：刷新、分享、浏览器前进后退都能回到当前页签。 */
watch(
  () => route.query.tab,
  (value) => {
    tab.value = typeof value === 'string' && TAB_KEYS.includes(value as InsightTab)
      ? (value as InsightTab)
      : 'attribution'
  },
)
watch(tab, (value) => {
  const nextQuery = { ...route.query }
  if (value === 'attribution') delete nextQuery.tab
  else nextQuery.tab = value
  if (route.query.tab === nextQuery.tab) return
  void router.replace({ path: '/insights', query: nextQuery })
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <p class="lead">
        只聚合已确认的复盘分析，回答三个问题：我有没有变好、为什么、下一步做什么。样本不足时只给原始统计。
      </p>
      <div class="filters">
        <select v-model.number="days" class="select filter-select" aria-label="统计窗口" @change="load">
          <option v-for="window in INSIGHT_WINDOWS" :key="window" :value="window">近 {{ window }} 天</option>
        </select>
        <select v-model="companyFilter" class="select filter-select" aria-label="公司筛选" @change="load">
          <option value="">全部公司</option>
          <option v-for="company in companies" :key="company.id" :value="String(company.id)">
            {{ company.name }}
          </option>
        </select>
        <button type="button" class="btn ghost" @click="load">刷新</button>
      </div>
    </header>

    <div v-if="error" class="banner danger">{{ error }}</div>

    <section v-if="loading" class="skeleton">
      <div class="skeleton-row" />
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </section>

    <template v-else-if="data">
      <div class="sample-grid">
        <div class="stat">
          <span>投递</span>
          <strong class="numeric">{{ data.sample.applications }}</strong>
        </div>
        <div class="stat">
          <span>面试</span>
          <strong class="numeric">{{ data.sample.interviews }}</strong>
        </div>
        <div class="stat">
          <span>已确认复盘</span>
          <strong class="numeric">{{ data.sample.confirmedReviews }}</strong>
        </div>
        <div class="stat">
          <span>Offer</span>
          <strong class="numeric">{{ data.sample.offers }}</strong>
        </div>
      </div>

      <div class="banner" :class="data.sample.sufficient ? 'success' : 'warning'">
        <strong>{{ sampleText(data.sample) }}</strong>
        <span>{{ sampleHint(data.sample) }}</span>
      </div>

      <SegmentedTabs v-model="tab" :tabs="TABS" />

      <template v-if="tab === 'attribution'">
        <section v-if="data.sample.confirmedReviews > 0" class="card summary">
          <div class="card-head">
            <h3 class="card-title">归因总结</h3>
            <div class="summary-tools">
              <span class="tag">
                {{ aiSummary ? (aiSummary.degraded ? 'AI 不可用 · 已回退本地' : 'AI 总结') : '本地规则' }}
              </span>
              <button
                type="button"
                class="btn ghost quiet"
                :disabled="aiLoading || data.sample.confirmedReviews === 0"
                @click="summarize"
              >
                {{ aiLoading ? '总结中…' : 'AI 总结' }}
              </button>
            </div>
          </div>
          <p class="summary-text">{{ aiSummary?.content ?? data.summary.content }}</p>
          <p v-if="aiSummary && !aiSummary.degraded" class="meta summary-source">
            模型：{{ aiSummary.provider }} / {{ aiSummary.model }}
          </p>
          <div v-if="aiError" class="banner danger summary-error">{{ aiError }}</div>
        </section>

        <EmptyState
          v-if="data.sample.confirmedReviews === 0"
          title="还没有可归因的复盘"
          hint="完成真实面试复盘并确认分析后，这里会按知识点、失分类型、轮次与公司聚合出跨场规律。"
          action-label="去新建复盘"
          @action="router.push('/reviews')"
        />

        <template v-else>
          <div class="insight-grid">
            <section class="card insight-card span-6">
              <div class="card-head">
                <h3 class="card-title">知识点 × 结果</h3>
                <span class="meta">失败率 = 失败 /（通过 + 失败）</span>
              </div>
              <div v-if="data.topics.length" class="metric-list">
                <div v-for="item in data.topics" :key="item.topic" class="metric-row">
                  <div class="metric-top">
                    <div class="metric-label">
                      <span class="metric-name">{{ item.label }}</span>
                      <span class="meta">
                        {{ item.interviewCount }} 场 · 通过 {{ item.passCount }} · 失败 {{ item.failCount }} ·
                        待定 {{ item.pendingCount }}
                      </span>
                    </div>
                    <div class="metric-result">
                      <strong class="metric-value numeric">{{ pct(item.failRate) }}</strong>
                      <span v-if="!item.sufficient" class="tag">样本不足</span>
                    </div>
                  </div>
                  <div class="bar">
                    <div :class="['bar-fill', failTone(item.failRate)]" :style="{ width: barWidth(item.failRate) }" />
                  </div>
                </div>
              </div>
              <p v-else class="empty-line">暂无可聚合的知识点标签。</p>
            </section>

            <section class="card insight-card span-6">
              <div class="card-head">
                <h3 class="card-title">失分类型频次</h3>
                <span class="meta">出现场数，按频次排序</span>
              </div>
              <div v-if="data.lossTags.length" class="metric-list">
                <div v-for="item in data.lossTags" :key="item.tag" class="metric-row">
                  <div class="metric-top">
                    <div class="metric-label">
                      <span class="metric-name">{{ item.label }}</span>
                      <span class="meta">最近 {{ formatDate(item.lastSeenAt) }}</span>
                    </div>
                    <strong class="metric-value numeric">{{ item.count }} 场</strong>
                  </div>
                  <div class="bar">
                    <div
                      class="bar-fill chart"
                      :style="{ width: barWidth(item.count / maxLossCount) }"
                    />
                  </div>
                </div>
              </div>
              <p v-else class="empty-line">暂无失分标签。</p>
            </section>

            <section class="card insight-card span-5">
              <div class="card-head">
                <h3 class="card-title">轮次通过率</h3>
                <span class="meta">通过率 = 通过 /（通过 + 失败）</span>
              </div>
              <div v-if="data.roundPassRates.length" class="metric-list">
                <div v-for="item in data.roundPassRates" :key="item.roundType" class="metric-row">
                  <div class="metric-top">
                    <div class="metric-label">
                      <span class="metric-name">{{ item.label }}</span>
                      <span class="meta">
                        {{ item.total }} 场 · 通过 {{ item.passCount }} · 失败 {{ item.failCount }} ·
                        待定 {{ item.pendingCount }}
                      </span>
                    </div>
                    <div class="metric-result">
                      <strong class="metric-value numeric">{{ pct(item.passRate) }}</strong>
                      <span v-if="!item.sufficient" class="tag">样本不足</span>
                    </div>
                  </div>
                  <div class="bar">
                    <div class="bar-fill success" :style="{ width: barWidth(item.passRate) }" />
                  </div>
                </div>
              </div>
              <p v-else class="empty-line">暂无面试轮次记录。</p>
            </section>

            <section class="card insight-card span-7">
              <div class="card-head">
                <h3 class="card-title">公司 / 岗位画像</h3>
                <span class="meta">常考知识点与高频失分类型（各取 Top 3）</span>
              </div>
              <div v-if="data.companyProfiles.length" class="company-list">
                <article v-for="company in data.companyProfiles" :key="company.companyId" class="company">
                  <div class="company-head">
                    <strong>{{ company.companyName }}</strong>
                    <span class="meta">
                      {{ company.interviewCount }} 场 · 通过 {{ company.passCount }} · 失败 {{ company.failCount }} ·
                      最近 {{ formatDate(company.lastInterviewAt) }}
                    </span>
                  </div>
                  <div class="tag-line">
                    <span class="tag-label">常考</span>
                    <span v-for="topic in company.topTopics" :key="topic.tag" class="tag primary">
                      {{ topic.label }} · {{ topic.count }}
                    </span>
                    <span v-if="!company.topTopics.length" class="meta">暂无标签</span>
                  </div>
                  <div class="tag-line">
                    <span class="tag-label">失分</span>
                    <span v-for="tag in company.commonLossTags" :key="tag.tag" class="tag danger">
                      {{ tag.label }} · {{ tag.count }}
                    </span>
                    <span v-if="!company.commonLossTags.length" class="meta">暂无标签</span>
                  </div>
                  <span v-if="!company.sufficient" class="tag company-sample">样本不足</span>
                </article>
              </div>
              <p v-else class="empty-line">暂无公司维度数据。</p>
            </section>

            <section class="card insight-card span-6">
              <div class="card-head">
                <h3 class="card-title">高频问题 Top 10</h3>
                <span class="meta">来自已确认复盘，可反哺下一次准备</span>
              </div>
              <ol v-if="data.topQuestions.length" class="question-list">
                <li v-for="item in data.topQuestions" :key="item.question">
                  <span class="question-text">{{ item.question }}</span>
                  <span class="meta">{{ item.askedCount }} 次 · 最近 {{ formatDate(item.lastAskedAt) }}</span>
                </li>
              </ol>
              <p v-else class="empty-line">暂无问题记录。</p>
            </section>

            <section class="card insight-card span-6">
              <div class="card-head">
                <h3 class="card-title">跨场趋势</h3>
                <span class="tag" :class="data.trend.sufficient ? 'success' : ''">
                  {{ data.trend.sufficient ? '样本充足' : '样本不足' }}
                </span>
              </div>
              <p class="meta trend-meta">
                当前窗口 {{ data.trend.currentReviews }} 份已确认复盘 vs 上一窗口
                {{ data.trend.previousReviews }} 份 · 通过率差值 {{ pct(data.trend.passRateDelta) }}
              </p>
              <div v-if="data.trend.lossTagDeltas.length" class="delta-list">
                <div v-for="item in data.trend.lossTagDeltas" :key="item.tag" class="delta-row">
                  <span>{{ item.label }}</span>
                  <span class="meta">{{ item.previousCount }} → {{ item.currentCount }}</span>
                  <strong :class="{ danger: item.delta > 0, success: item.delta < 0 }">
                    {{ deltaText(item.delta) }}
                  </strong>
                </div>
              </div>
              <p v-else class="empty-line">暂无可对比的失分类型。</p>
            </section>
          </div>
        </template>
      </template>

      <template v-else-if="tab === 'funnel'">
        <section class="card">
          <div class="card-head">
            <h3 class="card-title">投递与简历漏斗</h3>
            <span class="meta">基于所选窗口内创建的投递</span>
          </div>
          <div class="funnel">
            <div class="funnel-row">
              <span class="funnel-label">投递</span>
              <div class="funnel-track"><div class="funnel-fill f1" style="width: 100%" /></div>
              <strong class="funnel-value numeric">{{ data.funnel.applications }}</strong>
            </div>
            <div class="funnel-row">
              <span class="funnel-label">进入面试</span>
              <div class="funnel-track">
                <div class="funnel-fill f2" :style="{ width: barWidth(data.funnel.interviewRate) }" />
              </div>
              <strong class="funnel-value numeric">{{ data.funnel.interviews }}</strong>
            </div>
            <div class="funnel-row">
              <span class="funnel-label">拿到 Offer</span>
              <div class="funnel-track">
                <div class="funnel-fill f3" :style="{ width: barWidth(data.funnel.offerRate) }" />
              </div>
              <strong class="funnel-value numeric">{{ data.funnel.offers }}</strong>
            </div>
          </div>
          <p class="meta funnel-summary">
            面试邀约率 {{ pct(data.funnel.interviewRate) }} · Offer 转化率
            {{ pct(data.funnel.offerRate) }} · 淘汰 {{ data.funnel.rejected }} · 撤回
            {{ data.funnel.withdrawn }}
          </p>
          <div v-if="data.resumeFunnel.length" class="table-wrap">
            <table class="table">
              <thead>
                <tr>
                  <th>简历版本</th>
                  <th class="num">投递</th>
                  <th class="num">面试</th>
                  <th class="num">Offer</th>
                  <th class="num">邀约率</th>
                  <th class="num">通过率</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in data.resumeFunnel" :key="row.resumeId ?? 'none'">
                  <td>
                    {{ row.fileName || '未指定简历' }}
                    <span v-if="!row.sufficient" class="tag">样本不足</span>
                  </td>
                  <td class="num">{{ row.applications }}</td>
                  <td class="num">{{ row.interviews }}</td>
                  <td class="num">{{ row.offers }}</td>
                  <td class="num">{{ pct(row.interviewRate) }}</td>
                  <td class="num">{{ pct(row.passRate) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="empty-line">暂无投递记录。</p>
        </section>

        <section class="card">
          <div class="card-head">
            <h3 class="card-title">渠道 / 公司行业对比</h3>
            <span class="meta">公司行业取公司资料中的行业字段，旧数据回退公司标签首项；投递少于 5 视为样本不足</span>
          </div>
          <div class="funnel-group">
            <h4>按渠道</h4>
            <div v-if="data.channels.length" class="table-wrap">
              <table class="table">
                <thead>
                  <tr>
                    <th>渠道</th>
                    <th class="num">投递</th>
                    <th class="num">面试</th>
                    <th class="num">Offer</th>
                    <th class="num">邀约率</th>
                    <th class="num">Offer 率</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="row in data.channels" :key="`channel-${row.label}`">
                    <td>
                      {{ row.label }}
                      <span v-if="!row.sufficient" class="tag">样本不足</span>
                    </td>
                    <td class="num">{{ row.applications }}</td>
                    <td class="num">{{ row.interviews }}</td>
                    <td class="num">{{ row.offers }}</td>
                    <td class="num">{{ pct(row.interviewRate) }}</td>
                    <td class="num">{{ pct(row.offerRate) }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
            <p v-else class="empty-line">暂无渠道数据。</p>
          </div>
          <div class="funnel-group">
            <h4>按公司行业</h4>
            <div v-if="data.companyTypes.length" class="table-wrap">
              <table class="table">
                <thead>
                  <tr>
                    <th>公司行业</th>
                    <th class="num">投递</th>
                    <th class="num">面试</th>
                    <th class="num">Offer</th>
                    <th class="num">邀约率</th>
                    <th class="num">Offer 率</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="row in data.companyTypes" :key="`type-${row.label}`">
                    <td>
                      {{ row.label }}
                      <span v-if="!row.sufficient" class="tag">样本不足</span>
                    </td>
                    <td class="num">{{ row.applications }}</td>
                    <td class="num">{{ row.interviews }}</td>
                    <td class="num">{{ row.offers }}</td>
                    <td class="num">{{ pct(row.interviewRate) }}</td>
                    <td class="num">{{ pct(row.offerRate) }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
            <p v-else class="empty-line">暂无公司行业数据；可在岗位详情维护公司资料。</p>
          </div>
        </section>
      </template>

      <section v-else-if="tab === 'detail'" class="card">
        <div class="card-head">
          <h3 class="card-title">面试明细</h3>
          <span class="meta">按公司 → 岗位 → 轮次浏览，或按结果 / 轮次 / 知识点筛选</span>
        </div>
        <div class="filters detail-filters">
          <select v-model="detailResult" class="select filter-select" aria-label="结果筛选" @change="loadDetail(true)">
            <option value="">全部结果</option>
            <option v-for="result in RESULT_OPTIONS" :key="result" :value="result">
              {{ INTERVIEW_RESULT_TEXT[result] ?? result }}
            </option>
          </select>
          <select v-model="detailRoundType" class="select filter-select" aria-label="轮次类型筛选" @change="loadDetail(true)">
            <option value="">全部轮次</option>
            <option v-for="(text, key) in ROUND_TYPE_TEXT" :key="key" :value="key">{{ text }}</option>
          </select>
          <select v-model="detailTopic" class="select filter-select" aria-label="知识点筛选" @change="loadDetail(true)">
            <option value="">全部知识点</option>
            <option v-for="item in taxonomy?.topics ?? []" :key="item.key" :value="item.key">
              {{ item.label }}
            </option>
          </select>
          <button type="button" class="btn ghost" @click="loadDetail(true)">查询</button>
        </div>
        <div v-if="detailError" class="banner danger">{{ detailError }}</div>
        <div v-else-if="detailLoading" class="skeleton">
          <div class="skeleton-row" />
        </div>
        <p v-else-if="!detailItems.length" class="empty-line">所选条件下没有面试记录。</p>
        <div v-else class="detail-groups">
          <article v-for="group in detailGroups" :key="group.key" class="detail-group">
            <div class="detail-group-head">
              <strong>{{ group.companyName }}</strong>
              <span class="meta">{{ group.jobTitle }}</span>
            </div>
            <ul class="detail-rounds">
              <li v-for="item in group.items" :key="item.id" class="detail-round">
                <span class="tag">{{ ROUND_TYPE_TEXT[item.roundType] ?? item.roundType }}</span>
                <span class="round-no">第 {{ item.roundNo }} 轮</span>
                <span class="status" :class="RESULT_TONE[item.result]">
                  {{ INTERVIEW_RESULT_TEXT[item.result] ?? item.result }}
                </span>
                <span class="meta">{{ formatDate(item.interviewTime) }}</span>
                <span v-for="topic in item.topics" :key="topic.tag" class="tag primary">
                  {{ topic.label }}
                </span>
                <RouterLink v-if="item.reviewSessionId" :to="`/reviews/${item.reviewSessionId}`" class="link round-link">
                  复盘 →
                </RouterLink>
                <span v-else class="meta round-link">未复盘</span>
              </li>
            </ul>
          </article>
        </div>
        <div v-if="detailPages > 1" class="pager detail-pager">
          <button type="button" class="btn ghost quiet" :disabled="detailPage <= 1" @click="goDetail(-1)">
            上一页
          </button>
          <span class="numeric">{{ detailPage }} / {{ detailPages }}</span>
          <button
            type="button"
            class="btn ghost quiet"
            :disabled="detailPage >= detailPages"
            @click="goDetail(1)"
          >
            下一页
          </button>
        </div>
      </section>

      <section v-else class="card">
        <div class="card-head">
          <h3 class="card-title">改进闭环</h3>
          <RouterLink to="/reviews?tab=improvements" class="link">改进看板 →</RouterLink>
        </div>
        <div class="sample-grid compact">
          <div class="stat"><span>待开始</span><strong class="numeric">{{ data.improvements.todo }}</strong></div>
          <div class="stat"><span>进行中</span><strong class="numeric">{{ data.improvements.inProgress }}</strong></div>
          <div class="stat"><span>已验证</span><strong class="numeric">{{ data.improvements.verified }}</strong></div>
          <div class="stat"><span>已放弃</span><strong class="numeric">{{ data.improvements.dropped }}</strong></div>
        </div>
        <p class="meta improvement-rate">
          验证率 {{ pct(data.improvements.verificationRate) }} · 共 {{ data.improvements.total }} 条行动
        </p>
        <div v-if="data.improvements.staleActions.length" class="stale-list">
          <p class="tag-label">超过 14 天未验证</p>
          <div v-for="item in data.improvements.staleActions" :key="item.id" class="stale-row">
            <span class="stale-action">{{ item.action }}</span>
            <span class="tag">{{ ACTION_STATUS_TEXT[item.status] ?? item.status }}</span>
            <span class="meta">{{ formatDate(item.createdAt) }}</span>
          </div>
        </div>
        <p v-else class="empty-line">没有长期未验证的行动。</p>
      </section>
    </template>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.page-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-4);
}

.lead {
  margin: 0;
  max-width: 680px;
  color: var(--text-2);
}

.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.filters .filter-select {
  width: auto;
  min-width: 120px;
  height: 36px;
}

.detail-filters {
  margin-bottom: var(--space-4);
}

/* ---------- 样本指标条：一个容器 + 竖线，衬线数字 ---------- */
.sample-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
  overflow: hidden;
}

.sample-grid .stat {
  gap: 2px;
  padding: 18px 24px;
  border: 0;
  border-left: 1px solid var(--border);
  border-radius: 0;
  background: transparent;
  box-shadow: none;
}

.sample-grid .stat:first-child {
  border-left: none;
}

.sample-grid .stat span {
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
  letter-spacing: 0;
}

.sample-grid .stat strong {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 28px;
  font-weight: 600;
  line-height: 1.2;
  letter-spacing: -0.02em;
  font-variant-numeric: lining-nums tabular-nums;
}

.sample-grid.compact {
  box-shadow: none;
}

.sample-grid.compact .stat {
  padding: 14px 18px;
}

.sample-grid.compact .stat strong {
  font-size: 24px;
}

/* ---------- 归因总结：结论先行，宋体引用块 ---------- */
.summary {
  padding: 28px;
}

.summary .card-head {
  margin-bottom: 14px;
}

.summary-tools {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}

.summary-text {
  margin: 0;
  max-width: var(--measure-read);
  padding-left: 16px;
  border-left: 2px solid var(--accent);
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 500;
  line-height: 1.8;
  letter-spacing: -0.005em;
  text-wrap: pretty;
}

.summary-source {
  margin-top: 10px;
  padding-left: 18px;
}

.summary-error {
  margin-top: 14px;
}

/* ---------- 两栏 bento 分析布局 ---------- */
.insight-grid {
  display: grid;
  grid-template-columns: repeat(12, minmax(0, 1fr));
  gap: 16px;
  align-items: stretch;
}

.insight-card {
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 24px;
}

.span-5 {
  grid-column: span 5;
}

.span-6 {
  grid-column: span 6;
}

.span-7 {
  grid-column: span 7;
}

.insight-card .card-head {
  align-items: flex-start;
  margin-bottom: 12px;
}

.insight-card .card-title {
  flex: 0 0 auto;
}

.insight-card .card-head .meta {
  text-align: right;
  line-height: 1.5;
}

/* 指标行：名称与数值一行，条形独占一行；两栏宽度下不拥挤 */
.metric-list {
  display: flex;
  flex-direction: column;
}

.metric-row {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 0;
  border-bottom: 1px solid var(--border);
}

.metric-row:first-child {
  padding-top: 2px;
}

.metric-row:last-child {
  padding-bottom: 0;
  border-bottom: none;
}

.metric-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.metric-label {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  font-size: var(--fs-body);
  line-height: 1.5;
}

.metric-name {
  color: var(--text);
  font-weight: 500;
}

.metric-result {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex: 0 0 auto;
  padding-top: 1px;
}

.metric-value {
  color: var(--text);
  font-size: 15px;
  font-weight: 600;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.bar {
  height: 6px;
  border-radius: 999px;
  background: var(--bg);
  overflow: hidden;
}

.bar-fill {
  height: 100%;
  border-radius: 999px;
  transform-origin: left center;
  animation: grow-bar 640ms var(--ease) both;
}

.bar-fill.primary {
  background: var(--primary);
}

.bar-fill.danger {
  background: var(--danger);
}

.bar-fill.chart {
  background: var(--chart-1);
}

.bar-fill.warning {
  background: var(--warning);
}

.bar-fill.success {
  background: var(--success);
}

/* ---------- 公司画像 ---------- */
.company-list {
  display: flex;
  flex-direction: column;
}

.company {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px 0;
  border-top: 1px solid var(--border);
}

.company:first-child {
  padding-top: 2px;
  border-top: none;
}

.company:last-child {
  padding-bottom: 0;
}

.company-head {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.company-head strong {
  color: var(--text);
  font-size: 15px;
  font-weight: 600;
  letter-spacing: -0.01em;
}

.company-head .meta {
  font-size: var(--fs-sm);
}

.tag-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.tag-label {
  margin: 0;
  flex: 0 0 34px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-weight: 500;
}

.company-sample {
  align-self: flex-start;
}

/* ---------- 高频问题：按排名序号对齐 ---------- */
.question-list {
  list-style: none;
  counter-reset: question;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.question-list li {
  counter-increment: question;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
  padding: 11px 0;
  border-bottom: 1px solid var(--border);
  font-size: var(--fs-body);
  line-height: 1.65;
}

.question-list li:first-child {
  padding-top: 2px;
}

.question-list li:last-child {
  padding-bottom: 0;
  border-bottom: none;
}

.question-list li::before {
  content: counter(question, decimal-leading-zero);
  flex: 0 0 22px;
  padding-top: 1px;
  color: var(--text-3);
  font-size: var(--fs-sm);
  font-variant-numeric: tabular-nums;
}

.question-text {
  flex: 1;
  min-width: 0;
  color: var(--text);
  font-weight: 500;
}

.question-list .meta {
  flex: 0 0 auto;
  padding-top: 1px;
  white-space: nowrap;
}

/* ---------- 跨场趋势 ---------- */
.trend-meta {
  margin-bottom: 12px;
}

.delta-list {
  display: flex;
  flex-direction: column;
}

.delta-row {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  padding: 10px 0;
  border-top: 1px solid var(--border);
  font-size: var(--fs-body);
}

.delta-row > span:first-child {
  flex: 1 1 160px;
  color: var(--text);
  font-weight: 500;
}

.delta-row .meta {
  flex: 0 0 auto;
  font-variant-numeric: tabular-nums;
}

.delta-row strong {
  flex: 0 0 44px;
  text-align: right;
  font-size: var(--fs-body);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.danger {
  color: var(--danger);
}

.success {
  color: var(--success);
}

/* ---------- 漏斗与渠道 ---------- */
.funnel {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.funnel-row {
  display: grid;
  grid-template-columns: 88px minmax(0, 1fr) 64px;
  align-items: center;
  gap: var(--space-4);
}

.funnel-label {
  color: var(--text-2);
  font-size: var(--fs-body);
}

.funnel-track {
  height: 10px;
  border-radius: 999px;
  background: var(--bg);
  overflow: hidden;
}

.funnel-fill {
  height: 100%;
  border-radius: 999px;
  transform-origin: left center;
  animation: grow-bar 700ms var(--ease) both;
}

.funnel-fill.f1 {
  background: var(--chart-1);
}

.funnel-fill.f2 {
  background: var(--chart-2);
}

.funnel-fill.f3 {
  background: var(--chart-3);
}

.funnel-value {
  color: var(--text);
  font-size: 16px;
  font-weight: 600;
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.funnel-summary {
  margin-top: 14px;
}

.table-wrap {
  margin-top: 18px;
  overflow-x: auto;
}

.table-wrap .table td {
  vertical-align: middle;
}

.funnel-group + .funnel-group {
  margin-top: 22px;
}

.funnel-group h4 {
  margin: 0 0 10px;
  color: var(--text);
  font-size: var(--fs-h3);
  font-weight: 600;
}

/* ---------- 面试明细 ---------- */
.detail-groups {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.detail-group {
  padding-top: 20px;
  border-top: 1px solid var(--border);
}

.detail-group:first-child {
  padding-top: 0;
  border-top: none;
}

.detail-group-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--space-2);
}

.detail-group-head strong {
  color: var(--text);
  font-size: var(--fs-h2);
  font-weight: 600;
  letter-spacing: -0.01em;
}

.detail-group-head .meta {
  font-size: var(--fs-sm);
}

.detail-rounds {
  display: flex;
  flex-direction: column;
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}

.detail-round {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
  padding: 10px 0;
  border-top: 1px solid var(--border);
  color: var(--text-2);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.detail-round:first-child {
  padding-top: 6px;
  border-top: none;
}

.round-no {
  color: var(--text);
  font-weight: 500;
}

.detail-round .round-link {
  margin-left: auto;
}

.detail-pager {
  justify-content: center;
  margin-top: var(--space-5);
  padding-top: var(--space-4);
  border-top: 1px solid var(--border);
}

/* ---------- 改进闭环 ---------- */
.improvement-rate {
  margin-top: 12px;
}

.stale-list {
  display: flex;
  flex-direction: column;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px solid var(--border);
}

.stale-list > .tag-label {
  margin: 0 0 4px;
  flex: none;
}

.stale-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  padding: 10px 0;
  border-top: 1px solid var(--border);
  font-size: var(--fs-body);
}

.stale-list > .tag-label + .stale-row {
  border-top: none;
}

.stale-action {
  flex: 1 1 260px;
  color: var(--text);
  font-weight: 500;
}

/* ---------- 通用 ---------- */
.meta {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.empty-line {
  margin: 0;
  color: var(--text-3);
  font-size: var(--fs-body);
  line-height: 1.7;
}

.skeleton-row {
  height: 96px;
}

@keyframes grow-bar {
  from {
    transform: scaleX(0);
  }
  to {
    transform: scaleX(1);
  }
}
</style>
