package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.web.dto.UsageRecordResponse;
import com.kaoyan.ragqa.web.dto.UsageSummaryResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;

/** 用量页的只读查询；写入口只有 LlmUsageRecorder。 */
@Repository
public class LlmUsageQueryRepository {

    private static final String SUMMARY_SQL = """
            SELECT COUNT(*) AS requests,
                   COALESCE(SUM(CASE WHEN cached THEN 1 ELSE 0 END), 0) AS cached_requests,
                   COALESCE(SUM(input_tokens), 0) AS input_tokens,
                   COALESCE(SUM(output_tokens), 0) AS output_tokens,
                   COALESCE(SUM(CASE WHEN estimated THEN 1 ELSE 0 END), 0) AS estimated_requests,
                   SUM(cost) AS cost
            FROM llm_usage
            WHERE user_id = ? AND created_at >= NOW() - CAST(? AS interval)
            """;

    private static final String BY_MODEL_SQL = """
            SELECT model,
                   COUNT(*) AS requests,
                   COALESCE(SUM(input_tokens), 0) AS input_tokens,
                   COALESCE(SUM(output_tokens), 0) AS output_tokens,
                   SUM(cost) AS cost
            FROM llm_usage
            WHERE user_id = ? AND created_at >= NOW() - CAST(? AS interval)
            GROUP BY model
            ORDER BY requests DESC, model ASC
            """;

    private static final String RECENT_SQL = """
            SELECT id, created_at, provider, model, call_type, input_tokens, output_tokens,
                   estimated, cached, success, latency_ms, cost, error_message
            FROM llm_usage
            WHERE user_id = ?
            ORDER BY created_at DESC, id DESC
            LIMIT ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public LlmUsageQueryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public UsageSummaryResponse summary(Long userId, int days) {
        String interval = days + " days";
        UsageSummaryResponse totals = jdbcTemplate.query(SUMMARY_SQL, rs -> {
            if (!rs.next()) {
                return new UsageSummaryResponse(0, 0, 0, 0, 0, null, List.of());
            }
            return new UsageSummaryResponse(
                    rs.getLong("requests"),
                    rs.getLong("cached_requests"),
                    rs.getLong("input_tokens"),
                    rs.getLong("output_tokens"),
                    rs.getLong("estimated_requests"),
                    rs.getBigDecimal("cost"),
                    List.of());
        }, userId, interval);
        List<UsageSummaryResponse.ModelUsage> byModel = jdbcTemplate.query(BY_MODEL_SQL,
                (rs, rowNum) -> new UsageSummaryResponse.ModelUsage(
                        rs.getString("model"),
                        rs.getLong("requests"),
                        rs.getLong("input_tokens"),
                        rs.getLong("output_tokens"),
                        rs.getBigDecimal("cost")),
                userId, interval);
        return new UsageSummaryResponse(
                totals.requests(),
                totals.cachedRequests(),
                totals.inputTokens(),
                totals.outputTokens(),
                totals.estimatedRequests(),
                totals.cost(),
                byModel);
    }

    public List<UsageRecordResponse> recent(Long userId, int limit) {
        return jdbcTemplate.query(RECENT_SQL, (rs, rowNum) -> toRecord(rs), userId, limit);
    }

    private static UsageRecordResponse toRecord(ResultSet rs) throws SQLException {
        OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
        BigDecimal cost = rs.getBigDecimal("cost");
        return new UsageRecordResponse(
                rs.getLong("id"),
                createdAt == null ? null : createdAt.toInstant(),
                rs.getString("provider"),
                rs.getString("model"),
                rs.getString("call_type"),
                rs.getInt("input_tokens"),
                rs.getInt("output_tokens"),
                rs.getBoolean("estimated"),
                rs.getBoolean("cached"),
                rs.getBoolean("success"),
                rs.getInt("latency_ms"),
                cost,
                rs.getString("error_message"));
    }
}
