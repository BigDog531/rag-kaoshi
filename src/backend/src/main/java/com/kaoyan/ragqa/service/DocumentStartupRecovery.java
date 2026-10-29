package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.config.IndexingProperties;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.DocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 服务重启后的状态恢复：
 * - 上次进程退出时正在解析的文档会永久停在 PARSING，启动时统一置 FAILED 并说明原因；
 * - 仍在内存队列里排队的 PENDING 文档已随进程丢失，启动时重新入队；
 * - 已分块但未完成向量入库的 CHUNKED 文档（自动入库开启时）重新入队，
 *   避免进程在“分块提交后、入库完成前”退出导致文档永久不可检索。
 * 放在 ApplicationReadyEvent，确保 Web 容器与线程池都已就绪。
 */
@Component
public class DocumentStartupRecovery {

    static final String INTERRUPTED_REASON =
            "服务重启导致解析中断，文档停在「解析中」；请点「重解析」重新处理";

    private static final Logger log = LoggerFactory.getLogger(DocumentStartupRecovery.class);

    private final DocumentRepository documentRepository;
    private final DocumentStatusService statusService;
    private final DocumentParseDispatcher dispatcher;
    private final IndexingProperties indexingProperties;

    public DocumentStartupRecovery(DocumentRepository documentRepository,
                                   DocumentStatusService statusService,
                                   DocumentParseDispatcher dispatcher,
                                   IndexingProperties indexingProperties) {
        this.documentRepository = documentRepository;
        this.statusService = statusService;
        this.dispatcher = dispatcher;
        this.indexingProperties = indexingProperties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverAfterRestart() {
        int interrupted = statusService.failInterruptedParsing(INTERRUPTED_REASON);
        List<Long> pendingIds = documentRepository.findIdsByStatus(DocumentStatus.PENDING);
        List<Long> chunkedIds = indexingProperties.auto()
                ? documentRepository.findIdsByStatus(DocumentStatus.CHUNKED)
                : List.of();

        int rejected = requeue(pendingIds) + requeue(chunkedIds);

        if (interrupted > 0 || !pendingIds.isEmpty() || !chunkedIds.isEmpty()) {
            log.info("启动恢复完成：PARSING 置 FAILED {} 条，PENDING 重新入队 {} 条，"
                            + "CHUNKED 补入库 {} 条（队列拒绝 {} 条）",
                    interrupted, pendingIds.size(), chunkedIds.size(), rejected);
        }
    }

    private int requeue(List<Long> documentIds) {
        int rejected = 0;
        for (Long documentId : documentIds) {
            try {
                dispatcher.dispatch(documentId);
            } catch (TaskRejectedException e) {
                rejected++;
                statusService.markFailed(documentId, "解析队列已满，请稍后重试");
            }
        }
        return rejected;
    }
}
