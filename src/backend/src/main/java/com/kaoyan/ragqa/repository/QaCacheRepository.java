package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.service.chat.CacheScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 问答缓存读写：只碰 qa_cache，不映射 JPA 实体（question_embedding 是 pgvector）。
 * 所有查询都强制带完整作用域，避免跨用户 / 跨模型 / 跨知识库串答案。
 */
@Repository
public class QaCacheRepository {

    /** 缓存行：引用以 JSONB 文本返回，由上层解析。 */
    public record CacheRow(
            Long id,
            String questionText,
            String answer,
            String citationsJson,
            boolean grounded,
            double score) {
    }

    private static final String EXACT_SQL = """
            SELECT id, question_text, answer, citations::text AS citations, grounded, 1.0 AS score
            FROM qa_cache
            WHERE user_id = ?
              AND knowledge_base_id = ?
              AND model = ?
              AND prompt_version = ?
              AND index_version = ?
              AND question_hash = ?
            """;

    /**
     * 语义命中：按余弦距离升序取最近一条，再在 Java 侧用阈值判断，
     * 这样能拿到实际分数用于日志与后续校准。
     */
    private static final String SIMILAR_SQL = """
            SELECT id, question_text, answer, citations::text AS citations, grounded,
                   1.0 - (question_embedding <=> CAST(? AS vector)) AS score
            FROM qa_cache
            WHERE user_id = ?
              AND knowledge_base_id = ?
              AND model = ?
              AND prompt_version = ?
              AND index_version = ?
            ORDER BY question_embedding <=> CAST(? AS vector)
            LIMIT 1
            """;

    private static final String INSERT_SQL = """
            INSERT INTO qa_cache(user_id, knowledge_base_id, model, prompt_version, index_version,
                                 question_hash, question_text, question_embedding, answer, citations, grounded)
            VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS vector), ?, CAST(? AS jsonb), ?)
            ON CONFLICT DO NOTHING
            """;

    private final JdbcTemplate jdbcTemplate;

    public QaCacheRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<CacheRow> findExact(CacheScope scope, String questionHash) {
        List<CacheRow> rows = jdbcTemplate.query(EXACT_SQL, ROW_MAPPER,
                scope.userId(), scope.knowledgeBaseId(), scope.model(),
                scope.promptVersion(), scope.indexVersion(), questionHash);
        return rows.stream().findFirst();
    }

    public Optional<CacheRow> findSimilar(CacheScope scope, float[] questionEmbedding) {
        String literal = ChunkVectorRepository.toVectorLiteral(questionEmbedding);
        List<CacheRow> rows = jdbcTemplate.query(SIMILAR_SQL, ROW_MAPPER,
                literal,
                scope.userId(), scope.knowledgeBaseId(), scope.model(),
                scope.promptVersion(), scope.indexVersion(),
                literal);
        return rows.stream().findFirst();
    }

    /** 并发写同一问题只会留一行：唯一索引 + ON CONFLICT DO NOTHING。 */
    public void insert(CacheScope scope,
                       String questionHash,
                       String questionText,
                       float[] questionEmbedding,
                       String answer,
                       String citationsJson,
                       boolean grounded) {
        jdbcTemplate.update(INSERT_SQL,
                scope.userId(), scope.knowledgeBaseId(), scope.model(),
                scope.promptVersion(), scope.indexVersion(),
                questionHash, questionText,
                ChunkVectorRepository.toVectorLiteral(questionEmbedding),
                answer,
                citationsJson == null || citationsJson.isBlank() ? "[]" : citationsJson,
                grounded);
    }

    public void recordHit(Long id) {
        jdbcTemplate.update(
                "UPDATE qa_cache SET hit_count = hit_count + 1, last_hit_at = NOW() WHERE id = ?",
                id);
    }

    /** 按最后活动时间清理；命中过的行会顺延，避免常用缓存被误删。 */
    public int deleteOlderThan(int days) {
        return jdbcTemplate.update(
                "DELETE FROM qa_cache WHERE COALESCE(last_hit_at, created_at) < NOW() - CAST(? AS interval)",
                days + " days");
    }

    private static final RowMapper<CacheRow> ROW_MAPPER = (rs, rowNum) -> new CacheRow(
            rs.getLong("id"),
            rs.getString("question_text"),
            rs.getString("answer"),
            rs.getString("citations"),
            rs.getBoolean("grounded"),
            rs.getDouble("score"));
}
