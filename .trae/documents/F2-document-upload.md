# F2 文档上传 实施计划

> 目标读者：用户本人（学习用途）+ 后续执行者
> 配套文档：`docs/实施计划.md` F2 段、`DECISIONS.md`、`.trae/documents/F1-data-model-flyway.md`
> 前置：F0（Spring Boot 4.1.1 骨架 + pgvector 容器）与 F1（5 张表 + 种子数据 + Entity/Repository）均已完成，数据库容器 `kaoyan-rag-db` 健康运行中

---

## 一、Summary（这一阶段要干什么）

让用户能把 **PDF / Markdown / TXT** 上传到指定知识库：后端校验类型与大小 → 用 UUID 重命名落盘到 `data/uploads/{kbId}/` → 在 `document` 表登记一条 `PENDING` 记录 → 返回 `documentId`。同时给一个最简前端上传页（选知识库 + 选文件 + 进度 + 结果），并补齐写路径集成测试。

**DoD（来自实施计划）**：传一个 PDF（或 txt/md），接口返回 `documentId`，数据库有对应记录，磁盘上能找到该文件。

本块只做"收下文件 + 登记"，**不做解析、不做分块、不碰向量**（F3/F4 的事）。

---

## 二、Current State Analysis（当前已有底子）

### 2.1 后端
- 包结构：`com.kaoyan.ragqa.web`（已有 `PingController`）、`com.kaoyan.ragqa.entity`、`.entity.enums`、`.repository`；**尚无 `service` 包**
- `Document` 实体已就绪：`id / knowledgeBaseId / fileName / storagePath / status / createdAt`，构造器 `Document(kbId, fileName, storagePath, DocumentStatus)`，`@PrePersist` 兜底 `createdAt`
- `DocumentStatus` 枚举已有 `PENDING / PARSING / CHUNKED / INDEXED / FAILED`
- `DocumentRepository#findByKnowledgeBaseId`、`KnowledgeBaseRepository#findByName` 已就绪
- `application.yml`：datasource + JPA(ddl-auto=none) + Flyway；**无 multipart 配置**（Spring 默认单文件上限仅 1MB，必须改）
- `pom.xml`：`spring-boot-starter-webmvc`（已自带 Jackson 与 `MultipartFile`）、`spring-boot-starter-webmvc-test`（已自带 MockMvc + AssertJ + JUnit），**本块无需新增依赖**
- 实测确认（查本地 Maven 仓库 jar）：Spring Boot 4.1.1 的 multipart 配置项仍为 `spring.servlet.multipart.*`；`@AutoConfigureMockMvc` 在 `org.springframework.boot.webmvc.test.autoconfigure` 包；`MockMultipartFile` 在 `org.springframework.mock.web`

### 2.2 数据库
- `document.storage_path VARCHAR(512) NOT NULL`、`file_name VARCHAR(255) NOT NULL`、`status VARCHAR(20) DEFAULT 'PENDING'`
- 种子知识库：`考研408`、`考研金融`（id 由序列生成，不硬编码）

### 2.3 前端
- 目前只是 Vite 默认页（`App.vue` → `HelloWorld.vue`），无路由、无 axios、无 API 封装
- `vite.config.js` 无 proxy → 直接调 8080 会跨域

### 2.4 工程约定（项目记忆 + DECISIONS）
- 配置统一走 `.env`，后端 `application.yml` 通过 `optional:file:../../.env` 读取（工作目录是 `src/backend`）
- 写数据阶段 DoD 必须包含**真实数据库、不 mock、走生产写入路径、写后回读**的集成测试；覆盖全测不遗漏
- 自动化与手动页面验证冲突时，**以手动点页面为准**

---

## 三、Proposed Changes（具体改动 + 为什么）

### 3.1 配置：`src/backend/src/main/resources/application.yml`

在 `spring` 下新增 multipart 段、文件末尾新增 `app` 段：

```yaml
spring:
  servlet:
    multipart:
      max-file-size: 21MB        # 容器级硬兜底（服务层 20MB 友好拒绝，这里是防止超大包打爆内存）
      max-request-size: 22MB
app:
  upload:
    dir: ${UPLOAD_DIR:../../data/uploads}   # 相对 src/backend 工作目录 → 项目根 data/uploads
```

**为什么**：
- Spring Boot 默认 `max-file-size=1MB`，不改的话 20MB 的文件在进 Controller 前就被 Tomcat 拒掉
- 容器 21MB > 服务层 20MB：常规超限走服务层，给出可读中文提示；极端大包由容器直接拦截（413）
- 上传目录做成配置项，测试时可以指到 `target/test-uploads`，不污染真实 `data/`

