# rag知识问答库

基于 RAG（检索增强生成）的多知识库问答系统：上传 PDF / Word / PPT / Markdown / TXT，按知识库检索资料，再让大模型基于资料作答并给出处；并补齐刷题复习闭环与外部答案核对。

- 开源仓库：Gitee（主）<https://gitee.com/lea251/kaoyan-rag-qa> · GitHub（镜像）<https://github.com/BigDog531/rag-kaoshi>（均公开、MIT 协议，tag `v0.4` / `v1.0` / `v1.0.1` / `v1.0.2` / `v1.0.3`）
- 开源协议：MIT（Copyright © 2026 lea）
- 项目总结（含 AI 使用说明）：[docs/项目总结.md](docs/项目总结.md)
- 工程文档：[架构说明](docs/架构.md) · [接口文档](docs/接口.md) · [部署说明](docs/部署说明.md)
- 最新汇报 PPT（2026-12-30 今晚验收版）：`docs/ppt/defense-2026-12-30/考研知识库问答-课程验收汇报-2026-12-30.pptx`（含同名 PDF 兜底版；早期 12-25 19 页版与 12-28 14 页版保留在 `docs/ppt/` 对应目录）
- 系统操作视频：[docs/video/系统操作演示-2026-12-30.mp4](docs/video/系统操作演示-2026-12-30.mp4)（3分39秒真机录屏，已随 `v1.0.2` 入库；`v1.0.3` 起为男声 AI 配音 + 全片内嵌中文字幕版（1440×992，另附 `docs/video/系统操作演示-2026-12-30.srt`）；本地完整交付目录另存于 `交付验收-2026-12-30/06-系统操作视频/`，早期字幕稿 `docs/录屏字幕.txt` 仅作历史参考）

## 技术栈

- 后端：Java 17 + Spring Boot 4.1.1 + Spring Data JPA + PostgreSQL / pgvector
- 前端：Vue 3 + Vite
- AI：OpenAI 兼容协议的大模型 API（默认 DeepSeek）+ 本地 Embedding `bge-small-zh-v1.5`（512 维，ONNX Runtime，纯 CPU）
- 工程：Docker Compose、Maven Wrapper、Flyway（数据库迁移）、JUnit

## 目录结构

```
kaoyan-rag-qa/
├─ src/backend/      # Spring Boot 后端
├─ src/frontend/     # Vue 3 前端
├─ scripts/          # 初始化脚本等
├─ data/             # 运行时数据（上传文件等，不进 git）
├─ tests/            # 测试与压测脚本
├─ docs/             # 计划、调研与工程文档
├─ docker-compose.yml
├─ .env.example
├─ BACKLOG.md（需求池与 Sprint 记录，入库）
└─ DECISIONS.md（本地唯一决策记录，gitignore 不入公开仓）
```

## 本地启动（开发态）

前置：JDK 17、Node.js LTS、Docker Desktop。

```powershell
# 1. 准备环境变量
Copy-Item .env.example .env

# 2. 起数据库（pgvector）
docker compose up -d db

# 3. 下载本地 Embedding 模型（约 95MB；已下载会自动跳过）
.\scripts\download-embedding-model.ps1

# 4. 起后端（项目自带 Maven Wrapper，无需全局装 Maven）
#    注意 JAVA_HOME 必须指向 JDK 17，而不是机器上其他版本的 JDK
$env:JAVA_HOME = "C:\path\to\jdk-17"
cd src/backend
.\mvnw.cmd spring-boot:run

# 5. 起前端（另开终端）
cd src/frontend
npm install
npm run dev
```

后端健康检查：<http://localhost:8080/ping> 返回 `pong`
前端开发地址：<http://localhost:5173>（页面：`/chat` 问答、`/quiz` 刷题、`/learning` 学习闭环、`/analysis` 外部问答分析、`/upload` 资料上传、`/knowledge-bases` 知识库、`/exam-points` 考点、`/usage` 用量、`/eval` 评测、`/settings` API 设置、`/admin/users` 用户管理）

## 一键起全套（Docker Compose）

