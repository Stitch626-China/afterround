# 2026-11-30 手工验收问题与修复

- 范围：提示词管理 / 评测运行 / 基线对比手工验收反馈
- 状态口径：已修复 / 已报告不修 / 待验收
- 关联提交：本轮修复提交（见文末）

| 编号 | 现象 | 根因 | 解决方案 | 落地 | 验证 | 状态 |
|---|---|---|---|---|---|---|
| A-01 | 最后一条用例 010-synthetic-short 的 L2 显示「—」，其余用例显示「通」 | 该语料 `expect.json` 没有 L2 质量断言（只有 L1 的分数范围、引用、公式等），`l2Passed=null` | 表格将 null 显示为「不适用」并加说明，避免误认为漏跑；不改语料与判定 | `frontend/src/components/workbench/EvalRunPanel.vue` | 前端构建；E2E 24 例 | 已修复 |
| A-02 | 页面时间比实际时间少 8 小时（如 02:41 实际 10:41） | 接口返回 UTC ISO（`...Z`），`shortTime` 直接截取字符串，未做时区转换 | 统一按北京时间格式化（`Asia/Shanghai`），无效值回退原字符串；补 UTC 输入测试 | `frontend/src/utils/prompt.ts`、`frontend/src/utils/prompt.spec.ts` | Vitest 42 例 | 已修复 |
| A-03 | 不可比原因显示「场景集合不同：[review-analyze] vs [resume-analysis]」；「模型不同：Qwen... vs 」被截断 | 原因直接拼接英文场景 key；场景不同时仍逐场景比较模型，右侧没有该场景快照 | 场景名中文化；场景不同时只保留「场景不同」主因，不再比较模型；空快照显示「未配置」；左右两侧各用自己的场景集合 | `EvalCompareService`、`EvalCompareServiceTest` | 后端 300 tests；接口实测返回「场景不同：复盘分析 vs 简历分析」+「语料不同」 | 已修复 |
| A-04 | 对比表只有「无变化 / PASS → PASS」；分数漂移看不出谁高；标签 Jaccard 一直为空；L1/L2 只能看通过率 | `UNCHANGED` 无解释；只有绝对 `scoreDrift`，没有方向；标签列在简历场景也展示但维度不适用；质量卡只有通过率 | 新增 `scoreDelta`（右减左），表格显示「右高 / 左高」；标签列仅复盘显示，否则隐藏；「无显著变化」改为带阈值的说明；质量卡补 L1/L2 失败数；表下加口径图例 | `contracts/openapi.yaml` 1.27.0、`EvalCompareCase`、`EvalCompareService`、`BaselineComparePanel.vue`、`utils/eval.ts` | 契约 lint 0/0；后端 300 tests；E2E 24 例 | 已修复 |
| A-05 | 提示词页「当前编辑内容与内置默认相同；发布后会以 DB 版本覆盖」等提醒一直存在 | 一部分是每次渲染都重新计算的静态 warning；操作成功 `notice` 也没有清理定时器 | 删除该静态 warning；成功提示 4 秒后自动消失，组件卸载清理定时器；错误与校验警告保留 | `frontend/src/components/workbench/PromptEditor.vue` | 前端构建；E2E 24 例 | 已修复 |

## 决策

- A-01 不补造 L2 断言：该用例是短文本边界样本，现有 L1 断言已覆盖目标；用「不适用」表达比记失败更准确。
- A-02 在展示层统一北京时间，而不是改接口时区：数据库与接口继续使用 UTC 绝对时间，避免多设备/夏令时歧义。
- A-03 场景不同时不再比较模型：跨场景的模型快照没有对齐意义，保留「语料不同」作为补充信息。
- A-04 新增 `scoreDelta` 而不是让前端猜方向：方向必须与「取漂移最大的维度」同一口径，后端计算才可靠。

## 回归

- 契约 lint：1.27.0，0 error / 0 warning。
- 后端：300 tests，0 failures / 0 errors / 0 skipped，JaCoCo 通过。
- 前端：构建 + Vitest 42；Playwright 24 passed。

## 验收结论

- 2026-11-30 用户确认 A-01~A-05 五项修复全部通过，验收关闭。
- 验收环境已关闭：前端 5173、后端 8080、验收库容器 `jobpilot-verify-pg`（`Exited (0)`）。
- 未处理项：后端根路径 `/` 仍返回 50000（无首页路由，`NoResourceFoundException` 被当作未预期异常）；当前不影响前端与 API 使用，如需改为 404 再单独处理。
