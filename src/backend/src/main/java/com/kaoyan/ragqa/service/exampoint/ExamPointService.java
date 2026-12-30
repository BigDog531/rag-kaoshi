package com.kaoyan.ragqa.service.exampoint;

import com.kaoyan.ragqa.entity.enums.ExamPointImportance;
import com.kaoyan.ragqa.repository.ExamPointRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.web.dto.ExamPointImportResponse;
import com.kaoyan.ragqa.web.dto.ExamPointRequest;
import com.kaoyan.ragqa.web.dto.ExamPointResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 考点管理（D45 最小版）：CSV 导入、列表、删除。
 *
 * 手工录入选择 CSV 而不是单条表单：老师划重点通常先在 Excel 里整理，
 * 批量导入比逐条点选省时间；页面只负责查看、删除和重导，不做在线编辑。
 */
@Service
public class ExamPointService {

    private final ExamPointRepository repository;
    private final KnowledgeBaseAccessService accessService;

    public ExamPointService(ExamPointRepository repository,
                            KnowledgeBaseAccessService accessService) {
        this.repository = repository;
        this.accessService = accessService;
    }

    @Transactional
    public ExamPointImportResponse importCsv(Long userId, Long knowledgeBaseId, byte[] bytes) {
        accessService.requireOwnedKb(knowledgeBaseId, userId);
        List<ExamPointCsvImporter.Draft> drafts = ExamPointCsvImporter.parse(bytes);
        Set<String> knownChapters = new LinkedHashSet<>(
                repository.listIndexedChapterPaths(knowledgeBaseId));
        Set<String> unmatched = new LinkedHashSet<>();
        int imported = 0;
        int updated = 0;
        for (ExamPointCsvImporter.Draft draft : drafts) {
            boolean inserted = repository.upsert(userId, knowledgeBaseId,
                    new ExamPointRepository.Snapshot(
                            draft.chapterPath(), draft.pointName(),
                            draft.importance().name(), draft.questionTypes()));
            if (inserted) {
                imported++;
            }
            else {
                updated++;
            }
            if (!isChapterKnown(draft.chapterPath(), knownChapters)) {
                unmatched.add(draft.chapterPath());
            }
        }
        return new ExamPointImportResponse(imported, updated, imported + updated,
                List.copyOf(unmatched));
    }

    public List<ExamPointResponse> list(Long userId, Long knowledgeBaseId) {
        accessService.requireOwnedKb(knowledgeBaseId, userId);
        return repository.list(userId, knowledgeBaseId).stream()
                .map(ExamPointService::toResponse)
                .toList();
    }

    public void delete(Long userId, Long id) {
        if (id == null || repository.delete(userId, id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "考点不存在");
        }
    }

