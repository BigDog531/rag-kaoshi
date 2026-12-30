package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 生成结果：created 为本次新建任务数，skipped 为已有进行中任务或题量不足被跳过的数量。 */
public record ReviewTaskGenerateResponse(
        int created,
        int skipped,
        String message,
        List<ReviewTaskResponse> tasks) {
}
