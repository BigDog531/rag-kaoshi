package com.kaoyan.ragqa.web.dto;

import java.util.List;

/**
 * 问答响应：同步与流式共用同一个形状。
 * grounded=false 时 citations 必为空，answer 含“知识库未覆盖”标识。
 * cached=true 表示本次答案来自问答缓存（没有调用模型）。
 * modelProfileId / modelProfileName 说明这次用的是哪个档案，前端据此显示与切换。
 */
public record RagChatResponse(
        Long sessionId,
        Long assistantMessageId,
        String answer,
        boolean grounded,
        List<CitationResponse> citations,
        String model,
        boolean streamed,
        boolean cached,
        Long modelProfileId,
        String modelProfileName) {

    public RagChatResponse {
        citations = citations == null ? List.of() : List.copyOf(citations);
    }

    /** 兼容旧调用：默认不是缓存命中、不带档案信息。 */
    public RagChatResponse(Long sessionId,
                           Long assistantMessageId,
                           String answer,
                           boolean grounded,
                           List<CitationResponse> citations,
                           String model,
                           boolean streamed) {
        this(sessionId, assistantMessageId, answer, grounded, citations, model, streamed,
                false, null, null);
    }

    /** 兼容只增加 cached 的调用。 */
    public RagChatResponse(Long sessionId,
                           Long assistantMessageId,
                           String answer,
                           boolean grounded,
                           List<CitationResponse> citations,
                           String model,
                           boolean streamed,
                           boolean cached) {
        this(sessionId, assistantMessageId, answer, grounded, citations, model, streamed,
                cached, null, null);
    }
}
