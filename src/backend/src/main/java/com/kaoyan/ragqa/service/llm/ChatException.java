package com.kaoyan.ragqa.service.llm;

/**
 * 大模型调用失败（配置缺失、上游报错、返回为空、流中断等）：
 * 统一带中文可读原因，由 GlobalExceptionHandler 映射成 502。
 */
public class ChatException extends RuntimeException {

    public ChatException(String message) {
        super(message);
    }

    public ChatException(String message, Throwable cause) {
        super(message, cause);
    }
}
