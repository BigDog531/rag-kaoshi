package com.kaoyan.ragqa.web.dto;

import java.util.List;

/**
 * 刷题筛选维度：按科目 → 章节 → 考点标签分组，只返回当前范围里实际有题目的项。
 * 前端筛选下拉直接消费这棵树，不必硬编码章节。
 */
public record QuizFacetsResponse(List<SubjectFacet> subjects) {

    public record SubjectFacet(String name, int count, List<ChapterFacet> chapters) {
    }

    public record ChapterFacet(String name, int count, List<TagFacet> tags) {
    }

    public record TagFacet(String name, int count) {
    }
}
