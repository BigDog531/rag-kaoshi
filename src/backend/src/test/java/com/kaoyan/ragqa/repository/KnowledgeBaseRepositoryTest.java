package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 集成测试：验证 Flyway 真的跑了、knowledge_base 表建了、种子数据进了。
 * 需要数据库就绪（docker compose up -d db）。
 */
@SpringBootTest
class KnowledgeBaseRepositoryTest {

    @Autowired
    private KnowledgeBaseRepository repo;

    @Test
    void seedDataExists() {
        List<KnowledgeBase> all = repo.findAll();
        // 开发库里可能已有用户新建的库（F8 建库 UI/接口测试产物），这里只校验种子数据存在
        assertThat(all).isNotEmpty();
        assertThat(all).anyMatch(kb -> "四大件".equals(kb.getName()));
        assertThat(all).anyMatch(kb -> "数学".equals(kb.getName()));
        assertThat(all).anyMatch(kb -> "英语".equals(kb.getName()));
        assertThat(all).anyMatch(kb -> "政治".equals(kb.getName()));
    }

    @Test
    void findByNameReturnsFourSubjects() {
        assertThat(repo.findByNameAndUserId("四大件", 1L)).isPresent();
        assertThat(repo.findByNameAndUserId("数学", 1L)).isPresent();
    }

    @Test
    void findByNameReturnsEmptyForUnknown() {
        assertThat(repo.findByNameAndUserId("不存在的库", 1L)).isEmpty();
    }

    @Test
    void findByNameIsScopedToUser() {
        // 同名知识库在其他用户下不存在；查询必须带 userId 才能避免跨用户命中
        assertThat(repo.findByNameAndUserId("四大件", 999_999L)).isEmpty();
    }
}
