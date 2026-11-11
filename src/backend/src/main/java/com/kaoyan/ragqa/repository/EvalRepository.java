package com.kaoyan.ragqa.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 评测集读写：数据量小、结构简单，用 JdbcTemplate 比四套 JPA 实体更直接。
 * 所有查询都带 user_id，越权返回空而不是 403，避免探测别人的数据是否存在。
 */
@Repository
public class EvalRepository {

    public record DatasetRow(
            Long id, Long userId, Long knowledgeBaseId, String name, int version,
            Instant createdAt, String knowledgeBaseName, long caseCount) {
    }

    public record CaseRow(
            Long id, int seq, String question, String referenceAnswer, String chapter, boolean enabled) {
    }

    public record RunRow(
            Long id, Long datasetId, Long userId, Long knowledgeBaseId, String status,
            int profileCount, int caseCount, Instant startedAt, Instant finishedAt,
            String errorMessage, String datasetName, String autoScoreStatus, Instant autoScoredAt) {
    }

    public record RunProfileRow(Long profileId, String profileName, String model) {
    }

    public record ResultRow(
            Long id, Long caseId, int seq, String chapter, String question, String referenceAnswer,
            String profileName, String model, String answer, boolean grounded, String citationsJson,
            int inputTokens, int outputTokens, BigDecimal cost, int latencyMs,
            boolean success, String errorMessage, Integer manualScore, String manualNote,
            Integer autoScore, String autoNote) {
    }

    private static final String DATASET_SELECT = """
            SELECT d.id, d.user_id, d.knowledge_base_id, d.name, d.version, d.created_at,
                   kb.name AS kb_name,
                   (SELECT COUNT(*) FROM eval_case c WHERE c.dataset_id = d.id) AS case_count
            FROM eval_dataset d
            JOIN knowledge_base kb ON kb.id = d.knowledge_base_id
            """;

    private static final String RUN_SELECT = """
            SELECT r.id, r.dataset_id, r.user_id, r.status, r.profile_count, r.case_count,
                   r.started_at, r.finished_at, r.error_message, d.name AS dataset_name,
                   d.knowledge_base_id AS dataset_kb_id,
                   r.auto_score_status, r.auto_scored_at
            FROM eval_run r
            JOIN eval_dataset d ON d.id = r.dataset_id
            """;

    private static final String RESULT_SELECT = """
            SELECT res.id, res.case_id, c.seq, c.chapter, c.question, c.reference_answer,
                   res.profile_name, res.model, res.answer, res.grounded, res.citations::text AS citations,
                   res.input_tokens, res.output_tokens, res.cost, res.latency_ms,
                   res.success, res.error_message, res.manual_score, res.manual_note,
                   res.auto_score, res.auto_note
            FROM eval_result res
            JOIN eval_case c ON c.id = res.case_id
            JOIN eval_run r ON r.id = res.run_id
            """;

    private static final RowMapper<DatasetRow> DATASET_MAPPER = (rs, rowNum) -> new DatasetRow(
            rs.getLong("id"),
            rs.getLong("user_id"),
            rs.getLong("knowledge_base_id"),
            rs.getString("name"),
            rs.getInt("version"),
            toInstant(rs.getTimestamp("created_at")),
            rs.getString("kb_name"),
            rs.getLong("case_count"));

    private static final RowMapper<RunRow> RUN_MAPPER = (rs, rowNum) -> new RunRow(
            rs.getLong("id"),
            rs.getLong("dataset_id"),
            rs.getLong("user_id"),
            rs.getLong("dataset_kb_id"),
            rs.getString("status"),
            rs.getInt("profile_count"),
            rs.getInt("case_count"),
            toInstant(rs.getTimestamp("started_at")),
            toInstant(rs.getTimestamp("finished_at")),
            rs.getString("error_message"),
            rs.getString("dataset_name"),
            rs.getString("auto_score_status"),
            toInstant(rs.getTimestamp("auto_scored_at")));

    private static final RowMapper<ResultRow> RESULT_MAPPER = (rs, rowNum) -> {
        Integer score = rs.getObject("manual_score", Integer.class);
        Integer autoScore = rs.getObject("auto_score", Integer.class);
        return new ResultRow(
                rs.getLong("id"),
                rs.getLong("case_id"),
                rs.getInt("seq"),
                rs.getString("chapter"),
                rs.getString("question"),
                rs.getString("reference_answer"),
                rs.getString("profile_name"),
                rs.getString("model"),
                rs.getString("answer"),
                rs.getBoolean("grounded"),
                rs.getString("citations"),
                rs.getInt("input_tokens"),
                rs.getInt("output_tokens"),
                rs.getBigDecimal("cost"),
                rs.getInt("latency_ms"),
                rs.getBoolean("success"),
                rs.getString("error_message"),
                score,
                rs.getString("manual_note"),
                autoScore,
                rs.getString("auto_note"));
    };

