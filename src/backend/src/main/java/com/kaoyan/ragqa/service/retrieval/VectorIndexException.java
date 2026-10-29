package com.kaoyan.ragqa.service.retrieval;

/** 向量入库失败：消息给服务端日志与文档 FAILED 原因使用，不回堆栈给前端。 */
public class VectorIndexException extends RuntimeException {

    public VectorIndexException(String message) {
        super(message);
    }

    public VectorIndexException(String message, Throwable cause) {
        super(message, cause);
    }
}
