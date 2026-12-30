-- 2026-12-28 改动建议第一轮：刷题闭环 / 外部分析历史 / 考点单条维护
-- 边界：
--   1) 刷题按科目、章节筛选：从已有 chapter_path / source_file_name 推导并落列，不改变出题与引用快照语义；
--   2) quiz_record.duration_ms 记录答题用时，仅作学习统计，不参与判分与复习调度；
--   3) analysis_record.confirmed_items 保存「本次分析确认写入了哪些薄弱点」的快照，
--      与 weak_point 的当前掌握度分开：删除分析历史不删除已写入的薄弱点，反之亦然；
--   4) 所有新列可空或带默认值，旧数据回填不阻塞迁移。

-- ---------- 1. 刷题：科目 / 章节维度 ----------
ALTER TABLE quiz_question ADD COLUMN subject VARCHAR(50);
ALTER TABLE quiz_question ADD COLUMN chapter VARCHAR(300);

UPDATE quiz_question
SET subject = CASE
    WHEN COALESCE(chapter_path, '') LIKE '%数据结构%' OR COALESCE(source_file_name, '') LIKE '%数据结构%'
        THEN '数据结构'
    WHEN COALESCE(chapter_path, '') LIKE '%计算机组成原理%' OR COALESCE(chapter_path, '') LIKE '%组成原理%'
      OR COALESCE(source_file_name, '') LIKE '%计算机组成原理%' OR COALESCE(source_file_name, '') LIKE '%组成原理%'
        THEN '计算机组成原理'
    WHEN COALESCE(chapter_path, '') LIKE '%操作系统%' OR COALESCE(source_file_name, '') LIKE '%操作系统%'
        THEN '操作系统'
    WHEN COALESCE(chapter_path, '') LIKE '%计算机网络%' OR COALESCE(chapter_path, '') LIKE '%计网%'
      OR COALESCE(source_file_name, '') LIKE '%计算机网络%' OR COALESCE(source_file_name, '') LIKE '%计网%'
        THEN '计算机网络'
    ELSE '其他'
END
WHERE subject IS NULL;

-- 章节取章节路径第一段，去掉「408 学科 · 」前缀与尾部括号说明，与后端 QuizSubjectSupport 保持一致
UPDATE quiz_question
SET chapter = COALESCE(
    NULLIF(
        regexp_replace(
            regexp_replace(
                split_part(COALESCE(chapter_path, ''), ' > ', 1),
                '^408[[:space:]]+[^·]+·[[:space:]]*', ''),
            '[（(].*$', ''),
        ''),
    NULLIF(regexp_replace(COALESCE(source_file_name, ''), '\.[^.]+$', ''), ''),
    '未分类'
)
WHERE chapter IS NULL;

CREATE INDEX idx_quiz_question_user_kb_subject ON quiz_question(user_id, knowledge_base_id, subject);
CREATE INDEX idx_quiz_question_user_kb_chapter ON quiz_question(user_id, knowledge_base_id, chapter);

-- ---------- 2. 刷题：答题用时 ----------
ALTER TABLE quiz_record ADD COLUMN duration_ms INTEGER;
CREATE INDEX idx_quiz_record_question_latest
    ON quiz_record(user_id, question_id, answered_at DESC, id DESC);

-- ---------- 3. 外部分析：已确认薄弱点快照 ----------
ALTER TABLE analysis_record
    ADD COLUMN confirmed_items JSONB NOT NULL DEFAULT '[]'::jsonb;

-- ---------- 4. 会话列表：最近更新时间与消息搜索 ----------
CREATE INDEX idx_chat_message_session_created ON chat_message(session_id, created_at DESC);
