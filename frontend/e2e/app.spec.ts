import { expect, test } from '@playwright/test'

/** 空列表与空模型配置，保证页面不依赖真实后端。 */
const emptyResumes = {
  code: 0,
  message: 'ok',
  data: { items: [], total: 0, page: 1, size: 20 },
}
const emptyEnvelope = { code: 0, message: 'ok', data: [] }
/** 无调用记录的 token 统计（NFR6）。 */
const emptyUsage = {
  code: 0,
  message: 'ok',
  data: {
    days: 30,
    generatedAt: '2026-11-26T10:00:00Z',
    summary: {
      calls: 0,
      successCalls: 0,
      successRate: null,
      promptTokens: 0,
      completionTokens: 0,
      totalTokens: 0,
      avgDurationMs: 0,
    },
    scenes: [],
    models: [],
    daily: [],
  },
}

test.beforeEach(async ({ page }) => {
  await page.route(/\/api\/resumes(\?|$)/, (route) => route.fulfill({ json: emptyResumes }))
  await page.route('**/api/llm/providers', (route) => route.fulfill({ json: emptyEnvelope }))
  await page.route('**/api/llm/usage**', (route) => route.fulfill({ json: emptyUsage }))
  await page.route('**/api/llm/global', (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: { defaultProviderKey: null, defaultModel: null } },
  }))
})

test('一级导航只含业务主线，设置抽屉与主题切换可用', async ({ page }) => {
  await page.goto('/resumes')

  await expect(page.getByRole('link', { name: '简历中心' })).toBeVisible()
  await expect(page.getByRole('link', { name: '模型对话', exact: true })).toBeVisible()
  await expect(page.getByText('模拟面试')).toBeVisible()
  await expect(page.getByText('模型设置')).toHaveCount(0)

  await page.getByRole('button', { name: '设置' }).click()
  await expect(page.getByRole('dialog', { name: '设置' })).toBeVisible()
  await expect(page.getByRole('tab', { name: '模型服务' })).toBeVisible()

  await page.getByRole('tab', { name: '外观' }).click()
  await page.getByRole('button', { name: /Dark/ }).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')

  await page.getByRole('button', { name: /Light/ }).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')

  // 设置抽屉四个 Tab：模型服务 / 调用统计 / 数据与本地存储 / 外观；场景绑定与提示词在 LLM 工作台
  await expect(page.getByRole('tab', { name: '调用统计', exact: true })).toBeVisible()
  await expect(page.getByRole('tab', { name: '数据与本地存储', exact: true })).toBeVisible()
  await page.getByRole('tab', { name: '调用统计', exact: true }).click()
  await expect(page.getByText('近 30 天还没有模型调用记录', { exact: false })).toBeVisible()
  await expect(page.getByRole('button', { name: '场景绑定与提示词管理在 LLM 工作台', exact: true })).toBeVisible()
})

