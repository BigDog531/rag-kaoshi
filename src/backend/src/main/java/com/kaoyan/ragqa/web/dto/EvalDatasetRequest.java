package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 新建评测集：题目由前端解析成结构化数组，后端只做校验。 */
public record EvalDatasetRequest(
        String name,
        Long knowledgeBaseId,
        List<EvalCaseRequest> cases) {
}
