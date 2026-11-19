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
- [ ] 压测脚本（k6）：非 AI 接口 + AI 接口（mock / 本地模型）
- [ ] 缓存（检索结果 / 高频问答）
- [ ] 按基线压测并记录：非 AI 接口 100 并发 P95<500ms；AI 接口 30 并发 P95<5s；错误率<1%
- [ ] 修复性能问题（慢 SQL、连接池等）
- [ ] 输出 `docs/压测报告.md`
- **DoD**：达到基线；报告成文；commit + tag v0.4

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

## Sprint 11｜Goal：前端视觉（2026-11-11 定方向，未开工）
> 分两轮：先配色，后布局。配色是改变量，布局是动 8 个 Vue 模板，不合并。
- [ ] 静态配色对比页：同一套布局、含问答页/列表页/表单/按钮状态四个区块，三套配色并列，放 `docs/design-preview/`，**不碰 `src/frontend`**
- [ ] 三套候选：**纸墨暖白**（`#FAF8F3` / `#1F1D1A` / 朱砂 `#B4432E`）、**青灰松绿**（`#F5F6F4` / `#14181A` / `#0F6B5C`）、**靛蓝工具感**（`#F7F8FA` / `#0F172A` / `#2F5FD0`）；石墨暗色方案暂不做
- [ ] 用户选定后只改 `style.css` 的 CSS 变量（含暗色模式配套值），不重构模板
- [ ] 浏览器验收：问答/上传/知识库/评测四页切换无控制台报错，截图存 `docs/proof/`
- **DoD**：选定的一套落到 `src/frontend`，页面观感与静态页一致；无回归
- **下一轮（单独排）**：主导航从顶栏收进左侧窄栏、统一卡片宽度（720 / 1080 二选一）、删除类按钮收进「⋯」菜单

## Sprint 12（候选，2026-11-19 拍板为下一优先级）｜Goal：覆盖审计与召回评测（P1 工程化）
Demo：给定 30–50 道真题金标，输出 recall@8 与空白考点清单，据此决定先补资料还是先调检索
- [ ] 金标集：30–50 道近 10 年真题，标注正确 chunk / 文档，放 `src/backend/src/test/resources/` 或 `docs/proof/`
- [ ] 召回评测：对每题跑检索 top-8，统计命中率与空命中；区分「库里有但没召回」与「库里没有」
- [ ] 考纲考点清单：408 四科考点 × 是否有至少一个 chunk，输出覆盖率（分母 = 考纲考点数）
- [ ] 结论：recall 低 → 调 topK / 邻居扩展 / 关键词混合；空白多 → 按「真题频次 × 个人错题率」补资料
- **DoD**：能报出 recall@8 与考点覆盖率两个数字，并据此排出下一批要补的章节；不新增用户可见功能
- **为什么先不做页面**：先用一次性脚本/测试回答；指标稳定且真频繁使用后再产品化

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
