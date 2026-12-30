-- 2026-12-28 学习闭环收口：统一学习记录 / 章节薄弱点识别 / 针对性复习任务
-- 边界：
--   1) 「统一学习记录」不新建流水表，直接 UNION quiz_record / analysis_record / chat_message（读模型），
--      避免三条写路径双写不一致；删题、删会话、删分析历史后记录自然消失；
--   2) review_task 只存任务本身：PRACTICE = 针对薄弱考点标签做 N 道题（答题写路径自动推进），
--      REVIEW = 该标签暂无题目可练时的回看任务（用户手动标记完成）；
--   3) 任务进度与完成反馈在同一事务里落库：完成时写掌握度前后快照与正确率，供下一轮迭代对比；
--   4) knowledge_base_id 用 SET NULL：删库保留任务历史（沿用 D7 口径），但不再参与新一轮生成；
--   5) 所有新表不影响既有数据，旧数据零回填。

CREATE TABLE review_task (
    id                    BIGSERIAL PRIMARY KEY,
    user_id               BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    knowledge_base_id     BIGINT REFERENCES knowledge_base(id) ON DELETE SET NULL,
    task_type             VARCHAR(20) NOT NULL DEFAULT 'PRACTICE',
    subject               VARCHAR(50),
    chapter               VARCHAR(300),
    tag                   VARCHAR(100) NOT NULL,
    chapter_path          VARCHAR(300),
    title                 VARCHAR(300) NOT NULL,
    reason                VARCHAR(500) NOT NULL,
    target_count          INTEGER NOT NULL DEFAULT 3,
    completed_count       INTEGER NOT NULL DEFAULT 0,
    correct_count         INTEGER NOT NULL DEFAULT 0,
    answered_question_ids BIGINT[] NOT NULL DEFAULT '{}',
    status                VARCHAR(20) NOT NULL DEFAULT 'OPEN',
    mastery_before        SMALLINT,
    mastery_after         SMALLINT,
    feedback              VARCHAR(500),
    created_at            TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at          TIMESTAMPTZ,
    CONSTRAINT ck_review_task_type CHECK (task_type IN ('PRACTICE', 'REVIEW')),
    CONSTRAINT ck_review_task_status CHECK (status IN ('OPEN', 'DONE')),
    CONSTRAINT ck_review_task_target CHECK (target_count BETWEEN 1 AND 20),
    CONSTRAINT ck_review_task_progress CHECK (completed_count >= 0 AND correct_count >= 0)
);

-- 同一用户同一知识库同一薄弱标签同时只允许一个进行中的任务：重复点「生成」不会堆任务
CREATE UNIQUE INDEX uk_review_task_open
    ON review_task(user_id, knowledge_base_id, tag)
    WHERE status = 'OPEN' AND knowledge_base_id IS NOT NULL;

CREATE INDEX idx_review_task_user_status ON review_task(user_id, status, created_at DESC);
CREATE INDEX idx_review_task_user_kb ON review_task(user_id, knowledge_base_id, status);
