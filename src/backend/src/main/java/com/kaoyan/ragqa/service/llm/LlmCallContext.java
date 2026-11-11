package com.kaoyan.ragqa.service.llm;

/**
 * 一次大模型调用属于谁、属于哪个知识库/会话、是什么类型。
 * userId 必填：llm_usage.user_id 不允许为空，记账必须能按用户隔离。
 */
public record LlmCallContext(
        Long userId,
        Long knowledgeBaseId,
        Long sessionId,
        LlmCallType callType) {

    public LlmCallContext {
        if (userId == null) {
            throw new IllegalArgumentException("记账上下文缺少 userId");
        }
        if (callType == null) {
            throw new IllegalArgumentException("记账上下文缺少 callType");
        }
    }
}