### 3.2 新增 `com.kaoyan.ragqa.service.DocumentStorageService`

路径：`src/backend/src/main/java/com/kaoyan/ragqa/service/DocumentStorageService.java`

职责：校验 → 落盘 → 写库。常量 `MAX_FILE_SIZE = 20L * 1024 * 1024`，白名单 `Set.of("pdf","md","txt")`。

`store(Long kbId, MultipartFile file)` 的执行顺序（**顺序不能乱，先校验再落盘**）：

1. `knowledgeBaseRepository.existsById(kbId)` 为 false → `ResponseStatusException(404, "知识库不存在: " + kbId)`
2. `file == null || file.isEmpty()` → 400 "文件为空"
3. `file.getSize() > MAX_FILE_SIZE` → 400 "文件超过 20MB 上限"
4. 原始名处理：`StringUtils.getFilename(file.getOriginalFilename())` 只取最后一段（去掉客户端可能带的 `../` 路径）；为空 → 400；长度 > 255 → 400（DB 列就是 255）
5. 后缀：`StringUtils.getFilenameExtension(...)` 转小写后必须落在白名单 → 否则 400 "仅支持 pdf / md / txt"
6. 落盘：`uploadRoot.resolve(String.valueOf(kbId))` → `Files.createDirectories` → 目标名 `UUID.randomUUID() + "." + ext` → `Files.copy(file.getInputStream(), target)`；`IOException` 包成 500
7. 写库：`new Document(kbId, 原名, kbId + "/" + 文件名, PENDING)`，用 **`saveAndFlush`**（真实发出 INSERT，与项目写路径测试约定一致）
8. 若第 7 步抛异常 → `Files.deleteIfExists(target)` 后原样抛出（避免"库没写成、文件却留在磁盘"的孤儿文件）

**为什么**：
- **UUID 重命名**：用户原文件名不可信（`../` 路径穿越、重名覆盖、中文/特殊字符）；原名只存数据库做展示
- **DB 存相对路径** `{kbId}/{uuid}.{ext}`（相对上传根目录），不存绝对路径：换机器/换目录不用改数据；F3 解析时 `uploadRoot.resolve(storagePath)` 即可
- `@Transactional`：写库失败时补偿删文件（文件系统不参与事务，只能手动补偿）
- 用 `ResponseStatusException` 而不是自建全局异常体系：F9 才做统一异常处理，这里先借 Spring 内建机制，少造轮子

### 3.3 新增 `com.kaoyan.ragqa.web.DocumentController` + DTO

路径：
- `src/backend/src/main/java/com/kaoyan/ragqa/web/DocumentController.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/web/dto/DocumentUploadResponse.java`

接口：`POST /api/knowledge-bases/{kbId}/documents`，`consumes = MULTIPART_FORM_DATA_VALUE`，参数 `@RequestParam("file") MultipartFile file`。

返回 **201 Created** + JSON：

```json
{ "documentId": 1, "fileName": "考研笔记.txt", "status": "PENDING", "size": 1024 }
```

**为什么 201**：REST 语义"资源已创建"，比 200 更能表达"新建了一条 document 记录"；返回 `documentId` 是实施计划明确要求，前端后续（F3 状态轮询/F7 查询）都要用它。

DTO 用 `record`（只读、少样板代码），不直接吐 Entity（避免后续 Entity 加字段就泄漏到接口）。

### 3.4 新增知识库列表接口（前端下拉框必需）

路径：
- `src/backend/src/main/java/com/kaoyan/ragqa/service/KnowledgeBaseService.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/web/KnowledgeBaseController.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/web/dto/KnowledgeBaseResponse.java`

接口：`GET /api/knowledge-bases` → `[{"id":1,"name":"考研408","description":"..."}, ...]`

**为什么必须加**：F2 任务清单第 6 条要求"选知识库"，前端不能硬编码 id（种子数据 id 也不该假设）。Service 只做 `findAll + 转 DTO`，保持 Controller→Service→Repository 分层一致。

### 3.5 新增 `com.kaoyan.ragqa.web.GlobalExceptionHandler`（只处理超限一种）

```java
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    // → 413 + {"message": "文件过大，单文件上限 20MB"}
}
```

**为什么**：容器级 21MB 兜底被触发时，Spring 默认给 500，用户看到"服务器错误"完全不知道是文件太大。这里只补这一条可读提示，完整全局异常体系留给 F9。

### 3.6 前端最简上传页

