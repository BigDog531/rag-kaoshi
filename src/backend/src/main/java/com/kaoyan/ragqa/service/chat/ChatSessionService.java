package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.config.ChatProperties;
import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.entity.enums.MessageRole;
import com.kaoyan.ragqa.repository.ChatMessageJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.service.llm.ChatTurn;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 会话与消息的读写边界：
 *  - 会话（无 JSONB）走 JPA；
 *  - 消息（cited_chunks 是 JSONB）走 JdbcTemplate，见 ChatMessageJdbcRepository 注释。
 * 历史必须在保存“本次问题”之前读取，否则当前问题会被当成历史重复注入。
 */
@Service
public class ChatSessionService {

    private static final int TITLE_MAX_CHARS = 50;

    private final ChatSessionRepository chatSessionRepository;
    private final ChatMessageJdbcRepository chatMessageRepository;
    private final ChatProperties properties;

    public ChatSessionService(ChatSessionRepository chatSessionRepository,
                              ChatMessageJdbcRepository chatMessageRepository,
                              ChatProperties properties) {
        this.chatSessionRepository = chatSessionRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.properties = properties;
    }

    @Transactional
    public Long createSession(Long knowledgeBaseId, Long userId, String question) {
        ChatSession session = new ChatSession(userId, knowledgeBaseId, autoTitle(question));
        return chatSessionRepository.saveAndFlush(session).getId();
    }

    @Transactional(readOnly = true)
    public ChatSession requireSession(Long sessionId, Long knowledgeBaseId, Long userId) {
        ChatSession session = chatSessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "资源不存在"));
        if (session.getKnowledgeBaseId() == null
                || !session.getKnowledgeBaseId().equals(knowledgeBaseId)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "该会话不属于当前知识库");
        }
        return session;
    }

    /** 最近 N 条，按时间升序；再按字符预算从最新往旧截断，避免长会话撑爆 Prompt。 */
    public List<ChatTurn> loadHistory(Long sessionId) {
        int maxMessages = properties.historyMaxMessages();
        int maxChars = properties.historyMaxChars();
        if (maxMessages <= 0 || maxChars <= 0) {
            return List.of();
        }
        List<ChatMessageJdbcRepository.StoredMessage> recent =
                chatMessageRepository.findRecent(sessionId, maxMessages);
        List<ChatTurn> selected = new ArrayList<>();
        int used = 0;
        for (int i = recent.size() - 1; i >= 0; i--) {
            ChatMessageJdbcRepository.StoredMessage message = recent.get(i);
            int length = message.content() == null ? 0 : message.content().length();
            // 至少保留最新一条；其余按预算截断
            if (!selected.isEmpty() && used + length > maxChars) {
                break;
            }
            selected.add(new ChatTurn(roleToLlm(message.role()), message.content()));
            used += length;
        }
        Collections.reverse(selected);
        return List.copyOf(selected);
    }

    @Transactional
    public Long saveUserMessage(Long sessionId, String content) {
        return chatMessageRepository.insert(sessionId, MessageRole.USER, content, "[]");
    }

    @Transactional
    public Long saveAssistantMessage(Long sessionId, String content, String citedChunksJson) {
        return chatMessageRepository.insert(
                sessionId, MessageRole.ASSISTANT, content, citedChunksJson);
    }

    /** 生成失败留痕：内容即错误文案，error=true，多轮上下文不会再读它。 */
    @Transactional
    public Long saveAssistantError(Long sessionId, String errorMessage) {
        return chatMessageRepository.insert(
                sessionId, MessageRole.ASSISTANT, errorMessage, "[]", true);
    }

    /**
     * 新会话的初始标题：首问截断 50 字。D112 之后它只作为「占位标题」存在，
     * 首轮回答完成会被 ChatTitleService 换成 6–12 字的概括标题；
     * 用户手动重命名过（标题不再等于它）时不再自动覆盖。
     */
    static String autoTitle(String question) {
        String trimmed = question == null ? "" : question.strip();
        return trimmed.length() <= TITLE_MAX_CHARS
                ? trimmed : trimmed.substring(0, TITLE_MAX_CHARS);
    }

    private static String roleToLlm(String role) {
        return switch (role) {
            case "USER" -> "user";
            case "ASSISTANT" -> "assistant";
            default -> throw new IllegalStateException("未知的消息角色: " + role);
        };
    }
}
