# F1 数据模型（含 knowledge_base_id）实施计划

> 目标读者：用户本人（学习用途）+ 后续执行者
> 配套文档：`docs/实施计划.md` F1 段、`DECISIONS.md`、`README.md`
> 前置：F0 已完成（Spring Boot 4.1.1 后端 + pgvector/pg17 容器 + PingController 可用 + Gitee 已推送）

---

## 一、Summary（这一阶段要干什么）

F1 的核心目标：把"数据长什么样"想清楚并落到数据库里——每条数据都贴一张"我属于哪个知识库"的标签，让"考研408"（计算机统考）和"考研金融"（431/396 业务课）两个方向的资料不串味。

具体产出 5 张表（`knowledge_base` / `document` / `chunk` / `chat_session` / `chat_message`），其中 `chunk.embedding` 列定为 `vector(512)`（与 `bge-small-zh-v1.5` 一致，DECISIONS 2026-10-23 已拍板），用 Flyway 管理建表脚本，写对应 Entity/Repository，并灌入"考研408""考研金融"两条种子数据。

DoD（来自实施计划）：
- 启动后端 → 数据库自动出现 5 张表 + `chunk.embedding` 向量列
- 能用 SQL 查到"考研408"库下有几篇文档（F1 阶段为 0 篇，但 SQL 能跑通）

---

## 二、Current State Analysis（当前已有底子）

### 2.1 后端工程（F0 已就位）
- `src/backend/pom.xml`：Spring Boot 4.1.1 + Java 17 + spring-boot-starter-data-jpa + spring-boot-starter-webmvc + postgresql 驱动；测试依赖 spring-boot-starter-data-jpa-test / spring-boot-starter-webmvc-test
- `src/backend/src/main/resources/application.yml`：已配 `spring.datasource`（指向 localhost:5432/kaoyan_rag）+ `spring.jpa.hibernate.ddl-auto: none`（关键：让 JPA 不再自动建表，把建表权交给 Flyway）+ `spring.jpa.open-in-view: false`
- `src/backend/src/main/java/com/kaoyan/ragqa/RagqaApplication.java`：主类 `@SpringBootApplication`
- `src/backend/src/main/java/com/kaoyan/ragqa/web/PingController.java`：`GET /ping → "pong"` 已通
- `src/backend/src/test/java/com/kaoyan/ragqa/web/PingControllerTest.java`：纯单测范本（不启动 Spring）
- `src/backend/src/test/java/com/kaoyan/ragqa/RagqaApplicationTests.java`：`@SpringBootTest` 范本（启动 Spring 上下文，但 F0 时没连库）

### 2.2 数据库（F0 已就位）
- `docker-compose.yml`：service `db` 用 `pgvector/pgvector:pg17`，端口 5432，挂载 `./scripts/db/init` 到 `/docker-entrypoint-initdb.d:ro`（容器首次启动时跑 SQL）
- `scripts/db/init/01-extension.sql`：仅 `CREATE EXTENSION IF NOT EXISTS vector;`（pgvector 扩展，F0 已确认健康检查通过）
- 数据卷 `pgdata` 已存在；按项目记忆，**改 Docker init 脚本必须删卷重建才生效**——这正是引入 Flyway 要解决的痛点

### 2.3 配置约定（项目记忆）
- 配置统一走 `.env`，前后端与 Docker Compose 共用同一份
- 测试分两类：纯单测（不启动 Spring、不连库）+ 集成测试（需库就绪）
- 启动顺序固定：数据库 → 后端 → 前端
- 后端启动时立即连库校验元数据

---

## 三、Proposed Changes（具体改动 + 为什么这么做）

### 3.1 引入 Flyway 依赖

**改动文件**：`src/backend/pom.xml`

**做什么**：在 `<dependencies>` 里追加两个依赖：
```xml
<dependency>
    <groupId>org.flywaydb</groupId>
    <artifactId>flyway-core</artifactId>
</dependency>
<dependency>
    <groupId>org.flywaydb.flyway-database-extensions</groupId>
    <artifactId>flyway-database-postgresql</artifactId>
</dependency>
```

