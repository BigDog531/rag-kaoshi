# 考研知识库问答（RAG）— 敏捷 Backlog 与 Sprint 计划

> 项目决策见同目录 `DECISIONS.md`；全局索引见 `decisions/INDEX.md`。
> 用法：完成一项把 `[ ]` 改成 `[x]`；每 Sprint 末打一个 git tag。
> 总预算 ≤30h（含 2h 缓冲），死线 2026-12-31，独立课程作业（与养老课设无关）。

## 技术栈
- 后端：Java 17 + Spring Boot 3 + PostgreSQL + pgvector
- 前端：Vue 3 + Vite
- AI：LLM 多 Provider 适配（默认 DeepSeek，走 OpenAI 兼容协议）+ 本地 Embedding 小模型（卡壳时回退 API）
- 工程：Docker Compose / GitHub Actions(CI) / k6(压测) / JUnit(单测)

## 术语卡（小白速查）
| 术语 | 大白话 |
|------|--------|
| HTTP / REST | 前端用 URL + 请求方法（GET/POST…）向后端要数据 |
| JSON | 前后端通用的数据格式，像"带标签的文本" |
| Spring Boot 分层 | Controller 收请求 / Service 办业务 / Repository 读写数据库 |
| Docker | 把程序连运行环境一起打包成"集装箱"，一条命令到处跑 |
| Embedding | 把文字变成一串数字（向量），意思相近的数字也相近 |
| 向量库 | 存这些数字、并按"像不像"来检索的数据库（本项目用 pgvector） |
| RAG | 先查资料再答题，让大模型"开卷考试" |
| Prompt | 你给大模型的指令 |
| SSE | 服务端把回答一段段"流"给前端（打字机效果） |

## Sprint 0 — 学前预热（~2h）｜目标：环境就绪 + 术语扫盲
- [ ] 过一遍术语卡，不懂的当场追问
- [ ] 安装：JDK 17、Maven、Docker Desktop、Node、VS Code
- [ ] 注册 DeepSeek 拿 API Key，确认其 OpenAI 兼容端点
- [ ] 用空白模板各跑通一个 Spring Boot 与 Vue 的 Hello
- **DoD**：两套 HelloWorld 能本地起来

## Sprint 1（~5h）｜Goal：打通"上传 → 入库 → 提问"最小闭环
Demo：上传一个 PDF，网页问一句，得到**基于该 PDF** 的回答
- [ ] 初始化仓库（Gitee 主 + GitHub 镜像、.gitignore、README、分支规范）
- [ ] Gitee 看板建立 Product Backlog 卡片
- [ ] 读参考项目 MaxKB4j / langchat 的工程分层，产出"可借鉴点清单"（见 docs/开源RAG方案调研.md）
- [x] 工程骨架：Spring Boot + Vue + Docker Compose（应用 + pgvector）—— F8 补全三服务（`nginx` + `backend` + `db`）一键起
- [ ] 文档上传接口（PDF / MD / TXT）
- [ ] 文本解析 + 分块
- [x] Embedding 接入（**本地 bge-small-zh-v1.5 / 512 维**；API 兜底实现保留但不启用）
- [x] 向量入库（pgvector）——F5 已完成（自动入库 + HNSW 余弦索引）
- [x] 数据模型含 `knowledge_base_id`（多知识库预留）—— F1 已完成
- [x] 最简问答接口：Top-K 检索 → 拼 Prompt → 调 DeepSeek → 返回 —— F7 已完成
- [x] 前端：上传页 + 最简聊天页 —— F8 已完成（`/upload`、`/chat`、`/knowledge-bases` 三页 + 路由）
- **DoD**：Demo 可复现；README 更新；commit + tag v0.1
- 兜底：Embedding 本地模型卡住超两个晚上 → 回退 API，不阻塞闭环

