package com.kaoyan.ragqa.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 外部问答分析的读写。
 *
 * 口径：
 *  1) 所有查询都带 user_id，越权返回空由上层统一转 404；
 *  2) items / citations / confirmed_items 以 JSONB 快照保存，删文档/删库后仍能展示当时的对照；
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
            Long profileId, String model, Instant createdAt, Instant confirmedAt,
            String confirmedItemsJson) {
    }

    /** 列表用的轻量行：不加载 items / citations 正文，只带条数与已确认快照。 */
    public record AnalysisSummaryRow(
            Long id, Long knowledgeBaseId, String knowledgeBaseName,
            String questionText, String verdict, String summary, String status,
            int itemCount, String confirmedItemsJson, Instant createdAt, Instant confirmedAt) {
    }

    public record AnalysisDetailRow(AnalysisRow row, String knowledgeBaseName) {
    }

    private static final String SELECT = """
            SELECT id, user_id, knowledge_base_id, question_text, external_answer, user_answer, note,
                   verdict, summary, items::text AS items_json, citations::text AS citations_json,
                   user_answer_comment, prompt_version, status, profile_id, model,
                   created_at, confirmed_at, confirmed_items::text AS confirmed_items_json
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
            toInstant(rs.getTimestamp("confirmed_at")),
            rs.getString("confirmed_items_json"));

    private static final RowMapper<AnalysisSummaryRow> SUMMARY_MAPPER = (rs, rowNum) ->
            new AnalysisSummaryRow(
                    rs.getLong("id"),
                    rs.getObject("knowledge_base_id", Long.class),
                    rs.getString("knowledge_base_name"),
                    rs.getString("question_text"),
                    rs.getString("verdict"),
                    rs.getString("summary"),
                    rs.getString("status"),
                    rs.getInt("item_count"),
                    rs.getString("confirmed_items_json"),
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

    /** 确认写薄弱点前锁行：同一分析被双击时只允许第一个请求落库。 */
    public Optional<AnalysisRow> findByIdForUserForUpdate(Long id, Long userId) {
        return jdbcTemplate.query(SELECT + " WHERE id = ? AND user_id = ? FOR UPDATE",
                MAPPER, id, userId).stream().findFirst();
    }

    /** 查看单条分析详情（含知识库名，库已删则为 NULL）。 */
    public Optional<AnalysisDetailRow> findDetailByIdForUser(Long id, Long userId) {
        String sql = """
                SELECT a.id, a.user_id, a.knowledge_base_id, a.question_text, a.external_answer,
                       a.user_answer, a.note, a.verdict, a.summary,
                       a.items::text AS items_json, a.citations::text AS citations_json,
                       a.user_answer_comment, a.prompt_version, a.status, a.profile_id, a.model,
                       a.created_at, a.confirmed_at, a.confirmed_items::text AS confirmed_items_json,
                       kb.name AS knowledge_base_name
                FROM analysis_record a
                LEFT JOIN knowledge_base kb ON kb.id = a.knowledge_base_id
                WHERE a.id = ? AND a.user_id = ?
                """;
        return jdbcTemplate.query(sql, (rs, rowNum) -> new AnalysisDetailRow(
                MAPPER.mapRow(rs, rowNum), rs.getString("knowledge_base_name")),
                id, userId).stream().findFirst();
    }

    /** 最近分析列表：按创建时间倒序，可按知识库过滤（kbId 为空表示全部）。 */
    public List<AnalysisSummaryRow> listByUser(Long userId, Long knowledgeBaseId,
                                               int limit, int offset) {
        String sql = """
                SELECT a.id, a.knowledge_base_id, kb.name AS knowledge_base_name,
                       a.question_text, a.verdict, a.summary, a.status,
                       jsonb_array_length(a.items) AS item_count,
                       a.confirmed_items::text AS confirmed_items_json,
                       a.created_at, a.confirmed_at
                FROM analysis_record a
                LEFT JOIN knowledge_base kb ON kb.id = a.knowledge_base_id
                WHERE a.user_id = ?
                """ + (knowledgeBaseId == null ? "" : " AND a.knowledge_base_id = ? ") + """
                ORDER BY a.created_at DESC, a.id DESC
                LIMIT ? OFFSET ?
                """;
        if (knowledgeBaseId == null) {
            return jdbcTemplate.query(sql, SUMMARY_MAPPER, userId, limit, offset);
        }
        return jdbcTemplate.query(sql, SUMMARY_MAPPER, userId, knowledgeBaseId, limit, offset);
    }

    public long countByUser(Long userId, Long knowledgeBaseId) {
        Long total;
        if (knowledgeBaseId == null) {
            total = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM analysis_record WHERE user_id = ?", Long.class, userId);
        }
        else {
            total = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM analysis_record WHERE user_id = ? AND knowledge_base_id = ?",
                    Long.class, userId, knowledgeBaseId);
        }
        return total == null ? 0L : total;
    }

    /** 删除自己的分析记录；返回 0 表示不存在或不属于当前用户。 */
    public int deleteByIdForUser(Long id, Long userId) {
        return jdbcTemplate.update(
                "DELETE FROM analysis_record WHERE id = ? AND user_id = ?", id, userId);
    }

    public void markConfirmed(Long id, String confirmedItemsJson) {
        jdbcTemplate.update("""
                UPDATE analysis_record
                SET status = 'CONFIRMED', confirmed_at = NOW(), confirmed_items = ?::jsonb
                WHERE id = ?
                """, confirmedItemsJson, id);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