test('设置抽屉调用统计：汇总卡片、Token 图表（90 天按周聚合）与时间窗口切换', async ({ page }) => {
  let requestedDays = ''
  await page.route('**/api/llm/usage**', (route) => {
    const url = new URL(route.request().url())
    const days = Number(url.searchParams.get('days') ?? 30)
    requestedDays = String(days)
    const daily = days === 90
      ? [
          { date: '2026-11-25', calls: 3, totalTokens: 6000 },
          { date: '2026-12-14', calls: 2, totalTokens: 3000 },
          { date: '2026-12-20', calls: 8, totalTokens: 16000 },
        ]
      : [
          { date: '2026-12-01', calls: 4, totalTokens: 8000 },
          { date: '2026-12-20', calls: 8, totalTokens: 16000 },
        ]
    return route.fulfill({
      json: {
        code: 0,
        message: 'ok',
        data: {
          days,
          generatedAt: '2026-12-20T12:00:00Z',
          summary: {
            calls: 12,
            successCalls: 11,
            successRate: 0.9167,
            promptTokens: 18000,
            completionTokens: 6000,
            totalTokens: 24000,
            avgDurationMs: 1250,
          },
          scenes: [
            { scene: 'RESUME_ANALYSIS', label: '简历分析', calls: 5, successCalls: 5, successRate: 1, totalTokens: 12000, avgDurationMs: 1500 },
            { scene: 'CHAT', label: '模型对话', calls: 7, successCalls: 6, successRate: 0.8571, totalTokens: 12000, avgDurationMs: 1050 },
          ],
          models: [{ providerKey: 'deepseek', model: 'deepseek-flash', calls: 12, totalTokens: 24000 }],
          daily,
        },
      },
    })
  })

  await page.goto('/resumes')
  await page.getByRole('button', { name: '设置' }).click()
  await page.getByRole('tab', { name: '调用统计', exact: true }).click()

  // 调用统计 Tab 抽屉加宽到 560px，其他 Tab 保持 480px
  await expect.poll(async () => (await page.locator('.drawer').boundingBox())?.width).toBe(560)
  await expect(page.getByText('每日 Token')).toBeVisible()
  await expect(page.locator('.summary-card').filter({ hasText: '调用次数' })).toContainText('12')
  await expect(page.locator('.summary-card').filter({ hasText: '成功率' })).toContainText('91.7%')
  await expect(page.locator('.summary-card').filter({ hasText: '总 Tokens' })).toContainText('24,000')
  await expect(page.locator('.summary-card').filter({ hasText: '平均耗时' })).toContainText('1.3s')
  await expect(page.locator('.bars .bar-col')).toHaveCount(30)
  await expect(page.locator('.x-axis')).toContainText('12/20')
  await expect(page.locator('.breakdown-row').filter({ hasText: '简历分析' })).toContainText('12,000')
  await expect(page.locator('.breakdown-row').filter({ hasText: 'deepseek-flash' })).toContainText('12 次调用')

  // 悬停柱状图展示当日调用与 token
  await page.locator('.bars .bar-col').last().hover()
  await expect(page.locator('.hover-info')).toContainText('12/20 · 8 次')
  await expect(page.locator('.hover-info')).toContainText('16,000 tokens')

  // 切换统计窗口为近 90 天：按周聚合为 13 根柱，悬停展示周区间与合计
  await page.getByRole('button', { name: '近 90 天' }).click()
  await expect.poll(() => requestedDays).toBe('90')
  await expect(page.getByText('每周 Token')).toBeVisible()
  await expect(page.locator('.bars .bar-col')).toHaveCount(13)
  await expect(page.locator('.x-axis')).toContainText('12/14')
  await page.locator('.bars .bar-col').last().hover()
  await expect(page.locator('.hover-info')).toContainText('12/14–12/20 · 10 次')
  await expect(page.locator('.hover-info')).toContainText('19,000 tokens')
})

test('设置抽屉数据与本地存储：记录条数、磁盘占用、刷新与错误提示', async ({ page }) => {
  let requests = 0
  let resumes = 2
  let fail = false
  await page.route('**/api/system/storage**', (route) => {
    requests += 1
    if (fail) {
      return route.fulfill({ status: 500, json: { code: 50000, message: '统计暂时不可用', data: null } })
    }
    return route.fulfill({
      json: {
        code: 0,
        message: 'ok',
        data: {
          generatedAt: '2026-12-20T12:00:00Z',
          records: [
            { key: 'resumes', group: 'CAREER', label: '简历', count: resumes },
            { key: 'job_positions', group: 'CAREER', label: '岗位', count: 4 },
            { key: 'review_sessions', group: 'REVIEW', label: '面试复盘', count: 3 },
            { key: 'chat_messages', group: 'MODEL', label: '对话消息', count: 25 },
          ],
          files: {
            totalFiles: 6,
            totalBytes: 1572864,
            categories: [
              { key: 'resumes', label: '简历原文件', fileCount: 2, totalBytes: 1048576 },
              { key: 'job-positions', label: '岗位原文件', fileCount: 1, totalBytes: 262144 },
              { key: 'reviews', label: '面试音频', fileCount: 3, totalBytes: 262144 },
            ],
          },
        },
      },
    })
  })

  await page.goto('/resumes')
  await page.getByRole('button', { name: '设置' }).click()
  await page.getByRole('tab', { name: '数据与本地存储', exact: true }).click()

  // 数据与本地存储 Tab 抽屉同样加宽到 560px
  await expect.poll(async () => (await page.locator('.drawer').boundingBox())?.width).toBe(560)
  await expect(page.locator('.summary-card').filter({ hasText: '本地文件' })).toContainText('6')
  await expect(page.locator('.summary-card').filter({ hasText: '磁盘占用' })).toContainText('1.5 MB')
  await expect(page.locator('.file-row').filter({ hasText: '简历原文件' })).toContainText('1 MB')
  await expect(page.locator('.file-row').filter({ hasText: '岗位原文件' })).toContainText('256 KB')
  await expect(page.locator('.file-row').filter({ hasText: '面试音频' })).toContainText('3 个')
  await expect(page.locator('.record-item').filter({ hasText: '简历' })).toContainText('2')
  await expect(page.locator('.panel').filter({ hasText: '面试与复盘' })).toContainText('面试复盘')
  await expect(page.locator('.panel').filter({ hasText: '模型与评测' })).toContainText('25')
  await expect(page.getByText('数据位置与备份')).toBeVisible()
  await expect(page.locator('.tips')).toContainText('STORAGE_ROOT')

  // 刷新重新请求并更新记录条数
  resumes = 5
  await page.getByRole('button', { name: '刷新' }).click()
  await expect.poll(() => requests).toBe(2)
  await expect(page.locator('.record-item').filter({ hasText: '简历' })).toContainText('5')

  // 请求失败时给出错误提示，切回外观抽屉恢复 480px
  fail = true
  await page.getByRole('button', { name: '刷新' }).click()
  await expect(page.locator('.banner.danger')).toContainText('统计暂时不可用')
  await page.getByRole('tab', { name: '外观', exact: true }).click()
  await expect.poll(async () => (await page.locator('.drawer').boundingBox())?.width).toBe(480)
})

