package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.repository.ChatMessageJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.web.dto.ChatMessageHistoryResponse;
import com.kaoyan.ragqa.web.dto.ChatSessionSummaryResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 会话历史只读服务：会话列表按知识库过滤并倒序，消息按时间升序。
 * 会话归属由 chat_session.user_id 独立校验：知识库被删后 knowledge_base_id 可能为 NULL，
 * 不能再靠“库存在”来证明“会话属于你”。
 */
@Service
public class ChatHistoryService {

    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 50;

    private final ChatSessionRepository chatSessionRepository;
    private final ChatSessionJdbcRepository chatSessionJdbcRepository;
    private final ChatMessageJdbcRepository chatMessageJdbcRepository;
    private final KnowledgeBaseAccessService accessService;

    public ChatHistoryService(ChatSessionRepository chatSessionRepository,
                              ChatSessionJdbcRepository chatSessionJdbcRepository,
                              ChatMessageJdbcRepository chatMessageJdbcRepository,
                              KnowledgeBaseAccessService accessService) {
        this.chatSessionRepository = chatSessionRepository;
        this.chatSessionJdbcRepository = chatSessionJdbcRepository;
        this.chatMessageJdbcRepository = chatMessageJdbcRepository;
        this.accessService = accessService;
    }

    @Transactional(readOnly = true)
    public List<ChatSessionSummaryResponse> listSessions(Long knowledgeBaseId, Long userId, Integer limit) {
        accessService.requireOwnedKbExists(knowledgeBaseId, userId);
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > MAX_LIMIT) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit 必须在 1.." + MAX_LIMIT + " 之间");
        }
        return chatSessionJdbcRepository.listByKnowledgeBase(knowledgeBaseId, userId, size).stream()
                .map(summary -> new ChatSessionSummaryResponse(
                        summary.sessionId(), summary.title(), summary.createdAt(),
                        summary.messageCount()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ChatMessageHistoryResponse> listMessages(Long sessionId, Long userId) {
        accessService.requireOwnedSession(sessionId, userId);
        return chatMessageJdbcRepository.findBySessionId(sessionId).stream()
                .map(message -> new ChatMessageHistoryResponse(
                        message.id(), message.role(), message.content(), message.error(),
                        CitationSupport.parseCitations(message.citedChunksJson()),
                        message.createdAt()))
                .toList();
    }

    /** 删除会话：消息随外键 CASCADE 一起删；只能删自己的会话。 */
    @Transactional
    public void deleteSession(Long sessionId, Long userId) {
        accessService.requireOwnedSession(sessionId, userId);
        chatSessionRepository.deleteById(sessionId);
    }
}
