import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 主链路 E2E（接口全 mock）：上传简历 → 列表待分析入口；SSE 流式对话；设置新增 Provider。
 */

const CORS = { 'access-control-allow-origin': '*' }

/** 模型对话单会话 mock：POST 返回指定 SSE，GET 在完成后只返回 USER + ASSISTANT 两条落库消息。 */
async function mockSingleChat(page: Page, sseBody: string, assistantText: string): Promise<void> {
  const session = {
    id: 1,
    title: '测试会话',
    currentProviderKey: 'fake',
    currentModel: 'm',
    status: 'IDLE',
    createdAt: '2026-11-13T10:00:00Z',
    updatedAt: '2026-11-13T10:00:00Z',
  }
  const provider = {
    providerKey: 'fake',
    label: '假上游',
    baseUrl: 'http://fake:3000/v1',
    apiKeyMasked: 'sk-****fake',
    enabled: true,
    sortOrder: 10,
    models: [{ modelName: 'm', label: 'M', enabled: true, isDefault: true, sortOrder: 10 }],
  }
  let completed = false
  const stored = [
    {
      id: 1,
      role: 'USER',
      content: '帮我看看复盘',
      llmProvider: null,
      llmModel: null,
      traceId: null,
      createdAt: '2026-11-13T10:00:00Z',
    },
    {
      id: 2,
      role: 'ASSISTANT',
      content: assistantText,
      llmProvider: 'fake',
      llmModel: 'm',
      traceId: null,
      createdAt: '2026-11-13T10:00:01Z',
    },
  ]

  await page.route('**/api/llm/providers', (route) => route.fulfill({ json: { code: 0, message: 'ok', data: [provider] } }))
  await page.route(/\/api\/chat\/sessions\?page=/, (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: { items: [session], total: 1, page: 1, size: 20 } },
  }))
  await page.route(/\/api\/chat\/sessions\/1$/, (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: session },
  }))
  await page.route(/\/api\/chat\/sessions\/1\/messages$/, async (route) => {
    if (route.request().method() === 'POST') {
      await new Promise((resolve) => setTimeout(resolve, 120))
      completed = true
      return route.fulfill({
        status: 200,
        headers: { ...CORS, 'content-type': 'text/event-stream' },
        body: sseBody,
      })
    }
    return route.fulfill({ json: { code: 0, message: 'ok', data: completed ? stored : [] } })
  })
}

test('模型对话：工具调用只保留最终回答，刷新后不出现工具明细', async ({ page }) => {
  await mockSingleChat(
    page,
    'data: {"type":"tool_start","toolLabel":"复盘"}\n\n'
      + 'data: {"type":"tool_end","toolLabel":"复盘"}\n\n'
      + 'data: {"type":"delta","content":"根据复盘分析，你的薄弱点是系统设计。"}\n\n'
      + 'data: {"type":"done","messageId":2,"providerKey":"fake","model":"m"}\n\n',
    '根据复盘分析，你的薄弱点是系统设计。',
  )

  await page.goto('/chat')
  await page.getByPlaceholder('输入问题，Enter 发送，Shift + Enter 换行').fill('帮我看看复盘')
  await page.getByRole('button', { name: '发送' }).click()
  await expect(page.getByText('根据复盘分析，你的薄弱点是系统设计。')).toBeVisible()
  await expect(page.locator('.message')).toHaveCount(2)
  await expect(page.getByText('空闲')).toBeVisible()

  await page.reload()
  await expect(page.getByText('根据复盘分析，你的薄弱点是系统设计。')).toBeVisible()
  await expect(page.locator('.message')).toHaveCount(2)
  await expect(page.getByText('tool_start')).toHaveCount(0)
})

test('模型对话：模型不支持工具时展示降级提示并正常回答', async ({ page }) => {
  await mockSingleChat(
    page,
    'data: {"type":"fallback","message":"当前模型暂不支持读取业务数据，已自动改用普通对话回答。"}\n\n'
      + 'data: {"type":"delta","content":"普通对话回答。"}\n\n'
      + 'data: {"type":"done","messageId":2,"providerKey":"fake","model":"m"}\n\n',
    '普通对话回答。',
  )

  await page.goto('/chat')
  await page.getByPlaceholder('输入问题，Enter 发送，Shift + Enter 换行').fill('帮我看看复盘')
  await page.getByRole('button', { name: '发送' }).click()
  await expect(page.locator('.banner.warning').filter({ hasText: '暂不支持读取业务数据' })).toBeVisible()
  await expect(page.getByText('普通对话回答。', { exact: true })).toBeVisible()
  await expect(page.getByText('空闲')).toBeVisible()
})

