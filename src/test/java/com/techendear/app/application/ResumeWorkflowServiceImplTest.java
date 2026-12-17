package com.techendear.app.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.techendear.app.agent.pipeline.ResumePipelineOrchestrator;
import com.techendear.app.application.service.impl.ResumeWorkflowServiceImpl;
import com.techendear.app.application.service.mapper.ResumeServiceMapper;
import com.techendear.app.common.props.PipelineProps;
import com.techendear.app.core.fileprocessor.FileFormatType;
import com.techendear.app.core.fileprocessor.FileProcessorRegistry;
import com.techendear.app.core.fileprocessor.model.ExtractedDocument;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.model.request.ResumeUploadRequest;
import com.techendear.app.resume.model.response.ResumeAnalysisResponse;
import com.techendear.app.resume.model.response.ResumeUploadResponse;
import com.techendear.app.resume.repository.ResumeJobRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.mock.web.MockMultipartFile;

class ResumeWorkflowServiceImplTest {

    private FileProcessorRegistry fileProcessorRegistry;
    private ResumeJobRepository repository;
    private ResumePipelineOrchestrator orchestrator;
    private ExecutorService directExecutor;
    private PipelineProps pipelineProps;
    private ResumeWorkflowServiceImpl service;

    @BeforeEach
    void setUp() {
        fileProcessorRegistry = mock(FileProcessorRegistry.class);
        repository = mock(ResumeJobRepository.class);
        orchestrator = mock(ResumePipelineOrchestrator.class);
        directExecutor = mock(ExecutorService.class);
        pipelineProps = new PipelineProps();
        ResumeServiceMapper mapper = Mappers.getMapper(ResumeServiceMapper.class);

        when(fileProcessorRegistry.validateAndExtract(any()))
                .thenReturn(
                        new ExtractedDocument(
                                "resume.pdf",
                                FileFormatType.PDF,
                                1024L,
                                1,
                                "sha256abc",
                                "resume text"));

        service =
                new ResumeWorkflowServiceImpl(
                        fileProcessorRegistry,
                        repository,
                        mapper,
                        orchestrator,
                        directExecutor,
                        pipelineProps);
    }

    @Test
    void uploadsNewResumeAndSubmitsPipeline() {
        when(repository.findFirstByUserIdAndContentSha256OrderByCreatedAtDesc(
                        "user-1", "sha256abc"))
                .thenReturn(Optional.empty());
        when(repository.save(any(ResumeJobEntity.class)))
                .thenAnswer(inv -> {
                    ResumeJobEntity entity = inv.getArgument(0);
                    entity.setResumeId("RES-00000001");
                    entity.setCreatedAt(Instant.parse("2026-12-16T10:00:00Z"));
                    return entity;
                });
        org.mockito.Mockito.doAnswer(
                        inv -> {
                            inv.getArgument(0, Runnable.class).run();
                            return null;
                        })
                .when(directExecutor)
                .execute(any(Runnable.class));

        MockMultipartFile file =
                new MockMultipartFile("file", "resume.pdf", "application/pdf", new byte[] {1});
        ResumeUploadResponse response =
                service.uploadResume(
                        new ResumeUploadRequest("user-1", "Backend Engineer", "Java"), file);

        assertThat(response.resumeId()).isEqualTo("RES-00000001");
        assertThat(response.idempotentReuse()).isFalse();
        verify(orchestrator).executePipeline("RES-00000001");
    }

    @Test
    void reusesExistingNonFailedJobWithMatchingShaAndRole() {
        ResumeJobEntity existing = new ResumeJobEntity();
        existing.setResumeId("RES-EXISTING");
        existing.setUserId("user-1");
        existing.setFileName("resume.pdf");
        existing.setTargetRole("Backend Engineer");
        existing.setStatus(AnalysisStatus.COMPLETED);
        existing.setCreatedAt(Instant.now());

        when(repository.findFirstByUserIdAndContentSha256OrderByCreatedAtDesc(
                        "user-1", "sha256abc"))
                .thenReturn(Optional.of(existing));

        MockMultipartFile file =
                new MockMultipartFile("file", "resume.pdf", "application/pdf", new byte[] {1});
        ResumeUploadResponse response =
                service.uploadResume(
                        new ResumeUploadRequest("user-1", "Backend Engineer", null), file);

        assertThat(response.resumeId()).isEqualTo("RES-EXISTING");
        assertThat(response.idempotentReuse()).isTrue();
        verify(repository, never()).save(any());

        // When reuse disabled, creates a new job
        pipelineProps.setIdempotentReuseEnabled(false);
        when(repository.save(any(ResumeJobEntity.class))).thenReturn(existing);
        ResumeUploadResponse fresh =
                service.uploadResume(
                        new ResumeUploadRequest("user-1", "Backend Engineer", null), file);
        assertThat(fresh.idempotentReuse()).isFalse();
    }

    @Test
    void validatesUserHeaderRoleJdBoundsAndOwnerIsolation() {
        MockMultipartFile file =
                new MockMultipartFile("file", "resume.pdf", "application/pdf", new byte[] {1});

        assertThatThrownBy(
                        () -> service.uploadResume(new ResumeUploadRequest("  ", null, null), file))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.MISSING_USER_HEADER);

