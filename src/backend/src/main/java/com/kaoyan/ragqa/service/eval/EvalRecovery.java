package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.repository.EvalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 启动恢复：进程重启后，上一轮 RUNNING 永远等不到结果。
 * 不清理的话「已有评测在运行」会一直 409，用户再也发不起新评测。
 */
@Component
public class EvalRecovery {

    private static final Logger log = LoggerFactory.getLogger(EvalRecovery.class);

    private final EvalRepository repository;

    public EvalRecovery(EvalRepository repository) {
        this.repository = repository;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void resetStaleRuns() {
        try {
            int count = repository.markStaleRunningFailed();
            if (count > 0) {
                log.warn("启动恢复：{} 个残留评测轮次已标记为 FAILED", count);
            }
            int autoCount = repository.markStaleAutoScoreFailed();
            if (autoCount > 0) {
                log.warn("启动恢复：{} 个残留自动评分任务已标记为 FAILED", autoCount);
            }
        }
        catch (RuntimeException e) {
            log.warn("启动恢复评测状态失败，不影响服务启动: {}", e.getMessage());
        }
    }
}
