package com.kaoyan.ragqa.web.dto;

import java.math.BigDecimal;
import java.util.List;

/** 用量页顶部汇总。cost 为 null 表示还没有配置模型价格，前端显示「—」。 */
public record UsageSummaryResponse(
        long requests,
        long cachedRequests,
        long inputTokens,
        long outputTokens,
        long estimatedRequests,
        BigDecimal cost,
        List<ModelUsage> byModel) {

    public record ModelUsage(
            String model,
            long requests,
            long inputTokens,
            long outputTokens,
            BigDecimal cost) {
    }
}
