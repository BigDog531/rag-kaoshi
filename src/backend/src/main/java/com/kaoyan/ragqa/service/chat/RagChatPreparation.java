package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.web.dto.CitationResponse;

import java.util.List;

/**
 * prepare 的结果：请求线程完成校验/检索/建会话/落用户消息后，
 * 把调用模型所需的一切交给同步或流式分支，避免重复检索。
 */
public record RagChatPreparation(
        Long sessionId,
        ChatRequest chatRequest,
        boolean grounded,
        List<CitationResponse> citations) {

    public RagChatPreparation {
        citations = citations == null ? List.of() : List.copyOf(citations);
    }
}