```powershell
Copy-Item .env.example .env      # 至少填 POSTGRES_PASSWORD / ADMIN_PASSWORD / APP_SECRET_KEY
docker compose up -d --build     # db + backend + nginx 三个服务
# 浏览器打开 http://localhost:8080 （端口可用 APP_PORT 改）
```

浏览器只访问 Nginx：前端静态文件由它托管，`/api/` 反向代理给 `backend`，SSE 已关闭响应缓冲；
前端路由用 `try_files` 回退到 `index.html`，`/chat` 直接刷新不会 404；
Nginx 放行 202MB 请求（普通文档仍由服务层限制 20MB，整库备份包限制 200MB）。
本机模型与上传文件分别挂载 `./data/models`、`./data/uploads`，容器重建不丢。

> 注意：默认 `APP_PORT=8080` 与开发态后端同端口。若开发态 `mvnw spring-boot:run` 还开着，
> 先停掉它，或 `$env:APP_PORT='8081'` 后再 `docker compose up -d`。
> 首次构建慢在拉基础镜像（temurin 17 约 700MB），属于网络问题，不是构建脚本卡死。

## 环境变量

| 变量 | 说明 | 默认 |
|---|---|---|
| `POSTGRES_DB` | 数据库名 | `kaoyan_rag` |
| `POSTGRES_USER` | 数据库用户 | `kaoyan` |
| `POSTGRES_PASSWORD` | 数据库密码 | 无，必须设置 |
| `POSTGRES_PORT` | 宿主机端口 | `5432` |
| `APP_PORT` | Compose 里 Nginx 对宿主机暴露的端口 | `8080` |
| `ADMIN_PASSWORD` | 管理员**初始**密码：只在 `admin` 还没有密码（占位 `!`）时写入，已有密码不覆盖 | 无，必须设置 |
| `APP_AUTH_RESET_ADMIN_PASSWORD_ON_STARTUP` | 临时设为 `true` 重启一次，按 `ADMIN_PASSWORD` 强制重置管理员密码；之后改回 `false` | `false` |
| `APP_SECRET_KEY` | base64 的 32 字节 AES 主密钥，用于加密用户 API Key；换值后旧密文不可解 | 无，必须设置 |
| `AUTH_ENABLED` | 是否启用登录校验（仅测试 classpath 可设 `false`；生产误设会启动失败） | `true` |
| `CSRF_ENABLED` | 写请求是否校验 CSRF 双提交 Cookie；仅排障时可临时关闭 | `true` |
| `AUTH_COOKIE_SECURE` | Cookie 是否只走 HTTPS；公网部署必须 `true` | `false` |
| `AUTH_SESSION_TTL_DAYS` | 登录态有效期（天），期间有请求会滑动续期 | `30` |
| `UPLOAD_DIR` | 上传文件存储目录（相对 `src/backend` 工作目录） | `../../data/uploads` |
| `BACKUP_MAX_PACKAGE_MB` | 整库备份包大小上限（MB） | `200` |
| `BACKUP_MAX_FILE_MB` | 备份包内单个文件大小上限（MB），与普通上传共用 20MB 闸门 | `20` |
| `BACKUP_MAX_FILES` | 备份包内最多文件条目数 | `500` |
| `LLM_PROVIDER` | 大模型厂商标签（只作日志/标识，适配统一走 OpenAI 兼容协议） | `deepseek` |
| `LLM_BASE_URL` | 大模型接口默认地址（设置页预填值；实际调用用各用户自己的配置） | `https://api.deepseek.com` |
| `LLM_MODEL` | 默认模型名（设置页预填值） | `deepseek-chat` |
| `LLM_TEMPERATURE` | 回答随机程度（0..2，越高越发散） | `0.3` |
| `LLM_MAX_TOKENS` | 单次回答 token 上限（外部分析与出题请求在此基础上至少取 4000，两者取较大值；用推理型模型返回空正文时可调到 8000） | `2048` |
| `LLM_TIMEOUT_MS` | 单次调用/流式连接超时（思考型模型外部分析慢时可调到 120000） | `60000` |
| `LLM_MAX_ATTEMPTS` | 仅 429/5xx/超时/IO 的最大尝试次数（4xx 不重试） | `3` |
| `LLM_BACKOFF_MS` | 重试退避基数（第 n 次等待 `n * backoff`） | `1000` |
| `LLM_CONNECTIVITY_CHECK` | 保存模型档案前是否真实调一次模型探活（失败拒绝保存） | `true` |
| `LLM_CONNECTIVITY_TIMEOUT_MS` | 探活请求超时（毫秒），比正式调用短 | `8000` |
| `EMBEDDING_PROVIDER` | Embedding 路线：`local`（默认）/ `api`（兜底） | `local` |
| `EMBEDDING_LOCAL_MODEL` | 本地 ONNX 模型路径 | `../../data/models/bge-small-zh-v1.5/model.onnx` |
| `EMBEDDING_LOCAL_TOKENIZER` | 本地 tokenizer 路径 | `../../data/models/bge-small-zh-v1.5/tokenizer.json` |
| `EMBEDDING_LOCAL_THREADS` | 本地推理线程数 | `2` |
| `EMBEDDING_BATCH_SIZE` | 一次推理/请求的条数 | `16` |
| `EMBEDDING_API_BASE_URL` | API 兜底地址（仅 `provider=api`） | 空 |
| `EMBEDDING_API_KEY` | API 兜底密钥（仅 `provider=api`） | 空 |
| `EMBEDDING_API_MODEL` | API 兜底模型名（维度必须 512） | 空 |
| `EMBEDDING_MAX_ATTEMPTS` | API 失败重试次数 | `3` |
| `EMBEDDING_BACKOFF_MS` | API 重试退避基数 | `500` |
| `INDEX_AUTO` | 上传解析完成后是否自动向量入库 | `true` |
| `RETRIEVAL_TOP_K` | 检索默认 Top-K（请求体可覆盖，1..50） | `8` |
| `RETRIEVAL_MIN_SIMILARITY` | 余弦相似度下限，低于即丢弃 | `0.4` |
| `RETRIEVAL_NEIGHBOR_EXPAND` | 是否对命中块做相邻块扩展 | `true` |
| `RETRIEVAL_NEIGHBOR_RADIUS` | 前后各扩几块（0 = 关闭） | `1` |
| `RETRIEVAL_EXPAND_TOP_N` | 只对分数最高的前 N 个命中块做扩展 | `3` |
| `RETRIEVAL_MAX_CONTEXT_CHUNKS` | 扩展后参与编号的块数上限 | `14` |
| `RETRIEVAL_MULTI_QUESTION_TOP_K` | 多题连问时每题独立检索的 Top-K | `3` |
| `RETRIEVAL_MULTI_QUESTION_MAX_PARTS` | 多题连问最多拆成几段 | `6` |
| `RETRIEVAL_LEXICAL_FALLBACK` | 术语词面兜底：问题含 IPv4/CIDR 这类拉丁术语时，先用 ILIKE 捞含该术语的块优先占名额 | `true` |
| `RETRIEVAL_LEXICAL_TOPK` | 词面候选最多占几个 Top-K 名额（0 = 关闭） | `4` |
| `RETRIEVAL_LEXICAL_MAX_TERMS` | 一个问题最多抽几个术语（0 = 关闭） | `3` |
| `AUDIT_AUTO_ENABLED` | 文档入库后是否自动跑覆盖审计（写报告 + 低于阈值 WARN） | `true` |
| `AUDIT_DATA_DIR` | 审计金标与报告目录（相对 `src/backend`） | `../../docs/proof/retrieval-audit` |
| `AUDIT_GOLD_FILE` | 金标文件名 | `gold-408-network.json` |
| `AUDIT_RECALL_FLOOR` | recall@K 回归护栏阈值 | `0.85` |
| `CHAT_MAX_QUESTION_CHARS` | 单次提问最大字数 | `2000` |
| `CHAT_HISTORY_MAX_MESSAGES` | 多轮时注入的历史消息条数上限（0 = 不带历史） | `12` |
| `CHAT_HISTORY_MAX_CHARS` | 多轮历史的总字数预算，超出从最旧开始丢弃 | `6000` |
| `CHAT_STREAM_CORE_SIZE` / `CHAT_STREAM_MAX_SIZE` / `CHAT_STREAM_QUEUE_CAPACITY` | SSE 流式线程池（压测后从 2/4/20 调大） | `8` / `32` / `8` |
| `APP_CHAT_TITLE_AUTO_ENABLED` | 首轮问答后自动生成 6–12 字会话标题（`false` 则保留首问截断的占位标题） | `true` |
| `CACHE_ENABLED` | 是否开启两级问答缓存（精确哈希 + 向量相似） | `true` |
| `CACHE_SIMILARITY_THRESHOLD` | 语义缓存命中阈值（0.95 经 10 组同义问法校准） | `0.95` |
| `CACHE_RETENTION_DAYS` | 缓存行多少天未被命中后清理 | `30` |
| `RATE_LIMIT_ENABLED` | 是否开启按 IP 的接口限流 | `true` |
| `RATE_LIMIT_DEFAULT_PER_MINUTE` | 普通接口每 IP 每分钟令牌数 | `120` |
| `RATE_LIMIT_AI_PER_MINUTE` | 问答接口每 IP 每分钟令牌数（单独配额） | `20` |
| `RATE_LIMIT_AUTH_PER_MINUTE` | 登录接口每 IP 每分钟令牌数（防暴力猜密码） | `10` |
| `RATE_LIMIT_MAX_TRACKED_IPS` | 内存中最多记录的 IP 数，超出按最久未访问淘汰 | `10000` |
| `RATE_LIMIT_TRUSTED_PROXIES` | 可信反向代理的 IP / CIDR（逗号分隔）；只有直连来源落在此范围内才解析 `X-Forwarded-For`（从右往左取第一个非可信地址），否则按直连 IP 限流 | `172.16.0.0/12` |

