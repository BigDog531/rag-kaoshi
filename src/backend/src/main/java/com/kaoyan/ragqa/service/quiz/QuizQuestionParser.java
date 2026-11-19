package com.kaoyan.ragqa.service.quiz;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.kaoyan.ragqa.repository.QuizRepository;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 出题结果解析与校验：把模型返回的文本变成可落库的 {@link QuizQuestionDraft}。
 *
 * 校验分两层：
 * 1) 结构层：JSON 可解析、题干/选项/答案/解析长度与取值合法；
 * 2) 证据层：sourceQuote 归一化后必须连续出现在某个候选 chunk 的原文里，匹配到的 chunk 作为该题引用。
 *
 * 任何一条不满足都抛 {@link QuizQuestionParseException}，message 直接用于修复重试。
 */
@Component
public class QuizQuestionParser {

    static final int MIN_STEM = 10;
    static final int MAX_STEM = 500;
    static final int MIN_EXPLANATION = 20;
    static final int MAX_EXPLANATION = 2000;
    static final int MIN_QUOTE_CHARS = 8;
    private static final List<String> KEYS = List.of("A", "B", "C", "D");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * @param content    模型原始输出，允许被 ```json 代码块或寒暄包裹
     * @param candidates 本次 Prompt 里出现过的资料片段；引用只能从这些片段中匹配
     * @param fileName   兜底文件名（候选 chunk 自带文件名时优先用 chunk 的）
     */
    public ParsedQuestion parse(String content, List<QuizRepository.SourceChunkRow> candidates,
                                String fileName) {
        return parse(content, candidates, fileName, null);
    }

    /**
     * @param expectedAnswer 目标答案位置（A–D）；非空时校验模型是否把正确答案放在指定项
     */
    public ParsedQuestion parse(String content, List<QuizRepository.SourceChunkRow> candidates,
                                String fileName, String expectedAnswer) {
        if (content == null || content.isBlank()) {
            throw new QuizQuestionParseException("模型返回为空");
        }
        RawQuestion raw = readJson(content);

        String stem = text(raw.stem());
        if (stem.length() < MIN_STEM || stem.length() > MAX_STEM) {
            throw new QuizQuestionParseException(
                    "题干长度必须在 " + MIN_STEM + "–" + MAX_STEM + " 字之间，当前 " + stem.length() + " 字");
        }

        List<QuizOption> options = parseOptions(raw.options());
        String answer = text(raw.answer()).toUpperCase(Locale.ROOT);
        if (!KEYS.contains(answer)) {
            throw new QuizQuestionParseException("answer 必须是 A–D 之一");
        }
        if (expectedAnswer != null && !expectedAnswer.isBlank()
                && !answer.equals(expectedAnswer.strip().toUpperCase(Locale.ROOT))) {
            throw new QuizQuestionParseException("正确答案必须放在 " + expectedAnswer.strip().toUpperCase(Locale.ROOT) + " 项");
        }

        String explanation = text(raw.explanation());
        if (explanation.length() < MIN_EXPLANATION || explanation.length() > MAX_EXPLANATION) {
            throw new QuizQuestionParseException(
                    "解析长度必须在 " + MIN_EXPLANATION + "–" + MAX_EXPLANATION + " 字之间，当前 "
                            + explanation.length() + " 字");
        }

        String sourceQuote = text(raw.sourceQuote());
        if (QuizTextNormalizer.effectiveLength(sourceQuote) < MIN_QUOTE_CHARS) {
            throw new QuizQuestionParseException("sourceQuote 至少需要 " + MIN_QUOTE_CHARS + " 个有效字符");
        }
        if (sourceQuote.endsWith("：") || sourceQuote.endsWith(":")) {
            throw new QuizQuestionParseException(
                    "sourceQuote 不能只截到冒号前的引导句，必须复制包含答案依据的完整句子");
        }
        QuizRepository.SourceChunkRow matched = matchQuote(sourceQuote, candidates);
        if (matched == null) {
            throw new QuizQuestionParseException(
                    "sourceQuote 未在所给资料中找到；必须逐字复制资料中的一句连续原文，不得改写或拼接");
        }

        String sourceFileName = matched.fileName() == null || matched.fileName().isBlank()
                ? fileName
                : matched.fileName();
        String chapterPath = text(raw.chapterPath());
        if (chapterPath.isEmpty()) {
            chapterPath = QuizSourceSupport.chapterPath(matched.rawText(), sourceFileName);
        }
        else {
            chapterPath = truncate(chapterPath, QuizSourceSupport.MAX_CHAPTER_PATH);
        }
        String tag = QuizTagNormalizer.normalize(text(raw.tag()), chapterPath, sourceFileName);

        QuizQuestionDraft draft = new QuizQuestionDraft(
                stem, options, answer, explanation, sourceQuote, tag, chapterPath);
        return new ParsedQuestion(draft, matched, QuizTextNormalizer.stemHash(stem));
    }

    /** 兼容 ```json 代码块与前后寒暄：取第一个 { 到最后一个 } 之间的内容。 */
    static String extractJson(String content) {
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new QuizQuestionParseException("返回内容不含 JSON 对象");
        }
        return content.substring(start, end + 1);
    }

    private static RawQuestion readJson(String content) {
        try {
            RawQuestion raw = JSON.readValue(extractJson(content), RawQuestion.class);
            if (raw == null) {
                throw new QuizQuestionParseException("返回内容不是合法的题目 JSON 对象");
            }
            return raw;
        }
        catch (JacksonException ex) {
            throw new QuizQuestionParseException("返回内容不是合法 JSON，字段名或类型不符合要求");
        }
    }

    private static List<QuizOption> parseOptions(List<RawOption> rawOptions) {
        if (rawOptions == null || rawOptions.size() != 4) {
            throw new QuizQuestionParseException("options 必须恰好包含 4 个选项");
        }
        List<QuizOption> options = new ArrayList<>(4);
        for (RawOption rawOption : rawOptions) {
            if (rawOption == null) {
                throw new QuizQuestionParseException("options 中存在空选项");
            }
            String key = text(rawOption.key()).toUpperCase(Locale.ROOT);
            String optionText = text(rawOption.text());
            if (!KEYS.contains(key)) {
                throw new QuizQuestionParseException("选项 key 必须是 A–D");
            }
            if (options.stream().anyMatch(existing -> existing.key().equals(key))) {
                throw new QuizQuestionParseException("选项 key 重复：" + key);
            }
            if (optionText.isEmpty()) {
                throw new QuizQuestionParseException("选项 " + key + " 的正文不能为空");
            }
            if (options.stream().anyMatch(existing ->
                    QuizTextNormalizer.normalize(existing.text())
                            .equals(QuizTextNormalizer.normalize(optionText)))) {
                throw new QuizQuestionParseException("选项正文不能重复");
            }
            options.add(new QuizOption(key, optionText));
        }
        options.sort(Comparator.comparing(QuizOption::key));
        if (!options.stream().map(QuizOption::key).toList().equals(KEYS)) {
            throw new QuizQuestionParseException("选项 key 必须完整覆盖 A–D");
        }
        return List.copyOf(options);
    }

    private static QuizRepository.SourceChunkRow matchQuote(
            String sourceQuote, List<QuizRepository.SourceChunkRow> candidates) {
        if (candidates == null) {
            return null;
        }
        String needle = QuizTextNormalizer.normalize(sourceQuote);
        if (needle.isEmpty()) {
            return null;
        }
        return candidates.stream()
                .filter(candidate -> candidate != null && candidate.rawText() != null)
                .filter(candidate -> QuizTextNormalizer.normalize(candidate.rawText()).contains(needle))
                .findFirst()
                .orElse(null);
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 校验通过的题目 + 匹配到的原文 chunk + 题干指纹。 */
    public record ParsedQuestion(QuizQuestionDraft draft,
                                 QuizRepository.SourceChunkRow matchedChunk,
                                 String stemHash) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RawQuestion(String stem,
                       List<RawOption> options,
                       String answer,
                       String explanation,
                       String sourceQuote,
                       String tag,
                       String chapterPath) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RawOption(String key, String text) {
    }
}
