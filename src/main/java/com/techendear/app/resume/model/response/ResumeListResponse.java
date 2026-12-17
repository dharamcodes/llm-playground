package com.techendear.app.resume.model.response;

import java.util.List;

public record ResumeListResponse(
        String userId,
        int page,
        int size,
        long totalElements,
        int totalPages,
        List<ResumeSummaryItem> resumes) {

    public ResumeListResponse {
        resumes = resumes == null ? List.of() : List.copyOf(resumes);
    }
}