`.env` 已被 `.gitignore` 忽略，**密钥不要写进代码或提交到仓库**。

## 当前进度

- [x] F0 环境与工程骨架（已完成；Gitee 主仓与 GitHub 镜像均已公开并同步）
- [x] F1 数据模型（含 knowledge_base_id；Flyway 已建表 + 种子数据，当前共 23 张表，见 `docs/架构.md`）
- [x] F2 文档上传（PDF / Word / PPT / MD / TXT 上传到指定知识库 + 最简上传页；同库同内容按 SHA-256 自动去重）
- [x] F3 文档解析与分块（PDF / DOCX / PPTX / MD / TXT → chunk + 异步状态 + 最小前端）
- [x] F4 Embedding 接入（本地 `bge-small-zh-v1.5`，512 维；API 兜底可配置切换，默认不启用）
- [x] F5 向量入库与检索（自动入库 + HNSW 余弦索引 + 按知识库 Top-K 检索接口；93 项测试全绿）
- [x] F5 后地基加固（检索仅认 INDEXED、重启补入库 CHUNKED、状态守卫、前端轮询宽限）
- [x] F6 大模型调用与多 Provider 适配（OpenAI 兼容层 + 非流式/SSE 流式 + 重试边界 + 懒 Key 校验；111 项测试全绿，证据见 `docs/proof/f6-llm-provider.md`）
- [x] F7 RAG 问答（检索 + 编号化 Prompt + 生成 + 引用清理 + 多轮会话；同步与 SSE 两个接口；143 项测试全绿，证据见 `docs/proof/f7-rag-chat.md`）
- [x] F8 前端全量页面 + 新建库 + 会话历史 + Compose 三服务（Vue Router / Axios / fetch 流式 / 引用展开 / 多库切换 / Nginx 反代；原 161 项测试全绿；**2026-11-01 补丁后 179 项全绿**，证据见 `docs/proof/f8-frontend.md` 与 `docs/proof/f8b-*.png`）
- [x] F9 工程化（统一错误体 + traceId 日志 + Bucket4j 限流 + GitHub Actions CI + 多库隔离复核；182 项测试全绿，证据见 `docs/proof/f9-engineering.md`）
- [x] F10 备份 / 导出 / 导入（四学科种子 + 整库 zip 流式导出 + 导入重建 + SHA-256 判重 + zip slip/大小防护；容量上限 200MB，恢复需先建目标库；证据见 `docs/proof/f10-backup.md`）
- [x] F18 多用户独立空间（账号登录 + 行级 `user_id` 隔离 + 每用户自己的 LLM Key 加密存储 + 管理员后台开户；规格见 `.trae/documents/multi-user-isolation/spec.md`）
- [x] F14 格式扩展（DOCX / PPTX 解析：标题/正文/表格/PPT 备注入分块，PPTX 一页一节；图片跳过并在正文标注；216 项测试全绿，证据见 `docs/proof/f14-format-extension.md`）
- [x] F11 成本与质量（token 记账 + 两级语义缓存 + 多模型档案/SSRF 防护 + 评测集同题对照/CSV 导出；扩展：保存档案真实探活 + 题库 CSV 导入 + LLM 自动评分；328 项测试全绿，证据见 `docs/proof/f11-cost-quality.md` 与 `docs/proof/f11-ext.md`）
- [x] F12 学习闭环（408 单选出题带引用与干扰项约束 + 间隔重复复习 1→3→7→15→30 天 + 今日待复习 + 薄弱点 + 考点重要度参与出题；12-13 补足出题数量与「换一组」真换题；12-27 刷题页支持逐题删除，资料过期或来源已删的题可自行移除；12-28 刷题页支持按科目/章节/考点筛选、错题本、作答历史（正确率/平均用时）与错题重练；12-28 收口学习闭环：`/learning` 页 + `/api/learning/**` 6 个接口，串起统一学习记录 → 薄弱章节识别 → 针对性复习任务 → 完成反馈 → 下一轮迭代；证据见 `docs/proof/f12-*.md`、`docs/proof/e2e-learning-loop.log`、`docs/proof/learning-loop-page.png`）
- [x] F13 外部问答分析（粘贴外部 AI 回答 → 自动拆分题目/答案/我的作答 → 对照原文三档核对 → 确认后写入薄弱点；12-27 修复「问题首行 + 紧接解释」时解释被塞进题目栏，现按首行短问句独立作题目、短主题问句允许分析；12-28 增加最近分析列表、详情（原始输入/分析结果/已确认薄弱点快照）与删除记录；证据见 `docs/proof/f13-external-analysis.md`）
- [x] F15 压测与优化（独立压测栈 + mock 模型：100 并发非 AI / 30 并发 AI 错误率 0%，检索 P95 261ms、mock 问答 P95 361ms；修掉 nginx 连接复用与 SSE 线程池两个瓶颈；证据见 `docs/压测报告.md`）
- [x] F16 部署（部分）：Nginx 三服务 Compose 与局域网响应式（390px）已完成；**公网部署 / HTTPS / PWA 已于 2026-12-25 砍掉（D71）**，见 `BACKLOG.md` Sprint 16 砍需求记录
- [x] F17 交付物：`docs/架构.md`、`docs/接口.md`、`docs/部署说明.md`、`docs/项目总结.md`、汇报 PPT（最新版在 `docs/ppt/defense-2026-12-30/`，历史 12-25 / 12-28 版留存备查）、真实系统操作录屏 MP4（交付包 `06-系统操作视频/`，字幕与演示说明随附）。公网部署/PWA 已按需求裁剪砍除（D71），不计入未完成功能。

