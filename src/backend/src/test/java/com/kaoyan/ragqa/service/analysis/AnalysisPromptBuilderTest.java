package com.kaoyan.ragqa.service.analysis;

import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisPromptBuilderTest {

    private static final SearchResultResponse CHUNK = new SearchResultResponse(
            1L, 2L, "第3章 数据链路层.md",
            "CSMA/CD 用于半双工共享式以太网。", 0.9);

    @Test
    void buildsUserPromptWithAllSectionsAndNumberedSources() {
        String prompt = AnalysisPromptBuilder.userPrompt(
                "CSMA/CD 的适用场景是什么？",
                "CSMA/CD 用于无线局域网。",
                "共享介质。",
                "这是某 AI 的回答",
                List.of(CHUNK),
                List.of("差错控制", "介质访问控制"));

        assertThat(prompt).contains("<题目>").contains("<待判定内容>").contains("<我的作答>")
                .contains("<备注>").contains("<资料>").contains("<已有标签>");
        assertThat(prompt).contains("[1] 来源：第3章 数据链路层.md");
        assertThat(prompt).contains("差错控制、介质访问控制");
        assertThat(prompt).doesNotContain("（无）");
    }

    @Test
    void writesNoneForBlankOptionalSectionsAndTags() {
        String prompt = AnalysisPromptBuilder.userPrompt(
                "题目", "待判定内容", " ", null, List.of(CHUNK), List.of());

        assertThat(prompt).contains("<我的作答>\n（无）\n</我的作答>");
        assertThat(prompt).contains("<备注>\n（无）\n</备注>");
        assertThat(prompt).contains("<已有标签>（暂无，可新建）</已有标签>");
    }

    @Test
    void systemPromptForbidsJudgingUncoveredContentAsError() {
        assertThat(AnalysisPromptBuilder.systemPrompt())
                .contains("NOT_COVERED")
                .contains("禁止判成 ERROR")
                .contains("逐字复制")
                .contains("只输出一个 JSON 对象");
    }

    @Test
    void promptVersionIsPinned() {
        assertThat(AnalysisPromptBuilder.PROMPT_VERSION).isEqualTo("2");
    }

    @Test
    void repairPromptCarriesFailureReason() {
        String repair = AnalysisPromptBuilder.repairPrompt("原始 Prompt", "sourceQuote 未找到");

        assertThat(repair).startsWith("原始 Prompt");
        assertThat(repair).contains("sourceQuote 未找到");
        assertThat(repair).contains("只输出一个 JSON 对象");
    }
}
