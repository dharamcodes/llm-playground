package com.techendear.app.mcp.model;

import java.util.List;

public record DocumentStructureReport(
        int wordCount,
        int lineCount,
        int bulletCount,
        int quantifiedBulletCount,
        double quantificationRatioPercent,
        double averageBulletWords,
        boolean hasContactEmail,
        boolean hasPhoneOrLink,
        List<String> detectedSections,
        List<String> missingCoreSections,
        boolean atsMultiColumnOrTableRisk) {

    public DocumentStructureReport {
        detectedSections = detectedSections == null ? List.of() : List.copyOf(detectedSections);
        missingCoreSections =
                missingCoreSections == null ? List.of() : List.copyOf(missingCoreSections);
    }
}
