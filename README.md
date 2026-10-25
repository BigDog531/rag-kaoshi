# 考研 / 金融 多知识库 RAG 问答

基于 RAG（检索增强生成）的多知识库问答系统：上传 PDF / Markdown / TXT，按知识库检索资料，再让大模型基于资料作答并给出处。

## 技术栈

- 后端：Java 17 + Spring Boot 4.1.1 + Spring Data JPA + PostgreSQL / pgvector
- 前端：Vue 3 + Vite
- AI：OpenAI 兼容协议的大模型 API（默认 DeepSeek）+ Embedding（先用 API，后续换本地小模型）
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

# 3. 起后端（项目自带 Maven Wrapper，无需全局装 Maven）
#    注意 JAVA_HOME 必须指向 JDK 17，而不是机器上其他版本的 JDK
$env:JAVA_HOME = "C:\path\to\jdk-17"
cd src/backend
.\mvnw.cmd spring-boot:run

# 4. 起前端（另开终端）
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

`.env` 已被 `.gitignore` 忽略，**密钥不要写进代码或提交到仓库**。

## 当前进度

- [x] F0 环境与工程骨架（本地已完成，待推送远程）
- [x] F1 数据模型（含 knowledge_base_id，Flyway 已建 5 张表 + 种子数据）
- [x] F2 文档上传（PDF / MD / TXT 上传到指定知识库 + 最简上传页；同库同内容按 SHA-256 自动去重）
- [ ] F3–F12 见 `docs/实施计划.md`

## 文档

- [实施计划](docs/实施计划.md)
- [Sprint Backlog](BACKLOG.md)
- [决策记录](DECISIONS.md)
- [开源 RAG 方案调研](docs/开源RAG方案调研.md)

## License

MIT © 2026 lea
