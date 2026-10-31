package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 引用后处理测试：编号越界清理、未命中免责声明、引用全量映射与落库 JSON。
 */
class CitationSupportTest {

    private static final List<SearchResultResponse> HITS = List.of(
            new SearchResultResponse(1001L, 247L, "408-计算机网络.md", "片段一", 0.75634),
            new SearchResultResponse(1002L, 247L, "408-计算机网络.md", "片段二", 0.5));

    @Test
    void mapsHitsToCitationsStartingAtOneAndRoundsScore() {
        List<CitationResponse> citations = CitationSupport.toCitations(HITS);

        assertThat(citations).hasSize(2);
        assertThat(citations.get(0).index()).isEqualTo(1);
        assertThat(citations.get(0).chunkId()).isEqualTo(1001L);
        assertThat(citations.get(0).documentId()).isEqualTo(247L);
        assertThat(citations.get(0).fileName()).isEqualTo("408-计算机网络.md");
        assertThat(citations.get(0).score()).isEqualTo(0.7563);
        assertThat(citations.get(1).index()).isEqualTo(2);
    }

    @Test
    void emptyHitsProduceEmptyCitations() {
        assertThat(CitationSupport.toCitations(List.of())).isEmpty();
        assertThat(CitationSupport.toCitations(null)).isEmpty();
    }

    @Test
    void keepsValidCitationsAndDeletesOutOfRange() {
        CitationSupport.CleanedAnswer cleaned =
                CitationSupport.cleanAnswer("依据[1]，另见[2]、[0]与[9]。", true, 2);

        assertThat(cleaned.content()).isEqualTo("依据[1]，另见[2]、与。");
        assertThat(cleaned.disclaimerAdded()).isFalse();
    }

    @Test
    void ungroundedRemovesAllCitationsAndAppendsDisclaimer() {
        CitationSupport.CleanedAnswer cleaned =
                CitationSupport.cleanAnswer("答案[1][2]", false, 2);

        assertThat(cleaned.content()).doesNotContain("[1]").doesNotContain("[2]");
        assertThat(cleaned.content()).contains("知识库未覆盖");
        assertThat(cleaned.content()).contains("以上为模型通用知识，仅供参考");
        assertThat(cleaned.disclaimerAdded()).isTrue();
    }

    @Test
    void ungroundedDoesNotDuplicateExistingDisclaimer() {
        CitationSupport.CleanedAnswer cleaned =
                CitationSupport.cleanAnswer("知识库未覆盖，以下为通用知识", false, 0);

        assertThat(cleaned.content()).isEqualTo("知识库未覆盖，以下为通用知识");
        assertThat(cleaned.disclaimerAdded()).isFalse();
    }

    @Test
    void groundedAnswerWithoutMarkersIsLeftUntouched() {
        CitationSupport.CleanedAnswer cleaned =
                CitationSupport.cleanAnswer("模型没有标编号，但资料确实命中", true, 2);

        assertThat(cleaned.content()).isEqualTo("模型没有标编号，但资料确实命中");
        assertThat(cleaned.disclaimerAdded()).isFalse();
    }

    @Test
    void serializesCitationsAsJsonArray() {
        assertThat(CitationSupport.citationsJson(null)).isEqualTo("[]");
        assertThat(CitationSupport.citationsJson(List.of()))
                .isEqualTo("[]");

        String json = CitationSupport.citationsJson(CitationSupport.toCitations(HITS));
        assertThat(json).contains("\"index\":1").contains("\"chunkId\":1001")
                .contains("\"fileName\":\"408-计算机网络.md\"");
    }
}
