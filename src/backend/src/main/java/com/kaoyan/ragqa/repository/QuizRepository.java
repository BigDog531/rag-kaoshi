package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.service.quiz.QuizFilter;
import com.kaoyan.ragqa.service.quiz.QuizSubjectSupport;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 学习闭环读写：题目、答题流水、薄弱点、出题任务。
 *
 * 口径：
 *  1) 所有用户数据查询都带 user_id，越权返回空由上层统一转 404；
 *  2) 题目在生成时写入 source_* 快照，文档/知识库删除后仍可展示；
 *  3) 题目去重靠 stem_hash；知识库删除后 kb_id 为空，不参与唯一索引。
 */
@Repository
public class QuizRepository {

    public record QuestionRow(
            Long id, Long userId, Long knowledgeBaseId,
            Long sourceDocumentId, Long sourceChunkId,
            String sourceFileName, String sourceExcerpt, String sourceQuote,
            String questionType, String stem, String stemHash, String optionsJson,
            String correctOption, String answerText, String explanation,
            String tag, String chapterPath, String promptVersion,
            Long profileId, String model, Instant createdAt, String knowledgeBaseName,
            String subject, String chapter) {
    }

    public record NewQuestion(
            Long userId, Long knowledgeBaseId,
            Long sourceDocumentId, Long sourceChunkId,
            String sourceFileName, String sourceExcerpt, String sourceQuote,
            String questionType, String stem, String stemHash, String optionsJson,
            String correctOption, String answerText, String explanation,
            String tag, String chapterPath, String promptVersion,
            Long profileId, String model,
            Long examPointId, String importance) {
    }

    public record SourceChunkRow(
            Long chunkId, Long documentId, Long knowledgeBaseId,
            String fileName, int chunkIndex, String rawText) {
    }

    public record WeakPointRow(
            Long id, Long userId, Long knowledgeBaseId, String tag, String chapterPath,
            int mastery, int correctCount, int wrongCount,
            Instant lastAnsweredAt, Instant nextReviewAt, Instant updatedAt,
            String knowledgeBaseName) {
    }

    public record WeakPointValues(
            Long userId, Long knowledgeBaseId, String tag, String chapterPath,
            int mastery, int correctCount, int wrongCount,
            Instant lastAnsweredAt, Instant nextReviewAt) {
    }

    public record JobRow(
            Long id, Long userId, Long knowledgeBaseId, String status,
            int requestedCount, int generatedCount, int failedCount,
            String errorMessage, Instant startedAt, Instant finishedAt) {
    }

    public record OverviewRow(
            int dueCount, int unmasteredCount, int masteredCount,
            int unansweredCount, int totalQuestions) {
    }

    public record FacetRow(String subject, String chapter, String tag, int questionCount) {
    }

    /** 错题本：题目快照 + 最近一次答错的选择/时间 + 历史答错次数。 */
    public record WrongQuestionRow(
            QuestionRow question, String lastSelectedOption, Instant lastWrongAt, int wrongCount) {
    }

    /** 作答历史单条：题目信息取自 quiz_question，作答信息取自 quiz_record。 */
    public record HistoryRow(
            Long recordId, Long questionId, String selectedOption, boolean correct,
            Instant answeredAt, Integer durationMs,
            String stem, String subject, String chapter, String chapterPath, String tag,
            String correctOption, String explanation, String sourceQuote, String sourceFileName,
            boolean sourceDeleted) {
    }

    public record HistoryStatsRow(int total, int correctCount, double avgDurationMs) {
    }

    private record LatestRecordRow(String selectedOption, boolean correct, Instant answeredAt) {
    }

    private static final String QUESTION_SELECT = """
            SELECT q.id, q.user_id, q.knowledge_base_id, q.source_document_id, q.source_chunk_id,
                   q.source_file_name, q.source_excerpt, q.source_quote, q.question_type,
                   q.stem, q.stem_hash, q.options::text AS options_json, q.correct_option,
                   q.answer_text, q.explanation, q.tag, q.chapter_path, q.prompt_version,
                   q.profile_id, q.model, q.created_at, kb.name AS kb_name,
                   COALESCE(q.subject, '其他') AS subject, COALESCE(q.chapter, '未分类') AS chapter
            FROM quiz_question q
            LEFT JOIN knowledge_base kb ON kb.id = q.knowledge_base_id
            """;

    private static final RowMapper<QuestionRow> QUESTION_MAPPER = (rs, rowNum) -> new QuestionRow(
            rs.getLong("id"),
            rs.getLong("user_id"),
            rs.getObject("knowledge_base_id", Long.class),
            rs.getObject("source_document_id", Long.class),
            rs.getObject("source_chunk_id", Long.class),
            rs.getString("source_file_name"),
            rs.getString("source_excerpt"),
            rs.getString("source_quote"),
            rs.getString("question_type"),
            rs.getString("stem"),
            rs.getString("stem_hash"),
            rs.getString("options_json"),
            rs.getString("correct_option"),
            rs.getString("answer_text"),
            rs.getString("explanation"),
            rs.getString("tag"),
            rs.getString("chapter_path"),
            rs.getString("prompt_version"),
            rs.getObject("profile_id", Long.class),
            rs.getString("model"),
            toInstant(rs.getTimestamp("created_at")),
            rs.getString("kb_name"),
            rs.getString("subject"),
            rs.getString("chapter"));

    private static final String WEAK_POINT_SELECT = """
            SELECT w.id, w.user_id, w.knowledge_base_id, w.tag, w.chapter_path, w.mastery,
                   w.correct_count, w.wrong_count, w.last_answered_at, w.next_review_at,
                   w.updated_at, kb.name AS kb_name
            FROM weak_point w
            LEFT JOIN knowledge_base kb ON kb.id = w.knowledge_base_id
            """;

