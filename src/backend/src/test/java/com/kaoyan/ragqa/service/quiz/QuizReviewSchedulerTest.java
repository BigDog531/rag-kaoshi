package com.kaoyan.ragqa.service.quiz;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** 复习排期：1/3/7/15/30 天阶梯与答错归零。 */
class QuizReviewSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-11-17T00:00:00Z");

    @Test
    void correctAnswersClimbTheIntervalLadder() {
        assertStep(0, 1, 1);
        assertStep(1, 2, 3);
        assertStep(2, 3, 7);
        assertStep(3, 4, 15);
        assertStep(4, 5, 30);
    }

    @Test
    void fifthCorrectMarksMasteredAndStaysThere() {
        QuizReviewScheduler.Decision decision = QuizReviewScheduler.afterCorrect(4, NOW);

        assertThat(decision.mastery()).isEqualTo(5);
        assertThat(decision.mastered()).isTrue();
        assertThat(decision.nextReviewAt()).isEqualTo(NOW.plus(30, ChronoUnit.DAYS));

        QuizReviewScheduler.Decision again = QuizReviewScheduler.afterCorrect(5, NOW);
        assertThat(again.mastery()).isEqualTo(5);
        assertThat(again.mastered()).isTrue();
        assertThat(again.nextReviewAt()).isEqualTo(NOW.plus(30, ChronoUnit.DAYS));
    }

    @Test
    void wrongAnswerResetsMasteryAndSchedulesTomorrow() {
        QuizReviewScheduler.Decision decision = QuizReviewScheduler.afterWrong(NOW);

        assertThat(decision.mastery()).isZero();
        assertThat(decision.mastered()).isFalse();
        assertThat(decision.nextReviewAt()).isEqualTo(NOW.plus(1, ChronoUnit.DAYS));
    }

    private static void assertStep(int current, int expectedMastery, int expectedDays) {
        QuizReviewScheduler.Decision decision = QuizReviewScheduler.afterCorrect(current, NOW);

        assertThat(decision.mastery()).isEqualTo(expectedMastery);
        assertThat(decision.nextReviewAt()).isEqualTo(NOW.plus(expectedDays, ChronoUnit.DAYS));
        assertThat(decision.mastered()).isEqualTo(expectedMastery == QuizReviewScheduler.MAX_MASTERY);
    }
}
