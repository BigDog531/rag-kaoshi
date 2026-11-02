package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.repository.ChatMessageJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.web.dto.ChatMessageHistoryResponse;
import com.kaoyan.ragqa.web.dto.ChatSessionSummaryResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 会话历史只读服务：会话列表按知识库过滤并倒序，消息按时间升序。
 * 单用户课程项目不做跨用户隔离；知识库被删后 chat_session.knowledge_base_id 可能为 NULL，
 * 因此消息接口只校验会话存在，不再校验库归属。
 */
@Service
public class ChatHistoryService {

    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 50;

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final ChatSessionRepository chatSessionRepository;
    private final ChatSessionJdbcRepository chatSessionJdbcRepository;
    private final ChatMessageJdbcRepository chatMessageJdbcRepository;

    public ChatHistoryService(KnowledgeBaseRepository knowledgeBaseRepository,
                              ChatSessionRepository chatSessionRepository,
                              ChatSessionJdbcRepository chatSessionJdbcRepository,
                              ChatMessageJdbcRepository chatMessageJdbcRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.chatSessionRepository = chatSessionRepository;
        this.chatSessionJdbcRepository = chatSessionJdbcRepository;
        this.chatMessageJdbcRepository = chatMessageJdbcRepository;
    }

    @Transactional(readOnly = true)
    public List<ChatSessionSummaryResponse> listSessions(Long knowledgeBaseId, Integer limit) {
        if (!knowledgeBaseRepository.existsById(knowledgeBaseId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "知识库不存在: " + knowledgeBaseId);
        }
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > MAX_LIMIT) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit 必须在 1.." + MAX_LIMIT + " 之间");
        }
        return chatSessionJdbcRepository.listByKnowledgeBase(knowledgeBaseId, size).stream()
                .map(summary -> new ChatSessionSummaryResponse(
                        summary.sessionId(), summary.title(), summary.createdAt(),
                        summary.messageCount()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ChatMessageHistoryResponse> listMessages(Long sessionId) {
        if (!chatSessionRepository.existsById(sessionId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "会话不存在: " + sessionId);
        }
        return chatMessageJdbcRepository.findBySessionId(sessionId).stream()
                .map(message -> new ChatMessageHistoryResponse(
                        message.id(), message.role(), message.content(), message.error(),
                        CitationSupport.parseCitations(message.citedChunksJson()),
                        message.createdAt()))
                .toList();
    }

    /** 删除会话：消息随外键 CASCADE 一起删，属于写操作，控制器负责口令校验。 */
    @Transactional
    public void deleteSession(Long sessionId) {
        if (!chatSessionRepository.existsById(sessionId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "会话不存在: " + sessionId);
        }
        chatSessionRepository.deleteById(sessionId);
    }
}
