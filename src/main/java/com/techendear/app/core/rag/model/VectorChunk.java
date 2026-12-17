package com.techendear.app.core.rag.model;

import java.util.Map;

public record VectorChunk(String id, String text, Map<String, String> metadata) {

    public VectorChunk {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
