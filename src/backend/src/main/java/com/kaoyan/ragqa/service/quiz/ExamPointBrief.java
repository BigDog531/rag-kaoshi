package com.kaoyan.ragqa.service.quiz;

import java.util.List;

/**
 * 出题时携带的考点上下文（D45）。
 * 只传最小必要信息：考点名、重要度中文标签、题型枚举集合；不把整条考点记录塞进 Prompt。
 */
public record ExamPointBrief(String pointName, String importanceLabel, List<String> questionTypes) {
}