    private static final RowMapper<WeakPointRow> WEAK_POINT_MAPPER = (rs, rowNum) -> new WeakPointRow(
            rs.getLong("id"),
            rs.getLong("user_id"),
            rs.getObject("knowledge_base_id", Long.class),
            rs.getString("tag"),
            rs.getString("chapter_path"),
            rs.getInt("mastery"),
            rs.getInt("correct_count"),
            rs.getInt("wrong_count"),
            toInstant(rs.getTimestamp("last_answered_at")),
            toInstant(rs.getTimestamp("next_review_at")),
            toInstant(rs.getTimestamp("updated_at")),
            rs.getString("kb_name"));

    private static final String JOB_SELECT = """
            SELECT id, user_id, knowledge_base_id, status, requested_count,
                   generated_count, failed_count, error_message, started_at, finished_at
            FROM quiz_generation_job
            """;

    private static final RowMapper<JobRow> JOB_MAPPER = (rs, rowNum) -> new JobRow(
            rs.getLong("id"),
            rs.getLong("user_id"),
            rs.getLong("knowledge_base_id"),
            rs.getString("status"),
            rs.getInt("requested_count"),
            rs.getInt("generated_count"),
            rs.getInt("failed_count"),
            rs.getString("error_message"),
            toInstant(rs.getTimestamp("started_at")),
            toInstant(rs.getTimestamp("finished_at")));

    private final JdbcTemplate jdbcTemplate;

    public QuizRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // ---------- 题目 ----------

    public Long insertQuestion(NewQuestion q) {
        String subject = QuizSubjectSupport.detectSubject(q.chapterPath(), q.sourceFileName());
        String chapter = QuizSubjectSupport.detectChapter(q.chapterPath(), q.sourceFileName());
        return jdbcTemplate.queryForObject("""
                INSERT INTO quiz_question(
                    user_id, knowledge_base_id, source_document_id, source_chunk_id,
                    source_file_name, source_excerpt, source_quote, question_type,
                    stem, stem_hash, options, correct_option, answer_text,
                    explanation, tag, chapter_path, prompt_version, profile_id, model,
                    exam_point_id, importance, subject, chapter)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class,
                q.userId(), q.knowledgeBaseId(), q.sourceDocumentId(), q.sourceChunkId(),
                q.sourceFileName(), q.sourceExcerpt(), q.sourceQuote(), q.questionType(),
                q.stem(), q.stemHash(), q.optionsJson(), q.correctOption(), q.answerText(),
                q.explanation(), q.tag(), q.chapterPath(), q.promptVersion(), q.profileId(), q.model(),
                q.examPointId(), q.importance(), subject, chapter);
    }

    public Optional<QuestionRow> findQuestion(Long questionId, Long userId) {
        return jdbcTemplate.query(QUESTION_SELECT + " WHERE q.id = ? AND q.user_id = ?",
                QUESTION_MAPPER, questionId, userId).stream().findFirst();
    }

    /**
     * 删除单题：只允许删自己的题；quiz_record 随外键 ON DELETE CASCADE 一并删除。
     * weak_point 是按标签聚合的学习统计，不随单题删除（它也可能由外部分析确认写入）。
     */
    public boolean deleteQuestion(Long questionId, Long userId) {
        int deleted = jdbcTemplate.update(
                "DELETE FROM quiz_question WHERE id = ? AND user_id = ?", questionId, userId);
        return deleted > 0;
    }

    public boolean existsStemHash(Long userId, Long knowledgeBaseId, String stemHash) {
        Boolean exists = jdbcTemplate.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM quiz_question
                    WHERE user_id = ? AND knowledge_base_id IS NOT DISTINCT FROM ? AND stem_hash = ?
                )
                """, Boolean.class, userId, knowledgeBaseId, stemHash);
        return Boolean.TRUE.equals(exists);
    }

    /** 近似去重的比对基线：最近生成的题干，按新到旧。 */
    public List<String> listRecentStems(Long userId, Long knowledgeBaseId, int limit) {
        return jdbcTemplate.query("""
                SELECT stem FROM quiz_question
                WHERE user_id = ? AND knowledge_base_id IS NOT DISTINCT FROM ?
                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """, (rs, rowNum) -> rs.getString("stem"), userId, knowledgeBaseId, limit);
    }

    public Optional<QuestionRow> findLatestQuestionForTag(Long userId, Long knowledgeBaseId, String tag) {
        return jdbcTemplate.query(QUESTION_SELECT + """
                        WHERE q.user_id = ? AND q.knowledge_base_id IS NOT DISTINCT FROM ? AND q.tag = ?
                        ORDER BY q.created_at DESC, q.id DESC
                        LIMIT 1
                        """,
                QUESTION_MAPPER, userId, knowledgeBaseId, tag).stream().findFirst();
    }

    /** 「换一组」用：同一标签优先取不在本次已展示集合里的最新题。 */
    public Optional<QuestionRow> findLatestQuestionForTagExcluding(Long userId, Long knowledgeBaseId,
                                                                   String tag, List<Long> excludeIds) {
        return findLatestQuestionForTagExcluding(
                userId, knowledgeBaseId, tag, excludeIds, QuizFilter.NONE);
    }

    /** 带科目/章节筛选的标签取题：到期复习与新题补足都要落在用户选定的范围内。 */
    public Optional<QuestionRow> findLatestQuestionForTagExcluding(Long userId, Long knowledgeBaseId,
                                                                   String tag, List<Long> excludeIds,
                                                                   QuizFilter filter) {
        StringBuilder sql = new StringBuilder(QUESTION_SELECT + """
                        WHERE q.user_id = ? AND q.knowledge_base_id IS NOT DISTINCT FROM ? AND q.tag = ?
                        """);
        List<Object> args = new ArrayList<>(3 + (excludeIds == null ? 0 : excludeIds.size()));
        args.add(userId);
        args.add(knowledgeBaseId);
        args.add(tag);
        sql.append(questionFilterSql("q", filter, args));
        if (excludeIds != null && !excludeIds.isEmpty()) {
            sql.append(" AND q.id NOT IN (").append(placeholders(excludeIds)).append(")");
            args.addAll(excludeIds);
        }
        sql.append(" ORDER BY q.created_at DESC, q.id DESC LIMIT 1");
        return jdbcTemplate.query(sql.toString(), QUESTION_MAPPER, args.toArray()).stream().findFirst();
    }

