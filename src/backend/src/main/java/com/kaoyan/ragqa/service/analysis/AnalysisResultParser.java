package com.kaoyan.ragqa.service.analysis;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.kaoyan.ragqa.service.quiz.QuizSourceSupport;
import com.kaoyan.ragqa.service.quiz.QuizTagNormalizer;
import com.kaoyan.ragqa.service.quiz.QuizTextNormalizer;
import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 分析结果解析与校验：把模型返回的文本变成可落库的 {@link ParsedAnalysis}。
 *
 * 校验分两层：
 * 1) 结构层：JSON 可解析、summary/claim/条数/纠错长度合法；
 * 2) 证据层：CORRECT/ERROR 的 sourceQuote 归一化后必须连续出现在某个候选 chunk 里，
 *    匹配到的 chunk 作为该条引用；引用编号错误时按原文重匹配，原文也找不到则拒绝。
 *
 * 总体结论由条目推导（DECISIONS D22），不采信模型自报的顶层 verdict。
 */
@Component
public class AnalysisResultParser {

    static final int MIN_SUMMARY = 10;
    static final int MAX_SUMMARY = 500;
    static final int MIN_CLAIM = 4;
    static final int MAX_CLAIM = 800;
    static final int MAX_ITEMS = 8;
    static final int MIN_QUOTE_CHARS = 8;
    static final int MIN_CORRECTION = 4;
    static final int MAX_CORRECTION = 1000;
    static final int MAX_COMMENT = 500;
    static final int MAX_CITATION_CHARS = 800;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ParsedAnalysis parse(String content, List<SearchResultResponse> candidates) {
        if (content == null || content.isBlank()) {
            throw new AnalysisParseException("模型返回为空");
        }
        RawAnalysis raw = readJson(content);

        String summary = text(raw.summary());
        if (summary.length() < MIN_SUMMARY || summary.length() > MAX_SUMMARY) {
            throw new AnalysisParseException(
                    "summary 长度必须在 " + MIN_SUMMARY + "–" + MAX_SUMMARY + " 字之间，当前 "
                            + summary.length() + " 字");
        }
        if (raw.items() == null || raw.items().isEmpty()) {
            throw new AnalysisParseException("items 不能为空，至少给出 1 条判定");
        }
        if (raw.items().size() > MAX_ITEMS) {
            throw new AnalysisParseException("items 最多 " + MAX_ITEMS + " 条，请合并重复条目");
        }

        List<SearchResultResponse> sources = candidates == null ? List.of() : candidates;
        Map<Integer, CitationResponse> usedCitations = new LinkedHashMap<>();
        List<AnalysisItem> items = new ArrayList<>(raw.items().size());

        for (int i = 0; i < raw.items().size(); i++) {
            RawItem rawItem = raw.items().get(i);
            if (rawItem == null) {
                throw new AnalysisParseException("items[" + i + "] 为空");
            }
            String claim = text(rawItem.claim());
            if (claim.length() < MIN_CLAIM || claim.length() > MAX_CLAIM) {
                throw new AnalysisParseException("items[" + i + "].claim 长度必须在 "
                        + MIN_CLAIM + "–" + MAX_CLAIM + " 字之间");
            }
            String verdict = verdictOf(rawItem.verdict(), i);

            if (Verdict.NOT_COVERED.name().equals(verdict)) {
                String chapterPath = truncate(text(rawItem.chapterPath()), QuizSourceSupport.MAX_CHAPTER_PATH);
                items.add(new AnalysisItem(i, claim, verdict, null, null,
                        emptyToNull(QuizTagNormalizer.normalize(text(rawItem.tag()), chapterPath, null)),
                        emptyToNull(chapterPath), null, null, null));
                continue;
            }

            String quote = text(rawItem.sourceQuote());
            if (QuizTextNormalizer.effectiveLength(quote) < MIN_QUOTE_CHARS) {
                throw new AnalysisParseException("items[" + i + "].sourceQuote 至少需要 "
                        + MIN_QUOTE_CHARS + " 个有效字符，且必须从资料中逐字复制");
            }
            Matched matched = matchQuote(quote, rawItem.citationIndex(), sources);
            if (matched == null) {
                throw new AnalysisParseException("items[" + i + "].sourceQuote 未在所给资料中找到；"
                        + "必须逐字复制资料中的一句连续原文，不得改写或拼接");
            }

            String correction = text(rawItem.correction());
            if (Verdict.ERROR.name().equals(verdict)) {
                if (correction.length() < MIN_CORRECTION || correction.length() > MAX_CORRECTION) {
                    throw new AnalysisParseException("items[" + i + "].correction 长度必须在 "
                            + MIN_CORRECTION + "–" + MAX_CORRECTION + " 字之间");
                }
            }
            else {
                correction = "";
            }

            SearchResultResponse chunk = matched.chunk();
            String sourceFileName = chunk.fileName() == null || chunk.fileName().isBlank()
                    ? "未知文件"
                    : chunk.fileName();
            String chapterPath = text(rawItem.chapterPath());
            if (chapterPath.isEmpty()) {
                chapterPath = QuizSourceSupport.chapterPath(chunk.text(), sourceFileName);
            }
            else {
                chapterPath = truncate(chapterPath, QuizSourceSupport.MAX_CHAPTER_PATH);
            }
            String tag = QuizTagNormalizer.normalize(text(rawItem.tag()), chapterPath, sourceFileName);
            if (tag.isEmpty()) {
                throw new AnalysisParseException("items[" + i + "].tag 不能为空；请给出该结论所属的最小节标题");
            }

            items.add(new AnalysisItem(i, claim, verdict, quote,
                    emptyToNull(correction), tag, emptyToNull(chapterPath),
                    chunk.chunkId(), chunk.documentId(), sourceFileName));
            usedCitations.putIfAbsent(matched.index(), new CitationResponse(
                    matched.index(), chunk.chunkId(), chunk.documentId(), sourceFileName,
                    truncate(chunk.text(), MAX_CITATION_CHARS), chunk.score()));
        }

        List<CitationResponse> citations = new ArrayList<>(usedCitations.values());
        citations.sort(Comparator.comparingInt(CitationResponse::index));

        String comment = text(raw.userAnswerComment());
        if (comment.length() > MAX_COMMENT) {
            comment = comment.substring(0, MAX_COMMENT);
        }
        return new ParsedAnalysis(overallVerdict(items), summary, List.copyOf(items),
                List.copyOf(citations), comment.isEmpty() ? null : comment);
    }

