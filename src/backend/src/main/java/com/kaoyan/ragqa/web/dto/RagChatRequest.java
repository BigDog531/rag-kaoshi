package com.kaoyan.ragqa.web.dto;

/**
 * 问答请求：sessionId 为空表示新会话；modelProfileId 为空表示用当前用户的默认模型档案。
 * 客户端绝不能传 baseUrl / apiKey —— 只能从服务端已保存的档案里选。
 */
public record RagChatRequest(String question, Long sessionId, Long modelProfileId) {

    /** 兼容旧调用：不指定模型档案，走默认。 */
    public RagChatRequest(String question, Long sessionId) {
        this(question, sessionId, null);
    }
}
