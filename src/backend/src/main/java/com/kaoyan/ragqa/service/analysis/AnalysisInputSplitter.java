package com.kaoyan.ragqa.service.analysis;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把用户粘贴的一整段对话拆成「题目 / 待判定内容 / 我的作答」。
 *
 * 只做确定性规则，不调模型（DECISIONS D19）：先认角色标记，再认分隔线，最后按空行分段。
 * 拆不准也没关系：前端三栏始终可编辑，用户改完再分析。
 */
public final class AnalysisInputSplitter {

    /** 单次粘贴上限；超过要求分段粘贴，避免 Prompt 与入库文本失控。 */
    public static final int MAX_INPUT_CHARS = 20000;

    public static final String STRATEGY_MARKERS = "MARKERS";
    public static final String STRATEGY_SEPARATORS = "SEPARATORS";
    public static final String STRATEGY_PARAGRAPHS = "PARAGRAPHS";

    /** 行首角色标记：支持 Markdown 标题与加粗包裹，如 "## 题目："、"**答**："。 */
    private static final Pattern ROLE_MARKER = Pattern.compile(
            "^\\s*(?:#{1,6}\\s*)?(?:\\*\\*)?\\s*"
                    + "(我的作答|我的答案|外部模型|题目|问题|提问|回答|答案|助手|模型|用户|问|答|我|AI|Q)"
                    + "\\s*(?:\\*\\*)?\\s*[:：]\\s*(.*)$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern SEPARATOR_LINE = Pattern.compile(
            "^\\s*(?:-{3,}|\\*{3,}|={3,})\\s*$", Pattern.MULTILINE);

    private static final Pattern PARAGRAPH_BREAK = Pattern.compile("\\n\\s*\\n+");

    private AnalysisInputSplitter() {
    }

    public static SplitResult split(String text) {
        if (text == null || text.isBlank()) {
            return new SplitResult("", "", "", STRATEGY_PARAGRAPHS);
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n').strip();

        SplitResult byMarkers = splitByMarkers(normalized);
        if (byMarkers != null) {
            return byMarkers;
        }
        SplitResult bySeparators = splitBySeparators(normalized);
        if (bySeparators != null) {
            return bySeparators;
        }
        return splitByParagraphs(normalized);
    }

    private static SplitResult splitByMarkers(String text) {
        Map<Role, StringBuilder> sections = new EnumMap<>(Role.class);
        StringBuilder leading = new StringBuilder();
        Role current = null;
        boolean matched = false;

        for (String line : text.split("\n", -1)) {
            Matcher matcher = ROLE_MARKER.matcher(line);
            if (matcher.matches()) {
                matched = true;
                current = roleOf(matcher.group(1));
                append(sections.computeIfAbsent(current, key -> new StringBuilder()), matcher.group(2));
            }
            else if (current == null) {
                append(leading, line);
            }
            else {
                append(sections.get(current), line);
            }
        }
        if (!matched) {
            return null;
        }

        String question = section(sections, Role.QUESTION);
        if (question.isEmpty()) {
            question = leading.toString().strip();
        }
        return new SplitResult(
                question, section(sections, Role.EXTERNAL), section(sections, Role.MINE),
                STRATEGY_MARKERS);
    }

    private static SplitResult splitBySeparators(String text) {
        List<String> segments = new ArrayList<>();
        for (String segment : SEPARATOR_LINE.split(text)) {
            String value = segment.strip();
            if (!value.isEmpty()) {
                segments.add(value);
            }
        }
        if (segments.size() < 2) {
            return null;
        }
        String question = segments.get(0);
        String external = segments.get(1);
        String mine = segments.size() > 2
                ? String.join("\n\n", segments.subList(2, segments.size()))
                : "";
        return new SplitResult(question, external, mine, STRATEGY_SEPARATORS);
    }

    private static SplitResult splitByParagraphs(String text) {
        List<String> paragraphs = new ArrayList<>();
        for (String paragraph : PARAGRAPH_BREAK.split(text)) {
            String value = paragraph.strip();
            if (!value.isEmpty()) {
                paragraphs.add(value);
            }
        }
        if (paragraphs.isEmpty()) {
            return new SplitResult("", "", "", STRATEGY_PARAGRAPHS);
        }
        String question = paragraphs.get(0);
        String external = paragraphs.size() > 1
                ? String.join("\n\n", paragraphs.subList(1, paragraphs.size()))
                : "";
        return new SplitResult(question, external, "", STRATEGY_PARAGRAPHS);
    }

    private static Role roleOf(String marker) {
        return switch (marker.toUpperCase()) {
            case "我的作答", "我的答案", "我", "用户" -> Role.MINE;
            case "回答", "答案", "答", "AI", "助手", "外部模型", "模型" -> Role.EXTERNAL;
            default -> Role.QUESTION;
        };
    }

    private static String section(Map<Role, StringBuilder> sections, Role role) {
        StringBuilder builder = sections.get(role);
        return builder == null ? "" : builder.toString().strip();
    }

    private static void append(StringBuilder builder, String line) {
        if (builder.length() > 0) {
            builder.append('\n');
        }
        builder.append(line);
    }

    private enum Role {
        QUESTION, EXTERNAL, MINE
    }

    /** strategy 用于前端提示「按什么规则拆的」，便于用户判断是否需要手动改。 */
    public record SplitResult(String question, String externalAnswer, String userAnswer,
                              String strategy) {
    }
}
