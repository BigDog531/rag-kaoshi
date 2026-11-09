package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.entity.enums.MessageRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 消息持久化集成测试：真实 PostgreSQL + JSONB。
 * 重点验证“JdbcTemplate + CAST(? AS jsonb)”写路径，而不是只回读普通列。
 */
@SpringBootTest
@Transactional
class ChatMessageJdbcRepositoryTest {

    @Autowired
    private ChatMessageJdbcRepository repository;

    @Autowired
    private ChatSessionRepository chatSessionRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void storesUserAndAssistantMessagesWithJsonbCitations() {
        long sessionId = createSession();
        long userId = repository.insert(sessionId, MessageRole.USER, "CSMA/CD 是什么", "[]");
        String cited = """
                [{"index":1,"chunkId":1001,"documentId":247,"fileName":"408-计算机网络.md",
                  "text":"片段","score":0.75}]""";
        long assistantId = repository.insert(sessionId, MessageRole.ASSISTANT, "见 [1]", cited);

        assertThat(userId).isPositive();
        assertThat(assistantId).isGreaterThan(userId);

        String chunkId = jdbcTemplate.queryForObject(
                "SELECT cited_chunks->0->>'chunkId' FROM chat_message WHERE id = ?",
                String.class, assistantId);
        assertThat(chunkId).isEqualTo("1001");
        String roles = jdbcTemplate.queryForObject(
                "SELECT string_agg(role, ',' ORDER BY id) FROM chat_message WHERE session_id = ?",
                String.class, sessionId);
        assertThat(roles).isEqualTo("USER,ASSISTANT");
    }

    @Test
    void errorMessagesAreFlaggedAndSkippedByFindRecent() {
        long sessionId = createSession();
        repository.insert(sessionId, MessageRole.USER, "第一问", "[]");
        repository.insert(sessionId, MessageRole.ASSISTANT,
                "生成失败：启用大模型必须配置 LLM_API_KEY", "[]", true);

        // 错误文案不参与多轮上下文，否则下一轮 Prompt 会把报错当助手回答再喂给模型
        List<ChatMessageJdbcRepository.StoredMessage> recent =
                repository.findRecent(sessionId, 10);
        assertThat(recent)
                .extracting(ChatMessageJdbcRepository.StoredMessage::content)
                .containsExactly("第一问");

        // 但历史回放要保留：用户刷新后仍能看到“这次生成失败了”
        List<ChatMessageJdbcRepository.StoredMessageDetail> details =
                repository.findBySessionId(sessionId);
        assertThat(details).extracting(ChatMessageJdbcRepository.StoredMessageDetail::error)
                .containsExactly(false, true);
        assertThat(details)
                .extracting(ChatMessageJdbcRepository.StoredMessageDetail::content)
                .containsExactly("第一问", "生成失败：启用大模型必须配置 LLM_API_KEY");
    }

    @Test
    void findRecentReturnsLastMessagesInAscendingOrder() {
        long sessionId = createSession();
        repository.insert(sessionId, MessageRole.USER, "问题一", "[]");
        repository.insert(sessionId, MessageRole.ASSISTANT, "回答一", "[]");
        repository.insert(sessionId, MessageRole.USER, "问题二", "[]");
        repository.insert(sessionId, MessageRole.ASSISTANT, "回答二", "[]");

        List<ChatMessageJdbcRepository.StoredMessage> recent =
                repository.findRecent(sessionId, 3);

        assertThat(recent).extracting(ChatMessageJdbcRepository.StoredMessage::content)
                .containsExactly("回答一", "问题二", "回答二");
    }

    @Test
    void findRecentDoesNotMixSessions() {
        long first = createSession();
        long second = createSession();
        repository.insert(first, MessageRole.USER, "只属于会话一", "[]");
        repository.insert(second, MessageRole.USER, "只属于会话二", "[]");

        assertThat(repository.findRecent(first, 10))
                .extracting(ChatMessageJdbcRepository.StoredMessage::content)
                .containsExactly("只属于会话一");
    }

    @Test
    void blankCitationJsonFallsBackToEmptyArray() {
        long sessionId = createSession();
        long id = repository.insert(sessionId, MessageRole.ASSISTANT, "无出处", " ");

        String arrayLength = jdbcTemplate.queryForObject(
                "SELECT jsonb_array_length(cited_chunks)::text FROM chat_message WHERE id = ?",
                String.class, id);
        assertThat(arrayLength).isEqualTo("0");
    }

    @Test
    void findBySessionIdReturnsDetailsInAscendingOrder() {
        long sessionId = createSession();
        repository.insert(sessionId, MessageRole.USER, "问题一", "[]");
        repository.insert(sessionId, MessageRole.ASSISTANT, "回答一", "[]");
        repository.insert(sessionId, MessageRole.USER, "问题二", "[]");

        List<ChatMessageJdbcRepository.StoredMessageDetail> details =
                repository.findBySessionId(sessionId);

        assertThat(details).extracting(ChatMessageJdbcRepository.StoredMessageDetail::content)
                .containsExactly("问题一", "回答一", "问题二");
        assertThat(details).extracting(ChatMessageJdbcRepository.StoredMessageDetail::role)
                .containsExactly("USER", "ASSISTANT", "USER");
        assertThat(details).allSatisfy(detail -> {
            assertThat(detail.id()).isPositive();
            assertThat(detail.createdAt()).isNotNull();
        });
    }

    @Test
    void findBySessionIdKeepsRawCitationJson() {
        long sessionId = createSession();
        String cited = """
                [{"index":1,"chunkId":1001,"documentId":247,"fileName":"408-计算机网络.md",
                  "text":"片段","score":0.75}]""";
        repository.insert(sessionId, MessageRole.ASSISTANT, "见 [1]", cited);

        List<ChatMessageJdbcRepository.StoredMessageDetail> details =
                repository.findBySessionId(sessionId);

        assertThat(details).hasSize(1);
        assertThat(details.get(0).citedChunksJson())
                .contains("\"chunkId\"")
                .contains("\"score\"");
    }

    @Test
    void findBySessionIdReturnsEmptyForUnknownSession() {
        assertThat(repository.findBySessionId(999_999L)).isEmpty();
    }

    private long createSession() {
        return chatSessionRepository.saveAndFlush(
                new ChatSession(1L, 1L, "F7-" + UUID.randomUUID())).getId();
    }
}