    private final JdbcTemplate jdbcTemplate;

    public EvalRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public int nextVersion(Long userId, Long knowledgeBaseId, String name) {
        Integer version = jdbcTemplate.queryForObject("""
                SELECT COALESCE(MAX(version), 0) + 1 FROM eval_dataset
                WHERE user_id = ? AND knowledge_base_id = ? AND name = ?
                """, Integer.class, userId, knowledgeBaseId, name);
        return version == null ? 1 : version;
    }

    public Long insertDataset(Long userId, Long knowledgeBaseId, String name, int version) {
        // 用 RETURNING id 而不是 JDBC generated keys：PostgreSQL 会把整行都当作“生成的键”
        return jdbcTemplate.queryForObject("""
                INSERT INTO eval_dataset(user_id, knowledge_base_id, name, version)
                VALUES (?, ?, ?, ?)
                RETURNING id
                """, Long.class, userId, knowledgeBaseId, name, version);
    }

    public void insertCase(Long datasetId, int seq, String question, String referenceAnswer, String chapter) {
        jdbcTemplate.update("""
                INSERT INTO eval_case(dataset_id, seq, question, reference_answer, chapter)
                VALUES (?, ?, ?, ?, ?)
                """, datasetId, seq, question, referenceAnswer, chapter);
    }

    public Optional<DatasetRow> findDataset(Long datasetId, Long userId) {
        return jdbcTemplate.query(DATASET_SELECT + " WHERE d.id = ? AND d.user_id = ?",
                DATASET_MAPPER, datasetId, userId).stream().findFirst();
    }

    public List<DatasetRow> listDatasets(Long userId) {
        return jdbcTemplate.query(DATASET_SELECT + " WHERE d.user_id = ? ORDER BY d.id DESC",
                DATASET_MAPPER, userId);
    }

    public List<CaseRow> listEnabledCases(Long datasetId) {
        return jdbcTemplate.query("""
                SELECT id, seq, question, reference_answer, chapter, enabled
                FROM eval_case WHERE dataset_id = ? AND enabled = TRUE ORDER BY seq ASC
                """, (rs, rowNum) -> new CaseRow(
                rs.getLong("id"),
                rs.getInt("seq"),
                rs.getString("question"),
                rs.getString("reference_answer"),
                rs.getString("chapter"),
                rs.getBoolean("enabled")), datasetId);
    }