**为什么这么做**：
- Spring Boot 4.1.1 父 BOM 已管理 Flyway 版本号，所以不需要写 `<version>`，BOM 自动给一个与 Spring Boot 兼容的版本
- `flyway-core` 是核心引擎，`flyway-database-postgresql` 是 PostgreSQL 方言适配器（Flyway 10.x 之后数据库驱动拆成独立模块，必须显式声明）
- 选 Flyway 而不是 `schema.sql`（用户已拍板）：解决"Docker init 脚本改了必须删卷重建"的痛点；版本化可追溯；课程作业"工程化"加分项；为 F4 改向量维度时的迁移脚本留路径

**怎么验证**：`mvnw.cmd dependency:tree | findstr flyway` 应能看到两包都进来了

---

### 3.2 启用 Flyway 配置

**改动文件**：`src/backend/src/main/resources/application.yml`

**做什么**：在 `spring` 节点下追加 `flyway` 段：
```yaml
spring:
  config:
    import: optional:file:../../.env[.properties]
  application:
    name: ragqa
  datasource:
    url: jdbc:postgresql://localhost:${POSTGRES_PORT:5432}/${POSTGRES_DB:kaoyan_rag}
    username: ${POSTGRES_USER:kaoyan}
    password: ${POSTGRES_PASSWORD:change_me}
  jpa:
    hibernate:
      ddl-auto: none      # 不让 Hibernate 自动建表，由 Flyway 接管
    open-in-view: false
  flyway:
    enabled: true
    locations: classpath:db/migration
    baseline-on-migrate: false   # 全新库，不需要 baseline
```

**为什么这么做**：
- `enabled: true`：显式声明（Spring Boot 默认就 true，但写出来给读代码的人看）
- `locations: classpath:db/migration`：约定 Flyway 脚本目录，等下我们要把 SQL 放这里
- `baseline-on-migrate: false`：项目是全新库，不需要对老库做基线对齐
- `ddl-auto: none`：F0 已设，配合 Flyway 用——不让 Hibernate 抢建表权

**怎么验证**：启动后端，日志里会打印 `Flyway ... Migrating schema "public" to version "1 - init"` 之类

---

### 3.3 写建表脚本 V1__init.sql

**改动文件**：`src/backend/src/main/resources/db/migration/V1__init.sql`（新建目录与文件）

**做什么**：5 张表的 DDL，关键设计如下表：

| 表 | 字段（关键） | 索引 | 外键策略 |
|---|---|---|---|
| `knowledge_base` | `id BIGSERIAL PK`, `name VARCHAR(100) NOT NULL UNIQUE`, `description TEXT`, `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()` | unique(name) | — |
| `document` | `id BIGSERIAL PK`, `knowledge_base_id BIGINT NOT NULL`, `file_name VARCHAR(255) NOT NULL`, `storage_path VARCHAR(512) NOT NULL`, `status VARCHAR(20) NOT NULL DEFAULT 'PENDING'`, `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()` | index(knowledge_base_id) | `FOREIGN KEY (knowledge_base_id) REFERENCES knowledge_base(id) ON DELETE CASCADE` |
| `chunk` | `id BIGSERIAL PK`, `document_id BIGINT NOT NULL`, `knowledge_base_id BIGINT NOT NULL`, `chunk_index INT NOT NULL`, `raw_text TEXT NOT NULL`, `embedding vector(512)`, `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()` | index(document_id), index(knowledge_base_id) | `FOREIGN KEY (document_id) REFERENCES document(id) ON DELETE CASCADE`；`FOREIGN KEY (knowledge_base_id) REFERENCES knowledge_base(id) ON DELETE CASCADE` |
| `chat_session` | `id BIGSERIAL PK`, `knowledge_base_id BIGINT`, `title VARCHAR(255)`, `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()` | index(knowledge_base_id) | `FOREIGN KEY (knowledge_base_id) REFERENCES knowledge_base(id) ON DELETE SET NULL` |
| `chat_message` | `id BIGSERIAL PK`, `session_id BIGINT NOT NULL`, `role VARCHAR(20) NOT NULL`, `content TEXT NOT NULL`, `cited_chunks JSONB`, `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()` | index(session_id) | `FOREIGN KEY (session_id) REFERENCES chat_session(id) ON DELETE CASCADE` |

**为什么这么做**（逐个决策的 why）：

1. **主键用 `BIGSERIAL` 而不是 UUID**
   - 概念：`BIGSERIAL` 是 PostgreSQL 的"自增大整数"，每插一行自动 +1
   - 理由：项目小（个人考研资料库），ID 简短好查（命令行 psql 时 `WHERE id=3` 比 `WHERE id='550e8400-...'` 方便）；UUID 适合分布式/隐私场景，本项目都不需要
   - 代价：未来如果多实例合并库会冲突——但本项目根本不会到那一步