    public List<QuestionRow> listUnansweredQuestions(Long userId, Long knowledgeBaseId, int limit) {
        if (knowledgeBaseId == null) {
            return jdbcTemplate.query(QUESTION_SELECT + """
                            WHERE q.user_id = ?
                              AND NOT EXISTS (
                                  SELECT 1 FROM quiz_record r
                                  WHERE r.question_id = q.id AND r.user_id = ?
                              )
                            ORDER BY q.created_at DESC, q.id DESC
                            LIMIT ?
                            """,
                    QUESTION_MAPPER, userId, userId, limit);
        }
        return jdbcTemplate.query(QUESTION_SELECT + """
                        WHERE q.user_id = ? AND q.knowledge_base_id IS NOT DISTINCT FROM ?
                          AND NOT EXISTS (
                              SELECT 1 FROM quiz_record r
                              WHERE r.question_id = q.id AND r.user_id = ?
                          )
                        ORDER BY q.created_at DESC, q.id DESC
                        LIMIT ?
                        """,
                QUESTION_MAPPER, userId, knowledgeBaseId, userId, limit);
    }

    /** 「换一组」用：未作答新题里排除本次已展示的题，避免刷新后原样返回。 */
    public List<QuestionRow> listUnansweredQuestionsExcluding(Long userId, Long knowledgeBaseId,
                                                              int limit, List<Long> excludeIds) {
        return listUnansweredQuestionsExcluding(
                userId, knowledgeBaseId, limit, excludeIds, QuizFilter.NONE);
    }

    /** 带科目/章节筛选的未作答新题；筛选条件与 exclude 同时生效。 */
    public List<QuestionRow> listUnansweredQuestionsExcluding(Long userId, Long knowledgeBaseId,
                                                              int limit, List<Long> excludeIds,
                                                              QuizFilter filter) {
        StringBuilder sql = new StringBuilder(QUESTION_SELECT);
        List<Object> args = new ArrayList<>();
        sql.append(" WHERE q.user_id = ?");
        args.add(userId);
        if (knowledgeBaseId != null) {
            sql.append(" AND q.knowledge_base_id IS NOT DISTINCT FROM ?");
            args.add(knowledgeBaseId);
        }
        sql.append(" AND NOT EXISTS (SELECT 1 FROM quiz_record r WHERE r.question_id = q.id AND r.user_id = ?)");
        args.add(userId);
        sql.append(questionFilterSql("q", filter, args));
        if (excludeIds != null && !excludeIds.isEmpty()) {
            sql.append(" AND q.id NOT IN (").append(placeholders(excludeIds)).append(")");
            args.addAll(excludeIds);
        }
        sql.append(" ORDER BY q.created_at DESC, q.id DESC LIMIT ?");
        args.add(limit);
        return jdbcTemplate.query(sql.toString(), QUESTION_MAPPER, args.toArray());
    }

    private static String placeholders(List<Long> ids) {
        return String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
    }

    private static List<Object> appendLimit(List<Object> args, int limit) {
        args.add(limit);
        return args;
    }

    public int countQuestions(Long userId, Long knowledgeBaseId) {
        if (knowledgeBaseId == null) {
            Integer count = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM quiz_question WHERE user_id = ?
                    """, Integer.class, userId);
            return count == null ? 0 : count;
        }
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM quiz_question
                WHERE user_id = ? AND knowledge_base_id IS NOT DISTINCT FROM ?
                """, Integer.class, userId, knowledgeBaseId);
        return count == null ? 0 : count;
    }

    public int countUnansweredQuestions(Long userId, Long knowledgeBaseId) {
        if (knowledgeBaseId == null) {
            Integer count = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM quiz_question q
                    WHERE q.user_id = ?
                      AND NOT EXISTS (
                          SELECT 1 FROM quiz_record r
                          WHERE r.question_id = q.id AND r.user_id = ?
                      )
                    """, Integer.class, userId, userId);
            return count == null ? 0 : count;
        }
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM quiz_question q
                WHERE q.user_id = ? AND q.knowledge_base_id IS NOT DISTINCT FROM ?
                  AND NOT EXISTS (
                      SELECT 1 FROM quiz_record r
                      WHERE r.question_id = q.id AND r.user_id = ?
                  )
                """, Integer.class, userId, knowledgeBaseId, userId);
        return count == null ? 0 : count;
    }

