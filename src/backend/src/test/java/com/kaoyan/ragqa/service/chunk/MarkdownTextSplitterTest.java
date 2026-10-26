package com.kaoyan.ragqa.service.chunk;

import com.kaoyan.ragqa.config.ParseProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Markdown 分块纯单元测试：不启动 Spring、不连库。
 * 用较小的 max/overlap 让 fixture 保持可读，规则与生产参数一致。
 */
class MarkdownTextSplitterTest {

    private static final int MAX = 200;
    private static final int OVERLAP = 40;
    private static final int MIN = 20;

    private final MarkdownTextSplitter splitter = new MarkdownTextSplitter(properties(MAX, OVERLAP, MIN));

    @Test
    void keepsHeadingPathForEveryChunk() {
        String markdown = """
                # 计算机网络
                ## 数据链路层
                ### CSMA/CD
                CSMA/CD 是载波监听多点接入/碰撞检测协议。
                ### 以太网帧
                以太网帧包含目的地址与源地址。
                """;

        List<TextChunk> chunks = splitter.split(markdown);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(chunk ->
                assertThat(chunk.headingPath()).startsWith("计算机网络"));
        assertThat(chunks).anySatisfy(chunk ->
                assertThat(chunk.headingPath()).contains("数据链路层 > CSMA/CD"));
        assertThat(chunks).anySatisfy(chunk ->
                assertThat(chunk.text()).contains("载波监听多点接入"));
    }

    @Test
    void splitsLongSectionWithSentenceOverlap() {
        String sentence = "数据链路层负责相邻节点之间的数据传输。";
        String markdown = "# 网络\n## 数据链路层\n" + sentence.repeat(20);

        List<TextChunk> chunks = splitter.split(markdown);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.text().length()).isLessThanOrEqualTo(MAX));
        // 下一块以上一块的最后一句开头，说明重叠取自完整句子
        assertThat(chunks.get(1).text()).startsWith(sentence);
    }

    @Test
    void keepsSmallTableIntact() {
        String markdown = """
                # 网络
                ## 帧格式
                | 字段 | 长度 |
                | --- | --- |
                | 目的地址 | 6 |
                | 源地址 | 6 |
                """;

        List<TextChunk> chunks = splitter.split(markdown);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).text())
                .contains("| 字段 | 长度 |")
                .contains("| 目的地址 | 6 |")
                .contains("| 源地址 | 6 |");
    }

    @Test
    void repeatsTableHeaderWhenTableExceedsBudget() {
        StringBuilder table = new StringBuilder("| 字段 | 说明 |\n| --- | --- |\n");
        for (int i = 0; i < 40; i++) {
            table.append("| 字段").append(i).append(" | 说明").append(i).append(" |\n");
        }

        List<TextChunk> chunks = splitter.split("# 网络\n## 表\n" + table);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk ->
                assertThat(chunk.text()).startsWith("| 字段 | 说明 |\n| --- | --- |"));
    }

    @Test
    void keepsCodeFenceWhenSplittingLongBlock() {
        StringBuilder code = new StringBuilder("```java\n");
        for (int i = 0; i < 60; i++) {
            code.append("int value").append(i).append(" = ").append(i).append(";\n");
        }
        code.append("```");

        List<TextChunk> chunks = splitter.split("# 网络\n## 代码\n" + code);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.text()).startsWith("```java");
            assertThat(chunk.text()).endsWith("```");
        });
    }

    @Test
    void ignoresWhitespaceOnlyInput() {
        assertThat(splitter.split("  \n\n   \n")).isEmpty();
    }

    @Test
    void mergesSmallBlocksWithinBudget() {
        String markdown = "# 网络\n## 小节\n第一段很短。\n\n第二段也很短。";

        List<TextChunk> chunks = splitter.split(markdown);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).text()).contains("第一段很短").contains("第二段也很短");
    }

    private static ParseProperties properties(int maxChars, int overlapChars, int minChars) {
        return new ParseProperties(
                new ParseProperties.Executor(1, 2, 50),
                new ParseProperties.Chunking(maxChars, overlapChars, minChars),
                2_000_000,
                5000);
    }
}