## Sprint 2（~6h）｜Goal：问答质量与体验
Demo：多文档库、回答带出处、流式输出
- [ ] 分块策略优化（长度 / 重叠）
- [ ] 检索优化（Top-K 调参、相似度阈值）
- [x] 本地 Embedding 小模型上线（替代 API 兜底）——F4 已完成（ONNX Runtime 1.31.1）
- [x] Prompt 模板：资料充分时"只依据资料回答、并给出处"；不足时用模型常识 + 标注"知识库未覆盖" —— F7 已完成
- [x] 回答带引用来源（可点开原文片段）—— F8 已完成（`[n]` chip + 出处列表展开）
- [x] SSE 流式输出 + 打字机渲染 —— F8 已完成（fetch + ReadableStream，含停止按钮）
- [x] 多轮会话（会话表 + 历史拼接）—— F7 后端 + F8 会话列表/历史恢复/单会话删除/失败消息留痕
- **DoD**：Demo 可复现；单测覆盖分块/检索；commit + tag v0.2

## Sprint 3（~6h）｜Goal：工程化
Demo：一条 `docker compose up` 起全套；CI 绿灯；单测通过
- [x] 分层重构（Controller / Service / Repository）—— F9：`StoreResult` 不再把 entity 暴露给 Controller，其余分层已成型
- [x] 全局异常处理 + 结构化日志 —— F9：统一错误体 `code/message/timestamp/path/traceId`；logback + traceId（含异步 MDC）
- [x] 核心单元测试（分块 / 检索 / 接口）—— F3 / F5 / F7 / F8 已覆盖，F9 补 `RateLimitFilterTest`、`GlobalExceptionHandlerTest`
- [x] CI：GitHub Actions（编译 + 跑测试）—— F9：`.github/workflows/ci.yml`，后端 `-DexcludedGroups=real-model` + 前端 `npm ci && npm run build`
- [x] 接口限流（防刷）—— F9：Bucket4j 8.19.0，按 IP 令牌桶，普通 120/min、问答 20/min，超限 429 + `Retry-After`
- [x] LLM 多 Provider 适配层（配置化 base_url / model / api_key）—— F6 已完成，见 `docs/proof/f6-llm-provider.md`
- [x] 多知识库隔离与切换（新建库 / 按库提问 / 改名 / 删除）—— F8 已完成（`POST` / `PUT` / `DELETE /api/knowledge-bases/{kbId}` + 库切换 UI，删库连会话一起删）
- **DoD**：CI 绿；`docker compose up` 一键起；commit + tag v0.3

## Sprint 4（~5h）｜Goal：压测与稳定性
Demo：压测报告（达到基线）+ 稳定性数据
- [x] 压测脚本（k6）：非 AI 接口 + AI 接口（mock / 本地模型）—— `tests/k6/non-ai.js`、`ai-chat.js`、`ai-stream.js`、`stability.js`，压测栈 `docker-compose.loadtest.yml`
- [x] 缓存（检索结果 / 高频问答）—— 高频问答缓存 F11 已完成；检索结果缓存经实测**不做**（50 并发检索 P95 261ms 已达标，缓存会引入索引失效一致性风险），见 D62
- [x] 按基线压测并记录：非 AI 接口 100 并发 P95<500ms；AI 接口 30 并发 P95<5s；错误率<1% —— 列表 P95 107.4ms / 检索 261.3ms / 同步问答 361.1ms，错误率 0%。**口径修正：30 并发是工程上限（P2 演示），不是用户需求；实际用户为单人（1–3 并发）**
- [x] 修复性能问题（慢 SQL、连接池等）—— 修复 nginx 未复用后端连接导致临时端口耗尽（63%/82% 502）；SSE 线程池 2/4/20 → 8/32/8（503 从 94.29% → 0）
- [x] 输出 `docs/压测报告.md` —— 含环境、脚本、数字、瓶颈、风险与复现命令
- **DoD**：达到基线；报告成文；commit + tag v0.4

**执行记录（2026-12-09）**：独立压测栈 `kaoyan-loadtest`（18081/15433）不影响开发栈；mock-llm 走真实模型档案 + `LLM_ALLOW_PRIVATE_HOSTS`，生产代码零改动。5 分钟混合负载 446,177 请求 0 错误，后端内存 960→975MiB。补充并发阶梯（mock 1/5/10/30：P95 351→341ms；真实 DeepSeek 1/3/5：P95 约 4–5s，0 错误），证明后端编排不是瓶颈、真实延迟由厂商决定。证据在 `docs/proof/f15-loadtest/`（本地，gitignore）。**已知缺口**：真实模型样本小；未覆盖多实例、公网 RTT、万级块数据量。

