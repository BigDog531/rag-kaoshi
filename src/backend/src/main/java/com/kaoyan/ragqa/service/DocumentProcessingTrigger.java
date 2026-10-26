package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.service.event.DocumentUploadedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 上传事务提交后再异步解析：
 * - AFTER_COMMIT 保证解析线程能读到已提交的 document 行；
 * - 不设 fallbackExecution，事务回滚时不触发；
 * - 队列满时把文档置 FAILED 并给出可读原因，不把异常抛回上传接口。
 */
@Component
public class DocumentProcessingTrigger {

    private static final Logger log = LoggerFactory.getLogger(DocumentProcessingTrigger.class);

    private final DocumentParseDispatcher dispatcher;
    private final DocumentStatusService statusService;

    public DocumentProcessingTrigger(DocumentParseDispatcher dispatcher,
                                     DocumentStatusService statusService) {
        this.dispatcher = dispatcher;
        this.statusService = statusService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDocumentUploaded(DocumentUploadedEvent event) {
        try {
            dispatcher.dispatch(event.documentId());
        } catch (TaskRejectedException e) {
            log.warn("解析队列已满，文档置为失败: documentId={}", event.documentId());
            statusService.markFailed(event.documentId(), "解析队列已满，请稍后重试");
        }
    }
}
