-- F11 第 4 步：评测集 + 同题对照
-- 数据集创建后不可改题：改名/加题会产生 version+1，保证历史 run 能复现。
CREATE TABLE eval_dataset (
    id                BIGSERIAL PRIMARY KEY,
    user_id           BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    knowledge_base_id BIGINT NOT NULL REFERENCES knowledge_base(id) ON DELETE CASCADE,
    name              VARCHAR(100) NOT NULL,
    version           INTEGER NOT NULL DEFAULT 1,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_eval_dataset_version UNIQUE (user_id, knowledge_base_id, name, version)
);

CREATE TABLE eval_case (
    id               BIGSERIAL PRIMARY KEY,
    dataset_id       BIGINT NOT NULL REFERENCES eval_dataset(id) ON DELETE CASCADE,
    seq              INTEGER NOT NULL,
    question         TEXT NOT NULL,
    reference_answer TEXT NOT NULL,
    chapter          VARCHAR(100),
    enabled          BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT uk_eval_case_seq UNIQUE (dataset_id, seq)
);

CREATE TABLE eval_run (
    id            BIGSERIAL PRIMARY KEY,
    dataset_id    BIGINT NOT NULL REFERENCES eval_dataset(id) ON DELETE CASCADE,
    user_id       BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    status        VARCHAR(20) NOT NULL,
    profile_count INTEGER NOT NULL DEFAULT 0,
    case_count    INTEGER NOT NULL DEFAULT 0,
    started_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    finished_at   TIMESTAMPTZ,
    error_message TEXT
);

CREATE INDEX idx_eval_run_user ON eval_run(user_id, started_at DESC);
-- 同一用户同时只允许一个 RUNNING；409 由数据库兜底，避免连点两次重复烧钱
CREATE UNIQUE INDEX uk_eval_run_running ON eval_run(user_id) WHERE status = 'RUNNING';

-- 一次 run 选了哪些档案；档案后来被删也能显示当时的名称与模型
CREATE TABLE eval_run_profile (
    id           BIGSERIAL PRIMARY KEY,
    run_id       BIGINT NOT NULL REFERENCES eval_run(id) ON DELETE CASCADE,
    profile_id   BIGINT REFERENCES llm_model_profile(id) ON DELETE SET NULL,
    profile_name VARCHAR(50)  NOT NULL,
    model        VARCHAR(100) NOT NULL
);

CREATE TABLE eval_result (
    id                 BIGSERIAL PRIMARY KEY,
    run_id             BIGINT NOT NULL REFERENCES eval_run(id) ON DELETE CASCADE,
    case_id            BIGINT NOT NULL REFERENCES eval_case(id) ON DELETE CASCADE,
    profile_id         BIGINT REFERENCES llm_model_profile(id) ON DELETE SET NULL,
    profile_name       VARCHAR(50)  NOT NULL,
    model              VARCHAR(100) NOT NULL,
    answer             TEXT,
    grounded           BOOLEAN NOT NULL DEFAULT FALSE,
    citations          JSONB NOT NULL DEFAULT '[]',
    retrieved_chunk_ids JSONB NOT NULL DEFAULT '[]',
    context_hash       CHAR(64),
    input_tokens       INTEGER NOT NULL DEFAULT 0,
    output_tokens      INTEGER NOT NULL DEFAULT 0,
    cost               NUMERIC(12,6),
    latency_ms         INTEGER NOT NULL DEFAULT 0,
    success            BOOLEAN NOT NULL DEFAULT FALSE,
    error_message      TEXT,
    manual_score       INTEGER,
    manual_note        VARCHAR(500)
);

CREATE INDEX idx_eval_result_run ON eval_result(run_id, case_id);
