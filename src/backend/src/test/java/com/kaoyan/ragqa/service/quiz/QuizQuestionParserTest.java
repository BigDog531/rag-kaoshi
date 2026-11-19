package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.repository.QuizRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 出题结果解析：重点锁住“sourceQuote 必须是原文连续子串”这条证据校验，
 * 以及题干指纹对空格/标点不敏感、对内容敏感。
 */
class QuizQuestionParserTest {

    private static final String RAW_TEXT = """
            第2章 进程管理 > 2.3 线程
            线程是 CPU 调度的基本单位，进程是资源分配的基本单位。同一进程内的线程共享地址空间，线程切换不需要切换页表。
            """;

    private static final QuizRepository.SourceChunkRow CHUNK =
            new QuizRepository.SourceChunkRow(11L, 22L, 33L, "操作系统笔记.md", 0, RAW_TEXT);

    private final QuizQuestionParser parser = new QuizQuestionParser();

    @Test
    void parsesFencedJsonAndMatchesQuote() {
        String content = "```json\n" + validJson("线程是 CPU 调度的基本单位") + "\n```";

        QuizQuestionParser.ParsedQuestion parsed =
                parser.parse(content, List.of(CHUNK), "备用.md");

        assertThat(parsed.draft().answer()).isEqualTo("A");
        assertThat(parsed.draft().options()).extracting(QuizOption::key)
                .containsExactly("A", "B", "C", "D");
        assertThat(parsed.draft().tag()).isEqualTo("进程与线程");
        assertThat(parsed.draft().chapterPath()).isEqualTo("第2章 进程管理 > 2.3 线程");
        assertThat(parsed.draft().sourceQuote()).isEqualTo("线程是 CPU 调度的基本单位");
        assertThat(parsed.matchedChunk().chunkId()).isEqualTo(11L);
        assertThat(parsed.matchedChunk().fileName()).isEqualTo("操作系统笔记.md");
        assertThat(parsed.stemHash()).hasSize(64).matches("[0-9a-f]+");
    }

    @Test
    void quoteMatchesAcrossFullWidthPunctuationAndWhitespace() {
        String content = validJson("线程是　CPU　调度的基本单位。");

        QuizQuestionParser.ParsedQuestion parsed =
                parser.parse(content, List.of(CHUNK), null);

        assertThat(parsed.matchedChunk().chunkId()).isEqualTo(11L);
    }

