package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.enums.MessageRole;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 聊天消息读写：只碰 chat_message，不映射 JPA 实体。
 *
 * why：cited_chunks 是 PostgreSQL JSONB，而 ChatMessage 实体把它映射成普通 String；
 * Hibernate 7 的 JSON 类型映射依赖额外的 format mapper（本项目主序列化是 Jackson 3），
 * 直接走 ORM 存在运行时不匹配风险。与 F5 的 ChunkVectorRepository 一样，
 * 用 native SQL + CAST(? AS jsonb) 完成写入，历史读取只取 role/content，不碰 JSONB。
 */
@Repository
public class ChatMessageJdbcRepository {

    public record StoredMessage(String role, String content) {
    }

    /** 历史消息需要 id / 时间 / 原始 JSONB 文本 + 是否生成失败，供上层解析成结构体。 */
    public record StoredMessageDetail(
            Long id, String role, String content, String citedChunksJson,
            boolean error, Instant createdAt) {
    }

    private static final String INSERT_SQL = """
            INSERT INTO chat_message(session_id, role, content, cited_chunks, error)
            VALUES (?, ?, ?, CAST(? AS jsonb), ?)
            RETURNING id
            """;

    /** created_at 可能同秒，再用 id 兜底保证顺序稳定；error=true 的错误文案不进多轮上下文。 */
    private static final String RECENT_SQL = """
            SELECT role, content
            FROM chat_message
            WHERE session_id = ? AND error = FALSE
            ORDER BY created_at DESC, id DESC
            LIMIT ?
            """;

    /** 历史消息按时间升序；created_at 可能同秒，再用 id 保证稳定。 */
    private static final String MESSAGES_SQL = """
            SELECT id, role, content, cited_chunks::text AS cited_chunks, error, created_at
            FROM chat_message
            WHERE session_id = ?
            ORDER BY created_at ASC, id ASC
            """;

    private final JdbcTemplate jdbcTemplate;

    public ChatMessageJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long insert(Long sessionId, MessageRole role, String content, String citedChunksJson) {
        return insert(sessionId, role, content, citedChunksJson, false);
    }

    /** error=true 表示这是一条“生成失败”的占位消息，内容本身就是错误文案。 */
    public long insert(Long sessionId, MessageRole role, String content,
                       String citedChunksJson, boolean error) {
        String json = citedChunksJson == null || citedChunksJson.isBlank()
                ? "[]" : citedChunksJson;
        Long id = jdbcTemplate.queryForObject(
                INSERT_SQL, Long.class, sessionId, role.name(), content, json, error);
        if (id == null) {
            throw new IllegalStateException("聊天消息写入后未返回 id");
        }
        return id;
    }

    /** 返回按时间升序（旧 → 新）的最近 limit 条；limit<=0 直接空数组。 */
    public List<StoredMessage> findRecent(Long sessionId, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<StoredMessage> recent = jdbcTemplate.query(RECENT_SQL,
                (rs, rowNum) -> new StoredMessage(rs.getString("role"), rs.getString("content")),
                sessionId, limit);
        List<StoredMessage> ascending = new ArrayList<>(recent);
        java.util.Collections.reverse(ascending);
        return ascending;
    }

    public List<StoredMessageDetail> findBySessionId(Long sessionId) {
        return jdbcTemplate.query(MESSAGES_SQL,
                (rs, rowNum) -> new StoredMessageDetail(
                        rs.getLong("id"),
                        rs.getString("role"),
                        rs.getString("content"),
                        rs.getString("cited_chunks"),
                        rs.getBoolean("error"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()),
                sessionId);
    }

    /**
     * 会话里的消息条数。自动标题只在「首轮问答刚结束」时生成（此时恰好 1 条提问 + 1 条回答），
     * 用它做幂等判断，避免每轮都重复调模型。
     */
    public long countBySessionId(Long sessionId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM chat_message WHERE session_id = ?", Long.class, sessionId);
        return count == null ? 0 : count;
    }
}
