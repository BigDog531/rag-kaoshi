package com.kaoyan.ragqa.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 会话列表查询：一次 SQL 完成“按知识库过滤 + 消息数聚合 + 最近更新时间”，避免逐会话查消息的 N+1。
 * 搜索直接在标题和消息内容上做 ILIKE 模糊匹配（转义 % _ \），个人数据量下足够，不引入全文索引。
 * 只读，写入仍走 ChatSessionRepository（JPA）。
 */
@Repository
public class ChatSessionJdbcRepository {

    public record SessionSummary(
            Long sessionId, String title, Instant createdAt, Instant updatedAt, long messageCount) {
    }

    private static final String SUMMARY_SELECT = """
            SELECT s.id, s.title, s.created_at,
                   GREATEST(s.created_at, COALESCE(MAX(m.created_at), s.created_at)) AS updated_at,
                   COUNT(m.id) AS message_count
            FROM chat_session s
            LEFT JOIN chat_message m ON m.session_id = s.id
            WHERE s.knowledge_base_id = ? AND s.user_id = ?
            """;

    private static final String SUMMARY_GROUP_ORDER = """
            GROUP BY s.id, s.title, s.created_at
            ORDER BY updated_at DESC, s.id DESC
            """;

    private static final String SEARCH_CONDITION = """
            AND (s.title ILIKE ? ESCAPE '\\'
                 OR EXISTS (
                     SELECT 1 FROM chat_message sm
                     WHERE sm.session_id = s.id AND sm.error = FALSE AND sm.content ILIKE ? ESCAPE '\\'
                 ))
            """;

    private static final String FIND_ONE_SQL = """
            SELECT s.id, s.title, s.created_at,
                   GREATEST(s.created_at, COALESCE(MAX(m.created_at), s.created_at)) AS updated_at,
                   COUNT(m.id) AS message_count
            FROM chat_session s
            LEFT JOIN chat_message m ON m.session_id = s.id
            WHERE s.id = ? AND s.user_id = ?
            GROUP BY s.id, s.title, s.created_at
            """;

    /** 删库时连带清会话：chat_session 外键是 SET NULL，不主动删会留下查不到的孤儿会话。 */
    private static final String DELETE_BY_KB_SQL = """
            DELETE FROM chat_session WHERE knowledge_base_id = ?
            """;

    private static final RowMapper<SessionSummary> MAPPER = (rs, rowNum) -> new SessionSummary(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
            rs.getLong("message_count"));

    private final JdbcTemplate jdbcTemplate;

    public ChatSessionJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public int deleteByKnowledgeBaseId(Long knowledgeBaseId) {
        return jdbcTemplate.update(DELETE_BY_KB_SQL, knowledgeBaseId);
    }

    public List<SessionSummary> listByKnowledgeBase(Long knowledgeBaseId, Long userId, int limit) {
        return listByKnowledgeBase(knowledgeBaseId, userId, limit, 0, null);
    }

    /** 分页 + 可选模糊搜索（标题或消息正文，排除错误占位消息）。 */
    public List<SessionSummary> listByKnowledgeBase(Long knowledgeBaseId, Long userId,
                                                    int limit, int offset, String query) {
        boolean hasQuery = query != null && !query.isBlank();
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT);
        List<Object> args = new ArrayList<>();
        args.add(knowledgeBaseId);
        args.add(userId);
        if (hasQuery) {
            sql.append(SEARCH_CONDITION);
            String pattern = likePattern(query.strip());
            args.add(pattern);
            args.add(pattern);
        }
        sql.append(SUMMARY_GROUP_ORDER).append(" LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbcTemplate.query(sql.toString(), MAPPER, args.toArray());
    }

    public Optional<SessionSummary> findSummary(Long sessionId, Long userId) {
        return jdbcTemplate.query(FIND_ONE_SQL, MAPPER, sessionId, userId)
                .stream().findFirst();
    }

    private static String likePattern(String query) {
        String escaped = query
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
