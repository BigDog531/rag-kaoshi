package com.kaoyan.ragqa.service.analysis;

/** 分析结果校验失败：message 直接用于修复重试，因此必须写成模型能照着改的一句话。 */
public class AnalysisParseException extends RuntimeException {

    public AnalysisParseException(String message) {
        super(message);
    }
}