    /** 有 ERROR → HAS_ERROR；否则有 CORRECT → CORRECT；全是 NOT_COVERED → NOT_COVERED。 */
    static String overallVerdict(List<AnalysisItem> items) {
        boolean hasCorrect = false;
        for (AnalysisItem item : items) {
            if (Verdict.ERROR.name().equals(item.verdict())) {
                return Verdict.HAS_ERROR.name();
            }
            if (Verdict.CORRECT.name().equals(item.verdict())) {
                hasCorrect = true;
            }
        }
        return hasCorrect ? Verdict.CORRECT.name() : Verdict.NOT_COVERED.name();
    }

    private static Matched matchQuote(String quote, Integer citationIndex,
                                      List<SearchResultResponse> sources) {
        if (sources.isEmpty()) {
            return null;
        }
        if (citationIndex != null && citationIndex >= 1 && citationIndex <= sources.size()) {
            SearchResultResponse preferred = sources.get(citationIndex - 1);
            if (preferred != null && QuizTextNormalizer.contains(preferred.text(), quote)) {
                return new Matched(citationIndex, preferred);
            }
        }
        for (int i = 0; i < sources.size(); i++) {
            SearchResultResponse candidate = sources.get(i);
            if (candidate != null && QuizTextNormalizer.contains(candidate.text(), quote)) {
                return new Matched(i + 1, candidate);
            }
        }
        return null;
    }

    private static String verdictOf(String rawVerdict, int index) {
        String value = text(rawVerdict).toUpperCase(Locale.ROOT)
                .replace('-', '_').replace(' ', '_');
        return switch (value) {
            case "CORRECT", "正确", "对" -> Verdict.CORRECT.name();
            case "ERROR", "WRONG", "错误", "有错误" -> Verdict.ERROR.name();
            case "NOT_COVERED", "UNCOVERED", "UNKNOWN", "未覆盖", "资料未覆盖", "无依据" ->
                    Verdict.NOT_COVERED.name();
            default -> throw new AnalysisParseException(
                    "items[" + index + "].verdict 必须是 CORRECT、ERROR 或 NOT_COVERED");
        };
    }

    /** 兼容 ```json 代码块与前后寒暄：取第一个 { 到最后一个 } 之间的内容。 */
    static String extractJson(String content) {
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new AnalysisParseException("返回内容不含 JSON 对象");
        }
        return content.substring(start, end + 1);
    }

    private static RawAnalysis readJson(String content) {
        try {
            RawAnalysis raw = JSON.readValue(extractJson(content), RawAnalysis.class);
            if (raw == null) {
                throw new AnalysisParseException("返回内容不是合法的分析 JSON 对象");
            }
            return raw;
        }
        catch (JacksonException ex) {
            throw new AnalysisParseException("返回内容不是合法 JSON，字段名或类型不符合要求");
        }
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private record Matched(int index, SearchResultResponse chunk) {
    }

    /** 条目级判定；总体结论是 HAS_ERROR / CORRECT / NOT_COVERED（见 {@link #overallVerdict}）。 */
    enum Verdict {
        CORRECT, ERROR, HAS_ERROR, NOT_COVERED
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RawAnalysis(String summary, List<RawItem> items, String userAnswerComment) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RawItem(String claim,
                   String verdict,
                   String sourceQuote,
                   Integer citationIndex,
                   String correction,
                   String tag,
                   String chapterPath) {
    }
}
