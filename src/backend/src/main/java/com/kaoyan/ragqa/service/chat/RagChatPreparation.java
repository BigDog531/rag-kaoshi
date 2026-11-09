package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.web.dto.CitationResponse;

import java.util.List;

/**
 * prepare 的结果：请求线程完成校验/检索/建会话/落用户消息后，
 * 把调用模型所需的一切交给同步或流式分支，避免重复检索。
 *
 * llmConfig 是请求线程解析出的不可变快照：异步 SSE 线程不能再去读登录上下文，
 * 否则要么读不到，要么读到别的请求的用户。
 */
public record RagChatPreparation(
        Long sessionId,
        ChatRequest chatRequest,
        boolean grounded,
        List<CitationResponse> citations,
        LlmConfig llmConfig) {

    public RagChatPreparation {
        citations = citations == null ? List.of() : List.copyOf(citations);
    }
}