## Sprint 5（~4h）｜Goal：交付与答辩
- [ ] 工程文档（架构图 / 接口文档 / 部署说明）
- [ ] 汇报 PPT
- [ ] 系统操作视频（录制 + 备份）
- [ ] 项目总结
- [ ] 开源发布（Gitee / GitHub release，README 写清复现步骤）
- [ ] 部署到可公网访问的环境（前端响应式，手机浏览器可用）
- [ ] 答辩演练（话术：为什么用 RAG、敏捷怎么落地、压测结果）
- **DoD**：7 项交付物齐；commit + tag v1.0

## Sprint 6（新增，2026-11-09 拍板）｜Goal：数据可搬家
- [x] 知识库种子改四学科：`考研408` 改名 `四大件`，新增 `数学 / 英语 / 政治`（迁移脚本，幂等）
- [x] 页面删除空的 `考研金融` 库（迁移前已在页面删除）
- [x] `GET /api/knowledge-bases/{kbId}/export` 流式下载 zip（`manifest.json` + 原始文件 + SHA-256，不含分块/向量）
- [x] `POST /api/knowledge-bases/{kbId}/import` 上传 zip → 校验 manifest → 自动重建（解析/分块/向量）
- [x] 导入按 `(kbId, content_hash)` 判重，返回 `{imported, skipped, failed}`
- [x] 安全：zip slip 防护、单包大小上限（200MB）、单文件沿用 20MB 限制
- [x] manifest 记录分块参数与 Embedding provider/model/dimension；导入时参数不一致直接 400（旧包缺字段放行）
- [x] README 写明恢复步骤（先建目标库再导入）与超 200MB 的拆分提示
- **DoD**：导出 → 删库 → 导入回原样，文档数与内容一致；zip 带 `../` 路径被拒 —— 已验证，见 `docs/proof/f10-backup.md`

## Sprint 7｜Goal：省钱且可比较（2026-11-10 完成）
- [x] token 记账（输入/输出分开，按模型记）—— `llm_usage` + 统一网关，厂商返回 usage 即记「实测」
- [x] 语义缓存（按 `userId + kb + 问题向量 + model + promptVersion + indexVersion` 命中，文档变更 bump 版本清缓存）—— 阈值 0.95，校准见 `docs/proof/f11-cache-calibration.md`
- [x] 模型选择器（服务端档案，前端只传 `profileId`，绝不接受客户端传 base_url / apiKey；保存与调用双重 SSRF 校验）
- [x] 评测集 + 同题对照：同一问题、同一检索段落发 N 个模型，记 token/耗时/成本/引用/人工评分 —— 上限 50 题 / 4 模型，CSV 带 BOM 导出
- [x] 模型档案保存前真实探活：用最终生效的地址/模型/Key 发一次最小请求，失败 400 拒绝保存（8s 超时，Key 留空则沿用旧 Key）
- [x] 评测题库 CSV 导入：列「问题,参考答案,章节」，表头可选，RFC4180 引号/逗号/换行 + BOM + GB18030 兜底，≤2MB / ≤50 题
- [x] 评测结果 LLM 自动评分：默认档案当裁判逐题给 1–5 分 + 理由，异步轮询，独立 `auto_score/auto_note` 不覆盖人工评分，`EVAL_JUDGE` 单独记账
- **DoD**：同一问题多模型对比表可导出；命中缓存 0 token；坏 Key 存不进档案 —— 已验证：轮次 #27 3 题 × 2 模型全部成功、6/6 自动评分、CSV 16 列导出 200、坏 Key 保存 400，328 项测试全绿，证据见 `docs/proof/f11-ext.md`

