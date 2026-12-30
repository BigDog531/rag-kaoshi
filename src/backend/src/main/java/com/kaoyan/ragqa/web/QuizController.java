package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.quiz.QuizGenerationService;
import com.kaoyan.ragqa.service.quiz.QuizService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.QuizAnswerRequest;
import com.kaoyan.ragqa.web.dto.QuizAnswerResponse;
import com.kaoyan.ragqa.web.dto.QuizFacetsResponse;
import com.kaoyan.ragqa.web.dto.QuizGenerateRequest;
import com.kaoyan.ragqa.web.dto.QuizGenerationJobResponse;
import com.kaoyan.ragqa.web.dto.QuizHistoryResponse;
import com.kaoyan.ragqa.web.dto.QuizOverviewResponse;
import com.kaoyan.ragqa.web.dto.QuizPracticeResponse;
import com.kaoyan.ragqa.web.dto.QuizWeakPointResponse;
import com.kaoyan.ragqa.web.dto.QuizWrongQuestionPageResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 学习闭环接口：出题任务、练习列表、作答判分、概览与薄弱点。 */
@RestController
@RequestMapping("/api/quiz")
public class QuizController {

    private final QuizGenerationService generationService;
    private final QuizService quizService;

    public QuizController(QuizGenerationService generationService, QuizService quizService) {
        this.generationService = generationService;
        this.quizService = quizService;
    }

    @PostMapping("/generate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public QuizGenerationJobResponse generate(@CurrentUser AuthUser user,
                                              @RequestBody QuizGenerateRequest request) {
        return generationService.start(user.id(), request);
    }

    @GetMapping("/generate/{jobId}")
    public QuizGenerationJobResponse job(@CurrentUser AuthUser user, @PathVariable Long jobId) {
        return generationService.getJob(user.id(), jobId);
    }

    /** 刷新页面后恢复轮询：有运行中任务返回 200，没有返回 204。 */
    @GetMapping("/generate/running")
    public ResponseEntity<QuizGenerationJobResponse> running(@CurrentUser AuthUser user) {
        QuizGenerationJobResponse job = generationService.findRunningJob(user.id()).orElse(null);
        return job == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(job);
    }

    @GetMapping("/overview")
    public QuizOverviewResponse overview(@CurrentUser AuthUser user,
                                         @RequestParam(required = false) Long knowledgeBaseId) {
        return quizService.overview(user.id(), knowledgeBaseId);
    }

    @GetMapping("/practice")
    public QuizPracticeResponse practice(@CurrentUser AuthUser user,
                                         @RequestParam(required = false) Long knowledgeBaseId,
                                         @RequestParam(required = false) Integer limit,
                                         @RequestParam(required = false) List<Long> exclude,
                                         @RequestParam(required = false) String subject,
                                         @RequestParam(required = false) String chapter,
                                         @RequestParam(required = false) String tag,
                                         @RequestParam(required = false) String mode) {
        return quizService.practice(
                user.id(), knowledgeBaseId, limit, exclude, subject, chapter, tag, mode);
    }

    /** 刷题筛选树：科目 / 章节 / 考点标签。 */
    @GetMapping("/facets")
    public QuizFacetsResponse facets(@CurrentUser AuthUser user,
                                     @RequestParam(required = false) Long knowledgeBaseId) {
        return quizService.facets(user.id(), knowledgeBaseId);
    }

    /** 我的错题：最近一次作答为错的题，带正确答案与解析；分页按最近答错时间倒序。 */
    @GetMapping("/wrong-questions")
    public QuizWrongQuestionPageResponse wrongQuestions(
            @CurrentUser AuthUser user,
            @RequestParam(required = false) Long knowledgeBaseId,
            @RequestParam(required = false) String subject,
            @RequestParam(required = false) String chapter,
            @RequestParam(required = false) String tag,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset) {
        return quizService.wrongQuestions(
                user.id(), knowledgeBaseId, subject, chapter, tag, limit, offset);
    }

    /** 作答历史：每次作答流水 + 正确率 / 平均用时 + 分页。 */
    @GetMapping("/history")
    public QuizHistoryResponse history(@CurrentUser AuthUser user,
                                       @RequestParam(required = false) Long knowledgeBaseId,
                                       @RequestParam(required = false) String subject,
                                       @RequestParam(required = false) String chapter,
                                       @RequestParam(required = false) String tag,
                                       @RequestParam(required = false) Integer page,
                                       @RequestParam(required = false) Integer size) {
        return quizService.history(
                user.id(), knowledgeBaseId, subject, chapter, tag, page, size);
    }

    @PostMapping("/questions/{questionId}/answer")
    public QuizAnswerResponse answer(@CurrentUser AuthUser user,
                                     @PathVariable Long questionId,
                                     @RequestBody QuizAnswerRequest request) {
        return quizService.answer(user.id(), questionId, request);
    }

    /** 删除单题（含其作答流水）；题目不存在或越权一律 404。 */
    @DeleteMapping("/questions/{questionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteQuestion(@CurrentUser AuthUser user, @PathVariable Long questionId) {
        quizService.deleteQuestion(user.id(), questionId);
    }

    @GetMapping("/weak-points")
    public List<QuizWeakPointResponse> weakPoints(@CurrentUser AuthUser user,
                                                  @RequestParam(required = false) Long knowledgeBaseId) {
        return quizService.weakPoints(user.id(), knowledgeBaseId);
    }
}
