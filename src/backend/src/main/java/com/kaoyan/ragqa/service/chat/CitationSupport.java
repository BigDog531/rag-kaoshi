package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 引用后处理：编号清理、未命中免责声明兜底、检索结果 → 引用 DTO、回答自述未覆盖判定。
 *
 * 设计口径（DECISIONS F7 / D97）：
 *  1. citations 固定返回本次检索到的全部片段，index 与 Prompt 的 [n] 对齐；
 *  2. 回答里越界/为 0 的编号直接删掉，避免模型编造 [6] 而列表只有 5 条；
 *  3. grounded=false 时删光编号，并保证回答含“知识库未覆盖”标识；
 *  4. grounded=true 但模型漏标时，不删正文，仍返回全量 citations；
 *  5. 检索命中但模型在回答里自述「知识库未覆盖 / 资料未覆盖」时，视为未覆盖并降级（见 declaresNotCovered）；
 *     D114 收窄：只有「整题未覆盖」（出现「知识库未覆盖」整题标识，或【结论】段说未覆盖且该段没有任何有效 [n]）
 *     才降级；【结论】已引资料、只是某一句补注「（模型知识，资料未覆盖）」时不再一票否决整条回答的引用。
 *     D117 再收窄：整题标识后同一句带「部分/小问/局部/其中/某方面」等局部限定（如
 *     「知识库未覆盖本题的直接答案（SYN 泛洪部分）」）视为局部缺口，不按整题未覆盖降级。
 */
public final class CitationSupport {

    private static final Pattern CITATION = Pattern.compile("\\[(\\d{1,2})]");
    private static final String DISCLAIMER =
            "\n\n【知识库未覆盖，以上为模型通用知识，仅供参考】";

    /**
     * 模型在回答里自述「资料没有覆盖」的措辞。命中即认定回答的核心结论没有被资料支撑，
     * 避免 grounded=true 与正文自相矛盾。D101 由固定短语改为「主体 + 否定词」正则：
     * 各厂商模型说法不固定，「知识库中未覆盖」「资料里没有提到」「资料中没有关于……的内容」
     * 「检索结果无法支撑」等都要认。
     */
    private static final Pattern NOT_COVERED_DECLARATION = Pattern.compile(
            "(?:知识库|资料|原文|文档|检索结果|上下文|本题|该题|该考点|该内容|模型知识|模型补充|通用知识)"
                    + "[^。！？；，,;\\n]{0,12}?"
                    + "(?:未覆盖|没有覆盖|没覆盖|未提及|没有提及|没提及|未提到|没有提到|未包含|没有包含|"
                    + "未涉及|没有涉及|未检索|没有检索|未找到|没有找到|查不到|找不到|无相关|没有相关|"
                    + "未收录|没有收录|未提供|没有提供|不包含|不涉及|不能支撑|无法支撑|不足以|无法回答|"
                    + "没有关于|没有涉及|没有覆盖)");
    private static final Pattern PARTIAL_SCOPE = Pattern.compile(
            "部分|小问|局部|其中|某方面|某一|之一");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<CitationResponse>> CITATION_LIST = new TypeReference<>() {
    };
    private static final Logger log = LoggerFactory.getLogger(CitationSupport.class);

    private CitationSupport() {
    }

    /** 清理后的回答；disclaimerAdded 便于测试与日志核对。 */
    public record CleanedAnswer(String content, boolean disclaimerAdded) {
    }

    public static List<CitationResponse> toCitations(List<SearchResultResponse> results) {
        if (results == null || results.isEmpty()) {
            return List.of();
        }
        List<CitationResponse> citations = new ArrayList<>(results.size());
        for (int i = 0; i < results.size(); i++) {
            SearchResultResponse result = results.get(i);
            citations.add(new CitationResponse(
                    i + 1, result.chunkId(), result.documentId(), result.fileName(),
                    result.text(), round(result.score())));
        }
        return List.copyOf(citations);
    }

