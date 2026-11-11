package com.kaoyan.ragqa.service.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.kaoyan.ragqa.config.AsyncConfig;
import com.kaoyan.ragqa.repository.EvalRepository;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmCallContext;
import com.kaoyan.ragqa.service.llm.LlmCallType;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/**
 * 评测结果的 LLM 自动评分（LLM-as-judge）。
 *
 * 约束：
 * - 用用户默认档案（一般是 deepseek-chat）当裁判，temperature=0 求稳定；
 * - 只写 auto_score/auto_note，永远不碰 manual_score/manual_note；
 * - 单条失败不影响其他题，最后按成功比例落 SUCCEEDED / PARTIAL / FAILED。
 */
@Component
public class EvalAutoScoreRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalAutoScoreRunner.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_NOTE = 500;

    static final String JUDGE_SYSTEM_PROMPT = """
            你是考研专业课阅卷老师。请根据【问题】【参考答案】【考生回答】给出 1–5 的整数分：
            5 = 要点完整且准确；4 = 要点基本完整；3 = 覆盖主要要点但有遗漏；
            2 = 只沾边或明显不全；1 = 错误、空泛或答非所问。
            只输出一行 JSON，不要 Markdown 代码块，不要多余文字：
            {"score": 3, "reason": "不超过 80 字的中文理由"}
            """;

    private final EvalRepository repository;
    private final LlmGateway llmGateway;

    public EvalAutoScoreRunner(EvalRepository repository, LlmGateway llmGateway) {
        this.repository = repository;
        this.llmGateway = llmGateway;
    }

    @Async(AsyncConfig.EVAL_EXECUTOR)
    public void run(Long runId, Long userId, Long knowledgeBaseId, ResolvedLlmConfig judge) {
        try {
            List<EvalRepository.ResultRow> rows = repository.listScorableResults(runId, userId);
            int succeeded = 0;
            int failed = 0;
            for (EvalRepository.ResultRow row : rows) {
                try {
                    Verdict verdict = judge(row, userId, knowledgeBaseId, judge);
                    repository.updateAutoScore(row.id(), userId, verdict.score(), verdict.reason());
                    succeeded++;
                }
                catch (RuntimeException e) {
                    repository.updateAutoScore(row.id(), userId, null,
                            truncate("自动评分失败：" + safeMessage(e)));
                    failed++;
                    log.warn("自动评分失败: runId={}, resultId={}, reason={}",
                            runId, row.id(), safeMessage(e));
                }
            }
            String status = failed == 0 ? "SUCCEEDED" : (succeeded == 0 ? "FAILED" : "PARTIAL");
            repository.finishAutoScore(runId, status);
        }
        catch (RuntimeException e) {
            log.error("自动评分任务失败: runId={}", runId, e);
            repository.finishAutoScore(runId, "FAILED");
        }
    }

    private Verdict judge(EvalRepository.ResultRow row, Long userId, Long knowledgeBaseId,
                          ResolvedLlmConfig judgeConfig) {
        ChatResult result = llmGateway.chat(
                new LlmCallContext(userId, knowledgeBaseId, null, LlmCallType.EVAL_JUDGE),
                new ChatRequest(JUDGE_SYSTEM_PROMPT, buildUserPrompt(row), 0.0),
                judgeConfig);
        return parseVerdict(result.content());
    }

    static String buildUserPrompt(EvalRepository.ResultRow row) {
        String reference = row.referenceAnswer() == null || row.referenceAnswer().isBlank()
                ? "（本题未提供参考答案，请按学科常识判断）"
                : row.referenceAnswer();
        return """
                【问题】
                %s

                【参考答案】
                %s

                【考生回答】
                %s
                """.formatted(row.question(), reference, row.answer());
    }

    /** 只认 JSON 里的 score；外面包了 ```json 或寒暄也能抠出来。分数夹到 1–5。 */
    static Verdict parseVerdict(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("裁判返回为空");
        }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("裁判返回不是 JSON");
        }
        try {
            RawVerdict raw = JSON.readValue(content.substring(start, end + 1), RawVerdict.class);
            if (raw == null || raw.score() == null) {
                throw new IllegalStateException("裁判返回缺少 score 字段");
            }
            int score = Math.max(1, Math.min(5, raw.score()));
            String reason = raw.reason() == null || raw.reason().isBlank()
                    ? "（裁判未给出理由）"
                    : raw.reason().trim();
            return new Verdict(score, truncate(reason));
        }
        catch (JacksonException e) {
            // 明确抛业务异常，让调用方把原因写进 auto_note
            throw new IllegalStateException("裁判返回 JSON 无法解析");
        }
    }

    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= MAX_NOTE ? value : value.substring(0, MAX_NOTE);
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            return error.getClass().getSimpleName();
        }
        return message;
    }

    record Verdict(int score, String reason) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RawVerdict(Integer score, String reason) {
    }
}