> 说明：上面 F5–F11 括号里的测试数是各自里程碑完成当时的数字，不是当前总数。当前口径（2026-12-30 JDK 17 + 隔离 Postgres 实测，`clean test`）：**后端 CI 口径 `-DexcludedGroups=real-model` 643 项、本地全量（含真实 ONNX 模型与金标审计）671 项，0 失败 0 错误 0 跳过；前端 Vitest 36 项（6 个测试文件）全过、`npm run build` 通过**。全量中的金标审计测试需要「四大件」语料在库（空库直接跑全量会有 2 项金标测试找不到锚点，属数据前提而非代码缺陷，详见交付包测试报告）。80 题金标 recall@8 100% / recall@3 95%，22 道换数值/换问法对照题 recall@8 95.5% / recall@3 50.0%（X10 抽象问法漏检）；D-001 选择题逐项自洽已修（问答 Prompt v10 在后续迭代继续收紧未覆盖口径，`docs/缺陷记录.md`）。

## 账号与多用户（F18）

**首次部署**：在 `.env` 里填 `ADMIN_PASSWORD` 与 `APP_SECRET_KEY` 后启动后端。
迁移会创建管理员账号 `admin`（首次用 `ADMIN_PASSWORD` 初始化密码），现有「四大件 / 数学 / 英语 / 政治」
四个知识库归管理员私有。新用户由管理员在「用户管理」页手动开户，**不开放自助注册**。