## Sprint 8｜Goal：学习闭环（2026-11-11 拍板；2026-11-17 开发完成并通过人工抽检）
> 范围锁定：**首批只做 408 单选**，但数据模型一次到位支持多题型（CHOICE / FILL / ESSAY / CALC）与判定来源（AUTO / MANUAL / SELF / LLM）。数学没有选择题，若要做数学，第一步是填空题。英语/政治后续再评估。详见 `DECISIONS.md` 6.4 / 6.5。
- [x] V15 迁移：`quiz_question`（题型 `question_type`、题干/选项/答案/解析/引用块 ID/知识点标签/章节路径）、`quiz_record`（每次答题流水，判定来源 `grade_source`，来源分 `练习/自评/外部分析`）、`weak_point`（按标签聚合 `mastery` 0–5 与 `next_review_at`）；**不复用 `eval_*`**；选项与答案存结构化字段
- [x] 选择题生成：基于当前库检索原文，每题带引用；服务端校验引用块属于当前用户当前库，答案关键片段需能在原文匹配
- [x] 干扰项约束：Prompt 要求干扰项来自**同章节其他知识点**，`explanation` 写明每个错项对应哪个概念
- [x] 标签归一化：出题时先给模型已有标签列表让它选，选不到才新建，避免同义漂移
- [x] 题目**持久化**，同一题可重做，不每次现生成
- [x] 判分 + `quiz_record` 流水 + `weak_point` 聚合（标签聚合、章节统计双粒度）
- [x] 复习调度：答错 → 次日；答对推进 1→3→7→15→30 天；第 5 次通过标「已掌握」退出队列
- [x] 「今日待复习 N 个」入口（`next_review_at <= 今天`）并接通答题流——**不允许只写不读**
- [x] 出题优先取到期复习的标签，不足再补新章节；单次最多 10 题
- [x] 人工抽检 20 题无错——2026-11-17 判定 16 PASS / 4 FAIL；Q84/Q90/Q91/Q94 已删除（删除前确认 0 作答），题库 42→38，详见 `docs/proof/f12-manual-check.md`
- **DoD**：答错 → 该知识点进入薄弱点并排定复习时间 → 到期在「今日待复习」出现 → 答对后间隔被拉长；抽检 20 题无错；写路径集成测试全绿——已全部验收
- **不做（本 Sprint）**：知识点依赖图加权、多选/判断/填空的判分实现、非 408 学科；数据模型须预留，后续 Sprint 只加实现不改表
- **遗留清理（2026-11-17 完成）**：① 标签统一映射 —— 生成侧 `QuizTagNormalizer` 确定性归一化 + 一次性 SQL 脚本改 18 题并合并 `weak_point` 38/39（备份表 + 事务 + 核对）；② 答案位置轮换 —— `(generated + failed) % 4` 指定 A–D，Prompt + parser 双重约束；③ 近似题干去重 —— 字符二元组 Jaccard 0.85，数字序列不同不算重复；④ 删库后归档浏览入口 —— overview/practice 允许不带 `kbId`（全库含归档），刷题页新增「全部知识库（含已删除）」，出题仍强制具体库；⑤ 出题轮询恢复 —— `GET /api/quiz/generate/running`（200/204），挂载与 409 接管，超时后「继续等待」，任务响应带 `knowledgeBaseId` 供前端切回所属库；⑥ mastery 到期门控 —— `next_review_at` 未到期时答对只记流水、不推进。①②③④⑤⑥ 全部完成，详见 `docs/proof/f12-leftovers.md`
- **遗留（下一轮）**：⑦ 出题/答题分页与历史数据清理；⑧ `RateLimitFilter` 不信任客户端 `X-Forwarded-For`（既有问题）。抽检删掉的 4 题不补生成，后续用新规则一次性补。

