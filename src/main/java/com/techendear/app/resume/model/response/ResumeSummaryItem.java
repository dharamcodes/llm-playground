package com.techendear.app.resume.model.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.techendear.app.core.fileprocessor.FileFormatType;
import com.techendear.app.resume.constant.AgentStage;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.HiringVerdict;
import com.techendear.app.resume.constant.JobState;
import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResumeSummaryItem(
        String resumeId,
        String fileName,
        FileFormatType format,
        String targetRole,
        JobState state,
        AnalysisStatus status,
        AgentStage currentStage,
        int percentComplete,
        Integer overallScore,
        HiringVerdict verdict,
        String failureCode,
        Instant submittedAt,
        Instant completedAt) {}
