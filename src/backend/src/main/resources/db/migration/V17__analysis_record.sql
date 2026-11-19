-- F13 外部问答分析：一次粘贴 = 一条分析流水 + 多条逐条判定。
-- 边界：
--   1) 不复用 quiz_record：它绑定 question_id NOT NULL，且只能表达单一 is_correct（DECISIONS D18）；
--   2) knowledge_base_id 用 SET NULL，删库不删分析记录（沿用 D7 口径）；
--   3) 状态 PREVIEW / CONFIRMED：预览不写薄弱点，用户确认后才写（DECISIONS D17）；
--   4) items / citations 存 JSONB 快照，删文档后仍可展示当时的对照。
CREATE TABLE analysis_record (
    id                  BIGSERIAL PRIMARY KEY,
    user_id             BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    knowledge_base_id   BIGINT REFERENCES knowledge_base(id) ON DELETE SET NULL,
    question_text       TEXT NOT NULL,
    external_answer     TEXT NOT NULL,
    user_answer         TEXT,
    note                TEXT,
    verdict             VARCHAR(20) NOT NULL,
    summary             TEXT NOT NULL,
    items               JSONB NOT NULL,
    citations           JSONB NOT NULL,
    user_answer_comment TEXT,
    prompt_version      VARCHAR(20) NOT NULL,
    profile_id          BIGINT REFERENCES llm_model_profile(id) ON DELETE SET NULL,
    model               VARCHAR(100),
    status              VARCHAR(20) NOT NULL DEFAULT 'PREVIEW',
    confirmed_at        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_analysis_record_user_created ON analysis_record(user_id, created_at DESC);
CREATE INDEX idx_analysis_record_user_kb ON analysis_record(user_id, knowledge_base_id, created_at DESC);