**改管理员密码**：登录后在「用户管理」页对自己「重置密码」即可，重启不会覆盖。
忘记密码时把 `.env` 的 `APP_AUTH_RESET_ADMIN_PASSWORD_ON_STARTUP=true` 重启一次，
用 `ADMIN_PASSWORD` 强制重置，然后改回 `false`。

**CSRF 防护**：登录后服务端下发可读的 `XSRF-TOKEN` Cookie；所有 `POST/PUT/DELETE`
必须带同值 `X-XSRF-TOKEN` 请求头（前端已统一处理）。仅本地排障时可临时 `CSRF_ENABLED=false`。

**每个人看到什么**：普通用户从 0 个知识库开始，只能看到/修改/删除自己的知识库、文档、会话；
拿别人的 `kbId` / `documentId` / `sessionId` 访问一律返回 404（不泄露“这个 id 是否存在”）。
管理员只管理账号，不能查看其他用户的知识库内容。

**每个用户配自己的 Key**：登录后在「API 设置」填 `provider / baseUrl / model / apiKey`。
服务端用 AES-256-GCM 加密存库，页面只显示掩码；没配置时提问会返回 400 并提示去设置页。
站点级 `LLM_API_KEY` 已删除，不会替用户兜底付费。

**共享试用号的后果**：若把同一个账号给多人共用，这些人共享同一份知识库与同一个 Key，
彼此看不到“谁上传了什么”的边界；需要独立空间就单独开户。