    public boolean hasRunning(Long userId) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM eval_run WHERE user_id = ? AND status = 'RUNNING')",
                Boolean.class, userId);
        return Boolean.TRUE.equals(exists);
    }

    public Long insertRun(Long datasetId, Long userId, int profileCount, int caseCount) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO eval_run(dataset_id, user_id, status, profile_count, case_count)
                VALUES (?, ?, 'RUNNING', ?, ?)
                RETURNING id
                """, Long.class, datasetId, userId, profileCount, caseCount);
    }

    public void insertRunProfile(Long runId, Long profileId, String profileName, String model) {
        jdbcTemplate.update("""
                INSERT INTO eval_run_profile(run_id, profile_id, profile_name, model)
                VALUES (?, ?, ?, ?)
                """, runId, profileId, profileName, model);
    }

    public List<RunProfileRow> listRunProfiles(Long runId) {
        return jdbcTemplate.query("""
                SELECT profile_id, profile_name, model FROM eval_run_profile
                WHERE run_id = ? ORDER BY id ASC
                """, (rs, rowNum) -> {
            long profileId = rs.getLong("profile_id");
            return new RunProfileRow(rs.wasNull() ? null : profileId,
                    rs.getString("profile_name"), rs.getString("model"));
        }, runId);
    }

    public Optional<RunRow> findRun(Long runId, Long userId) {
        return jdbcTemplate.query(RUN_SELECT + " WHERE r.id = ? AND r.user_id = ?",
                RUN_MAPPER, runId, userId).stream().findFirst();
    }

    public Optional<RunRow> findRunById(Long runId) {
        return jdbcTemplate.query(RUN_SELECT + " WHERE r.id = ?", RUN_MAPPER, runId)
                .stream().findFirst();
    }

    public List<RunRow> listRuns(Long userId, int limit) {
        return jdbcTemplate.query(RUN_SELECT + " WHERE r.user_id = ? ORDER BY r.id DESC LIMIT ?",
                RUN_MAPPER, userId, limit);
    }

    public void markRun(Long runId, String status, String errorMessage) {
        jdbcTemplate.update("""
                UPDATE eval_run SET status = ?, finished_at = NOW(), error_message = ?
                WHERE id = ?
                """, status, errorMessage, runId);
    }

    /** 服务重启后残留的 RUNNING 永远等不到结果，启动时统一标失败，避免一直 409。 */
    public int markStaleRunningFailed() {
        return jdbcTemplate.update("""
                UPDATE eval_run SET status = 'FAILED', finished_at = NOW(),
                       error_message = '服务重启，评测任务中断，请重新发起'
                WHERE status = 'RUNNING'
                """);
    }

    public Long insertResult(Long runId, Long caseId, Long profileId, String profileName, String model,
                             String answer, boolean grounded, String citationsJson,
                             String chunkIdsJson, String contextHash, int inputTokens, int outputTokens,
                             BigDecimal cost, int latencyMs, boolean success, String errorMessage) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO eval_result(run_id, case_id, profile_id, profile_name, model, answer,
                                        grounded, citations, retrieved_chunk_ids, context_hash,
                                        input_tokens, output_tokens, cost, latency_ms,
                                        success, error_message)
                VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class,
                runId, caseId, profileId, profileName, model, answer, grounded,
                citationsJson == null ? "[]" : citationsJson,
                chunkIdsJson == null ? "[]" : chunkIdsJson,
                contextHash, inputTokens, outputTokens, cost, latencyMs, success, errorMessage);
    }

    public List<ResultRow> listResults(Long runId, Long userId) {
        return jdbcTemplate.query(RESULT_SELECT
                + " WHERE res.run_id = ? AND r.user_id = ? ORDER BY c.seq ASC, res.id ASC",
                RESULT_MAPPER, runId, userId);
    }

    /** 只有成功且真的有回答的结果才值得让裁判打分。 */
    public List<ResultRow> listScorableResults(Long runId, Long userId) {
        return jdbcTemplate.query(RESULT_SELECT + """
                 WHERE res.run_id = ? AND r.user_id = ?
                   AND res.success = TRUE AND res.answer IS NOT NULL AND res.answer <> ''
                 ORDER BY c.seq ASC, res.id ASC
                """, RESULT_MAPPER, runId, userId);
    }

    public int countScorableResults(Long runId, Long userId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM eval_result res
                JOIN eval_run r ON r.id = res.run_id
                WHERE res.run_id = ? AND r.user_id = ?
                  AND res.success = TRUE AND res.answer IS NOT NULL AND res.answer <> ''
                """, Integer.class, runId, userId);
        return count == null ? 0 : count;
    }

    /**
     * 抢占自动评分：条件更新保证连点两次只有一次能拿到。
     * 返回 0 表示已有任务在跑，调用方回 409。
     */
    public int beginAutoScore(Long runId, Long userId) {
        return jdbcTemplate.update("""
                UPDATE eval_run
                SET auto_score_status = 'RUNNING', auto_scored_at = NULL
                WHERE id = ? AND user_id = ? AND status <> 'RUNNING'
                  AND (auto_score_status IS NULL OR auto_score_status <> 'RUNNING')
                """, runId, userId);
    }

    public void finishAutoScore(Long runId, String status) {
        jdbcTemplate.update("""
                UPDATE eval_run SET auto_score_status = ?, auto_scored_at = NOW()
                WHERE id = ?
                """, status, runId);
    }

    public int updateAutoScore(Long resultId, Long userId, Integer score, String note) {
        return jdbcTemplate.update("""
                UPDATE eval_result res
                SET auto_score = ?, auto_note = ?
                FROM eval_run r
                WHERE res.run_id = r.id AND res.id = ? AND r.user_id = ?
                """, score, note, resultId, userId);
    }

    /** 重启后残留的自动评分任务不会再有结果，标失败让用户可以重新点。 */
    public int markStaleAutoScoreFailed() {
        return jdbcTemplate.update("""
                UPDATE eval_run SET auto_score_status = 'FAILED', auto_scored_at = NOW()
                WHERE auto_score_status = 'RUNNING'
                """);
    }

    /** 打分必须校验 run 归属，避免拿到别人的 resultId 改分。 */
    public int updateScore(Long resultId, Long userId, Integer score, String note) {
        return jdbcTemplate.update("""
                UPDATE eval_result res
                SET manual_score = ?, manual_note = ?
                FROM eval_run r
                WHERE res.run_id = r.id AND res.id = ? AND r.user_id = ?
                """, score, note, resultId, userId);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
