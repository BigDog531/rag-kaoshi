package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 唯一 RUNNING 任务索引必须在真实提交下验证：
 * 测试事务里的第一行未提交，另一个连接看不到，冲突语义会失真。
 */
@SpringBootTest
class QuizJobUniquenessIntegrationTest {

    private static final long USER_ID = 1L;

    @Autowired
    private QuizRepository repository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long knowledgeBaseId;

    @BeforeEach
    void setUp() {
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                USER_ID, "F12-job-" + UUID.randomUUID(), "出题任务唯一性测试")).getId();
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM quiz_generation_job WHERE knowledge_base_id = ?", knowledgeBaseId);
        jdbcTemplate.update("DELETE FROM knowledge_base WHERE id = ?", knowledgeBaseId);
    }

    @Test
    void rejectsSecondRunningJobAndAllowsRetryAfterFinish() {
        Long first = repository.insertJob(USER_ID, knowledgeBaseId, 10);
        assertThat(repository.hasRunningJob(USER_ID)).isTrue();

        assertThatThrownBy(() -> repository.insertJob(USER_ID, knowledgeBaseId, 10))
                .isInstanceOf(DataIntegrityViolationException.class);

        repository.finishJob(first, "FAILED", "测试收尾");
        Long second = repository.insertJob(USER_ID, knowledgeBaseId, 10);
        assertThat(second).isNotEqualTo(first);
        assertThat(repository.findJob(second)).get()
                .extracting(QuizRepository.JobRow::status).isEqualTo("RUNNING");
    }
}
