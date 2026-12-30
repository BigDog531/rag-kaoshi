package com.kaoyan.ragqa.service.quiz;

/** 练习/错题/历史的筛选条件；三项都可空，空表示不限。 */
public record QuizFilter(String subject, String chapter, String tag) {

    public static final QuizFilter NONE = new QuizFilter(null, null, null);

    public boolean isEmpty() {
        return subject == null && chapter == null && tag == null;
    }
}