test('模型对话：工具查询失败时展示用户可见提示并继续回答', async ({ page }) => {
  await mockSingleChat(
    page,
    'data: {"type":"tool_start","toolLabel":"复盘"}\n\n'
      + 'data: {"type":"tool_error","toolLabel":"复盘","message":"记录不存在"}\n\n'
      + 'data: {"type":"delta","content":"查询失败，无法读取该复盘。"}\n\n'
      + 'data: {"type":"done","messageId":2,"providerKey":"fake","model":"m"}\n\n',
    '查询失败，无法读取该复盘。',
  )

  await page.goto('/chat')
  await page.getByPlaceholder('输入问题，Enter 发送，Shift + Enter 换行').fill('帮我看看复盘')
  await page.getByRole('button', { name: '发送' }).click()
  await expect(page.locator('.banner.warning').filter({ hasText: '复盘查询失败：记录不存在' })).toBeVisible()
  await expect(page.getByText('查询失败，无法读取该复盘。', { exact: true })).toBeVisible()
  await expect(page.getByText('空闲')).toBeVisible()
})

test('上传简历后留在列表并显示待分析入口', async ({ page }) => {
  let uploaded = false
  const item = {
    id: 1,
    fileName: 'resume.pdf',
    fileType: 'PDF',
    fileSize: 1024,
    analyzeStatus: 'PENDING',
    overallScore: null,
    createdAt: '2026-11-13T10:00:00Z',
    updatedAt: '2026-11-13T10:00:00Z',
  }

  await page.route(/\/api\/resumes(\?|$)/, (route) => {
    if (route.request().method() === 'POST') {
      uploaded = true
      return route.fulfill({ json: { code: 0, message: 'ok', data: { resume: item, duplicated: false } } })
    }
    return route.fulfill({
      json: {
        code: 0,
        message: 'ok',
        data: { items: uploaded ? [item] : [], total: uploaded ? 1 : 0, page: 1, size: 20 },
      },
    })
  })
  await page.route('**/api/llm/providers', (route) => route.fulfill({ json: { code: 0, message: 'ok', data: [] } }))

  await page.goto('/resumes')
  await page.locator('input[type=file]').setInputFiles({
    name: 'resume.pdf',
    mimeType: 'application/pdf',
    buffer: Buffer.from('%PDF-1.4'),
  })

  await expect(page.getByText('已上传，正在等待自动分析；若未配置默认模型，请先在设置中配置默认模型。')).toBeVisible()
  await expect(page.getByText('resume.pdf')).toBeVisible()
  await expect(page.getByText('待分析')).toBeVisible()
  await expect(page.getByRole('button', { name: '手动触发分析' })).toBeVisible()
})

