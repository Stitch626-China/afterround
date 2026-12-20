# 面后（AfterRound）

> 把每一场真实面试，变成下一场的准备。

[![CI](https://github.com/Stitch626-China/afterround/actions/workflows/ci.yml/badge.svg)](https://github.com/Stitch626-China/afterround/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F)
![Vue](https://img.shields.io/badge/Vue-3-42B883)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-336791)

个人求职档案与决策系统：**简历分析 → 岗位匹配 → 真实面试复盘 → 跨场归因 → 改进闭环 → Offer 决策**。

当前为**个人自用版**：免登录、单用户、本地部署；数据表预留 `user_id`，不堵死后续产品化路径。
项目**没有登录鉴权**，只能在本机或内网使用，请勿把端口直接暴露到公网。

> 当前版本 **v1.1.0**（2026-11-30 结项）；需求文档 v1.44，接口契约 1.29.0。2026-11-25 的 v1.0.0 保留为预览版。

## 截图

### 分析报告：改动前 vs 改动后（纸墨 2.0 · 编辑台）

| 改动前（v1.15「纸墨」历史截图） | 改动后（v1.36「纸墨 2.0 · 编辑台」） |
|:---:|:---:|
| <img src="docs/screenshots/resume-report.png" width="100%" alt="改动前：简历分析报告" /> | <img src="docs/screenshots/after-resume-report.png" width="100%" alt="改动后：简历分析报告" /> |
| 暖纸白 + 墨蓝按钮 + 系统字体，信息平铺在同质白卡中；总分 32px 黑体 | 档案封面评分（80px 宋体总分 + 五维评分条）+ 墨黑主按钮 + 朱砂点睛 + 自托管思源宋体 / 黑体 |

### 改动后截图：报告细节、简历中心与设置

| 报告下半部：批注与改稿纸 | 暗色主题 |
|:---:|:---:|
| <img src="docs/screenshots/after-resume-report-detail.png" width="100%" alt="改动后：报告下半部批注与改稿纸" /> | <img src="docs/screenshots/after-resume-report-dark.png" width="100%" alt="改动后：暗色分析报告" /> |
| 优势 / 短板左右批注栏、原句→改写「改稿纸」、无卡岗位方向索引 | 炭黑纸桌 + 暖纸反相主按钮 + 朱砂 / 松绿 / 琥珀评分条 |

| 简历中心 | 设置 · 数据与本地存储 |
|:---:|:---:|
| <img src="docs/screenshots/after-resume-list.png" width="100%" alt="改动后：简历中心" /> | <img src="docs/screenshots/after-settings-storage.png" width="100%" alt="改动后：设置 · 数据与本地存储" /> |
| 纸张列表 + 宋体分数 + 语义化上传入口；列头、元信息与操作区统一为新版纸墨层级 | 纸墨 2.0 共享按钮 / 宋体汇总数字 / 墨线分区与最小 13px 字号；560px 抽屉内只读查看磁盘占用与 14 类记录 |

| 简历版本对比：对照封面与五维变化 | 暗色主题：简历版本对比 |
|:---:|:---:|
| <img src="docs/screenshots/after-resume-compare.png" width="100%" alt="改动后：简历版本对比" /> | <img src="docs/screenshots/after-resume-compare-dark.png" width="100%" alt="改动后：暗色简历版本对比" /> |
| 纸张选择器 + 基准 / 对比对照封面 + 宋体总分差 + 双条五维变化；优势 / 短板 / 方向变化三栏墨线卡片，改动点评为朱砂边线宋体结论 | 炭黑纸桌 + 暖纸对照卡与双条变化条 + 松绿 / 朱砂差值语义色 |

> 以上改动后截图均使用虚构示例数据，不包含本机真实简历、对话或面试信息。

### 模型对话（纸墨 2.0 · 编辑台）

| 对话阅读与输入区 | 空白会话：开场提示 |
|:---:|:---:|
| <img src="docs/screenshots/after-chat.png" width="100%" alt="改动后：模型对话" /> | <img src="docs/screenshots/after-chat-empty.png" width="100%" alt="改动后：模型对话空白会话" /> |
| 纸张会话侧栏 + 当前项朱砂短线；助手左侧墨线 / 用户浅纸气泡；输入区右下角模型选择与发送 | 衬线开场标题 + 三条可点击提示（只回填输入框，由用户确认发送），不伪造业务数据读取能力 |

### 求职洞察：改动前 vs 改动后

| 改动前（v1.15「纸墨」历史截图） | 改动后（纸墨 2.0 · 编辑台） |
|:---:|:---:|
| <img src="docs/screenshots/insights.png" width="100%" alt="改动前：求职洞察" /> | <img src="docs/screenshots/after-insights.png" width="100%" alt="改动后：求职洞察" /> |
| 顶部统计条、单列同质白卡、12px 辅助文字 | 结论先行的宋体总结块 + 两栏 bento 分析布局 + 统一 13px 辅助文字与入场条形 |

| 归因分析：两栏指标卡展开 | 漏斗与渠道 |
|:---:|:---:|
| <img src="docs/screenshots/after-insights-grid.png" width="100%" alt="改动后：归因分析两栏指标卡" /> | <img src="docs/screenshots/after-insights-funnel.png" width="100%" alt="改动后：漏斗与渠道" /> |
| 知识点 / 失分类型 / 轮次通过率 / 公司画像 / 高频问题 / 跨场趋势 | 漏斗条入场动画 + 细墨线表格，数值列右对齐等宽 |

### 岗位库与岗位详情（纸墨 2.0 · 编辑台）

| 岗位库：纸张列表与筛选 | 行情洞察：两栏 bento 指标卡 |
|:---:|:---:|
| <img src="docs/screenshots/after-jobs.png" width="100%" alt="改动后：岗位库列表" /> | <img src="docs/screenshots/after-job-market.png" width="100%" alt="改动后：行情洞察" /> |
| 页头墨黑主按钮 + 纸张列表（宋体岗位标题 / 最小 13px 元信息）+ 统一导入面板与批量操作条 | 技能词频 Top 20 两列条形 + 右侧薪资 / 经验 / 方向指标卡，条形入场展开 |

| 岗位详情：三栏工作台 | 暗色主题 |
|:---:|:---:|
| <img src="docs/screenshots/after-job-detail.png" width="100%" alt="改动后：岗位详情" /> | <img src="docs/screenshots/after-job-detail-dark.png" width="100%" alt="改动后：暗色岗位详情" /> |
| 岗位摘要头（宋体薪资）+ 岗位信息 / 公司资料 / 简历匹配三栏同屏，统一共享表单控件与匹配结果大分数 | 炭黑纸桌 + 暖纸输入面 + 松绿 / 琥珀 / 朱砂语义色与图表条 |

| 投递进度：纸张列表与时间线 | 暗色主题：投递进度 |
|:---:|:---:|
| <img src="docs/screenshots/after-applications.png" width="100%" alt="改动后：岗位库投递进度与时间线" /> | <img src="docs/screenshots/after-applications-dark.png" width="100%" alt="改动后：暗色投递进度与时间线" /> |
| 纸张容器 + 宋体岗位标题，筛选与状态下拉统一共享控件；展开时间线为浅底纸带（待验证提示、Offer、面试轮次与复盘链接） | 炭黑纸桌 + 暖纸标题与浅底时间线纸带，松绿 / 琥珀语义状态 |

### 面试复盘与改进看板（纸墨 2.0 · 编辑台）

| 改动前（v1.15「纸墨」历史截图） | 改动后（v1.39「纸墨 2.0 · 编辑台」） |
|:---:|:---:|
| <img src="docs/screenshots/review-detail.png" width="100%" alt="改动前：面试复盘详情" /> | <img src="docs/screenshots/after-review-detail.png" width="100%" alt="改动后：面试复盘详情" /> |
| 13.5px 标题与同质卡片，逐题分析、总结与改进行动编辑混排 | 摘要带 + 转写长文阅读 + 逐题「标签 + 内容」对齐、证据宋体引用、总结与改进行动墨线分段 |

| 复盘列表：纸张列表与统一新建面板 | 改进看板：证据批注与状态流转 |
|:---:|:---:|
| <img src="docs/screenshots/after-reviews.png" width="100%" alt="改动后：面试复盘列表" /> | <img src="docs/screenshots/after-improvements.png" width="100%" alt="改动后：改进看板" /> |
| 宋体岗位标题 + 状态 / 输入方式 / 操作同排，命中片段按引用块高亮 | 行动宋体标题 + 证据与验证轮次批注（已验证松绿线）+ 统一状态选择与内联证据编辑 |

| 暗色主题：复盘详情 |
|:---:|
| <img src="docs/screenshots/after-review-detail-dark.png" width="100%" alt="改动后：暗色面试复盘详情" /> |
| 炭黑纸桌 + 宋体引用与浅纸面参考回答 + 墨线分段编辑区 |

### Offer 决策：改动前 vs 改动后（纸墨 2.0 · 编辑台）

| 改动前（v1.15「纸墨」历史截图） | 改动后（v1.40「纸墨 2.0 · 编辑台」） |
|:---:|:---:|
| <img src="docs/screenshots/offers.png" width="100%" alt="改动前：Offer 决策" /> | <img src="docs/screenshots/after-offers.png" width="100%" alt="改动后：Offer 决策" /> |
| 13.5px 标题、12px 元信息与同质白卡中的原始条款列表 | 纸张 Offer 列表 + 宋体薪资对照行 + 最终选择标记，状态与操作同排 |

| 前景分析：结论优先 | 保留组对比：纸张矩阵 |
|:---:|:---:|
| <img src="docs/screenshots/after-offer-analysis.png" width="100%" alt="改动后：Offer 前景分析" /> | <img src="docs/screenshots/after-offer-compare.png" width="100%" alt="改动后：保留组对比" /> |
| 倾向理由 / 风险两栏对照 + 宋体结论（朱砂左边线），主按钮随分析展开转移 | 固定 12 行矩阵，首行月薪宋体强调，缺失字段统一「未填写」 |

| 暗色主题：Offer 列表 |
|:---:|
| <img src="docs/screenshots/after-offer-dark.png" width="100%" alt="改动后：暗色 Offer 决策" /> |
| 炭黑纸桌 + 暖纸薪资数字 + 松绿 / 朱砂语义标记 |

### LLM 工作台与设置（纸墨 2.0 · 编辑台）

| LLM 工作台 · 模型与绑定 | LLM 工作台 · 提示词编辑 |
|:---:|:---:|
| <img src="docs/screenshots/after-workbench-models.png" width="100%" alt="改动后：LLM 工作台模型与绑定" /> | <img src="docs/screenshots/after-workbench-prompts.png" width="100%" alt="改动后：LLM 工作台提示词编辑" /> |
| 全局默认、场景绑定与评测生效模型分张呈列（宋体页标题、共享下拉、生效模型行） | 提示词纸张侧栏（朱砂短线标当前项）+ 宋体标题编辑纸 + 规格带 + 13px 等宽模板编辑区 |

| LLM 工作台 · 评测与基线 | 与基线对比：结论与四维指标 |
|:---:|:---:|
| <img src="docs/screenshots/after-workbench-eval.png" width="100%" alt="改动后：LLM 工作台评测与基线" /> | <img src="docs/screenshots/after-workbench-compare.png" width="100%" alt="改动后：评测与基线对比" /> |
| 场景选择浅底方块（已选主色描边）、单一墨黑主按钮与运行摘要；L1 / L2 / 成本 / 耗时改为墨线指标带 | 宋体结论条 + 四维对比指标 + 用例变化表；历史运行与基线记录统一纸张卡片与共享表格 |

| 设置 · 模型服务（480px 抽屉） | 设置 · 调用统计（560px 抽屉） |
|:---:|:---:|
| <img src="docs/screenshots/after-settings-model.png" width="100%" alt="改动后：设置模型服务" /> | <img src="docs/screenshots/after-settings-usage.png" width="100%" alt="改动后：设置调用统计" /> |
| 全局默认只读带 + 服务商纸张卡片 + 连通测试结果 + 模型行内操作 | 2×2 宋体汇总数字 + 每日 / 每周 Token 图表 + 按场景 / 模型分布；最小 13px |

| 设置 · 外观（明暗预览） | 暗色主题：LLM 工作台 |
|:---:|:---:|
| <img src="docs/screenshots/after-settings-appearance.png" width="100%" alt="改动后：设置外观" /> | <img src="docs/screenshots/after-workbench-models-dark.png" width="100%" alt="改动后：暗色 LLM 工作台" /> |
| Light / Dark 卡片用真实令牌渲染迷你稿面，当前主题描边高亮 | 炭黑纸桌 + 暖纸标题 + 深色纸张卡片与琥珀 / 松绿语义色 |

### 模拟面试（纸墨 2.0 · 编辑台）

| 模拟面试：纸张列表 | 答题房间：宋体题干与作答纸 |
|:---:|:---:|
| <img src="docs/screenshots/after-interviews.png" width="100%" alt="改动后：模拟面试列表" /> | <img src="docs/screenshots/after-interview-room.png" width="100%" alt="改动后：模拟面试答题房间" /> |
| 方向标题宋体、状态 / 评估 / 进度同排；单一墨黑主按钮与折叠式新建面板 | 单行纸带会话模型切换 + 细进度条 + 宋体大题干 + 共享文本域与提交 / 跳过 |

| 评估报告：总分与分类条 | 逐题点评与参考答案 |
|:---:|:---:|
| <img src="docs/screenshots/after-interview-report.png" width="100%" alt="改动后：模拟面试评估报告" /> | <img src="docs/screenshots/after-interview-review.png" width="100%" alt="改动后：模拟面试逐题点评" /> |
| 80px 宋体总分封面 + 两栏分类得分条 + 松绿 / 朱砂边线优劣势批注 | 问题宋体强调、墨线分隔逐题点评，参考答案为浅底朱砂边线纸面块 |

| 新建模拟面试面板 | 暗色主题：答题房间 |
|:---:|:---:|
| <img src="docs/screenshots/after-interview-create.png" width="100%" alt="改动后：新建模拟面试面板" /> | <img src="docs/screenshots/after-interview-room-dark.png" width="100%" alt="改动后：暗色模拟面试答题房间" /> |
| 三列共享表单控件（方向 / 岗位 / 简历 / 题量与追问数），展开时主按钮转移 | 炭黑纸桌 + 暖纸题干与输入面 + 松绿 / 琥珀 / 朱砂语义色 |

### 暗色主题（改动后）

| 模型对话 | 求职洞察 |
|:---:|:---:|
| <img src="docs/screenshots/after-chat-dark.png" width="100%" alt="改动后：暗色模型对话" /> | <img src="docs/screenshots/after-insights-dark.png" width="100%" alt="改动后：暗色求职洞察" /> |
| 炭黑纸桌 + 浅纸用户气泡 + 暖纸反相发送按钮 | 炭黑纸桌 + 宋体结论块 + 深色图表条与墨线层级 |

### 改动前截图（v1.15「纸墨」历史截图）

| 真实面试复盘（改动前） | Offer 决策（改动前） |
|:---:|:---:|
| <img src="docs/screenshots/review-detail.png" width="100%" alt="改动前：面试复盘详情" /> | <img src="docs/screenshots/offers.png" width="100%" alt="改动前：Offer 决策" /> |
| 转写、结构化分析、失分标签与改进行动 | 固定 12 维同维度对比，保留 / 淘汰可反悔 |

> P1 已完成设计地基、应用外壳、分析报告、简历中心、设置（数据与本地存储）、模型对话与求职洞察；P2 已完成岗位库与岗位详情、面试复盘与改进看板、Offer 决策、LLM 工作台与设置其余 Tab、模拟面试，页面升级全部收口。

## 为什么做

求职信息是散的：简历在文件夹里，JD 在招聘 App 里，面试反馈在聊天记录和脑子里。于是三个问题反复出现：

- **同类问题反复丢分**：说不清是 JVM、系统设计还是表达结构在拖后腿；
- **改动无法归因**：换了一版简历、换了一种答法，不知道是哪次改动带来了下一轮面试；
- **复盘停留在「下次注意」**：没有记录、没有验证，也没有跨场比较。

市面上的工具大多集中在「面试前」——模拟面试、题库、实时提示。真正缺的是「面试后」：把每场真实面试沉淀成结构化档案，跨场比较、归因，并验证改进是否生效。

**面后补的就是这一段**。设计原则：

- **不增加用户工作量**：复盘录入目标 ≤5 分钟，必填不超过 3 项；
- **数据可修正**：AI 产出的问题、标签、总结、行动都可以改，用户值优先；
- **一致性优先**：固定模板 + 固定权重 + 低温度，分数由本地计算，模型不负责改维度。

## 核心能力

| 模块 | 做什么 |
|---|---|
| 简历中心 | 上传即分析：五维评分、优势短板、原句优化、岗位方向推荐（分析时参考岗位库在招方向 / 高频技能 / 薪资分布）、薪资可改 |
| 岗位库 | JD 文本 / 文件 / 截图导入（公司介绍截图可单独上传），结构化解析岗位职责与任职要求，同步沉淀公司简介 / 业务主体 / 行业 / 企业性质；简历-JD 匹配评分与差距建议，行情统计；公司名联想复用与手动合并。页内三页签：岗位列表 / 投递进度 / 行情洞察——一次投递 = 岗位 + 简历版本 + 状态，支持补录投递时间 / 状态 / 结果备注，岗位详情可直接记录；时间线串起面试轮次、复盘与改进动作，轮次类型 / 面试官 / 形式 / 时间 / 备注可就地编辑，无复盘的轮次可删除 |
| 真实面试复盘 | 录音 / 转写 / 笔记三种输入，≤5 分钟录入；新建来源只保留「按岗位 / 快速新建」两种：按岗位自动复用或补建投递，岗位还没入库时可填公司 + 岗位名快速新建（标「手动录入」，不计入行情）；从投递时间线进入会自动带入并精确关联该投递；可选补充公司介绍 / JD / 简历让分析更贴合；转写失败可改用文本；分析后可单独清理音频（转写与分析保留）；可标记本轮通过 / 淘汰 / 待定，自动产出问题、知识点、失分标签与改进行动 |
| 求职洞察 | 跨场聚合按「归因分析 / 漏斗与渠道 / 面试明细 / 改进闭环」四个页签分组：知识点失败率、失分频次、轮次通过率、公司画像、高频问题与趋势（N<5 显示样本不足）；面试明细按公司→岗位→轮次浏览，支持结果 / 轮次 / 知识点筛选；渠道与公司行业对比；复盘可按关键词检索转写 / 笔记 / 公司 / 岗位并高亮片段；可一键生成 AI 总结，失败时回退本地统计 |
| 改进看板（面试复盘页签） | 行动状态流转与验证证据，可关联具体面试轮次；下一轮面试后投递时间线提示旧行动待验证，形成可追踪的改进闭环 |
| Offer 决策 | 多 Offer 固定 12 行同维度对比，保留 / 淘汰可反悔，前景分析；支持记录决策依据快照（当时看重什么、最终选择及原因） |
| 模拟面试（可选） | 结构化出题、追问、交卷评估；作为真实面试前的练习，不是产品核心 |
| 模型对话 | 左侧导航「助手 · 模型对话」：会话列表、输入框内模型选择器（按服务商分组、可搜索，选中模型即连带服务商切换，生成中禁用）、SSE 流式回答；生成中切到其他页面再回来不中断（页面缓存）；对话页不提供删除入口，设置抽屉不再有快捷入口；当前上下文仅含当前会话消息，暂不读取简历 / 复盘 / 洞察等业务记录 |
| LLM 工作台 | 侧栏底部独立入口：集中查看 / 修改 12 组提示词（草稿 / 发布 / 回滚 / 版本历史 / 行级 diff / 恢复内置 / 导出 JSON），内联维护全局与场景模型绑定（全局默认的唯一修改入口）；设置抽屉保留「模型服务 / 调用统计 / 数据与本地存储 / 外观」四个 Tab，全局默认只读展示并可跳转此处，场景绑定统一在此；发布立即生效，但**不会自动跑评测** |
| 评测与基线 | LLM 工作台「评测与基线」（原「评测运行 / 基线对比」合并）：可单选 3 个场景或全量（全量按钮再次点击取消全选）；**手动开始、二次确认**（重复次数在弹窗选择），展示进度、逐用例结果（默认只列问题用例）与取消，有执行错误时可只重跑失败用例（标记为部分重跑；语料变化后需重新运行）。完成且非部分重跑的运行可按场景「设为基线」（只贴标签、不重跑，有执行错误的场景自动跳过；语料变化后需重新运行）；选中运行自动匹配同场景基线或最近一次可比运行，给出结论条与质量 / 回归 / 成本 / 耗时四维对比，不可比时只说明原因；「设为当前」只切换标记，历史基线保留。用例数由语料决定：公开仓库内置 4 份合成样例，配置 `EVAL_CORPUS_DIR` 加载私人语料后为完整 27 例（简历 10 / JD 9 / 复盘 8） |
| 调用统计 | 设置抽屉「调用统计」（该 Tab 下抽屉加宽到 560px）：近 30 / 90 天的调用次数、成功率、总 Tokens、平均耗时四张汇总卡；Token 柱状图（近 30 天每日 Token 补齐无调用日期、悬停查看当日；近 90 天按周聚合为 13 根每周 Token 柱、悬停查看周区间与合计）；按场景 / 按模型分布列表（占比条 + 调用 / 成功率 / 平均耗时）；只读聚合 `llm_call_logs`，评测调用显示为「评测·场景」 |
| 数据与本地存储 | 设置抽屉「数据与本地存储」（该 Tab 下抽屉加宽到 560px）：本地文件总数与磁盘占用汇总卡；简历原文件 / 岗位原文件 / 面试音频的文件数与大小分布；按「求职档案 / 面试与复盘 / 模型与评测」分组的 14 类业务记录条数；数据位置与备份提示、手动刷新；只读聚合 `GET /api/system/storage`（单条 SQL 计数 + 目录元信息扫描），不读取文件内容、不返回绝对路径 |

## 技术栈

| 层 | 选型 | 说明 |
|---|---|---|
| 后端 | Java 21 + Spring Boot 3.5 | REST + SSE 流式输出 |
| 持久层 | MyBatis-Plus + Flyway | JSONB 字段处理；SQL 版本化迁移 |
| 数据库 | PostgreSQL 16 | JSONB + CHECK 约束（状态机） |
| 模型网关 | 手写 WebClient（OpenAI 兼容） | 不用 Spring AI / LangChain4j，便于会话级绑定、调用追溯与结构化修复 |
| Provider 配置 | 数据库驱动，运行时可改 | 页面 CRUD 即时生效；API Key AES-GCM 加密落库并掩码 |
| 前端 | Vue3 + TypeScript + Vite | 无 UI 库；统一 design tokens（「纸墨 2.0 · 编辑台」+ 自托管思源宋体 / 思源黑体；日期时间输入使用 @vuepic/vue-datepicker 并统一纸墨主题） |
| 接口契约 | `contracts/openapi.yaml` | 唯一接口源，前端类型由契约生成，后端有契约一致性测试 |
| 测试 | JUnit5 + Testcontainers + Vitest + Playwright | LLM 全 Mock；真实 PostgreSQL 只用于集成测试 |

## 架构

```
Vue3 SPA（简历 / 岗位 / 投递 / 复盘 / 洞察 / Offer）
        │  REST + SSE
Spring Boot 3.5（Java 21）
  ├── modules/     resume · job · application · review · insights · interview · offer · llm · chat
  ├── common/llm   OpenAI 兼容客户端、JSON 修复、结构化重试、调用埋点
  └── infrastructure  Provider 客户端缓存 · AES-GCM · 本地文件存储
        │
PostgreSQL 16（JSONB + Flyway）  +  本地磁盘文件
```

关键取舍：

- **契约先行**：先改 `contracts/openapi.yaml`，再实现后端并跑契约一致性测试，前端类型由契约生成；
- **结构化输出统一收口**：JSON 模式 + 低温度 + 本地修复 + 带错误反馈重试（≤3）+ 本地兜底校验；
- **跨场洞察不调用 LLM**：PostgreSQL JSONB 原生聚合，快且稳定；只有单场复盘分析调用模型。

## 快速开始

### 前置要求

- JDK **21**（必须）、Maven 3.9+
- Node.js 20 LTS+、npm 10+
- Docker Engine 25+ 与 Docker Compose v2

### 1. 配置

```bash
cp .env.example .env
```

至少填写两项：

| 变量 | 说明 |
|---|---|
| `APP_SECRET_KEY` | Provider API Key 的 AES-GCM 主密钥，缺失时后端启动失败 |
| `DB_PASSWORD` | 数据库密码，与 Compose 保持一致 |
| `EVAL_CORPUS_DIR`（可选） | 仓库外私有评测语料目录，如 `D:/AfterRoundData/llm-eval/cases`；留空时使用内置 4 份公开合成样例 |

生成主密钥（PowerShell）：

```powershell
$bytes = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
[Convert]::ToBase64String($bytes)
```

### 2. 启动数据库

```bash
docker compose up -d postgres
```

### 3. 启动后端

```bash
# macOS / Linux
set -a && source .env && set +a
cd backend && mvn spring-boot:run
```

```powershell
# Windows PowerShell
Get-Content .env | Where-Object { $_ -match '^\s*[A-Za-z_][A-Za-z0-9_]*=' } | ForEach-Object {
  $kv = $_ -split '=', 2
  [Environment]::SetEnvironmentVariable($kv[0].Trim(), $kv[1].Trim(), 'Process')
}
Set-Location backend
mvn spring-boot:run
```

健康检查：`http://localhost:8080/actuator/health`

### 4. 启动前端

```bash
cd frontend
npm ci
npm run dev
```

打开 `http://localhost:5173`，`/api` 已代理到 `8080`。

### 5. 配置模型并验收

1. 左下角「设置 → 模型服务」新增服务商（`baseUrl` 按厂商文档填写，多数以 `/v1` 结尾；客户端会在其后追加 `/chat/completions` 与 `/models`，DeepSeek 等带不带 `/v1` 均可），保存后自动拉取上游模型并做连通测试；首个模型会自动设为全局默认，如需更换请到 LLM 工作台「模型与绑定」修改；
2. 简历中心上传 PDF / DOCX / DOC / TXT（≤5MB）或粘贴文本，等待分析完成；
3. 岗位库粘贴 JD → 等待解析 → 选简历发起匹配；
4. 面试复盘录入文本 → 等待分析 → 确认生成改进行动；
5. 打开求职洞察查看跨场聚合。

### 6. 可选：导入演示数据

想直接看到完整效果（简历报告、JD 匹配、5 场复盘、跨场洞察、Offer 对比），在后端运行且已配置全局默认模型后执行：

```bash
node scripts/seed-demo.mjs
```

脚本走真实 API，按公司名、岗位标题、简历姓名、投递与轮次复用已有数据，可重复执行；首次运行需要调用模型生成分析结果，耗时取决于上游速度。后端不在 8080 时传地址：`node scripts/seed-demo.mjs http://localhost:8081`。

更完整的配置项、部署方式、多设备使用与接口清单见 **[开发手册](docs/开发手册.md)**。

## 测试与 CI

```bash
# 后端：单元 + 契约 + Testcontainers 集成 + JaCoCo 门禁
cd backend && mvn test

# 前端：构建（含契约类型生成与类型检查）
cd frontend && npm run build

# 前端：单测与 E2E（E2E 全 mock，无需后端）
cd frontend && npm test
cd frontend && npm run test:e2e

# 契约校验（必须 0 error / 0 warning）
npx @redocly/cli lint contracts/openapi.yaml
```

**LLM 回归评测（可选）**：语料随应用发布在 `backend/src/main/resources/llm-eval/cases/`，历史基线在 `backend/src/main/resources/llm-eval/baselines/`；默认 `mvn test` 不调用模型。配置 `EVAL_BASE_URL` / `EVAL_API_KEY` / `EVAL_MODEL` 后，按 [语料规范](docs/LLM评测集语料规范.md) 第 12 节运行，报告输出到 `backend/target/llm-eval/report.md`。CLI 生成基线只写 `backend/target/llm-eval/baselines/`（可用 `EVAL_BASELINE_OUT` 覆盖），源码目录保持干净；产品内的基线只走数据库：完成运行后点「设为基线」贴标签，不重跑。

**LLM 工作台**：侧栏底部「LLM 工作台」可查看和修改所有提示词与模型绑定，在「评测与基线」手动跑场景语料并自动与基线/可比运行对比。提示词发布后立即生效，但不会自动触发评测；是否运行、是否设为基线必须由用户主动发起。提示词页可把当前生效的 12 组提示词导出为 JSON。评测历史与场景「上次运行」不展示历史 JSON 基线导入的合成运行；「评测与基线」对比下拉仍可选这些历史运行。

CI 在 push 到 `main` 或创建 / 更新 PR 时自动运行；也可在 Actions 页面点「Run workflow」，或执行 `gh workflow run ci.yml` 手动触发。

| 指标 | 当前 |
|---|---|
| 后端测试 | 311 tests，CI 含真实 PostgreSQL 集成测试；JaCoCo 行覆盖 ≥85% 门禁 |
| 前端测试 | Vitest 55 + Playwright 28 E2E（已本机执行通过） |
| 契约 | 111 端点，1.29.0，lint 0 error / 0 warning |
| CI | GitHub Actions 三 job：契约 / 后端 / 前端，全绿 |

## 目录结构

```
afterround/
├── backend/            Spring Boot 3.5 + Java 21
├── frontend/           Vue3 + TypeScript + Vite
├── contracts/          OpenAPI 唯一接口源
├── docs/               需求文档、开发手册、演示脚本、项目全记录、进度与会话
├── .github/workflows/  CI
├── docker-compose.yml  PostgreSQL + 后端
└── README.md
```

## 文档导航

| 文档 | 说明 |
|---|---|
| [开发手册](docs/开发手册.md) | 完整配置、部署、多设备、接口清单、前端实现、测试与协作流程 |
| [文档治理与弃用台账](docs/文档治理与弃用台账.md) | 文档状态索引、弃用项与替代、数据清理边界、回溯与验收检查 |
| [数据存储与数据库版本管理](docs/数据存储与数据库版本管理.md) | JAR / PostgreSQL / 本地磁盘 / 内存各存什么，SQL 位置与改表版本规则，备份恢复 |
| [技术选型与架构说明](docs/技术选型与架构说明.md) | 技术栈、选型理由、备选方案、代价与重评条件 |
| [LLM 评测集语料规范](docs/LLM评测集语料规范.md) | 语料分层、目录结构、meta/expect 规范、脱敏与基线规则 |
| [需求文档](docs/superpowers/specs/面后（AfterRound）需求文档.md) | 唯一需求源：业务规则、验收标准、数据模型、里程碑 |
| [功能实现对照表](docs/功能实现对照表.md) | 每条需求是否完成、代码位置、前端操作路径与剩余缺口 |
| [接口契约](contracts/openapi.yaml) | 唯一接口源（OpenAPI 3.1），可直接预览或生成客户端 |
| [5 分钟演示脚本](docs/5分钟演示脚本.md) | 演示前准备、时间轴、点击路径、话术、追问与兜底 |
| [项目全记录与 AI 协作方法论](docs/项目全记录与AI协作方法论.md) | 时间线、设计决策、实现地图、协作实录与问题案例 |
| [CI/CD 方案](docs/ci-cd-plan.md) | CI 三 job 的落地过程与 Linux 环境问题复盘 |
| [进度与会话](docs/agent-memory/PROGRESS.md) | 当前进度、关键决策与逐次会话记录 |
| [v1.1.0 结项审计](docs/agent-memory/audits/2026-11-30-v1.1.0-closure.md) | 结项问题、根因、修复与验收证据 |

## 授权与使用

本仓库目前**未附带开源许可证**（没有 `LICENSE` 文件），默认保留所有权利：

- 欢迎阅读、学习与交流，也欢迎提 Issue 讨论设计；
- 未经作者书面许可，不得复制、修改、分发代码或用于商业用途；
- 如需在其它项目引用代码，请先联系作者确认授权方式。

第三方依赖遵循各自许可证。产品名「面后 / AfterRound」仅用于本项目展示，未做商标注册；公开商用前请自行完成商标与合规检查。
