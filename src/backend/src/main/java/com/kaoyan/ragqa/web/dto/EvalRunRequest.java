package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 发起一次同题对照：一个数据集 × 多个模型档案。 */
public record EvalRunRequest(Long datasetId, List<Long> profileIds) {
}
