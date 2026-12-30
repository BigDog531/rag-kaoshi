package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.learning.LearningService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.LearningOverviewResponse;
import com.kaoyan.ragqa.web.dto.LearningRecordPageResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskGenerateRequest;
import com.kaoyan.ragqa.web.dto.ReviewTaskGenerateResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskListResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskResponse;
import com.kaoyan.ragqa.web.dto.WeakChapterResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 学习闭环接口：统一学习记录、薄弱章节识别、针对性复习任务与闭环总览。
 * 全部走登录态；越权访问他人知识库/任务一律 404。
 */
@RestController
@RequestMapping("/api/learning")
public class LearningController {

    private final LearningService learningService;

    public LearningController(LearningService learningService) {
        this.learningService = learningService;
    }

    /** 闭环总览：统一学习记录计数 → 薄弱章节 → 复习任务 → 反馈与下一步建议。 */
    @GetMapping("/overview")
    public LearningOverviewResponse overview(@CurrentUser AuthUser user,
                                             @RequestParam(required = false) Long knowledgeBaseId) {
        return learningService.overview(user.id(), knowledgeBaseId);
    }

    /** 薄弱点识别（章节粒度）：按 weakScore 降序，给出答错率、未掌握考点与重点考点数。 */
    @GetMapping("/weak-chapters")
    public List<WeakChapterResponse> weakChapters(@CurrentUser AuthUser user,
                                                  @RequestParam(required = false) Long knowledgeBaseId) {
        return learningService.weakChapters(user.id(), knowledgeBaseId);
    }

    /** 统一学习记录：刷题作答 / 外部资料分析 / 知识问答提问的时间线，可按类型筛选与分页。 */
    @GetMapping("/records")
    public LearningRecordPageResponse records(@CurrentUser AuthUser user,
                                              @RequestParam(required = false) Long knowledgeBaseId,
                                              @RequestParam(required = false) String type,
                                              @RequestParam(required = false) Integer limit,
                                              @RequestParam(required = false) Integer offset) {
        return learningService.records(user.id(), knowledgeBaseId, type, limit, offset);
    }

    /** 复习任务列表：进行中在前、已完成在后；带 openCount / doneCount。 */
    @GetMapping("/review-tasks")
    public ReviewTaskListResponse reviewTasks(@CurrentUser AuthUser user,
                                              @RequestParam(required = false) Long knowledgeBaseId,
                                              @RequestParam(required = false) String status,
                                              @RequestParam(required = false) Integer limit) {
        return learningService.reviewTasks(user.id(), knowledgeBaseId, status, limit);
    }

    /** 根据未掌握的薄弱考点生成针对性复习任务（幂等：已有进行中任务的标签不重复生成）。 */
    @PostMapping("/review-tasks/generate")
    public ReviewTaskGenerateResponse generateReviewTasks(
            @CurrentUser AuthUser user, @RequestBody ReviewTaskGenerateRequest request) {
        return learningService.generateTasks(user.id(), request);
    }

    /** 手动完成回看任务（仅 REVIEW 类型；PRACTICE 由答题自动完成）。 */
    @PostMapping("/review-tasks/{taskId}/complete")
    public ReviewTaskResponse completeReviewTask(@CurrentUser AuthUser user,
                                                 @PathVariable Long taskId) {
        return learningService.completeReviewTask(user.id(), taskId);
    }
}
