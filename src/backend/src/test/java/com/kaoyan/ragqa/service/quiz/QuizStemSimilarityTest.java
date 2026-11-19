package com.kaoyan.ragqa.service.quiz;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 题干近似判重：标点空白不敏感，轻微改写仍命中，不同考点不误杀。 */
class QuizStemSimilarityTest {

    @Test
    void ignoresPunctuationAndWhitespace() {
        assertThat(QuizStemSimilarity.isNearDuplicate(
                "进程与线程在资源分配上的区别是什么？",
                "进程与线程在资源分配上的区别是什么"))
                .isTrue();
    }

    @Test
    void detectsSmallWordingChange() {
        assertThat(QuizStemSimilarity.isNearDuplicate(
                "进程与线程在资源分配和调度上的主要区别是什么？",
                "进程与线程在资源分配和调度上的主要区别是什么呢？"))
                .isTrue();
    }

    @Test
    void keepsDifferentTopicsApart() {
        assertThat(QuizStemSimilarity.isNearDuplicate(
                "进程与线程在资源分配和调度上的主要区别是什么？",
                "分页和分段在地址转换上的区别是什么？"))
                .isFalse();
    }

    @Test
    void treatsDifferentNumbersAsDifferentQuestions() {
        assertThat(QuizStemSimilarity.isNearDuplicate(
                "IPv4 地址的长度是多少位？",
                "IPv6 地址的长度是多少位？"))
                .isFalse();
        assertThat(QuizStemSimilarity.isNearDuplicate(
                "128.14.32.128/27 所在子网的广播地址是什么？",
                "128.14.32.128/28 所在子网的广播地址是什么？"))
                .isFalse();
    }

    @Test
    void stillDetectsDuplicateWhenNumbersMatch() {
        assertThat(QuizStemSimilarity.isNearDuplicate(
                "IPv4 地址长度是 32 位，首部固定部分占多少字节？",
                "IPv4 地址长度是 32 位，首部固定部分占多少字节呢？"))
                .isTrue();
    }
}
