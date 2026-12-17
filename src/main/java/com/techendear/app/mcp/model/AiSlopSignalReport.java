package com.techendear.app.mcp.model;

import java.util.List;

public record AiSlopSignalReport(
        int totalBulletsAnalyzed,
        int buzzwordHitCount,
        List<String> detectedBuzzwords,
        int unquantifiedVagueClaimCount,
        double structuralUniformityRatio,
        int deterministicBaselineSlopPercent) {

    public AiSlopSignalReport {
        detectedBuzzwords = detectedBuzzwords == null ? List.of() : List.copyOf(detectedBuzzwords);
    }
}
