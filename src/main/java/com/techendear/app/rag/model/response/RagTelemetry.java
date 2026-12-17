package com.techendear.app.rag.model.response;

public record RagTelemetry(
        boolean enabled,
        boolean degraded,
        int topClassMatches,
        int poorAntiPatternMatches,
        int personalHistoryMatches,
        long retrievalLatencyMs) {}
