package com.kaoyan.ragqa.service.embedding;

/**
 * Embedding 相关失败统一转成这个异常；消息面向开发者，不含堆栈细节，
 * 也不把 api-key 等敏感信息带进消息。
 */
public class EmbeddingException extends RuntimeException {

    public EmbeddingException(String message) {
        super(message);
    }

    public EmbeddingException(String message, Throwable cause) {
        super(message, cause);
    }
}