2. **外键删除策略（实施计划要求级联）**
   - `document → knowledge_base` / `chunk → document` / `chunk → knowledge_base` / `chat_message → chat_session`：**CASCADE**（删父行同时删子行）
     - 理由：删知识库时其下所有文档、块都要清掉，避免脏数据；删文档时其下所有块也要清
   - `chat_session → knowledge_base`：**SET NULL**
     - 理由：知识库被删时，会话记录保留（用户聊天历史不丢），仅断开关联；这样不会因为删个知识库把用户聊天记录也带没
   - `chunk → knowledge_base` 冗余外键（chunk 表既指向 document 又直接指向 knowledge_base）
     - 理由：实施计划明确要求 chunk 表带 `knowledge_base_id`，方便 F5 检索时**强制按 kbId 过滤**（多知识库场景防串库的关键）；冗余存储换查询安全

3. **时间字段用 `TIMESTAMPTZ DEFAULT NOW()`**
   - 概念：`TIMESTAMPTZ` = timestamp with time zone，存进去会带时区信息；`NOW()` 返回当前事务开始时间
   - 理由：实施计划明确要求"统一用 UTC"；`TIMESTAMPTZ` 让数据库自己管时区，应用层不需要手动转；Spring Boot 端读出来是 `Instant`/`OffsetDateTime`，自动带 UTC
   - 不用 `TIMESTAMP`（不带时区）：跨时区会乱，未来部署到云服务器（可能不同时区）会踩坑

4. **向量列 `vector(512)`**
   - 理由：DECISIONS 2026-10-23 已拍板 `bge-small-zh-v1.5` 512 维；维度写错后面全废，所以这里定死
   - 没有 `NOT NULL`：F1 阶段先建表，F3 写 chunk 时还没算向量（F4 才算），所以允许 NULL；F4 入库时再 UPDATE 填充

5. **状态字段 `VARCHAR(20)` 而不是 PostgreSQL 原生 `enum`**
   - 概念：PG 原生 enum 是独立类型 `CREATE TYPE doc_status AS ENUM('PENDING', 'PARSING', ...)`，然后列类型写 `doc_status`
   - 理由选 VARCHAR：PG enum 改值时要 `ALTER TYPE ... ADD VALUE`（且不能在事务里跑，麻烦）；删值几乎做不到。VARCHAR + 应用层 Java enum 已经够约束；万一未来要加状态值，VARCHAR 不需要改库
   - 应用层 Java enum：`DocumentStatus` 用 `@Enumerated(EnumType.STRING)` 映射，存进去是字符串 `"PENDING"`，可读性好

6. **`chat_message.cited_chunks` 用 `JSONB`**
   - 概念：`JSONB` 是 PG 的二进制 JSON 类型，能存数组/对象，支持索引和查询
   - 理由：一条 AI 回答可能引用多段 chunk（如 `[{documentId, chunkId, score, text}, ...]`），结构灵活；比单独建一张 `chat_message_citation` 关联表简单（F1 阶段不需要复杂查询引用）
   - 选 `JSONB` 而非 `JSON`：JSONB 支持索引、查询效率高，JSON 只是文本存储

7. **索引**
   - 给所有外键列加普通 B-tree 索引（`CREATE INDEX`）
   - 理由：JPA 默认不会自动给外键建索引；F2-F5 会按 `knowledge_base_id` / `document_id` 频繁查询，没索引会全表扫
   - `chunk.embedding` 的向量索引（HNSW/IVFFlat）**F1 不建**：实施计划写明"数据量小时无索引也很快；别一开始就被索引参数卡住"，留给 F5 实测

---

### 3.4 写种子数据脚本 V2__seed.sql

**改动文件**：`src/backend/src/main/resources/db/migration/V2__seed.sql`（新建）

**做什么**：
```sql
INSERT INTO knowledge_base (name, description) VALUES
    ('考研408', '计算机学科考研 408 方向备考资料（数据结构、计算机组成原理、操作系统、计算机网络）'),
    ('考研金融', '金融学考研 431 / 396 方向备考资料');
```

