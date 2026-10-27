package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 解析与分块参数：全部来自 application.yml，不在代码里写魔法数字。
 * 400 字 / 60 重叠已按 bge-small-zh-v1.5（max_tokens=512）官方 tokenizer 实测校准：
 * 400 字最坏 402 token，真实语料峰值 337 token，余量充足，故不改此值。
 */
@ConfigurationProperties(prefix = "app.parse")
public record ParseProperties(Executor executor, Chunking chunk, int maxTextChars, int maxChunks) {

    /** 解析线程池：有界队列，队列满时拒绝而不是无限堆积。 */
    public record Executor(int coreSize, int maxSize, int queueCapacity) {
    }

    /** 分块参数：单块上限、相邻块重叠、可合并的最小块。 */
    public record Chunking(int maxChars, int overlapChars, int minChars) {
    }
}
