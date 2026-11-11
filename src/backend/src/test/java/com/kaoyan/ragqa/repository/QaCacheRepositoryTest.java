package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.service.chat.CacheScope;
import com.kaoyan.ragqa.service.chat.QaCacheService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** 缓存表的作用域隔离与相似查询：任何一项键变化都不能串答案。 */
@SpringBootTest
@Transactional
class QaCacheRepositoryTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private QaCacheRepository repository;

    private long user;
    private long otherUser;
    private long knowledgeBase;
    private float[] firstVector;
    private float[] secondVector;

    @BeforeEach
    void setUp() {
        user = createUser();
        otherUser = createUser();
        knowledgeBase = jdbcTemplate.queryForObject("""
                INSERT INTO knowledge_base (user_id, name, description)
                VALUES (?, ?, '缓存测试知识库')
                RETURNING id
                """, Long.class, user, "cache_test_" + UUID.randomUUID().toString().substring(0, 8));
        firstVector = vector(0);
        secondVector = vector(1);
    }

    @Test
    void exactLookupRequiresEveryScopeKeyToMatch() {
        CacheScope scope = scope("deepseek-chat", "1", 0);
        String hash = QaCacheService.hash("什么是 CSMA/CD？");
        repository.insert(scope, hash, "什么是 CSMA/CD？", firstVector, "答案", "[]", true);

        assertThat(repository.findExact(scope, hash)).isPresent();

        assertThat(repository.findExact(new CacheScope(otherUser, knowledgeBase, "deepseek-chat", "1", 0), hash))
                .isEmpty();
        assertThat(repository.findExact(scope("deepseek-reasoner", "1", 0), hash)).isEmpty();
        assertThat(repository.findExact(scope("deepseek-chat", "2", 0), hash)).isEmpty();
        assertThat(repository.findExact(scope("deepseek-chat", "1", 1), hash)).isEmpty();
    }

    @Test
    void similarLookupReturnsNearestRowWithCosineScore() {
        CacheScope scope = scope("deepseek-chat", "1", 0);
        repository.insert(scope, QaCacheService.hash("问题一"), "问题一", firstVector, "答案一", "[]", true);
        repository.insert(scope, QaCacheService.hash("问题二"), "问题二", secondVector, "答案二", "[]", false);

        Optional<QaCacheRepository.CacheRow> hit = repository.findSimilar(scope, firstVector);

        assertThat(hit).isPresent();
        assertThat(hit.get().answer()).isEqualTo("答案一");
        assertThat(hit.get().score()).isCloseTo(1.0, within(1e-6));

        Optional<QaCacheRepository.CacheRow> orthogonal =
                repository.findSimilar(scope, vector(2));
        assertThat(orthogonal).isPresent();
        assertThat(orthogonal.get().score()).isCloseTo(0.0, within(1e-6));
    }

    @Test
    void recordHitIncrementsCountAndTouchesLastHit() {
        CacheScope scope = scope("deepseek-chat", "1", 0);
        String hash = QaCacheService.hash("问题");
        repository.insert(scope, hash, "问题", firstVector, "答案", "[]", true);
        Long id = repository.findExact(scope, hash).orElseThrow().id();

        repository.recordHit(id);

        Integer hits = jdbcTemplate.queryForObject(
                "SELECT hit_count FROM qa_cache WHERE id = ?", Integer.class, id);
        assertThat(hits).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT last_hit_at IS NOT NULL FROM qa_cache WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    @Test
    void cleanupDeletesOnlyIdleRows() {
        CacheScope scope = scope("deepseek-chat", "1", 0);
        repository.insert(scope, QaCacheService.hash("旧问题"), "旧问题", firstVector, "旧答案", "[]", true);
        repository.insert(scope, QaCacheService.hash("常用问题"), "常用问题", secondVector, "常用答案", "[]", true);
        jdbcTemplate.update("""
                UPDATE qa_cache
                SET created_at = NOW() - INTERVAL '3 days',
                    last_hit_at = CASE WHEN question_text = '常用问题' THEN NOW() ELSE NULL END
                """);

        repository.deleteOlderThan(1);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM qa_cache WHERE question_text = '旧问题'", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM qa_cache WHERE question_text = '常用问题'", Integer.class)).isEqualTo(1);
    }

    private CacheScope scope(String model, String promptVersion, long indexVersion) {
        return new CacheScope(user, knowledgeBase, model, promptVersion, indexVersion);
    }

    private long createUser() {
        String username = "cache_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        return jdbcTemplate.queryForObject("""
                INSERT INTO app_user (username, password_hash, display_name, role)
                VALUES (?, '!', '缓存测试用户', 'USER')
                RETURNING id
                """, Long.class, username);
    }

    private static float[] vector(int index) {
        float[] values = new float[512];
        values[index] = 1f;
        return values;
    }
}