## 问答接口（F7）

| 接口 | 说明 |
|---|---|
| `POST /api/knowledge-bases/{kbId}/chat` | 同步问答，返回 `answer` / `grounded` / `citations` / `sessionId` |
| `POST /api/knowledge-bases/{kbId}/chat/stream` | SSE 流式，事件顺序 `citations` → `delta` → `done`（失败发 `error`） |

请求体只有 `{question, sessionId?}`：不传 `sessionId` 新建会话，传了则必须属于该知识库（多轮历史由服务端读库，不接受客户端传）。多轮追问（「围绕刚刚说的出题」「这个怎么理解」等）会先用最近一条带主题的历史问题改写检索 query，避免检索到无关章节把题目带偏；开了新话题则不拼接。`grounded=false` 表示知识库未覆盖，回答末尾会带免责声明且无出处。

**生成失败也留痕**：模型调用失败时，错误文案会作为一条 `role=ASSISTANT`、`error=true` 的消息落库；
历史接口会返回它（前端显示为红色错误气泡），但多轮上下文读取会排除它，避免把报错当上一轮回答再喂给模型。
这意味着“知识库没命中”或“Key 没配”这类失败，刷新后仍能在会话列表里看到完整对话。

## 知识库 / 会话接口（F8）

| 接口 | 说明 |
|---|---|
| `GET /api/knowledge-bases` | 知识库列表 |
| `POST /api/knowledge-bases` | 新建知识库（`{name, description?}`；空名 400、重名 409） |
| `PUT /api/knowledge-bases/{kbId}` | 改名 / 改描述（同样校验空名 400、重名 409） |
| `DELETE /api/knowledge-bases/{kbId}` | 删除知识库（文档、分块、会话历史一并删除；有文档在 PENDING/PARSING 时 409） |
| `GET /api/knowledge-bases/{kbId}/sessions?limit=20&offset=0&q=` | 会话列表（按最近更新时间倒序，带 `messageCount` 与 `updatedAt`；支持加载更多与标题/消息模糊搜索） |
| `PUT /api/sessions/{sessionId}` | 重命名会话（只改标题，≤100 字） |
| `GET /api/sessions/{sessionId}/messages` | 某会话的历史消息（升序，含 `citations` 与 `error`），用于刷新后恢复上下文 |
| `DELETE /api/sessions/{sessionId}` | 删除单个会话（消息随外键级联删除；204，不存在 404） |

