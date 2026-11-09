package com.kaoyan.ragqa.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 会话列表查询：一次 SQL 完成“按知识库过滤 + 消息数聚合”，避免逐会话查消息的 N+1。
 * 只读，写入仍走 ChatSessionRepository（JPA）。
 */
@Repository
public class ChatSessionJdbcRepository {

    public record SessionSummary(Long sessionId, String title, Instant createdAt, long messageCount) {
    }

    private static final String LIST_SQL = """
            SELECT s.id, s.title, s.created_at, COUNT(m.id) AS message_count
            FROM chat_session s
            LEFT JOIN chat_message m ON m.session_id = s.id
            WHERE s.knowledge_base_id = ? AND s.user_id = ?
            GROUP BY s.id, s.title, s.created_at
            ORDER BY s.created_at DESC, s.id DESC
            LIMIT ?
            """;

    /** 删库时连带清会话：chat_session 外键是 SET NULL，不主动删会留下查不到的孤儿会话。 */
    private static final String DELETE_BY_KB_SQL = """
            DELETE FROM chat_session WHERE knowledge_base_id = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public ChatSessionJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public int deleteByKnowledgeBaseId(Long knowledgeBaseId) {
        return jdbcTemplate.update(DELETE_BY_KB_SQL, knowledgeBaseId);
    }

    public List<SessionSummary> listByKnowledgeBase(Long knowledgeBaseId, Long userId, int limit) {
        return jdbcTemplate.query(LIST_SQL,
                (rs, rowNum) -> new SessionSummary(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getLong("message_count")),
                knowledgeBaseId, userId, limit);
    }
}
