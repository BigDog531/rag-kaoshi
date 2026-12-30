package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.config.CacheProperties;
import com.kaoyan.ragqa.config.ChatProperties;
import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.service.KnowledgeBaseIndexVersionService;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.ChatTurn;
import com.kaoyan.ragqa.service.llm.LlmCallContext;
import com.kaoyan.ragqa.service.llm.LlmCallType;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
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
 * RAG 问答编排：缓存（F11）→ 检索（F5）→ 编号化 Prompt → 生成（F6）→ 引用后处理 → 落库。
 * 把 prepare 与 answer 拆开，是为了让 SSE 控制器在开始流之前完成所有可能失败的校验，
 * 从而返回真实的 HTTP 状态码，而不是“流里再报错”。
 */
@Service
public class RagChatService {

    private static final Logger log = LoggerFactory.getLogger(RagChatService.class);

    private final VectorSearchService vectorSearchService;
    private final LlmGateway llmGateway;
    private final ChatSessionService chatSessionService;
    private final ChatProperties properties;
    private final KnowledgeBaseAccessService accessService;
    private final LlmConfigResolver llmConfigResolver;
    private final QaCacheService cacheService;
    private final CacheProperties cacheProperties;
    private final KnowledgeBaseIndexVersionService indexVersionService;
    private final EmbeddingService embeddingService;
    private final ChatTitleService titleService;

    public RagChatService(VectorSearchService vectorSearchService,
                          LlmGateway llmGateway,
                          ChatSessionService chatSessionService,
                          ChatProperties properties,
                          KnowledgeBaseAccessService accessService,
                          LlmConfigResolver llmConfigResolver,
                          QaCacheService cacheService,
                          CacheProperties cacheProperties,
                          KnowledgeBaseIndexVersionService indexVersionService,
                          EmbeddingService embeddingService,
                          ChatTitleService titleService) {
        this.vectorSearchService = vectorSearchService;
        this.llmGateway = llmGateway;
        this.chatSessionService = chatSessionService;
        this.properties = properties;
        this.accessService = accessService;
        this.llmConfigResolver = llmConfigResolver;
        this.cacheService = cacheService;
        this.cacheProperties = cacheProperties;
        this.indexVersionService = indexVersionService;
        this.embeddingService = embeddingService;
        this.titleService = titleService;
    }

    /**
     * 请求线程内完成：校验 → 会话归属 → 缓存查找 → 检索 → 拼 Prompt → 保存用户消息。
     * 检索在新建会话之前，避免知识库不存在时留下一条孤儿会话。
     */
    public RagChatPreparation prepare(Long knowledgeBaseId, RagChatRequest request, Long userId) {
        String question = validateQuestion(request);
        accessService.requireOwnedKb(knowledgeBaseId, userId);
        // 先解析用户 Key：没配置时在保存问题/建会话之前就 400，避免留下孤儿数据
        ResolvedLlmConfig llmConfig = llmConfigResolver.resolve(userId, request.modelProfileId());

        ChatSession existingSession = request.sessionId() == null
                ? null : chatSessionService.requireSession(
                        request.sessionId(), knowledgeBaseId, userId);
        // 历史必须在保存本次问题之前读取，否则本次问题会被重复注入；
        // 且必须在检索之前读出，追问才能把「刚刚说的主题」拼回检索 query。
        List<ChatTurn> history = existingSession == null
                ? List.of() : chatSessionService.loadHistory(existingSession.getId());
        ConversationQueryResolver.ContextualQuery contextual =
                ConversationQueryResolver.resolve(question, history);

        // 只缓存“无历史的首轮提问”：多轮答案依赖上文，复用会答错
        boolean cacheEligible = existingSession == null && cacheProperties.enabled();
        String normalized = QaCacheService.normalize(question);
        long indexVersion = cacheEligible ? indexVersionService.current(knowledgeBaseId) : 0L;
        CacheScope scope = cacheEligible
                ? new CacheScope(userId, knowledgeBaseId, llmConfig.config().model(),
                        RagPromptBuilder.PROMPT_VERSION, indexVersion)
                : null;

        CachedAnswer cached = null;
        float[] queryVector = null;
        if (cacheEligible) {
            cached = cacheService.findExact(scope, normalized).orElse(null);
            if (cached == null) {
                // 语义缓存与后续检索共用这一份向量，避免同一问题 embed 两次
                queryVector = embeddingService.embed(normalized);
                cached = cacheService.findSimilar(scope, queryVector).orElse(null);
            }
        }

        List<SearchResultResponse> hits = List.of();
        if (cached == null) {
            hits = vectorSearchService.searchMulti(
                    knowledgeBaseId, contextual.retrievalQuery(), null, queryVector);
        }

        boolean grounded = cached != null ? cached.grounded() : !hits.isEmpty();
        List<CitationResponse> citations =
                cached != null ? cached.citations() : CitationSupport.toCitations(hits);

        Long sessionId = existingSession == null
                ? chatSessionService.createSession(knowledgeBaseId, userId, question)
                : existingSession.getId();

        ChatRequest chatRequest = cached != null ? null : new ChatRequest(
                RagPromptBuilder.systemPrompt(grounded),
                RagPromptBuilder.userPrompt(question, hits, contextual.topicHint()),
                null,
                history);

        chatSessionService.saveUserMessage(sessionId, question);
        return new RagChatPreparation(
                userId, knowledgeBaseId, sessionId, normalized, queryVector, indexVersion,
                cacheEligible, chatRequest, grounded, citations, llmConfig, cached);
    }

