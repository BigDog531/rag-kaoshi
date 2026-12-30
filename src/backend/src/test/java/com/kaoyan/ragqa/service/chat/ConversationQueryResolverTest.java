package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.service.llm.ChatTurn;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 多轮追问改写：锁住「刚刚说的主题」能被拼回检索 query，且新话题不被旧主题污染。 */
class ConversationQueryResolverTest {

    @Test
    void firstTurnKeepsOriginalQuestion() {
        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve("进程和线程有什么区别", List.of());

        assertThat(resolved.followUp()).isFalse();
        assertThat(resolved.retrievalQuery()).isEqualTo("进程和线程有什么区别");
        assertThat(resolved.topicHint()).isNull();
    }

    @Test
    void quizRequestAboutJustDiscussedTopicUsesPreviousQuestionAsRetrievalQuery() {
        String topic = "进程和线程有什么区别";
        String followUp = "请出一个简单的选择题，内容围绕刚刚说的事情";
        List<ChatTurn> history = List.of(
                new ChatTurn("user", topic),
                new ChatTurn("assistant", "进程是资源分配的基本单位，线程是 CPU 调度的基本单位。"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve(followUp, history);

        assertThat(resolved.followUp()).isTrue();
        assertThat(resolved.retrievalQuery()).isEqualTo(topic);
        assertThat(resolved.topicHint()).isEqualTo(topic);
    }

    @Test
    void chainedFollowUpStillFindsTopicAnchorAcrossMetaTurns() {
        String topic = "进程调度算法有哪些";
        List<ChatTurn> history = List.of(
                new ChatTurn("user", topic),
                new ChatTurn("assistant", "先来先服务、短作业优先、时间片轮转……"),
                new ChatTurn("user", "请出一道选择题"),
                new ChatTurn("assistant", "1. 关于进程调度……"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve("再来一道", history);

        assertThat(resolved.followUp()).isTrue();
        assertThat(resolved.retrievalQuery()).isEqualTo(topic);
        assertThat(resolved.topicHint()).isEqualTo(topic);
    }

    @Test
    void followUpWithExtraAttributeKeepsAnchorAndResidualKeyword() {
        List<ChatTurn> history = List.of(
                new ChatTurn("user", "快速排序的时间复杂度是多少"),
                new ChatTurn("assistant", "平均 O(n log n)……"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve("那它的空间复杂度呢", history);

        assertThat(resolved.followUp()).isTrue();
        assertThat(resolved.retrievalQuery())
                .contains("快速排序的时间复杂度是多少")
                .contains("空间复杂度");
        assertThat(resolved.topicHint()).isEqualTo("快速排序的时间复杂度是多少");
    }

    @Test
    void newTopicQuestionIsNotRewrittenWithOldTopic() {
        List<ChatTurn> history = List.of(
                new ChatTurn("user", "进程和线程有什么区别"),
                new ChatTurn("assistant", "进程是资源分配的基本单位……"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve("IPv4 首部长度是多少？", history);

        assertThat(resolved.followUp()).isFalse();
        assertThat(resolved.retrievalQuery()).isEqualTo("IPv4 首部长度是多少？");
        assertThat(resolved.topicHint()).isNull();
    }

    @Test
    void quizRequestWithExplicitNewTopicIsNotTreatedAsFollowUp() {
        List<ChatTurn> history = List.of(
                new ChatTurn("user", "进程和线程有什么区别"),
                new ChatTurn("assistant", "进程是资源分配的基本单位……"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve("请出一道关于 IPv4 的选择题", history);

        assertThat(resolved.followUp()).isFalse();
        assertThat(resolved.retrievalQuery()).isEqualTo("请出一道关于 IPv4 的选择题");
    }

    @Test
    void bareWhyQuestionUsesPreviousTopic() {
        List<ChatTurn> history = List.of(
                new ChatTurn("user", "CSMA/CD 为什么需要最小帧长"),
                new ChatTurn("assistant", "为了确保发送端在帧发送完之前能检测到冲突……"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve("为什么？", history);

        assertThat(resolved.followUp()).isTrue();
        assertThat(resolved.retrievalQuery()).isEqualTo("CSMA/CD 为什么需要最小帧长");
    }

    @Test
    void ellipticalFollowUpWithParticleUsesPreviousTopic() {
        List<ChatTurn> history = List.of(
                new ChatTurn("user", "快速排序的时间复杂度是多少"),
                new ChatTurn("assistant", "平均 O(n log n)……"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve("空间复杂度呢？", history);

        assertThat(resolved.followUp()).isTrue();
        assertThat(resolved.retrievalQuery())
                .contains("快速排序的时间复杂度是多少")
                .contains("空间复杂度");
        assertThat(resolved.topicHint()).isEqualTo("快速排序的时间复杂度是多少");
    }

    @Test
    void shortWhFollowUpWithoutCueWordUsesPreviousTopic() {
        List<ChatTurn> history = List.of(
                new ChatTurn("user", "CSMA/CD 为什么需要最小帧长"),
                new ChatTurn("assistant", "为了确保发送端在帧发送完之前能检测到冲突……"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve("怎么算的？", history);

        assertThat(resolved.followUp()).isTrue();
        assertThat(resolved.retrievalQuery()).contains("CSMA/CD 为什么需要最小帧长");
        assertThat(resolved.topicHint()).isEqualTo("CSMA/CD 为什么需要最小帧长");
    }

    @Test
    void ellipticalWithNewEntityIsTreatedAsNewTopic() {
        List<ChatTurn> history = List.of(
                new ChatTurn("user", "进程和线程有什么区别"),
                new ChatTurn("assistant", "进程是资源分配的基本单位……"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve("TCP 三次握手呢？", history);

        assertThat(resolved.followUp()).isFalse();
        assertThat(resolved.retrievalQuery()).isEqualTo("TCP 三次握手呢？");
        assertThat(resolved.topicHint()).isNull();
    }

    @Test
    void longQuestionWithParticleIsNotTreatedAsEllipticalFollowUp() {
        String question = "在操作系统里进程和线程在资源分配和调度上到底有什么区别呢？";
        List<ChatTurn> history = List.of(
                new ChatTurn("user", "进程和线程有什么区别"),
                new ChatTurn("assistant", "进程是资源分配的基本单位……"));

        ConversationQueryResolver.ContextualQuery resolved =
                ConversationQueryResolver.resolve(question, history);

        assertThat(resolved.followUp()).isFalse();
        assertThat(resolved.retrievalQuery()).isEqualTo(question);
    }
}