package com.kaoyan.ragqa.service.llm;

/**
 * 厂商没有返回 usage 时的兜底估算。
 * 只用于把「至少花了多少」记下来，精度有限：CJK 按 0.6 token/字，ASCII 按 4 字符/token。
 * 估算结果必须带 estimated=true，页面不能把它当成精确值。
 */
public final class TokenEstimator {

    private TokenEstimator() {
    }

    public static ChatUsage estimateUsage(ChatRequest request, String answer) {
        return new ChatUsage(estimate(requestText(request)), estimate(answer), true);
    }

    public static ChatUsage estimateInput(ChatRequest request) {
        return new ChatUsage(estimate(requestText(request)), 0, true);
    }

    static String requestText(ChatRequest request) {
        StringBuilder text = new StringBuilder();
        if (request.systemPrompt() != null) {
            text.append(request.systemPrompt());
        }
        for (ChatTurn turn : request.history()) {
            text.append(turn.content());
        }
        text.append(request.userPrompt() == null ? "" : request.userPrompt());
        return text.toString();
    }

    static int estimate(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        int cjk = 0;
        int ascii = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch <= 0x7F) {
                ascii++;
            }
            else if (Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN
                    || Character.UnicodeScript.of(ch) == Character.UnicodeScript.HIRAGANA
                    || Character.UnicodeScript.of(ch) == Character.UnicodeScript.KATAKANA
                    || Character.UnicodeScript.of(ch) == Character.UnicodeScript.HANGUL) {
                cjk++;
            }
            else {
                other++;
            }
        }
        return (int) Math.ceil(cjk * 0.6 + ascii / 4.0 + other * 0.5);
    }
}