改动文件：
- `src/frontend/vite.config.js`：加 `server.proxy`，`'/api' → http://localhost:8080`
- `src/frontend/src/App.vue`：整页替换为上传页（`<script setup>` + `<template>` + `<style scoped>`）
- 删除 `src/frontend/src/components/HelloWorld.vue`（替换后无引用）

页面行为：
1. `onMounted` 用 `fetch('/api/knowledge-bases')` 拉列表填 `<select>`
2. `<input type="file" accept=".pdf,.md,.txt">`，选完显示文件名与大小
3. 点击上传：用 **`XMLHttpRequest`**（不是 fetch）发 `FormData`，因为要 `xhr.upload.onprogress` 算百分比做进度条
4. 成功（201）：展示 `documentId / fileName / status`；失败：解析后端错误 JSON 的 `message` 显示中文原因
5. 未选知识库或未选文件时按钮禁用

**为什么用 Vite proxy 而不是后端开 CORS**：开发态最小改动、不往生产代码里塞调试配置；F8 做完整前端时再统一决定代理/CORS 策略（届时若部署形态需要再改）。
**为什么不用 axios/Router**：F2 只要一个页面；axios 与路由是 F8 的任务，提前引入属于范围蔓延。

### 3.7 测试（写路径全测，真实数据库，不 mock）

新增：
- `src/backend/src/test/java/com/kaoyan/ragqa/web/DocumentControllerTest.java`
- `src/backend/src/test/java/com/kaoyan/ragqa/web/KnowledgeBaseControllerTest.java`

`DocumentControllerTest` 配置：`@SpringBootTest(properties = "app.upload.dir=target/test-uploads")` + `@AutoConfigureMockMvc` + `@Transactional`；`@AfterEach` 递归删除 `target/test-uploads`（文件系统不回滚，必须手动清）。

用例（全部走真实 Controller→Service→Repository→PostgreSQL）：
| 用例 | 断言 |
|---|---|
| 上传中文名 `.txt` 成功 | 201；`documentId` 是数字；DB 回读：`knowledgeBaseId` 正确、`status=PENDING`、`fileName` 中文原文、`storagePath` 形如 `{kbId}/{uuid}.txt`；`uploadRoot.resolve(storagePath)` 文件真实存在且内容一致 |
| 上传 `.md` 成功 | 201 + DB 有一条新记录（覆盖第二白名单分支） |
| `.exe` 被拒 | 400，DB 无新增 |
| 知识库不存在（如 999999） | 404 |
| 空文件 | 400 |
| 超过 20MB（`20MB + 1` 字节） | 400，且磁盘上无残留文件 |

`KnowledgeBaseControllerTest`：`GET /api/knowledge-bases` → 200、长度 2、包含 `考研408` 与 `考研金融`。

另加一个**纯单测**（不启动 Spring）：`GlobalExceptionHandlerTest` 直接 new 出 handler 调方法，断言 413 + message（这条路径 MockMvc 无法造出真实容器超限）。

**为什么都走 MockMvc 而不是直接调 Service**：DoD 是"接口返回 documentId"，必须覆盖 `multipart/form-data` 解析、路径变量、状态码这一段真实链路。

### 3.8 文档收尾

- `README.md`：进度 `- [ ] F2–F12` 拆出 `- [x] F2 文档上传`；环境变量表加 `UPLOAD_DIR`
- `.env.example`：加注释行 `# UPLOAD_DIR=../../data/uploads`
- `DECISIONS.md`：追加 F2 决策（见下节表）

---

## 四、Assumptions & Decisions（决策摘要）

| 决策项 | 选择 | 理由 |
|---|---|---|
| 文件存储命名 | UUID + 原后缀，原名只进 DB | 防路径穿越/重名覆盖；原名仅展示 |
| DB 存路径形态 | 相对上传根目录 `{kbId}/{uuid}.pdf` | 可迁移、不绑死绝对路径；F3 用 `uploadRoot.resolve()` 还原 |
| 大小限制 | 服务层 20MB（400），容器层 21MB（413） | 常规超限给中文提示，极端包由容器兜底 |
| 类型校验 | 只查后缀白名单，**不信任 Content-Type** | Content-Type 由客户端随意伪造，不可靠 |
| 空文件 | 拒绝（400） | 空文件解析无意义，早失败早提示 |
| 上传去重（文件名+大小+hash） | **F2 不做** | 实施计划标"可选、30h 内可先不做"；留给 Sprint 2+ 视需要 |
| 上传后处理 | 只置 `PENDING`，不触发解析 | 解析是 F3；状态机由后续阶段推进 |
| 响应码 | 201 + `documentId` | REST 语义；后续阶段依赖该 id |
| 异常处理 | `ResponseStatusException` + 一条超限 handler | F9 才做统一异常体系，避免提前架架构 |
| 前端联调 | Vite proxy | 开发态零成本；不在后端塞 CORS 调试配置 |
| 前端请求方式 | XHR（要上传进度）+ 原生 fetch（拉列表） | 进度条是任务要求；axios 留 F8 |
| 测试数据清理 | 测试目录指到 `target/test-uploads`，`@AfterEach` 删除 | 不污染真实 `data/uploads`；文件系统事务不回滚 |

