package com.kaoyan.ragqa.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 学习闭环收口的数据访问：
 * 1) 统一学习记录 = quiz_record / analysis_record / chat_message(USER) 的只读 UNION，不建第二份流水；
 * 2) 章节薄弱点识别所需的原始聚合：题目标签→章节、章节作答正确率、考点重点数量；
 * 3) 针对性复习任务 review_task 的读写与进度推进。
 *
 * 所有查询都带 user_id；越权返回空，由上层统一转 404。
 */
@Repository
public class LearningRepository {

    public record RecordRow(
            String type, Long refId, Long knowledgeBaseId, String knowledgeBaseName,
            String title, String subject, String chapter, String tag,
            Boolean correct, String verdict, Instant occurredAt) {
    }

    public record RecordCounts(int quiz, int analysis, int chat) {
        public int total() {
            return quiz + analysis + chat;
        }
    }

    public record TagChapterRow(Long knowledgeBaseId, String tag, String subject, String chapter) {
    }

    public record ChapterAccuracyRow(
            Long knowledgeBaseId, String knowledgeBaseName, String subject, String chapter,
            int answered, int correct) {
    }

    public record ExamPointChapterRow(Long knowledgeBaseId, String chapterPath, int keyCount) {
    }

    public record TaskRow(
            Long id, Long userId, Long knowledgeBaseId, String knowledgeBaseName,
            String taskType, String subject, String chapter, String tag, String chapterPath,
            String title, String reason, int targetCount, int completedCount, int correctCount,
            List<Long> answeredQuestionIds, String status, Integer masteryBefore,
            Integer masteryAfter, String feedback, Instant createdAt, Instant updatedAt,
            Instant completedAt) {
    }

    public record NewTask(
            Long userId, Long knowledgeBaseId, String taskType, String subject, String chapter,
            String tag, String chapterPath, String title, String reason,
            int targetCount, Integer masteryBefore) {
    }

    public record QuizWindowStats(int answers, int correct) {
    }

    public record RecentActivity(int chatQuestions, int analysisRecords) {
    }

    private static final String RECORD_UNION = """
            SELECT t.* FROM (
                SELECT 'QUIZ' AS type, r.id AS ref_id, q.knowledge_base_id AS kb_id,
                       kb.name AS kb_name, q.stem AS title,
                       COALESCE(q.subject, '其他') AS subject, COALESCE(q.chapter, '未分类') AS chapter,
                       q.tag AS tag, r.is_correct AS correct, CAST(NULL AS VARCHAR) AS verdict,
                       r.answered_at AS occurred_at
                FROM quiz_record r
                JOIN quiz_question q ON q.id = r.question_id
                LEFT JOIN knowledge_base kb ON kb.id = q.knowledge_base_id
                WHERE r.user_id = ?
                UNION ALL
                SELECT 'ANALYSIS', a.id, a.knowledge_base_id, kb.name, a.question_text,
                       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
                       CAST(NULL AS BOOLEAN), a.verdict, a.created_at
                FROM analysis_record a
                LEFT JOIN knowledge_base kb ON kb.id = a.knowledge_base_id
                WHERE a.user_id = ?
                UNION ALL
                SELECT 'CHAT', m.id, s.knowledge_base_id, kb.name, m.content,
                       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
                       CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR), m.created_at
                FROM chat_message m
                JOIN chat_session s ON s.id = m.session_id
                LEFT JOIN knowledge_base kb ON kb.id = s.knowledge_base_id
                WHERE s.user_id = ? AND m.role = 'USER' AND m.error = FALSE
            ) t
            """;

    private static final RowMapper<RecordRow> RECORD_MAPPER = (rs, rowNum) -> new RecordRow(
            rs.getString("type"),
            rs.getLong("ref_id"),
            rs.getObject("kb_id", Long.class),
            rs.getString("kb_name"),
            rs.getString("title"),
            rs.getString("subject"),
            rs.getString("chapter"),
            rs.getString("tag"),
            rs.getObject("correct", Boolean.class),
            rs.getString("verdict"),
            toInstant(rs.getTimestamp("occurred_at")));

    private static final String TASK_SELECT = """
            SELECT t.id, t.user_id, t.knowledge_base_id, kb.name AS kb_name, t.task_type,
                   t.subject, t.chapter, t.tag, t.chapter_path, t.title, t.reason,
                   t.target_count, t.completed_count, t.correct_count, t.answered_question_ids,
                   t.status, t.mastery_before, t.mastery_after, t.feedback,
                   t.created_at, t.updated_at, t.completed_at
            FROM review_task t
            LEFT JOIN knowledge_base kb ON kb.id = t.knowledge_base_id
            """;

