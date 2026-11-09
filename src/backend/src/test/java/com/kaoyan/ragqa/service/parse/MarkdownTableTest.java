package com.kaoyan.ragqa.service.parse;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** OOXML 表格转 Markdown：表头/分隔行、管道符转义、换行压平、短行补齐。 */
class MarkdownTableTest {

    @Test
    void rendersHeaderSeparatorAndDataRows() {
        String markdown = MarkdownTable.toMarkdown(List.of(
                List.of("协议", "层次"),
                List.of("CSMA/CD", "数据链路层"),
                List.of("IP", "网络层")));

        assertThat(markdown).isEqualTo("""
                | 协议 | 层次 |
                | --- | --- |
                | CSMA/CD | 数据链路层 |
                | IP | 网络层 |""");
    }

    @Test
    void escapesPipesAndFlattensLineBreaks() {
        String markdown = MarkdownTable.toMarkdown(List.of(
                List.of("列A", "列B"),
                List.of("a|b", "第一行\n第二行")));

        assertThat(markdown).contains("| a\\|b | 第一行 第二行 |");
    }

    @Test
    void padsShortRowsToMaxColumnCount() {
        String markdown = MarkdownTable.toMarkdown(List.of(
                List.of("A", "B", "C"),
                List.of("1")));

        assertThat(markdown).contains("| 1 |  |  |");
    }

    @Test
    void returnsEmptyForEmptyInput() {
        assertThat(MarkdownTable.toMarkdown(List.of())).isEmpty();
        assertThat(MarkdownTable.toMarkdown(List.of(List.of()))).isEmpty();
    }
}
