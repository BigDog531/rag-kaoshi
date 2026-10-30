package com.kaoyan.ragqa.service.llm;

/**
 * 调大模型的统一入口：F7 的问答链路只依赖这个接口，
 * 不感知底层是哪家厂商（DeepSeek / 智谱 / 通义 / Kimi 都走 OpenAI 兼容协议）。
 */
public interface ChatModel {

    /**
     * 一次性拿到完整回答。
     */
    ChatResult chat(ChatRequest request);

    /**
     * 流式回答：每收到一段增量文本就回调 onDelta，方法返回时给出聚合后的完整结果。
     * 回调在调用线程上同步执行，调用方负责把增量写到 SSE / 前端。
     */
    ChatResult chatStream(ChatRequest request, java.util.function.Consumer<String> onDelta);

    /**
     * 当前实现是否支持流式；目前 OpenAI 兼容实现恒为 true。
     */
    boolean supportsStreaming();

    /**
     * 当前配置使用的模型名，便于日志与验收核对（改配置后这个值应随之变化）。
     */
    String model();
}
