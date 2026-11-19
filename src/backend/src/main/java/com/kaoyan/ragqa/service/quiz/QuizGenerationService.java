package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.web.dto.QuizGenerateRequest;
import com.kaoyan.ragqa.web.dto.QuizGenerationJobResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

/** 出题门面：请求线程完成鉴权、配置解析与任务落库，再把慢活交给 quizExecutor。 */
@Service
public class QuizGenerationService {

    private static final Logger log = LoggerFactory.getLogger(QuizGenerationService.class);
    static final int MIN_COUNT = 1;
    static final int MAX_COUNT = 10;
    static final int DEFAULT_COUNT = 10;

    private final KnowledgeBaseAccessService accessService;
    private final LlmConfigResolver llmConfigResolver;
    private final QuizRepository quizRepository;
    private final QuizGenerationRunner runner;

    public QuizGenerationService(KnowledgeBaseAccessService accessService,
                                 LlmConfigResolver llmConfigResolver,
                                 QuizRepository quizRepository,
                                 QuizGenerationRunner runner) {
        this.accessService = accessService;
        this.llmConfigResolver = llmConfigResolver;
        this.quizRepository = quizRepository;
        this.runner = runner;
    }

    public QuizGenerationJobResponse start(Long userId, QuizGenerateRequest request) {
        if (request == null || request.knowledgeBaseId() == null) {
            throw badRequest("请选择知识库");
        }
        int count = request.count() == null ? DEFAULT_COUNT : request.count();
        if (count < MIN_COUNT || count > MAX_COUNT) {
            throw badRequest("一次最多生成 " + MAX_COUNT + " 道题");
        }
        Long knowledgeBaseId = request.knowledgeBaseId();
        accessService.requireOwnedKb(knowledgeBaseId, userId);

        ResolvedLlmConfig config = llmConfigResolver.resolve(userId);
        if (quizRepository.countIndexedChunks(knowledgeBaseId) == 0) {
            throw badRequest("该知识库还没有已入库的资料，请先上传并等待解析完成");
        }
        if (quizRepository.hasRunningJob(userId)) {
            throw conflict("已有出题任务在运行，请等待结束后再试");
        }

        Long jobId;
        try {
            jobId = quizRepository.insertJob(userId, knowledgeBaseId, count);
        }
        catch (DataIntegrityViolationException ex) {
            // 并发连点由部分唯一索引兜底：同一用户同时只允许一个 RUNNING
            throw conflict("已有出题任务在运行，请等待结束后再试");
        }

        try {
            runner.run(jobId, userId, knowledgeBaseId, config, count);
        }
        catch (RuntimeException ex) {
            log.warn("出题任务提交失败: jobId={}, reason={}", jobId, ex.getMessage());
            quizRepository.finishJob(jobId, "FAILED", "出题线程池繁忙，请稍后重试");
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "出题线程池繁忙，请稍后重试");
        }
        return getJob(userId, jobId);
    }

    public QuizGenerationJobResponse getJob(Long userId, Long jobId) {
        return quizRepository.findJobForUser(jobId, userId)
                .map(QuizGenerationService::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "出题任务不存在"));
    }

    /** 页面刷新后恢复轮询用：返回该用户最近一条 RUNNING 任务。 */
    public Optional<QuizGenerationJobResponse> findRunningJob(Long userId) {
        return quizRepository.findRunningJobForUser(userId)
                .map(QuizGenerationService::toResponse);
    }

    private static QuizGenerationJobResponse toResponse(QuizRepository.JobRow row) {
        return new QuizGenerationJobResponse(
                row.id(), row.knowledgeBaseId(), row.status(), row.requestedCount(),
                row.generatedCount(), row.failedCount(), row.errorMessage(),
                row.startedAt(), row.finishedAt());
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
