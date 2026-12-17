package com.techendear.app.resume.model.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.techendear.app.rag.model.response.RagTelemetry;
import com.techendear.app.resume.constant.AgentStage;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.HiringVerdict;
import com.techendear.app.resume.constant.JobState;
import java.time.Instant;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResumeAnalysisResponse(
        String resumeId,
        String userId,
        String fileName,
        String targetRole,
        JobState state,
        AnalysisStatus status,
        AgentStage currentStage,
        PipelineProgress progress,
        String failureCode,
        Integer overallScore,
        HiringVerdict verdict,
        ExtractedResumeProfile extractedProfile,
        ScoredCriterion atsScore,
        AiSlopAnalysis aiSlop,
        SixSecondScanEvaluation hrSixSecondScan,
        SixSecondScanEvaluation hiringManagerSixSecondScan,
        ScoredCriterion resumeStructure,
        ScoredCriterion textStructure,
        ScoredCriterion impactQuantification,
        ScoredCriterion technicalCredibility,
        ScoredCriterion skillTraceability,
        List<OptimizationArea> optimizationAreas,
        List<AgentStageAudit> stageAudits,
        RagTelemetry ragTelemetry,
        Instant submittedAt,
        Instant completedAt) {

    public ResumeAnalysisResponse {
        optimizationAreas = optimizationAreas == null ? null : List.copyOf(optimizationAreas);
        stageAudits = stageAudits == null ? List.of() : List.copyOf(stageAudits);
    }
}
