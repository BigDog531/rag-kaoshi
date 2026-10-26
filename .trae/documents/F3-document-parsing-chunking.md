# F3 文档解析与分块 实施计划

> 目标读者：用户本人（学习用途）+ 后续执行者
> 配套文档：`docs/实施计划.md` F3 段、`DECISIONS.md`、`.trae/documents/F2-document-upload.md`
> 前置：F0（Spring Boot 4.1.1 + pgvector/pg17）、F1（5 张表 + 种子数据 + Entity/Repository）、F2（上传 + SHA-256 同库去重 + 最简上传页）均已完成
> 本轮已拍板：异步解析 + 前端轮询、标题边界分块 + 400 字/60 重叠、后端全链路 + 最小前端、失败保留记录 + `error_message` + 可重试

---

## 一、Summary（这一阶段要干什么）

把 F2 收下的 PDF / Markdown / TXT 真正变成可检索的文本块：

1. 解析：从文件里抽出纯文本；
2. 分块：按标题边界和长度上限切成小块；
3. 入库：批量写入 `chunk` 表；
4. 状态：`PENDING → PARSING → CHUNKED`，失败置 `FAILED` 并记录中文原因；
5. 管理：状态查询、文档列表、重解析、删除；
6. 最小前端：上传后看到解析状态、块数、失败原因，并能重解析/删除。

**DoD（来自实施计划 + F2 遗留决策）**：
- 上传数据链路层 MD 后，`chunk` 表出现多条记录，内容通顺，状态变为 `CHUNKED`；
- 分块单测通过，真实数据库集成测试通过；
- 上传扫描件/损坏 PDF 时状态为 `FAILED`，页面显示中文原因；
- 删除文档后，数据库记录、chunk、磁盘文件都被清理；
- PDFBox 依赖树干净（3.0.8，无版本错配、无 `commons-logging` 重复）；
- 3.12 的“反屎山”清单逐条通过；
- 浏览器手动走一遍并截图到 `docs/proof/`；
- 任务最后调用 Skill `prove-it` 完成验收，交差说明附测试命令、通过/失败数和截图路径。

本块**不碰向量**：不调 Embedding、不写 `chunk.embedding`、不做检索。

---

## 二、Current State Analysis（当前已有底子）

