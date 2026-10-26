package com.kaoyan.ragqa.service.chunk;

import com.kaoyan.ragqa.config.ParseProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 纯文本分块纯单元测试：段落累积、句子切分、硬切、重叠、边界。 */
class PlainTextSplitterTest {

    private static final int MAX = 200;

    private final PlainTextSplitter splitter = new PlainTextSplitter(
            new ParseProperties(
                    new ParseProperties.Executor(1, 2, 50),
                    new ParseProperties.Chunking(MAX, 40, 20),
                    2_000_000,
                    5000));

    @Test
    void accumulatesParagraphsUnderBudget() {
        String text = "第一段：数据链路层负责相邻节点通信。\n\n第二段：网络层负责路由选择。";

        List<TextChunk> chunks = splitter.split(text);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).text())
                .contains("第一段")
                .contains("第二段");
    }

    @Test
    void splitsLongParagraphOnSentenceBoundaries() {
        String sentence = "链路层负责相邻节点之间的数据传输。";

        List<TextChunk> chunks = splitter.split(sentence.repeat(30));

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk ->
                assertThat(chunk.text().length()).isLessThanOrEqualTo(MAX));
        assertThat(chunks.get(1).text()).startsWith(sentence);
    }

    @Test
    void hardSplitsTextWithoutPunctuation() {
        List<TextChunk> chunks = splitter.split("字".repeat(450));

        assertThat(chunks).hasSize(3);
        assertThat(chunks).allSatisfy(chunk ->
                assertThat(chunk.text().length()).isLessThanOrEqualTo(MAX));
    }

    @Test
    void keepsTextOfExactlyBudgetInOneChunk() {
        String text = "字".repeat(MAX);

        List<TextChunk> chunks = splitter.split(text);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).text()).hasSize(MAX);
    }

    @Test
    void ignoresBlankText() {
        assertThat(splitter.split(" \n\n \t ")).isEmpty();
    }
}
