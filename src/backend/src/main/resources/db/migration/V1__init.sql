-- F1 数据模型初始化
-- 5 张表：knowledge_base / document / chunk / chat_session / chat_message
-- 关键设计：
--   1) 主键 BIGSERIAL（自增大整数），项目小无需 UUID
--   2) 时间字段 TIMESTAMPTZ DEFAULT NOW()，统一 UTC
--   3) chunk.embedding 用 vector(512)，与 bge-small-zh-v1.5 一致（DECISIONS 2026-10-23）
--   4) chunk 表冗余 knowledge_base_id 外键，方便 F5 检索时强制按 kbId 过滤
--   5) chat_session.knowledge_base_id 用 ON DELETE SET NULL，保留会话历史断关联
--   6) 状态字段用 VARCHAR(20)，应用层 Java enum 用 @Enumerated(EnumType.STRING) 映射

-- 1) 知识库表
CREATE TABLE knowledge_base (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(100) NOT NULL UNIQUE,
    description TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 2) 文档表
CREATE TABLE document (
    id                 BIGSERIAL PRIMARY KEY,
    knowledge_base_id BIGINT NOT NULL,
    file_name          VARCHAR(255) NOT NULL,
    storage_path       VARCHAR(512) NOT NULL,
    status             VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_document_knowledge_base
        FOREIGN KEY (knowledge_base_id) REFERENCES knowledge_base(id) ON DELETE CASCADE
);
CREATE INDEX idx_document_knowledge_base_id ON document(knowledge_base_id);

-- 3) 文本块表（含向量列）
-- embedding 暂允许 NULL：F3 写入 chunk 时还没算向量（F4 才算），F4 入库时再 UPDATE 填充
CREATE TABLE chunk (
    id                 BIGSERIAL PRIMARY KEY,
    document_id        BIGINT NOT NULL,
    knowledge_base_id BIGINT NOT NULL,
    chunk_index        INT NOT NULL,
    raw_text           TEXT NOT NULL,
    embedding          vector(512),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_chunk_document
        FOREIGN KEY (document_id) REFERENCES document(id) ON DELETE CASCADE,
    CONSTRAINT fk_chunk_knowledge_base
        FOREIGN KEY (knowledge_base_id) REFERENCES knowledge_base(id) ON DELETE CASCADE
);
CREATE INDEX idx_chunk_document_id ON chunk(document_id);
CREATE INDEX idx_chunk_knowledge_base_id ON chunk(knowledge_base_id);

-- 4) 聊天会话表
-- knowledge_base_id 用 ON DELETE SET NULL：删知识库时保留会话历史，仅断关联
CREATE TABLE chat_session (
    id                 BIGSERIAL PRIMARY KEY,
    knowledge_base_id BIGINT,
    title              VARCHAR(255),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_session_knowledge_base
        FOREIGN KEY (knowledge_base_id) REFERENCES knowledge_base(id) ON DELETE SET NULL
);
CREATE INDEX idx_session_knowledge_base_id ON chat_session(knowledge_base_id);

-- 5) 聊天消息表
-- cited_chunks 用 JSONB：一条 AI 回答可能引用多段 chunk，结构灵活
CREATE TABLE chat_message (
    id            BIGSERIAL PRIMARY KEY,
    session_id    BIGINT NOT NULL,
    role          VARCHAR(20) NOT NULL,
    content       TEXT NOT NULL,
    cited_chunks  JSONB,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_message_session
        FOREIGN KEY (session_id) REFERENCES chat_session(id) ON DELETE CASCADE
);
CREATE INDEX idx_message_session_id ON chat_message(session_id);
