import { expect, test, type Page } from '@playwright/test'

/**
 * 轻量版全局跳转 E2E（接口全 mock）：
 * Ctrl+K 打开面板 → 页面 / 设置 / 主题 / 快捷动作 / 提示词直达，Esc 关闭并归还焦点。
 */
const ok = (data: unknown) => ({ json: { code: 0, message: 'ok', data } })
const emptyPage = ok({ items: [], total: 0, page: 1, size: 20 })

const promptSummaries = [
  {
    key: 'resume-analysis',
    name: '简历分析',
    category: '档案',
    description: '评估简历并生成五维报告',
    outputMode: 'JSON',
    modelScope: 'SCENE',
    scene: 'RESUME_ANALYZE',
    evalScene: 'resume-analysis',
    hasEvalCorpus: true,
    affectedFunctions: ['简历分析报告'],
    placeholders: ['resumeText', 'marketDirections'],
    requiredFields: ['technicalDepth'],
    activeVersion: { versionNo: 0, source: 'BUILTIN', status: 'ACTIVE', contentHash: 'hash-0' },
    builtinVersion: 'resume-analysis-v3',
    hasDraft: false,
    updatedAt: null,
  },
  {
    key: 'review-analyze',
    name: '复盘分析',
    category: '复盘',
    description: '从转写还原问答与行动',
    outputMode: 'TEXT',
    modelScope: 'SCENE',
    scene: 'REVIEW_ANALYZE',
    evalScene: 'review-analyze',
    hasEvalCorpus: true,
    affectedFunctions: ['面试复盘分析'],
    placeholders: ['text'],
    requiredFields: [],
    activeVersion: { versionNo: 0, source: 'BUILTIN', status: 'ACTIVE', contentHash: 'hash-r0' },
    builtinVersion: 'review-analyze-v2',
    hasDraft: false,
    updatedAt: null,
  },
]

const promptDetail = (summary: (typeof promptSummaries)[number]) => ({
  ...summary,
  active: { ...summary.activeVersion, systemContent: '输出 JSON', userContent: '输入：{{text}}' },
  builtIn: { ...summary.activeVersion, systemContent: '输出 JSON', userContent: '输入：{{text}}' },
  draft: null,
  validation: { valid: true, errors: [], warnings: [] },
})

const emptyUsage = {
  days: 30,
  generatedAt: '2026-12-20T12:00:00Z',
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
}

async function mockCommon(page: Page): Promise<void> {
  await page.route(/\/api\/resumes(\?|$)/, (route) => route.fulfill(emptyPage))
  await page.route(/\/api\/job-positions(\?|$)/, (route) => route.fulfill(emptyPage))
  await page.route(/\/api\/job-applications(\?|$)/, (route) => route.fulfill(emptyPage))
  await page.route(/\/api\/companies(\?|$)/, (route) => route.fulfill(emptyPage))
  await page.route(/\/api\/interview-sessions(\?|$)/, (route) => route.fulfill(emptyPage))
  await page.route('**/api/interview/directions', (route) => route.fulfill(ok([])))
  await page.route(/\/api\/review-sessions(\?|$)/, (route) => route.fulfill(emptyPage))
  await page.route(/\/api\/offers(\?|$)/, (route) => route.fulfill(emptyPage))
  await page.route('**/api/llm/usage**', (route) => route.fulfill(ok(emptyUsage)))
  await page.route('**/api/llm/providers', (route) => route.fulfill(ok([])))
  await page.route('**/api/llm/global', (route) => route.fulfill(ok({
    defaultProviderKey: null,
    defaultModel: null,
  })))
  await page.route('**/api/llm/prompts', (route) => route.fulfill(ok(promptSummaries)))
  await page.route('**/api/llm/prompts/*', (route) => {
    const key = new URL(route.request().url()).pathname.split('/').pop() ?? ''
    const summary = promptSummaries.find((item) => item.key === key)
    return route.fulfill(summary ? ok(promptDetail(summary)) : { status: 404, json: { code: 40400, message: 'not found', data: null } })
  })
}

