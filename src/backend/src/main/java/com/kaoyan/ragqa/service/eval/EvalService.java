package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.entity.LlmModelProfile;
import com.kaoyan.ragqa.repository.EvalRepository;
import com.kaoyan.ragqa.repository.LlmModelProfileRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.service.chat.CitationSupport;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.web.dto.EvalCaseRequest;
import com.kaoyan.ragqa.web.dto.EvalDatasetRequest;
import com.kaoyan.ragqa.web.dto.EvalDatasetResponse;
import com.kaoyan.ragqa.web.dto.EvalResultResponse;
import com.kaoyan.ragqa.web.dto.EvalRunRequest;
import com.kaoyan.ragqa.web.dto.EvalRunResponse;
import com.kaoyan.ragqa.web.dto.EvalScoreRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 评测集与评测轮次的门面：只做校验、归属与编排，真正跑题在 {@link EvalRunner}。
 * 越权一律 404，避免探测别人的数据集/结果是否存在。
 */
@Service
public class EvalService {

    private static final Logger log = LoggerFactory.getLogger(EvalService.class);

    /** 功能边界，不是部署参数：题太多会烧钱，档案太多对比表也看不过来。 */
    static final int MAX_CASES = 50;
    static final int MAX_PROFILES = 4;
    static final int MAX_NAME = 50;
    static final int MAX_NOTE = 200;

    private final EvalRepository repository;
    private final KnowledgeBaseAccessService accessService;
    private final LlmModelProfileRepository profileRepository;
    private final EvalRunner evalRunner;
    private final EvalAutoScoreRunner autoScoreRunner;
    private final LlmConfigResolver llmConfigResolver;

    public EvalService(EvalRepository repository,
                       KnowledgeBaseAccessService accessService,
                       LlmModelProfileRepository profileRepository,
                       EvalRunner evalRunner,
                       EvalAutoScoreRunner autoScoreRunner,
                       LlmConfigResolver llmConfigResolver) {
        this.repository = repository;
        this.accessService = accessService;
        this.profileRepository = profileRepository;
        this.evalRunner = evalRunner;
        this.autoScoreRunner = autoScoreRunner;
        this.llmConfigResolver = llmConfigResolver;
    }

    @Transactional
    public EvalDatasetResponse createDataset(Long userId, EvalDatasetRequest request) {
        String name = trimToNull(request == null ? null : request.name());
        if (name == null || name.length() > MAX_NAME) {
            throw badRequest("评测集名称不能为空且不超过 " + MAX_NAME + " 个字符");
        }
        Long knowledgeBaseId = request.knowledgeBaseId();
        if (knowledgeBaseId == null) {
            throw badRequest("请选择知识库");
        }
        List<EvalCaseRequest> cases = request.cases();
        if (cases == null || cases.isEmpty()) {
            throw badRequest("至少需要 1 道题");
        }
        if (cases.size() > MAX_CASES) {
            throw badRequest("最多 " + MAX_CASES + " 道题");
        }
        accessService.requireOwnedKb(knowledgeBaseId, userId);

        int version = repository.nextVersion(userId, knowledgeBaseId, name);
        Long datasetId = repository.insertDataset(userId, knowledgeBaseId, name, version);
        for (int i = 0; i < cases.size(); i++) {
            EvalCaseRequest item = cases.get(i);
            String question = trimToNull(item == null ? null : item.question());
            if (question == null) {
                throw badRequest("第 " + (i + 1) + " 行问题为空");
            }
            repository.insertCase(datasetId, i + 1, question,
                    item.referenceAnswer() == null ? "" : item.referenceAnswer().trim(),
                    trimToNull(item.chapter()));
        }
        return toDataset(repository.findDataset(datasetId, userId)
                .orElseThrow(() -> notFound("评测集创建失败")));
    }

    public List<EvalDatasetResponse> listDatasets(Long userId) {
        return repository.listDatasets(userId).stream().map(EvalService::toDataset).toList();
    }

    /**
     * CSV 导入：列顺序「问题,参考答案,章节」，表头可选。
     * 解析与校验失败都回 400，避免入库一个半截数据集。
     */
    @Transactional
    public EvalDatasetResponse importCsv(Long userId, Long knowledgeBaseId,
                                         String name, String filename, byte[] content) {
        String datasetName = trimToNull(name);
        if (datasetName == null) {
            datasetName = trimToNull(filename == null ? null
                    : filename.replaceAll("(?i)\\.csv$", ""));
        }
        List<EvalCaseRequest> cases;
        try {
            cases = EvalCsvImporter.parse(content);
        }
        catch (IllegalArgumentException e) {
            throw badRequest("CSV 解析失败：" + e.getMessage());
        }
        return createDataset(userId, new EvalDatasetRequest(
                datasetName == null ? "CSV 导入" : datasetName, knowledgeBaseId, cases));
    }

