package com.kaoyan.ragqa.web.dto;

import java.math.BigDecimal;

/** 新建/修改模型档案；apiKey 留空表示修改时沿用原 Key。 */
public record LlmProfileRequest(
        String name,
        String provider,
        String baseUrl,
        String model,
        String apiKey,
        BigDecimal inputPrice,
        BigDecimal outputPrice) {
}