    public RagChatResponse chat(RagChatPreparation preparation) {
        if (preparation.cachedAnswer() != null) {
            return completeCached(preparation, LlmCallType.CHAT_SYNC);
        }
        try {
            ChatResult result = llmGateway.chat(
                    chatContext(preparation, LlmCallType.CHAT_SYNC),
                    preparation.chatRequest(),
                    preparation.llmConfig());
            return complete(preparation, result);
        }
        catch (RuntimeException e) {
            recordFailure(preparation, e);
            throw e;
        }
    }

    public RagChatResponse streamAnswer(RagChatPreparation preparation, Consumer<String> onDelta) {
        if (preparation.cachedAnswer() != null) {
            onDelta.accept(preparation.cachedAnswer().answer());
            return completeCached(preparation, LlmCallType.CHAT_STREAM);
        }
        try {
            ChatResult result = llmGateway.chatStream(
                    chatContext(preparation, LlmCallType.CHAT_STREAM),
                    preparation.chatRequest(),
                    preparation.llmConfig(),
                    onDelta);
            return complete(preparation, result);
        }
        catch (RuntimeException e) {
            recordFailure(preparation, e);
            throw e;
        }
    }

    private static LlmCallContext chatContext(RagChatPreparation preparation, LlmCallType callType) {
        return new LlmCallContext(
                preparation.userId(),
                preparation.knowledgeBaseId(),
                preparation.sessionId(),
                callType);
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

    /** 同步与流式共用：清理编号 → 落 AI 消息 → 写缓存 → 组装响应（落库在返回前完成）。 */
    private RagChatResponse complete(RagChatPreparation preparation, ChatResult result) {
        // D97/D114：检索命中 ≠ 资料真的覆盖了问题。模型自述「整题未覆盖」时降级并清空引用；
        // 局部补充标记「（模型知识，资料未覆盖）」且【结论】已引资料时不再一票否决（见 CitationSupport）。
        boolean grounded = preparation.grounded()
                && !CitationSupport.declaresNotCovered(
                        result.content(), preparation.citations().size());
        List<CitationResponse> citations = grounded ? preparation.citations() : List.of();
        if (preparation.grounded() && !grounded) {
            log.info("回答自述资料未覆盖，grounded 降级为 false: sessionId={}, 检索引用数={}",
                    preparation.sessionId(), preparation.citations().size());
        }
        CitationSupport.CleanedAnswer cleaned = CitationSupport.cleanAnswer(
                result.content(), grounded, citations.size());
        Long assistantMessageId = chatSessionService.saveAssistantMessage(
                preparation.sessionId(), cleaned.content(),
                CitationSupport.citationsJson(citations));
        storeCache(preparation, cleaned.content(), grounded, citations);
        scheduleTitle(preparation, cleaned.content());
        return new RagChatResponse(
                preparation.sessionId(),
                assistantMessageId,
                cleaned.content(),
                grounded,
                citations,
                result.model(),
                result.streamed(),
                false,
                preparation.llmConfig().profileId(),
                preparation.llmConfig().profileName());
    }

    /** 缓存命中：不调模型、不检索，仍然落一条 ASSISTANT 消息与一条 0 token 的流水。 */
    private RagChatResponse completeCached(RagChatPreparation preparation, LlmCallType callType) {
        CachedAnswer cached = preparation.cachedAnswer();
        Long assistantMessageId = chatSessionService.saveAssistantMessage(
                preparation.sessionId(), cached.answer(),
                CitationSupport.citationsJson(cached.citations()));
        cacheService.recordHit(cached.cacheId());
        scheduleTitle(preparation, cached.answer());
        llmGateway.recordCached(
                new LlmCallContext(preparation.userId(), preparation.knowledgeBaseId(),
                        preparation.sessionId(), callType),
                preparation.llmConfig());
        return new RagChatResponse(
                preparation.sessionId(),
                assistantMessageId,
                cached.answer(),
                cached.grounded(),
                cached.citations(),
                preparation.llmConfig().config().model(),
                callType == LlmCallType.CHAT_STREAM,
                true,
                preparation.llmConfig().profileId(),
                preparation.llmConfig().profileName());
    }

    /**
     * D112：首轮回答落库后异步补一个概括标题。这里只做「投递」，不等待、不抛错，
     * 真正的判定（是否首轮、是否被用户改过名）都在 ChatTitleService 里完成。
     */
    private void scheduleTitle(RagChatPreparation preparation, String answer) {
        try {
            titleService.generateIfFirstTurn(preparation.sessionId(), preparation.userId(),
                    preparation.normalizedQuestion(), answer, preparation.llmConfig());
        }
        catch (RuntimeException e) {
            log.debug("会话标题任务投递失败（忽略）: sessionId={}, 原因={}",
                    preparation.sessionId(), e.getMessage());
        }
    }

    private void storeCache(RagChatPreparation preparation, String answer,
                            boolean grounded, List<CitationResponse> citations) {
        if (!preparation.cacheEligible()
                || preparation.cachedAnswer() != null
                || preparation.questionEmbedding() == null) {
            return;
        }
        cacheService.store(
                new CacheScope(preparation.userId(), preparation.knowledgeBaseId(),
                        preparation.llmConfig().config().model(), RagPromptBuilder.PROMPT_VERSION,
                        preparation.indexVersion()),
                preparation.normalizedQuestion(),
                preparation.questionEmbedding(),
                answer,
                citations,
                grounded);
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

