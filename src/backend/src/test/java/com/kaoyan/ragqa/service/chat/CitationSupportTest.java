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

    /** D97：模型自述资料未覆盖的常见措辞都要能识别，普通回答不能误判。 */
    @Test
    void declaresNotCoveredMatchesModelDisclaimers() {
        assertThat(CitationSupport.declaresNotCovered(
                "【结论】量子计算中的 Shor 算法——知识库未覆盖本题的直接答案（模型知识，资料未覆盖）。"))
                .isTrue();
        assertThat(CitationSupport.declaresNotCovered("知识库未覆盖，以下为通用知识")).isTrue();
        assertThat(CitationSupport.declaresNotCovered("该结论资料未覆盖，仅供补充")).isTrue();
        assertThat(CitationSupport.declaresNotCovered("资料不能支撑该推导")).isTrue();
        assertThat(CitationSupport.declaresNotCovered("知识库没有覆盖这个考点")).isTrue();
        // D101：换一种说法也要认
        assertThat(CitationSupport.declaresNotCovered("知识库中未覆盖该内容，以下为通用知识")).isTrue();
        assertThat(CitationSupport.declaresNotCovered("资料里没有提到量子计算")).isTrue();
        assertThat(CitationSupport.declaresNotCovered("资料中没有关于 Shor 算法的内容，无法作答")).isTrue();
        assertThat(CitationSupport.declaresNotCovered("检索结果无法支撑该推导。")).isTrue();
        assertThat(CitationSupport.declaresNotCovered("以下为模型补充，资料未覆盖。")).isTrue();
    }

    /**
     * D114：只有「整题未覆盖」才降级。实测案例——问「图是什么？作用于啥」时【结论】已引用资料（[1]..[12]），
     * 只对「作用」补注了「（模型知识，资料未覆盖）」，旧口径会清空整条回答的 12 条引用；新口径必须保留。
     */
    @Test
    void keepsGroundedWhenPartialMarkerAppearsButConclusionCitesSources() {
        String answer = "【结论】\n"
                + "- 图 G = (V, E)：V 是顶点、E 是边 [1]。\n"
                + "- 它的“作用”在资料里体现为多对多逻辑结构 [1]；资料未展开讲具体应用场景（模型知识，资料未覆盖）。\n"
                + "【资料】[1] 图的基本概念与术语。\n"
                + "【讲解】图就是点加连线。\n"
                + "【延伸】以下为模型补充，资料未覆盖。";

        assertThat(CitationSupport.declaresNotCovered(answer, 12)).isFalse();
    }

    /** D114：整题标识「知识库未覆盖」仍在【结论】里出现时，即使带了有效编号也照样降级。 */
    @Test
    void stillDowngradesFullNotCoveredMarkerEvenWithCitations() {
        String answer = "【结论】量子计算 Shor 算法——知识库未覆盖本题的直接答案（模型知识，资料未覆盖）。[1]\n"
                + "【资料】[1] CSMA/CD 片段";

        assertThat(CitationSupport.declaresNotCovered(answer, 2)).isTrue();
    }

    /** D114：【结论】里说资料未覆盖，且【结论】段没有有效编号（编号只在【资料】段）→ 仍算整题未覆盖。 */
    @Test
    void stillDowngradesWhenConclusionDeclaresNotCoveredWithoutValidCitation() {
        String answer = "【结论】该结论资料未覆盖，仅供补充。\n【资料】[1] CSMA/CD 片段";

        assertThat(CitationSupport.declaresNotCovered(answer, 2)).isTrue();
    }

    /** D114：【结论】引用的是越界编号（[9]，总数只有 2），不能当作有效引用。 */
    @Test
    void outOfRangeCitationDoesNotCountAsEvidence() {
        String answer = "【结论】资料未覆盖该推导[9]。\n【资料】[1] 片段一 [2] 片段二";

        assertThat(CitationSupport.declaresNotCovered(answer, 2)).isTrue();
    }

    /** D114：正常回答里【延伸】的「以下为模型补充，资料未覆盖」开场白不触发整题降级。 */
    @Test
    void extensionOpeningDoesNotDowngradeCitedConclusion() {
        String answer = "【结论】图是点与边的集合，表示多对多关系[1]。\n【资料】[1] 图 G=(V,E)。\n"
                + "【延伸】以下为模型补充，资料未覆盖。图的常见应用有最短路、最小生成树。";

        assertThat(CitationSupport.declaresNotCovered(answer, 12)).isFalse();
    }

    /** D117：复合问题里某个小问未覆盖，模型写了「知识库未覆盖本题的直接答案（SYN 泛洪部分）」时，不能整题降级。 */
    @Test
    void partialNotCoveredMarkerKeepsGroundedWhenConclusionHasCitations() {
        String answer = "【结论】\n"
                + "- TCP 需要三次握手，是为了防止已失效的连接请求到达服务器并确认双方序号 [1]。\n"
                + "- SYN 泛洪是攻击者大量发送 SYN 使服务器半连接耗尽的攻击（模型知识，资料未覆盖）。\n"
                + "【资料】\n"
                + "- 为什么需要三次：防止已失效的连接请求报文突然到达服务器 [1]。\n"
                + "- 知识库未覆盖本题的直接答案（SYN 泛洪部分）；最接近的资料内容：TCP 面向连接 [2]。\n"
                + "【延伸】以下为模型补充，资料未覆盖。\n";

        assertThat(CitationSupport.declaresNotCovered(answer, 12)).isFalse();
    }

    /** D117：不带局部限定的「知识库未覆盖本题的直接答案」仍是整题未覆盖。 */
    @Test
    void wholeNotCoveredMarkerWithoutPartialQualifierStillDowngrades() {
        String answer = "【结论】量子计算 Shor 算法——知识库未覆盖本题的直接答案。[1]\n"
                + "【资料】[1] CSMA/CD 片段";

        assertThat(CitationSupport.declaresNotCovered(answer, 2)).isTrue();
    }

    @Test
    void declaresNotCoveredIgnoresNormalGroundedAnswers() {
        assertThat(CitationSupport.declaresNotCovered("CSMA/CD 先听后发，边发边听[1]。")).isFalse();
        assertThat(CitationSupport.declaresNotCovered("")).isFalse();
        assertThat(CitationSupport.declaresNotCovered(null)).isFalse();
        // 正常知识点里出现「不包含」「没有」不能被误判成资料未覆盖
        assertThat(CitationSupport.declaresNotCovered(
                "资料表明，进程不包含线程的独立栈空间[1]。")).isFalse();
        assertThat(CitationSupport.declaresNotCovered(
                "进程是资源分配的基本单位[1]，一个进程可以包含多个线程[2]。")).isFalse();
    }
}
