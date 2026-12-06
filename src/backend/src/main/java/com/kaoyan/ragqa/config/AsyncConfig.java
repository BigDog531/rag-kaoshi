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
     * SSE 流式输出线程池：把“读大模型 + 往连接写事件”从请求线程挪走；
     * 个人项目并发很低，有界 + 拒绝即 503，避免大模型慢响应把线程堆爆。
     */
    @Bean(name = LLM_STREAM_EXECUTOR)
    public ThreadPoolTaskExecutor llmStreamExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(20);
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