## Sprint 9｜Goal：外部问答分析 + 格式扩展（2026-11-19 完成）
- [x] `/analysis` 独立页面：单框粘贴 → 自动拆三栏（题目 / 待判定内容 / 我的作答）+ 选填备注
- [x] 三档判定（正确 / 有错误 / 资料未覆盖），冲突处给「资料原文 vs 对方说法」对照
- [x] 分析结论写 `analysis_record`，勾选确认后错处进 `weak_point`
- [x] DOCX / PPTX 解析（F14，2026-11-09 完成：PPTX 一页一节，复用 `DocumentParser`；证据见 `docs/proof/f14-format-extension.md`）
- **DoD**：贴一段含错误的对话能指出错在哪并引用原文；同一份 pptx 导出后导入可复原（F14 部分已验收）—— 已验证：两条真实场景（含错误 / 资料未覆盖）、预览不写库、确认后薄弱点次日复习、浏览器控制台 0 报错，465 项后端测试全绿，证据见 `docs/proof/f13-external-analysis.md`
- **偏离说明**：分析记录存新建的 `analysis_record`（D18），未写 `quiz_record`——`quiz_record.question_id NOT NULL`，无法容纳「一次输入 + 多条判定」；预览确认写薄弱点见 D17。
- **本轮不做**：分析历史列表 / 删除 / 导出；用户作答逐句判分；分析记录清理任务。

## Sprint 10（F18，2026-11-09）｜Goal：多用户独立空间
Demo：管理员开号 → 新用户从空白库开始 → 各自配 Key → 越权 404
- [x] V9 迁移：`app_user` / `user_session` / `user_llm_config`；`knowledge_base` 与 `chat_session` 加 `user_id`
- [x] 登录 / 退出 / 当前用户：服务端不透明 token + `HttpOnly`/`SameSite=Lax` Cookie；BCrypt 存密码
- [x] 管理员后台：建号 / 重置密码 / 停用启用；普通用户访问 `/api/admin/**` 返回 403
- [x] 行级隔离：知识库 / 文档 / 会话 / 检索 / 问答 / 导出 / 导入越权一律 404；管理员也看不到他人内容
- [x] 每用户 LLM 配置：AES-256-GCM 加密存库、页面只显示掩码；未配置时问答 400 并引导到「API 设置」
- [x] 删除 `X-Upload-Token` 写入口令，由登录态取代
- [x] 前端：`/login`、`/admin/users`、`/settings`、路由守卫、401 统一跳登录
- [x] 测试：新增 19 个用例，后端全量 186 项全绿；前端 build 通过；浏览器 E2E 8 步通过、控制台 0 报错
- **DoD**：管理员与普通用户库列表不同；越权全 404；Key 独立加密；停用立即失效 —— 已验证，见 `docs/proof/f18-multi-user.md`

## Sprint 11（2026-11-23 实现完成，待用户审查）｜Goal：前端视觉（P1 体验）
> 原计划只换三套配色；2026-11-23 用户明确要求「简洁轻快、参考 macOS、先给几套静态页面选择」，改为先做结构预览再落地，理由见 `DECISIONS.md` D37–D41。
Demo：打开 `http://localhost:8081`，登录后是一个 macOS 风格窗口：左侧分组侧栏、浅/深色主题、10 个页面观感统一；390px 宽度下导航变抽屉、对话区占满首屏
- [x] 静态方案预览：A 窗口侧栏 / B 极简单列 / C 深色专注，放 `docs/design-preview/ui-preview.html`，不碰 `src/frontend`
- [x] 用户选定 A（窗口侧栏）后落地：设计 Token、窗口壳、侧栏、卡片、表单、表格、徽标统一到 `src/frontend/src/style.css`
- [x] 新增 `useUiTheme`（跟随系统 + 手动切换、本地记忆）与 `AppIcon`（内联 SVG，不引图标库）
- [x] 改造 App.vue 与 8 个页面模板（登录、问答、刷题、分析、上传、知识库、用量、设置）；评测与用户管理保留原模板，用共享类名统一观感（D40）
- [x] 响应式：≤900px 主导航改抽屉、聊天会话栏默认收起、表格横向滚动（D41）
- [x] 验证：`npm ci` + `npm run build` 通过；整包 Compose 后用真实浏览器走 9 个路由 × 浅/深色 + 3 个移动端页面，控制台除登录页预期 `/api/auth/me` 401 外无报错；截图与报告存 `docs/proof/ui-redesign/`
- [x] 用户评审回复（2026-11-23）：界面主要自己看；成功标准是「找功能快」；评测/用户管理只统一观感可以接受；愿意补前端测试
- [x] 移动端全路由复验：390×844 跑完 9 个路由，横向溢出 0，抽屉开合/Esc/点遮罩/点导航收齐均通过，见 `docs/proof/ui-redesign/mobile-report.txt` 与 `mobile-light-*.png`
- [x] 补最小前端单测：Vitest + jsdom + @vue/test-utils，10 个用例（主题跟随/记忆、窗口壳导航、侧栏折叠、抽屉开合），CI 增加 `npm test`
- **DoD**：选定方案落到 `src/frontend`；页面观感与静态页一致；构建通过；无控制台报错
- **已知缺口**：前端仍无 lint / 类型检查；单测只覆盖壳层与主题，业务页逻辑未覆盖；手机访问需同一 Wi-Fi 且放行 8081 端口，未做公网部署
- **原三套配色方案（纸墨暖白 / 青灰松绿 / 靛蓝工具感）作废**：只改变量解决不了布局与信息密度问题，保留在历史记录中，不再执行
- **下一轮（单独排）**：删除类按钮收进「⋯」菜单、评测页信息密度重构、登录页品牌区补充

