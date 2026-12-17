package com.techendear.app.resume.model.response;

import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.JobState;
import java.time.Instant;

public record ResumeUploadResponse(
        String resumeId,
        String userId,
        String fileName,
        JobState state,
        AnalysisStatus status,
        Instant submittedAt,
        boolean idempotentReuse) {}
