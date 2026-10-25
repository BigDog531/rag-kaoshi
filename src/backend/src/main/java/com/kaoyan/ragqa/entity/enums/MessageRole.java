package com.kaoyan.ragqa.entity.enums;

/**
 * 聊天消息角色：
 *   USER      - 用户提问
 *   ASSISTANT - AI 回答
 *
 * 大模型对话协议里通常还有 SYSTEM（系统提示词），本项目把 system prompt 放代码里不存库，
 * 所以枚举只列实际要持久化的两种。
 */
public enum MessageRole {
    USER,
    ASSISTANT
}
