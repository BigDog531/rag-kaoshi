package com.kaoyan.ragqa.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/**
 * 考点结构化字段读写（D45）。
 * 归属口径与其它业务表一致：所有查询都带 user_id，越权由上层统一转 404。
 */
@Repository
public class ExamPointRepository {

    public record ExamPointRow(
            Long id, Long userId, Long knowledgeBaseId, String chapterPath, String pointName,
            String importance, String questionTypes, String sourceNote,
            Instant createdAt, Instant updatedAt) {
    }

    public record Snapshot(String chapterPath, String pointName, String importance,
                           String questionTypes) {
    }

    private static final String SELECT = """
            SELECT id, user_id, knowledge_base_id, chapter_path, point_name,
                   importance, question_types, source_note, created_at, updated_at
            FROM exam_point
            """;

    private static final RowMapper<ExamPointRow> MAPPER = (rs, rowNum) -> new ExamPointRow(
            rs.getLong("id"),
            rs.getLong("user_id"),
            rs.getLong("knowledge_base_id"),
            rs.getString("chapter_path"),
            rs.getString("point_name"),
            rs.getString("importance"),
            rs.getString("question_types"),
            rs.getString("source_note"),
            toInstant(rs.getTimestamp("created_at")),
            toInstant(rs.getTimestamp("updated_at")));

    private final JdbcTemplate jdbcTemplate;

    public ExamPointRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ExamPointRow> list(Long userId, Long knowledgeBaseId) {
        return jdbcTemplate.query(SELECT + """
                        WHERE user_id = ? AND knowledge_base_id = ?
                        ORDER BY CASE importance WHEN 'KEY' THEN 0 WHEN 'MASTER' THEN 1 ELSE 2 END,
                                 chapter_path ASC, point_name ASC
                        """,
                MAPPER, userId, knowledgeBaseId);
    }

    /**
     * 出题消费：只取重点 / 掌握，重点优先；同一重要度内随机，避免每次都从同一章开头出题。
     * 「了解」不主动出题——它不是练习重点，但可以留作人工浏览。
     */
    public List<ExamPointRow> listForGeneration(Long userId, Long knowledgeBaseId, int limit) {
        return jdbcTemplate.query(SELECT + """
                        WHERE user_id = ? AND knowledge_base_id = ?
                          AND importance IN ('KEY', 'MASTER')
                        ORDER BY CASE importance WHEN 'KEY' THEN 0 ELSE 1 END, random()
                        LIMIT ?
                        """,
                MAPPER, userId, knowledgeBaseId, limit);
    }

    /**
     * 单条 upsert：同一章节同一考点重复导入时更新权重与题型，不产生重复行。
     * 返回值 true 表示新建，false 表示覆盖。
     */
    public boolean upsert(Long userId, Long knowledgeBaseId, Snapshot snapshot) {
        Boolean inserted = jdbcTemplate.queryForObject("""
                INSERT INTO exam_point(
                    user_id, knowledge_base_id, chapter_path, point_name,
                    importance, question_types)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, knowledge_base_id, chapter_path, point_name)
                DO UPDATE SET importance = EXCLUDED.importance,
                              question_types = EXCLUDED.question_types,
                              updated_at = NOW()
                RETURNING (xmax = 0) AS inserted
                """, Boolean.class,
                userId, knowledgeBaseId, snapshot.chapterPath(), snapshot.pointName(),
                snapshot.importance(), snapshot.questionTypes());
        return Boolean.TRUE.equals(inserted);
    }

    public int delete(Long userId, Long id) {
        return jdbcTemplate.update(
                "DELETE FROM exam_point WHERE id = ? AND user_id = ?", id, userId);
    }

    /** 按 id + 归属用户查单条考点；越权或不存在返回空。 */
    public java.util.Optional<ExamPointRow> findByIdForUser(Long id, Long userId) {
        return jdbcTemplate.query(SELECT + " WHERE id = ? AND user_id = ?",
                MAPPER, id, userId).stream().findFirst();
    }

    /** 同一用户、同一知识库、同一章节下是否已有同名考点（excludeId 用于编辑时排除自己）。 */
    public boolean existsByKey(Long userId, Long knowledgeBaseId, String chapterPath,
                               String pointName, Long excludeId) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM exam_point
                WHERE user_id = ? AND knowledge_base_id = ? AND chapter_path = ? AND point_name = ?
                  AND (?::bigint IS NULL OR id <> ?::bigint)
                """, Long.class, userId, knowledgeBaseId, chapterPath, pointName, excludeId, excludeId);
        return count != null && count > 0;
    }

    /** 单条新增：唯一键冲突时不覆盖已有行，返回 null 由上层转 409。 */
    public Long insertNew(Long userId, Long knowledgeBaseId, Snapshot snapshot) {
        return jdbcTemplate.query("""
                INSERT INTO exam_point(
                    user_id, knowledge_base_id, chapter_path, point_name,
                    importance, question_types)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, knowledge_base_id, chapter_path, point_name) DO NOTHING
                RETURNING id
                """, rs -> rs.next() ? rs.getLong(1) : null,
                userId, knowledgeBaseId, snapshot.chapterPath(), snapshot.pointName(),
                snapshot.importance(), snapshot.questionTypes());
    }

    /** 单条编辑：只改章节路径、考点名、重要度与题型；返回受影响行数。 */
    public int update(Long userId, Long id, Snapshot snapshot) {
        return jdbcTemplate.update("""
                UPDATE exam_point
                SET chapter_path = ?, point_name = ?, importance = ?, question_types = ?,
                    updated_at = NOW()
                WHERE id = ? AND user_id = ?
                """,
                snapshot.chapterPath(), snapshot.pointName(), snapshot.importance(),
                snapshot.questionTypes(), id, userId);
    }

    public int deleteAll(Long userId, Long knowledgeBaseId) {
        return jdbcTemplate.update(
                "DELETE FROM exam_point WHERE user_id = ? AND knowledge_base_id = ?",
                userId, knowledgeBaseId);
    }

    /** 已入库资料的章节路径（chunk 首行），用于导入后提示「章节路径对不上」的考点。 */
    public List<String> listIndexedChapterPaths(Long knowledgeBaseId) {
        return jdbcTemplate.query("""
                SELECT DISTINCT split_part(c.raw_text, E'\\n', 1) AS chapter_path
                FROM chunk c
                JOIN document d ON d.id = c.document_id
                WHERE c.knowledge_base_id = ? AND d.status = 'INDEXED'
                """,
                (rs, rowNum) -> rs.getString("chapter_path"), knowledgeBaseId);
    }

    private static Instant toInstant(java.sql.Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