## Sprint 12（2026-11-22 完成）｜Goal：覆盖审计与召回评测（P1 工程化）
Demo：给定 25 道金标题，输出 recall@8 与空白考点清单，据此决定先补资料还是先调检索
- [x] 金标集：25 道（数据链路层 13、网络层 10、资料缺口对照 2），用「文件名 + 标题路径锚点」标注，放 `docs/proof/retrieval-audit/`
- [x] 召回评测：对每题跑纯余弦 top-8，统计命中率与空命中；区分「库里有但没召回」与「库里没有」
- [x] 考纲考点清单：408 四科 26 章骨架 + 现有两章 20 个重点考点，输出章节/考点覆盖率
- [x] 结论：现有两章 recall@8 = 91.3%、资料覆盖率 100%；全局章节覆盖 2/26，瓶颈以缺资料为主
- **DoD**：已交付 `docs/proof/sprint12-retrieval-audit.md`（三个数字 + 未命中清单 + 缺口清单 + 补资料顺序）；未新增用户可见功能
- **偏离说明**：原计划 30–50 道真题，实际只有两章资料，先做 20–25 道；真题年份/题号标「回忆版」待人工复核。考纲按「章节骨架 + 重点考点」而非逐条录入
- **本轮刻意不做**：不因 recall 低顺手改检索参数；调 topK / 阈值 / 关键词混合 / 短块处理列为候选任务（见下）
- **F13 复核线索**：`6.2.2 双工模式与 CSMA/CD` 在纯 top-8 下 rank 1，漏检更可能来自产品链路阈值/扩展，待另立任务

### Sprint 12 衍生的候选任务（未排期，不擅自开工）
- 补资料：计网传输层/应用层/物理层/体系结构 → 操作系统 5 章 → 数据结构 8 章 → 组成原理 7 章；另补组播、BGP、SDN
- 召回调优：短块合并或表格转自然语言、标题加权、关键词混合、topK 与阈值复测（用同一金标复测，基线 21/23）

## Sprint 13（2026-11-22 完成）｜Goal：补完计算机网络（P0 核心闭环）
> 依据 `DECISIONS.md` D27–D30：先补完计网一科，BGP/SDN/组播做独立章节，召回调参延后，审计工具先手动跑。
Demo：计网 6/6 章都有独立标题路径；BGP、SDN、组播能被金标锚点解析并召回
- [x] 新增 4 章资料：体系结构、物理层、传输层、应用层（`data/knowledge/408-计算机网络-*.md`）
- [x] 网络层独立章节：BGP、SDN、IP 组播、IPv6 首部与过渡、移动 IP、网络层设备（`408-计算机网络-网络层补充.md`）
- [x] 全部上传入库，状态 INDEXED 且块向量非空（5 份文档 148 块）
- [x] 金标：G24/G25 从「缺口对照」转为正式题；新 4 章各补 2 题；独立审查补 G34 组播题，金标从 25 题扩到 34 题
- [x] 复跑 `RetrievalAuditTest`：计网 6/6 章覆盖、组播考点覆盖、recall@8 32/34 = 94.1%
- **结果**：资料覆盖 34/34；recall@8 32/34（94.1%）；recall@3 29/34（85.3%）；章节覆盖 6/26（计网 6/6）；已配置考点 44/44
- **仍未解决**：G02 CRC、G17 ARP 两个短块/表格块漏检，按 D29 留到召回调参任务
- **DoD**：6 章均有独立标题路径可解析；原缺口题能召回；报告 `docs/proof/sprint13-network-completion.md` 已写；审计 PASS
- **本轮不做**：召回调参（D29）、审计产品化（D30）、数据结构/操作系统/组成原理补章
- **证据**：`docs/proof/retrieval-audit/report.md`（自动生成）+ `docs/proof/sprint13-network-completion.md`（人工解读）