test('模型对话页完成一次 SSE 流式回答，生成中切换页面不中断', async ({ page }) => {
  const session = {
    id: 1,
    title: '测试会话',
    currentProviderKey: 'fake',
    currentModel: 'm',
    status: 'IDLE',
    createdAt: '2026-11-13T10:00:00Z',
    updatedAt: '2026-11-13T10:00:00Z',
  }
  const provider = {
    providerKey: 'fake',
    label: '假上游',
    baseUrl: 'http://fake:3000/v1',
    apiKeyMasked: 'sk-****fake',
    enabled: true,
    sortOrder: 10,
    models: [{ modelName: 'm', label: 'M', enabled: true, isDefault: true, sortOrder: 10 }],
  }
  let completed = false
  const messages = [
    { id: 1, role: 'USER', content: '你好', llmProvider: null, llmModel: null, traceId: null, createdAt: '2026-11-13T10:00:00Z' },
    {
      id: 2,
      role: 'ASSISTANT',
      content: '你好，这是流式回答。',
      llmProvider: 'fake',
      llmModel: 'm',
      traceId: 't-1',
      createdAt: '2026-11-13T10:00:01Z',
    },
  ]

  await page.route('**/api/llm/providers', (route) => route.fulfill({ json: { code: 0, message: 'ok', data: [provider] } }))
  await page.route(/\/api\/resumes(\?|$)/, (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: { items: [], total: 0, page: 1, size: 20 } },
  }))
  await page.route(/\/api\/chat\/sessions\?page=/, (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: { items: [session], total: 1, page: 1, size: 20 } },
  }))
  await page.route(/\/api\/chat\/sessions\/1$/, (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: session },
  }))
  await page.route(/\/api\/chat\/sessions\/1\/messages$/, async (route) => {
    if (route.request().method() === 'POST') {
      // 延迟返回，先断言页面进入“生成中”；只有流结束后消息才落库可被回读
      await new Promise((resolve) => setTimeout(resolve, 1200))
      completed = true
      return route.fulfill({
        status: 200,
        headers: { ...CORS, 'content-type': 'text/event-stream' },
        body: 'data: {"type":"delta","content":"你好，这是流式回答。"}\n\n'
          + 'data: {"type":"done","messageId":2,"providerKey":"fake","model":"m"}\n\n',
      })
    }
    return route.fulfill({ json: { code: 0, message: 'ok', data: completed ? messages : [] } })
  })

  await page.goto('/chat')
  await expect(page.getByText('测试会话').first()).toBeVisible()
  await page.getByPlaceholder('输入问题，Enter 发送，Shift + Enter 换行').fill('你好')
  await page.getByRole('button', { name: '发送' }).click()

  await expect(page.locator('.status').filter({ hasText: '生成中' })).toBeVisible()
  // 生成中切到其他页面，再从左侧导航切回：页面缓存，回答继续接收
  await page.getByRole('link', { name: '简历中心', exact: true }).click()
  await expect(page).toHaveURL(/\/resumes$/)
  await page.getByRole('link', { name: '模型对话', exact: true }).click()
  await expect(page).toHaveURL(/\/chat$/)
  await expect(page.getByText('你好，这是流式回答。').first()).toBeVisible()
  await expect(page.getByText('fake · m').first()).toBeVisible()
  await expect(page.getByText('空闲')).toBeVisible()
})

test('模型对话：输入框内选模型即切换，提供商随模型归属，无删除入口', async ({ page }) => {
  let session = {
    id: 1,
    title: '测试会话',
    currentProviderKey: 'fake',
    currentModel: 'm',
    status: 'IDLE',
    createdAt: '2026-11-13T10:00:00Z',
    updatedAt: '2026-11-13T10:00:00Z',
  }
  const providers = [
    {
      providerKey: 'fake',
      label: '假上游',
      baseUrl: 'http://fake:3000/v1',
      apiKeyMasked: 'sk-****fake',
      enabled: true,
      sortOrder: 10,
      models: [
        { modelName: 'm', label: 'M', enabled: true, isDefault: true, sortOrder: 10 },
        { modelName: 'm-disabled', label: '停用模型', enabled: false, isDefault: false, sortOrder: 20 },
      ],
    },
    {
      providerKey: 'alt',
      label: '备用网关',
      baseUrl: 'http://alt:3000/v1',
      apiKeyMasked: 'sk-****alt',
      enabled: true,
      sortOrder: 20,
      models: [
        { modelName: 'alt-model', label: 'AltModel', enabled: true, isDefault: true, sortOrder: 10 },
      ],
    },
  ]
  let switchPayload: Record<string, unknown> | null = null

  await page.route('**/api/llm/providers', (route) =>
    route.fulfill({ json: { code: 0, message: 'ok', data: providers } }))
  await page.route(/\/api\/chat\/sessions\?page=/, (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: { items: [session], total: 1, page: 1, size: 20 } },
  }))
  await page.route(/\/api\/chat\/sessions\/1$/, (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: session },
  }))
  await page.route(/\/api\/chat\/sessions\/1\/messages$/, (route) => route.fulfill({
    json: { code: 0, message: 'ok', data: [] },
  }))
  await page.route(/\/api\/chat\/sessions\/1\/model$/, (route) => {
    switchPayload = route.request().postDataJSON() as Record<string, unknown>
    session = {
      ...session,
      currentProviderKey: switchPayload.providerKey as string,
      currentModel: switchPayload.model as string,
    }
    return route.fulfill({ json: { code: 0, message: 'ok', data: session } })
  })

  await page.goto('/chat')
  await expect(page.getByText('测试会话').first()).toBeVisible()
  // 对话页不再暴露删除与单独提供商下拉 / 切换按钮
  await expect(page.getByRole('button', { name: '删除' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '切换' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '选择模型' })).toContainText('M')

  await page.getByRole('button', { name: '选择模型' }).click()
  await expect(page.getByPlaceholder('搜索模型')).toBeVisible()
  await expect(page.locator('.model-group-label').filter({ hasText: '假上游' })).toBeVisible()
  await expect(page.locator('.model-group-label').filter({ hasText: '备用网关' })).toBeVisible()
  await expect(page.getByRole('menuitem', { name: /停用模型/ })).toHaveCount(0)

  // 搜索过滤，选中即携带所属提供商切换
  await page.getByPlaceholder('搜索模型').fill('Alt')
  await expect(page.getByRole('menuitem', { name: /M（假上游）/ })).toHaveCount(0)
  await page.getByRole('menuitem', { name: /AltModel/ }).click()
  await expect.poll(() => switchPayload).toEqual({ providerKey: 'alt', model: 'alt-model' })
  await expect(page.getByRole('button', { name: '选择模型' })).toContainText('AltModel')
  await expect(page.getByText('已切换到 备用网关 · AltModel')).toBeVisible()
  await expect(page.getByRole('menu', { name: '模型列表' })).toHaveCount(0)
})

