package com.kaoyan.ragqa.service.quiz;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 标签归一化：去章节编号、中英文留空格、泛化标签退回更具体的章节。 */
class QuizTagNormalizerTest {

    @Test
    void stripsChapterNumbersAndKeepsSpacing() {
        assertThat(QuizTagNormalizer.normalize("5.4.1 ALOHA 协议", null, null))
                .isEqualTo("ALOHA 协议");
        assertThat(QuizTagNormalizer.normalize("2.3   进程管理", null, null))
                .isEqualTo("进程管理");
    }

    @Test
    void insertsSpaceBetweenChineseAndLatin() {
        assertThat(QuizTagNormalizer.normalize("IPv6地址分类", null, null))
                .isEqualTo("IPv6 地址分类");
        assertThat(QuizTagNormalizer.normalize("以太网MAC帧", null, null))
                .isEqualTo("以太网 MAC 帧");
    }

    @Test
    void genericTagFallsBackToLastSpecificChapterSegment() {
        assertThat(QuizTagNormalizer.normalize(
                "要点速查", "第5章 网络层 > 5.6 IPv6 > IPv6 地址表示", null))
                .isEqualTo("IPv6 地址表示");
        assertThat(QuizTagNormalizer.normalize(
                "协议栈全景", "第4章 网络层 > 4.2 网络层协议与 IP", null))
                .isEqualTo("网络层协议与 IP");
    }

    @Test
    void genericTagFallsBackToSingleLevelChapterWhenItIsNotTheFileName() {
        assertThat(QuizTagNormalizer.normalize("协议栈全景", "第4章 网络层", null))
                .isEqualTo("网络层");
        assertThat(QuizTagNormalizer.normalize("要点速查", "IPv6 地址表示", "网络笔记.md"))
                .isEqualTo("IPv6 地址表示");
    }

    @Test
    void keepsGenericTagWhenChapterIsOnlyTheFileName() {
        assertThat(QuizTagNormalizer.normalize("协议栈全景", "网络笔记", "网络笔记.md"))
                .isEqualTo("协议栈全景");
    }

    @Test
    void doesNotStripNumbersThatBelongToTheTag() {
        assertThat(QuizTagNormalizer.normalize("802.11 协议", null, null))
                .isEqualTo("802.11 协议");
        assertThat(QuizTagNormalizer.normalize("3NF", null, null))
                .isEqualTo("3NF");
    }

    @Test
    void emptyTagFallsBackToFileName() {
        assertThat(QuizTagNormalizer.normalize("", null, "网络笔记.md"))
                .isEqualTo("网络笔记");
    }

    @Test
    void capsTagAtRepositoryLimit() {
        String longTag = "标签".repeat(80);

        assertThat(QuizTagNormalizer.normalize(longTag, null, null))
                .hasSize(QuizSourceSupport.MAX_TAG);
    }
}
