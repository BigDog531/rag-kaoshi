package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.service.chunk.PreambleChunks;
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
 *
 * 说明块剔除（D115）：资料开头的 `>` 说明块（适用 / 标注规则 / 已覆盖 / 待补充 / 用途）
 * 不是知识点却会在「是什么」类问题上拿高分，三条检索路径（向量 top-K、词面兜底、邻居扩展）
 * 统一在内存里按 {@link PreambleChunks#isPreamble(String)} 剔除；SQL 多取
 * {@value #PREAMBLE_OVERFETCH} 条候选补位，保证剔除后仍凑得满 Top-K。
 */
@Repository
public class ChunkVectorRepository {

    /** 剔除说明块后补位用的超额候选数：单库最多 29 篇资料，说明块通常不超过 10 个。 */
    private static final int PREAMBLE_OVERFETCH = 10;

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

    /**
     * 词面兜底 SQL 的公共部分：与 SEARCH_SQL 同一过滤口径（同库、INDEXED、有向量），
     * 只把「按向量排序取前 N」换成「先按术语 ILIKE 命中、再按向量距离排序」。
     * 距离仍然用已存的 embedding 现算，所以返回的 score 与向量路径同口径，可直接比较。
     */
    private static final String TERM_SEARCH_PREFIX = """
            SELECT c.id, c.document_id, c.chunk_index, d.file_name, c.raw_text,
                   c.embedding <=> CAST(? AS vector) AS distance
            FROM chunk c
            JOIN document d ON d.id = c.document_id
            WHERE c.knowledge_base_id = ?
              AND d.status = 'INDEXED'
              AND c.embedding IS NOT NULL
              AND (
            """;

    private final JdbcTemplate jdbcTemplate;

    public ChunkVectorRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 词面兜底候选：只取原文里出现任一术语的块，按对当前问题的余弦距离排序。
     *
     * 为什么要这条路径（D109）：块文本开头带章节标题路径，同文档的块共享这段前缀，
     * 向量分数会挤在一起；问题里不带领域词时，真正讲该术语的块反而进不了 Top-K。
     * 术语在原文里一定原样出现，用 ILIKE 先把这批块捞出来，才谈得上排序。
     *
     * @param terms 术语列表，调用方负责抽词与去重；空列表直接返回空，不发 SQL
     */
    public List<VectorMatch> searchByTerms(Long knowledgeBaseId, float[] queryVector,
                                           List<String> terms, int limit) {
        if (terms == null || terms.isEmpty() || limit <= 0) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(TERM_SEARCH_PREFIX.length() + terms.size() * 48);
        sql.append(TERM_SEARCH_PREFIX);
        List<Object> args = new ArrayList<>(3 + terms.size());
        args.add(toVectorLiteral(queryVector));
        args.add(knowledgeBaseId);
        for (int i = 0; i < terms.size(); i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("c.raw_text ILIKE ? ESCAPE '\\'");
            args.add("%" + escapeLike(terms.get(i)) + "%");
        }
        sql.append(") ORDER BY distance LIMIT ?");
        args.add(limit + PREAMBLE_OVERFETCH);
        return excludePreamble(jdbcTemplate.query(sql.toString(), MATCH_MAPPER, args.toArray()), limit);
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

    /** 按知识库过滤 + 余弦距离升序取前 limit 条（不含说明块）；只有已完成入库（INDEXED）的文档参与。 */
    public List<VectorMatch> search(Long knowledgeBaseId, float[] queryVector, int limit) {
        String literal = toVectorLiteral(queryVector);
        List<VectorMatch> rows = jdbcTemplate.query(
                SEARCH_SQL, MATCH_MAPPER, literal, knowledgeBaseId, limit + PREAMBLE_OVERFETCH);
        return excludePreamble(rows, limit);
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
        return jdbcTemplate.query(sql.toString(), MATCH_MAPPER, args.toArray()).stream()
                .filter(match -> !PreambleChunks.isPreamble(match.text()))
                .toList();
    }

    /** 剔除说明块并截到 limit 条；调用方 SQL 已按相似度排好序，这里只做筛选与收敛。 */
    private static List<VectorMatch> excludePreamble(List<VectorMatch> rows, int limit) {
        return rows.stream()
                .filter(match -> !PreambleChunks.isPreamble(match.text()))
                .limit(limit)
                .toList();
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

    /**
     * ILIKE 通配符转义：术语里的 % _ \ 按字面匹配。
     * 不转义的话，用户问「100% 利用率」这类问题会把 % 当通配符，检索范围被悄悄放大。
     */
    private static String escapeLike(String term) {
        return term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** float[] → pgvector 文本字面量 [v0,v1,...]；非有限值直接拒绝，不静默写坏数据。 */
    static String toVectorLiteral(float[] vector) {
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
