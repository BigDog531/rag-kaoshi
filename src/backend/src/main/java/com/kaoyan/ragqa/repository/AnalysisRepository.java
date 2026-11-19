package com.kaoyan.ragqa.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/**
 * 外部问答分析的读写。
 *
 * 口径：
 *  1) 所有查询都带 user_id，越权返回空由上层统一转 404；
 *  2) items / citations 以 JSONB 快照保存，删文档/删库后仍能展示当时的对照；
 *  3) 确认写薄弱点前先 FOR UPDATE 锁记录，避免双击导致重复计数（DECISIONS D17）。
 */
@Repository
public class AnalysisRepository {

    public record NewAnalysis(
            Long userId, Long knowledgeBaseId,
            String questionText, String externalAnswer, String userAnswer, String note,
            String verdict, String summary, String itemsJson, String citationsJson,
            String userAnswerComment, String promptVersion,
            Long profileId, String model) {
    }

    public record AnalysisRow(
            Long id, Long userId, Long knowledgeBaseId,
            String questionText, String externalAnswer, String userAnswer, String note,
            String verdict, String summary, String itemsJson, String citationsJson,
            String userAnswerComment, String promptVersion, String status,
            Long profileId, String model, Instant createdAt, Instant confirmedAt) {
    }

    private static final String SELECT = """
            SELECT id, user_id, knowledge_base_id, question_text, external_answer, user_answer, note,
                   verdict, summary, items::text AS items_json, citations::text AS citations_json,
                   user_answer_comment, prompt_version, status, profile_id, model,
                   created_at, confirmed_at
            FROM analysis_record
            """;

    private static final RowMapper<AnalysisRow> MAPPER = (rs, rowNum) -> new AnalysisRow(
            rs.getLong("id"),
            rs.getLong("user_id"),
            rs.getObject("knowledge_base_id", Long.class),
            rs.getString("question_text"),
            rs.getString("external_answer"),
            rs.getString("user_answer"),
            rs.getString("note"),
            rs.getString("verdict"),
            rs.getString("summary"),
            rs.getString("items_json"),
            rs.getString("citations_json"),
            rs.getString("user_answer_comment"),
            rs.getString("prompt_version"),
            rs.getString("status"),
            rs.getObject("profile_id", Long.class),
            rs.getString("model"),
            toInstant(rs.getTimestamp("created_at")),
            toInstant(rs.getTimestamp("confirmed_at")));

    private final JdbcTemplate jdbcTemplate;

    public AnalysisRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Long insert(NewAnalysis analysis) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO analysis_record(
                    user_id, knowledge_base_id, question_text, external_answer, user_answer, note,
                    verdict, summary, items, citations, user_answer_comment, prompt_version,
                    profile_id, model)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?)
                RETURNING id
                """, Long.class,
                analysis.userId(), analysis.knowledgeBaseId(),
                analysis.questionText(), analysis.externalAnswer(), analysis.userAnswer(), analysis.note(),
                analysis.verdict(), analysis.summary(),
                analysis.itemsJson(), analysis.citationsJson(),
                analysis.userAnswerComment(), analysis.promptVersion(),
                analysis.profileId(), analysis.model());
    }

    public Optional<AnalysisRow> findByIdForUser(Long id, Long userId) {
        return jdbcTemplate.query(SELECT + " WHERE id = ? AND user_id = ?",
                MAPPER, id, userId).stream().findFirst();
    }

    /** 确认写薄弱点前锁行：同一分析被双击时只允许第一个请求落库。 */
    public Optional<AnalysisRow> findByIdForUserForUpdate(Long id, Long userId) {
        return jdbcTemplate.query(SELECT + " WHERE id = ? AND user_id = ? FOR UPDATE",
                MAPPER, id, userId).stream().findFirst();
    }

    public void markConfirmed(Long id) {
        jdbcTemplate.update("""
                UPDATE analysis_record
                SET status = 'CONFIRMED', confirmed_at = NOW()
                WHERE id = ?
                """, id);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