**为什么这么做**：
- 拆 V2 而不是塞进 V1：建表和数据分开，未来加字段（V3 改表）不影响种子数据；如果种子要改，写 V3__update_seed.sql 而不是动 V2（Flyway 已执行的脚本不能改，否则 checksum 校验失败）
- 命名"考研408"和"考研金融"：**用户 2026-10-25 澄清**——本项目的本质是"给考研用的多知识库问答"，考研分两个方向：408（计算机统考）和金融（431 / 396 业务课）。两个方向是**独立的知识库**，不能揉在一起，否则问答会串味（如问"哈希表"会检索出"利率市场化"的资料，毫无意义）
  - "考研408"：408 是计算机学科统考科目代码（数据结构 + 组成原理 + 操作系统 + 网络），用户本人即考此方向
  - "考研金融"：431 是金融学综合（学硕），396 是经济类综合能力（专硕），两个都是金融方向考研的业务课代码
- DECISIONS 2026-10-20 早期笼统说法"'考研库''金融库'"应理解为这两个方向的简称——本次种子数据把语义写清楚
- 用户后续可在审查时调整描述文案（如要不要加更多科目代码、要不要分学硕/专硕建两个库等）

---

### 3.5 写 Entity 类（5 个 + 2 个枚举）

**新建目录与文件**：
- `src/backend/src/main/java/com/kaoyan/ragqa/entity/KnowledgeBase.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/entity/Document.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/entity/Chunk.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/entity/ChatSession.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/entity/ChatMessage.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/entity/enums/DocumentStatus.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/entity/enums/MessageRole.java`

**做什么**：每个类 `@Entity @Table(name="...")`，主键 `@Id @GeneratedValue(strategy = GenerationType.IDENTITY)`，字段用 `@Column`。状态字段用 `@Enumerated(EnumType.STRING)`。

**关键决策**：
1. **包结构 `com.kaoyan.ragqa.entity` 与 `com.kaoyan.ragqa.entity.enums`**
   - 与现有 `com.kaoyan.ragqa.web` 同级，符合"按职责分包"惯例
   - enums 放 entity 子包，因为它们只服务 Entity

2. **不引入 Lombok，手写 getter/setter**
   - 概念：Lombok 用注解 `@Data`/`@Getter` 自动生成 getter/setter；项目目前未引入
   - 理由：手写 getter/setter 对学习更直观（能看到 JPA 实际依赖什么）；少一个依赖、少一个 IDE 插件要求；课程作业里"自己写"比"用 Lombok 黑箱"更站得住
   - 代价：代码长一些（每个类 30-50 行），但只有 5 个类，可接受

3. **Chunk entity 暂不映射 `embedding` 字段**
   - 概念：Hibernate 不原生支持 pgvector 的 `vector` 类型；要么用 `@Transient`（完全不映射）、要么用自定义 `UserType`、要么引入 `com.pgvector:pgvector` 第三方包
   - 决策：F1 阶段 Chunk 类**不写 `embedding` 字段**（既不加 @Transient 也不加 @Column）——直接不声明
   - 理由：F1 不读写向量，F4 才需要；F4 时再决定走哪条路（pgvector-java 包 / native query / Hibernate 自定义类型），不提前绑死
   - 代价：Chunk entity 上不能直接 `chunk.getEmbedding()`——但 F1 阶段没这个需求

4. **时间字段映射成 `java.time.Instant`**
   - 概念：`Instant` 是 Java 8+ 的"瞬间"类，自带 UTC，与 `TIMESTAMPTZ` 完美对应
   - 理由：不用 `Date`（老旧、可变、有时区坑）也不用 `LocalDateTime`（不带时区）；`Instant` 是工程化首选
   - 配合 `@Column(name = "created_at", updatable = false)` 让创建时间不可被 update

5. **`cited_chunks` 映射成 `String`**
   - F1 阶段简化：把 JSONB 当 String 存（手动 JSON.toJSONString / parse），等 F7 真用时再考虑用 Hibernate JSON 类型或 `JsonNode`
   - 理由：F1 不读写这个字段，过度设计无意义

---

### 3.6 写 Repository 接口（5 个）

**新建文件**：
- `src/backend/src/main/java/com/kaoyan/ragqa/repository/KnowledgeBaseRepository.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/repository/DocumentRepository.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/repository/ChunkRepository.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/repository/ChatSessionRepository.java`
- `src/backend/src/main/java/com/kaoyan/ragqa/repository/ChatMessageRepository.java`

