package com.kaoyan.ragqa.service.chat;

/**
 * 缓存作用域：六项键里除问题哈希外的五项。
 * 换用户、换知识库、换模型、改提示词、知识库内容变化，都必须命中不同作用域。
 */
public record CacheScope(
        Long userId,
        Long knowledgeBaseId,
        String model,
        String promptVersion,
        long indexVersion) {
}
