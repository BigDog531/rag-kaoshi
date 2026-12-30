package com.kaoyan.ragqa.config;

import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 解析线程池：显式命名，避免项目里出现多个 TaskExecutor 时 @Async 选错；
 * 有界队列 + AbortPolicy，队列满时快速失败，不用 CallerRunsPolicy 退化成同步。
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    public static final String DOCUMENT_PARSE_EXECUTOR = "documentParseExecutor";
    public static final String LLM_STREAM_EXECUTOR = "llmStreamExecutor";
    public static final String EVAL_EXECUTOR = "evalExecutor";
    public static final String QUIZ_EXECUTOR = "quizExecutor";
    public static final String AUDIT_EXECUTOR = "auditExecutor";
    public static final String TITLE_EXECUTOR = "titleExecutor";

    @Bean(name = DOCUMENT_PARSE_EXECUTOR)
    public ThreadPoolTaskExecutor documentParseExecutor(ParseProperties properties) {
        ParseProperties.Executor config = properties.executor();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(config.coreSize());
        executor.setMaxPoolSize(config.maxSize());
        executor.setQueueCapacity(config.queueCapacity());
        executor.setThreadNamePrefix("doc-parse-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setTaskDecorator(mdcPropagating());
        executor.initialize();
        return executor;
    }

    /**
     * SSE 流式输出线程池：把“读大模型 + 往连接写事件”从请求线程挪走。
     *
     * F15 压测（2026-12-09，30 并发 SSE）：core=2 / max=4 / queue=20 时有 93.8%
     * 的请求在建流前被 503 拒绝——4 条流约 500ms 才释放，池吞吐只有 8/s，
     * 队列 2.5s 就灌满。现改为 core=8 / max=32 / queue=8：
     * 30 并发可以立刻扩到 22 条线程 + 8 条排队，全部在 1s 级完成；
     * 超过 40 条流才拒绝，仍是有界池，不会无限堆线程。
     */
    @Bean(name = LLM_STREAM_EXECUTOR)
    public ThreadPoolTaskExecutor llmStreamExecutor(ChatProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.streamCoreSize());
        executor.setMaxPoolSize(properties.streamMaxSize());
        executor.setQueueCapacity(properties.streamQueueCapacity());
        executor.setThreadNamePrefix("llm-stream-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setTaskDecorator(mdcPropagating());
        executor.initialize();
        return executor;
    }

    /**
     * 评测线程池：一次 run 是长任务（10 题 × N 模型），
     * 单并发 + 小队列足够个人使用，队列满直接拒绝，避免误点多次把额度烧穿。
     */
    @Bean(name = EVAL_EXECUTOR)
    public ThreadPoolTaskExecutor evalExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(5);
        executor.setThreadNamePrefix("eval-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setTaskDecorator(mdcPropagating());
        executor.initialize();
        return executor;
    }

    /**
     * 练习出题线程池：一次 10 题逐题调用大模型，单并发 + 小队列；
     * 与评测分开，避免“跑评测”把“出题”堵在队列里。
     */
    @Bean(name = QUIZ_EXECUTOR)
    public ThreadPoolTaskExecutor quizExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(5);
        executor.setThreadNamePrefix("quiz-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setTaskDecorator(mdcPropagating());
        executor.initialize();
        return executor;
    }

    /**
     * 覆盖审计线程池：上传入库后异步跑，避免占用解析线程影响下一次上传。
     * 单并发 + 小队列；同一知识库的连续触发由 RetrievalAuditScheduler 合并，不会堆满队列。
     */
    @Bean(name = AUDIT_EXECUTOR)
    public ThreadPoolTaskExecutor auditExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(5);
        executor.setThreadNamePrefix("audit-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setTaskDecorator(mdcPropagating());
        executor.initialize();
        return executor;
    }

    /**
     * 会话标题线程池：首轮问答结束后发一次几十 token 的小请求，独立成池，
     * 避免和解析/评测/出题抢线程；队列满直接丢弃（标题只是锦上添花，不能影响问答）。
     */
    @Bean(name = TITLE_EXECUTOR)
    public ThreadPoolTaskExecutor titleExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(20);
        executor.setThreadNamePrefix("session-title-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
        executor.setTaskDecorator(mdcPropagating());
        executor.initialize();
        return executor;
    }

    /**
     * 把提交任务时的 MDC 复制到执行线程，结束后清理。
     * 不复制的话，SSE 线程和解析线程的日志会丢 traceId，一次请求的链路就断在半路。
     */
    private static TaskDecorator mdcPropagating() {
        return task -> {
            Map<String, String> context = MDC.getCopyOfContextMap();
            return () -> {
                if (context != null) {
                    MDC.setContextMap(context);
                }
                try {
                    task.run();
                } finally {
                    MDC.clear();
                }
            };
        };
    }
}