test('简历页展示上传区与空状态', async ({ page }) => {
  await page.goto('/resumes')

  await expect(page.getByText('拖入简历文件')).toBeVisible()
  await expect(page.getByText('还没有简历')).toBeVisible()
  await expect(page.locator('input[type=file]')).toHaveAttribute('accept', '.pdf,.docx,.doc,.txt')
})

const report = {
  overallScore: 76,
  dimensions: [
    { key: 'technicalDepth', label: '技术深度', score: 82, weight: 30 },
    { key: 'projectQuality', label: '项目质量', score: 75, weight: 25 },
    { key: 'engineeringAbility', label: '工程能力', score: 70, weight: 20 },
    { key: 'expressionStructure', label: '表达结构', score: 65, weight: 15 },
    { key: 'jobMatchPotential', label: '岗位匹配潜力', score: 90, weight: 10 },
  ],
  basicInfo: {
    name: '张三',
    yearsOfExperience: 3,
    techDirection: 'Java 后端',
    currentMonthlySalary: 30000,
    expectedMonthlySalary: 40000,
  },
  strengths: [{ quote: '负责订单系统重构', comment: '有主导经验' }],
  weaknesses: [{ quote: '参与需求评审', comment: '缺少量化结果' }],
  suggestions: [{
    original: '负责订单系统重构',
    improved: '主导订单系统重构，QPS 提升 3 倍',
    reason: '量化结果更有说服力',
  }],
  careerDirections: [{
    direction: 'Java 后端开发',
    matchReason: '技能匹配',
    skillGaps: ['分布式'],
    interviewFocus: ['JVM'],
  }],
  llmProvider: 'fake',
  llmModel: 'fake-model',
}

const resume = {
  id: 1,
  fileName: '张三-Java.pdf',
  fileType: 'PDF',
  fileSize: 204800,
  analyzeStatus: 'COMPLETED',
  overallScore: 76,
  createdAt: '2026-11-12T10:00:00Z',
  updatedAt: '2026-11-12T10:00:00Z',
}

test('主链路：列表 → 报告 → 修改薪资', async ({ page }) => {
  let salaryBody: unknown = null

  await page.route(/\/api\/resumes\/1(\?|$)/, (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: resume },
  }))
  await page.route(/\/api\/resumes\/1\/analysis/, (route) => route.fulfill({
    json: {
      code: 0,
      message: 'ok',
      data: { resumeId: 1, status: 'COMPLETED', retryCount: 0, error: null, report },
    },
  }))
  await page.route(/\/api\/resumes\/1\/salary/, async (route) => {
    salaryBody = route.request().postDataJSON()
    await route.fulfill({
      json: {
        code: 0,
        message: 'ok',
        data: {
          resumeId: 1,
          status: 'COMPLETED',
          retryCount: 0,
          error: null,
          report: {
            ...report,
            basicInfo: { ...report.basicInfo, currentMonthlySalary: 25000, expectedMonthlySalary: 35000 },
          },
        },
      },
    })
  })
  await page.route(/\/api\/resumes(\?|$)/, (route) => route.fulfill({
    json: {
      code: 0,
      message: 'ok',
      data: { items: [resume], total: 1, page: 1, size: 20 },
    },
  }))

  await page.goto('/resumes')
  await expect(page.getByText('张三-Java.pdf')).toBeVisible()
  await expect(page.getByText('76')).toBeVisible()

  await page.getByText('张三-Java.pdf').click()
  await expect(page).toHaveURL(/\/resumes\/1\/report/)
  await expect(page.getByText('综合评分')).toBeVisible()
  await expect(page.getByText('技术深度')).toBeVisible()
  await expect(page.getByText('¥30,000/月')).toBeVisible()

  await page.getByRole('button', { name: '修改薪资' }).click()
  await page.getByLabel('当前月薪（元）').fill('25000')
  await page.getByLabel('期望月薪（元）').fill('35000')
  await page.getByRole('button', { name: '保存' }).click()

  await expect(page.getByText('¥25,000/月')).toBeVisible()
  expect(salaryBody).toEqual({ currentMonthlySalary: 25000, expectedMonthlySalary: 35000 })
})
