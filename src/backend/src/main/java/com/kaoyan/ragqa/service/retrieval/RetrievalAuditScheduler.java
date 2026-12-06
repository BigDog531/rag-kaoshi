package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.config.AsyncConfig;
import com.kaoyan.ragqa.config.AuditProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * 自动审计调度器：同一知识库连续入库多份文档时合并触发。
 *
 * 每份文档 INDEXED 都会 request 一次；如果审计正在跑，只置 pending，
 * 当前轮结束后再补跑一轮，保证最终状态一定被审计到，又不会因批量导入排 N 个全量审计。
 * 审计本身异常只记日志，不影响上传链路；队列满时跳过本轮，不阻塞解析线程。
 */
@Component
public class RetrievalAuditScheduler {

    private static final Logger log = LoggerFactory.getLogger(RetrievalAuditScheduler.class);

    private final RetrievalAuditService auditService;
    private final AuditProperties properties;
    private final Executor executor;
    private final Map<Long, QueueState> states = new ConcurrentHashMap<>();

    public RetrievalAuditScheduler(RetrievalAuditService auditService,
                                   AuditProperties properties,
                                   @Qualifier(AsyncConfig.AUDIT_EXECUTOR) Executor executor) {
        this.auditService = auditService;
        this.properties = properties;
        this.executor = executor;
    }

    /** 文档入库完成后调用；knowledgeBaseId 为空的调用直接忽略。 */
    public void request(Long knowledgeBaseId) {
        if (!properties.enabled() || knowledgeBaseId == null) {
            return;
        }
        QueueState state = states.computeIfAbsent(knowledgeBaseId, id -> new QueueState());
        synchronized (state) {
            state.pending = true;
            if (state.running) {
                return;
            }
            state.running = true;
        }
        submit(knowledgeBaseId, state);
    }

    private void submit(Long knowledgeBaseId, QueueState state) {
        try {
            executor.execute(() -> drain(knowledgeBaseId, state));
        }
        catch (TaskRejectedException e) {
            synchronized (state) {
                state.running = false;
            }
            log.warn("审计队列已满，本轮自动审计跳过，下次上传会重新触发: kbId={}", knowledgeBaseId);
        }
    }

    private void drain(Long knowledgeBaseId, QueueState state) {
        boolean released = false;
        try {
            while (true) {
                synchronized (state) {
                    state.pending = false;
                }
                try {
                    auditService.audit(knowledgeBaseId, "upload");
                }
                catch (RuntimeException e) {
                    log.error("自动审计发生未预期异常: kbId={}", knowledgeBaseId, e);
                }
                synchronized (state) {
                    if (!state.pending) {
                        // 与 pending 检查同一把锁复位，避免“刚判断完没请求、running 还没复位”的窗口丢触发
                        state.running = false;
                        released = true;
                        return;
                    }
                }
            }
        }
        finally {
            // 即使抛出 Error，也必须释放 running；否则该知识库后续 request 只会置 pending，永远不再提交
            if (!released) {
                synchronized (state) {
                    state.running = false;
                }
            }
        }
    }

    /** 只保护 running / pending 两个布尔，锁粒度越小越好。 */
    private static final class QueueState {
        private boolean running;
        private boolean pending;
    }
}
