package com.kaoyan.ragqa.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本块向量读写：只碰 chunk.embedding 列，不映射到 JPA 实体。
 *
 * 关键：Hibernate 不原生支持 pgvector 的 vector(512)，F5 用 native SQL + CAST(? AS vector)
 * 完成批量写入与检索，避免引入 pgvector-java / Hibernate UserType。
 * 检索 SQL 强制带 knowledge_base_id 过滤，防止多知识库串库。
 */
@Repository
public class ChunkVectorRepository {

    /** 检索命中的片段：文本、来源与相似度。向量本身不出数据库。 */
    public record VectorMatch(
            Long chunkId,
            Long documentId,
            int chunkIndex,
            String fileName,
            String text,
            double score) {
    }

    /** 相邻块查询的区间：同一文档内 [from, to] 闭区间。 */
    public record NeighborRange(Long documentId, int from, int to) {
    }

    private static final String SEARCH_SQL = """
            SELECT c.id, c.document_id, c.chunk_index, d.file_name, c.raw_text,
                   c.embedding <=> CAST(? AS vector) AS distance
            FROM chunk c
            JOIN document d ON d.id = c.document_id
            WHERE c.knowledge_base_id = ?
              AND d.status = 'INDEXED'
              AND c.embedding IS NOT NULL
            ORDER BY distance
            LIMIT ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public ChunkVectorRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 批量写向量：一次网络往返更新一批块。 */
    public int[] writeEmbeddings(List<Long> chunkIds, List<float[]> vectors) {
        if (chunkIds.size() != vectors.size()) {
            throw new IllegalArgumentException("块 ID 与向量数量不一致");
        }
        if (chunkIds.isEmpty()) {
            return new int[0];
        }
        List<Object[]> batchArgs = new ArrayList<>(chunkIds.size());
        for (int i = 0; i < chunkIds.size(); i++) {
            batchArgs.add(new Object[]{toVectorLiteral(vectors.get(i)), chunkIds.get(i)});
        }
        return jdbcTemplate.batchUpdate(
                "UPDATE chunk SET embedding = CAST(? AS vector) WHERE id = ?", batchArgs);
    }

    /** 按知识库过滤 + 余弦距离升序取前 limit 条；只有已完成入库（INDEXED）的文档参与。 */
    public List<VectorMatch> search(Long knowledgeBaseId, float[] queryVector, int limit) {
        String literal = toVectorLiteral(queryVector);
        return jdbcTemplate.query(SEARCH_SQL, MATCH_MAPPER, literal, knowledgeBaseId, limit);
    }

    /**
     * 按「文档 + 块序号区间」批量取相邻块，并算出它们对当前问题的真实相似度。
     * 走的是 document_id / chunk_index 普通索引，不需要重建向量索引；
     * 相似度是顺带用已存的 embedding 算的，不做阈值过滤——扩展块天然会比命中块低分。
     */
    public List<VectorMatch> findAdjacent(Long knowledgeBaseId, float[] queryVector,
                                          List<NeighborRange> ranges) {
        if (ranges == null || ranges.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(256 + ranges.size() * 64);
        sql.append("""
                SELECT c.id, c.document_id, c.chunk_index, d.file_name, c.raw_text,
                       c.embedding <=> CAST(? AS vector) AS distance
                FROM chunk c
                JOIN document d ON d.id = c.document_id
                WHERE c.knowledge_base_id = ?
                  AND d.status = 'INDEXED'
                  AND c.embedding IS NOT NULL
                  AND (
                """);
        List<Object> args = new ArrayList<>(2 + ranges.size() * 3);
        args.add(toVectorLiteral(queryVector));
        args.add(knowledgeBaseId);
        for (int i = 0; i < ranges.size(); i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("(c.document_id = ? AND c.chunk_index BETWEEN ? AND ?)");
            NeighborRange range = ranges.get(i);
            args.add(range.documentId());
            args.add(range.from());
            args.add(range.to());
        }
        sql.append(')');
        return jdbcTemplate.query(sql.toString(), MATCH_MAPPER, args.toArray());
    }

    private static final RowMapper<VectorMatch> MATCH_MAPPER = (rs, rowNum) -> new VectorMatch(
            rs.getLong("id"),
            rs.getLong("document_id"),
            rs.getInt("chunk_index"),
            rs.getString("file_name"),
            rs.getString("raw_text"),
            1.0 - rs.getDouble("distance"));

    public long countEmbeddedByDocumentId(Long documentId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM chunk WHERE document_id = ? AND embedding IS NOT NULL",
                Long.class, documentId);
        return count == null ? 0 : count;
    }

    /** float[] → pgvector 文本字面量 [v0,v1,...]；非有限值直接拒绝，不静默写坏数据。 */
    private static String toVectorLiteral(float[] vector) {
        if (vector == null || vector.length == 0) {
            throw new IllegalArgumentException("向量不能为空");
        }
        StringBuilder literal = new StringBuilder(vector.length * 12 + 2);
        literal.append('[');
        for (int i = 0; i < vector.length; i++) {
            float value = vector[i];
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("向量第 " + (i + 1) + " 维不是有限数");
            }
            if (i > 0) {
                literal.append(',');
            }
            literal.append(Float.toString(value));
        }
        literal.append(']');
        return literal.toString();
    }
}