        assertThatThrownBy(() ->
                        service.uploadResume(
                                new ResumeUploadRequest("bad user!", null, null), file))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.VALIDATION_ERROR);

        assertThatThrownBy(() ->
                        service.uploadResume(
                                new ResumeUploadRequest("user-1", "x".repeat(121), null), file))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.VALIDATION_ERROR);

        assertThatThrownBy(() ->
                        service.uploadResume(
                                new ResumeUploadRequest("user-1", "Dev", "x".repeat(15001)), file))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.VALIDATION_ERROR);

        assertThatThrownBy(() -> service.getAnalysis("user-1", "bad id!"))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.VALIDATION_ERROR);

        when(repository.findByResumeId("RES-404")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getAnalysis("user-1", "RES-404"))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.RESUME_JOB_NOT_FOUND);

        ResumeJobEntity ownedByOther = new ResumeJobEntity();
        ownedByOther.setResumeId("RES-002");
        ownedByOther.setUserId("user-2");
        ownedByOther.setStatus(AnalysisStatus.COMPLETED);
        when(repository.findByResumeId("RES-002")).thenReturn(Optional.of(ownedByOther));

        assertThatThrownBy(() -> service.getAnalysis("user-1", "RES-002"))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.ACCESS_DENIED);

        ResumeAnalysisResponse ok = service.getAnalysis("user-2", "RES-002");
        assertThat(ok.resumeId()).isEqualTo("RES-002");
        assertThat(ok.progress().percentComplete()).isEqualTo(100);

        // In-progress job omits partial/null analysis fields and exposes step-by-step progress
        ownedByOther.setStatus(AnalysisStatus.ANALYZING_HR);
        ownedByOther.setCurrentStage(
                com.techendear.app.resume.constant.AgentStage.AGENT_2_HR_SCREENING);
        ownedByOther.setOverallScore(80);
        ResumeAnalysisResponse inProgress = service.getAnalysis("user-2", "RES-002");
        assertThat(inProgress.overallScore()).isNull();
        assertThat(inProgress.optimizationAreas()).isNull();
        assertThat(inProgress.progress().currentStep()).isEqualTo(2);
        assertThat(inProgress.progress().steps()).hasSize(4);

        // Cover every PipelineProgress state transition
        for (AnalysisStatus status : AnalysisStatus.values()) {
            var p =
                    com.techendear.app.resume.model.response.PipelineProgress.from(
                            status,
                            com.techendear.app.resume.constant.AgentStage
                                    .AGENT_3_HIRING_MANAGER_TECHNICAL);
            assertThat(p.totalSteps()).isEqualTo(4);
            assertThat(p.message()).isNotBlank();
        }
        assertThat(
                        com.techendear.app.resume.model.response.PipelineProgress.from(
                                        AnalysisStatus.FAILED, null)
                                .currentStep())
                .isEqualTo(1);
        assertThat(
                        com.techendear.app.resume.model.response.PipelineProgress.from(
                                        AnalysisStatus.FAILED,
                                        com.techendear.app.resume.constant.AgentStage
                                                .AGENT_1_DEVELOPER_SUBMISSION)
                                .currentStep())
                .isEqualTo(1);
        assertThat(
                        com.techendear.app.resume.model.response.PipelineProgress.from(
                                        AnalysisStatus.FAILED,
                                        com.techendear.app.resume.constant.AgentStage
                                                .AGENT_2_HR_SCREENING)
                                .currentStep())
                .isEqualTo(2);
        assertThat(
                        com.techendear.app.resume.model.response.PipelineProgress.from(
                                        AnalysisStatus.FAILED,
                                        com.techendear.app.resume.constant.AgentStage
                                                .STAGE_3_RESULT_SYNTHESIS)
                                .currentStep())
                .isEqualTo(4);

        // List resumes pagination & bounds
        ownedByOther.setStatus(AnalysisStatus.COMPLETED);
        ownedByOther.setState(com.techendear.app.resume.constant.JobState.SUCCESS);
        ownedByOther.setOverallScore(88);
        when(repository.findByUserIdOrderByCreatedAtDesc(
                        org.mockito.ArgumentMatchers.eq("user-2"),
                        org.mockito.ArgumentMatchers.any(
                                org.springframework.data.domain.Pageable.class)))
                .thenReturn(
                        new org.springframework.data.domain.PageImpl<>(
                                java.util.List.of(ownedByOther)));

        var listed = service.listResumes("user-2", 0, 20);
        assertThat(listed.userId()).isEqualTo("user-2");
        assertThat(listed.totalElements()).isEqualTo(1);
        assertThat(listed.resumes().getFirst().state())
                .isEqualTo(com.techendear.app.resume.constant.JobState.SUCCESS);
        assertThat(listed.resumes().getFirst().overallScore()).isEqualTo(88);

        assertThatThrownBy(() -> service.listResumes("user-2", -1, 20))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.listResumes("user-2", 0, 0))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.listResumes("user-2", 0, 101))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.VALIDATION_ERROR);
    }
}
