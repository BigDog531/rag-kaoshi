package com.kaoyan.ragqa.web.dto;

/**
 * 问答请求：sessionId 为空则新建会话；传了则必须存在且属于路径中的知识库。
 */
public record RagChatRequest(String question, Long sessionId) {
}
