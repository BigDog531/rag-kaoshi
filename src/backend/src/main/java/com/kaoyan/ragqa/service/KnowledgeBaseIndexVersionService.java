package com.kaoyan.ragqa.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 知识库内容版本号：文档进入/离开可检索集合时 +1。
 * 缓存的键里带这个版本，旧答案不会在资料变化后继续命中；
 * 不删缓存行，交给按时间清理，避免版本切换时做大批量删除。
 */
@Service
public class KnowledgeBaseIndexVersionService {

    private final JdbcTemplate jdbcTemplate;

    public KnowledgeBaseIndexVersionService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public long current(Long knowledgeBaseId) {
        Long version = jdbcTemplate.queryForObject(
                "SELECT index_version FROM knowledge_base WHERE id = ?",
                Long.class, knowledgeBaseId);
        return version == null ? 0L : version;
    }

    /** 与调用方共用事务：文档状态与版本号必须一起提交/回滚。 */
    @Transactional
    public void bump(Long knowledgeBaseId) {
        if (knowledgeBaseId == null) {
            return;
        }
        jdbcTemplate.update(
                "UPDATE knowledge_base SET index_version = index_version + 1 WHERE id = ?",
                knowledgeBaseId);
    }
}