**做什么**：每个继承 `JpaRepository<Entity, Long>`，按 F1 实际需要加派生查询：
- `KnowledgeBaseRepository`：`Optional<KnowledgeBase> findByName(String name)`（验证种子数据用）
- `DocumentRepository`：`List<Document> findByKnowledgeBaseId(Long kbId)`（DoD 要查"考研408 库下几篇文档"）
- 其他三个：F1 阶段先空接口，F2-F7 用到时再加方法

**为什么这么做**：
- 概念：Spring Data JPA 的"派生查询"——你声明方法名 `findByKnowledgeBaseId`，框架自动翻译成 `WHERE knowledge_base_id = ?`，不需要写 SQL
- 不用 `@Query` 写 native SQL：F1 用不到复杂查询，派生查询足够；F5 检索向量时再用 `@Query(value = "... <=> ?::vector", nativeQuery = true)`

---

### 3.7 写集成测试验证 F1

**新建文件**：`src/backend/src/test/java/com/kaoyan/ragqa/repository/KnowledgeBaseRepositoryTest.java`

**做什么**：
```java
@SpringBootTest
class KnowledgeBaseRepositoryTest {
    @Autowired KnowledgeBaseRepository repo;

    @Test
    void seedDataExists() {
        List<KnowledgeBase> all = repo.findAll();
        assertThat(all).hasSize(2);
        assertThat(all).anyMatch(kb -> "考研408".equals(kb.getName()));
    }

    @Test
    void findByNameReturnsKaoyan() {
        assertThat(repo.findByName("考研408")).isPresent();
    }
}
```

并补充一个 `DocumentRepositoryTest`：
```java
@SpringBootTest
class DocumentRepositoryTest {
    @Autowired DocumentRepository repo;
    @Autowired KnowledgeBaseRepository kbRepo;

    @Test
    void noDocumentsYet() {
        KnowledgeBase kb = kbRepo.findByName("考研408").orElseThrow();
        List<Document> docs = repo.findByKnowledgeBaseId(kb.getId());
        assertThat(docs).isEmpty();   // DoD: 能查到"考研408 库下几篇文档"，F1 阶段为 0
    }
}
```

**为什么这么做**：
- 集成测试（项目记忆约定）：要启动 Spring + 连库，验证 Flyway 真的跑了 + 种子数据真的进了
- `@SpringBootTest`：会启动完整 Spring 上下文，连真实数据库（不是内存库——因为 pgvector 类型 Hibernate 不支持，必须连真 PG）
- 不用 H2 内存库替代：H2 不支持 pgvector，强行用会跳过 vector 列的校验，失去集成测试意义

**注意**：跑测试前必须先 `docker compose up -d db` 把库起来，否则测试直接失败（项目记忆"启动顺序"约束）

---

### 3.8 文档收尾

**改动文件**：
1. `README.md`：把"当前进度"里 `- [ ] F1 数据模型` 改成 `- [x] F1 数据模型`；并在技术栈段补一句"Flyway 管理数据库迁移"
2. `DECISIONS.md`：追加 2026-10-25 的决策行（Flyway 选型、外键策略、TIMESTAMPTZ/UTC、JSONB 引用、状态用 VARCHAR+应用层 enum、Chunk embedding 暂不映射）

**为什么这么做**：DECISIONS 是项目级决策档案，按全局规则每个开发闭环要更新；README 是开源仓库门面，进度要准

---

## 四、Assumptions & Decisions（决策摘要表）

| 决策项 | 选择 | 理由 | 关联 |
|---|---|---|---|
| 迁移工具 | Flyway | 用户拍板；解决 Docker init 痛点；工程化加分 | F1 / 全局 |
| 主键 | `BIGSERIAL` | 简单、查询友好；项目小无需 UUID | F1 |
| 外键删除 | CASCADE（document→kb / chunk→document / chunk→kb / message→session）；SET NULL（session→kb） | 删知识库时清干净；保留会话历史断关联 | F1 |
| 时间字段 | `TIMESTAMPTZ DEFAULT NOW()` | 实施计划要求 UTC；自动带时区 | F1 |
| 向量列 | `vector(512)` | DECISIONS 2026-10-23 拍板 bge-small-zh-v1.5 | F1 / F4 |
| 状态字段 | `VARCHAR(20)` + 应用层 enum | 比 PG enum 灵活，改值不用 ALTER TYPE | F1 |
| 引用字段 | `JSONB` | 一对多引用灵活；后续可加索引 | F1 / F7 |
| Chunk entity embedding | F1 暂不映射 | F1 不读写向量；F4 再决策（pgvector-java / native query / UserType） | F1 / F4 |
| 包结构 | `com.kaoyan.ragqa.entity` / `.repository` / `.entity.enums` | 行业惯例；与 .web 同级 | F1 |
| 不引入 Lombok | 手写 getter/setter | 学习直观；少依赖 | F1 |
| 种子数据 | "考研408" / "考研金融" | 用户 2026-10-25 澄清：考研两个独立方向（408 计算机 + 金融 431/396），不能揉在一起，否则问答串味 | F1 |
| 向量索引 | F1 不建 | 实施计划"数据量小不要被索引卡住"；F5 实测 | F1 / F5 |