所有 `/api/**` 接口都需要登录态（HttpOnly Cookie），未登录返回 401；越权访问一律 404。

## 学习闭环（F12 收口）

页面 `/learning`：把知识问答、刷题作答、外部资料分析合成一条**统一学习记录**时间线，按章节识别**薄弱点**，
针对未掌握考点生成**复习任务**（有题→练习任务，答对目标题数自动完成；无题→回看任务，手动标记），
完成后留存掌握度前后快照、正确率与文字反馈，并给出下一步建议（继续学习 / 生成任务 / 去完成任务），
掌握度未满 5 时下一轮可再次生成任务，形成闭环。

| 接口 | 说明 |
|---|---|
| `GET /api/learning/overview` | 闭环总览：记录计数、近 7 天 vs 前 7 天正确率反馈、薄弱章节数、任务进度、下一步建议 |
| `GET /api/learning/weak-chapters` | 薄弱章节：weakScore = 60% 章节答错率 + 40% 未掌握考点占比，带薄弱标签与重点考点数 |
| `GET /api/learning/records` | 统一学习记录（QUIZ / ANALYSIS / CHAT 合并，按时间倒序分页，可按类型过滤） |
| `GET /api/learning/review-tasks` | 复习任务列表（进行中在前、已完成在后，带计数） |
| `POST /api/learning/review-tasks/generate` | 按薄弱考点生成任务（幂等：同一标签同时只允许一个进行中任务） |
| `POST /api/learning/review-tasks/{taskId}/complete` | 手动完成回看任务（练习任务必须通过答题完成） |

刷题作答 `POST /api/quiz/questions/{questionId}/answer` 响应新增 `taskProgress`：本次作答推进了哪个专项任务、
进度多少、是否完成及反馈文案（没有关联任务时为 `null`）。练习任务的目标题量按「当前可练题量」计算
（未作答新题 + 到期复习题），避免目标数大于练习队列导致任务永远完不成。

## 备份与恢复（F10）

| 接口 | 说明 |
|---|---|
| `GET /api/knowledge-bases/{kbId}/export` | 流式下载整库 zip：`manifest.json` + `files/` 原始文件；不含分块与向量，仅本人可读 |
| `POST /api/knowledge-bases/{kbId}/import` | 上传 zip 导入到指定知识库；解析 → 分块 → Embedding 全量重建 |

**恢复步骤（必须按顺序）**：

1. 在「知识库」页先**新建或选中一个目标知识库**（导入不会按 manifest 自动建库）。
2. 在「导入备份」卡片选择该目标库，再选之前导出的 `.zip`。
3. 等待导入结果：同库内容相同的文件按 SHA-256 跳过（`skipped`），其余文件重新解析并建立索引。

**限制与语义**：

- 单个备份包上限 **200MB**，包内单文件上限 **20MB**，最多 **500** 个文件条目；超过请在本地拆分成多个 zip 再导入。
- 导入是**逐份入库**：某一份失败不会中断整包，返回 `{imported, skipped, failed}` 与最多 20 条失败明细；重复导入同一包时已入库部分会跳过。
- `manifest.json` 记录导出时的分块参数与 Embedding 模型/维度；导入时若与当前配置不一致会直接 400，避免静默重建出不同分块。旧版本包没有该字段时仍按当前配置重建。
- 导出不带分块与向量，因此恢复耗时主要花在重新解析和 Embedding 上，而不是下载/解压。

## 工程化（F9）

**统一错误体**：所有错误响应（400 / 404 / 405 / 409 / 413 / 429 / 500 / 502）都是同一结构，
前端只需读 `message`，排障时用 `traceId` 去日志里搜同一条请求：

```json
{
  "code": "NOT_FOUND",
  "message": "知识库不存在: 1",
  "timestamp": "2026-11-02T10:00:00Z",
  "path": "/api/knowledge-bases/1/search",
  "traceId": "9f2c1a7b4e6d8053"
}
```

