package com.techendear.app.application.service.mapper;

import com.techendear.app.common.config.DefaultMapperConfig;
import com.techendear.app.common.mapper.BaseMapper;
import com.techendear.app.common.mapper.MapperType;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.JobState;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.model.response.PipelineProgress;
import com.techendear.app.resume.model.response.ResumeAnalysisResponse;
import com.techendear.app.resume.model.response.ResumeSummaryItem;
import com.techendear.app.resume.model.response.ResumeUploadResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = DefaultMapperConfig.class)
public interface ResumeServiceMapper extends BaseMapper {

    default ResumeUploadResponse toUploadResponse(ResumeJobEntity entity, boolean idempotentReuse) {
        return toUploadResponse(
                entity, JobState.resolve(entity.getState(), entity.getStatus()), idempotentReuse);
    }

    @Mapping(target = "state", source = "resolvedState")
    @Mapping(target = "submittedAt", source = "entity.createdAt")
    @Mapping(target = "idempotentReuse", source = "idempotentReuse")
    ResumeUploadResponse toUploadResponse(
            ResumeJobEntity entity, JobState resolvedState, boolean idempotentReuse);

    default ResumeAnalysisResponse toAnalysisResponse(ResumeJobEntity entity) {
        JobState resolvedState = JobState.resolve(entity.getState(), entity.getStatus());
        PipelineProgress progress =
                PipelineProgress.from(entity.getStatus(), entity.getCurrentStage());
        if (entity.getStatus() == AnalysisStatus.COMPLETED) {
            return toCompletedAnalysisResponse(entity, resolvedState, progress);
        }
        return toInProgressAnalysisResponse(entity, resolvedState, progress);
    }

    @Mapping(target = "state", source = "resolvedState")
    @Mapping(target = "submittedAt", source = "entity.createdAt")
    @Mapping(target = "progress", source = "progress")
    ResumeAnalysisResponse toCompletedAnalysisResponse(
            ResumeJobEntity entity, JobState resolvedState, PipelineProgress progress);

    @Mapping(target = "state", source = "resolvedState")
    @Mapping(target = "submittedAt", source = "entity.createdAt")
    @Mapping(target = "progress", source = "progress")
    @Mapping(target = "overallScore", ignore = true)
    @Mapping(target = "verdict", ignore = true)
    @Mapping(target = "extractedProfile", ignore = true)
    @Mapping(target = "atsScore", ignore = true)
    @Mapping(target = "aiSlop", ignore = true)
    @Mapping(target = "hrSixSecondScan", ignore = true)
    @Mapping(target = "hiringManagerSixSecondScan", ignore = true)
    @Mapping(target = "resumeStructure", ignore = true)
    @Mapping(target = "textStructure", ignore = true)
    @Mapping(target = "impactQuantification", ignore = true)
    @Mapping(target = "technicalCredibility", ignore = true)
    @Mapping(target = "skillTraceability", ignore = true)
    @Mapping(target = "optimizationAreas", ignore = true)
    @Mapping(target = "ragTelemetry", ignore = true)
    ResumeAnalysisResponse toInProgressAnalysisResponse(
            ResumeJobEntity entity, JobState resolvedState, PipelineProgress progress);

    default ResumeSummaryItem toSummaryItem(ResumeJobEntity entity) {
        JobState resolvedState = JobState.resolve(entity.getState(), entity.getStatus());
        PipelineProgress progress =
                PipelineProgress.from(entity.getStatus(), entity.getCurrentStage());
        Integer score =
                entity.getStatus() == AnalysisStatus.COMPLETED ? entity.getOverallScore() : null;
        return toSummaryItem(entity, resolvedState, progress.percentComplete(), score);
    }

    @Mapping(target = "state", source = "resolvedState")
    @Mapping(target = "percentComplete", source = "percentComplete")
    @Mapping(target = "overallScore", source = "score")
    @Mapping(target = "submittedAt", source = "entity.createdAt")
    ResumeSummaryItem toSummaryItem(
            ResumeJobEntity entity, JobState resolvedState, int percentComplete, Integer score);

    @Override
    default MapperType mapperType() {
        return MapperType.RESUME_WORKFLOW;
    }
}
