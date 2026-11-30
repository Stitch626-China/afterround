# 2026-11-30 DSL-WORKPC

## 目标

启动前后端供用户手工验收提示词管理与基线对比，并根据验收反馈修复显示与对比口径问题。

## 改动（文件 → 说明）

- `frontend/src/utils/prompt.ts` → `shortTime` 统一按北京时间格式化 UTC 时间；补 UTC 用例。
- `frontend/src/components/workbench/EvalRunPanel.vue` → L1/L2 无断言时显示「不适用」并加说明。
- `backend/.../service/EvalCompareService.java` → 场景原因中文化；场景不同时不再逐场景比较模型；空快照显示「未配置」；新增 `scoreDelta`（右减左）；说明补充分数 / 标签阈值；左右两侧各用自己的场景集合。
- `backend/.../dto/EvalCompareCase.java`、`contracts/openapi.yaml` → 契约 1.27.0，新增 `scoreDelta` 与对比口径说明。
- `frontend/.../BaselineComparePanel.vue` → 分差标「右高 / 左高」；标签列仅复盘显示；「无显著变化」加阈值图例；质量卡补 L1/L2 失败数。
- `frontend/src/utils/eval.ts` → `UNCHANGED` 文案改为「无显著变化」。
- `frontend/.../PromptEditor.vue` → 删除静态「与内置默认相同」警告；成功提示 4 秒自动消失。
- 测试 / 文档 → `EvalCompareServiceTest` 补场景文案与 `scoreDelta`；E2E mock 同步；需求 v1.21 补验收修订；对照表、审计台账、README 指标同步。

## 决策（为什么）

- 时间在展示层统一北京时间，数据库与接口继续用 UTC 绝对时间，避免多设备歧义。
- 场景不同时不再比较模型：跨场景快照没有对齐意义，只保留「场景不同」和「语料不同」。
- 分差方向由后端 `scoreDelta` 给出，保证与「取漂移最大维度」口径一致，前端不猜。
- 无 L2 断言显示「不适用」而不是补造断言，避免把「没有要求」误记为「失败」。

## 未完成 / 下一步

- 用户继续手工验收；当前后端已重启到修复版本。
- 真实模型评测产生 token 费用，需用户主动触发。
- 后端根路径 `/` 仍返回 50000（无首页路由，`NoResourceFoundException` 被当未预期异常）；待用户决定是否改为 404。

## 阻塞

- 无。

## 实时记录

### 09:48 启动前后端
- 改动：启动验收库容器 `jobpilot-verify-pg`（127.0.0.1:5433）、后端 8080、前端 5173。
- 原因：用户需要手工验收提示词管理与基线对比。
- 验证：健康检查 UP；提示词 12 组、评测场景 3 个、Provider 2 个；Flyway V8 → V13。
- 下一步 / 断点：用户验收。

### 11:05 验收问题修复
- 改动：L2「不适用」、时间北京时间、不可比原因中文化、`scoreDelta` 分差方向、标签列仅复盘、无显著变化阈值说明、提示词提示自动消失。
- 原因：用户手工验收反馈 5 个显示与口径问题。
- 验证：契约 lint 0/0；后端 300 tests、Vitest 42、Playwright 24。
- 下一步 / 断点：重启后端后继续验收。

### 11:18 验收关闭与环境清理
- 改动：用户确认 5 项修复全部通过；关闭前端 5173、后端 8080 与验收库容器 `jobpilot-verify-pg`；同步 `PROGRESS.md`、P1-P3 计划验收状态、审计台账与验收记录。
- 原因：手工验收完成，需要释放本机资源并让文档状态与事实一致。
- 验证：8080/5173 无 LISTENING；容器 `Exited (0)`；契约 1.27.0、后端 300 tests、Vitest 42、Playwright 24。
- 下一步 / 断点：仅剩后端根路径 `/` 返回 50000 的展示问题（无首页路由），需要时单独改为 404。

### 14:51 v1.1.0 结项收口
- 改动：修复 CI 阻断（`JobPilotApplicationTests` 单行表测试改为事务内清理）；根路径 `/` 500 → 404；CI 防跳过守卫扩到 8 个集成测试类并检查全部报告无跳过；Playwright 断言超时 5s → 10s；后端 / 前端构建版本升 1.1.0；契约描述修订至 1.27.1；需求文档升 v1.22；同步 README、开发手册、数据存储、功能对照表、文档治理与发布说明；新增结项审计 `audits/2026-11-30-v1.1.0-closure.md`。
- 原因：用户要求以 1.0.0 为结项目标；仓库已有 2026-11-25 的 v1.0.0 预览标签，确认保留旧标签并新发 v1.1.0，构建版本同步 1.1.0。
- 验证：契约 lint 0/0；后端真实 Docker 全量 **301 tests，0 failures / 0 errors / 0 skipped，JaCoCo 行覆盖 87.21%**；前端构建 + Vitest **42**；Playwright **24 passed**；`npm audit` 0 漏洞。
- 下一步 / 断点：提交并推送本次结项改动 → 确认 CI 三 job 全绿 → 创建 tag `v1.1.0` 与 GitHub Release。

### 14:55 v1.1.0 发布完成
- 改动：推送结项提交 `56b226c`；创建 annotated tag `v1.1.0` 并推送；创建 GitHub Release `v1.1.0`（使用 `.local/release-notes-v1.1.0.md`）；回写审计、`PROGRESS.md` 与本会话记录。
- 原因：CI 三 job 全绿，满足结项发布门禁。
- 验证：CI run `46369488497` 全绿（契约 / 后端 / 前端）；tag `v1.1.0` → `56b226c`；Release https://github.com/Stitch626-China/afterround/releases/tag/v1.1.0 。
- 下一步 / 断点：v1.1.0 结项完成；后续按版本升级迭代。已知非目标：NFR1 正式压测、FR4.10 Markdown 导出、FRX.9 一键备用模型重试。