    /** 某标签在当前范围内可练的单选题数量：复习任务据此决定目标题量（题不够就出回看任务）。 */
    public int countQuestionsByTag(Long userId, Long knowledgeBaseId, String tag) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.add(tag);
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) FROM quiz_question
                WHERE user_id = ? AND tag = ? AND question_type = 'CHOICE'
                """);
        if (knowledgeBaseId != null) {
            sql.append(" AND knowledge_base_id = ?");
            args.add(knowledgeBaseId);
        }
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class, args.toArray());
        return count == null ? 0 : count;
    }

    /**
     * 某标签当前真正能练到的题量：未作答新题 + 到期复习题（到期标签最多补 1 道，口径与 smart 练习取题一致）。
     * 复习任务据此决定目标题量：只算题库总量会出现「目标 3 道，但队列里只剩 2 道」而永远完不成。
     */
    public int countPracticeQuestionsForTag(Long userId, Long knowledgeBaseId, String tag) {
        Integer count = jdbcTemplate.queryForObject("""
                WITH latest AS (
                    SELECT q.id
                    FROM quiz_question q
                    WHERE q.user_id = ? AND q.knowledge_base_id IS NOT DISTINCT FROM ?
                      AND q.tag = ? AND q.question_type = 'CHOICE'
                    ORDER BY q.created_at DESC, q.id DESC
                    LIMIT 1
                )
                SELECT
                    (SELECT COUNT(*) FROM quiz_question q
                      WHERE q.user_id = ? AND q.knowledge_base_id IS NOT DISTINCT FROM ?
                        AND q.tag = ? AND q.question_type = 'CHOICE'
                        AND NOT EXISTS (SELECT 1 FROM quiz_record r
                                         WHERE r.question_id = q.id AND r.user_id = ?))
                    + CASE WHEN EXISTS (
                                SELECT 1 FROM weak_point w
                                 WHERE w.user_id = ? AND w.knowledge_base_id IS NOT DISTINCT FROM ?
                                   AND w.tag = ? AND w.mastery < 5
                                   AND w.next_review_at IS NOT NULL AND w.next_review_at <= NOW())
                              AND EXISTS (
                                SELECT 1 FROM latest l
                                  JOIN quiz_record r ON r.question_id = l.id AND r.user_id = ?)
                           THEN 1 ELSE 0 END
                """, Integer.class,
                userId, knowledgeBaseId, tag,
                userId, knowledgeBaseId, tag, userId,
                userId, knowledgeBaseId, tag, userId);
        return count == null ? 0 : count;
    }

    public List<String> listKnownTags(Long userId, Long knowledgeBaseId, int limit) {
        return jdbcTemplate.query("""
                SELECT tag FROM (
                    SELECT tag, COUNT(*) AS c FROM quiz_question
                    WHERE user_id = ? AND knowledge_base_id IS NOT DISTINCT FROM ?
                    GROUP BY tag
                    UNION ALL
                    SELECT tag, COUNT(*) AS c FROM weak_point
                    WHERE user_id = ? AND knowledge_base_id IS NOT DISTINCT FROM ?
                    GROUP BY tag
                ) t
                GROUP BY tag
                ORDER BY SUM(c) DESC, tag ASC
                LIMIT ?
                """, (rs, rowNum) -> rs.getString("tag"),
                userId, knowledgeBaseId, userId, knowledgeBaseId, limit);
    }

    /** 刷题筛选树：按科目 / 章节 / 标签聚合当前范围内实际有题目的维度与题量。 */
    public List<FacetRow> listFacets(Long userId, Long knowledgeBaseId) {
        if (knowledgeBaseId == null) {
            return jdbcTemplate.query("""
                            SELECT COALESCE(subject, '其他') AS subject,
                                   COALESCE(chapter, '未分类') AS chapter,
                                   tag, COUNT(*) AS question_count
                            FROM quiz_question
                            WHERE user_id = ?
                            GROUP BY 1, 2, tag
                            ORDER BY 1, 2, question_count DESC, tag ASC
                            """,
                    (rs, rowNum) -> new FacetRow(
                            rs.getString("subject"), rs.getString("chapter"),
                            rs.getString("tag"), rs.getInt("question_count")),
                    userId);
        }
        return jdbcTemplate.query("""
                        SELECT COALESCE(subject, '其他') AS subject,
                               COALESCE(chapter, '未分类') AS chapter,
                               tag, COUNT(*) AS question_count
                        FROM quiz_question
                        WHERE user_id = ? AND knowledge_base_id IS NOT DISTINCT FROM ?
                        GROUP BY 1, 2, tag
                        ORDER BY 1, 2, question_count DESC, tag ASC
                        """,
                (rs, rowNum) -> new FacetRow(
                        rs.getString("subject"), rs.getString("chapter"),
                        rs.getString("tag"), rs.getInt("question_count")),
                userId, knowledgeBaseId);
    }

    private static String questionFilterSql(String alias, QuizFilter filter, List<Object> args) {
        if (filter == null || filter.isEmpty()) {
            return "";
        }
        StringBuilder sql = new StringBuilder();
        if (filter.subject() != null) {
            sql.append(" AND COALESCE(").append(alias).append(".subject, '其他') = ?");
            args.add(filter.subject());
        }
        if (filter.chapter() != null) {
            sql.append(" AND COALESCE(").append(alias).append(".chapter, '未分类') = ?");
            args.add(filter.chapter());
        }
        if (filter.tag() != null) {
            sql.append(" AND ").append(alias).append(".tag = ?");
            args.add(filter.tag());
        }
        return sql.toString();
    }

    // ---------- 出题原文 ----------

    public int countIndexedChunks(Long knowledgeBaseId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM chunk c
                JOIN document d ON d.id = c.document_id
                WHERE c.knowledge_base_id = ? AND d.status = 'INDEXED' AND c.embedding IS NOT NULL
                """, Integer.class, knowledgeBaseId);
        return count == null ? 0 : count;
    }

    public List<SourceChunkRow> findChunksByKeyword(Long knowledgeBaseId, String keyword, int limit) {
        return jdbcTemplate.query("""
                        SELECT c.id, c.document_id, c.knowledge_base_id, d.file_name,
                               c.chunk_index, c.raw_text
                        FROM chunk c
                        JOIN document d ON d.id = c.document_id
                        WHERE c.knowledge_base_id = ? AND d.status = 'INDEXED' AND c.embedding IS NOT NULL
                          AND c.raw_text ILIKE ?
                        ORDER BY c.id ASC
                        LIMIT ?
                        """,
                SOURCE_CHUNK_MAPPER, knowledgeBaseId, "%" + keyword + "%", limit);
    }

    /**
     * 随机抽样已入库片段，用于“没有薄弱标签时补新章节”。
     * 只在用户点“生成题目”时执行一次，数据量小、频率低；不用于在线检索热路径。
     */
    public List<SourceChunkRow> sampleIndexedChunks(Long knowledgeBaseId, int limit) {
        return jdbcTemplate.query("""
                        SELECT c.id, c.document_id, c.knowledge_base_id, d.file_name,
                               c.chunk_index, c.raw_text
                        FROM chunk c
                        JOIN document d ON d.id = c.document_id
                        WHERE c.knowledge_base_id = ? AND d.status = 'INDEXED' AND c.embedding IS NOT NULL
                          AND char_length(c.raw_text) BETWEEN 120 AND 2000
                        ORDER BY random()
                        LIMIT ?
                        """,
                SOURCE_CHUNK_MAPPER, knowledgeBaseId, limit);
    }

    private static final RowMapper<SourceChunkRow> SOURCE_CHUNK_MAPPER = (rs, rowNum) -> new SourceChunkRow(
            rs.getLong("id"),
            rs.getLong("document_id"),
            rs.getLong("knowledge_base_id"),
            rs.getString("file_name"),
            rs.getInt("chunk_index"),
            rs.getString("raw_text"));

    // ---------- 答题流水 ----------

    public Long insertRecord(Long userId, Long questionId, Long knowledgeBaseId,
                             String selectedOption, boolean correct, String gradeSource, String source) {
        return insertRecord(userId, questionId, knowledgeBaseId,
                selectedOption, correct, gradeSource, source, null);
    }

    public Long insertRecord(Long userId, Long questionId, Long knowledgeBaseId,
                             String selectedOption, boolean correct, String gradeSource, String source,
                             Integer durationMs) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO quiz_record(
                    user_id, question_id, knowledge_base_id, selected_option,
                    is_correct, grade_source, source, duration_ms)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class,
                userId, questionId, knowledgeBaseId, selectedOption, correct, gradeSource, source,
                durationMs);
    }

    // ---------- 错题本 ----------

    private static final String WRONG_FROM = """
            FROM quiz_question q
            LEFT JOIN knowledge_base kb ON kb.id = q.knowledge_base_id
            JOIN LATERAL (
                SELECT r.selected_option AS last_selected_option,
                       r.is_correct AS last_is_correct,
                       r.answered_at AS last_wrong_at,
                       (SELECT COUNT(*) FROM quiz_record wr
                        WHERE wr.question_id = r.question_id AND wr.user_id = r.user_id
                          AND wr.is_correct = FALSE) AS wrong_count
                FROM quiz_record r
                WHERE r.question_id = q.id AND r.user_id = ?
                ORDER BY r.answered_at DESC, r.id DESC
                LIMIT 1
            ) lr ON TRUE
            """;

    /**
     * 错题本口径：每题只看最近一次作答，最近一次答错才算「当前错题」。
     * 重练答对后自动移出错题本（历史记录仍保留），避免错题本越滚越大。
     */
    public List<WrongQuestionRow> listWrongQuestions(Long userId, Long knowledgeBaseId,
                                                     QuizFilter filter, List<Long> excludeIds,
                                                     int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT q.id, q.user_id, q.knowledge_base_id, "
                + "q.source_document_id, q.source_chunk_id, q.source_file_name, q.source_excerpt, "
                + "q.source_quote, q.question_type, q.stem, q.stem_hash, q.options::text AS options_json, "
                + "q.correct_option, q.answer_text, q.explanation, q.tag, q.chapter_path, q.prompt_version, "
                + "q.profile_id, q.model, q.created_at, kb.name AS kb_name, "
                + "COALESCE(q.subject, '其他') AS subject, COALESCE(q.chapter, '未分类') AS chapter, "
                + "lr.last_selected_option, lr.last_wrong_at, lr.wrong_count ");
        sql.append(WRONG_FROM);
        List<Object> args = new ArrayList<>();
        args.add(userId);
        sql.append(" WHERE q.user_id = ? AND lr.last_is_correct = FALSE");
        args.add(userId);
        if (knowledgeBaseId != null) {
            sql.append(" AND q.knowledge_base_id IS NOT DISTINCT FROM ?");
            args.add(knowledgeBaseId);
        }
        sql.append(questionFilterSql("q", filter, args));
        if (excludeIds != null && !excludeIds.isEmpty()) {
            sql.append(" AND q.id NOT IN (").append(placeholders(excludeIds)).append(")");
            args.addAll(excludeIds);
        }
        sql.append(" ORDER BY lr.last_wrong_at DESC, q.id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> new WrongQuestionRow(
                QUESTION_MAPPER.mapRow(rs, rowNum),
                rs.getString("last_selected_option"),
                toInstant(rs.getTimestamp("last_wrong_at")),
                rs.getInt("wrong_count")), args.toArray());
    }

    public int countWrongQuestions(Long userId, Long knowledgeBaseId, QuizFilter filter) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) " + WRONG_FROM
                + " WHERE q.user_id = ? AND lr.last_is_correct = FALSE");
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.add(userId);
        if (knowledgeBaseId != null) {
            sql.append(" AND q.knowledge_base_id IS NOT DISTINCT FROM ?");
            args.add(knowledgeBaseId);
        }
        sql.append(questionFilterSql("q", filter, args));
        Integer count = jdbcTemplate.queryForObject(sql.toString(), Integer.class, args.toArray());
        return count == null ? 0 : count;
    }

    // ---------- 作答历史 ----------

    private static final String HISTORY_FROM = """
            FROM quiz_record r
            JOIN quiz_question q ON q.id = r.question_id
            """;

    public List<HistoryRow> listHistory(Long userId, Long knowledgeBaseId, QuizFilter filter,
                                        int limit, int offset) {
        StringBuilder sql = new StringBuilder("""
                SELECT r.id AS record_id, r.question_id, r.selected_option, r.is_correct,
                       r.answered_at, r.duration_ms,
                       q.stem, q.tag, q.chapter_path,
                       COALESCE(q.subject, '其他') AS subject,
                       COALESCE(q.chapter, '未分类') AS chapter,
                       q.correct_option, q.explanation, q.source_quote, q.source_file_name,
                       (q.source_document_id IS NULL OR q.source_chunk_id IS NULL) AS source_deleted
                """);
        sql.append(HISTORY_FROM);
        List<Object> args = new ArrayList<>();
        appendHistoryWhere(sql, args, userId, knowledgeBaseId, filter);
        sql.append(" ORDER BY r.answered_at DESC, r.id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> new HistoryRow(
                rs.getLong("record_id"),
                rs.getLong("question_id"),
                rs.getString("selected_option"),
                rs.getBoolean("is_correct"),
                toInstant(rs.getTimestamp("answered_at")),
                rs.getObject("duration_ms", Integer.class),
                rs.getString("stem"),
                rs.getString("subject"),
                rs.getString("chapter"),
                rs.getString("chapter_path"),
                rs.getString("tag"),
                rs.getString("correct_option"),
                rs.getString("explanation"),
                rs.getString("source_quote"),
                rs.getString("source_file_name"),
                rs.getBoolean("source_deleted")), args.toArray());
    }

    public HistoryStatsRow historyStats(Long userId, Long knowledgeBaseId, QuizFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS total,
                       COALESCE(SUM(CASE WHEN r.is_correct THEN 1 ELSE 0 END), 0) AS correct_count,
                       COALESCE(AVG(r.duration_ms), 0) AS avg_duration_ms
                """);
        sql.append(HISTORY_FROM);
        List<Object> args = new ArrayList<>();
        appendHistoryWhere(sql, args, userId, knowledgeBaseId, filter);
        return jdbcTemplate.queryForObject(sql.toString(), (rs, rowNum) -> new HistoryStatsRow(
                rs.getInt("total"),
                rs.getInt("correct_count"),
                rs.getDouble("avg_duration_ms")), args.toArray());
    }

    private static void appendHistoryWhere(StringBuilder sql, List<Object> args,
                                           Long userId, Long knowledgeBaseId, QuizFilter filter) {
        sql.append(" WHERE r.user_id = ?");
        args.add(userId);
        if (knowledgeBaseId != null) {
            sql.append(" AND q.knowledge_base_id IS NOT DISTINCT FROM ?");
            args.add(knowledgeBaseId);
        }
        sql.append(questionFilterSql("q", filter, args));
    }

    // ---------- 薄弱点 ----------

    public List<WeakPointRow> listDueWeakPoints(Long userId, Long knowledgeBaseId, int limit) {
        return listDueWeakPoints(userId, knowledgeBaseId, limit, QuizFilter.NONE);
    }

    /** 到期薄弱点：筛选条件同时作用于「该标签下有没有符合范围的题」，避免筛完还能看到范围外的复习。 */
    public List<WeakPointRow> listDueWeakPoints(Long userId, Long knowledgeBaseId, int limit,
                                                QuizFilter filter) {
        List<Object> filterArgs = new ArrayList<>();
        String filterSql = questionFilterSql("q", filter, filterArgs);
        String dueQuestionExists = """
                  AND EXISTS (
                      SELECT 1 FROM quiz_question q
                      WHERE q.user_id = w.user_id
                        AND q.tag = w.tag
                        AND q.knowledge_base_id IS NOT DISTINCT FROM w.knowledge_base_id
                """ + filterSql + """
                  )
                """;
        if (knowledgeBaseId == null) {
            List<Object> args = new ArrayList<>();
            args.add(userId);
            args.addAll(filterArgs);
            args.add(limit);
            return jdbcTemplate.query(WEAK_POINT_SELECT + """
                            WHERE w.user_id = ?
                              AND w.mastery < 5
                              AND w.next_review_at IS NOT NULL
                              AND w.next_review_at <= NOW()
                            """ + dueQuestionExists + """
                            ORDER BY w.next_review_at ASC, w.id ASC
                            LIMIT ?
                            """,
                    WEAK_POINT_MAPPER, args.toArray());
        }
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.add(knowledgeBaseId);
        args.addAll(filterArgs);
        args.add(limit);
        return jdbcTemplate.query(WEAK_POINT_SELECT + """
                        WHERE w.user_id = ? AND w.knowledge_base_id = ?
                          AND w.mastery < 5
                          AND w.next_review_at IS NOT NULL
                          AND w.next_review_at <= NOW()
                        """ + dueQuestionExists + """
                        ORDER BY w.next_review_at ASC, w.id ASC
                        LIMIT ?
                        """,
                WEAK_POINT_MAPPER, args.toArray());
    }

    public List<WeakPointRow> listWeakPoints(Long userId, Long knowledgeBaseId) {
        if (knowledgeBaseId == null) {
            return jdbcTemplate.query(WEAK_POINT_SELECT + """
                            WHERE w.user_id = ?
                            ORDER BY w.mastery ASC, w.next_review_at ASC NULLS LAST, w.updated_at DESC
                            """,
                    WEAK_POINT_MAPPER, userId);
        }
        return jdbcTemplate.query(WEAK_POINT_SELECT + """
                        WHERE w.user_id = ? AND w.knowledge_base_id = ?
                        ORDER BY w.mastery ASC, w.next_review_at ASC NULLS LAST, w.updated_at DESC
                        """,
                WEAK_POINT_MAPPER, userId, knowledgeBaseId);
    }

    public Optional<WeakPointRow> findWeakPoint(Long userId, Long knowledgeBaseId, String tag) {
        return jdbcTemplate.query(WEAK_POINT_SELECT + """
                        WHERE w.user_id = ? AND w.knowledge_base_id IS NOT DISTINCT FROM ? AND w.tag = ?
                        """,
                WEAK_POINT_MAPPER, userId, knowledgeBaseId, tag).stream().findFirst();
    }

    /**
     * 答题前锁行：同一标签并发答题时，掌握度推进不会丢更新。
     * 行不存在时由调用方插入；插入冲突（另一个请求刚建好）由上层重试一次。
     */
    public Optional<WeakPointRow> findWeakPointForUpdate(Long userId, Long knowledgeBaseId, String tag) {
        return jdbcTemplate.query(WEAK_POINT_SELECT + """
                        WHERE w.user_id = ? AND w.knowledge_base_id IS NOT DISTINCT FROM ? AND w.tag = ?
                        FOR UPDATE OF w
                        """,
                WEAK_POINT_MAPPER, userId, knowledgeBaseId, tag).stream().findFirst();
    }

    public void insertWeakPoint(WeakPointValues values) {
        jdbcTemplate.update("""
                INSERT INTO weak_point(
                    user_id, knowledge_base_id, tag, chapter_path, mastery,
                    correct_count, wrong_count, last_answered_at, next_review_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                values.userId(), values.knowledgeBaseId(), values.tag(), values.chapterPath(),
                values.mastery(), values.correctCount(), values.wrongCount(),
                timestamp(values.lastAnsweredAt()), timestamp(values.nextReviewAt()));
    }

    /**
     * 答题写路径的第一步：保证同一 (user, kb, tag) 只有一行。
     * 未删库的行由唯一约束兜底；已删库（kb 为 NULL）的归档行在 NULLS DISTINCT 下不参与冲突，
     * 先用 NOT EXISTS 挡一次，避免每次作答归档题都插一条重复行。
     * ON CONFLICT DO NOTHING 不抛错，PostgreSQL 事务不会被中止；
     * 随后 {@link #findWeakPointForUpdate} 锁行，掌握度在锁内推进，避免并发丢更新。
     */
    public void insertWeakPointIfAbsent(WeakPointValues values) {
        jdbcTemplate.update("""
                INSERT INTO weak_point(
                    user_id, knowledge_base_id, tag, chapter_path, mastery,
                    correct_count, wrong_count, last_answered_at, next_review_at, updated_at)
                SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW()
                WHERE NOT EXISTS (
                    SELECT 1 FROM weak_point
                    WHERE user_id = ?
                      AND knowledge_base_id IS NOT DISTINCT FROM ?
                      AND tag = ?
                )
                ON CONFLICT DO NOTHING
                """,
                values.userId(), values.knowledgeBaseId(), values.tag(), values.chapterPath(),
                values.mastery(), values.correctCount(), values.wrongCount(),
                timestamp(values.lastAnsweredAt()), timestamp(values.nextReviewAt()),
                values.userId(), values.knowledgeBaseId(), values.tag());
    }

    public void updateWeakPoint(Long id, String chapterPath, int mastery,
                                int correctCount, int wrongCount,
                                Instant lastAnsweredAt, Instant nextReviewAt) {
        jdbcTemplate.update("""
                UPDATE weak_point
                SET chapter_path = ?, mastery = ?, correct_count = ?, wrong_count = ?,
                    last_answered_at = ?, next_review_at = ?, updated_at = NOW()
                WHERE id = ?
                """,
                chapterPath, mastery, correctCount, wrongCount,
                timestamp(lastAnsweredAt), timestamp(nextReviewAt), id);
    }

    public int countDueWeakPoints(Long userId, Long knowledgeBaseId) {
        return countDueWeakPoints(userId, knowledgeBaseId, QuizFilter.NONE);
    }

    public int countDueWeakPoints(Long userId, Long knowledgeBaseId, QuizFilter filter) {
        List<Object> filterArgs = new ArrayList<>();
        String filterSql = questionFilterSql("q", filter, filterArgs);
        String dueQuestionExists = """
                AND EXISTS (
                    SELECT 1 FROM quiz_question q
                    WHERE q.user_id = w.user_id
                      AND q.tag = w.tag
                      AND q.knowledge_base_id IS NOT DISTINCT FROM w.knowledge_base_id
                """ + filterSql + """
                )
                """;
        if (knowledgeBaseId == null) {
            List<Object> args = new ArrayList<>();
            args.add(userId);
            args.addAll(filterArgs);
            Integer count = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM weak_point w
                    WHERE w.user_id = ?
                      AND w.mastery < 5 AND w.next_review_at IS NOT NULL AND w.next_review_at <= NOW()
                    """ + dueQuestionExists, Integer.class, args.toArray());
            return count == null ? 0 : count;
        }
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.add(knowledgeBaseId);
        args.addAll(filterArgs);
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM weak_point w
                WHERE w.user_id = ? AND w.knowledge_base_id = ?
                  AND w.mastery < 5 AND w.next_review_at IS NOT NULL AND w.next_review_at <= NOW()
                """ + dueQuestionExists, Integer.class, args.toArray());
        return count == null ? 0 : count;
    }

    public int countWeakPointsByMastery(Long userId, Long knowledgeBaseId, int mastery) {
        if (knowledgeBaseId == null) {
            Integer count = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM weak_point
                    WHERE user_id = ? AND mastery = ?
                    """, Integer.class, userId, mastery);
            return count == null ? 0 : count;
        }
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM weak_point
                WHERE user_id = ? AND knowledge_base_id = ? AND mastery = ?
                """, Integer.class, userId, knowledgeBaseId, mastery);
        return count == null ? 0 : count;
    }

    public int countUnmasteredWeakPoints(Long userId, Long knowledgeBaseId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM weak_point
                WHERE user_id = ? AND knowledge_base_id = ? AND mastery < 5
                """, Integer.class, userId, knowledgeBaseId);
        return count == null ? 0 : count;
    }

    /** 概览：一次查询拿全五个计数，避免概览页连打五次库。knowledgeBaseId 为空表示全库（含归档）。 */
    public OverviewRow overview(Long userId, Long knowledgeBaseId) {
        String dueQuestionExists = """
                  AND EXISTS (
                      SELECT 1 FROM quiz_question q
                      WHERE q.user_id = w.user_id
                        AND q.tag = w.tag
                        AND q.knowledge_base_id IS NOT DISTINCT FROM w.knowledge_base_id
                  )
                """;
        if (knowledgeBaseId == null) {
            return jdbcTemplate.queryForObject("""
                    SELECT
                        (SELECT COUNT(*) FROM weak_point w
                         WHERE w.user_id = ? AND w.mastery < 5
                           AND w.next_review_at IS NOT NULL AND w.next_review_at <= NOW()
                         """ + dueQuestionExists + """
                        ) AS due_count,
                        (SELECT COUNT(*) FROM weak_point
                         WHERE user_id = ? AND mastery < 5)
                            AS unmastered_count,
                        (SELECT COUNT(*) FROM weak_point
                         WHERE user_id = ? AND mastery = 5)
                            AS mastered_count,
                        (SELECT COUNT(*) FROM quiz_question q
                         WHERE q.user_id = ?
                           AND NOT EXISTS (
                               SELECT 1 FROM quiz_record r
                               WHERE r.question_id = q.id AND r.user_id = ?
                           )) AS unanswered_count,
                        (SELECT COUNT(*) FROM quiz_question
                         WHERE user_id = ?)
                            AS total_questions
                    """,
                    (rs, rowNum) -> new OverviewRow(
                            rs.getInt("due_count"),
                            rs.getInt("unmastered_count"),
                            rs.getInt("mastered_count"),
                            rs.getInt("unanswered_count"),
                            rs.getInt("total_questions")),
                    userId, userId, userId, userId, userId, userId);
        }
        return jdbcTemplate.queryForObject("""
                SELECT
                    (SELECT COUNT(*) FROM weak_point w
                     WHERE w.user_id = ? AND w.knowledge_base_id = ?
                       AND w.mastery < 5 AND w.next_review_at IS NOT NULL AND w.next_review_at <= NOW()
                     """ + dueQuestionExists + """
                    ) AS due_count,
                    (SELECT COUNT(*) FROM weak_point
                     WHERE user_id = ? AND knowledge_base_id = ? AND mastery < 5)
                        AS unmastered_count,
                    (SELECT COUNT(*) FROM weak_point
                     WHERE user_id = ? AND knowledge_base_id = ? AND mastery = 5)
                        AS mastered_count,
                    (SELECT COUNT(*) FROM quiz_question q
                     WHERE q.user_id = ? AND q.knowledge_base_id = ?
                       AND NOT EXISTS (
                           SELECT 1 FROM quiz_record r
                           WHERE r.question_id = q.id AND r.user_id = ?
                       )) AS unanswered_count,
                    (SELECT COUNT(*) FROM quiz_question
                     WHERE user_id = ? AND knowledge_base_id = ?)
                        AS total_questions
                """,
                (rs, rowNum) -> new OverviewRow(
                        rs.getInt("due_count"),
                        rs.getInt("unmastered_count"),
                        rs.getInt("mastered_count"),
                        rs.getInt("unanswered_count"),
                        rs.getInt("total_questions")),
                userId, knowledgeBaseId,
                userId, knowledgeBaseId,
                userId, knowledgeBaseId,
                userId, knowledgeBaseId, userId,
                userId, knowledgeBaseId);
    }

    // ---------- 出题任务 ----------

    public Long insertJob(Long userId, Long knowledgeBaseId, int requestedCount) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO quiz_generation_job(user_id, knowledge_base_id, status, requested_count)
                VALUES (?, ?, 'RUNNING', ?)
                RETURNING id
                """, Long.class, userId, knowledgeBaseId, requestedCount);
    }

    public Optional<JobRow> findJob(Long jobId) {
        return jdbcTemplate.query(JOB_SELECT + " WHERE id = ?",
                JOB_MAPPER, jobId).stream().findFirst();
    }

    public Optional<JobRow> findJobForUser(Long jobId, Long userId) {
        return jdbcTemplate.query(JOB_SELECT + " WHERE id = ? AND user_id = ?",
                JOB_MAPPER, jobId, userId).stream().findFirst();
    }

    /** 刷新页面后恢复轮询：该用户最近一条仍在运行的任务。 */
    public Optional<JobRow> findRunningJobForUser(Long userId) {
        return jdbcTemplate.query(JOB_SELECT + """
                        WHERE user_id = ? AND status = 'RUNNING'
                        ORDER BY id DESC
                        LIMIT 1
                        """,
                JOB_MAPPER, userId).stream().findFirst();
    }

    public boolean hasRunningJob(Long userId) {
        Boolean exists = jdbcTemplate.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM quiz_generation_job WHERE user_id = ? AND status = 'RUNNING'
                )
                """, Boolean.class, userId);
        return Boolean.TRUE.equals(exists);
    }

    public void updateJobCounts(Long jobId, int generatedCount, int failedCount) {
        jdbcTemplate.update("""
                UPDATE quiz_generation_job
                SET generated_count = ?, failed_count = ?
                WHERE id = ?
                """, generatedCount, failedCount, jobId);
    }

    public void finishJob(Long jobId, String status, String errorMessage) {
        jdbcTemplate.update("""
                UPDATE quiz_generation_job
                SET status = ?, error_message = ?, finished_at = NOW()
                WHERE id = ?
                """, status, errorMessage, jobId);
    }

    public int markStaleRunningFailed(String message) {
        return jdbcTemplate.update("""
                UPDATE quiz_generation_job
                SET status = 'FAILED', error_message = ?, finished_at = NOW()
                WHERE status = 'RUNNING'
                """, message);
    }

    /** 测试与局部清理专用：只处理指定用户残留的 RUNNING，避免误杀别人正在跑的任务。 */
    public int markRunningFailedForUser(Long userId, String message) {
        return jdbcTemplate.update("""
                UPDATE quiz_generation_job
                SET status = 'FAILED', error_message = ?, finished_at = NOW()
                WHERE status = 'RUNNING' AND user_id = ?
                """, message, userId);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
