package com.kaoyan.ragqa.service.event;

/** 文档已上传（或需要重新解析）：事务提交后才交给异步线程处理。 */
public record DocumentUploadedEvent(Long documentId) {
}
