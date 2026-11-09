package com.kaoyan.ragqa.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 限流桶的闲置清理需要定时任务；@EnableScheduling 只在这里开启，避免主类堆积注解。
 */
@Configuration
@EnableScheduling
public class RateLimitConfig {
}
