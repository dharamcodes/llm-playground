package com.techendear.app.application.service.impl;

import com.techendear.app.agent.pipeline.ResumePipelineOrchestrator;
import com.techendear.app.application.service.ResumeWorkflowService;
import com.techendear.app.application.service.mapper.ResumeServiceMapper;
import com.techendear.app.common.props.PipelineProps;
import com.techendear.app.common.util.LogSanitizerUtils;
import com.techendear.app.core.fileprocessor.FileProcessorRegistry;
import com.techendear.app.core.fileprocessor.model.ExtractedDocument;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.JobState;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.model.request.ResumeUploadRequest;
import com.techendear.app.resume.model.response.ResumeAnalysisResponse;
import com.techendear.app.resume.model.response.ResumeListResponse;
import com.techendear.app.resume.model.response.ResumeSummaryItem;
import com.techendear.app.resume.model.response.ResumeUploadResponse;
import com.techendear.app.resume.repository.ResumeJobRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Slf4j
@Service
public class ResumeWorkflowServiceImpl implements ResumeWorkflowService {

    private static final Pattern USER_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._@-]{1,64}$");
    private static final Pattern RESUME_ID_PATTERN = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
    static final int MAX_TARGET_ROLE_LENGTH = 120;
    static final int MAX_JOB_DESCRIPTION_LENGTH = 15000;
    static final int MAX_PAGE_SIZE = 100;

    private final FileProcessorRegistry fileProcessorRegistry;
    private final ResumeJobRepository repository;
    private final ResumeServiceMapper mapper;
    private final ResumePipelineOrchestrator orchestrator;
    private final ExecutorService pipelineExecutor;
    private final PipelineProps pipelineProps;
    private final Semaphore concurrencyLimiter;

    public ResumeWorkflowServiceImpl(
            FileProcessorRegistry fileProcessorRegistry,
            ResumeJobRepository repository,
            ResumeServiceMapper mapper,
            ResumePipelineOrchestrator orchestrator,
            @Qualifier("resumePipelineExecutor") ExecutorService pipelineExecutor,
            PipelineProps pipelineProps) {
        this.fileProcessorRegistry = fileProcessorRegistry;
        this.repository = repository;
        this.mapper = mapper;
        this.orchestrator = orchestrator;
        this.pipelineExecutor = pipelineExecutor;
        this.pipelineProps = pipelineProps;
        this.concurrencyLimiter = new Semaphore(Math.max(1, pipelineProps.getMaxConcurrentJobs()));
    }

    @Override
    public ResumeUploadResponse uploadResume(ResumeUploadRequest request, MultipartFile file) {
        String userId = requireUserId(request.userId());
        String targetRole =
                boundedOptional("targetRole", request.targetRole(), MAX_TARGET_ROLE_LENGTH);
        String jobDescription =
                boundedOptional(
                        "jobDescription", request.jobDescription(), MAX_JOB_DESCRIPTION_LENGTH);

        ExtractedDocument document = fileProcessorRegistry.validateAndExtract(file);

        Optional<ResumeJobEntity> reusable =
                findReusableJob(userId, document.contentSha256(), targetRole);
        if (reusable.isPresent()) {
            log.info(
                    "Idempotent resume reuse resumeId={}",
                    LogSanitizerUtils.sanitizeForLog(reusable.get().getResumeId()));
            return mapper.toUploadResponse(reusable.get(), true);
        }

        ResumeJobEntity saved =
                repository.save(newJob(userId, targetRole, jobDescription, document));
        submitPipeline(saved.getResumeId());
        return mapper.toUploadResponse(saved, false);
    }

    @Override
    public ResumeAnalysisResponse getAnalysis(String userId, String resumeId) {
        String owner = requireUserId(userId);
        String normalizedResumeId = resumeId == null ? "" : resumeId.trim();
        if (!RESUME_ID_PATTERN.matcher(normalizedResumeId).matches()) {
            throw new AppException(
                    ErrorType.VALIDATION_ERROR,
                    "invalid resumeId format: "
                            + LogSanitizerUtils.sanitizeForLog(normalizedResumeId));
        }
        ResumeJobEntity job =
                repository
                        .findByResumeId(normalizedResumeId)
                        .orElseThrow(() -> new AppException(ErrorType.RESUME_JOB_NOT_FOUND));
        if (!owner.equals(job.getUserId())) {
            throw new AppException(ErrorType.ACCESS_DENIED);
        }
        return mapper.toAnalysisResponse(job);
    }

    @Override
    public ResumeListResponse listResumes(String userId, int page, int size) {
        String owner = requireUserId(userId);
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new AppException(
                    ErrorType.VALIDATION_ERROR,
                    "invalid pagination bounds (page >= 0, 1 <= size <= " + MAX_PAGE_SIZE + ")");
        }
        Page<ResumeJobEntity> result =
                repository.findByUserIdOrderByCreatedAtDesc(owner, PageRequest.of(page, size));
        List<ResumeSummaryItem> items =
                result.getContent().stream().map(mapper::toSummaryItem).toList();
        return new ResumeListResponse(
                owner,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages(),
                items);
    }

    private Optional<ResumeJobEntity> findReusableJob(
            String userId, String sha256, String targetRole) {
        if (!pipelineProps.isIdempotentReuseEnabled()) {
            return Optional.empty();
        }
        return repository
                .findFirstByUserIdAndContentSha256OrderByCreatedAtDesc(userId, sha256)
                .filter(job -> job.getStatus() != AnalysisStatus.FAILED)
                .filter(job -> Objects.equals(job.getTargetRole(), targetRole));
    }

    private void submitPipeline(String resumeId) {
        pipelineExecutor.execute(() -> {
            concurrencyLimiter.acquireUninterruptibly();
            try {
                orchestrator.executePipeline(resumeId);
            } finally {
                concurrencyLimiter.release();
            }
        });
    }

    private static ResumeJobEntity newJob(
            String userId, String targetRole, String jobDescription, ExtractedDocument document) {
        ResumeJobEntity job = new ResumeJobEntity();
        job.setUserId(userId);
        job.setTargetRole(targetRole);
        job.setJobDescription(jobDescription);
        job.setFileName(document.sanitizedFileName());
        job.setFormat(document.format());
        job.setSizeBytes(document.sizeBytes());
        job.setPageCount(document.pageCount());
        job.setContentSha256(document.contentSha256());
        job.setNormalizedText(document.normalizedText());
        job.setState(JobState.PENDING);
        job.setStatus(AnalysisStatus.UPLOADED);
        return job;
    }

    private static String requireUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new AppException(ErrorType.MISSING_USER_HEADER);
        }
        String trimmed = userId.trim();
        if (!USER_ID_PATTERN.matcher(trimmed).matches()) {
            throw new AppException(
                    ErrorType.VALIDATION_ERROR,
                    "invalid X-User-Id format (allowed: A-Z a-z 0-9 . _ @ -, len 1-64): "
                            + LogSanitizerUtils.sanitizeForLog(trimmed));
        }
        return trimmed;
    }

    private static String boundedOptional(String fieldName, String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new AppException(
                    ErrorType.VALIDATION_ERROR,
                    fieldName + " length " + trimmed.length() + " exceeds max " + maxLength);
        }
        return trimmed;
    }
}
