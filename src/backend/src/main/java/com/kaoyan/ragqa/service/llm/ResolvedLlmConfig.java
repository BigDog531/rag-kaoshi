package com.kaoyan.ragqa.service.llm;

import java.math.BigDecimal;

/**
 * 一次调用真正要用的配置 + 档案元数据。
 * LlmConfig 只关心“怎么调”，这里额外带上档案 id/名称/价格，用于流水与费用展示。
 */
public record ResolvedLlmConfig(
        Long profileId,
        String profileName,
        LlmConfig config,
        BigDecimal inputPrice,
        BigDecimal outputPrice) {
}
