# 开源 RAG / 知识库方案调研（选型）

> 调研日期：2026-10-20 ｜ 用途：为「考研+金融 多知识库 RAG 问答」找可借鉴的成熟开源实现
> 方法：oss-project-research 模式 A（选型）｜ 核验方式：Star / 更新时间 / 协议 / 部署文件来自 GitHub REST API、仓库 LICENSE 与 docker 目录原文、Gitee 仓库页 —— **一手核验**；标注"未核验"者未做仓库页核对。Star 为核验日快照，会变动。

## 一句话结论
有，且质量很高。**技术栈 100% 对口（Java21 + Spring Boot3 + LangChain4j + pgvector + Vue3）的学习范本 = Gitee 的 MaxKB4j**；协议最干净（Apache-2.0）的 Java 范本 = **langchat**；**RAGFlow** 只宜读"解析 → 分块 → 向量 → 检索 → 生成"的链路顺序。
**建议：借鉴架构与链路、自己实现，不要整仓 fork**（协议风险 + 30h 成本都不划算）。

## 分类总览
- **① 定位一致**（知识库问答 / 自托管 / 偏小众）：AnythingLLM、PrivateGPT、Quivr、Khoj、MaxKB
- **② 商用可自托管**（功能全但重）：RAGFlow、Dify、FastGPT、Onyx、QAnything
- **③ 相邻品类（含 Java 同栈工程范本）**：Spring AI、LangChain4j(+examples)、MaxKB4j、langchat、SparkX、KMatrix、general-rag-system

## 对比表

| 项目 / 仓库 | 形态·技术栈 | 核心链路 | 活跃度·协议 | 可自建 | 短板 |
|---|---|---|---|---|---|
| [MaxKB4j](https://gitee.com/taisan/MaxKB4j) | Java21 + SB3 + LangChain4j1.x + PG15/**pgvector** + MongoDB + Vue3 | 解析→分段→向量化→混合检索→Rerank→问答 ✓ | Gitee **1.8K★**、push 10-15、**GPL-3.0**（[GH 镜像](https://github.com/taishan666/MaxKB4j) 仅 135★） | ✓ docker-compose + 一键脚本 | GPL 传染、还依赖 MongoDB、体量大 |
| [langchat](https://gitee.com/langchat/langchat) | Java17 + SB3.3 + LangChain4j1.12 + MyBatis-Plus + Vue3 | 知识库 RAG / Agent / Skills / MCP ✓ | 1.7K★、push 09-27、**Apache-2.0**（ui 子目录含 MIT） | ✓ Docker | next 分支仅 22 次提交、生态很新 |
| [RAGFlow](https://github.com/infiniflow/ragflow) | Go + Python | 深度文档理解 + Rerank + 引用溯源 ✓ | **92,378★**、push 10-17、Apache-2.0 | ✓ 完整开源 | 栈不对口、依赖 ES/MinIO/Redis |
| [Dify](https://github.com/langgenius/dify) | TS + Python | 工作流 + RAG + 多模型 ✓ | 89,287★、**自定义 Apache 变体**（禁多租户 SaaS、禁改 LOGO） | ✓ | 协议附加约束、重 |
| [AnythingLLM](https://github.com/Mintplex-Labs/anything-llm) | Node / JS | 工作区隔离 + 向量库多选 ✓ | 67,285★、push 10-17、**MIT** | ✓ | 无 Java、偏单机个人 |
| [Spring AI](https://github.com/spring-projects/spring-ai) / [LangChain4j](https://github.com/langchain4j/langchain4j)（[examples](https://github.com/langchain4j/langchain4j-examples)） | Java、Apache-2.0 | 只提供能力组件，非完整应用 | 9,543★ / 13,267★、均 10 月活跃 | — | 需自建应用层 |

其余核验数据：Khoj 26,359★ **AGPL-3.0**、QAnything 14,204★ **AGPL-3.0**、MaxKB 22,986★ GPL-3.0、PrivateGPT 57,577★ Apache-2.0、Quivr 39,587★ MIT、FastGPT 25,560★ 自定义协议、Onyx 16,620★ NOASSERTION。
**未核验**：SparkX（Gitee 565★，SpringBoot3 + Vue）协议与链路仅来自 Gitee 检索返回，未进仓库页；KMatrix / general-rag-system 未核验协议细节。

## 可借鉴点（Java 栈为重点）
- **组件选型**：LangChain4j 的 `PgVectorEmbeddingStore`、`EmbeddingStoreContentRetriever`、`DocumentSplitter`、`AiServices`；Spring AI 的 `VectorStore` + `QuestionAnswerAdvisor`。两者都能少写大量胶水代码。
- **多 Provider 适配**：参考 KMatrix / MaxKB4j 用 `ChatModel` 抽象做多 Provider（DeepSeek / OpenAI 兼容）切换 —— 正是我们 DECISIONS 里要的 PP 适配层。
- **整仓 vs 局部**：MaxKB4j / langchat 适合"读分层与抽象（controller → service → 知识库/向量检索接口），不复用代码"；RAGFlow 只取链路顺序与"引用溯源"交互；Dify 只取知识库/工作区隔离的数据模型。

## 我方差异化空间
考研 + 金融双领域、**学科内多知识库隔离**、自建 QA 评测集做**召回率 / 压测** —— "Java 栈 + 可压测 + 领域评测"正是上述项目的普遍空档。

## 许可证提醒（重要）
- **传染性协议要避开**：MaxKB4j / MaxKB 为 GPL-3.0，Khoj / QAnything 为 AGPL-3.0 —— **整仓 fork 会把协议"传染"到你的仓库**，对"开源作业"有合规风险。
- 相对宽松：langchat（Apache-2.0）、AnythingLLM（MIT）、RAGFlow（Apache-2.0）。
- Dify 是自定义 Apache 变体（禁多租户 SaaS、禁改 LOGO）。

## 参考来源
GitHub REST API（`api.github.com/repos/*`）、仓库内 LICENSE 与 docker 目录原文、Gitee 仓库页与检索接口 —— 一手核验（详见上表链接）。
