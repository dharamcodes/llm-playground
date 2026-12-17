package com.techendear.app.agent.pipeline;

import com.techendear.app.agent.extractor.DeveloperSubmissionAgent;
import com.techendear.app.agent.hiringmanager.HiringManagerTechnicalAgent;
import com.techendear.app.agent.hr.HrScreeningAgent;
import com.techendear.app.agent.model.AgentOutcome;
import com.techendear.app.agent.model.HiringManagerAgentOutput;
import com.techendear.app.agent.model.HrAgentOutput;
import com.techendear.app.agent.synthesizer.ResultOptimizationSynthesizer;
import com.techendear.app.agent.synthesizer.ResultOptimizationSynthesizer.SynthesisResult;
import com.techendear.app.common.util.LogSanitizerUtils;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.mcp.client.McpCoordinatorGateway;
import com.techendear.app.mcp.model.AiSlopSignalReport;
import com.techendear.app.mcp.model.DocumentStructureReport;
import com.techendear.app.mcp.model.StageCheckpointResult;
import com.techendear.app.rag.harvester.ExemplarHarvester;
import com.techendear.app.rag.retriever.ResumeRagRetriever;
import com.techendear.app.rag.retriever.ResumeRagRetriever.RagRetrievalResult;
import com.techendear.app.resume.constant.AgentStage;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.JobState;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.model.response.AgentStageAudit;
import com.techendear.app.resume.model.response.ExtractedResumeProfile;
import com.techendear.app.resume.repository.ResumeJobRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Runs the three agents strictly one after another (Extract -> Analyze -> Result), asking the MCP
 * coordinator to authorize every stage transition and persisting a checkpoint after each stage.
 * Already-completed stages are skipped automatically when resuming an interrupted job after
 * restart.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ResumePipelineOrchestrator {

    static final String SYNTHESIZER_NAME = "Stage 3 - Result & Optimization Synthesizer";
    private static final String NO_STAGE = "NONE";

    private final ResumeJobRepository repository;
    private final McpCoordinatorGateway mcpGateway;
    private final DeveloperSubmissionAgent developerAgent;
    private final HrScreeningAgent hrAgent;
    private final HiringManagerTechnicalAgent hiringManagerAgent;
    private final ResultOptimizationSynthesizer synthesizer;
    private final ResumeRagRetriever ragRetriever;
    private final ExemplarHarvester exemplarHarvester;
    private final Clock clock;

    private final Set<String> inFlightJobs = ConcurrentHashMap.newKeySet();

    public void executePipeline(String resumeId) {
        if (!inFlightJobs.add(resumeId)) {
            log.info(
                    "Pipeline already in flight; skipping duplicate trigger resumeId={}",
                    LogSanitizerUtils.sanitizeForLog(resumeId));
            return;
        }
        try {
            Optional<ResumeJobEntity> maybeJob = repository.findByResumeId(resumeId);
            if (maybeJob.isEmpty()) {
                log.warn(
                        "Pipeline skipped; job not found resumeId={}",
                        LogSanitizerUtils.sanitizeForLog(resumeId));
                return;
            }
            ResumeJobEntity job = maybeJob.get();
            if (job.getStatus() == AnalysisStatus.COMPLETED
                    || job.getStatus() == AnalysisStatus.FAILED) {
                return;
            }
            try {
                runStages(job);
            } catch (Exception ex) {
                markFailed(job, ex);
            }
        } finally {
            inFlightJobs.remove(resumeId);
        }
    }

    private void runStages(ResumeJobEntity job) {
        String text = job.getNormalizedText();

        // Stage 1 - Extract (Agent 1, local Ollama) — skipped if already checkpointed
        DocumentStructureReport structure = job.getDocumentStructure();
        ExtractedResumeProfile extractedProfile = job.getExtractedProfile();
        if (structure == null || extractedProfile == null) {
            StageCheckpointResult cp1 =
                    transition(
                            job,
                            NO_STAGE,
                            AgentStage.AGENT_1_DEVELOPER_SUBMISSION,
                            AnalysisStatus.EXTRACTING);
            Instant start1 = clock.instant();
            structure = mcpGateway.parseDocumentStructure(text);
            AgentOutcome<ExtractedResumeProfile> profileOutcome =
                    developerAgent.extract(
                            text, job.getTargetRole(), mcpGateway.toTelemetryJson(structure));
            extractedProfile = profileOutcome.output();
            job.setDocumentStructure(structure);
            job.setExtractedProfile(extractedProfile);
            audit(
                    job,
                    AgentStage.AGENT_1_DEVELOPER_SUBMISSION,
                    "Agent 1 - Developer Resume Submission",
                    profileOutcome,
                    start1,
                    cp1);
            repository.save(job);
        } else {
            log.info(
                    "Resuming job past completed Stage 1 resumeId={}",
                    LogSanitizerUtils.sanitizeForLog(job.getResumeId()));
        }

        // Contrastive RAG Retrieval (LangChain4j + ChromaDB): TOP_CLASS + POOR_ANTI_PATTERN + User
        // History
        String ragContext = "";
        if (reconstructHrOutput(job) == null || reconstructHiringManagerOutput(job) == null) {
            RagRetrievalResult ragResult =
                    ragRetriever.retrieveCalibrationContext(
                            job.getUserId(), job.getTargetRole(), text);
            ragContext = ragResult.calibrationContext();
            job.setRagTelemetry(ragResult.telemetry());
        }

        // Stage 2A - Analyze (Agent 2, Gemini HR screening) — skipped if already checkpointed
        AiSlopSignalReport slopSignals = job.getAiSlopSignals();
        HrAgentOutput hrOutput = reconstructHrOutput(job);
        if (hrOutput == null || slopSignals == null) {
            StageCheckpointResult cp2 =
                    transition(
                            job,
                            AgentStage.AGENT_1_DEVELOPER_SUBMISSION.name(),
                            AgentStage.AGENT_2_HR_SCREENING,
                            AnalysisStatus.ANALYZING_HR);
            Instant start2 = clock.instant();
            slopSignals = mcpGateway.computeAiSlopSignals(text);
            Map<String, Object> hrTelemetry = new LinkedHashMap<>();
            hrTelemetry.put("documentStructure", structure);
            hrTelemetry.put("aiSlopSignals", slopSignals);
            if (!ragContext.isBlank()) {
                hrTelemetry.put("ragCalibrationContext", ragContext);
            }
            AgentOutcome<HrAgentOutput> hrOutcome =
                    hrAgent.evaluate(
                            text,
                            job.getTargetRole(),
                            job.getJobDescription(),
                            mcpGateway.toTelemetryJson(hrTelemetry),
                            slopSignals);
            hrOutput = hrOutcome.output();
            applyHr(job, slopSignals, hrOutput);
            audit(
                    job,
                    AgentStage.AGENT_2_HR_SCREENING,
                    "Agent 2 - HR Screening",
                    hrOutcome,
                    start2,
                    cp2);
            repository.save(job);
        } else {
            log.info(
                    "Resuming job past completed Stage 2A (HR) resumeId={}",
                    LogSanitizerUtils.sanitizeForLog(job.getResumeId()));
        }

        // Stage 2B - Analyze (Agent 3, Gemini hiring manager technical screening)
        HiringManagerAgentOutput hmOutput = reconstructHiringManagerOutput(job);
        if (hmOutput == null) {
            StageCheckpointResult cp3 =
                    transition(
                            job,
                            AgentStage.AGENT_2_HR_SCREENING.name(),
                            AgentStage.AGENT_3_HIRING_MANAGER_TECHNICAL,
                            AnalysisStatus.ANALYZING_HIRING_MANAGER);
            Instant start3 = clock.instant();
            Map<String, Object> hmContext = new LinkedHashMap<>();
            hmContext.put("extractedProfile", extractedProfile);
            hmContext.put("documentStructure", structure);
            hmContext.put("hrAtsScore", hrOutput.atsScore().score());
            hmContext.put("hrSixSecondScan", hrOutput.hrSixSecondScan());
            if (!ragContext.isBlank()) {
                hmContext.put("ragCalibrationContext", ragContext);
            }
            AgentOutcome<HiringManagerAgentOutput> hmOutcome =
                    hiringManagerAgent.evaluate(
                            text,
                            job.getTargetRole(),
                            job.getJobDescription(),
                            mcpGateway.toTelemetryJson(hmContext));
            hmOutput = hmOutcome.output();
            applyHiringManager(job, hmOutput);
            audit(
                    job,
                    AgentStage.AGENT_3_HIRING_MANAGER_TECHNICAL,
                    "Agent 3 - Hiring Manager Technical Screening",
                    hmOutcome,
                    start3,
                    cp3);
            repository.save(job);
        } else {
            log.info(
                    "Resuming job past completed Stage 2B (Hiring Manager) resumeId={}",
                    LogSanitizerUtils.sanitizeForLog(job.getResumeId()));
        }

        // Stage 3 - Result Synthesis
        StageCheckpointResult cp4 =
                transition(
                        job,
                        AgentStage.AGENT_3_HIRING_MANAGER_TECHNICAL.name(),
                        AgentStage.STAGE_3_RESULT_SYNTHESIS,
                        AnalysisStatus.SYNTHESIZING);
        Instant start4 = clock.instant();
        SynthesisResult result = synthesizer.synthesize(hrOutput, hmOutput, structure, slopSignals);
        job.setOverallScore(result.overallScore());
        job.setVerdict(result.verdict());
        job.setOptimizationAreas(result.optimizationAreas());
        audit(
                job,
                AgentStage.STAGE_3_RESULT_SYNTHESIS,
                SYNTHESIZER_NAME,
                new AgentOutcome<>(result, "deterministic", false),
                start4,
                cp4);

        mcpGateway.checkpointStageOrThrow(
                job.getResumeId(),
                AgentStage.STAGE_3_RESULT_SYNTHESIS.name(),
                AnalysisStatus.COMPLETED.name());
        job.setState(JobState.SUCCESS);
        job.setStatus(AnalysisStatus.COMPLETED);
        job.setCompletedAt(clock.instant());
        repository.save(job);
        exemplarHarvester.harvestFromCompletedJob(job);
        log.info(
                "Pipeline completed resumeId={} state={} overallScore={}",
                LogSanitizerUtils.sanitizeForLog(job.getResumeId()),
                job.getState(),
                result.overallScore());
    }

    private StageCheckpointResult transition(
            ResumeJobEntity job, String fromStage, AgentStage toStage, AnalysisStatus status) {
        StageCheckpointResult checkpoint =
                mcpGateway.checkpointStageOrThrow(job.getResumeId(), fromStage, toStage.name());
        job.setState(JobState.fromStatus(status));
        job.setStatus(status);
        job.setCurrentStage(toStage);
        repository.save(job);
        return checkpoint;
    }

    private void audit(
            ResumeJobEntity job,
            AgentStage stage,
            String agentName,
            AgentOutcome<?> outcome,
            Instant startedAt,
            StageCheckpointResult checkpoint) {
        job.addStageAudit(
                new AgentStageAudit(
                        stage,
                        agentName,
                        outcome.provider(),
                        startedAt,
                        clock.instant(),
                        outcome.degraded(),
                        checkpoint.coordinatorNote()));
    }

    private static HrAgentOutput reconstructHrOutput(ResumeJobEntity job) {
        if (job.getAtsScore() == null
                || job.getAiSlop() == null
                || job.getHrSixSecondScan() == null
                || job.getResumeStructure() == null
                || job.getTextStructure() == null) {
            return null;
        }
        return new HrAgentOutput(
                job.getAtsScore(),
                job.getAiSlop(),
                job.getHrSixSecondScan(),
                job.getResumeStructure(),
                job.getTextStructure(),
                job.getHrOptimizationAreas());
    }

    private static HiringManagerAgentOutput reconstructHiringManagerOutput(ResumeJobEntity job) {
        if (job.getHiringManagerSixSecondScan() == null
                || job.getImpactQuantification() == null
                || job.getTechnicalCredibility() == null
                || job.getSkillTraceability() == null) {
            return null;
        }
        return new HiringManagerAgentOutput(
                job.getHiringManagerSixSecondScan(),
                job.getImpactQuantification(),
                job.getTechnicalCredibility(),
                job.getSkillTraceability(),
                job.getHmOptimizationAreas());
    }

    private static void applyHr(
            ResumeJobEntity job, AiSlopSignalReport slopSignals, HrAgentOutput hr) {
        job.setAiSlopSignals(slopSignals);
        job.setAtsScore(hr.atsScore());
        job.setAiSlop(hr.aiSlop());
        job.setHrSixSecondScan(hr.hrSixSecondScan());
        job.setResumeStructure(hr.resumeStructure());
        job.setTextStructure(hr.textStructure());
        job.setHrOptimizationAreas(hr.optimizationAreas());
    }

    private static void applyHiringManager(ResumeJobEntity job, HiringManagerAgentOutput hm) {
        job.setHiringManagerSixSecondScan(hm.hiringManagerSixSecondScan());
        job.setImpactQuantification(hm.impactQuantification());
        job.setTechnicalCredibility(hm.technicalCredibility());
        job.setSkillTraceability(hm.skillTraceability());
        job.setHmOptimizationAreas(hm.optimizationAreas());
    }

    private void markFailed(ResumeJobEntity job, Exception ex) {
        ErrorType errorType =
                switch (ex) {
                    case ServerException se -> se.getErrorType();
                    case AppException ae -> ae.getErrorType();
                    default -> ErrorType.INTERNAL_SERVER_ERROR;
                };
        log.error(
                "Pipeline failed resumeId={} stage={} code={}",
                LogSanitizerUtils.sanitizeForLog(job.getResumeId()),
                job.getCurrentStage(),
                errorType.getCode(),
                ex);
        job.setState(JobState.ERRORED);
        job.setStatus(AnalysisStatus.FAILED);
        job.setFailureCode(errorType.getCode());
        job.setCompletedAt(clock.instant());
        try {
            repository.save(job);
        } catch (RuntimeException persistEx) {
            log.error(
                    "Unable to persist FAILED state resumeId={}",
                    LogSanitizerUtils.sanitizeForLog(job.getResumeId()),
                    persistEx);
        }
    }
}