    public static CleanedAnswer cleanAnswer(String answer, boolean grounded, int citationCount) {
        String raw = answer == null ? "" : answer;
        Matcher matcher = CITATION.matcher(raw);
        StringBuilder cleaned = new StringBuilder(raw.length());
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1));
            boolean keep = grounded && index >= 1 && index <= citationCount;
            matcher.appendReplacement(cleaned, Matcher.quoteReplacement(keep ? matcher.group() : ""));
        }
        matcher.appendTail(cleaned);

        String content = cleaned.toString();
        boolean disclaimerAdded = false;
        if (!grounded && !content.contains(RagPromptBuilder.NOT_COVERED_MARKER)) {
            content = content.stripTrailing() + DISCLAIMER;
            disclaimerAdded = true;
        }
        return new CleanedAnswer(content, disclaimerAdded);
    }

    /**
     * 回答正文是否自述「资料未覆盖」（如「知识库未覆盖本题的直接答案」「（模型知识，资料未覆盖）」）。
     * 只依赖模型措辞，属于兜底门控：命中时把检索命中的 grounded 降为 false 并清空引用，
     * 保证响应里的 grounded 标志与正文免责声明一致；不用于过滤检索结果，零召回损失。
     */
    /**
     * 回答是否构成「整题未覆盖」（D114/D117 收窄口径）。只在两种情况下返回 true：
     * <ol>
     *   <li>正文里出现整题标识「知识库未覆盖」，且同一句没有「部分/小问/局部/其中/某方面」等局部限定
     *       （D117：「知识库未覆盖本题的直接答案（SYN 泛洪部分）」属于部分未覆盖，不触发整题降级）；</li>
     *   <li>【结论】段（没有该段标记时取全文）出现未覆盖措辞，且该段没有任何落在 1..citationCount 的 [n] 编号。</li>
     * </ol>
     * 反例（2026-12-30 实测）：问「图是什么？作用于啥」时【结论】已引用资料、只对「作用」补注了
     * 「（模型知识，资料未覆盖）」，旧口径会把整条回答判成未覆盖并清掉 12 条引用——新口径不再降级。
     * 仍依赖模型措辞，属于兜底门控，不用于过滤检索结果。
     */
    public static boolean declaresNotCovered(String answer, int citationCount) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        if (hasWholeNotCoveredMarker(answer)) {
            return true;
        }
        String conclusion = conclusionSection(answer);
        if (!NOT_COVERED_DECLARATION.matcher(conclusion).find()) {
            return false;
        }
        return !hasValidCitation(conclusion, citationCount);
    }

    /**
     * 是否出现「整题未覆盖」标识：逐句检查「知识库未覆盖」出现位置；
     * 同一句（到 。！？或换行）只要带「部分/小问/局部/其中/某方面」等局部限定，就按局部缺口跳过。
     * 例：「知识库未覆盖本题的直接答案（SYN 泛洪部分）」→ 局部；「知识库未覆盖本题的直接答案」→ 整题。
     */
    private static boolean hasWholeNotCoveredMarker(String answer) {
        int from = 0;
        while (true) {
            int index = answer.indexOf(RagPromptBuilder.NOT_COVERED_MARKER, from);
            if (index < 0) {
                return false;
            }
            int end = answer.length();
            for (int i = index; i < answer.length(); i++) {
                char c = answer.charAt(i);
                if (c == '。' || c == '！' || c == '？' || c == '\n') {
                    end = i;
                    break;
                }
            }
            if (!PARTIAL_SCOPE.matcher(answer.substring(index, end)).find()) {
                return true;
            }
            from = index + RagPromptBuilder.NOT_COVERED_MARKER.length();
        }
    }

    /** 不传引用数时的兼容入口：等同于没有任何有效引用。 */
    public static boolean declaresNotCovered(String answer) {
        return declaresNotCovered(answer, 0);
    }

    /** 取【结论】段文本：从「【结论】」到下一个段标（【资料】/【讲解】/【延伸】）或文末；没有段标时返回全文。 */
    private static String conclusionSection(String answer) {
        int start = answer.indexOf("【结论】");
        if (start < 0) {
            return answer;
        }
        int end = answer.length();
        for (String tag : new String[] {"【资料】", "【讲解】", "【延伸】"}) {
            int index = answer.indexOf(tag, start + 4);
            if (index >= 0 && index < end) {
                end = index;
            }
        }
        return answer.substring(start, end);
    }

    private static boolean hasValidCitation(String text, int citationCount) {
        if (citationCount <= 0) {
            return false;
        }
        Matcher matcher = CITATION.matcher(text);
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1));
            if (index >= 1 && index <= citationCount) {
                return true;
            }
        }
        return false;
    }

    /** 落库用 JSON：结构沿用 F1 的 cited_chunks 约定。 */
    public static String citationsJson(List<CitationResponse> citations) {
        List<CitationResponse> value = citations == null ? List.of() : citations;
        try {
            return JSON.writeValueAsString(value);
        }
        catch (JacksonException e) {
            throw new IllegalStateException("引用序列化失败：" + e.getOriginalMessage(), e);
        }
    }

    /** 历史消息回读用：脏 JSON 只降级为空引用，不能让一条旧数据把整个历史页打成 500。 */
    public static List<CitationResponse> parseCitations(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(json, CITATION_LIST);
        }
        catch (JacksonException e) {
            log.warn("历史消息引用解析失败，按空引用处理: {}", e.getOriginalMessage());
            return List.of();
        }
    }

    private static double round(double score) {
        return Math.round(score * 10000.0) / 10000.0;
    }
}
