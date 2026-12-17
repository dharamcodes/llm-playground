package com.techendear.app.core.rag.model;

import java.util.Map;

public record VectorMatch(String id, double score, String text, Map<String, String> metadata) {

    public VectorMatch {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