### 2.1 后端
- 包结构：`com.kaoyan.ragqa.web`（Ping / Document / KnowledgeBase / GlobalExceptionHandler）、`.entity`、`.entity.enums`、`.repository`、`.service`。
- F2 上传链路已通：[DocumentStorageService.java](file:///d:/IT/08_Trae_Workplace/projects/kaoyan-rag-qa/src/backend/src/main/java/com/kaoyan/ragqa/service/DocumentStorageService.java#L65-L127)
  - 校验类型/大小 → 内容 SHA-256 → 同库去重 → UUID 落盘 → 写 `document(status=PENDING)`。
- `Document` 实体字段：`id / knowledgeBaseId / fileName / storagePath / status / contentHash / createdAt`，无 `errorMessage`。
- `Chunk` 实体字段：`id / documentId / knowledgeBaseId / chunkIndex / rawText / createdAt`；`embedding` 刻意未映射（F4 再决策）。
- `ChunkRepository` 目前是空接口，只继承 `JpaRepository`。
- `DocumentRepository` 只有 `findByKnowledgeBaseId` 和 `findByKnowledgeBaseIdAndContentHash`。
- 没有解析器、分块器、chunk 写入、状态查询、列表、重解析、删除。
- PDFBox 未引入，本地 Maven 仓库也没有 `org.apache.pdfbox`。

### 2.2 数据库
- `chunk` 表已建，`embedding vector(512)` 已留好，`document_id` / `knowledge_base_id` 外键都是 `ON DELETE CASCADE`：[V1__init.sql](file:///d:/IT/08_Trae_Workplace/projects/kaoyan-rag-qa/src/backend/src/main/resources/db/migration/V1__init.sql#L32-L48)
- `document` 表有 `content_hash` 唯一索引（同库内去重）：[V3__document_content_hash.sql](file:///d:/IT/08_Trae_Workplace/projects/kaoyan-rag-qa/src/backend/src/main/resources/db/migration/V3__document_content_hash.sql)
- 当前没有 `error_message` 列，也没有 `(document_id, chunk_index)` 唯一约束。

### 2.3 前端
- 目前只有一个上传页：选知识库、选文件、XHR 上传进度、201/200 结果提示：[App.vue](file:///d:/IT/08_Trae_Workplace/projects/kaoyan-rag-qa/src/frontend/src/App.vue)
- 没有 Router / Axios / Pinia，符合 F2 的最小实现；F3 继续沿用原生 `fetch`。
- 上传成功后只显示 `documentId / fileName / status / size`，不刷新状态。

### 2.4 测试资料
- 已有一份 408 计算机网络数据链路层资料：[408-计算机网络-数据链路层.md](file:///d:/IT/08_Trae_Workplace/projects/kaoyan-rag-qa/data/knowledge/408-计算机网络-数据链路层.md)
- 规模：764 行、19,861 字、80 个 H2-H4 小节；平均每节 221 字，最长小节 1,913 字（第 8 节速查），最长 H2 5,100 字（第 6 节局域网）。
- 结论：只按 H2 切会超长；只按固定长度切会切断表格和公式。必须“标题边界优先 + 超长节二次切分”。

### 2.5 环境前置（开工前必须处理）
- 当前默认 `JAVA_HOME` 指向 **JDK 23**；机器上有 **JDK 17.0.18**（`C:\Users\Lin\.jdks`）。跑 Maven 测试前必须切到 JDK 17。
- Docker 已启动并验证健康：`kaoyan-rag-db`（`pgvector/pgvector:pg17`）状态 `Up (healthy)`，端口 5432 已映射。
- JDK 17 已实测：`C:\Users\Lin\.jdks\bin\java.exe -version` → OpenJDK 17.0.18。
- PDFBox 依赖尚未下载；首次构建会从 Maven 中央仓库拉取。
- 用户将提供一份**文字型中文 PDF**作为 PDF 解析验收样本；样本到位前，PDF 中文抽取只能标“待验证”。

---

## 三、Proposed Changes（具体改动 + 为什么）

### 3.1 引入 PDFBox 3.0.8（兼容性与 API 变化）

**改动文件**：`src/backend/pom.xml`

新增：

```xml
<dependency>
    <groupId>org.apache.pdfbox</groupId>
    <artifactId>pdfbox</artifactId>
    <version>3.0.8</version>
    <exclusions>
        <!-- Spring Boot 已用 spring-jcl 提供 Commons Logging API，排除重复实现 -->
        <exclusion>
            <groupId>commons-logging</groupId>
            <artifactId>commons-logging</artifactId>
        </exclusion>
    </exclusions>
</dependency>
```

**兼容性核对（已查一手资料）**：
- **Spring Boot 4.1.1 BOM 不管理 PDFBox**：已拉取 `spring-boot-dependencies-4.1.1.pom` 检索，未发现 `pdfbox` 条目。所以必须显式写 `3.0.8`，不能省版本等 BOM 兜底。
- **Java 版本**：PDFBox 3.0 要求至少 Java 8，官方测试到 Java 19；本项目 Java 17 兼容。
- **3.x 删除了 `PDDocument.load(...)`**：加载入口改为 `org.apache.pdfbox.Loader.loadPDF(...)`。网上大量 2.x 教程仍是 `PDDocument.load(...)`，直接抄会编译失败。
- **依赖传递**：只声明 `pdfbox` 会自带 `pdfbox-io`、`fontbox`（同版本），不要分别再声明，否则容易出现版本错配。
- **日志冲突**：PDFBox 3.0.8 依赖 `commons-logging`，而 Spring Boot 通过 `spring-jcl` 提供同名 API。排除 `commons-logging`，避免 classpath 上出现两套 `org.apache.commons.logging`；构建后用 `mvn dependency:tree` 确认只剩 `spring-jcl`。
- **BouncyCastle 是 optional**：PDFBox 对加密 PDF 的某些算法需要 BouncyCastle，但本项目对加密 PDF 直接标 `FAILED`，不引入 BouncyCastle，避免多两个依赖。
- **资源关闭**：`PDDocument` 必须用 try-with-resources；PDFBox 3 是增量解析，关闭后不要继续访问页面，否则结果不可靠。
- **内存**：3.x 默认增量解析比 2.x 省内存；若 20MB PDF 仍 OOM，再改用 `MemoryUsageSetting.setupTempFileOnly()`，不要一上来就上临时文件模式。
- **文本抽取类**：`PDFTextStripper` 仍在 `org.apache.pdfbox.text` 包，`setSortByPosition(true)` 用法不变。

**为什么**：
- PDFBox 3.0.8 是当前 3.x 最新版（2026-07-11 发布）。
- 不引入 OCR：扫描件、图片型 PDF 本阶段直接标 `FAILED`，给用户可读提示。

### 3.2 配置：`application.yml`

在现有 `app` 段下补充解析与线程池配置：

```yaml
app:
  parse:
    executor:
      core-size: 1
      max-size: 2
      queue-capacity: 50
    chunk:
      max-chars: 400        # 单块上限（含标题路径），为 bge 512 token 留余量
      overlap-chars: 60     # 相邻块重叠，避免句子被切断
      min-chars: 80         # 过小的块尝试与同节相邻块合并
    max-text-chars: 2000000 # 解析后文本上限，防 20MB 文件打爆内存
    max-chunks: 5000        # 单文档最多块数，防异常文件产生海量块
```

**为什么**：
- 400 字而不是实施计划原写的 500 字：bge-small-zh-v1.5 的 `max_tokens=512`，中文里 500 字很可能逼近上限；400 字留安全余量。F4 用真实 tokenizer 复测后再微调。
- 线程池 `core=1 / max=2 / queue=50`：个人笔记库并发很低，够用且不抢内存。
- `max-text-chars` / `max-chunks`：20MB 的 TXT 可能有上千万字符，不设上限会把内存和数据库打爆。

### 3.3 数据库迁移 V4：失败原因 + chunk 唯一索引

**新增文件**：`src/backend/src/main/resources/db/migration/V4__f3_parse_support.sql`

```sql
-- 解析失败原因：FAILED 状态不能只有状态码，前端要能显示中文原因
ALTER TABLE document ADD COLUMN error_message VARCHAR(1000);
COMMENT ON COLUMN document.error_message IS '最近一次解析失败的中文原因；解析成功后清空';

-- 同一文档内 chunk_index 唯一：防止重解析/并发触发写出重复块
CREATE UNIQUE INDEX uq_chunk_document_index ON chunk(document_id, chunk_index);
```

**为什么**：
- `error_message` 让失败可解释、可排查；只写日志的话，页面只能显示一个 `FAILED`。
- `(document_id, chunk_index)` 唯一索引是数据层兜底：即使应用层重复触发解析，也不会写出两份同序号块。
- 迁移前先检查现有数据有没有重复：`SELECT document_id, chunk_index, COUNT(*) FROM chunk GROUP BY 1,2 HAVING COUNT(*) > 1;` 当前库应无 chunk，若有重复先清理。

### 3.4 Entity 与 Repository

**`Document`**：新增 `errorMessage` 字段，映射 `error_message VARCHAR(1000)`，加 getter/setter。解析成功时置 `null`。

**`Chunk`**：字段不变。`raw_text` 里会带“标题路径 + 正文”，不新增列。

**`ChunkRepository`** 新增：

```java
List<Chunk> findByDocumentIdOrderByChunkIndexAsc(Long documentId);

long countByDocumentId(Long documentId);

// 文档列表用：一次 GROUP BY 取回所有块数，避免逐行 count 的 N+1
interface ChunkCountView {
    Long getDocumentId();
    long getChunkCount();
}

@Query("""
        select c.documentId as documentId, count(c) as chunkCount
        from Chunk c
        where c.documentId in :documentIds
        group by c.documentId
        """)
List<ChunkCountView> countByDocumentIds(@Param("documentIds") Collection<Long> documentIds);

@Modifying(flushAutomatically = true)
@Query("delete from Chunk c where c.documentId = :documentId")
void deleteByDocumentId(@Param("documentId") Long documentId);
```

**`DocumentRepository`** 新增：

```java
List<Document> findByKnowledgeBaseIdOrderByCreatedAtDesc(Long knowledgeBaseId);

@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select d from Document d where d.id = :id")
Optional<Document> findByIdForUpdate(@Param("id") Long id);
```

**为什么**：
- `findByDocumentIdOrderByChunkIndexAsc` 供测试和 F7 引用回查。
- `deleteByDocumentId` 用批量删除，避免逐条加载实体。
- `findByIdForUpdate` 用行锁串行化“重新解析”和“删除”，防止同一文档被两个线程同时处理。
- `flushAutomatically = true` 保证“先删旧块再插新块”的顺序，避免唯一索引在 Hibernate 延迟 flush 时误判。

### 3.5 解析层

**包结构**：

```text
com.kaoyan.ragqa.service.parse
  ├─ DocumentParser          // 接口
  ├─ ParsedDocument          // record：text + type
  ├─ DocumentType            // MARKDOWN / TEXT / PDF
  ├─ MarkdownDocumentParser
  ├─ TxtDocumentParser
  └─ PdfDocumentParser

com.kaoyan.ragqa.service.chunk
  ├─ TextSplitter            // 接口
  ├─ TextChunk               // record：text + headingPath
  ├─ MarkdownTextSplitter
  └─ PlainTextSplitter
```

**`DocumentParser` 接口**：

```java
public interface DocumentParser {
    boolean supports(String extension);
    ParsedDocument parse(Path file);
}
```

**实现要点**：

- `MarkdownDocumentParser` / `TxtDocumentParser`
  - `Files.readString(file, StandardCharsets.UTF_8)`；
  - `MalformedInputException` → `DocumentParseException("文件不是 UTF-8 编码，无法解析")`；
  - `IOException` → `DocumentParseException("文件读取失败")`；
  - 文本去 BOM、统一 `\r\n` 为 `\n`。
- `PdfDocumentParser`
  - `Loader.loadPDF(file.toFile())`；
  - `PDFTextStripper`，`setSortByPosition(true)`；
  - `InvalidPasswordException` → `DocumentParseException("PDF 已加密，无法解析")`；
  - `IOException` → `DocumentParseException("PDF 读取失败或文件已损坏")`；
  - 抽出的文本为空/全空白 → `DocumentParseException("未提取到文本，可能是扫描件（本阶段不支持 OCR）")`；
  - PDF 常见问题：每行一个字符、汉字间被插空格。做轻量归一化：去掉 `\f`、压缩连续空行；只在“两个汉字之间”删空格，不改英文单词内部空格。
  - PDFBox 抽中文依赖 PDF 内嵌字体映射；字体缺失时会乱码或抽空，这属于本阶段已知限制。

**解析器选择**：`DocumentProcessingService` 注入 `List<DocumentParser>`，按文件后缀找第一个 `supports` 的实现；找不到 → `DocumentParseException("不支持的文件类型")`。

### 3.6 分块层

#### 3.6.1 统一规则

- 分块单位先用**字符**，不用 token；F4 再用真实 tokenizer 复测。
- 每块开头带标题路径，例如：

```text
6. 局域网 > 6.1 基本概念与体系结构 > 6.1.2 网络适配器（网卡）
网卡工作在物理层与数据链路层……
```

- `TextChunk` 同时保留 `headingPath`，写入时 `rawText = headingPath + "\n" + content`。这样不新增数据库列，F5 检索和 F7 引用都能看到上下文。
- `chunk_index` 从 0 开始连续递增。
- 空块、纯空白块一律丢弃；丢弃后 `chunk_index` 重新连续编号。

#### 3.6.2 Markdown 分块算法

1. 归一化换行，按行扫描。
2. 识别四类块：
   - 标题行：`#{1,6} `；
   - 围栏代码块：``` 或 ~~~ 开始到同种围栏结束；
   - 表格块：连续的 `|...|` 行，且第二行是 `|---|---|` 分隔行；
   - 普通段落：非空行直到空行/标题/表格/代码块。
3. 维护标题栈（H1-H6）。遇到标题就更新栈，并开始新的“节”。
4. 以“节”为单位累积：能放下就整节一块；超过 `max-chars` 就按段落边界切。
5. 单个段落仍超长：按中文句号/问号/叹号/分号/换行切句；仍超长再硬切到 `max-chars`。
6. 表格：
   - 表格总长 ≤ `max-chars`：整表一块，不拆；
   - 超过：按行拆，每个分块重复表头 + 分隔行，避免读者不知道列含义。
7. 代码块：
   - ≤ `max-chars`：整块保留；
   - 超过：按行拆，尽量不拆断一行。
8. 重叠：只在“同一节内被切开”的相邻块之间加 `overlap-chars` 内容；优先取上一块末尾的完整句子，避免把句子切一半。跨节不强行重叠。
9. 小块合并：同一标题路径下，若相邻两块合并后 ≤ `max-chars` 且其中一块 < `min-chars`，合并。
10. 标题路径长度截断到 200 字符，防止 H1 超长标题把每块撑大。

#### 3.6.3 TXT / PDF 分块算法

- 按空行分段；单换行在 PDF 文本里先压成空格，空行仍作段落边界。
- 段落累积到 `max-chars`；超长段落按句子切；仍超长硬切。
- 相邻块加 `overlap-chars` 重叠，优先句子边界。
- PDF 没有标题结构，`headingPath` 为空，`rawText` 就是正文。

#### 3.6.4 为什么不用固定 500 字硬切

- 会切断表格、公式、代码块，检索出来的片段缺上下文；
- 500 字可能超过 bge 512 token，F4 会被静默截断；
- 标题边界分块能让“问 CSMA/CD”直接命中对应小节，而不是命中一堆无关段落。

### 3.7 处理服务与异步触发

**新增类**：

```text
com.kaoyan.ragqa.service.DocumentProcessingService   // 解析 + 分块 + 写块（同步方法）
com.kaoyan.ragqa.service.DocumentStatusService       // 状态流转（独立事务）
com.kaoyan.ragqa.service.DocumentProcessingTrigger   // 异步监听上传事件
com.kaoyan.ragqa.service.event.DocumentUploadedEvent // record(documentId)
com.kaoyan.ragqa.config.AsyncConfig                  // @EnableAsync + documentParseExecutor Bean
```

`AsyncConfig` 显式定义名为 `documentParseExecutor` 的 `ThreadPoolTaskExecutor`（核心 1、最大 2、队列 50、线程前缀 `doc-parse-`、拒绝策略 `AbortPolicy`），`DocumentProcessingTrigger` 用 `@Async("documentParseExecutor")`。不依赖 Spring Boot 默认执行器，避免项目里出现多个 `TaskExecutor` 时 `@Async` 选错。

**为什么拆三个类**：
- `DocumentProcessingService` 不标 `@Transactional`，它只负责“解析、分块、写块”的流程；
- `DocumentStatusService` 负责 `PARSING / CHUNKED / FAILED` 的独立事务，保证前端轮询能看到 `PARSING`；
- `DocumentProcessingTrigger` 负责把“事务提交后的上传事件”交给异步线程，避免解析线程读到未提交的 document 行。

**事件时序**：

```text
DocumentStorageService.store()
  └─ 写 document(PENDING) + saveAndFlush
  └─ 发布 DocumentUploadedEvent（事务内）
       └─ 事务提交
            └─ @TransactionalEventListener(AFTER_COMMIT) + @Async("documentParseExecutor")
                 └─ DocumentProcessingService.process(documentId)
```

**`process` 步骤**：

1. `DocumentStatusService.claimForParsing(id)`：
   - 用 `findByIdForUpdate` 行锁；
   - 只允许 `PENDING / FAILED / CHUNKED` 进入；
   - 置 `PARSING`、清空 `errorMessage`、`saveAndFlush`；
   - 返回 false 表示正在解析或状态不允许，直接退出。
2. 读 `document.storagePath`，拼成绝对路径，并校验 `normalize().startsWith(uploadRoot)`，防路径穿越。
3. 选解析器，解析文本。
4. 校验文本非空、长度 ≤ `max-text-chars`；分块；校验块数 ≤ `max-chunks`、块数 > 0。
5. `replaceChunks(documentId, kbId, chunks)`（一个事务）：
   - 批量删除旧 chunk；
   - 批量 `saveAll` 新 chunk；
   - `document.status = CHUNKED`；`errorMessage = null`；
   - `saveAndFlush`。
6. 任一步异常：
   - 记录日志（带 documentId、文件名）；
   - `DocumentStatusService.markFailed(id, friendlyMessage)`；
   - 不把异常抛给上传接口（上传已经成功，失败是后续处理的事）。

**重复上传/重解析语义**：

| 场景 | 行为 |
|---|---|
| 新文档 | 写 PENDING，发布事件 |
| 重复内容，已有状态 PENDING | 返回 200，不重复触发解析 |
| 重复内容，已有状态 FAILED | 返回 200，发布事件自动重试 |
| 重复内容，已有状态 CHUNKED / INDEXED | 返回 200，不重复解析 |
| 用户点“重解析” | 仅允许 PENDING / FAILED / CHUNKED；PARSING 返回 409 |
| 解析中进程崩溃 | 记录卡在 PARSING；用户可删除重传，或后续补“强制重置”接口（本阶段不做） |

**队列满兜底**：`@Async` 提交被拒绝时，捕获 `TaskRejectedException`，把文档置 `FAILED`，原因“解析队列已满，请稍后重试”。不能让上传接口因为后续异步提交失败而返回 500。

### 3.8 接口与 DTO

**新增 `DocumentQueryController`**（保留现有上传 `DocumentController` 不动）：

| 方法 | 路径 | 行为 |
|---|---|---|
| GET | `/api/documents/{id}` | 返回状态、块数、失败原因 |
| GET | `/api/knowledge-bases/{kbId}/documents` | 按创建时间倒序返回文档列表 |
| POST | `/api/documents/{id}/reparse` | 重解析，202 Accepted；PARSING 时 409 |
| DELETE | `/api/documents/{id}` | 删除记录 + chunk + 磁盘文件，204 |

**DTO**：

```java
public record DocumentStatusResponse(
        Long documentId,
        Long knowledgeBaseId,
        String fileName,
        DocumentStatus status,
        String errorMessage,
        long chunkCount,
        Instant createdAt) {}

public record DocumentListItemResponse(
        Long documentId,
        String fileName,
        DocumentStatus status,
        String errorMessage,
        long chunkCount,
        Instant createdAt) {}
```

**为什么新增列表接口**：
- 上传页刷新后，前端要能重新看到当前库有哪些文档、状态如何；
- 删除和重解析必须先看到文档；
- F2 只保证“接口通”，列表是 F3 状态反馈的必要依赖。

**删除顺序**：
1. 数据库事务内删 `document` 行（chunk 由外键 CASCADE 清理）；
2. 事务提交后删磁盘文件；
3. 文件删除失败只记日志，不回滚数据库。
- 反过来先删文件再删库，一旦数据库删除失败就会留下“库有记录、文件没了”的坏数据。

### 3.9 前端最小改动（继续单页 `App.vue`）

上传成功后：

1. 记录 `documentId`，立即显示“待解析”；
2. 每 1 秒 `fetch('/api/documents/{id}')` 轮询；
3. 状态映射：
   - `PENDING` → 待解析
   - `PARSING` → 解析中
   - `CHUNKED` → 已分块（显示块数）
   - `INDEXED` → 已入库（F4 才会出现）
   - `FAILED` → 解析失败（显示 `errorMessage` + “重试”按钮）
4. 看到 `CHUNKED / FAILED / INDEXED` 停止轮询；
5. 轮询上限 120 秒，超时显示“仍在解析，可稍后刷新”，提供手动刷新；
6. `onBeforeUnmount` 清理定时器。

文档列表：

1. 切换知识库时拉 `GET /api/knowledge-bases/{kbId}/documents`；
2. 每行显示文件名、状态徽标、块数、创建时间；
3. “重解析”按钮：`PARSING` 时禁用；
4. “删除”按钮：二次确认后调用 DELETE，刷新列表；
5. 失败时显示后端 `message`，不白屏。

**不做**：Vue Router、Axios、Pinia、独立文档管理页。F8 再统一重构。

### 3.10 测试计划（真实数据库，不 mock）

#### 纯单元测试（不启动 Spring、不连库）

`MarkdownTextSplitterTest`：
- 固定 H2/H3 文本：每块带标题路径；`chunk_index` 连续；
- 超长 H2 节：按段落/句子切，相邻块有 60 字左右重叠；
- 小表格：整表不拆；
- 超长表格：按行拆，每块重复表头；
- 代码块：不拆断；
- 空行、纯空白：不产生空块；
- 小于 `min-chars` 的相邻块：能合并则合并。

`PlainTextSplitterTest`：
- 多段落累积；
- 超长段落句号切分；
- 无标点长串硬切；
- 重叠不超过配置值；
- 文本长度恰好等于/略超 `max-chars` 的边界。

`MarkdownDocumentParserTest` / `TxtDocumentParserTest`：
- UTF-8 中文正常读取；
- 非 UTF-8 字节 → 明确异常；
- BOM 处理。

`PdfDocumentParserTest`：
- 损坏 PDF → 明确异常；
- 加密 PDF → “PDF 已加密”；
- 用户提供的中文文字型 PDF → 抽取文本包含预期中文（样本到位后补）。
- 注意：不要在单测里依赖操作系统字体生成中文 PDF，跨机器不稳定。

#### 真实数据库集成测试

新增 `DocumentProcessingIntegrationTest`：
- **不使用类级 `@Transactional`**。原因：异步线程看不到测试事务里未提交的 document 行；事件也要等事务提交才会触发。
- 用唯一临时知识库隔离数据；`@AfterEach` 删除临时库（CASCADE 清 document/chunk）并清理 `target/test-uploads`。
- 等待状态：轮询数据库最多 10 秒，直到 `CHUNKED / FAILED`；不要用固定 `Thread.sleep` 赌时间。

用例：

| 用例 | 断言 |
|---|---|
| 上传数据链路层 MD | 最终 `CHUNKED`；chunk 数 > 0；每块 `documentId / kbId` 正确；`chunk_index` 从 0 连续；`raw_text` 非空且带标题路径；至少有一块包含“CSMA/CD” |
| 上传多段 TXT | `CHUNKED`；块数合理；内容顺序与原文一致 |
| 上传纯空白 TXT | `FAILED`；`error_message` 有中文原因；无 chunk |
| 上传损坏 PDF | `FAILED`；`error_message` 含“PDF”；无 chunk |
| 上传中文文字型 PDF | `CHUNKED`；抽取文本含预期中文（样本到位后） |
| 重复上传已 CHUNKED 的同内容文件 | 返回 200；document 不新增；chunk 数不变；状态仍 CHUNKED |
| 重复上传 FAILED 的同内容文件 | 返回 200；自动重试一次；仍失败则状态 FAILED；不产生重复 chunk |
| 重解析 CHUNKED 文档 | 202；最终 CHUNKED；chunk 数不变或按新参数变化；无重复 `chunk_index` |
| 解析中重解析 | 409 |
| 删除文档 | 204；document 查不到；chunk 为 0；磁盘文件不存在 |
| 状态查询不存在 id | 404 |
| 跨库同内容 | 两个 document、两组 chunk，各自 `kb_id` 正确 |

现有 F2 `DocumentControllerTest` 保持 `@Transactional` 不变：
- 事务回滚时 `AFTER_COMMIT` 事件不会触发，因此 F2 用例仍然只断言 PENDING，不会受到异步解析干扰；
- 如果后续发现事件在回滚场景被误触发，再加显式开关，不靠猜。

#### 浏览器手动验收（最终标准）

1. 启动顺序：数据库 → 后端 → 前端；
2. 上传 `data/knowledge/408-计算机网络-数据链路层.md` 到「考研408」；
3. 观察状态 `PENDING/PARSING → CHUNKED`，记录块数；
4. 数据库抽查：

```sql
SELECT COUNT(*), MIN(chunk_index), MAX(chunk_index)
FROM chunk WHERE document_id = ?;

SELECT chunk_index, LEFT(raw_text, 80)
FROM chunk WHERE document_id = ? ORDER BY chunk_index LIMIT 5;
```

5. 确认表格块没有被从中间切断；
6. 上传纯空白 TXT / 损坏 PDF，确认页面显示中文失败原因；
7. 点“重解析”，确认状态重新走一遍且块数稳定；
8. 点“删除”，确认列表消失、`data/uploads/{kbId}/` 下对应文件消失；
9. 截图保存到 `docs/proof/`，控制台报错算失败。

### 3.11 文档收尾

- `README.md`：进度补 F3；如有新环境变量/配置项，补表。
- `BACKLOG.md`：勾掉 F3 相关条目。
- `DECISIONS.md`：追加本轮决策并更新状态。
- `docs/实施计划.md`：只改 F3 的“待验证”结论（PDFBox 版本、分块参数），不重写整份计划。
- `docs/proof/`：浏览器截图。

### 3.12 代码规范、性能与“反屎山”红线

这一节是实施时的硬约束，不是建议。

#### 3.12.1 结构与可读性

- 一个类只做一件事：
  - `DocumentParser` 只管“文件 → 文本”；
  - `TextSplitter` 只管“文本 → 块”；
  - `DocumentStatusService` 只管状态流转；
  - `DocumentProcessingService` 只管流程编排；
  - Controller 只管 HTTP 入参/出参，不写业务。
- 全部使用**构造器注入 + `final` 字段**，不用字段注入 `@Autowired`。
- DTO 用 `record`，Controller 不直接返回 Entity。
- 不引入 Lombok；与 F1 约定一致，手写 getter/setter。
- 单个方法控制在约 40 行以内，超过就拆私有方法；单个类控制在约 400 行以内。
- 配置值（400/60/80、200 万字符、5000 块、线程池大小）一律进 `application.yml`，不在代码里写魔法数字。
- 不写重复解析逻辑：解析器通过 `List<DocumentParser>` 注入选择，不再造一个多余的 Factory。
- 不写空 `catch`、不吞异常、不 `catch (Throwable)`；只在流程边界捕获 `Exception` 并转成用户可读原因。
- 日志用 SLF4J，不用 `System.out`；异常堆栈只进服务端日志，不返回给前端。
- 注释只写“为什么”，不写“这一行在干什么”；事务拆分、路径穿越校验、表格重复表头这几处必须有注释。

#### 3.12.2 字符串与内存

- 拼接文本用 `StringBuilder`，禁止在循环里 `String +=`。
- 不对 200 万字符的全文跑复杂正则；分块按行扫描，正则只用于单行判断，必要时预编译 `Pattern`。
- 不反复 `String.split` 大文本（会生成大量临时数组）；用手写扫描器。
- 文件只读一次：解析得到文本后，分块直接基于内存文本，不二次读盘。
- `PDDocument`、`BufferedReader` 全部 try-with-resources。
- 先校验 `max-text-chars` / `max-chunks`，再分配大对象；超限直接失败，不继续切。
- 不复制整段大文本做无意义 trim；只在块边界做 `substring`。

#### 3.12.3 数据库与事务

- `replaceChunks` 必须在一个事务里：删旧块 → `flush` → 插新块 → 改 `CHUNKED` → `flush`。
- `DocumentProcessingService` 不标类级 `@Transactional`；状态变更走 `DocumentStatusService` 的独立事务。
- `claimForParsing` 用 `PESSIMISTIC_WRITE` 行锁 + 状态守卫，防止两个线程同时解析同一文档。
- 文档列表的块数不要逐个 `countByDocumentId`（N+1）；用一条 `GROUP BY document_id` 的投影查询一次取回。
- 单文档状态查询才用 `countByDocumentId`。
- `chunk` 的 `id` 是 `BIGSERIAL`，Hibernate 对 IDENTITY 主键不会真正批量插入；当前典型 60-80 块，逐条 `saveAll` 可接受。不要为了“批量”去改主键策略；将来真有上万块再评估 `JdbcTemplate` 批量写。
- 删除文档先删库、后删文件；文件删除失败只记日志，不回滚数据库。

#### 3.12.4 异步与并发

- 线程池必须有界：`core=1 / max=2 / queue=50`，不用无界队列。
- 不用 `CallerRunsPolicy`，否则队列满时解析会回到上传请求线程，等于同步。
- `@Async` 提交被拒绝时捕获 `TaskRejectedException`，把文档置 `FAILED`，提示“解析队列已满”。
- 事件用 `@TransactionalEventListener(AFTER_COMMIT)`，不设 `fallbackExecution`，确保上传事务提交后才解析。
- 解析任务之间不共享可变状态；分块器、解析器都做成无状态 Bean。
- 不在解析线程里修改 HTTP 请求对象、`ThreadLocal` 或前端会话状态。

#### 3.12.5 接口与前端

- HTTP 语义：重解析 `202`，删除 `204`，文档不存在 `404`，解析中重解析 `409`。
- 错误原因用中文，不暴露绝对路径、SQL、堆栈。
- 前端轮询定时器必须在 `onBeforeUnmount` 清理；同一文档只保留一个定时器。
- 终态 `CHUNKED / FAILED / INDEXED` 立即停止轮询；120 秒超时后停止并给手动刷新。
- 删除必须二次确认；重解析、删除请求进行中按钮禁用，防连点。
- 不引入 Router/Axios/Pinia；F3 继续用原生 `fetch` 和单页状态。

#### 3.12.6 测试与反屎山验收清单

- 测试不用固定 `Thread.sleep` 赌时间；用“每 100ms 查一次，最多 10 秒”的轮询。
- 不用真实个人资料做自动化测试 fixture；自动化用合成 MD/TXT，真实数据只做手动验收。
- 每个测试独立建临时知识库，`@AfterEach` 清理库、chunk、文件。
- 交差前逐条自检：
  - `mvnw test` 全绿；
  - `mvn dependency:tree` 中 PDFBox 只有 3.0.8，`pdfbox-io`/`fontbox` 同版本，没有 `commons-logging`；
  - 没有 `System.out`、空 `catch`、未使用 import/字段；
  - 没有超过 60 行的方法、没有复制粘贴超过 10 行的重复逻辑；
  - 没有硬编码上传路径、分块参数、线程池大小；
  - 列表接口没有 N+1 查询；
  - 前端没有未清理的定时器。

### 3.13 实施顺序（按步骤落地，不攒到最后）

| 步骤 | 内容 | 完成标志 |
|---|---|---|
| 0 | 切 JDK 17、确认 Docker 健康、拉取 PDFBox | `java -version` = 17；`docker compose ps` healthy；`mvn dependency:tree` 看到 PDFBox 3.0.8 |
| 1 | V4 迁移 + `Document.errorMessage` + Repository 方法 + application.yml | 后端可编译；Flyway 启动迁移成功 |
| 2 | 解析层（接口 + MD/TXT/PDF 实现 + 异常映射） | 解析单测通过；损坏/非 UTF-8 分支有明确异常 |
| 3 | 分块层（MD 标题边界 + 纯文本段落 + 重叠 + 表格/代码块） | 分块单测覆盖边界并全绿 |
| 4 | 状态服务 + 处理服务 + 异步事件 + 上传触发 | 集成测试能等到 `CHUNKED`，失败能到 `FAILED` |
| 5 | 查询/列表/重解析/删除接口 + DTO | MockMvc/集成测试覆盖 200/202/204/404/409 |
| 6 | 前端轮询 + 列表 + 重解析/删除 | 浏览器可看到状态变化和块数 |
| 7 | 真实资料手动验收 + PDF 样本验收 + prove-it + 截图 + 文档收尾 | 达到 DoD；截图在 `docs/proof/` |

每步完成就立刻跑对应测试，不把问题留到第 7 步。

---

## 四、Assumptions & Decisions（本轮决策摘要）

| 决策项 | 选择 | 理由 | 关联 |
|---|---|---|---|
| 解析触发 | **异步 + 前端轮询** | 上传不被解析卡住；F4 加 Embedding 后仍适用 | F3 / F4 / F8 |
| 分块策略 | **标题边界优先 + 400 字 / 60 重叠** | 保住表格和公式；400 字为 bge 512 token 留余量 | F3 / F4 |
| F3 范围 | **后端全链路 + 最小前端** | 状态/删除/重解析是 F2 遗留项；完整管理 UI 留 F8 | F3 / F8 |
| 失败处理 | **保留记录 + error_message + 可重试** | 失败可解释、可排查、可恢复 | F3 / F7 |
| PDF 验收样本 | **用户提供文字型中文 PDF** | PDFBox 抽中文依赖内嵌字体，必须真样本 | F3 |
| PDF 库 | **Apache PDFBox 3.0.8** | 当前 3.x 最新版；纯 Java、无需外部服务 | F3 |
| PDFBox 兼容 | **显式 3.0.8 + 排除 commons-logging** | Spring Boot 4.1.1 BOM 不管理 PDFBox；Java 17 兼容 3.0.8；`spring-jcl` 已提供 JCL API，排除重复实现 | F3 |
| PDFBox API | **`Loader.loadPDF(...)`** | 3.x 已删除 `PDDocument.load(...)`；旧 2.x 教程不可直接抄 | F3 |
| 列表块数 | **GROUP BY 投影查询** | 避免每行一次 count 的 N+1；单文档状态才单查 | F3 |
| 自动化测试数据 | **合成 MD/TXT fixture** | 真实资料可能受版权/体积影响，且放在 gitignore 的 data/ 下；真实资料只做手动验收 | F3 / 测试 |
| 线程池 | **core=1 / max=2 / queue=50** | 有界、个人使用足够；队列满快速失败而不是无限堆积 | F3 |
| OCR | **不做** | 30h 预算内不引入 Tesseract/PaddleOCR；扫描件标 FAILED | F3 |
| TXT 编码 | **仅 UTF-8** | 用户资料统一 UTF-8；其它编码明确失败，不猜 | F3 |
| chunk 标题上下文 | **写入 rawText 前缀，不新增列** | 不改 F1 schema；F5/F7 直接可见 | F3 / F5 / F7 |
| 重复上传 FAILED | **自动重试** | 避免用户删了重传；失败记录保留便于排查 | F3 |
| 并发重解析 | **PESSIMISTIC_WRITE 行锁 + 状态守卫** | 防止同一文档被两个线程同时写块 | F3 |
| 唯一约束 | **chunk(document_id, chunk_index)** | 数据层兜底，防重复块 | F3 |
| 异步测试 | **非事务集成测试 + 手动清理** | 异步线程看不到未提交数据；必须测真实链路 | F3 / 全局测试策略 |
| 解析上限 | **200 万字符 / 5000 块（默认值）** | 防 20MB 文件打爆内存；可在配置中调 | F3 |

---

## 五、Verification Steps（按顺序执行）

### 5.1 环境准备

```powershell
# 1. 启动数据库
docker compose up -d db
docker compose ps

# 2. 切到 JDK 17（当前默认是 JDK 23）
$env:JAVA_HOME = 'C:\Users\Lin\.jdks'
java -version
```

### 5.2 自动化测试

```powershell
cd src/backend
.\mvnw.cmd test
```

预期：
- 原有 F1/F2 测试全绿；
- F3 分块单测全绿；
- F3 真实数据库集成测试全绿；
- 首次构建会下载 PDFBox。

### 5.3 手工验后端

```powershell
cd src/backend
.\mvnw.cmd spring-boot:run
```

另开终端：

```powershell
# 查知识库 id
curl.exe http://localhost:8080/api/knowledge-bases

# 上传真实资料（换成实际 kbId）
curl.exe -X POST "http://localhost:8080/api/knowledge-bases/1/documents" `
  -F "file=@../../data/knowledge/408-计算机网络-数据链路层.md"

# 用返回的 documentId 查状态
curl.exe http://localhost:8080/api/documents/{documentId}

# 查列表
curl.exe http://localhost:8080/api/knowledge-bases/1/documents
```

预期：状态最终 `CHUNKED`，`chunkCount` 约 60-80（以实际算法为准）。

### 5.4 验库与磁盘

```powershell
docker exec kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c `
  "SELECT id, file_name, status, error_message FROM document ORDER BY id DESC LIMIT 5;"

docker exec kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c `
  "SELECT document_id, COUNT(*), MIN(chunk_index), MAX(chunk_index) FROM chunk GROUP BY document_id;"

docker exec kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c `
  "SELECT chunk_index, LEFT(raw_text, 100) FROM chunk WHERE document_id = {id} ORDER BY chunk_index LIMIT 5;"

Get-ChildItem data\uploads -Recurse
```

### 5.5 手工验前端（最终验收）

```powershell
cd src/frontend
npm run dev
```

浏览器走一遍：上传 → 看解析中 → 看已分块和块数 → 重解析 → 删除；再传损坏 PDF 看失败原因。截图到 `docs/proof/`。

### 5.6 清理手工测试数据

```powershell
docker exec kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c `
  "DELETE FROM document WHERE file_name = '408-计算机网络-数据链路层.md';"
```

删除记录会 CASCADE 清 chunk；再按 `storage_path` 删除对应磁盘文件。

### 5.7 prove-it 验收协议（任务最后必须执行）

实现完成后，调用 Skill `prove-it`，按它的要求拿证据，不允许只说“做好了”。

**必须跑的命令**：

```powershell
docker compose ps

$env:JAVA_HOME = 'C:\Users\Lin\.jdks'
java -version

cd src/backend
.\mvnw.cmd test
```

**必须产出的证据**：

1. 测试结果：写明通过 N、失败 0；如果失败，先修到全绿再交差。
2. 依赖检查：`mvn dependency:tree` 中 PDFBox 3.0.8、`pdfbox-io`/`fontbox` 同版本，且没有 `commons-logging`。
3. 浏览器走查（真实浏览器，不是 curl）：
   - 上传 `data/knowledge/408-计算机网络-数据链路层.md`；
   - 看到 `PENDING/PARSING → CHUNKED` 和块数；
   - 上传纯空白 TXT 或损坏 PDF，看到中文失败原因；
   - 点“重解析”，状态重新走一遍；
   - 点“删除”，列表和文件都消失；
   - 控制台无报错（有报错算失败）。
4. 截图存到 `docs/proof/`，建议命名：
   - `f3-upload-parsing.png`
   - `f3-chunked.png`
   - `f3-failed.png`
   - `f3-reparse.png`
   - `f3-deleted.png`
5. 交差说明必须给出：测试命令、通过/失败数、截图路径、仍待验证项（例如 PDF 中文样本未到位）。

**prove-it 之后**再走全局闭环：grill-me 质询 → 有可复用经验则 write-a-skill → 用户审查 → 用户点头后 git commit。

---

## 六、教学要点（实施时向用户解释）

1. **同步 vs 异步**：为什么上传请求不能一直等解析；异步后“谁来做、做完了怎么知道”。
2. **轮询 vs SSE/WebSocket**：轮询是前端主动问；SSE 是服务端主动推。F3 用轮询，F7 流式回答才用 SSE。
3. **事务可见性**：为什么 `PARSING` 要单独提交；为什么异步线程看不到未提交的 document 行。
4. **`@TransactionalEventListener(AFTER_COMMIT)`**：保证“上传事务提交后再解析”，避免读到半成品数据。
5. **解析、分块、重叠、token 上限**：为什么 500 字不安全；为什么表格不能从中间切。
6. **幂等与唯一索引**：重解析为什么要先删旧块；唯一索引怎么兜底。
7. **删除顺序**：为什么先删库再删文件；文件删失败怎么办。
8. **路径穿越防护**：`storagePath` 来自数据库也不能直接信任，必须 `normalize().startsWith(uploadRoot)`。
9. **异步测试的坑**：`@Transactional` 测试回滚 + 异步线程 = 看不到数据；所以 F3 集成测试不用类级事务。
10. **失败原因落库**：为什么不把异常堆栈直接返回给前端；用户要看的是可读中文。

---

## 七、不做什么（避免范围蔓延）

- 不做 OCR、不做扫描件识别；
- 不做 Embedding、不写 `chunk.embedding`；
- 不做向量索引、不做检索；
- 不做页级引用、不做 PDF 页码定位；
- 不做 Vue Router / Axios / Pinia / 独立文档管理页（F8）；
- 不做后台任务持久化队列（进程重启丢排队任务，记录留库可重试）；
- 不做启动时自动恢复卡在 PARSING 的文档（用重解析/删除兜底）；
- 不做多文件批量上传、拖拽上传；
- 不调整 20MB 上传上限；
- 不做完整全局异常体系（F9）。

---

## 八、风险与待确认

| 风险/待确认 | 影响 | 处理 |
|---|---|---|
| 用户尚未提供文字型中文 PDF | PDF 中文抽取无法真实验收 | 样本到位后补集成测试；到位前 PDF 只验损坏/加密分支 |
| 400 字 / 60 重叠是否最优 | F4 可能仍超 token 或被截断 | F4 用 tokenizer 实测；参数在 `application.yml` 可调 |
| PDFBox 抽中文乱码 | 解析结果不可用 | 先做样本验证；乱码严重时只支持文字型 PDF 并在文档声明 |
| 表格跨块 | 检索片段缺列含义 | 超长表格按行拆并重复表头；单测覆盖 |
| 20MB 大文件 | 内存/块数爆炸 | `max-text-chars` / `max-chunks` 上限 |
| 解析进程崩溃卡 PARSING | 文档无法再处理 | 删除重传；后续可加强制重置接口 |
| 异步队列满 | 上传成功但解析没开始 | 捕获 `TaskRejectedException`，置 FAILED 并提示重试 |
| 集成测试变慢 | 每次跑测试要起库、等异步 | 用户已接受 CI 起库变慢；测试用轮询而非固定 sleep |
| PDFBox 与 Spring Boot 4.1.1 兼容 | 版本冲突/类缺失导致启动失败 | BOM 不管理 PDFBox，显式 3.0.8；`mvn dependency:tree` 验证 |
| PDFBox 自带 commons-logging | 与 `spring-jcl` 重复类，日志实现不确定 | pom 排除 `commons-logging`；依赖树确认只剩 `spring-jcl` |
| Docker / JDK 17 未就绪 | 测试直接失败 | 已确认 Docker healthy、JDK 17.0.18 可用；实施前再切 `JAVA_HOME` |

---

## 九、收尾（遵循全局闭环规则）

1. 实现 + 单测 + 集成测试全绿；
2. 调用 Skill `prove-it`，按 5.7 跑测试、查依赖树、浏览器走查、截图到 `docs/proof/`；
3. 交差说明写清测试命令与结果（通过 N，失败 0）、依赖树结论、截图路径、未验证项；
4. 向用户发起 grill-me 质询（异步是否真的需要、400/60 是否合适、删除/重解析语义是否够用、PDF 样本是否到位）；
5. 若有可复用经验，用 write-a-skill 沉淀；
6. 用户审查通过后再 git commit，不擅自提交。

---

## 十、实施结果（2026-10-26）

**状态：已完成并通过验收。**

| 项 | 结果 |
|---|---|
| 后端测试 | `.\mvnw.cmd test`，通过 50，失败 0 |
| 前端构建 | `npm run build` 成功 |
| PDFBox | 3.0.8，仅传递 `pdfbox-io` / `fontbox`，已排除 `commons-logging` |
| 真实资料 | `data/knowledge/408-计算机网络-数据链路层.md`（40.3 KB）→ `已分块`，107 块 |
| 重解析 | 块 id 由 683–789 变为 790–896，块数与序号连续（0–106） |
| 删除 | `document` 0 行、`chunk` 0 行，磁盘文件已删除 |
| 浏览器走查 | 控制台 0 报错；截图 `docs/proof/f3-02-chunked.png`、`f3-03-reparse.png`、`f3-04-delete.png` |

**实施中的偏差与修正**：
- 浏览器对 `202 / 204` 这类无响应体的请求会在控制台报 `net::ERR_ABORTED`（虽然前端逻辑正常）。前端在 `reparse` / `delete` 分支显式 `await response.text()` 消费响应体后报错消失，接口状态码语义不变。已记入 `DECISIONS.md`。

**验收后追加（用户拍板）**：
- 启动恢复：`DocumentStartupRecovery` 在 `ApplicationReadyEvent` 把残留 `PARSING` 置 `FAILED`，原因写明“服务重启导致解析中断，文档停在「解析中」；请点「重解析」重新处理”，并把 `PENDING` 重新入队；队列拒绝时置 `FAILED("解析队列已满")`。
- 轮询超时文案：保留 120 秒上限，提示改为“已等待 2 分钟仍未完成，解析可能还在后台进行（大文件会更慢）；点「刷新」查看最新进度”。


