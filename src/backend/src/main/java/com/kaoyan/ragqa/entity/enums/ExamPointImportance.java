package com.kaoyan.ragqa.entity.enums;

/**
 * 考点重要度（D45）：了解 / 掌握 / 重点。
 * 出题只主动消费 MASTER 与 KEY；KNOW 只用于展示与人工取舍。
 */
public enum ExamPointImportance {

    KNOW("了解"),
    MASTER("掌握"),
    KEY("重点");

    private final String label;

    ExamPointImportance(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static ExamPointImportance parse(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.strip();
        for (ExamPointImportance importance : values()) {
            if (importance.name().equalsIgnoreCase(normalized)
                    || importance.label.equals(normalized)) {
                return importance;
            }
        }
        return null;
    }
}
