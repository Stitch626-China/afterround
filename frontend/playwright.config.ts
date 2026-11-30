import { defineConfig } from '@playwright/test'

/**
 * E2E：自包含（接口全部 mock），使用本机 Edge，无需下载浏览器。
 * 运行：npm run test:e2e
 */
export default defineConfig({
  testDir: './e2e',
  outputDir: './test-results',
  reporter: 'list',
  timeout: 30_000,
  // 并行运行时首个懒加载路由可能超过默认 5s；放宽断言等待，避免把加载慢误判为回归
  expect: { timeout: 10_000 },
  use: {
    baseURL: 'http://localhost:5174',
    // 本机默认 Edge；CI（Linux Runner 无 Edge）传 PLAYWRIGHT_CHANNEL=chromium
    channel: process.env.PLAYWRIGHT_CHANNEL === 'chromium' ? 'chromium' : 'msedge',
    headless: true,
  },
  webServer: {
    command: 'npm run dev -- --port 5174',
    url: 'http://localhost:5174',
    reuseExistingServer: false,
    timeout: 60_000,
  },
})
