package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.LlmModelProfile;
import com.kaoyan.ragqa.repository.EvalRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.repository.LlmModelProfileRepository;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.web.dto.EvalCaseRequest;
import com.kaoyan.ragqa.web.dto.EvalDatasetRequest;
import com.kaoyan.ragqa.web.dto.EvalDatasetResponse;
import com.kaoyan.ragqa.web.dto.EvalResultResponse;
import com.kaoyan.ragqa.web.dto.EvalRunRequest;
import com.kaoyan.ragqa.web.dto.EvalRunResponse;
import com.kaoyan.ragqa.web.dto.EvalScoreRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 评测服务：版本号、上限、归属与运行互斥都要在服务层守住。
 * EvalRunner 用 mock，测试只验证「编排与校验」，不真的调模型。
 */
@SpringBootTest
@Transactional
class EvalServiceTest {

    @Autowired
    private EvalService evalService;

    @Autowired
    private EvalRepository repository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private LlmModelProfileRepository profileRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private EvalRunner evalRunner;

    @MockitoBean
    private EvalAutoScoreRunner autoScoreRunner;

    @MockitoBean
    private LlmConfigResolver llmConfigResolver;

    private long knowledgeBaseId;

    @BeforeEach
    void setUp() {
        // 开发库里可能残留手工评测的 RUNNING 行，先按启动恢复的口径清掉
        repository.markStaleRunningFailed();
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, "F11-eval-" + UUID.randomUUID(), "评测测试临时库")).getId();
    }

    @Test
    void sameNameCreatesNextVersion() {
        EvalDatasetResponse first = create("期末冲刺", List.of(caseOf("Q1", "A1")));
        EvalDatasetResponse second = create("期末冲刺", List.of(caseOf("Q2", null)));

        assertThat(first.version()).isEqualTo(1);
        assertThat(second.version()).isEqualTo(2);
        assertThat(second.caseCount()).isEqualTo(1);
        assertThat(second.knowledgeBaseName()).startsWith("F11-eval-");
    }

    @Test
    void rejectsBlankQuestionAndTooManyCases() {
        assertThatThrownBy(() -> create("非法", List.of(caseOf("  ", null))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("第 1 行问题为空");

        List<EvalCaseRequest> tooMany = IntStream.rangeClosed(1, 51)
                .mapToObj(i -> caseOf("Q" + i, null))
                .toList();
        assertThatThrownBy(() -> create("太多", tooMany))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("最多 50 道题");
    }

    @Test
    void startsRunAndRejectsSecondRunningRun() {
        EvalDatasetResponse dataset = create("并发", List.of(caseOf("Q1", null)));
        LlmModelProfile profile = createProfile(1L, "档案A");

        EvalRunResponse run = evalService.startRun(1L,
                new EvalRunRequest(dataset.id(), List.of(profile.getId())));

        assertThat(run.status()).isEqualTo("RUNNING");
        assertThat(run.profileCount()).isEqualTo(1);
        assertThat(run.caseCount()).isEqualTo(1);

        assertThatThrownBy(() -> evalService.startRun(1L,
                new EvalRunRequest(dataset.id(), List.of(profile.getId()))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("已有评测正在运行");
    }

    @Test
    void rejectsProfileOwnedByAnotherUser() {
        EvalDatasetResponse dataset = create("越权", List.of(caseOf("Q1", null)));
        long otherUser = createUser();
        LlmModelProfile otherProfile = createProfile(otherUser, "别人的档案");

        assertThatThrownBy(() -> evalService.startRun(1L,
                new EvalRunRequest(dataset.id(), List.of(otherProfile.getId()))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("模型档案不存在");
    }

    @Test
    void scoresOnlyOwnResultsAndRejectsOutOfRange() {
        EvalDatasetResponse dataset = create("打分", List.of(caseOf("Q1", null)));
        LlmModelProfile profile = createProfile(1L, "档案A");
        Long runId = repository.insertRun(dataset.id(), 1L, 1, 1);
        Long caseId = repository.listEnabledCases(dataset.id()).get(0).id();
        Long resultId = repository.insertResult(runId, caseId, profile.getId(), "档案A", "model",
                "回答", true, "[]", "[]", "ctx", 10, 5, new BigDecimal("0.001"), 100, true, null);

        evalService.score(1L, resultId, new EvalScoreRequest(5, "要点齐全"));

        List<EvalResultResponse> results = evalService.listResults(1L, runId);
        assertThat(results).hasSize(1);
        assertThat(results.get(0).manualScore()).isEqualTo(5);
        assertThat(results.get(0).manualNote()).isEqualTo("要点齐全");

        assertThatThrownBy(() -> evalService.score(1L, resultId, new EvalScoreRequest(6, null)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("1–5 分");
        assertThatThrownBy(() -> evalService.score(2L, resultId, new EvalScoreRequest(5, null)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("评测结果不存在");
    }

    @Test
    void exportsCsvWithBomAndHeader() {
        EvalDatasetResponse dataset = create("导出", List.of(caseOf("Q1", null)));
        LlmModelProfile profile = createProfile(1L, "档案A");
        Long runId = repository.insertRun(dataset.id(), 1L, 1, 1);
        Long caseId = repository.listEnabledCases(dataset.id()).get(0).id();
        repository.insertResult(runId, caseId, profile.getId(), "档案A", "model",
                "回答", false, "[]", "[]", "ctx", 10, 5, null, 100, true, null);

        byte[] csv = evalService.exportCsv(1L, runId);

        assertThat(csv[0] & 0xFF).isEqualTo(0xEF);
        assertThat(new String(csv, java.nio.charset.StandardCharsets.UTF_8))
                .contains("题号,章节,问题,模型")
                .contains("Q1");
    }

    @Test
    void importsCsvAndDerivesNameFromFilename() {
        String csv = "\uFEFF问题,参考答案,章节\n"
                + "Q1,\"A,1\",第一章\n"
                + "Q2,,第二章\n";

        EvalDatasetResponse dataset = evalService.importCsv(1L, knowledgeBaseId, null,
                "408-冲刺.csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThat(dataset.name()).isEqualTo("408-冲刺");
        assertThat(dataset.caseCount()).isEqualTo(2);
    }

    @Test
    void rejectsCsvWithBlankQuestion() {
        String csv = "问题,参考答案\nQ1,A1\n,A2\n";

        assertThatThrownBy(() -> evalService.importCsv(1L, knowledgeBaseId, "坏文件",
                "bad.csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("第 3 行问题为空");
    }

    @Test
    void autoScoreRequiresScorableResultAndOwnership() {
        EvalDatasetResponse dataset = create("自动评分", List.of(caseOf("Q1", null)));
        LlmModelProfile profile = createProfile(1L, "档案A");
        Long runId = repository.insertRun(dataset.id(), 1L, 1, 1);
        Long caseId = repository.listEnabledCases(dataset.id()).get(0).id();
        repository.insertResult(runId, caseId, profile.getId(), "档案A", "model",
                null, false, "[]", "[]", "ctx", 0, 0, null, 10, false, "上游失败");
        repository.markRun(runId, "FAILED", "全部失败");

        assertThatThrownBy(() -> evalService.autoScore(1L, runId))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("没有可自动评分");
        assertThatThrownBy(() -> evalService.autoScore(2L, runId))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("评测轮次不存在");
    }

    @Test
    void autoScoreMarksRunningAndBlocksDuplicateTrigger() {
        EvalDatasetResponse dataset = create("自动评分进行中", List.of(caseOf("Q1", null)));
        LlmModelProfile profile = createProfile(1L, "档案A");
        Long runId = repository.insertRun(dataset.id(), 1L, 1, 1);
        Long caseId = repository.listEnabledCases(dataset.id()).get(0).id();
        repository.insertResult(runId, caseId, profile.getId(), "档案A", "model",
                "回答", true, "[]", "[]", "ctx", 10, 5, null, 100, true, null);
        repository.markRun(runId, "SUCCEEDED", null);
        ResolvedLlmConfig judge = judgeConfig();
        org.mockito.Mockito.when(llmConfigResolver.resolve(1L)).thenReturn(judge);

        EvalRunResponse started = evalService.autoScore(1L, runId);

        assertThat(started.autoScoreStatus()).isEqualTo("RUNNING");
        assertThat(started.autoScoredAt()).isNull();
        org.mockito.Mockito.verify(autoScoreRunner)
                .run(runId, 1L, knowledgeBaseId, judge);

        assertThatThrownBy(() -> evalService.autoScore(1L, runId))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("已在运行");

        repository.finishAutoScore(runId, "SUCCEEDED");
        EvalRunResponse finished = evalService.getRun(1L, runId);
        assertThat(finished.autoScoreStatus()).isEqualTo("SUCCEEDED");
        assertThat(finished.autoScoredAt()).isNotNull();
    }

    private static ResolvedLlmConfig judgeConfig() {
        return new ResolvedLlmConfig(1L, "默认模型",
                new LlmConfig("deepseek", "https://api.deepseek.com/v1",
                        "sk-test", "deepseek-chat", null, null),
                null, null);
    }

    private EvalDatasetResponse create(String name, List<EvalCaseRequest> cases) {
        return evalService.createDataset(1L, new EvalDatasetRequest(name, knowledgeBaseId, cases));
    }

    private static EvalCaseRequest caseOf(String question, String referenceAnswer) {
        return new EvalCaseRequest(question, referenceAnswer, "第一章");
    }

    private LlmModelProfile createProfile(long userId, String name) {
        LlmModelProfile profile = new LlmModelProfile();
        profile.setUserId(userId);
        profile.setName(name);
        profile.setProvider("deepseek");
        profile.setBaseUrl("https://api.deepseek.com");
        profile.setModel("deepseek-chat");
        profile.setApiKeyCipher("cipher");
        profile.setApiKeyMasked("sk-****test");
        profile.setEnabled(true);
        return profileRepository.saveAndFlush(profile);
    }

    private long createUser() {
        String username = "eval_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        return jdbcTemplate.queryForObject("""
                INSERT INTO app_user (username, password_hash, display_name, role)
                VALUES (?, '!', '评测测试用户', 'USER')
                RETURNING id
                """, Long.class, username);
    }
}