test('Ctrl+K 命令面板：页面跳转、设置 Tab、主题切换与 Esc 关闭', async ({ page }) => {
  await mockCommon(page)
  await page.goto('/resumes')

  const trigger = page.getByRole('button', { name: '全局跳转与操作' })
  await expect(trigger).toBeVisible()

  await page.keyboard.press('Control+K')
  const dialog = page.getByRole('dialog', { name: '全局跳转与操作' })
  await expect(dialog).toBeVisible()
  const search = page.getByRole('combobox', { name: '搜索页面、动作、设置或提示词' })
  await expect(search).toBeFocused()
  await expect(search).toHaveValue('')
  await expect(page.getByRole('option', { name: /简历中心/ })).toBeVisible()
  await expect(page.getByRole('option', { name: /复盘分析/ })).toBeVisible()

  await search.fill('岗位库')
  await expect(page.getByRole('option', { name: /岗位库/ }).first()).toBeVisible()
  await page.keyboard.press('Enter')
  await expect(dialog).toBeHidden()
  await expect(page).toHaveURL(/\/jobs$/)
  await expect(page.getByRole('heading', { name: '岗位库' })).toBeVisible()

  // 顶栏触发按钮与 Ctrl+K 等价；面板打开时聚焦输入框
  await trigger.click()
  await expect(dialog).toBeVisible()
  await expect(search).toHaveValue('')
  await search.fill('深色')
  await expect(page.getByRole('option', { name: /切换为深色主题/ })).toBeVisible()
  await page.keyboard.press('Enter')
  await expect(dialog).toBeHidden()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')

  // 主题切换后重开，动作文案随当前主题变化
  await page.keyboard.press('Control+K')
  await expect(search).toBeFocused()
  await search.fill('主题')
  await expect(page.getByRole('option', { name: /切换为浅色主题/ })).toBeVisible()

  // 设置 Tab 直达：命令面板关闭后打开设置抽屉并选中对应 Tab
  await search.fill('调用统计')
  await page.keyboard.press('Enter')
  await expect(dialog).toBeHidden()
  const drawer = page.getByRole('dialog', { name: '设置' })
  await expect(drawer).toBeVisible()
  await expect(page.getByRole('tab', { name: '调用统计', exact: true })).toHaveAttribute('aria-selected', 'true')
  await page.keyboard.press('Escape')
  await expect(drawer).toBeHidden()

  // Esc 关闭命令面板并把焦点还给触发按钮
  await trigger.focus()
  await page.keyboard.press('Control+K')
  await expect(dialog).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
  await expect(trigger).toBeFocused()
})

test('命令面板快捷动作：新建面试 / 复盘 / Offer 与导入 JD 直接打开表单', async ({ page }) => {
  await mockCommon(page)
  await page.goto('/resumes')
  await expect(page.getByRole('button', { name: '全局跳转与操作' })).toBeVisible()
  const search = page.getByRole('combobox', { name: '搜索页面、动作、设置或提示词' })

  await page.keyboard.press('Control+K')
  await search.fill('新建模拟面试')
  await page.keyboard.press('Enter')
  await expect(page).toHaveURL(/\/interviews$/)
  await expect(page.getByRole('heading', { name: '新建模拟面试' })).toBeVisible()

  await page.keyboard.press('Control+K')
  await search.fill('新建面试复盘')
  await page.keyboard.press('Enter')
  await expect(page).toHaveURL(/\/reviews$/)
  await expect(page.getByRole('heading', { name: '新建复盘' })).toBeVisible()

  await page.keyboard.press('Control+K')
  await search.fill('新增 Offer')
  await page.keyboard.press('Enter')
  await expect(page).toHaveURL(/\/offers$/)
  await expect(page.getByRole('heading', { name: '新增 Offer' })).toBeVisible()

  await page.keyboard.press('Control+K')
  await search.fill('导入岗位 JD')
  await page.keyboard.press('Enter')
  await expect(page).toHaveURL(/\/jobs$/)
  await expect(page.getByRole('heading', { name: '导入 JD' })).toBeVisible()
})

test('命令面板提示词跳转：直达 LLM 工作台并选中指定提示词', async ({ page }) => {
  await mockCommon(page)
  await page.goto('/resumes')

  await page.keyboard.press('Control+K')
  const search = page.getByRole('combobox', { name: '搜索页面、动作、设置或提示词' })
  await search.fill('复盘分析')
  await expect(page.getByRole('option', { name: /复盘分析/ })).toBeVisible()
  await page.keyboard.press('Enter')

  await expect(page).toHaveURL(/\/llm-workbench\?tab=prompts&prompt=review-analyze$/)
  await expect(page.getByRole('heading', { name: '复盘分析' })).toBeVisible()
  await expect(page.locator('.prompt-list .row.active')).toContainText('复盘分析')
})
