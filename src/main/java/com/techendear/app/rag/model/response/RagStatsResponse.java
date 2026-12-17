package com.techendear.app.rag.model.response;

public record RagStatsResponse(
        boolean ragEnabled,
        boolean chromaHealthy,
        long totalAnnotations,
        long topClassCount,
        long poorAntiPatternCount,
        long verifiedCount,
        long autoHarvestedCount,
        long userProfilesCount) {}
