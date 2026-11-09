package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.config.ChatProperties;
import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.service.llm.ChatModel;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.ChatTurn;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.retrieval.VectorSearchService;
import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.RagChatRequest;
import com.kaoyan.ragqa.web.dto.RagChatResponse;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.function.Consumer;

/**
 * RAG 问答编排：检索（F5）→ 编号化 Prompt → 生成（F6）→ 引用后处理 → 落库。
 * 把 prepare 与 answer 拆开，是为了让 SSE 控制器在开始流之前完成所有可能失败的校验，
 * 从而返回真实的 HTTP 状态码，而不是“流里再报错”。
 */
@Service
public class RagChatService {

    private static final Logger log = LoggerFactory.getLogger(RagChatService.class);

    private final VectorSearchService vectorSearchService;
    private final ChatModel chatModel;
    private final ChatSessionService chatSessionService;
    private final ChatProperties properties;
    private final KnowledgeBaseAccessService accessService;
    private final LlmConfigResolver llmConfigResolver;

    public RagChatService(VectorSearchService vectorSearchService,
                          ChatModel chatModel,
                          ChatSessionService chatSessionService,
                          ChatProperties properties,
                          KnowledgeBaseAccessService accessService,
                          LlmConfigResolver llmConfigResolver) {
        this.vectorSearchService = vectorSearchService;
        this.chatModel = chatModel;
        this.chatSessionService = chatSessionService;
        this.properties = properties;
        this.accessService = accessService;
        this.llmConfigResolver = llmConfigResolver;
    }

    /**
     * 请求线程内完成：校验 → 会话归属 → 检索 → 拼 Prompt → 保存用户消息。
     * 检索在新建会话之前，避免知识库不存在时留下一条孤儿会话。
     */
    public RagChatPreparation prepare(Long knowledgeBaseId, RagChatRequest request, Long userId) {
        String question = validateQuestion(request);
        accessService.requireOwnedKb(knowledgeBaseId, userId);
        // 先解析用户 Key：没配置时在保存问题/建会话之前就 400，避免留下孤儿数据
        LlmConfig llmConfig = llmConfigResolver.resolve(userId);

        ChatSession existingSession = request.sessionId() == null
                ? null : chatSessionService.requireSession(
                        request.sessionId(), knowledgeBaseId, userId);

        List<SearchResultResponse> hits = vectorSearchService.search(knowledgeBaseId, question, null);
        boolean grounded = !hits.isEmpty();
        List<CitationResponse> citations = CitationSupport.toCitations(hits);

        Long sessionId = existingSession == null
                ? chatSessionService.createSession(knowledgeBaseId, userId, question)
                : existingSession.getId();
        // 历史必须在保存本次问题之前读取，否则本次问题会被重复注入
        List<ChatTurn> history = existingSession == null
                ? List.of() : chatSessionService.loadHistory(sessionId);

        ChatRequest chatRequest = new ChatRequest(
                RagPromptBuilder.systemPrompt(grounded),
                RagPromptBuilder.userPrompt(question, hits),
                null,
                history);

        chatSessionService.saveUserMessage(sessionId, question);
        return new RagChatPreparation(sessionId, chatRequest, grounded, citations, llmConfig);
    }

    public RagChatResponse chat(RagChatPreparation preparation) {
        try {
            ChatResult result = chatModel.chat(preparation.chatRequest(), preparation.llmConfig());
            return complete(preparation, result);
        }
        catch (RuntimeException e) {
            recordFailure(preparation, e);
            throw e;
        }
    }

    public RagChatResponse streamAnswer(RagChatPreparation preparation, Consumer<String> onDelta) {
        try {
            ChatResult result = chatModel.chatStream(
                    preparation.chatRequest(), preparation.llmConfig(), onDelta);
            return complete(preparation, result);
        }
        catch (RuntimeException e) {
            recordFailure(preparation, e);
            throw e;
        }
    }

    /**
     * 生成失败也要留痕：把错误文案作为 ASSISTANT 消息落库（error=true），
     * 刷新历史仍能看到“这次没答出来”。落库本身失败不能掩盖原始异常，只记日志。
     */
    private void recordFailure(RagChatPreparation preparation, RuntimeException cause) {
        String message = cause instanceof ResponseStatusException rse
                && rse.getReason() != null ? rse.getReason()
                : (cause.getMessage() == null ? "生成失败" : cause.getMessage());
        try {
            chatSessionService.saveAssistantError(preparation.sessionId(), message);
        }
        catch (RuntimeException saveFailure) {
            log.warn("生成失败的错误消息落库失败: sessionId={}, 原因={}",
                    preparation.sessionId(), saveFailure.getMessage());
        }
    }

    /** 同步与流式共用：清理编号 → 落 AI 消息 → 组装响应（落库在返回前完成）。 */
    private RagChatResponse complete(RagChatPreparation preparation, ChatResult result) {
        CitationSupport.CleanedAnswer cleaned = CitationSupport.cleanAnswer(
                result.content(), preparation.grounded(), preparation.citations().size());
        Long assistantMessageId = chatSessionService.saveAssistantMessage(
                preparation.sessionId(), cleaned.content(),
                CitationSupport.citationsJson(preparation.citations()));
        return new RagChatResponse(
                preparation.sessionId(),
                assistantMessageId,
                cleaned.content(),
                preparation.grounded(),
                preparation.citations(),
                result.model(),
                result.streamed());
    }

    private String validateQuestion(RagChatRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "问题不能为空");
        }
        String question = request.question().strip();
        if (question.length() > properties.maxQuestionChars()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "问题过长，最多 " + properties.maxQuestionChars() + " 字");
        }
        return question;
    }
}
