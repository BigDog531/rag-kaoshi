package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/**
 * 会话列表项：按最近更新时间（最后一条消息时间，没有消息时取创建时间）倒序返回，
 * messageCount 用于前端展示“聊了几轮”。
 */
public record ChatSessionSummaryResponse(
        Long sessionId,
        String title,
        Instant createdAt,
        Instant updatedAt,
        long messageCount) {
}
