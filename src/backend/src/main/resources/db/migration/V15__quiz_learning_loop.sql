-- F12 学习闭环：题目 / 答题流水 / 薄弱点 / 出题任务
-- 边界：
--   1) quiz_question 带 user_id 快照：删除知识库后仍能保留题目并做归属校验（DECISIONS D3）；
--   2) knowledge_base_id / source_document_id / source_chunk_id 一律 SET NULL，删库/删文档不删学习记录（D7）；
--   3) 选项与答案存结构化字段，不写死 choice_a~d，为 FILL/ESSAY 预留（BACKLOG Sprint 8）。
CREATE TABLE quiz_question (
    id                 BIGSERIAL PRIMARY KEY,
    user_id            BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    knowledge_base_id  BIGINT REFERENCES knowledge_base(id) ON DELETE SET NULL,
    source_document_id BIGINT REFERENCES document(id) ON DELETE SET NULL,
    source_chunk_id    BIGINT REFERENCES chunk(id) ON DELETE SET NULL,
    source_file_name   VARCHAR(255),
    source_excerpt     TEXT NOT NULL,
    source_quote       TEXT NOT NULL,
    question_type      VARCHAR(20) NOT NULL DEFAULT 'CHOICE',
    stem               TEXT NOT NULL,
    stem_hash          CHAR(64) NOT NULL,
    options            JSONB NOT NULL,
    correct_option     VARCHAR(8),
    answer_text        TEXT,
    explanation        TEXT NOT NULL,
    tag                VARCHAR(100) NOT NULL,
    chapter_path       VARCHAR(300),
    prompt_version     VARCHAR(20) NOT NULL,
    profile_id         BIGINT REFERENCES llm_model_profile(id) ON DELETE SET NULL,
    model              VARCHAR(100),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_quiz_question_user_kb_tag ON quiz_question(user_id, knowledge_base_id, tag);
CREATE INDEX idx_quiz_question_user_created ON quiz_question(user_id, created_at DESC);
-- 同库内题干去重；知识库已删除（kb_id 为空）的题不参与唯一约束，避免 NULL 冲突
CREATE UNIQUE INDEX uk_quiz_question_stem
    ON quiz_question(user_id, knowledge_base_id, stem_hash)
    WHERE knowledge_base_id IS NOT NULL;

CREATE TABLE quiz_record (
    id                BIGSERIAL PRIMARY KEY,
    user_id           BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    question_id       BIGINT NOT NULL REFERENCES quiz_question(id) ON DELETE CASCADE,
    knowledge_base_id BIGINT REFERENCES knowledge_base(id) ON DELETE SET NULL,
    selected_option   VARCHAR(8),
    answer_text       TEXT,
    is_correct        BOOLEAN NOT NULL,
    grade_source      VARCHAR(20) NOT NULL DEFAULT 'AUTO',
    source            VARCHAR(20) NOT NULL DEFAULT 'PRACTICE',
    answered_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_quiz_record_user_time ON quiz_record(user_id, answered_at DESC);
CREATE INDEX idx_quiz_record_question ON quiz_record(question_id, answered_at DESC);

-- 薄弱点按“标签”聚合；章节路径保留用于章节统计（BACKLOG Sprint 8 双粒度）
CREATE TABLE weak_point (
    id                BIGSERIAL PRIMARY KEY,
    user_id           BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    knowledge_base_id BIGINT REFERENCES knowledge_base(id) ON DELETE SET NULL,
    tag               VARCHAR(100) NOT NULL,
    chapter_path      VARCHAR(300),
    mastery           SMALLINT NOT NULL DEFAULT 0,
    correct_count     INTEGER NOT NULL DEFAULT 0,
    wrong_count       INTEGER NOT NULL DEFAULT 0,
    last_answered_at  TIMESTAMPTZ,
    next_review_at    TIMESTAMPTZ,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_weak_point_tag
        UNIQUE NULLS NOT DISTINCT (user_id, knowledge_base_id, tag),
    CONSTRAINT ck_weak_point_mastery CHECK (mastery BETWEEN 0 AND 5)
);
CREATE INDEX idx_weak_point_due
    ON weak_point(user_id, knowledge_base_id, next_review_at)
    WHERE mastery < 5;

-- 异步出题任务：前端轮询进度；一个用户同时只允许一个 RUNNING，数据库兜底防连点烧钱
CREATE TABLE quiz_generation_job (
    id                BIGSERIAL PRIMARY KEY,
    user_id           BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    knowledge_base_id BIGINT NOT NULL REFERENCES knowledge_base(id) ON DELETE CASCADE,
    status            VARCHAR(20) NOT NULL,
    requested_count   INTEGER NOT NULL,
    generated_count   INTEGER NOT NULL DEFAULT 0,
    failed_count      INTEGER NOT NULL DEFAULT 0,
    error_message     VARCHAR(1000),
    started_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    finished_at       TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_quiz_job_running ON quiz_generation_job(user_id) WHERE status = 'RUNNING';
CREATE INDEX idx_quiz_job_user ON quiz_generation_job(user_id, started_at DESC);
