package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.config.AsyncConfig;
import com.kaoyan.ragqa.repository.EvalRepository;
import com.kaoyan.ragqa.service.chat.CitationSupport;
import com.kaoyan.ragqa.service.chat.QaCacheService;
import com.kaoyan.ragqa.service.chat.RagPromptBuilder;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.ChatUsage;
import com.kaoyan.ragqa.service.llm.LlmCallContext;
import com.kaoyan.ragqa.service.llm.LlmCallType;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.LlmUsageRecorder;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.service.retrieval.VectorSearchService;
import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 评测执行器：一次 run 在独立线程里串行跑完，不占用 SSE / 解析线程池。
 *
 * 同题对照的关键约束：每道题只检索一次，把同一份命中块与 Prompt 发给所有模型。
 * 否则不同模型拿到的资料不同，比出来的差异就说不清是模型差异还是检索差异。
 */
@Component
public class EvalRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);

    private final EvalRepository repository;
    private final VectorSearchService vectorSearchService;
    private final LlmConfigResolver llmConfigResolver;
    private final LlmGateway llmGateway;

    public EvalRunner(EvalRepository repository,
                      VectorSearchService vectorSearchService,
                      LlmConfigResolver llmConfigResolver,
                      LlmGateway llmGateway) {
        this.repository = repository;
        this.vectorSearchService = vectorSearchService;
        this.llmConfigResolver = llmConfigResolver;
        this.llmGateway = llmGateway;
    }

    @Async(AsyncConfig.EVAL_EXECUTOR)
    public void run(Long runId) {
        try {
            EvalRepository.RunRow run = repository.findRunById(runId).orElse(null);
            if (run == null) {
                return;
            }
            EvalRepository.DatasetRow dataset = repository
                    .findDataset(run.datasetId(), run.userId())
                    .orElseThrow(() -> new IllegalStateException("评测集不存在: " + run.datasetId()));
            List<EvalRepository.CaseRow> cases =
                    repository.listEnabledCases(dataset.id());
            List<EvalRepository.RunProfileRow> profiles =
                    repository.listRunProfiles(runId);

            int total = 0;
            int succeeded = 0;
            for (EvalRepository.CaseRow evalCase : cases) {
                List<SearchResultResponse> hits;
                try {
                    hits = vectorSearchService.search(
                            dataset.knowledgeBaseId(), evalCase.question(), null);
                }
                catch (RuntimeException e) {
                    for (EvalRepository.RunProfileRow profile : profiles) {
                        repository.insertResult(runId, evalCase.id(), profile.profileId(),
                                profile.profileName(), profile.model(), null, false, "[]", "[]",
                                null, 0, 0, null, 0, false,
                                "检索失败: " + safeMessage(e));
                        total++;
                    }
                    continue;
                }

                boolean grounded = !hits.isEmpty();
                List<CitationResponse> citations = CitationSupport.toCitations(hits);
                String userPrompt = RagPromptBuilder.userPrompt(evalCase.question(), hits);
                ChatRequest request = new ChatRequest(
                        RagPromptBuilder.systemPrompt(grounded), userPrompt, null, List.of());
                String citationsJson = CitationSupport.citationsJson(citations);
                String chunkIdsJson = chunkIdsJson(hits);
                String contextHash = QaCacheService.hash(userPrompt);

                for (EvalRepository.RunProfileRow profile : profiles) {
                    total++;
                    if (profile.profileId() == null) {
                        repository.insertResult(runId, evalCase.id(), null,
                                profile.profileName(), profile.model(), null, grounded,
                                citationsJson, chunkIdsJson, contextHash, 0, 0, null, 0, false,
                                "模型档案已被删除");
                        continue;
                    }
                    long started = System.nanoTime();
                    try {
                        ResolvedLlmConfig config =
                                llmConfigResolver.resolve(run.userId(), profile.profileId());
                        ChatResult result = llmGateway.chat(
                                new LlmCallContext(run.userId(), dataset.knowledgeBaseId(),
                                        null, LlmCallType.EVAL),
                                request, config);
                        // D97/D114：与问答同一口径，只有整题自述未覆盖（或【结论】未覆盖且无有效引用）才降级
                        boolean answerGrounded = grounded
                                && !CitationSupport.declaresNotCovered(result.content(), citations.size());
                        CitationSupport.CleanedAnswer cleaned = CitationSupport.cleanAnswer(
                                result.content(), answerGrounded, citations.size());
                        ChatUsage usage = result.usage() == null ? ChatUsage.empty() : result.usage();
                        repository.insertResult(runId, evalCase.id(), profile.profileId(),
                                profile.profileName(), profile.model(), cleaned.content(),
                                answerGrounded, answerGrounded ? citationsJson : "[]",
                                chunkIdsJson, contextHash,
                                usage.inputTokens(), usage.outputTokens(),
                                LlmUsageRecorder.costOf(usage, config, false),
                                elapsedMs(started), true, null);
                        succeeded++;
                    }
                    catch (RuntimeException e) {
                        repository.insertResult(runId, evalCase.id(), profile.profileId(),
                                profile.profileName(), profile.model(), null, grounded,
                                citationsJson, chunkIdsJson, contextHash, 0, 0, null,
                                elapsedMs(started), false, safeMessage(e));
                    }
                }
            }

            String status = succeeded == 0 ? "FAILED"
                    : (succeeded == total ? "SUCCEEDED" : "PARTIAL");
            String error = succeeded == total ? null
                    : "部分题目失败：" + (total - succeeded) + "/" + total;
            repository.markRun(runId, status, error);
        }
        catch (RuntimeException e) {
            log.error("评测任务失败: runId={}", runId, e);
            repository.markRun(runId, "FAILED", safeMessage(e));
        }
    }

    private static String chunkIdsJson(List<SearchResultResponse> hits) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < hits.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(hits.get(i).chunkId());
        }
        return sb.append(']').toString();
    }

    private static int elapsedMs(long startedNanos) {
        return (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - startedNanos) / 1_000_000);
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            message = error.getClass().getSimpleName();
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }
}
