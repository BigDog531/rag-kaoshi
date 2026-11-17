package com.kaoyan.ragqa.service.quiz;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 复习排期（纯函数，计划 D2）。
 *
 * 答对：mastery + 1（上限 5），间隔依次 1 / 3 / 7 / 15 / 30 天；第 5 次答对标已掌握。
 * 答错：mastery 归零，次日重新复习。
 *
 * 掌握度是“连续答对次数”，不是累计正确次数；答错一次就从 1 天重新开始。
 */
public final class QuizReviewScheduler {

    public static final int MAX_MASTERY = 5;
    private static final int[] INTERVAL_DAYS = {1, 3, 7, 15, 30};
    private static final int WRONG_INTERVAL_DAYS = 1;

    private QuizReviewScheduler() {
    }

    public static Decision afterCorrect(int currentMastery, Instant now) {
        int next = Math.min(MAX_MASTERY, Math.max(0, currentMastery) + 1);
        Instant nextReviewAt = now.plus(INTERVAL_DAYS[next - 1], ChronoUnit.DAYS);
        return new Decision(next, nextReviewAt, next == MAX_MASTERY);
    }

    public static Decision afterWrong(Instant now) {
        return new Decision(0, now.plus(WRONG_INTERVAL_DAYS, ChronoUnit.DAYS), false);
    }

    public record Decision(int mastery, Instant nextReviewAt, boolean mastered) {
    }
}