## 五、Verification Steps（怎么验证 DoD 达成）

按以下顺序执行：

1. **依赖检查**：
   ```
   cd src/backend
   .\mvnw.cmd dependency:tree | findstr flyway
   ```
   预期看到 `flyway-core` 和 `flyway-database-postgresql`

2. **启动数据库**：
   ```
   docker compose up -d db
   docker compose ps    # 应是 healthy 状态
   ```

3. **启动后端**（按项目记忆启动顺序）：
   ```
   cd src/backend
   .\mvnw.cmd clean spring-boot:run
   ```
   预期日志出现 `Flyway Community Edition ... Migrating schema "public" to version "1 - init"` 和 `version "2 - seed"`

4. **验证表已建**：
   ```
   docker exec -it kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c "\dt"
   ```
   预期看到：`knowledge_base` / `document` / `chunk` / `chat_session` / `chat_message` / `flyway_schema_history`（Flyway 自己的版本表）

5. **验证向量列**：
   ```
   docker exec -it kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c "\d chunk"
   ```
   预期看到 `embedding | vector(512)`

6. **验证种子数据**：
   ```
   docker exec -it kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c "SELECT id, name FROM knowledge_base;"
   ```
   预期看到"考研408"和"考研金融"两条

7. **验证 DoD（"考研408 库下几篇文档"）**：
   ```
   docker exec -it kaoyan-rag-db psql -U kaoyan -d kaoyan_rag -c "SELECT COUNT(*) FROM document d JOIN knowledge_base kb ON d.knowledge_base_id=kb.id WHERE kb.name='考研408';"
   ```
   预期返回 0（F1 阶段还没有文档，但 SQL 跑通即 DoD 达成）

8. **跑集成测试**：
   ```
   cd src/backend
   .\mvnw.cmd test
   ```
   预期 `KnowledgeBaseRepositoryTest` 和 `DocumentRepositoryTest` 全绿；`PingControllerTest` 仍通过

---

## 六、教学要点（实施时会向用户解释的关键概念）

实施过程中会逐步讲解：
1. **Flyway 工作原理**：版本号 + checksum 机制；为什么已执行脚本不能改；`flyway_schema_history` 表的作用
2. **JPA Entity 与表的关系**：`@Entity` 是类↔表的映射；`@Id` 是主键；`@GeneratedValue(IDENTITY)` 走 PG 的 `SERIAL` 序列
3. **`@Enumerated(EnumType.STRING)` 为什么选 STRING 不选 ORDINAL**：ORDINAL 存序号（0,1,2），未来在中间插一个值就乱套；STRING 存名字，稳
4. **派生查询（Derived Query）**：Spring Data JPA 怎么把 `findByKnowledgeBaseId` 翻译成 SQL；命名规则文档
5. **`@SpringBootTest` 与纯单测的区别**：前者启动完整 Spring 上下文 + 连库；后者只跑一个类的方法
6. **pgvector 的 `vector(N)` 类型**：为什么 Hibernate 不原生支持；F4 有哪些处理方案
7. **外键级联策略的取舍**：CASCADE 删干净 vs SET NULL 保历史；什么时候选哪个

---

## 七、不做什么（避免范围蔓延）

按"只做必要的"原则，F1 阶段**不做**这些（留给后续功能块）：
- 不写文档上传接口（F2）
- 不写解析分块逻辑（F3）
- 不调 Embedding 模型（F4）
- 不写向量检索 SQL（F5）
- 不建向量索引 HNSW/IVFFlat（F5）
- 不引入 Lombok / MapStruct（B-lite 路线，少依赖优先）
- 不写 Controller（F1 只到 Repository 层，Controller 等 F2 用到时再加）
- 不改前端（F1 是纯后端 + 数据库的事）
