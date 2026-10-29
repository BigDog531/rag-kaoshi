# 考研 / 金融 多知识库 RAG 问答

基于 RAG（检索增强生成）的多知识库问答系统：上传 PDF / Markdown / TXT，按知识库检索资料，再让大模型基于资料作答并给出处。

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
└─ BACKLOG.md / DECISIONS.md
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
前端开发地址：<http://localhost:5173>

## 环境变量

| 变量 | 说明 | 默认 |
|---|---|---|
| `POSTGRES_DB` | 数据库名 | `kaoyan_rag` |
| `POSTGRES_USER` | 数据库用户 | `kaoyan` |
| `POSTGRES_PASSWORD` | 数据库密码 | 无，必须设置 |
| `POSTGRES_PORT` | 宿主机端口 | `5432` |
| `UPLOAD_DIR` | 上传文件存储目录（相对 `src/backend` 工作目录） | `../../data/uploads` |
| `LLM_BASE_URL` | 大模型接口地址 | `https://api.deepseek.com` |
| `LLM_API_KEY` | 大模型密钥 | 无 |
| `LLM_MODEL` | 模型名 | `deepseek-chat` |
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
| `RETRIEVAL_TOP_K` | 检索默认 Top-K（请求体可覆盖，1..50） | `5` |
| `RETRIEVAL_MIN_SIMILARITY` | 余弦相似度下限，低于即丢弃 | `0.4` |

`.env` 已被 `.gitignore` 忽略，**密钥不要写进代码或提交到仓库**。

## 当前进度

- [x] F0 环境与工程骨架（本地已完成，待推送远程）
- [x] F1 数据模型（含 knowledge_base_id，Flyway 已建 5 张表 + 种子数据）
- [x] F2 文档上传（PDF / MD / TXT 上传到指定知识库 + 最简上传页；同库同内容按 SHA-256 自动去重）
- [x] F3 文档解析与分块（PDF / MD / TXT → chunk + 异步状态 + 最小前端）
- [x] F4 Embedding 接入（本地 `bge-small-zh-v1.5`，512 维；API 兜底可配置切换，默认不启用）
- [x] F5 向量入库与检索（自动入库 + HNSW 余弦索引 + 按知识库 Top-K 检索接口；93 项测试全绿）
- [x] F5 后地基加固（检索仅认 INDEXED、重启补入库 CHUNKED、状态守卫、前端轮询宽限）
- [ ] F6–F12 见 `docs/实施计划.md`

## 文档

- [实施计划](docs/实施计划.md)
- [Sprint Backlog](BACKLOG.md)
- [决策记录](DECISIONS.md)
- [开源 RAG 方案调研](docs/开源RAG方案调研.md)

## License

MIT © 2026 lea