test('设置抽屉新增服务商后自动拉取模型并设为全局默认', async ({ page }) => {
  const created = {
    providerKey: 'corp',
    label: '公司内网网关',
    baseUrl: 'http://localhost:3000/v1',
    apiKeyMasked: 'sk-****cret',
    enabled: true,
    sortOrder: 10,
    models: [],
  }
  const model = {
    modelName: 'Qwen3.8-27B',
    label: 'Qwen3.8-27B',
    enabled: true,
    isDefault: true,
    sortOrder: 10,
  }
  let hasProvider = false
  let hasModels = false
  let hasGlobal = false

  await page.route('**/api/llm/providers', async (route) => {
    if (route.request().method() === 'POST') {
      hasProvider = true
      return route.fulfill({ json: { code: 0, message: 'ok', data: created } })
    }
    return route.fulfill({
      json: {
        code: 0,
        message: 'ok',
        data: hasProvider ? [{ ...created, models: hasModels ? [model] : [] }] : [],
      },
    })
  })
  await page.route('**/api/llm/providers/corp/models', async (route) => {
    if (route.request().method() === 'POST') {
      hasModels = true
      return route.fulfill({ json: { code: 0, message: 'ok', data: model } })
    }
    return route.fulfill({
      json: { code: 0, message: 'ok', data: { source: 'UPSTREAM', models: ['Qwen3.8-27B', 'Qwen3.8-Flash'] } },
    })
  })
  await page.route('**/api/llm/global', (route) => {
    if (route.request().method() === 'PUT') {
      hasGlobal = true
    }
    return route.fulfill({
      json: {
        code: 0,
        message: 'ok',
        data: hasGlobal
          ? { defaultProviderKey: 'corp', defaultModel: 'Qwen3.8-27B' }
          : { defaultProviderKey: null, defaultModel: null },
      },
    })
  })

  await page.goto('/resumes')
  await page.getByRole('button', { name: '设置' }).click()
  await page.getByRole('tab', { name: '模型服务' }).click()
  await page.getByRole('button', { name: '新增服务商' }).click()
  await page.getByPlaceholder('corp-gateway').fill('corp')
  await page.getByPlaceholder('公司内网网关').fill('公司内网网关')
  await page.getByPlaceholder('https://api.deepseek.com/v1').fill('http://localhost:3000/v1')
  await page.getByPlaceholder('sk-...').fill('sk-secret')
  await page.getByRole('button', { name: '保存' }).click()

  // 保存后自动拉取上游模型，并默认勾选第一个
  await expect(page.getByText('上游发现 2 个模型，请勾选要启用的：')).toBeVisible()
  await expect(page.getByRole('checkbox', { name: 'Qwen3.8-27B' })).toBeChecked()

  await page.getByRole('button', { name: '添加所选模型（1）' }).click()

  // 首个模型自动成为全局默认，简历分析可直接使用
  await expect(page.getByText('已添加 1 个模型，并将 Qwen3.8-27B 设为全局默认')).toBeVisible()
  await expect(page.locator('.tag.primary').filter({ hasText: '全局默认' })).toBeVisible()
  await expect(page.locator('.provider').filter({ hasText: '公司内网网关' })).toBeVisible()

  // 设置抽屉只读展示全局默认，修改入口统一跳转 LLM 工作台；模型对话已入左侧导航，不再提供抽屉快捷入口
  await expect(page.getByRole('button', { name: '设为默认' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '去 LLM 工作台修改' })).toBeVisible()
  await expect(page.getByRole('button', { name: '打开模型对话' })).toHaveCount(0)
})