**traceId**：每个请求的响应头都有 `X-Trace-Id`；日志行前缀是 `[traceId]`，
文档解析与 SSE 生成这类异步线程也会带上同一个 id（靠 `TaskDecorator` 传递 MDC）。
客户端可以自带 `X-Trace-Id`（仅接受 8–64 位字母数字/短横线），不合法则服务端重新生成。

**接口限流**：按客户端 IP 令牌桶限流，普通接口默认 120 次/分、问答/出题/分析接口 20 次/分、登录 10 次/分；
超限返回 429 + `Retry-After: 60`，同样带统一错误体。
Nginx 会把 `X-Forwarded-For` 覆盖为它看到的来源地址（不拼接客户端自带值）；后端只在直连来源属于
`RATE_LIMIT_TRUSTED_PROXIES`（默认 `172.16.0.0/12`，即 Compose 里的 nginx）时才解析该头，
并从右往左取第一个非可信地址；否则按直连 IP 限流，客户端伪造请求头换不到新桶。
调试被挡住时把 `.env` 里的 `RATE_LIMIT_AI_PER_MINUTE` 调大，或临时 `RATE_LIMIT_ENABLED=false`。

**CI**：`.github/workflows/ci.yml` 在 push / PR 时跑两个并行 job：

```powershell
# 后端：与 CI 相同的命令（不加载 90MB 本地模型）
cd src/backend
$env:JAVA_HOME = "C:\path\to\jdk-17"
.\mvnw.cmd -B -ntp test -DexcludedGroups=real-model

# 前端
cd src/frontend
npm ci; npm run build
```

真实模型测试（`LocalEmbeddingServiceTest`、`VectorSearchServiceTest`、`VectorIndexingIntegrationTest`）
带 `@Tag("real-model")`，CI 用 `-DexcludedGroups=real-model` 排除；交付前本地跑全量 `.\mvnw.cmd -B test`。

> 双仓同步：Gitee 主仓 <https://gitee.com/lea251/kaoyan-rag-qa> 与 GitHub 镜像 <https://github.com/BigDog531/rag-kaoshi> 的 `main` 和 `v0.4`/`v1.0`/`v1.0.1`/`v1.0.2`/`v1.0.3` 完全一致；`.github/workflows/ci.yml` 已随仓库提交，推送后已在 GitHub Actions 触发（运行结果以 Actions 页面为准）。

## 常见问题

**`mvn test` 报 `The forked VM terminated without properly saying goodbye`**

用的是 JDK 23 或更高版本。onnxruntime 的 Windows native 在 JDK 23 下会直接崩
（`EXCEPTION_ACCESS_VIOLATION`，`msvcp140.dll`）。本项目**必须用 JDK 17**：

```powershell
$env:JAVA_HOME = "C:\path\to\jdk-17"   # 必须指向含 bin\java.exe 的那层目录
.\mvnw.cmd -o test
```

**`docker compose up -d db` 报 `ports are not available` / `bind: An attempt was made to access a socket...`**

Windows/Hyper-V 会保留一段端口（`netsh interface ipv4 show excludedportrange protocol=tcp` 可查），
`5432` 常落进保留区。把 `.env` 里的 `POSTGRES_PORT` 改成 `15432` 即可，后端读同一个变量，不用改代码。

**问答返回 400「请先在「API 设置」配置你自己的大模型 API Key」**

F18 起没有站点级 Key。用当前账号登录后打开「API 设置」，填 `baseUrl / model / apiKey` 并保存；
换 Key 时直接重填，留空保存表示沿用原 Key。

## 文档

- [实施计划](docs/实施计划.md)
- [项目总结（含 AI 使用说明）](docs/项目总结.md)
- [架构说明](docs/架构.md)
- [接口文档](docs/接口.md)
- [部署说明](docs/部署说明.md)
- [压测报告](docs/压测报告.md)
- [Sprint Backlog](BACKLOG.md)
- [决策记录](DECISIONS.md)
- [Gitee 看板卡片清单](docs/gitee-看板卡片清单.md)
- [开源 RAG 方案调研](docs/开源RAG方案调研.md)

## License

MIT © 2026 lea
