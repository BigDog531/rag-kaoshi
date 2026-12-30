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
 * 只做确定性规则，不调模型（DECISIONS D19）：先认角色标记，再认分隔线，最后按空行分段；
 * 首段多行且首行是短问句/标题时，把首行当题目、其余全部当待判定内容。
 * 拆不准也没关系：前端三栏始终可编辑，用户改完再分析。
 */
public final class AnalysisInputSplitter {

    /** 单次粘贴上限；超过要求分段粘贴，避免 Prompt 与入库文本失控。 */
    public static final int MAX_INPUT_CHARS = 20000;

    public static final String STRATEGY_MARKERS = "MARKERS";
    public static final String STRATEGY_SEPARATORS = "SEPARATORS";
    public static final String STRATEGY_LEADING_QUESTION = "LEADING_QUESTION";
    public static final String STRATEGY_PARAGRAPHS = "PARAGRAPHS";

    /**
     * 行首角色标记：支持 Markdown 标题与加粗包裹，如 "## 题目："、"**答**："。
     * 「我的作答 / 我的答案 / 我的回答 / 我的解答」除冒号外也接受口语写法「我的作答是…」（D104，如「我的作答是进程是哈哈哈哈」）。
     */
    private static final Pattern ROLE_MARKER = Pattern.compile(
            "^\\s*(?:#{1,6}\\s*)?(?:\\*\\*)?\\s*"
                    + "(?:(我的作答|我的答案|我的回答|我的解答)\\s*(?:\\*\\*)?\\s*(?:[:：]|是\\s*[:：]?)\\s*"
                    + "|(外部模型|题目|问题|提问|回答|答案|助手|模型|用户|问|答|我|AI|Q)\\s*(?:\\*\\*)?\\s*[:：]\\s*)"
                    + "(.*)$",
            Pattern.CASE_INSENSITIVE);

    /**
     * 句尾口语标记：作答写在行尾，如「进程是哈哈哈，这是我的作答」（D105）。
     * 只收第一人称作答词，且必须落在行尾；前缀作为我的作答，其余内容不动。
     */
    private static final Pattern TRAILING_MINE_MARKER = Pattern.compile(
            "^(.*?)[\\s，,；;。.、—\\-]*(?:这(?:就)?是)?我的(作答|答案|回答|解答)\\s*[:：]?\\s*$");

    private static final Pattern SEPARATOR_LINE = Pattern.compile(
            "^\\s*(?:-{3,}|\\*{3,}|={3,})\\s*$", Pattern.MULTILINE);

    private static final Pattern PARAGRAPH_BREAK = Pattern.compile("\\n\\s*\\n+");

    /** 首行像不像一个问句/小标题；用来把「问题 + 紧接着的解释」拆开，避免解释被塞进题目栏。 */
    private static final Pattern QUESTION_CUE = Pattern.compile(
            "什么|为什么|为何|怎么|怎样|如何|哪些|哪个|哪种|哪几|区别|不同|含义|概念|作用|原理|"
                    + "是否|多少|吗[？?]?$|呢[？?]?$");

    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^#{1,6}\\s+");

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
                // 第一组是「我的作答」类口语/冒号写法，第二组是其余冒号标记
                String marker = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
                current = roleOf(marker);
                append(sections.computeIfAbsent(current, key -> new StringBuilder()), matcher.group(3));
            }
            else {
                Matcher trailing = TRAILING_MINE_MARKER.matcher(line);
                if (trailing.matches() && !trailing.group(1).isBlank()) {
                    // D105：「进程是哈哈哈，这是我的作答」——行尾自称作答，前缀归我的作答栏
                    matched = true;
                    current = Role.MINE;
                    append(sections.computeIfAbsent(current, key -> new StringBuilder()),
                            trailing.group(1).strip());
                }
                else if (current == null) {
                    append(leading, line);
                }
                else {
                    append(sections.get(current), line);
                }
            }
        }
        if (!matched) {
            return null;
        }

        String question = section(sections, Role.QUESTION);
        String external = section(sections, Role.EXTERNAL);
        if (question.isEmpty()) {
            // D98：首个角色标记前的引导段也复用「首行短问句」规则：
            // 「进程是什么\n进程（Process）是…\n我的作答：…」拆成 题目 / 待判定 / 我的作答，
            // 而不是把整段解释塞进题目栏；首行不像问句时保持原样（整段当题目）。
            String leadingText = leading.toString().strip();
            int firstLineEnd = leadingText.indexOf('\n');
            if (firstLineEnd > 0) {
                String firstLine = leadingText.substring(0, firstLineEnd).strip();
                String rest = leadingText.substring(firstLineEnd + 1).strip();
                if (!rest.isEmpty() && looksLikeLeadingQuestion(firstLine)) {
                    question = cleanHeading(firstLine);
                    external = external.isEmpty() ? rest : rest + "\n" + external;
                }
                else {
                    question = leadingText;
                }
            }
            else {
                question = leadingText;
            }
        }
        return new SplitResult(
                question, external, section(sections, Role.MINE),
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
        String first = paragraphs.get(0);
        int firstLineEnd = first.indexOf('\n');
        if (firstLineEnd > 0) {
            String firstLine = first.substring(0, firstLineEnd).strip();
            String restOfFirst = first.substring(firstLineEnd + 1).strip();
            if (looksLikeLeadingQuestion(firstLine)) {
                String question = cleanHeading(firstLine);
                String external = restOfFirst;
                if (paragraphs.size() > 1) {
                    String rest = String.join("\n\n", paragraphs.subList(1, paragraphs.size()));
                    external = external.isEmpty() ? rest : external + "\n\n" + rest;
                }
                return new SplitResult(question, external, "", STRATEGY_LEADING_QUESTION);
            }
        }
        String question = first;
        String external = paragraphs.size() > 1
                ? String.join("\n\n", paragraphs.subList(1, paragraphs.size()))
                : "";
        return new SplitResult(question, external, "", STRATEGY_PARAGRAPHS);
    }

    /**
     * 首行是短问句（「进程是什么」「什么是 PCB？」）或 Markdown 小标题时，视为题目行。
     * 普通陈述句（如「进程是程序的一次执行实例。」）不算，避免把正文第一句误当题目。
     */
    private static boolean looksLikeLeadingQuestion(String line) {
        String candidate = line.strip();
        if (candidate.isEmpty() || candidate.length() > 120) {
            return false;
        }
        if (candidate.endsWith("?") || candidate.endsWith("？")) {
            return true;
        }
        String plain = MARKDOWN_HEADING.matcher(candidate).replaceFirst("").strip();
        if (plain.isEmpty()) {
            return false;
        }
        return plain.length() <= 40 && QUESTION_CUE.matcher(plain).find();
    }

    private static String cleanHeading(String line) {
        return MARKDOWN_HEADING.matcher(line.strip()).replaceFirst("").strip();
    }

    private static Role roleOf(String marker) {
        return switch (marker.toUpperCase()) {
            // 「我的回答 / 我的解答」= 「我的作答」的口语说法（D102）；不收录的话会被落到待判定栏
            case "我的作答", "我的答案", "我的回答", "我的解答", "我", "用户" -> Role.MINE;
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
