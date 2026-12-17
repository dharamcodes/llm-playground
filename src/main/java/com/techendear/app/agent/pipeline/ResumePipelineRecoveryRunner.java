package com.techendear.app.agent.pipeline;

import com.techendear.app.common.props.PipelineProps;
import com.techendear.app.common.util.LogSanitizerUtils;
import com.techendear.app.resume.constant.JobState;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.repository.ResumeJobRepository;
import java.util.List;
import java.util.concurrent.ExecutorService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Resumes any interrupted PENDING or ANALYSING resume jobs across all file types (PDF, DOCX, TXT)
 * from their last persisted MongoDB checkpoint when the application starts.
 */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class ResumePipelineRecoveryRunner implements ApplicationListener<ApplicationReadyEvent> {

    private final ResumeJobRepository repository;
    private final ResumePipelineOrchestrator orchestrator;
    private final ExecutorService pipelineExecutor;
    private final PipelineProps pipelineProps;

    public ResumePipelineRecoveryRunner(
            ResumeJobRepository repository,
            ResumePipelineOrchestrator orchestrator,
            @Qualifier("resumePipelineExecutor") ExecutorService pipelineExecutor,
            PipelineProps pipelineProps) {
        this.repository = repository;
        this.orchestrator = orchestrator;
        this.pipelineExecutor = pipelineExecutor;
        this.pipelineProps = pipelineProps;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        recoverPendingJobs();
    }

    public int recoverPendingJobs() {
        if (!pipelineProps.isRecoveryOnStartupEnabled()) {
            return 0;
        }
        List<ResumeJobEntity> pendingJobs;
        try {
            pendingJobs =
                    repository.findByStatusInOrderByCreatedAtAsc(JobState.INCOMPLETE_STATUSES);
        } catch (RuntimeException ex) {
            log.warn(
                    "Startup pipeline recovery skipped due to MongoDB error: {}",
                    LogSanitizerUtils.sanitizeForLog(ex.getMessage()));
            return 0;
        }
        if (pendingJobs.isEmpty()) {
            return 0;
        }
        log.info(
                "Resuming {} pending/interrupted resume analysis job(s) on startup",
                pendingJobs.size());
        for (ResumeJobEntity job : pendingJobs) {
            String resumeId = job.getResumeId();
            log.info(
                    "Scheduling startup resume resumeId={} format={} status={}",
                    LogSanitizerUtils.sanitizeForLog(resumeId),
                    job.getFormat(),
                    job.getStatus());
            pipelineExecutor.execute(() -> orchestrator.executePipeline(resumeId));
        }
        return pendingJobs.size();
    }
}
