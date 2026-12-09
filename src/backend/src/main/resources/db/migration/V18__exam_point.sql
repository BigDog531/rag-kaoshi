-- D45 考点重要度最小版：老师划的重点做成结构化字段，不按正文入库。
-- 边界：
--   1) 考点是「资料元数据」，跟着知识库走：删库即删考点（与 quiz_question 保留学习历史不同）；
--   2) (user_id, knowledge_base_id, chapter_path, point_name) 唯一，CSV 重复导入按 upsert 更新；
--   3) importance 只允许 KEY（重点）/ MASTER（掌握）/ KNOW（了解），出题只主动消费 KEY/MASTER；
--   4) question_types 先存逗号分隔的题型集合，最小版只作为出题 Prompt 提示，不驱动独立判分。
CREATE TABLE exam_point (
    id                BIGSERIAL PRIMARY KEY,
    user_id           BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    knowledge_base_id BIGINT NOT NULL REFERENCES knowledge_base(id) ON DELETE CASCADE,
    chapter_path      VARCHAR(300) NOT NULL,
    point_name        VARCHAR(200) NOT NULL,
    importance        VARCHAR(20) NOT NULL,
    question_types    VARCHAR(60) NOT NULL DEFAULT 'SINGLE_CHOICE',
    source_note       VARCHAR(200),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_exam_point UNIQUE (user_id, knowledge_base_id, chapter_path, point_name),
    CONSTRAINT ck_exam_point_importance CHECK (importance IN ('KNOW', 'MASTER', 'KEY'))
);
CREATE INDEX idx_exam_point_kb_importance
    ON exam_point(user_id, knowledge_base_id, importance);

-- 题目记录来源考点与重要度快照：考点被删后仍能统计「重点考点出了多少题」。
ALTER TABLE quiz_question
    ADD COLUMN exam_point_id BIGINT REFERENCES exam_point(id) ON DELETE SET NULL,
    ADD COLUMN importance VARCHAR(20);
