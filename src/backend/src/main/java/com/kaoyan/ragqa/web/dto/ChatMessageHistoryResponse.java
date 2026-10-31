package com.kaoyan.ragqa.web.dto;

import java.time.Instant;
import java.util.List;

/**
 * 历史消息：按时间升序返回；ASSISTANT 消息带当时的引用列表，前端可用于恢复出处展示。
 * citations 已由后端从 JSONB 解析成结构体，前端不需要再解析字符串。
 */
public record ChatMessageHistoryResponse(
        Long messageId,
        String role,
        String content,
        List<CitationResponse> citations,
        Instant createdAt) {

    public ChatMessageHistoryResponse {
        citations = citations == null ? List.of() : List.copyOf(citations);
    }
}
