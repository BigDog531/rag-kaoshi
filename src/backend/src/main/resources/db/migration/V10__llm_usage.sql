-- F11 第 1 步：token 记账。
-- 每次真实调用大模型（同步/流式/调试，后续评测）落一条流水；
-- cached=true 表示命中问答缓存，token 与费用必须为 0。
CREATE TABLE llm_usage (
    id                BIGSERIAL PRIMARY KEY,
    user_id           BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    knowledge_base_id BIGINT REFERENCES knowledge_base(id) ON DELETE SET NULL,
    session_id        BIGINT REFERENCES chat_session(id) ON DELETE SET NULL,
    call_type         VARCHAR(30)  NOT NULL,
    provider          VARCHAR(50)  NOT NULL,
    model             VARCHAR(100) NOT NULL,
    input_tokens      INTEGER      NOT NULL DEFAULT 0,
    output_tokens     INTEGER      NOT NULL DEFAULT 0,
    estimated         BOOLEAN      NOT NULL DEFAULT FALSE,
    cached            BOOLEAN      NOT NULL DEFAULT FALSE,
    success           BOOLEAN      NOT NULL DEFAULT TRUE,
    latency_ms        INTEGER      NOT NULL DEFAULT 0,
    cost              NUMERIC(12, 6),
    error_message     VARCHAR(500),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_llm_usage_user_time ON llm_usage (user_id, created_at DESC);
CREATE INDEX idx_llm_usage_kb_time ON llm_usage (knowledge_base_id, created_at DESC);
CREATE INDEX idx_llm_usage_model ON llm_usage (model);