---

## 五、Verification Steps（按顺序执行）

1. **自动化**（数据库已起）：
   ```powershell
   cd src/backend
   .\mvnw.cmd test
   ```
   预期：原有 F1 测试 + 新增 F2 测试全绿。

2. **手工验后端**：
   ```powershell
   # 重新启动后端（数据库 → 后端的顺序不能反）
   .\mvnw.cmd spring-boot:run

   # 另开终端，先看知识库 id
   curl.exe http://localhost:8080/api/knowledge-bases

   # 造测试文件并上传（注意换成真实 kbId）
   Set-Content -Path tmp-f2-test.txt -Value "哈希表冲突处理：链地址法。" -Encoding UTF8
   curl.exe -X POST "http://localhost:8080/api/knowledge-bases/1/documents" -F "file=@tmp-f2-test.txt"
   ```
   预期：201 + `{"documentId":N,...}`。

3. **验库与磁盘**：
   ```powershell
   docker exec kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c "SELECT id, knowledge_base_id, file_name, storage_path, status FROM document ORDER BY id DESC LIMIT 5;"
   Get-ChildItem data\uploads -Recurse
   ```
   预期：记录状态 `PENDING`、`storage_path` 指向的文件真实存在。

4. **手工验前端**（最终验收，优先于自动化）：
   ```powershell
   cd src/frontend
   npm run dev
   ```
   浏览器开 `http://localhost:5173` → 选「考研408」→ 选刚才的 txt → 上传 → 看到进度 100% 与返回的 documentId；再故意选一个 `.exe` 或 25MB 文件，确认页面显示中文错误而不是白屏。

5. **清理手工测试数据**（保持演示库干净）：
   ```powershell
   docker exec kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c "DELETE FROM document WHERE file_name='tmp-f2-test.txt';"
   Remove-Item tmp-f2-test.txt
   # 同步删掉对应 data/uploads/{kbId}/{uuid}.txt（按上一步查到的 storage_path）
   ```

---

## 六、教学要点（实施时向用户解释）

1. **multipart/form-data**：为什么带文件的请求不是 JSON；`boundary` 是怎么分隔"文件部分"和"文本部分"的
2. **Spring 的 multipart 两级限制**：容器（Tomcat）先拦 vs 服务层再校验，为什么要两道
3. **路径穿越（path traversal）**：`../../etc/passwd` 这种文件名怎么害人；UUID 重命名如何从根上断掉
4. **文件系统与数据库不在同一个事务里**：为什么写库失败要补偿删文件
5. **相对路径 vs 绝对路径**：存相对路径让数据可迁移
6. **201 Created 与 Location**：REST 状态码语义
7. **Vite proxy 与 CORS 的区别**：proxy 是开发服务器转发（浏览器以为同源），CORS 是浏览器跨源策略
8. **XHR 的 `upload.onprogress`**：为什么 fetch 拿不到上传进度

---

## 七、不做什么（避免范围蔓延）

- 不做 PDF/MD/TXT 解析与分块（F3）
- 不算 Embedding、不写向量（F4/F5）
- 不做上传去重（hash 判重）
- 不做异步处理/状态轮询接口（F3 起需要时再加）
- 不做多文件批量上传、拖拽上传（F8 上传页）
- 不引入 Vue Router / Axios / Pinia（F8）
- 不做后端 CORS 配置（当前用 Vite proxy）
- 不做完整全局异常体系与统一返回体（F9）
- 不建新的数据库表/迁移脚本（F2 不需要改 schema）

---

## 八、收尾（遵循全局闭环规则）

1. 实现 + 测试全绿后，向用户汇报本轮产出与验证结果
2. **grill-me 质询**：把关键问题抛给用户（如：20MB 上限是否合适？上传后是否要立刻显示"解析中"？是否接受文件名只在 DB 里保留原名？多文件上传现在要不要？），确认假设与边界
3. **write-a-skill 沉淀**：把"Spring Boot 4 multipart 上传 + 真实库写路径测试"的经验固化成 Skill（若本次确有可复用内容）
4. **用户审查通过后再 git commit**，不擅自提交
