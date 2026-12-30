package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 复习任务列表：进行中在前、已完成在后；带两个计数供闭环总览使用。 */
public record ReviewTaskListResponse(
        int openCount,
        int doneCount,
        List<ReviewTaskResponse> items) {
}
