package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.config.AuditProperties;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 调度器合并逻辑单测：不启动 Spring、不连数据库、不跑 Embedding。
 * 重点验证批量上传不会排 N 个全量审计，以及审计异常不阻断后续触发。
 */
class RetrievalAuditSchedulerTest {

    private static final AuditProperties ENABLED =
            new AuditProperties(true, "target/test-audit", "gold-test.json", 0.85);

    @Test
    void burstRequestsAreCoalescedIntoOneExtraRun() {
        RetrievalAuditService auditService = mock(RetrievalAuditService.class);
        ManualExecutor executor = new ManualExecutor();
        RetrievalAuditScheduler scheduler =
                new RetrievalAuditScheduler(auditService, ENABLED, executor);
        AtomicInteger runs = new AtomicInteger();
        doAnswer(invocation -> {
            // 模拟第一轮审计进行中，又有文档入库完成
            if (runs.incrementAndGet() == 1) {
                scheduler.request(1L);
            }
            return null;
        }).when(auditService).audit(anyLong(), anyString());

        scheduler.request(1L);
        scheduler.request(1L);
        scheduler.request(1L);
        executor.runAll();

        // 进入执行前连发 3 次合并成 1 轮；审计过程中再来 1 次，补跑 1 轮
        assertThat(runs).hasValue(2);
        verify(auditService, times(2)).audit(1L, "upload");
    }

    @Test
    void auditFailureDoesNotBlockNextRequest() {
        RetrievalAuditService auditService = mock(RetrievalAuditService.class);
        ManualExecutor executor = new ManualExecutor();
        RetrievalAuditScheduler scheduler =
                new RetrievalAuditScheduler(auditService, ENABLED, executor);
        doThrow(new IllegalStateException("模拟数据库抖动"))
                .doReturn(null)
                .when(auditService).audit(anyLong(), anyString());

        scheduler.request(1L);
        executor.runAll();
        scheduler.request(1L);
        executor.runAll();

        verify(auditService, times(2)).audit(1L, "upload");
    }

    @Test
    void errorDoesNotLeaveSchedulerStuck() {
        RetrievalAuditService auditService = mock(RetrievalAuditService.class);
        ManualExecutor executor = new ManualExecutor();
        RetrievalAuditScheduler scheduler =
                new RetrievalAuditScheduler(auditService, ENABLED, executor);
        doThrow(new AssertionError("模拟 OOM 级错误"))
                .doReturn(null)
                .when(auditService).audit(anyLong(), anyString());

        scheduler.request(1L);
        assertThatThrownBy(executor::runAll).isInstanceOf(AssertionError.class);
        scheduler.request(1L);
        executor.runAll();

        verify(auditService, times(2)).audit(1L, "upload");
    }

    @Test
    void disabledAuditDoesNotSubmitAnyTask() {
        RetrievalAuditService auditService = mock(RetrievalAuditService.class);
        ManualExecutor executor = new ManualExecutor();
        RetrievalAuditScheduler scheduler = new RetrievalAuditScheduler(
                auditService, new AuditProperties(false, "target/test-audit", "gold-test.json", 0.85), executor);

        scheduler.request(1L);
        executor.runAll();

        assertThat(executor.submittedCount()).isZero();
        verify(auditService, never()).audit(anyLong(), anyString());
    }

    @Test
    void differentKnowledgeBasesRunIndependently() {
        RetrievalAuditService auditService = mock(RetrievalAuditService.class);
        ManualExecutor executor = new ManualExecutor();
        RetrievalAuditScheduler scheduler =
                new RetrievalAuditScheduler(auditService, ENABLED, executor);
        when(auditService.audit(anyLong(), anyString())).thenReturn(null);

        scheduler.request(1L);
        scheduler.request(2L);
        executor.runAll();

        verify(auditService).audit(1L, "upload");
        verify(auditService).audit(2L, "upload");
    }

    /** 手动推进的执行器：测试自己决定何时跑任务，才能稳定复现“审计进行中又来请求”。 */
    private static final class ManualExecutor implements Executor {

        private final List<Runnable> tasks = new ArrayList<>();
        private int submitted;

        @Override
        public void execute(Runnable command) {
            tasks.add(command);
            submitted++;
        }

        void runAll() {
            while (!tasks.isEmpty()) {
                List<Runnable> batch = new ArrayList<>(tasks);
                tasks.clear();
                batch.forEach(Runnable::run);
            }
        }

        int submittedCount() {
            return submitted;
        }
    }
}
