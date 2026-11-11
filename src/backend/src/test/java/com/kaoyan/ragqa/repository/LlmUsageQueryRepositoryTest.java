package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.web.dto.UsageRecordResponse;
import com.kaoyan.ragqa.web.dto.UsageSummaryResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class LlmUsageQueryRepositoryTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private LlmUsageQueryRepository repository;

    @Test
    void summaryIsScopedToCurrentUser() {
        long user = createUser();
        long other = createUser();
        insertUsage(user, "deepseek-chat", 10, 5, true, new BigDecimal("0.001200"));
        insertUsage(user, "deepseek-chat", 20, 10, false, null);
        insertUsage(other, "other-model", 999, 999, false, new BigDecimal("9.99"));

        UsageSummaryResponse summary = repository.summary(user, 7);

        assertThat(summary.requests()).isEqualTo(2);
        assertThat(summary.cachedRequests()).isEqualTo(1);
        assertThat(summary.inputTokens()).isEqualTo(30);
        assertThat(summary.outputTokens()).isEqualTo(15);
        assertThat(summary.estimatedRequests()).isZero();
        assertThat(summary.cost()).isEqualByComparingTo("0.001200");
        assertThat(summary.byModel()).hasSize(1);
        assertThat(summary.byModel().get(0).model()).isEqualTo("deepseek-chat");
        assertThat(summary.byModel().get(0).requests()).isEqualTo(2);
    }

    @Test
    void recentRecordsAreScopedAndOrdered() {
        long user = createUser();
        long other = createUser();
        insertUsage(user, "deepseek-chat", 1, 1, false, null);
        insertUsage(user, "deepseek-chat", 2, 2, false, null);
        insertUsage(other, "other-model", 3, 3, false, null);

        List<UsageRecordResponse> records = repository.recent(user, 10);

        assertThat(records).hasSize(2);
        assertThat(records).allMatch(record -> record.model().equals("deepseek-chat"));
        assertThat(records.get(0).createdAt()).isAfterOrEqualTo(records.get(records.size() - 1).createdAt());
    }

    private long createUser() {
        String username = "usage_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        return jdbcTemplate.queryForObject("""
                INSERT INTO app_user (username, password_hash, display_name, role)
                VALUES (?, '!', '用量测试用户', 'USER')
                RETURNING id
                """, Long.class, username);
    }

    private void insertUsage(long userId,
                             String model,
                             int inputTokens,
                             int outputTokens,
                             boolean cached,
                             BigDecimal cost) {
        jdbcTemplate.update("""
                INSERT INTO llm_usage
                    (user_id, call_type, provider, model, input_tokens, output_tokens,
                     estimated, cached, success, latency_ms, cost)
                VALUES (?, 'CHAT_SYNC', 'deepseek', ?, ?, ?, FALSE, ?, TRUE, 100, ?)
                """, userId, model, inputTokens, outputTokens, cached, cost);
    }
}
