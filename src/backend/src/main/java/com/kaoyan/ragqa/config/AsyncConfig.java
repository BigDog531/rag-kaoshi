package com.kaoyan.ragqa.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 解析线程池：显式命名，避免项目里出现多个 TaskExecutor 时 @Async 选错；
 * 有界队列 + AbortPolicy，队列满时快速失败，不用 CallerRunsPolicy 退化成同步。
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    public static final String DOCUMENT_PARSE_EXECUTOR = "documentParseExecutor";

    @Bean(name = DOCUMENT_PARSE_EXECUTOR)
    public ThreadPoolTaskExecutor documentParseExecutor(ParseProperties properties) {
        ParseProperties.Executor config = properties.executor();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(config.coreSize());
        executor.setMaxPoolSize(config.maxSize());
        executor.setQueueCapacity(config.queueCapacity());
        executor.setThreadNamePrefix("doc-parse-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }
}