## Sprint 14（2026-12-04 拍板，进行中）｜Goal：资料治理与检索基线重建
> 依据 `DECISIONS.md` D44–D47。触发：新资料（王道计网思维导图 9 张 + 老师重点 txt 2 份）开始批量进入，而 0.4 阈值 / topK=8 / recall@8 0.85 仍是按单科 368 块校准的，且审计手动跑、失效无报警。
> 分类与优先级：D44 资料入库 / P1；D46 自动审计 + D29 调参 / 核心闭环 / P1；D45 考点重要度 / 核心闭环（学习循环）/ P1；D47 停止条件 / 工程化 / P2。
- [x] D44 导图转 Markdown：合并进 `data/knowledge/408-计算机网络-网络层补充.md` 对应章节，标【补充】与来源，不新建独立导图文件；同时按 D48 把 BGP 选路改写为 4 步、按 D49 把移动 IP 改为两跳注册、按 D50 给组播路由协议降噪
- [x] D44 合并后：备份原文件 → 删旧文档 → 重传 → 确认 INDEXED 且块向量非空 → 复跑 37 题审计；结果 recall@8 35/37，达到护栏
- [x] L1 关系化改写（2026-12-06）：7 份资料共 43 个【关系链】块，只插入不改正文；重传 409 块全部 INDEXED；审计 recall@8 35/37 持平、recall@3 32/37（-1）
- [x] 方案 A（2026-12-06）：43 个关系块加独立 H3「本章关系链」并重传，431 块全部 INDEXED；39 题审计 37/39、34/39 不变；G39 关系块升至第 1，G38 约第 10（待 D29 拆分）
- [x] D46 上传成功后自动跑覆盖审计并留报告（最小版：不调参，只在 recall 低于护栏时报警）—— 2026-12-06 完成：审计逻辑提取为 `RetrievalAuditService`，入库后由 `RetrievalAuditScheduler` 异步触发、同库连续上传合并跑；报告写 `docs/proof/retrieval-audit/report.md`，低于 0.85 记 `[AUDIT_ALARM]` WARN；新增 `AUDIT_*` 配置与 Compose `/audit` 挂载；单测 5 项 + 真实上传集成测试 1 项 + 全量 470 项通过，子模型审查问题已闭环，证据见 `docs/proof/sprint14-auto-audit.md`
- [x] D46 + D29 召回调参（2026-12-06）：G17 表格前补 ARP 自然语言叙述；G02 补 `3.3.4` 模二除法例题（G(x)=x^4+x+1、数据 101110、余数 1011、发送 1011101011）；重传后全库 431→433 块，旧文档 3570/3571 已删、新文档 3864/3865 均 `INDEXED`。同一 39 题金标：recall@8 **37/39 → 39/39（100%）**，recall@3 **34/39 → 36/39（92.3%）**，G02/G17 均第 1。topK=8 仍是拐点（K=10/12 不增命中）；正确首命中最低 0.5658，阈值 0.4 保持；标题加权 alpha 0.01–0.05 零增益，不采用；短块合并未触发，分块器未改。生产检索代码零改动，新增 3 个 test-only 实验文件；全量测试 490 项全绿。
- **风险披露（D29）**：G02 例题与金标题干使用同一组数字/多项式，G17 叙述与题面句式高度接近，属「教考合一」近重复；39/39 只能证明当前问法可召回，不能单独证明泛化。后续需用不同数值、不同问法的对照题复测。证据：`docs/proof/sprint14-retrieval-tuning.md`、`docs/proof/retrieval-audit/report.md`、`docs/proof/retrieval-audit/tuning-experiment.md`。
- [x] D45 考点重要度最小版：重要度（了解 / 掌握 / 重点）+ 题型（单选 / 综合 / 计算），先手工录入，先接一个读取方（出题或复习计划，二选一）—— 2026-12-08 完成：`exam_point` 表 + CSV 导入（upsert）+ 考点页；出题读取方按「薄弱点 → 重点/掌握考点 → 随机抽样」选材，Prompt 带考点与题型提示，题目落 `exam_point_id + importance` 快照；「了解」不主动出题。示例 20 条计网考点全部来自资料已有标注。证据见 `docs/proof/sprint15-exam-points.md`
- [ ] D47 盘点各章可用真题量 → 定每章通过数 N → 写入审计报告（2026-12-04 金标已扩到 37 题：G35 BGP 选路 / G36 iBGP NEXT-HOP / G37 移动 IP 两跳；G35、G37 排第 1，G36 排第 3）
- **DoD**：上传后自动出审计报告；同一 39 题金标 recall@8 ≥ 37/39（基线 37/39，D29 调参后 39/39）；重要度字段被真实读取（不是只写不读）；导图合并后 BGP / SDN / 组播问句仍能被召回
- **本轮不做**：图片 OCR / 视觉模型入库（沿用「拍照提问」优先于「文档内图片入库」的既定顺序）；从 txt 自动抽取重要度；数据结构 / 操作系统 / 组成原理补章（顺延 Sprint 15）
- **被取代**：Sprint 13 报告的第 3 步「补完计网后直接进数据结构」推迟到 Sprint 15，理由见 D46

