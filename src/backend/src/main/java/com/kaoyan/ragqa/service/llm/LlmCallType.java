package com.kaoyan.ragqa.service.llm;

/** 记账流水的调用类型，写入 llm_usage.call_type。 */
public enum LlmCallType {
    CHAT_SYNC,
    CHAT_STREAM,
    DEBUG,
    EVAL,
    /** 评测结果的 LLM 自动评分（裁判调用），单独记账便于区分“跑题”和“阅卷”的花费。 */
    EVAL_JUDGE,
    /** 练习模块按资料出题；单独记账，便于把“学习闭环”的成本和问答成本分开看。 */
    QUIZ_GENERATE,
    /** F13 外部问答分析：核对他人回答与资料是否一致；单独记账便于看“核对”成本。 */
    ANALYSIS,
    /** 首轮问答后自动生成会话标题（D112）：几十个 token 的小调用，单独记账便于识别这类隐性成本。 */
    SESSION_TITLE
}
