package com.kaoyan.ragqa.service.analysis;

import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnalysisResultParserTest {

    private static final SearchResultResponse CHUNK_1 = new SearchResultResponse(
            101L, 11L, "第3章 数据链路层.md",
            "第3章 数据链路层 > 3.4 差错控制\nCSMA/CD 用于半双工共享式以太网，需要冲突检测。",
            0.91);

    private static final SearchResultResponse CHUNK_2 = new SearchResultResponse(
            102L, 12L, "第3章 数据链路层.md",
            "第3章 数据链路层 > 3.5 介质访问控制\nCSMA/CA 用于无线局域网，采用确认机制避免冲突。",
            0.88);

    private final AnalysisResultParser parser = new AnalysisResultParser();

    @Test
    void parsesErrorItemWithVerbatimQuoteAndCitation() {
        String content = """
                ```json
                {
                  "summary": "外部回答把 CSMA/CD 与 CSMA/CA 的适用场景写反了。",
                  "items": [
                    {
                      "claim": "CSMA/CD 用于无线局域网",
                      "verdict": "ERROR",
                      "sourceQuote": "CSMA/CD 用于半双工共享式以太网",
                      "citationIndex": 1,
                      "correction": "CSMA/CD 用于半双工共享式以太网；CSMA/CA 才用于无线局域网。",
                      "tag": "3.4 差错控制",
                      "chapterPath": "第3章 数据链路层 > 3.4 差错控制"
                    }
                  ],
                  "userAnswerComment": "你的作答没有提到共享介质这个前提。"
                }
                ```""";

        ParsedAnalysis parsed = parser.parse(content, List.of(CHUNK_1, CHUNK_2));

        assertThat(parsed.verdict()).isEqualTo("HAS_ERROR");
        assertThat(parsed.items()).hasSize(1);
        AnalysisItem item = parsed.items().get(0);
        assertThat(item.verdict()).isEqualTo("ERROR");
        assertThat(item.tag()).isEqualTo("差错控制");
        assertThat(item.chunkId()).isEqualTo(101L);
        assertThat(item.documentId()).isEqualTo(11L);
        assertThat(item.fileName()).isEqualTo("第3章 数据链路层.md");
        assertThat(parsed.citations()).hasSize(1);
        assertThat(parsed.citations().get(0).index()).isEqualTo(1);
        assertThat(parsed.userAnswerComment()).contains("共享介质");
    }

    @Test
    void fallsBackToQuoteMatchWhenCitationIndexIsOutOfRange() {
        String content = """
                {
                  "summary": "无线局域网那一句与资料写法不一致。",
                  "items": [
                    {
                      "claim": "CSMA/CA 不需要确认机制",
                      "verdict": "ERROR",
                      "sourceQuote": "CSMA/CA 用于无线局域网，采用确认机制避免冲突",
                      "citationIndex": 99,
                      "correction": "CSMA/CA 在无线局域网中采用确认机制。",
                      "tag": "介质访问控制"
                    }
                  ]
                }""";

        ParsedAnalysis parsed = parser.parse(content, List.of(CHUNK_1, CHUNK_2));

        assertThat(parsed.items().get(0).chunkId()).isEqualTo(102L);
        assertThat(parsed.citations().get(0).index()).isEqualTo(2);
    }

    @Test
    void rejectsFabricatedQuote() {
        String content = """
                {
                  "summary": "这条引用是模型编造的原文。",
                  "items": [
                    {
                      "claim": "CSMA/CD 可以用于全双工光纤",
                      "verdict": "ERROR",
                      "sourceQuote": "CSMA/CD 可以用于全双工光纤网络",
                      "citationIndex": 1,
                      "correction": "CSMA/CD 只用于半双工共享式以太网。",
                      "tag": "差错控制"
                    }
                  ]
                }""";

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK_1, CHUNK_2)))
                .isInstanceOf(AnalysisParseException.class)
                .hasMessageContaining("未在所给资料中找到");
    }

    @Test
    void rejectsQuoteSpanningTwoChunks() {
        String content = """
                {
                  "summary": "跨块拼接的引用不能算逐字原文。",
                  "items": [
                    {
                      "claim": "两段资料可以拼起来当引用",
                      "verdict": "ERROR",
                      "sourceQuote": "需要冲突检测。CSMA/CA 用于无线局域网",
                      "citationIndex": 1,
                      "correction": "引用必须来自同一段连续原文。",
                      "tag": "差错控制"
                    }
                  ]
                }""";

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK_1, CHUNK_2)))
                .isInstanceOf(AnalysisParseException.class)
                .hasMessageContaining("未在所给资料中找到");
    }

    @Test
    void rejectsErrorWithoutCorrection() {
        String content = """
                {
                  "summary": "判错但没给正确说法，属于不合格输出。",
                  "items": [
                    {
                      "claim": "CSMA/CD 用于无线局域网",
                      "verdict": "ERROR",
                      "sourceQuote": "CSMA/CD 用于半双工共享式以太网",
                      "citationIndex": 1,
                      "correction": "",
                      "tag": "差错控制"
                    }
                  ]
                }""";

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK_1, CHUNK_2)))
                .isInstanceOf(AnalysisParseException.class)
                .hasMessageContaining("correction");
    }

    @Test
    void derivesCorrectWhenThereIsAtLeastOneCorrectItem() {
        String content = """
                {
                  "summary": "大部分说法与资料一致，只有一处资料没覆盖。",
                  "items": [
                    {
                      "claim": "CSMA/CD 用于半双工共享式以太网",
                      "verdict": "CORRECT",
                      "sourceQuote": "CSMA/CD 用于半双工共享式以太网",
                      "citationIndex": 1,
                      "tag": "差错控制"
                    },
                    {
                      "claim": "CSMA/CA 的退避窗口上限是 1024",
                      "verdict": "NOT_COVERED"
                    }
                  ]
                }""";

        ParsedAnalysis parsed = parser.parse(content, List.of(CHUNK_1, CHUNK_2));

        assertThat(parsed.verdict()).isEqualTo("CORRECT");
        assertThat(parsed.items()).hasSize(2);
        assertThat(parsed.items().get(1).verdict()).isEqualTo("NOT_COVERED");
        assertThat(parsed.citations()).hasSize(1);
    }

    @Test
    void allNotCoveredYieldsNotCoveredAndNoCitations() {
        String content = """
                {
                  "summary": "这段回答涉及的内容都不在当前资料范围内。",
                  "items": [
                    {
                      "claim": "BBRv3 使用模型预测带宽",
                      "verdict": "NOT_COVERED",
                      "tag": "拥塞控制"
                    },
                    {
                      "claim": "QUIC 默认使用 TLS 1.3",
                      "verdict": "NOT_COVERED",
                      "tag": "传输层"
                    }
                  ]
                }""";

        ParsedAnalysis parsed = parser.parse(content, List.of(CHUNK_1, CHUNK_2));

        assertThat(parsed.verdict()).isEqualTo("NOT_COVERED");
        assertThat(parsed.citations()).isEmpty();
    }

    @Test
    void rejectsMoreThanEightItems() {
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            if (i > 0) {
                items.append(',');
            }
            items.append("{\"claim\":\"这是第").append(i)
                    .append("条无法用资料判断的说法\",\"verdict\":\"NOT_COVERED\"}");
        }
        String content = "{\"summary\":\"这段回答包含多条无法判断的说法。\",\"items\":["
                + items + "]}";

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK_1, CHUNK_2)))
                .isInstanceOf(AnalysisParseException.class)
                .hasMessageContaining("最多 8 条");
    }

    @Test
    void rejectsContentWithoutJson() {
        assertThatThrownBy(() -> parser.parse("抱歉，我无法分析这段内容。", List.of(CHUNK_1)))
                .isInstanceOf(AnalysisParseException.class)
                .hasMessageContaining("不含 JSON");
    }

    @Test
    void rejectsTooShortSummary() {
        String content = """
                {
                  "summary": "太短",
                  "items": [
                    {
                      "claim": "CSMA/CD 用于半双工共享式以太网",
                      "verdict": "CORRECT",
                      "sourceQuote": "CSMA/CD 用于半双工共享式以太网",
                      "citationIndex": 1,
                      "tag": "差错控制"
                    }
                  ]
                }""";

        assertThatThrownBy(() -> parser.parse(content, List.of(CHUNK_1, CHUNK_2)))
                .isInstanceOf(AnalysisParseException.class)
                .hasMessageContaining("summary");
    }
}