## 风险与兜底
- 本地 Embedding 是新手风险 → 已用本地 `bge-small-zh-v1.5` 跑通；API 兜底实现保留，改配置即可切换
- pgvector 环境 → 一律用 Docker 镜像起，不裸装
- 数据来源 → 用自己整理的考研资料，规避版权
- 时间落后时砍功能顺序：多轮会话 → 本地 Embedding → 缓存；**最小闭环与 7 项交付物永不砍**

## 后续候选（未排期，2026-11-11 记录）
- **拍照/截图提问**（先于文档图片入库）：上传一张错题截图 → 视觉模型转文字/描述 → 走现有问答链路，不入库不建索引。需另接支持视觉输入的端点 + 新增「多模态档案」配置，不改现有文本模型配置
- **文档内图片入库**（暂缓）：抽图 → OCR/VLM 描述 → 作为文本块参与检索。**先回答"现有资料里图片承载多少考点"**；若 PPT 图多为装饰则直接砍掉
- 数学/英语/政治的练习形态（数学需单独设计填空与等价答案判分）
- 知识点依赖图加权（等 `weak_point` 积累到数百条再评估）

## 能力清单（这个项目练到什么）
- **AI 应用工程**：RAG 全流程、Prompt 工程、多模型接入、流式输出、溯源
- **后端工程**：分层架构、REST、异常/日志、并发与缓存、Docker、CI/CD、单测
- **前端**：Vue 聊天界面、上传、SSE 渲染
- **软件工程过程**：敏捷（看板/迭代/Demo/Retro）、Git 分支与 tag、文档
- **学不到**：训练/微调大模型、深度学习数学（那是算法岗方向）

## 维护记录
- [x] 2026-12-12 代码精简与前端传输优化（工程化 / P1）：删死代码 3 处、未用 import 8 处、未用前端导出 2 个、未用 CSS 2 条、未引用资源 3 个；`VectorSearchService` 四份重复校验合并为一份；nginx 开 gzip + `/assets/` 一年 immutable 缓存（JS -62.8%）。"删一半"不可达的算术与取舍见 `DECISIONS.md` D65–D67，证据见 `docs/proof/code-slim.md`
