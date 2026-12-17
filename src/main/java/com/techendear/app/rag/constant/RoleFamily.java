package com.techendear.app.rag.constant;

import java.util.Locale;

public enum RoleFamily {
    BACKEND,
    STAFF_ENGINEER,
    FRONTEND,
    DATA_ML,
    DEVOPS_SRE,
    GENERAL;

    public static RoleFamily inferFromTargetRole(String targetRole) {
        if (targetRole == null || targetRole.isBlank()) {
            return GENERAL;
        }
        String lower = targetRole.toLowerCase(Locale.ROOT);
        if (lower.contains("staff") || lower.contains("principal") || lower.contains("architect")) {
            return STAFF_ENGINEER;
        }
        if (lower.contains("backend")
                || lower.contains("java")
                || lower.contains("platform")
                || lower.contains("distributed")) {
            return BACKEND;
        }
        if (lower.contains("frontend") || lower.contains("react") || lower.contains("ui")) {
            return FRONTEND;
        }
        if (lower.contains("data") || lower.contains("ml") || lower.contains("ai ")) {
            return DATA_ML;
        }
        if (lower.contains("devops")
                || lower.contains("sre")
                || lower.contains("cloud")
                || lower.contains("infra")) {
            return DEVOPS_SRE;
        }
        return GENERAL;
    }
}