    private static final RowMapper<TaskRow> TASK_MAPPER = (rs, rowNum) -> new TaskRow(
            rs.getLong("id"),
            rs.getLong("user_id"),
            rs.getObject("knowledge_base_id", Long.class),
            rs.getString("kb_name"),
            rs.getString("task_type"),
            rs.getString("subject"),
            rs.getString("chapter"),
            rs.getString("tag"),
            rs.getString("chapter_path"),
            rs.getString("title"),
            rs.getString("reason"),
            rs.getInt("target_count"),
            rs.getInt("completed_count"),
            rs.getInt("correct_count"),
            toLongList(rs.getArray("answered_question_ids")),
            rs.getString("status"),
            rs.getObject("mastery_before", Integer.class),
            rs.getObject("mastery_after", Integer.class),
            rs.getString("feedback"),
            toInstant(rs.getTimestamp("created_at")),
            toInstant(rs.getTimestamp("updated_at")),
            toInstant(rs.getTimestamp("completed_at")));

    private final JdbcTemplate jdbcTemplate;

    public LearningRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // ---------- 统一学习记录（读模型） ----------

    public RecordCounts countRecords(Long userId, Long knowledgeBaseId) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT ");
        sql.append("(SELECT COUNT(*) FROM quiz_record r JOIN quiz_question q ON q.id = r.question_id ")
                .append("WHERE r.user_id = ?");
        args.add(userId);
        if (knowledgeBaseId != null) {
            sql.append(" AND q.knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        sql.append(") AS quiz_count, ");
        sql.append("(SELECT COUNT(*) FROM analysis_record a WHERE a.user_id = ?");
        args.add(userId);
        if (knowledgeBaseId != null) {
            sql.append(" AND a.knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        sql.append(") AS analysis_count, ");
        sql.append("(SELECT COUNT(*) FROM chat_message m JOIN chat_session s ON s.id = m.session_id ")
                .append("WHERE s.user_id = ? AND m.role = 'USER' AND m.error = FALSE");
        args.add(userId);
        if (knowledgeBaseId != null) {
            sql.append(" AND s.knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        sql.append(") AS chat_count");
        return jdbcTemplate.queryForObject(sql.toString(),
                (rs, rowNum) -> new RecordCounts(
                        rs.getInt("quiz_count"), rs.getInt("analysis_count"), rs.getInt("chat_count")),
                args.toArray());
    }

    public List<RecordRow> listRecords(Long userId, Long knowledgeBaseId, String type,
                                       int limit, int offset) {
        List<Object> args = new ArrayList<>(List.of(userId, userId, userId));
        StringBuilder sql = new StringBuilder(RECORD_UNION).append(" WHERE 1 = 1");
        if (knowledgeBaseId != null) {
            sql.append(" AND t.kb_id = ?");
            args.add(knowledgeBaseId);
        }
        if (type != null) {
            sql.append(" AND t.type = ?");
            args.add(type);
        }
        sql.append(" ORDER BY t.occurred_at DESC, t.ref_id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbcTemplate.query(sql.toString(), RECORD_MAPPER, args.toArray());
    }

    // ---------- 章节薄弱点识别原始数据 ----------

    /** 题目里出现过的「标签 → 科目/章节」，用于把薄弱点归到与刷题筛选一致的章节上。 */
    public List<TagChapterRow> listTagChapters(Long userId, Long knowledgeBaseId) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        StringBuilder sql = new StringBuilder("""
                SELECT DISTINCT knowledge_base_id AS kb_id, tag,
                       COALESCE(subject, '其他') AS subject, COALESCE(chapter, '未分类') AS chapter
                FROM quiz_question
                WHERE user_id = ?
                """);
        if (knowledgeBaseId != null) {
            sql.append(" AND knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        sql.append(" ORDER BY 1, 2, 4");
        return jdbcTemplate.query(sql.toString(),
                (rs, rowNum) -> new TagChapterRow(
                        rs.getObject("kb_id", Long.class),
                        rs.getString("tag"),
                        rs.getString("subject"),
                        rs.getString("chapter")),
                args.toArray());
    }

    /** 每个「库 + 科目 + 章节」的作答正确率（含已归档库的 kb_id 为空分组）。 */
    public List<ChapterAccuracyRow> listChapterAccuracy(Long userId, Long knowledgeBaseId) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        StringBuilder sql = new StringBuilder("""
                SELECT q.knowledge_base_id AS kb_id, kb.name AS kb_name,
                       COALESCE(q.subject, '其他') AS subject,
                       COALESCE(q.chapter, '未分类') AS chapter,
                       COUNT(*) AS answered,
                       COALESCE(SUM(CASE WHEN r.is_correct THEN 1 ELSE 0 END), 0) AS correct
                FROM quiz_record r
                JOIN quiz_question q ON q.id = r.question_id
                LEFT JOIN knowledge_base kb ON kb.id = q.knowledge_base_id
                WHERE r.user_id = ?
                """);
        if (knowledgeBaseId != null) {
            sql.append(" AND q.knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        sql.append(" GROUP BY 1, 2, 3, 4");
        return jdbcTemplate.query(sql.toString(),
                (rs, rowNum) -> new ChapterAccuracyRow(
                        rs.getObject("kb_id", Long.class),
                        rs.getString("kb_name"),
                        rs.getString("subject"),
                        rs.getString("chapter"),
                        rs.getInt("answered"),
                        rs.getInt("correct")),
                args.toArray());
    }

    /** 各章节重点/掌握级考点数量（考点管理接入薄弱点识别）。 */
    public List<ExamPointChapterRow> listExamPointChapterCounts(Long userId, Long knowledgeBaseId) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        StringBuilder sql = new StringBuilder("""
                SELECT knowledge_base_id AS kb_id, chapter_path, COUNT(*) AS key_count
                FROM exam_point
                WHERE user_id = ? AND importance IN ('KEY', 'MASTER')
                """);
        if (knowledgeBaseId != null) {
            sql.append(" AND knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        sql.append(" GROUP BY 1, 2");
        return jdbcTemplate.query(sql.toString(),
                (rs, rowNum) -> new ExamPointChapterRow(
                        rs.getObject("kb_id", Long.class),
                        rs.getString("chapter_path"),
                        rs.getInt("key_count")),
                args.toArray());
    }

    // ---------- 复习任务 ----------

    /** 幂等插入：同一 (user, kb, tag) 已有进行中任务时返回空（ON CONFLICT DO NOTHING）。 */
    public Optional<Long> insertTaskIfAbsent(NewTask task) {
        List<Long> ids = jdbcTemplate.query("""
                        INSERT INTO review_task(
                            user_id, knowledge_base_id, task_type, subject, chapter, tag, chapter_path,
                            title, reason, target_count, mastery_before)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (user_id, knowledge_base_id, tag)
                            WHERE status = 'OPEN' AND knowledge_base_id IS NOT NULL
                        DO NOTHING
                        RETURNING id
                        """,
                (rs, rowNum) -> rs.getLong("id"),
                task.userId(), task.knowledgeBaseId(), task.taskType(), task.subject(),
                task.chapter(), task.tag(), task.chapterPath(), task.title(), task.reason(),
                task.targetCount(), task.masteryBefore());
        return ids.stream().findFirst();
    }

    public List<String> listOpenTaskTags(Long userId, Long knowledgeBaseId) {
        return jdbcTemplate.query("""
                SELECT tag FROM review_task
                WHERE user_id = ? AND knowledge_base_id = ? AND status = 'OPEN'
                """, (rs, rowNum) -> rs.getString("tag"), userId, knowledgeBaseId);
    }

    public Optional<TaskRow> findOpenTaskForUpdate(Long userId, Long knowledgeBaseId, String tag) {
        return jdbcTemplate.query(TASK_SELECT + """
                        WHERE t.user_id = ? AND t.knowledge_base_id IS NOT DISTINCT FROM ?
                          AND t.tag = ? AND t.status = 'OPEN'
                        FOR UPDATE OF t
                        """,
                TASK_MAPPER, userId, knowledgeBaseId, tag).stream().findFirst();
    }

    public Optional<TaskRow> findTaskForUser(Long taskId, Long userId) {
        return jdbcTemplate.query(TASK_SELECT + " WHERE t.id = ? AND t.user_id = ?",
                TASK_MAPPER, taskId, userId).stream().findFirst();
    }

    public Optional<TaskRow> findTaskForUserForUpdate(Long taskId, Long userId) {
        return jdbcTemplate.query(TASK_SELECT + " WHERE t.id = ? AND t.user_id = ? FOR UPDATE OF t",
                TASK_MAPPER, taskId, userId).stream().findFirst();
    }

    public List<TaskRow> listTasks(Long userId, Long knowledgeBaseId, String status, int limit) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        StringBuilder sql = new StringBuilder(TASK_SELECT).append(" WHERE t.user_id = ?");
        if (knowledgeBaseId != null) {
            sql.append(" AND t.knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        if (status != null) {
            sql.append(" AND t.status = ?");
            args.add(status);
        }
        sql.append("""
                 ORDER BY CASE t.status WHEN 'OPEN' THEN 0 ELSE 1 END,
                          COALESCE(t.completed_at, t.created_at) DESC, t.id DESC
                LIMIT ?
                """);
        args.add(limit);
        return jdbcTemplate.query(sql.toString(), TASK_MAPPER, args.toArray());
    }

    public int countTasks(Long userId, Long knowledgeBaseId, String status) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM review_task WHERE user_id = ? AND status = ?");
        args.add(status);
        if (knowledgeBaseId != null) {
            sql.append(" AND knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class, args.toArray());
        return count == null ? 0 : count;
    }

    public int countDoneTasksSince(Long userId, Long knowledgeBaseId, Instant since) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.add(Timestamp.from(since));
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) FROM review_task
                WHERE user_id = ? AND status = 'DONE' AND completed_at >= ?
                """);
        if (knowledgeBaseId != null) {
            sql.append(" AND knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class, args.toArray());
        return count == null ? 0 : count;
    }

    public Optional<TaskRow> findLatestDoneTask(Long userId, Long knowledgeBaseId) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        StringBuilder sql = new StringBuilder(TASK_SELECT)
                .append(" WHERE t.user_id = ? AND t.status = 'DONE'");
        if (knowledgeBaseId != null) {
            sql.append(" AND t.knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        sql.append(" ORDER BY t.completed_at DESC NULLS LAST, t.id DESC LIMIT 1");
        return jdbcTemplate.query(sql.toString(), TASK_MAPPER, args.toArray()).stream().findFirst();
    }

    public void updateTaskProgress(Long taskId, List<Long> answeredQuestionIds,
                                   int completedCount, int correctCount) {
        jdbcTemplate.update("""
                UPDATE review_task
                SET answered_question_ids = CAST(? AS bigint[]), completed_count = ?, correct_count = ?,
                    updated_at = NOW()
                WHERE id = ?
                """,
                arrayLiteral(answeredQuestionIds), completedCount, correctCount, taskId);
    }

    public void finishTask(Long taskId, List<Long> answeredQuestionIds, int completedCount,
                           int correctCount, Integer masteryAfter, String feedback) {
        jdbcTemplate.update("""
                UPDATE review_task
                SET answered_question_ids = CAST(? AS bigint[]), completed_count = ?, correct_count = ?,
                    status = 'DONE', mastery_after = ?, feedback = ?, completed_at = NOW(), updated_at = NOW()
                WHERE id = ?
                """,
                arrayLiteral(answeredQuestionIds), completedCount, correctCount,
                masteryAfter, feedback, taskId);
    }

    // ---------- 闭环反馈统计 ----------

    public QuizWindowStats quizStatsBetween(Long userId, Long knowledgeBaseId, Instant from, Instant to) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.add(Timestamp.from(from));
        args.add(Timestamp.from(to));
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS answers,
                       COALESCE(SUM(CASE WHEN r.is_correct THEN 1 ELSE 0 END), 0) AS correct
                FROM quiz_record r
                JOIN quiz_question q ON q.id = r.question_id
                WHERE r.user_id = ? AND r.answered_at >= ? AND r.answered_at < ?
                """);
        if (knowledgeBaseId != null) {
            sql.append(" AND q.knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        return jdbcTemplate.queryForObject(sql.toString(),
                (rs, rowNum) -> new QuizWindowStats(rs.getInt("answers"), rs.getInt("correct")),
                args.toArray());
    }

    public RecentActivity recentActivitySince(Long userId, Long knowledgeBaseId, Instant since) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT ");
        sql.append("(SELECT COUNT(*) FROM chat_message m JOIN chat_session s ON s.id = m.session_id ")
                .append("WHERE s.user_id = ? AND m.role = 'USER' AND m.error = FALSE AND m.created_at >= ?");
        args.add(userId);
        args.add(Timestamp.from(since));
        if (knowledgeBaseId != null) {
            sql.append(" AND s.knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        sql.append(") AS chat_questions, ");
        sql.append("(SELECT COUNT(*) FROM analysis_record a WHERE a.user_id = ? AND a.created_at >= ?");
        args.add(userId);
        args.add(Timestamp.from(since));
        if (knowledgeBaseId != null) {
            sql.append(" AND a.knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        sql.append(") AS analysis_records");
        return jdbcTemplate.queryForObject(sql.toString(),
                (rs, rowNum) -> new RecentActivity(
                        rs.getInt("chat_questions"), rs.getInt("analysis_records")),
                args.toArray());
    }

    private static String arrayLiteral(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return "{}";
        }
        StringBuilder builder = new StringBuilder("{");
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(ids.get(i));
        }
        return builder.append('}').toString();
    }

    private static List<Long> toLongList(Array array) {
        if (array == null) {
            return List.of();
        }
        try {
            Object raw = array.getArray();
            if (raw instanceof Object[] values) {
                List<Long> ids = new ArrayList<>(values.length);
                for (Object value : values) {
                    if (value instanceof Number number) {
                        ids.add(number.longValue());
                    }
                }
                return List.copyOf(ids);
            }
            return List.of();
        }
        catch (SQLException ex) {
            throw new IllegalStateException("复习任务已答题目解析失败", ex);
        }
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
