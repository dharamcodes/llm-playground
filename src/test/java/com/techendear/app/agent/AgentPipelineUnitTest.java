package com.techendear.app.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.techendear.app.agent.extractor.DeveloperSubmissionAgent;
import com.techendear.app.agent.hiringmanager.HiringManagerTechnicalAgent;
import com.techendear.app.agent.hr.HrScreeningAgent;
import com.techendear.app.agent.model.AgentOutcome;
import com.techendear.app.agent.model.DeveloperAgentOutput;
import com.techendear.app.agent.model.HiringManagerAgentOutput;
import com.techendear.app.agent.model.HrAgentOutput;
import com.techendear.app.agent.pipeline.ResumePipelineOrchestrator;
import com.techendear.app.agent.prompt.AgentPromptLoader;
import com.techendear.app.agent.support.EvaluationNormalizer;
import com.techendear.app.agent.synthesizer.ResultOptimizationSynthesizer;
import com.techendear.app.core.ai.ChatClientPort;
import com.techendear.app.core.ai.prompt.UntrustedPromptBuilder;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.mcp.client.McpCoordinatorGateway;
import com.techendear.app.mcp.model.AiSlopSignalReport;
import com.techendear.app.mcp.model.DocumentStructureReport;
import com.techendear.app.mcp.tools.ResumeMcpTools;
import com.techendear.app.rag.harvester.ExemplarHarvester;
import com.techendear.app.rag.model.response.RagTelemetry;
import com.techendear.app.rag.retriever.ResumeRagRetriever;
import com.techendear.app.rag.retriever.ResumeRagRetriever.RagRetrievalResult;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.HiringVerdict;
import com.techendear.app.resume.constant.OptimizationPriority;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.model.response.AiSlopAnalysis;
import com.techendear.app.resume.model.response.ExtractedResumeProfile;
import com.techendear.app.resume.model.response.OptimizationArea;
import com.techendear.app.resume.model.response.ScoredCriterion;
import com.techendear.app.resume.model.response.SixSecondScanEvaluation;
import com.techendear.app.resume.repository.ResumeJobRepository;
import com.techendear.app.support.TestFileFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AgentPipelineUnitTest {

    private final UntrustedPromptBuilder promptBuilder = new UntrustedPromptBuilder();
    private final AgentPromptLoader promptLoader = new AgentPromptLoader();

    @Test
    void evaluationNormalizerEnforcesScoreBoundsAndMandatorySuggestions() {
        ScoredCriterion fromNull = EvaluationNormalizer.criterion(null, "ATS", "Fallback ATS tip");
        assertThat(fromNull.score()).isZero();
        assertThat(fromNull.suggestion()).isEqualTo("Fallback ATS tip");

        ScoredCriterion clamped =
                EvaluationNormalizer.criterion(
                        new ScoredCriterion("X", 150, " ", ""), "ATS", "Fallback ATS tip");
        assertThat(clamped.score()).isEqualTo(100);
        assertThat(clamped.suggestion()).isEqualTo("Fallback ATS tip");

        SixSecondScanEvaluation nullScan = EvaluationNormalizer.scan(null, "Scan tip");
        assertThat(nullScan.score()).isZero();
        assertThat(nullScan.suggestion()).isEqualTo("Scan tip");

        AiSlopAnalysis blended =
                EvaluationNormalizer.slop(
                        new AiSlopAnalysis(10, List.of("synergy"), "", ""),
                        60,
                        List.of("spearheaded"),
                        "Slop tip");
        assertThat(blended.slopPercentage()).isEqualTo(30);
        assertThat(blended.flaggedPhrases()).containsExactly("synergy", "spearheaded");
        assertThat(blended.suggestion()).isEqualTo("Slop tip");

        AiSlopAnalysis nullSlop = EvaluationNormalizer.slop(null, 45, List.of("delve"), "Slop tip");
        assertThat(nullSlop.slopPercentage()).isEqualTo(45);

        List<OptimizationArea> normalizedAreas =
                EvaluationNormalizer.areas(
                        List.of(new OptimizationArea(null, "", "", null, null, 99, "")));
        assertThat(normalizedAreas).hasSize(1);
        assertThat(normalizedAreas.getFirst().priority()).isEqualTo(OptimizationPriority.P2_MEDIUM);
        assertThat(normalizedAreas.getFirst().estimatedScoreLift()).isEqualTo(30);
        assertThat(normalizedAreas.getFirst().suggestion()).isNotBlank();
        assertThat(EvaluationNormalizer.areas(null)).isEmpty();
    }

    @Test
    void developerAgentFallsBackGracefullyWhenLocalOllamaFails() {
        ChatClientPort failingClient = mock(ChatClientPort.class);
        when(failingClient.providerName()).thenReturn("ollama:gemma3:270m");
        when(failingClient.generateStructured(
                        anyString(), anyString(), eq(DeveloperAgentOutput.class)))
                .thenThrow(new ServerException(ErrorType.AI_PROVIDER_ERROR));

        DeveloperSubmissionAgent agent =
                new DeveloperSubmissionAgent(failingClient, promptBuilder, promptLoader);
        AgentOutcome<ExtractedResumeProfile> outcome =
                agent.extract(TestFileFixtures.SAMPLE_RESUME_TEXT, "Backend", "{}");

        assertThat(outcome.degraded()).isTrue();
        assertThat(outcome.output().candidateName()).isEqualTo("Jane Doe");
        assertThat(outcome.output().skills()).contains("java", "kafka", "redis");
        assertThat(outcome.output().suggestion()).isNotBlank();

        // Also verify null response normalizes cleanly
        when(failingClient.generateStructured(
                        anyString(), anyString(), eq(DeveloperAgentOutput.class)))
                .thenReturn(null);
        AgentOutcome<ExtractedResumeProfile> nullOutcome =
                agent.extract("A".repeat(100), "Backend", "{}");
        assertThat(nullOutcome.degraded()).isFalse();
        assertThat(nullOutcome.output().candidateName()).hasSize(80);
    }

    @Test
    void hrAndHiringManagerAgentsRejectNullProviderOutput() {
        ChatClientPort client = mock(ChatClientPort.class);
        when(client.providerName()).thenReturn("google-genai:gemini-3.5-flash-lite");

        HrScreeningAgent hrAgent = new HrScreeningAgent(client, promptBuilder, promptLoader);
        assertThatThrownBy(() -> hrAgent.evaluate("text", "role", "jd", "{}", null))
                .isInstanceOf(ServerException.class)
                .extracting(ex -> ((ServerException) ex).getErrorType())
                .isEqualTo(ErrorType.AI_PROVIDER_ERROR);

        HiringManagerTechnicalAgent hmAgent =
                new HiringManagerTechnicalAgent(client, promptBuilder, promptLoader);
        assertThatThrownBy(() -> hmAgent.evaluate("text", "role", "jd", "{}"))
                .isInstanceOf(ServerException.class)
                .extracting(ex -> ((ServerException) ex).getErrorType())
                .isEqualTo(ErrorType.AI_PROVIDER_ERROR);

        assertThatThrownBy(() -> promptLoader.load("prompts/does-not-exist.st"))
                .isInstanceOf(ServerException.class);
    }

    @Test
    void synthesizerComputesVerdictsDeterministicAreasAndDeduplication() {
        assertThat(HiringVerdict.fromScore(90)).isEqualTo(HiringVerdict.STRONG_HIRE_SIGNAL);
        assertThat(HiringVerdict.fromScore(75)).isEqualTo(HiringVerdict.SHORTLIST);
        assertThat(HiringVerdict.fromScore(60)).isEqualTo(HiringVerdict.NEEDS_REVISION);
        assertThat(HiringVerdict.fromScore(40)).isEqualTo(HiringVerdict.REJECT_LIKELY);

        ResultOptimizationSynthesizer synthesizer = new ResultOptimizationSynthesizer();
        OptimizationArea dup =
                new OptimizationArea(
                        OptimizationPriority.P1_HIGH,
                        "ATS Layout",
                        "Duplicate issue",
                        "before",
                        "after",
                        5,
                        "Fix layout");
        HrAgentOutput hr = sampleHr(80, 20, List.of(dup));
        HiringManagerAgentOutput hm = sampleHm(80, List.of(dup));
        DocumentStructureReport riskyStructure =
                new DocumentStructureReport(
                        200,
                        20,
                        5,
                        1,
                        20.0,
                        12.0,
                        false,
                        false,
                        List.of("EXPERIENCE"),
                        List.of("SKILLS"),
                        true);
        AiSlopSignalReport highSlop =
                new AiSlopSignalReport(5, 4, List.of("spearheaded"), 2, 0.7, 55);

        ResultOptimizationSynthesizer.SynthesisResult result =
                synthesizer.synthesize(hr, hm, riskyStructure, highSlop);

        assertThat(result.overallScore()).isEqualTo(80);
        assertThat(result.verdict()).isEqualTo(HiringVerdict.SHORTLIST);
        assertThat(result.optimizationAreas()).hasSize(6);
        assertThat(result.optimizationAreas().getFirst().priority())
                .isEqualTo(OptimizationPriority.P0_CRITICAL);
    }

    @Test
    void orchestratorRunsAllStagesSequentiallyAndMarksFailuresCleanly() {
        ResumeJobRepository repo = mock(ResumeJobRepository.class);
        McpCoordinatorGateway mcpGateway =
                new McpCoordinatorGateway(new ResumeMcpTools(), JsonMapper.builder().build());
        ChatClientPort extractPort = mock(ChatClientPort.class);
        ChatClientPort analysisPort = mock(ChatClientPort.class);
        when(extractPort.providerName()).thenReturn("ollama:gemma3:270m");
        when(analysisPort.providerName()).thenReturn("google-genai:gemini-3.5-flash-lite");

        when(extractPort.generateStructured(
                        anyString(), anyString(), eq(DeveloperAgentOutput.class)))
                .thenReturn(
                        new DeveloperAgentOutput(
                                "Jane Doe",
                                "Senior Engineer",
                                7,
                                List.of("Java"),
                                List.of("Built API"),
                                List.of("B.Tech"),
                                "Add GitHub."));
        when(analysisPort.generateStructured(anyString(), anyString(), eq(HrAgentOutput.class)))
                .thenReturn(sampleHr(88, 10, List.of()));
        when(analysisPort.generateStructured(
                        anyString(), anyString(), eq(HiringManagerAgentOutput.class)))
                .thenReturn(sampleHm(86, List.of()));

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);
        ResumeRagRetriever ragRetriever = mock(ResumeRagRetriever.class);
        when(ragRetriever.retrieveCalibrationContext(any(), any(), any()))
                .thenReturn(
                        new RagRetrievalResult(
                                "TOP_CLASS_BENCHMARKS:\n- Strong XYZ",
                                new RagTelemetry(true, false, 1, 1, 0, 5L)));
        ExemplarHarvester harvester = mock(ExemplarHarvester.class);
        ResumePipelineOrchestrator orchestrator =
                new ResumePipelineOrchestrator(
                        repo,
                        mcpGateway,
                        new DeveloperSubmissionAgent(extractPort, promptBuilder, promptLoader),
                        new HrScreeningAgent(analysisPort, promptBuilder, promptLoader),
                        new HiringManagerTechnicalAgent(analysisPort, promptBuilder, promptLoader),
                        new ResultOptimizationSynthesizer(),
                        ragRetriever,
                        harvester,
                        fixedClock);

        // Missing job is safely skipped
        when(repo.findByResumeId("RES-MISSING")).thenReturn(Optional.empty());
        orchestrator.executePipeline("RES-MISSING");

        // Happy path
        ResumeJobEntity job = new ResumeJobEntity();
        job.setResumeId("RES-00000001");
        job.setNormalizedText(TestFileFixtures.SAMPLE_RESUME_TEXT);
        job.setTargetRole("Staff Engineer");
        when(repo.findByResumeId("RES-00000001")).thenReturn(Optional.of(job));

        orchestrator.executePipeline("RES-00000001");

        assertThat(job.getStatus()).isEqualTo(AnalysisStatus.COMPLETED);
        assertThat(job.getOverallScore()).isGreaterThanOrEqualTo(85);
        assertThat(job.getVerdict()).isEqualTo(HiringVerdict.STRONG_HIRE_SIGNAL);
        assertThat(job.getStageAudits()).hasSize(4);

        // ServerException -> FAILED with E0050
        ResumeJobEntity failJob = new ResumeJobEntity();
        failJob.setResumeId("RES-FAIL-1");
        failJob.setNormalizedText(TestFileFixtures.SAMPLE_RESUME_TEXT);
        when(repo.findByResumeId("RES-FAIL-1")).thenReturn(Optional.of(failJob));
        when(analysisPort.generateStructured(anyString(), anyString(), eq(HrAgentOutput.class)))
                .thenThrow(new ServerException(ErrorType.AI_PROVIDER_ERROR));

        orchestrator.executePipeline("RES-FAIL-1");
        assertThat(failJob.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(failJob.getFailureCode()).isEqualTo("E0050");

        // AppException -> FAILED with E0044
        ResumeJobEntity appFailJob = new ResumeJobEntity();
        appFailJob.setResumeId("RES-FAIL-2");
        appFailJob.setNormalizedText(TestFileFixtures.SAMPLE_RESUME_TEXT);
        when(repo.findByResumeId("RES-FAIL-2")).thenReturn(Optional.of(appFailJob));
        when(analysisPort.generateStructured(anyString(), anyString(), eq(HrAgentOutput.class)))
                .thenThrow(new AppException(ErrorType.UNPROCESSABLE_DOCUMENT));
        orchestrator.executePipeline("RES-FAIL-2");
        assertThat(appFailJob.getFailureCode()).isEqualTo("E0044");

        // Unexpected RuntimeException + save failure during markFailed handled cleanly
        ResumeJobEntity crashJob = new ResumeJobEntity();
        crashJob.setResumeId("RES-FAIL-3");
        crashJob.setNormalizedText(TestFileFixtures.SAMPLE_RESUME_TEXT);
        when(repo.findByResumeId("RES-FAIL-3")).thenReturn(Optional.of(crashJob));
        when(analysisPort.generateStructured(anyString(), anyString(), eq(HrAgentOutput.class)))
                .thenThrow(new IllegalStateException("unexpected"));
        when(repo.save(crashJob))
                .thenReturn(crashJob)
                .thenThrow(new RuntimeException("mongo down"));

        orchestrator.executePipeline("RES-FAIL-3");
        assertThat(crashJob.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(crashJob.getState())
                .isEqualTo(com.techendear.app.resume.constant.JobState.ERRORED);
        assertThat(crashJob.getFailureCode()).isEqualTo("E0007");
        verify(repo, times(3)).save(crashJob);
    }

    @Test
    void resumesInterruptedJobsFromLastCheckpointAndCoversRecoveryRunner() {
        assertThat(com.techendear.app.resume.constant.JobState.fromStatus(null))
                .isEqualTo(com.techendear.app.resume.constant.JobState.PENDING);
        assertThat(com.techendear.app.resume.constant.JobState.fromStatus(AnalysisStatus.UPLOADED))
                .isEqualTo(com.techendear.app.resume.constant.JobState.PENDING);
        assertThat(
                        com.techendear.app.resume.constant.JobState.fromStatus(
                                AnalysisStatus.ANALYZING_HR))
                .isEqualTo(com.techendear.app.resume.constant.JobState.ANALYSING);
        assertThat(com.techendear.app.resume.constant.JobState.fromStatus(AnalysisStatus.COMPLETED))
                .isEqualTo(com.techendear.app.resume.constant.JobState.SUCCESS);
        assertThat(com.techendear.app.resume.constant.JobState.fromStatus(AnalysisStatus.FAILED))
                .isEqualTo(com.techendear.app.resume.constant.JobState.ERRORED);
        assertThat(
                        com.techendear.app.resume.constant.JobState.resolve(
                                com.techendear.app.resume.constant.JobState.ANALYSING,
                                AnalysisStatus.UPLOADED))
                .isEqualTo(com.techendear.app.resume.constant.JobState.ANALYSING);

        ResumeJobRepository repo = mock(ResumeJobRepository.class);
        McpCoordinatorGateway mcpGateway =
                new McpCoordinatorGateway(new ResumeMcpTools(), JsonMapper.builder().build());
        ChatClientPort extractPort = mock(ChatClientPort.class);
        ChatClientPort analysisPort = mock(ChatClientPort.class);
        when(extractPort.providerName()).thenReturn("ollama:gemma3:270m");
        when(analysisPort.providerName()).thenReturn("google-genai:gemini-3.5-flash-lite");

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);
        ResumeRagRetriever ragRetriever = mock(ResumeRagRetriever.class);
        when(ragRetriever.retrieveCalibrationContext(any(), any(), any()))
                .thenReturn(new RagRetrievalResult("", new RagTelemetry(true, false, 0, 0, 0, 1L)));
        ExemplarHarvester harvester = mock(ExemplarHarvester.class);
        ResumePipelineOrchestrator orchestrator =
                new ResumePipelineOrchestrator(
                        repo,
                        mcpGateway,
                        new DeveloperSubmissionAgent(extractPort, promptBuilder, promptLoader),
                        new HrScreeningAgent(analysisPort, promptBuilder, promptLoader),
                        new HiringManagerTechnicalAgent(analysisPort, promptBuilder, promptLoader),
                        new ResultOptimizationSynthesizer(),
                        ragRetriever,
                        harvester,
                        fixedClock);

        // Already completed job is skipped without invoking any LLM
        ResumeJobEntity completed = new ResumeJobEntity();
        completed.setResumeId("RES-DONE");
        completed.setStatus(AnalysisStatus.COMPLETED);
        when(repo.findByResumeId("RES-DONE")).thenReturn(Optional.of(completed));
        orchestrator.executePipeline("RES-DONE");

        // Job interrupted after Stage 2B resumes directly into Stage 3 synthesis without re-calling
        // any LLM
        ResumeJobEntity partial = new ResumeJobEntity();
        partial.setResumeId("RES-PARTIAL");
        partial.setNormalizedText(TestFileFixtures.SAMPLE_RESUME_TEXT);
        partial.setStatus(AnalysisStatus.SYNTHESIZING);
        partial.setState(com.techendear.app.resume.constant.JobState.ANALYSING);
        partial.setDocumentStructure(
                mcpGateway.parseDocumentStructure(TestFileFixtures.SAMPLE_RESUME_TEXT));
        partial.setExtractedProfile(
                new ExtractedResumeProfile(
                        "Jane", "Eng", 7, List.of("Java"), List.of(), List.of(), "Tip"));
        partial.setAiSlopSignals(
                mcpGateway.computeAiSlopSignals(TestFileFixtures.SAMPLE_RESUME_TEXT));
        HrAgentOutput hr = sampleHr(84, 15, List.of());
        partial.setAtsScore(hr.atsScore());
        partial.setAiSlop(hr.aiSlop());
        partial.setHrSixSecondScan(hr.hrSixSecondScan());
        partial.setResumeStructure(hr.resumeStructure());
        partial.setTextStructure(hr.textStructure());
        partial.setHrOptimizationAreas(null);
        HiringManagerAgentOutput hm = sampleHm(86, List.of());
        partial.setHiringManagerSixSecondScan(hm.hiringManagerSixSecondScan());
        partial.setImpactQuantification(hm.impactQuantification());
        partial.setTechnicalCredibility(hm.technicalCredibility());
        partial.setSkillTraceability(hm.skillTraceability());
        partial.setHmOptimizationAreas(null);
        when(repo.findByResumeId("RES-PARTIAL")).thenReturn(Optional.of(partial));

        orchestrator.executePipeline("RES-PARTIAL");

        assertThat(partial.getStatus()).isEqualTo(AnalysisStatus.COMPLETED);
        assertThat(partial.getState())
                .isEqualTo(com.techendear.app.resume.constant.JobState.SUCCESS);
        verify(extractPort, times(0)).generateStructured(anyString(), anyString(), any());
        verify(analysisPort, times(0)).generateStructured(anyString(), anyString(), any());

        // Startup recovery runner schedules pending jobs and handles disabled/DB error gracefully
        com.techendear.app.common.props.PipelineProps props =
                new com.techendear.app.common.props.PipelineProps();
        ResumePipelineOrchestrator mockOrch = mock(ResumePipelineOrchestrator.class);
        java.util.concurrent.ExecutorService directExec =
                mock(java.util.concurrent.ExecutorService.class);
        org.mockito.Mockito.doAnswer(
                        inv -> {
                            inv.getArgument(0, Runnable.class).run();
                            return null;
                        })
                .when(directExec)
                .execute(any(Runnable.class));

        com.techendear.app.agent.pipeline.ResumePipelineRecoveryRunner runner =
                new com.techendear.app.agent.pipeline.ResumePipelineRecoveryRunner(
                        repo, mockOrch, directExec, props);

        when(repo.findByStatusInOrderByCreatedAtAsc(
                        com.techendear.app.resume.constant.JobState.INCOMPLETE_STATUSES))
                .thenReturn(List.of(partial));
        assertThat(runner.recoverPendingJobs()).isEqualTo(1);
        verify(mockOrch).executePipeline("RES-PARTIAL");

        when(repo.findByStatusInOrderByCreatedAtAsc(
                        com.techendear.app.resume.constant.JobState.INCOMPLETE_STATUSES))
                .thenThrow(new RuntimeException("mongo offline"));
        assertThat(runner.recoverPendingJobs()).isZero();

        props.setRecoveryOnStartupEnabled(false);
        assertThat(runner.recoverPendingJobs()).isZero();
    }

    private static HrAgentOutput sampleHr(int score, int slop, List<OptimizationArea> areas) {
        return new HrAgentOutput(
                new ScoredCriterion("ATS", score, "Good", "Keep keywords crisp."),
                new AiSlopAnalysis(slop, List.of(), "Natural", "Avoid clichés."),
                new SixSecondScanEvaluation(
                        score, "Clear", List.of("Metrics"), List.of(), "Lead with scale."),
                new ScoredCriterion("Resume Structure", score, "Ordered", "Keep 1-2 pages."),
                new ScoredCriterion("Text Structure", score, "Active", "Tighten verb choice."),
                areas);
    }

    private static HiringManagerAgentOutput sampleHm(int score, List<OptimizationArea> areas) {
        return new HiringManagerAgentOutput(
                new SixSecondScanEvaluation(
                        score, "Strong tech", List.of("Scale"), List.of(), "Add design scope."),
                new ScoredCriterion("XYZ", score, "Quantified", "Add revenue metric."),
                new ScoredCriterion("Credibility", score, "Deep", "Note trade-offs."),
                new ScoredCriterion("Traceability", score, "Aligned", "Verify all skills."),
                areas);
    }
}