    /** 单条新增：保留 CSV 批量导入，同时允许在页面上补录个别考点。 */
    @Transactional
    public ExamPointResponse create(Long userId, ExamPointRequest request) {
        if (request == null || request.knowledgeBaseId() == null) {
            throw badRequest("请选择知识库");
        }
        accessService.requireOwnedKb(request.knowledgeBaseId(), userId);
        ExamPointRepository.Snapshot snapshot = validateSnapshot(request);
        if (repository.existsByKey(userId, request.knowledgeBaseId(), snapshot.chapterPath(),
                snapshot.pointName(), null)) {
            throw conflict("同一章节下已存在同名考点「" + snapshot.pointName() + "」");
        }
        Long id = repository.insertNew(userId, request.knowledgeBaseId(), snapshot);
        if (id == null) {
            throw conflict("同一章节下已存在同名考点「" + snapshot.pointName() + "」");
        }
        return repository.findByIdForUser(id, userId)
                .map(ExamPointService::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "考点不存在"));
    }

    /** 单条编辑：只改内容，不改知识库归属；越权或不存在统一 404。 */
    @Transactional
    public ExamPointResponse update(Long userId, Long id, ExamPointRequest request) {
        ExamPointRepository.ExamPointRow existing = id == null
                ? null
                : repository.findByIdForUser(id, userId).orElse(null);
        if (existing == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "考点不存在");
        }
        ExamPointRepository.Snapshot snapshot = validateSnapshot(request);
        if (repository.existsByKey(userId, existing.knowledgeBaseId(), snapshot.chapterPath(),
                snapshot.pointName(), existing.id())) {
            throw conflict("同一章节下已存在同名考点「" + snapshot.pointName() + "」");
        }
        repository.update(userId, id, snapshot);
        return repository.findByIdForUser(id, userId)
                .map(ExamPointService::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "考点不存在"));
    }

    /** 单条校验：长度与 CSV 导入口径一致，重要度只认 了解/掌握/重点，题型只认三档。 */
    private static ExamPointRepository.Snapshot validateSnapshot(ExamPointRequest request) {
        if (request == null) {
            throw badRequest("请填写考点内容");
        }
        String chapterPath = request.chapterPath() == null ? "" : request.chapterPath().strip();
        if (chapterPath.isEmpty()) {
            throw badRequest("章节路径不能为空");
        }
        if (chapterPath.length() > ExamPointCsvImporter.MAX_CHAPTER_PATH) {
            throw badRequest("章节路径最多 " + ExamPointCsvImporter.MAX_CHAPTER_PATH + " 字");
        }
        String pointName = request.pointName() == null ? "" : request.pointName().strip();
        if (pointName.isEmpty()) {
            throw badRequest("考点不能为空");
        }
        if (pointName.length() > ExamPointCsvImporter.MAX_POINT_NAME) {
            throw badRequest("考点最多 " + ExamPointCsvImporter.MAX_POINT_NAME + " 字");
        }
        ExamPointImportance importance = ExamPointImportance.parse(request.importance());
        if (importance == null) {
            throw badRequest("重要度只支持 了解 / 掌握 / 重点");
        }
        String questionTypes = normalizeTypes(request.questionTypes());
        return new ExamPointRepository.Snapshot(
                chapterPath, pointName, importance.name(), questionTypes);
    }

    private static String normalizeTypes(List<String> types) {
        if (types == null || types.isEmpty()) {
            return "SINGLE_CHOICE";
        }
        List<String> canonical = new ArrayList<>();
        for (String type : ExamPointCsvImporter.QUESTION_TYPES) {
            if (types.stream().anyMatch(value -> value != null
                    && (type.equalsIgnoreCase(value.strip())
                    || matchesTypeLabel(type, value.strip())))) {
                canonical.add(type);
            }
        }
        if (canonical.isEmpty()) {
            throw badRequest("题型只支持 单选 / 综合 / 计算");
        }
        // 列表里出现无法识别的值也要拒绝，避免静默丢掉用户选的题型。
        for (String value : types) {
            String trimmed = value == null ? "" : value.strip();
            boolean known = ExamPointCsvImporter.QUESTION_TYPES.stream()
                    .anyMatch(type -> type.equalsIgnoreCase(trimmed) || matchesTypeLabel(type, trimmed));
            if (!known) {
                throw badRequest("题型「" + trimmed + "」无法识别，只支持 单选 / 综合 / 计算");
            }
        }
        return String.join(",", canonical);
    }

    private static boolean matchesTypeLabel(String type, String value) {
        return switch (type) {
            case "SINGLE_CHOICE" -> "单选".equals(value);
            case "COMPREHENSIVE" -> "综合".equals(value);
            case "CALCULATION" -> "计算".equals(value);
            default -> false;
        };
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    public int deleteAll(Long userId, Long knowledgeBaseId) {
        accessService.requireOwnedKb(knowledgeBaseId, userId);
        return repository.deleteAll(userId, knowledgeBaseId);
    }

    /** 出题消费入口：只取重点 / 掌握，按重要度优先且同档随机。 */
    public List<ExamPointRepository.ExamPointRow> listForGeneration(
            Long userId, Long knowledgeBaseId, int limit) {
        accessService.requireOwnedKb(knowledgeBaseId, userId);
        return repository.listForGeneration(userId, knowledgeBaseId, limit);
    }

    /**
     * 章节路径是否对上已入库资料。
     *
     * 分块器会把内容挂到最末级标题下，父级标题（如「3.4 海明码」）自身可能没有独立 chunk，
     * 只存在「3.4 海明码 > 3.4.1 ...」这样的子路径。因此「等于」或「以 chapter + ' > ' 开头」都算命中；
     * 只做精确匹配会把父级考点全部误报成 unmatched。
     */
    private static boolean isChapterKnown(String chapterPath, Set<String> knownChapters) {
        if (knownChapters.contains(chapterPath)) {
            return true;
        }
        String prefix = chapterPath + " > ";
        return knownChapters.stream().anyMatch(path -> path.startsWith(prefix));
    }

    private static ExamPointResponse toResponse(ExamPointRepository.ExamPointRow row) {
        ExamPointImportance importance = ExamPointImportance.parse(row.importance());
        List<String> types = row.questionTypes() == null || row.questionTypes().isBlank()
                ? List.of("SINGLE_CHOICE")
                : new ArrayList<>(List.of(row.questionTypes().split(",")));
        return new ExamPointResponse(
                row.id(), row.chapterPath(), row.pointName(),
                row.importance(),
                importance == null ? row.importance() : importance.label(),
                types);
    }
}
