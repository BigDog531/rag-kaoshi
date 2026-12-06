package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.service.retrieval.RetrievalAuditService.AuditResult;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 计网六章的覆盖审计 + 召回评测入口（手动运行）。
 *
 * 审计逻辑已提取到 {@link RetrievalAuditService}，本测试只负责：
 * 1) 找到金标对应的知识库；2) 调服务跑一轮；3) 把回归护栏变成测试断言。
 * 上传后自动触发走 {@link RetrievalAuditScheduler}，两者共用同一份逻辑，避免“测试绿、线上红”。
 *
 * 默认 CI 排除（real-model），手动运行：
 * .\mvnw.cmd -B -ntp -Dtest=RetrievalAuditTest -Dgroups=recall-audit test
 */
@Tag("real-model")
@Tag("recall-audit")
@SpringBootTest
class RetrievalAuditTest {

    private static final int EXPECTED_TOP_K = 8;
    private static final double RECALL_AT_8_FLOOR = 0.85;

    private static final List<Path> DATA_DIR_CANDIDATES = List.of(
            Paths.get("..", "..", "docs", "proof", "retrieval-audit"),
            Paths.get("docs", "proof", "retrieval-audit"));

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RetrievalAuditService auditService;

    @Test
    void auditCoverageAndRecall() throws Exception {
        Path dataDir = resolveDataDir();
        Path goldFile = dataDir.resolve("gold-408-network.json");
        Assumptions.assumeTrue(Files.exists(goldFile),
                "缺少 " + dataDir + " 下的 gold-408-network.json");

        GoldSet gold = objectMapper.readValue(goldFile.toFile(), GoldSet.class);
        assertThat(gold.questions()).as("金标题至少 20 道").hasSizeGreaterThanOrEqualTo(20);
        assertThat(gold.questions()).extracting(GoldQuestion::id).as("题号不能重复")
                .doesNotHaveDuplicates();
        assertThat(gold.topK()).as("JSON 里的 topK 必须与评测口径一致").isEqualTo(EXPECTED_TOP_K);

        Long kbId = jdbcTemplate.query(
                "SELECT id FROM knowledge_base WHERE name = ? ORDER BY id LIMIT 1",
                rs -> rs.next() ? rs.getLong(1) : null,
                gold.knowledgeBaseName());
        assertThat(kbId).as("知识库「%s」必须存在", gold.knowledgeBaseName()).isNotNull();

        AuditResult result = auditService.audit(kbId, "manual-test");

        assertThat(result.status())
                .as("审计未通过：%s；未命中=%s；标注异常=%s；缺口题被补齐=%s",
                        result.message(), result.missedQuestionIds(),
                        result.annotationErrors(), result.unexpectedCoverage())
                .isEqualTo(AuditResult.Status.PASS);
        assertThat(result.totalQuestions()).isGreaterThanOrEqualTo(20);
        assertThat(result.topK()).isEqualTo(EXPECTED_TOP_K);
        assertThat(result.annotationErrors())
                .as("以下锚点解析不到任何块，说明金标标注错误")
                .isEmpty();
        assertThat(result.unexpectedCoverage())
                .as("以下 expectMissing 题已能解析到块，说明资料已补齐，请复核后改标注")
                .isEmpty();
        assertThat(result.recallAtTopK())
                .as("recall@8 跌破回归下限 %.2f（未命中：%s）", RECALL_AT_8_FLOOR,
                        result.missedQuestionIds())
                .isGreaterThanOrEqualTo(RECALL_AT_8_FLOOR);
        assertThat(result.reportFile()).as("审计报告必须落盘").isNotNull();
        assertThat(Files.readString(result.reportFile(), StandardCharsets.UTF_8))
                .as("报告状态必须与返回值一致")
                .contains("审计状态：PASS");
    }

    private static Path resolveDataDir() {
        for (Path candidate : DATA_DIR_CANDIDATES) {
            if (Files.isDirectory(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        return DATA_DIR_CANDIDATES.get(0).toAbsolutePath().normalize();
    }

    record GoldQuestion(String id, String chapter, String section, String expectedFile, String anchor,
                        String question, String source, boolean expectMissing, String note) {
    }

    record GoldSet(String knowledgeBaseName, int topK, List<GoldQuestion> questions) {
    }
}
