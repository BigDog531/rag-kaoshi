-- F11 第 2 步：两级语义缓存
-- index_version 是「知识库第几版」：文档进出可检索集合时 +1，旧缓存自然失效。
ALTER TABLE knowledge_base ADD COLUMN index_version BIGINT NOT NULL DEFAULT 0;

CREATE TABLE qa_cache (
    id                 BIGSERIAL PRIMARY KEY,
    user_id            BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    knowledge_base_id  BIGINT NOT NULL REFERENCES knowledge_base(id) ON DELETE CASCADE,
    model              VARCHAR(100) NOT NULL,
    prompt_version     VARCHAR(30)  NOT NULL,
    index_version      BIGINT       NOT NULL,
    question_hash      CHAR(64)     NOT NULL,
    question_text      TEXT         NOT NULL,
    question_embedding vector(512)  NOT NULL,
    answer             TEXT         NOT NULL,
    citations          JSONB        NOT NULL DEFAULT '[]',
    grounded           BOOLEAN      NOT NULL,
    hit_count          INTEGER      NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    last_hit_at        TIMESTAMPTZ
);

CREATE UNIQUE INDEX uk_qa_cache_exact ON qa_cache
    (user_id, knowledge_base_id, model, prompt_version, index_version, question_hash);
CREATE INDEX idx_qa_cache_scope ON qa_cache
    (user_id, knowledge_base_id, model, prompt_version, index_version);
CREATE INDEX idx_qa_cache_embedding ON qa_cache
    USING hnsw (question_embedding vector_cosine_ops);
