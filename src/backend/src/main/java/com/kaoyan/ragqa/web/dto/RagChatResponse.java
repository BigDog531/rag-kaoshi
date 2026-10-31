package com.kaoyan.ragqa.web.dto;

import java.util.List;

/**
 * 问答响应：同步与流式共用同一个形状。
 * grounded=false 时 citations 必为空，answer 含“知识库未覆盖”标识。
 */
public record RagChatResponse(
        Long sessionId,
        Long assistantMessageId,
        String answer,
        boolean grounded,
        List<CitationResponse> citations,
        String model,
        boolean streamed) {

    public RagChatResponse {
        citations = citations == null ? List.of() : List.copyOf(citations);
    }
}
