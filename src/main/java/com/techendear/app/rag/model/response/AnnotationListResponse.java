package com.techendear.app.rag.model.response;

import java.util.List;

public record AnnotationListResponse(
        int page,
        int size,
        long totalElements,
        int totalPages,
        List<AnnotationResponse> annotations) {

    public AnnotationListResponse {
        annotations = annotations == null ? List.of() : List.copyOf(annotations);
    }
}
