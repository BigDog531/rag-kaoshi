package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.entity.enums.MessageRole;
import com.kaoyan.ragqa.repository.ChatMessageJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.web.dto.ChatMessageHistoryResponse;
import com.kaoyan.ragqa.web.dto.ChatSessionSummaryResponse;
import com.kaoyan.ragqa.web.dto.CitationResponse;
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
    static final int MAX_OFFSET = 100_000;
    static final int MAX_SEARCH_CHARS = 100;
    static final int MAX_TITLE_CHARS = 100;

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
        return listSessions(knowledgeBaseId, userId, limit, null, null);
    }

    /** 会话列表：limit 分页 + offset 加载更多 + q 对标题和消息正文做简单模糊搜索。 */
    @Transactional(readOnly = true)
    public List<ChatSessionSummaryResponse> listSessions(Long knowledgeBaseId, Long userId,
                                                         Integer limit, Integer offset, String query) {
        accessService.requireOwnedKbExists(knowledgeBaseId, userId);
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > MAX_LIMIT) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit 必须在 1.." + MAX_LIMIT + " 之间");
        }
        int start = offset == null ? 0 : offset;
        if (start < 0 || start > MAX_OFFSET) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "offset 必须在 0.." + MAX_OFFSET + " 之间");
        }
        String keyword = query == null ? "" : query.strip();
        if (keyword.length() > MAX_SEARCH_CHARS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "搜索词最多 " + MAX_SEARCH_CHARS + " 字");
        }
        return chatSessionJdbcRepository
                .listByKnowledgeBase(knowledgeBaseId, userId, size, start,
                        keyword.isEmpty() ? null : keyword).stream()
                .map(ChatHistoryService::toSummary)
                .toList();
    }

    /** 重命名会话：只改标题，不改归属、消息与创建时间；越权 404。 */
    @Transactional
    public ChatSessionSummaryResponse renameSession(Long sessionId, Long userId, String title) {
        ChatSession session = accessService.requireOwnedSession(sessionId, userId);
        String normalized = title == null ? "" : title.strip();
        if (normalized.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "会话标题不能为空");
        }
        if (normalized.length() > MAX_TITLE_CHARS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "会话标题最多 " + MAX_TITLE_CHARS + " 字");
        }
        session.setTitle(normalized);
        chatSessionRepository.saveAndFlush(session);
        return chatSessionJdbcRepository.findSummary(sessionId, userId)
                .map(ChatHistoryService::toSummary)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "资源不存在"));
    }

    private static ChatSessionSummaryResponse toSummary(ChatSessionJdbcRepository.SessionSummary summary) {
        return new ChatSessionSummaryResponse(
                summary.sessionId(), summary.title(), summary.createdAt(),
                summary.updatedAt(), summary.messageCount());
    }

    @Transactional(readOnly = true)
    public List<ChatMessageHistoryResponse> listMessages(Long sessionId, Long userId) {
        accessService.requireOwnedSession(sessionId, userId);
        return chatMessageJdbcRepository.findBySessionId(sessionId).stream()
                .map(ChatHistoryService::toMessageHistory)
                .toList();
    }

    /**
     * D101：旧消息回读时复用 D97 的同一口径。
     * 修复前落库的「正文自述未覆盖、却挂着检索引用」回答，刷新会话不应再把无关引用摆出来；
     * 只影响读出来的引用列表，不改数据库里的原文，也不碰生成失败（error=true）的占位消息。
     */
    private static ChatMessageHistoryResponse toMessageHistory(
            ChatMessageJdbcRepository.StoredMessageDetail message) {
        List<CitationResponse> citations = CitationSupport.parseCitations(message.citedChunksJson());
        String content = message.content();
        boolean assistantAnswer = MessageRole.ASSISTANT.name().equalsIgnoreCase(message.role())
                && !message.error();
        if (assistantAnswer && !citations.isEmpty()
                && CitationSupport.declaresNotCovered(content, citations.size())) {
            // 旧消息按当前 grounded=false 口径重放：清引用、去行内 [n]、补免责声明（已有则不重复）
            content = CitationSupport.cleanAnswer(content, false, 0).content();
            citations = List.of();
        }
        return new ChatMessageHistoryResponse(
                message.id(), message.role(), content, message.error(),
                citations, message.createdAt());
    }

    /** 删除会话：消息随外键 CASCADE 一起删；只能删自己的会话。 */
    @Transactional
    public void deleteSession(Long sessionId, Long userId) {
        accessService.requireOwnedSession(sessionId, userId);
        chatSessionRepository.deleteById(sessionId);
    }
}
