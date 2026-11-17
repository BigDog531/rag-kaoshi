package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.repository.QuizRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 启动恢复：进程重启会丢掉线程池里的出题任务，把残留 RUNNING 落成 FAILED，避免前端永远轮询。 */
@Component
public class QuizRecovery {

    private static final Logger log = LoggerFactory.getLogger(QuizRecovery.class);
    static final String STALE_MESSAGE = "服务重启，本次出题中断，请重新生成";

    private final QuizRepository quizRepository;

    public QuizRecovery(QuizRepository quizRepository) {
        this.quizRepository = quizRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void resetStaleJobs() {
        int count = quizRepository.markStaleRunningFailed(STALE_MESSAGE);
        if (count > 0) {
            log.warn("已将 {} 个残留 RUNNING 出题任务标记为 FAILED", count);
        }
    }
}
