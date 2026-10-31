package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/**
 * 会话列表项：按创建时间倒序返回，messageCount 用于前端展示“聊了几轮”。
 */
public record ChatSessionSummaryResponse(
        Long sessionId,
        String title,
        Instant createdAt,
        long messageCount) {
}
