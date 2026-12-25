# 本项目核心规则：评审导向

> 全局规则（交付门禁、开发闭环）继续生效；本文件只写本项目特有的约束。
> 适用：所有对话、开发、文档、PPT、演示。

## 一、三条主线（优先级从高到低），要说清楚，写清楚在文档里，方便以后复盘

1. **传统软件工程**：为什么做、给谁做、需求怎么分类/排序/砍、创新点在哪。不能是"套壳"。
2. **AI 赋能软件工程**：需求分析、设计、开发、测试中 AI 怎么参与；每个决策的依据，备选方案差在哪。
3. **软件本身**：功能、架构、演示。技术细节放在前两条之后。

任何产出（代码、文档、PPT、答辩话术）先服务第 1、2 条，再讲第 3 条。

## 二、每次开发/对话必须体现（不硬凑）

- **用户价值**：这个改动解决谁的什么问题？说不出就不做。
- **需求归属**：新需求先进 `BACKLOG.md`，标分类与优先级，不插队。
- **决策记录**：影响架构/成本/体验的选择写进 `DECISIONS.md`，必须含「备选方案 + 为什么不如当前方案」。
- **AI 参与**：说明 AI 做了什么、人改了什么、怎么验证；AI 产出不直接算完成。
- **创新点**：若声称创新，必须指出「通用 RAG/套壳 agent 不会做的具体机制」，并给出代码或证据位置。

## 三、需求分类与优先级口径

- 分类：核心闭环 / 体验 / 工程化 / 安全 / 扩展。
- 优先级：P0 = 不做项目不成立；P1 = 影响可信度或可用性；P2 = 锦上添花。
- 砍需求必须记录：砍了什么、为什么、何时可能补。
- 排序依据：价值 × 成本 × 风险；时间不够按 `BACKLOG.md` 的砍功能顺序执行。

## 四、答辩口径

- 顺序：为什么/给谁/价值 → 怎么用 AI 做 → 软件本身。
- 不说"套壳"；用「通用 agent 能做 X，我们多做了 Y」的对比句式。
- 未完成的事用三态：已完成 / 进行中 / 未开始，不混说。
- 结论尽量带证据：`BACKLOG.md`、`DECISIONS.md`、`docs/实施计划.md`、`docs/proof/`、测试数量。

## 五、证据入口

- `BACKLOG.md`：需求池、Sprint、DoD、砍功能顺序
- `DECISIONS.md`：**本地唯一决策记录（gitignore，不进公开仓库）**，含 7 字段模板；每轮收尾必须追加
- `docs/实施计划.md`：F1–F18 路线与依赖
- `docs/开源RAG方案调研.md`：同类调研与差异化
- `docs/proof/`：验收证据（本地，gitignore）

## 六、交付门禁（code-review-gate 落地）

> 全局 `code-review-gate` 在本项目的具体执行口径。没跑通的项写「不适用 + 原因」，不许写「通过」。

### 风险档位

- **低**：README/文档、文案、样式、纯前端展示
- **中**：新增页面/接口、检索与提示词参数、缓存默认值、前端依赖、非破坏性字段新增
- **高**：认证/会话/CSRF、API Key 加解密、文件上传与备份导入、Flyway 迁移、Embedding/LLM Provider 切换、限流、Nginx/Compose/.env、删除类接口

### 提交前必跑

前置：Docker Desktop 已启动并 `docker compose up -d db`；`JAVA_HOME` 指向 JDK 17（本机可用 `D:\IT\04_Dev_Programs\Dev_Middleware\Java_JDK\jdk-17` 或 `C:\Users\Lin\.jdks`），不能用默认的 JDK 23。

后端（与 CI 同口径）：

```powershell
cd src/backend
.\mvnw.cmd -B -ntp test -DexcludedGroups=real-model
```

前端：

```powershell
cd src/frontend
npm ci
npm run build
```

高风险改动按类型追加对应测试类：

- 认证/会话/CSRF：AuthControllerTest、CsrfFilterTest、AuthBypassGuardTest、TenantIsolationTest
- 密钥/外部地址：ApiKeyCipherTest、BaseUrlGuardTest
- 上传/备份：DocumentControllerTest、KnowledgeBaseBackupIntegrationTest
- 限流：RateLimitFilterTest
- 语义检索：本地已下载模型时跑全量 `.\mvnw.cmd -B -ntp test`（含 real-model 组）

界面改动：dev 双进程或 `docker compose up -d --build`，浏览器走 `/chat`、`/upload`、`/knowledge-bases`，控制台无报错，截图存 `docs/proof/`。

### 已知缺口（必须如实写进报告）

- 前端有 vitest（`npm test`，当前 28 项），但没有 lint 和类型检查；新增复杂前端逻辑时先补最小测试。
- CI 排除了 `real-model` 组；语义检索质量必须在本地全量跑，CI 绿不等于检索可用。
- 本机默认 `JAVA_HOME` 是 JDK 23，跑后端前必须切到 JDK 17。

## 七、每轮开发收尾：决策记录（2026-12-09 起）

- `DECISIONS.md` 是**唯一**决策记录，留在本地并已 gitignore；不要另建 `docs/决策记录.md`，也不要提交到仓库。
- 每轮开发（写码 / 改码 / 修 bug / 做项目）结束前，在 `DECISIONS.md` 末尾追加一条，按顶部「〇、每轮开发收尾模板」的 7 个字段写：用户价值、需求归属、备选方案、决策、证据、风险与回滚、未做与原因。
- 只写可复盘的内容：为什么做/不做、备选方案差在哪、证据路径、怎么回滚；不抄代码、不写流水账。
- 本轮确实没有可复用决策（纯查询、单行修复）时，写一句「本轮无架构级决策」即可，不硬凑。
- 答辩/复盘优先引用 `DECISIONS.md` 的编号（Dxx），不要翻聊天记录。
