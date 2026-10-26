package com.kaoyan.ragqa.service.parse;

/**
 * 文档解析异常：message 直接面向用户，必须是可读中文，不能包含堆栈、路径、SQL。
 * 解析链路把它转为 document.error_message，其它异常统一兜底为“内部错误”。
 */
public class DocumentParseException extends RuntimeException {

    public DocumentParseException(String message) {
        super(message);
    }

    public DocumentParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
