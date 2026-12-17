package com.techendear.app.rag.model.response;

public record RagReindexResponse(
        int globalAnnotationsIndexed, int userMemoriesIndexed, boolean chromaHealthy) {}
