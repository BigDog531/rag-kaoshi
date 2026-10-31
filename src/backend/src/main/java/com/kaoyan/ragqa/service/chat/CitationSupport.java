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
 * 引用后处理：编号清理、未命中免责声明兜底、检索结果 → 引用 DTO。
 *
 * 设计口径（DECISIONS F7）：
 *  1. citations 固定返回本次检索到的全部片段，index 与 Prompt 的 [n] 对齐；
 *  2. 回答里越界/为 0 的编号直接删掉，避免模型编造 [6] 而列表只有 5 条；
 *  3. grounded=false 时删光编号，并保证回答含“知识库未覆盖”标识；
 *  4. grounded=true 但模型漏标时，不删正文，仍返回全量 citations。
 */
public final class CitationSupport {

    private static final Pattern CITATION = Pattern.compile("\\[(\\d{1,2})]");
    private static final String DISCLAIMER =
            "\n\n【知识库未覆盖，以上为模型通用知识，仅供参考】";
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
