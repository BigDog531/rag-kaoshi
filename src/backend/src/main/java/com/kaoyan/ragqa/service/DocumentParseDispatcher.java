package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.config.AsyncConfig;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 单独抽出的异步入口：@Async 在“提交任务”时就可能抛 TaskRejectedException，
 * 由调用方（DocumentProcessingTrigger）捕获并置 FAILED，避免上传请求因此返回 500。
 */
@Component
public class DocumentParseDispatcher {

    private final DocumentProcessingService processingService;

    public DocumentParseDispatcher(DocumentProcessingService processingService) {
        this.processingService = processingService;
    }

    @Async(AsyncConfig.DOCUMENT_PARSE_EXECUTOR)
    public void dispatch(Long documentId) {
        processingService.process(documentId);
    }
}
