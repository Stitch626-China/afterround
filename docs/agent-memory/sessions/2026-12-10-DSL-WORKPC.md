# 2026-12-10 DSL-WORKPC

## 目标

用 `gemini-frontend-design` 审查当前前端视觉，按用户确认的 A 组落地「可读性优先」优化：对比度、长文阅读宽度、侧栏字号与过期版本号。

## 改动（文件 → 说明）

- `frontend/src/styles/tokens.css` → 浅色 `--text-3` 从 `#8C877D` 回到 `#6F6A61`（4.93:1）；`--warning` 从 `#A9660F` 加深到 `#8F5609`（浅底 5.36:1）；新增 `--primary-solid` / `--primary-solid-hover` / `--on-primary`；暗色 `--primary` 改为文字用 `#8FA9CE`、实心按钮用 `#3B6BDB`，删除未再使用的 `--primary-hover`。
- `frontend/src/styles/ui.css` → `.btn.primary` 改用 `--primary-solid` / `--on-primary` / `--primary-solid-hover`。
- `frontend/src/App.vue` → 品牌方块改用实心主色令牌；侧栏分组字号 10.5 → 11.5px、字距 0.12em → 0.04em；底部版本标识 `M3` → `v1.1.0`。
- `frontend/src/views/ReviewDetailView.vue` → 逐题点评 `.q-text` 限制 `--measure-read`（820px）阅读宽度。
- `frontend/src/components/report/ReportContent.vue` → 优化建议的原句 / 优化 / 原因限制 820px。
- `frontend/src/views/InsightsView.vue` → 归因总结 `.summary-text` 限制 820px。
- `frontend/src/views/InterviewRoomView.vue` → 逐题点评组限制 820px。
- `docs/superpowers/specs/面后（AfterRound）需求文档.md` → 升 v1.24，追加迭代记录与 v1.24 产品语言说明，同步 §6.10 明暗令牌表。
- `README.md` → 需求文档版本同步为 v1.24。
- `docs/agent-memory/PROGRESS.md` → 快照需求 v1.24，新增本次可读性补强状态。

## 决策（为什么）

- `--text-3` 在浅色 3.28:1、warning 在浅底 4.08:1、暗色实心按钮白字 3.82:1 均低于 WCAG AA 4.5:1，属于真实可读性问题，不只是观感。
- 暗色把「文字链接色」和「实心按钮底色」拆成两个令牌：亮蓝适合做深色背景上的文字，但不适合承载白字；拆分后两者都达标。
- 长文限宽只作用于正文段落，表格、图表、概览卡保持全宽，避免削弱数据密度。
- 移动端按需求明确不做，本次不引入响应式改造。

## 未完成 / 下一步

- B 组（场景绑定入口收敛、标题体系统一、洞察配色、数值列对齐）未做，等用户后续决定。
- 本机前后端与验收库仍保持关闭状态。

## 阻塞

无。

## 实时记录

### 14:53 事件
- 改动：完成 A 组可读性优化与需求文档 v1.24 同步。
- 原因：设计审查发现浅色弱化文字、warning 标签和暗色实心按钮未达 AA；用户选择 A 组先落地。
- 验证：`npm run build`（含 `vue-tsc`）通过；对比度脚本显示 text-3 4.93:1、warning 5.36:1、暗色主文字 7.24:1、暗色实心按钮 4.87:1；`/preview/report` 明暗截图核对侧栏字号、版本号与报告长文排版。
- 下一步 / 断点：提交推送；临时截图与 dev server 已清理。

### 15:22 事件
- 改动：完成 B 组四项——① 场景绑定收敛到 LLM 工作台：设置抽屉只留「模型服务 / 外观」两个 Tab，底部入口跳工作台，删除 `SceneSettings.vue`，E2E 场景绑定用例迁到工作台；② 页标题统一 h1 22px：岗位详情、复盘详情、模拟面试、简历对比、报告样板同步改标签与 CSS 选择器；③ 洞察配色：失败率按 <20% / <50% / ≥50% 分档返回 `primary` / `warning` / `danger`，失分频次改 `--chart-1`；④ 数值列：`ui.css` 新增 `.table .num`，应用到洞察三表、调用统计两表、评测用例表、基线对比表。需求文档升 v1.25，README / PROGRESS 同步。
- 原因：模型配置存在抽屉与工作台两个写入口，容易只改一处；页标题 20/22px 混用、表格数字左对齐降低扫读效率；洞察全红条形无法区分严重程度。
- 验证：`npm run build`（含 `vue-tsc`）通过；Vitest 全量 **43 passed**；Playwright 全量 **24 passed**（含重写后的「工作台：场景级模型绑定」与更新后的设置抽屉断言）。
- 下一步 / 断点：提交并推送；B 组无未完成项。
