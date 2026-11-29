# 2026-11-29 DSL-WORKPC

## 目标

把 P1-P3 审计发现与解决方案固化为可追溯记录，并建立后续审计的统一记录约定。

## 改动（文件 → 说明）

- `docs/agent-memory/audits/2026-11-28-p1-p3-audit.md` → 新增审计台账：31 条已修复问题（现象 / 根因 / 方案 / 落地 / 验证）+ 4 条非阻塞项（决策 / 触发条件）+ 旧数据核查与回归证据。
- `AGENTS.md` → 新增「审计记录」约定：每轮审计一个文件、状态口径、只追加不改历史、PROGRESS 保留入口。
- `docs/agent-memory/PROGRESS.md` → 下一步补审计台账入口。

## 决策（为什么）

- 审计问题独立于会话流水：会话记录按时间追加，不便按问题检索；台账按编号沉淀，便于复核与防回归。
- 非阻塞项必须写触发条件：避免下次审计重复讨论同一取舍。

## 未完成 / 下一步

- 后续审计按新约定新建 `audits/YYYY-MM-DD-<主题>.md`，只追加。
- 真实模型手工验收待用户主动触发。

## 阻塞

- 无。

## 实时记录

### 10:55 审计台账落地
- 改动：新增 `docs/agent-memory/audits/2026-11-28-p1-p3-audit.md`；`AGENTS.md` 增「审计记录」；`PROGRESS.md` 下一步补入口。
- 原因：用户要求审计发现的问题与解决方案保持记录，且需跨设备可追溯。
- 验证：文档变更，无代码影响；台账条目与 `1c2bcda` / `1842a38` / `ab594a0` / `ccaa49a` / `6e6c5f4` 提交及 298 tests / 42 Vitest / 24 E2E 证据逐项核对。
- 下一步 / 断点：提交推送；后续审计沿用台账格式。

### 11:09 删除 EvalFingerprint 与新增存储文档
- 改动：删除未被引用的 `EvalFingerprint`；新增 `docs/数据存储与数据库版本管理.md`（JAR / PostgreSQL / 本地磁盘 / 内存 / 浏览器 / SQL 版本管理 / 备份）；README 文档导航与 `docs/开发手册.md`（V1~V13）同步；审计台账 U-01 关闭。
- 原因：用户要求删除重复死代码；需要一份覆盖全部存储介质与改表流程的唯一说明。
- 验证：后端 **298 tests，0 failures / 0 errors / 0 skipped，BUILD SUCCESS**，JaCoCo 门禁通过；编译类数 314 → 313，确认删除生效。
- 下一步 / 断点：合成运行清理方案待用户选择（只清数据 / 停用导入 / 列表过滤）。

### 11:22 评测历史与场景上次运行过滤 legacy
- 改动：契约 1.26.0 为 `GET /api/llm/eval/runs` 增加可选 `excludeLegacy`；后端 `EvalRunService.list` 按需排除 `model_snapshot.providerKey=legacy`，`scenes()` 的「上次运行」无条件排除；前端评测历史传 `excludeLegacy=true`，基线对比保持默认；新增集成用例覆盖默认包含、排除后总数与场景上次运行。
- 原因：历史 JSON 导入的合成运行不是用户真实运行，不应出现在评测历史与场景「上次运行」；但基线对比仍需能选它。
- 验证：契约 lint 0/0；后端 **299 tests，0 failures / 0 errors / 0 skipped，BUILD SUCCESS**，JaCoCo 通过；前端构建 + Vitest **42**；Playwright **24 passed**。
- 下一步 / 断点：真实模型手工验收待用户主动触发。