    public EvalRunResponse startRun(Long userId, EvalRunRequest request) {
        if (request == null || request.datasetId() == null) {
            throw badRequest("请选择评测集");
        }
        EvalRepository.DatasetRow dataset = repository
                .findDataset(request.datasetId(), userId)
                .orElseThrow(() -> notFound("评测集不存在"));
        List<Long> profileIds = distinct(request.profileIds());
        if (profileIds.isEmpty() || profileIds.size() > MAX_PROFILES) {
            throw badRequest("请选择 1–" + MAX_PROFILES + " 个模型档案");
        }
        List<LlmModelProfile> profiles = new ArrayList<>(profileIds.size());
        for (Long profileId : profileIds) {
            LlmModelProfile profile = profileRepository.findByIdAndUserId(profileId, userId)
                    .orElseThrow(() -> notFound("模型档案不存在"));
            if (!profile.isEnabled()) {
                throw badRequest("模型档案已停用：" + profile.getName());
            }
            profiles.add(profile);
        }
        int caseCount = repository.listEnabledCases(dataset.id()).size();
        if (caseCount == 0) {
            throw badRequest("评测集没有可用题目");
        }
        if (repository.hasRunning(userId)) {
            throw conflict("已有评测正在运行，请等待结束");
        }

        Long runId;
        try {
            runId = repository.insertRun(dataset.id(), userId, profiles.size(), caseCount);
            for (LlmModelProfile profile : profiles) {
                repository.insertRunProfile(runId, profile.getId(),
                        profile.getName(), profile.getModel());
            }
        }
        catch (DataIntegrityViolationException e) {
            // 并发提交时靠部分唯一索引兜底，第二个请求直接 409
            throw conflict("已有评测正在运行，请等待结束");
        }

        try {
            evalRunner.run(runId);
        }
        catch (RuntimeException e) {
            log.warn("评测任务提交失败: runId={}, reason={}", runId, e.getMessage());
            repository.markRun(runId, "FAILED", "评测线程池繁忙，请稍后重试");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "评测线程池繁忙，请稍后重试");
        }
        return toRun(repository.findRun(runId, userId)
                .orElseThrow(() -> notFound("评测轮次不存在")));
    }

    public List<EvalRunResponse> listRuns(Long userId, Integer limit) {
        int size = limit == null ? 20 : Math.max(1, Math.min(50, limit));
        return repository.listRuns(userId, size).stream().map(EvalService::toRun).toList();
    }

    public EvalRunResponse getRun(Long userId, Long runId) {
        return toRun(repository.findRun(runId, userId)
                .orElseThrow(() -> notFound("评测轮次不存在")));
    }

    public List<EvalResultResponse> listResults(Long userId, Long runId) {
        repository.findRun(runId, userId).orElseThrow(() -> notFound("评测轮次不存在"));
        return repository.listResults(runId, userId).stream().map(EvalService::toResult).toList();
    }

    /**
     * 触发 LLM 自动评分：异步跑，立即返回 RUNNING 状态供前端轮询。
     * 先解析默认档案再抢占状态，没配 Key 时不会留下一个永远 RUNNING 的轮次。
     */
    public EvalRunResponse autoScore(Long userId, Long runId) {
        EvalRepository.RunRow run = repository.findRun(runId, userId)
                .orElseThrow(() -> notFound("评测轮次不存在"));
        if ("RUNNING".equals(run.status())) {
            throw conflict("评测还在运行，结束后再自动评分");
        }
        if (repository.countScorableResults(runId, userId) == 0) {
            throw badRequest("本轮没有可自动评分的结果");
        }
        ResolvedLlmConfig judge = llmConfigResolver.resolve(userId);
        if (repository.beginAutoScore(runId, userId) == 0) {
            throw conflict("自动评分已在运行，请稍后再看");
        }
        try {
            autoScoreRunner.run(runId, userId, run.knowledgeBaseId(), judge);
        }
        catch (RuntimeException e) {
            log.warn("自动评分任务提交失败: runId={}, reason={}", runId, e.getMessage());
            repository.finishAutoScore(runId, "FAILED");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "自动评分线程池繁忙，请稍后重试");
        }
        return getRun(userId, runId);
    }

    public void score(Long userId, Long resultId, EvalScoreRequest request) {
        Integer score = request == null ? null : request.score();
        if (score == null || score < 1 || score > 5) {
            throw badRequest("评分必须是 1–5 分");
        }
        String note = trimToNull(request.note());
        if (note != null && note.length() > MAX_NOTE) {
            throw badRequest("备注最多 " + MAX_NOTE + " 个字符");
        }
        if (repository.updateScore(resultId, userId, score, note) == 0) {
            throw notFound("评测结果不存在");
        }
    }

    public byte[] exportCsv(Long userId, Long runId) {
        repository.findRun(runId, userId).orElseThrow(() -> notFound("评测轮次不存在"));
        List<EvalResultResponse> results = repository.listResults(runId, userId).stream()
                .map(EvalService::toResult)
                .toList();
        return EvalCsvExporter.toCsv(results);
    }

    private static EvalDatasetResponse toDataset(EvalRepository.DatasetRow row) {
        return new EvalDatasetResponse(row.id(), row.name(), row.knowledgeBaseId(),
                row.knowledgeBaseName(), row.version(), row.caseCount(), row.createdAt());
    }

    private static EvalRunResponse toRun(EvalRepository.RunRow row) {
        return new EvalRunResponse(row.id(), row.datasetId(), row.datasetName(), row.status(),
                row.profileCount(), row.caseCount(), row.startedAt(), row.finishedAt(),
                row.errorMessage(), row.autoScoreStatus(), row.autoScoredAt());
    }

    private static EvalResultResponse toResult(EvalRepository.ResultRow row) {
        return new EvalResultResponse(row.id(), row.caseId(), row.seq(), row.chapter(),
                row.question(), row.referenceAnswer(), row.profileName(), row.model(), row.answer(),
                row.grounded(), CitationSupport.parseCitations(row.citationsJson()),
                row.inputTokens(), row.outputTokens(), row.cost(), row.latencyMs(),
                row.success(), row.errorMessage(), row.manualScore(), row.manualNote(),
                row.autoScore(), row.autoNote());
    }

    private static List<Long> distinct(List<Long> ids) {
        if (ids == null) {
            return List.of();
        }
        LinkedHashSet<Long> unique = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null) {
                unique.add(id);
            }
        }
        return List.copyOf(unique);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