    @Test
    void rejectsFabricatedQuote() {
        String content = validJson("线程切换需要切换页表");

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK), null))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("未在所给资料中找到");
    }

    @Test
    void rejectsQuoteThatDoesNotReachMinimumEffectiveLength() {
        String content = validJson("进程");

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK), null))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("至少需要 8 个有效字符");
    }

    @Test
    void rejectsQuoteThatIsOnlyAColonLeadIn() {
        QuizRepository.SourceChunkRow chunk = new QuizRepository.SourceChunkRow(
                12L, 23L, 33L, "网络笔记.md", 0, "组帧要解决两个主要问题：帧定界和透明传输。");
        String content = validJson("组帧要解决两个主要问题：");

        assertThatThrownBy(() -> parser.parse(content, List.of(chunk), null))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("引导句");
    }

    @Test
    void rejectsWrongOptionCount() {
        String content = """
                {"stem":"进程与线程在资源分配和调度上的主要区别是什么？",
                 "options":[{"key":"A","text":"进程是资源分配的基本单位"},
                            {"key":"B","text":"线程是 CPU 调度的基本单位"},
                            {"key":"C","text":"两者没有区别"}],
                 "answer":"A",
                 "explanation":"原文明确写出进程是资源分配的基本单位、线程是 CPU 调度的基本单位，本题解析足够长。",
                 "sourceQuote":"线程是 CPU 调度的基本单位",
                 "tag":"进程与线程"}
                """;

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK), null))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("恰好包含 4 个选项");
    }

    @Test
    void rejectsDuplicateOptionText() {
        String content = """
                {"stem":"进程与线程在资源分配和调度上的主要区别是什么？",
                 "options":[{"key":"A","text":"线程是 CPU 调度的基本单位"},
                            {"key":"B","text":"线程是CPU调度的基本单位"},
                            {"key":"C","text":"两者都只负责资源分配"},
                            {"key":"D","text":"两者都只负责 CPU 调度"}],
                 "answer":"A",
                 "explanation":"原文明确写出进程是资源分配的基本单位、线程是 CPU 调度的基本单位，本题解析足够长。",
                 "sourceQuote":"线程是 CPU 调度的基本单位",
                 "tag":"进程与线程"}
                """;

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK), null))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("选项正文不能重复");
    }

    @Test
    void rejectsAnswerOutsideOptions() {
        String content = validJson("线程是 CPU 调度的基本单位").replace("\"answer\":\"A\"", "\"answer\":\"E\"");

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK), null))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("answer 必须是 A–D");
    }

    @Test
    void rejectsTooShortExplanation() {
        String content = validJson("线程是 CPU 调度的基本单位")
                .replace("原文明确写出进程是资源分配的基本单位、线程是 CPU 调度的基本单位。B 把两者说反；C、D 都只强调一个职责，与原文不符。",
                        "因为 A 对。");

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK), null))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("解析长度");
    }

    @Test
    void rejectsNonJsonOutput() {
        assertThatThrownBy(() -> parser.parse("抱歉，我无法出题", List.of(CHUNK), null))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("不含 JSON 对象");
    }

    @Test
    void rejectsBrokenJson() {
        assertThatThrownBy(() -> parser.parse("{\"stem\": }", List.of(CHUNK), null))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("不是合法 JSON");
    }

    @Test
    void fallsBackToChunkChapterAndTagWhenModelOmitsThem() {
        String content = """
                {"stem":"进程与线程在资源分配和调度上的主要区别是什么？",
                 "options":[{"key":"A","text":"进程是资源分配的基本单位，线程是 CPU 调度的基本单位"},
                            {"key":"B","text":"线程是资源分配的基本单位，进程是 CPU 调度的基本单位"},
                            {"key":"C","text":"两者都只负责 CPU 调度"},
                            {"key":"D","text":"两者都只负责资源分配"}],
                 "answer":"A",
                 "explanation":"原文明确写出进程是资源分配的基本单位、线程是 CPU 调度的基本单位。B 把两者说反；C、D 都只强调一个职责，与原文不符。",
                 "sourceQuote":"线程是 CPU 调度的基本单位"}
                """;

        QuizQuestionParser.ParsedQuestion parsed = parser.parse(content, List.of(CHUNK), null);

        assertThat(parsed.draft().chapterPath()).isEqualTo("第2章 进程管理 > 2.3 线程");
        assertThat(parsed.draft().tag()).isEqualTo("线程");
    }

    @Test
    void acceptsAnswerMatchingTargetOption() {
        String content = validJson("线程是 CPU 调度的基本单位")
                .replace("\"answer\":\"A\"", "\"answer\":\"C\"");

        QuizQuestionParser.ParsedQuestion parsed =
                parser.parse(content, List.of(CHUNK), null, "c");

        assertThat(parsed.draft().answer()).isEqualTo("C");
    }

    @Test
    void rejectsAnswerThatIgnoresTargetOption() {
        String content = validJson("线程是 CPU 调度的基本单位");

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK), null, "B"))
                .isInstanceOf(QuizQuestionParseException.class)
                .hasMessageContaining("正确答案必须放在 B 项");
    }

    @Test
    void normalizesChapterNumberInTag() {
        String content = validJson("线程是 CPU 调度的基本单位")
                .replace("\"tag\":\"进程与线程\"", "\"tag\":\"2.3 进程与线程\"");

        assertThat(parser.parse(content, List.of(CHUNK), null).draft().tag())
                .isEqualTo("进程与线程");
    }

    @Test
    void truncatesOverlongTag() {
        String longTag = "标签".repeat(80);
        String content = validJson("线程是 CPU 调度的基本单位")
                .replace("\"tag\":\"进程与线程\"", "\"tag\":\"" + longTag + "\"");

        QuizQuestionParser.ParsedQuestion parsed = parser.parse(content, List.of(CHUNK), null);

        assertThat(parsed.draft().tag()).hasSize(100);
    }

    @Test
    void stemHashIgnoresPunctuationAndWhitespaceButNotContent() {
        String first = validJson("线程是 CPU 调度的基本单位")
                .replace("进程与线程在资源分配和调度上的主要区别是什么？", "进程和线程的主要区别是什么？");
        String second = validJson("线程是 CPU 调度的基本单位")
                .replace("进程与线程在资源分配和调度上的主要区别是什么？", "进程和线程的主要区别是什么?");
        String third = validJson("线程是 CPU 调度的基本单位")
                .replace("进程与线程在资源分配和调度上的主要区别是什么？", "线程和进程的相同点是什么？");

        String firstHash = parser.parse(first, List.of(CHUNK), null).stemHash();
        String secondHash = parser.parse(second, List.of(CHUNK), null).stemHash();
        String thirdHash = parser.parse(third, List.of(CHUNK), null).stemHash();

        assertThat(firstHash).isEqualTo(secondHash);
        assertThat(firstHash).isNotEqualTo(thirdHash);
    }

    private static String validJson(String quote) {
        return """
                {"stem":"进程与线程在资源分配和调度上的主要区别是什么？",
                 "options":[{"key":"A","text":"进程是资源分配的基本单位，线程是 CPU 调度的基本单位"},
                            {"key":"B","text":"线程是资源分配的基本单位，进程是 CPU 调度的基本单位"},
                            {"key":"C","text":"两者都只负责 CPU 调度"},
                            {"key":"D","text":"两者都只负责资源分配"}],
                 "answer":"A",
                 "explanation":"原文明确写出进程是资源分配的基本单位、线程是 CPU 调度的基本单位。B 把两者说反；C、D 都只强调一个职责，与原文不符。",
                 "sourceQuote":"%s",
                 "tag":"进程与线程",
                 "chapterPath":"第2章 进程管理 > 2.3 线程"}
                """.formatted(quote);
    }
}
