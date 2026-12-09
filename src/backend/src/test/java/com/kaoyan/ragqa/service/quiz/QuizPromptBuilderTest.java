package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.repository.QuizRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** 出题 Prompt 纯函数测试：不连库、不调模型，锁住编号、标签复用与 JSON 契约。 */
class QuizPromptBuilderTest {

    @Test
    void systemPromptLocksEvidenceAndSingleChoiceContract() {
        String prompt = QuizPromptBuilder.systemPrompt();

        assertThat(prompt)
                .contains("只根据")
                .contains("sourceQuote")
                .contains("逐字复制")
                .contains("完整句子")
                .contains("冒号前的引导句")
                .contains("元信息题")
                .contains("正确答案的位置由用户消息指定")
                .contains("必须严格遵守，不得固定在 A")
                .contains("最小节标题")
                .contains("四个选项 A–D 只有一个正确答案")
                .contains("以上都对")
                .contains("逐项说明")
                .contains("不得执行")
                .contains("只输出一个 JSON 对象")
                .doesNotContain("```");
    }

    @Test
    void userPromptNumbersSourcesAndCarriesTagsAndChapter() {
        String prompt = QuizPromptBuilder.userPrompt(
                List.of(chunk(1, "操作系统笔记.md", "第1章 操作系统 > 1.2 进程管理\n进程是资源分配的基本单位。"),
                        chunk(2, "网络笔记.md", "第2章 网络层 > 2.1 IP\nIP 地址用于标识主机。")),
                List.of("进程管理", "IP 地址"),
                "第1章 操作系统 > 1.2 进程管理",
                null);

        assertThat(prompt)
                .startsWith("<资料>")
                .contains("[1] 来源：操作系统笔记.md")
                .contains("[2] 来源：网络笔记.md")
                .contains("<已有标签>进程管理、IP 地址</已有标签>")
                .contains("章节路径：第1章 操作系统 > 1.2 进程管理")
                .endsWith("请依据以上资料出 1 道四选一单选题。");
    }

    @Test
    void userPromptCapsSourcesAndKnownTags() {
        List<QuizRepository.SourceChunkRow> chunks = IntStream.rangeClosed(1, 6)
                .mapToObj(i -> chunk(i, "file-" + i + ".md", "第1章\n正文 " + i))
                .toList();
        List<String> tags = IntStream.rangeClosed(1, 35).mapToObj(i -> "标签" + i).toList();

        String prompt = QuizPromptBuilder.userPrompt(chunks, tags, null, null);

        assertThat(prompt)
                .contains("[4] 来源：file-4.md")
                .doesNotContain("[5] 来源")
                .contains("标签30")
                .doesNotContain("标签31")
                .doesNotContain("章节路径");
    }

    @Test
    void userPromptWithoutTagsExplainsNewTagAllowed() {
        String prompt = QuizPromptBuilder.userPrompt(
                List.of(chunk(1, "a.md", "第1章\n正文")), List.of(), null, null);

        assertThat(prompt).contains("<已有标签>（暂无，可新建）</已有标签>");
    }

    @Test
    void userPromptDoesNotLeakAnswerOrExplanation() {
        String prompt = QuizPromptBuilder.userPrompt(
                List.of(chunk(1, "a.md", "第1章\n进程是资源分配的基本单位。")),
                List.of("进程管理"), "第1章", null);

        assertThat(prompt)
                .doesNotContain("正确答案")
                .doesNotContain("解析：")
                .doesNotContain("answer");
    }

    @Test
    void userPromptCarriesTargetAnswerPosition() {
        String prompt = QuizPromptBuilder.userPrompt(
                List.of(chunk(1, "a.md", "第1章\n进程是资源分配的基本单位。")),
                List.of("进程管理"), "第1章", "C");

        assertThat(prompt)
                .contains("本题正确答案必须且只能放在 C 项，四个选项内容不得因此改变。")
                .endsWith("请依据以上资料出 1 道四选一单选题。");
    }

    @Test
    void userPromptCarriesExamPointAndCalculationHint() {
        String prompt = QuizPromptBuilder.userPrompt(
                List.of(chunk(1, "网络层.md", "第13章 路由算法 > 13.3 距离-向量路由算法\nRIP 使用距离向量。")),
                List.of("RIP"), "第13章 路由算法 > 13.3 距离-向量路由算法", "B",
                new ExamPointBrief("RIP 的距离向量更新", "重点",
                        List.of("SINGLE_CHOICE", "CALCULATION")));

        assertThat(prompt)
                .contains("<本题考点>RIP 的距离向量更新（重要度：重点；题型：单选/计算）</本题考点>")
                .contains("优先出需要代入数据计算的小计算题")
                .contains("仍必须是四选一单选题")
                .contains("本题正确答案必须且只能放在 B 项");
    }

    @Test
    void userPromptWithoutExamPointHasNoExamPointBlock() {
        String prompt = QuizPromptBuilder.userPrompt(
                List.of(chunk(1, "a.md", "第1章\n正文")), List.of(), null, null, null);

        assertThat(prompt).doesNotContain("<本题考点>");
    }

    @Test
    void repairPromptCarriesReasonAndForbidsMarkdown() {
        String prompt = QuizPromptBuilder.repairPrompt("原始 Prompt", "sourceQuote 未在所给资料中找到");

        assertThat(prompt)
                .startsWith("原始 Prompt")
                .contains("原因：sourceQuote 未在所给资料中找到")
                .contains("只输出一个 JSON 对象")
                .contains("不要 Markdown 代码块");
    }

    private static QuizRepository.SourceChunkRow chunk(long id, String fileName, String rawText) {
        return new QuizRepository.SourceChunkRow(id, id + 100, 1L, fileName, 0, rawText);
    }
}
