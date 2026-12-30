package com.kaoyan.ragqa.service.exampoint;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.ExamPointRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.web.dto.ExamPointImportResponse;
import com.kaoyan.ragqa.web.dto.ExamPointRequest;
import com.kaoyan.ragqa.web.dto.ExamPointResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 考点写路径：真实导入 → 回读 → 覆盖更新 → 删除，全部按用户与知识库隔离。
 * 章节路径校验只做提示，不因路径对不上而拒绝导入。
 */
@SpringBootTest
@Transactional
class ExamPointServiceIntegrationTest {

    private static final long USER_ID = 1L;
    private static final long OTHER_USER_ID = 2L;
    private static final String ZERO_VECTOR = "[" + "0,".repeat(511) + "0]";
    private static final String CHAPTER = "第2章 进程管理 > 2.3 线程";

    @Autowired
    private ExamPointService examPointService;

    @Autowired
    private ExamPointRepository examPointRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long knowledgeBaseId;

    @BeforeEach
    void setUp() {
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                USER_ID, "D45-service-" + UUID.randomUUID(), "考点导入测试临时库")).getId();
        Long documentId = jdbcTemplate.queryForObject("""
                INSERT INTO document(knowledge_base_id, file_name, storage_path, status)
                VALUES (?, '进程管理.md', '/tmp/d45-test.md', 'INDEXED')
                RETURNING id
                """, Long.class, knowledgeBaseId);
        jdbcTemplate.update("""
                INSERT INTO chunk(document_id, knowledge_base_id, chunk_index, raw_text, embedding)
                VALUES (?, ?, 0, ?, ?::vector)
                """, documentId, knowledgeBaseId,
                CHAPTER + "\n线程是 CPU 调度的基本单位。", ZERO_VECTOR);
    }

    @Test
    void importsAndListsByImportanceThenChapter() {
        ExamPointImportResponse result = examPointService.importCsv(USER_ID, knowledgeBaseId, csv("""
                章节路径,考点,重要度,题型
                %s,线程与进程的区别,了解,单选
                %s,线程切换的开销,重点,单选/计算
                %s,线程的栈与寄存器,掌握,单选
                """.formatted(CHAPTER, CHAPTER, CHAPTER)));

        assertThat(result.imported()).isEqualTo(3);
        assertThat(result.updated()).isZero();
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.unmatchedChapters()).isEmpty();

        List<ExamPointResponse> points = examPointService.list(USER_ID, knowledgeBaseId);
        assertThat(points).extracting(ExamPointResponse::pointName)
                .containsExactly("线程切换的开销", "线程的栈与寄存器", "线程与进程的区别");
        assertThat(points.get(0).importance()).isEqualTo("KEY");
        assertThat(points.get(0).importanceLabel()).isEqualTo("重点");
        assertThat(points.get(0).questionTypes()).containsExactly("SINGLE_CHOICE", "CALCULATION");
    }

    @Test
    void reimportUpdatesInsteadOfDuplicating() {
        String first = "章节路径,考点,重要度,题型\n" + CHAPTER + ",线程切换,掌握,单选\n";
        String second = "章节路径,考点,重要度,题型\n" + CHAPTER + ",线程切换,重点,计算\n";

        assertThat(examPointService.importCsv(USER_ID, knowledgeBaseId, csv(first)).imported())
                .isEqualTo(1);
        ExamPointImportResponse updated =
                examPointService.importCsv(USER_ID, knowledgeBaseId, csv(second));

        assertThat(updated.imported()).isZero();
        assertThat(updated.updated()).isEqualTo(1);
        assertThat(examPointService.list(USER_ID, knowledgeBaseId)).singleElement()
                .satisfies(point -> {
                    assertThat(point.importance()).isEqualTo("KEY");
                    assertThat(point.questionTypes()).containsExactly("CALCULATION");
                });
    }

    @Test
    void reportsUnmatchedChapterButStillSaves() {
        ExamPointImportResponse result = examPointService.importCsv(USER_ID, knowledgeBaseId, csv("""
                章节路径,考点,重要度,题型
                不存在的章节,某个考点,重点,单选
                """));

        assertThat(result.imported()).isEqualTo(1);
        assertThat(result.unmatchedChapters()).containsExactly("不存在的章节");
    }

    @Test
    void parentChapterWithoutOwnChunkIsStillMatched() {
        ExamPointImportResponse result = examPointService.importCsv(USER_ID, knowledgeBaseId, csv("""
                章节路径,考点,重要度,题型
                第2章 进程管理,进程管理总览,掌握,单选
                """));

        assertThat(result.unmatchedChapters()).isEmpty();
    }

    @Test
    void rejectsOtherUsersKnowledgeBase() {
        assertThatThrownBy(() -> examPointService.importCsv(
                OTHER_USER_ID, knowledgeBaseId, csv("章节路径,考点,重要度,题型\n" + CHAPTER + ",线程,重点,单选\n")))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> examPointService.list(OTHER_USER_ID, knowledgeBaseId))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void deletesOnlyOwnPoints() {
        examPointService.importCsv(USER_ID, knowledgeBaseId, csv(
                "章节路径,考点,重要度,题型\n" + CHAPTER + ",线程,重点,单选\n"));
        long pointId = examPointService.list(USER_ID, knowledgeBaseId).get(0).id();

        assertThatThrownBy(() -> examPointService.delete(OTHER_USER_ID, pointId))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(examPointRepository.list(USER_ID, knowledgeBaseId)).hasSize(1);

        examPointService.delete(USER_ID, pointId);
        assertThat(examPointService.list(USER_ID, knowledgeBaseId)).isEmpty();
    }

    @Test
    void generationListSkipsKnowAndPrefersKey() {
        examPointService.importCsv(USER_ID, knowledgeBaseId, csv("""
                章节路径,考点,重要度,题型
                %s,线程与进程的区别,了解,单选
                %s,线程切换,掌握,单选
                %s,线程调度,重点,单选
                """.formatted(CHAPTER, CHAPTER, CHAPTER)));

        List<ExamPointRepository.ExamPointRow> rows =
                examPointService.listForGeneration(USER_ID, knowledgeBaseId, 10);

        assertThat(rows).extracting(ExamPointRepository.ExamPointRow::pointName)
                .containsExactly("线程调度", "线程切换");
    }

    @Test
    void createsSinglePointAndRejectsDuplicateOrInvalidFields() {
        ExamPointResponse created = examPointService.create(USER_ID, new ExamPointRequest(
                knowledgeBaseId, CHAPTER, "线程切换的开销", "重点", List.of("单选", "计算")));

        assertThat(created.id()).isPositive();
        assertThat(created.pointName()).isEqualTo("线程切换的开销");
        assertThat(created.importance()).isEqualTo("KEY");
        assertThat(created.importanceLabel()).isEqualTo("重点");
        assertThat(created.questionTypes()).containsExactly("SINGLE_CHOICE", "CALCULATION");

        // 同一章节同名考点不允许重复新增，且不会覆盖已有行
        assertThatThrownBy(() -> examPointService.create(USER_ID, new ExamPointRequest(
                knowledgeBaseId, CHAPTER, "线程切换的开销", "了解", List.of("SINGLE_CHOICE"))))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getReason()).contains("已存在同名考点");
                });
        assertThat(examPointService.list(USER_ID, knowledgeBaseId)).singleElement()
                .satisfies(point -> assertThat(point.importance()).isEqualTo("KEY"));

        assertThatThrownBy(() -> examPointService.create(USER_ID, new ExamPointRequest(
                knowledgeBaseId, "", "考点", "KEY", List.of("SINGLE_CHOICE"))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> examPointService.create(USER_ID, new ExamPointRequest(
                knowledgeBaseId, CHAPTER, "考点", "UNKNOWN", List.of("SINGLE_CHOICE"))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> examPointService.create(USER_ID, new ExamPointRequest(
                knowledgeBaseId, CHAPTER, "考点", "KEY", List.of("ESSAY"))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        // 题型不传默认单选
        ExamPointResponse defaultTypes = examPointService.create(USER_ID, new ExamPointRequest(
                knowledgeBaseId, CHAPTER, "默认题型考点", "KEY", null));
        assertThat(defaultTypes.questionTypes()).containsExactly("SINGLE_CHOICE");
    }

    @Test
    void updatesSinglePointAndRejectsConflictsAndForeignUsers() {
        ExamPointResponse first = examPointService.create(USER_ID, new ExamPointRequest(
                knowledgeBaseId, CHAPTER, "线程切换", "重点", List.of("SINGLE_CHOICE")));
        examPointService.create(USER_ID, new ExamPointRequest(
                knowledgeBaseId, CHAPTER, "线程的栈", "掌握", List.of("SINGLE_CHOICE")));

        ExamPointResponse updated = examPointService.update(USER_ID, first.id(),
                new ExamPointRequest(null, CHAPTER, "线程切换的开销", "了解", List.of("CALCULATION")));

        assertThat(updated.id()).isEqualTo(first.id());
        assertThat(updated.pointName()).isEqualTo("线程切换的开销");
        assertThat(updated.importance()).isEqualTo("KNOW");
        assertThat(updated.questionTypes()).containsExactly("CALCULATION");

        // 改成与同章节已有考点同名：冲突 409，不覆盖别人
        assertThatThrownBy(() -> examPointService.update(USER_ID, first.id(),
                new ExamPointRequest(null, CHAPTER, "线程的栈", "KEY", List.of("SINGLE_CHOICE"))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        // 越权或不存在：统一 404
        assertThatThrownBy(() -> examPointService.update(OTHER_USER_ID, first.id(),
                new ExamPointRequest(null, CHAPTER, "别人的修改", "KEY", List.of("SINGLE_CHOICE"))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> examPointService.update(USER_ID, 999_999L,
                new ExamPointRequest(null, CHAPTER, "不存在", "KEY", List.of("SINGLE_CHOICE"))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private static byte[] csv(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
