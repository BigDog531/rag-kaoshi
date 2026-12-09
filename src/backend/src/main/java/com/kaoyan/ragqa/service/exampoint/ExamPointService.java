package com.kaoyan.ragqa.service.exampoint;

import com.kaoyan.ragqa.entity.enums.ExamPointImportance;
import com.kaoyan.ragqa.repository.ExamPointRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.web.dto.ExamPointImportResponse;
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
