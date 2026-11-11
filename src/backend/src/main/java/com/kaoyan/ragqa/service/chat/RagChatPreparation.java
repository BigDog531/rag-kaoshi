package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.web.dto.CitationResponse;

import java.util.List;

/**
 * prepare 的结果：请求线程完成校验/缓存查找/检索/建会话/落用户消息后，
 * 把调用模型所需的一切交给同步或流式分支，避免重复检索。
 *
 * llmConfig 是请求线程解析出的不可变快照：异步 SSE 线程不能再去读登录上下文，
 * 否则要么读不到，要么读到别的请求的用户。
 *
 * cachedAnswer 非空时，chat/streamAnswer 不再调用模型；chatRequest 此时为 null。
 */
public record RagChatPreparation(
        Long userId,
        Long knowledgeBaseId,
        Long sessionId,
        String normalizedQuestion,
        float[] questionEmbedding,
        long indexVersion,
        boolean cacheEligible,
        ChatRequest chatRequest,
        boolean grounded,
        List<CitationResponse> citations,
        ResolvedLlmConfig llmConfig,
        CachedAnswer cachedAnswer) {

    public RagChatPreparation {
        citations = citations == null ? List.of() : List.copyOf(citations);
    }
}
