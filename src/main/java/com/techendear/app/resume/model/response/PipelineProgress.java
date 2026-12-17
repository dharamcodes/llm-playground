package com.techendear.app.resume.model.response;

import com.techendear.app.resume.constant.AgentStage;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.PipelineStepStatus;
import java.util.List;

public record PipelineProgress(
        int currentStep,
        int totalSteps,
        int percentComplete,
        String message,
        List<PipelineStepProgress> steps) {

    private static final int TOTAL_STEPS = 4;

    public PipelineProgress {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    public static PipelineProgress from(AnalysisStatus status, AgentStage currentStage) {
        AnalysisStatus effectiveStatus = status == null ? AnalysisStatus.UPLOADED : status;
        return switch (effectiveStatus) {
            case UPLOADED ->
                    new PipelineProgress(
                            0,
                            TOTAL_STEPS,
                            0,
                            "Queued: waiting to start Step 1/4 (Extract).",
                            buildSteps(0, false, false));
            case EXTRACTING ->
                    new PipelineProgress(
                            1,
                            TOTAL_STEPS,
                            20,
                            "Step 1/4 executing: Agent 1 (Local Ollama) is extracting structured resume profile.",
                            buildSteps(1, false, false));
            case ANALYZING_HR ->
                    new PipelineProgress(
                            2,
                            TOTAL_STEPS,
                            45,
                            "Step 2/4 executing: Agent 2 (Gemini) is running HR screening (ATS, AI slop, 6-second scan).",
                            buildSteps(2, false, false));
            case ANALYZING_HIRING_MANAGER ->
                    new PipelineProgress(
                            3,
                            TOTAL_STEPS,
                            70,
                            "Step 3/4 executing: Agent 3 (Gemini) is running Hiring Manager technical screening.",
                            buildSteps(3, false, false));
            case SYNTHESIZING ->
                    new PipelineProgress(
                            4,
                            TOTAL_STEPS,
                            90,
                            "Step 4/4 executing: Synthesizing overall score, verdict, and optimization areas.",
                            buildSteps(4, false, false));
            case COMPLETED ->
                    new PipelineProgress(
                            TOTAL_STEPS,
                            TOTAL_STEPS,
                            100,
                            "All 4 steps completed. Full resume analysis is ready.",
                            buildSteps(TOTAL_STEPS, true, false));
            case FAILED -> {
                int failedStep = stepIndex(currentStage);
                yield new PipelineProgress(
                        failedStep,
                        TOTAL_STEPS,
                        Math.max(0, (failedStep - 1) * 25),
                        "Pipeline failed at Step "
                                + failedStep
                                + "/"
                                + TOTAL_STEPS
                                + (currentStage == null ? "." : " (" + currentStage.name() + ")."),
                        buildSteps(failedStep, false, true));
            }
        };
    }

    private static int stepIndex(AgentStage stage) {
        if (stage == null) {
            return 1;
        }
        return switch (stage) {
            case AGENT_1_DEVELOPER_SUBMISSION -> 1;
            case AGENT_2_HR_SCREENING -> 2;
            case AGENT_3_HIRING_MANAGER_TECHNICAL -> 3;
            case STAGE_3_RESULT_SYNTHESIS -> 4;
        };
    }

    private static List<PipelineStepProgress> buildSteps(
            int activeStep, boolean allDone, boolean failed) {
        return List.of(
                step(
                        1,
                        AgentStage.AGENT_1_DEVELOPER_SUBMISSION,
                        "Extract - Agent 1 (Developer Intake / Ollama)",
                        activeStep,
                        allDone,
                        failed),
                step(
                        2,
                        AgentStage.AGENT_2_HR_SCREENING,
                        "Analyze - Agent 2 (HR Screening / Gemini)",
                        activeStep,
                        allDone,
                        failed),
                step(
                        3,
                        AgentStage.AGENT_3_HIRING_MANAGER_TECHNICAL,
                        "Analyze - Agent 3 (Hiring Manager Technical / Gemini)",
                        activeStep,
                        allDone,
                        failed),
                step(
                        4,
                        AgentStage.STAGE_3_RESULT_SYNTHESIS,
                        "Result - Composite Score & Optimization Areas",
                        activeStep,
                        allDone,
                        failed));
    }

    private static PipelineStepProgress step(
            int number,
            AgentStage stage,
            String label,
            int activeStep,
            boolean allDone,
            boolean failed) {
        PipelineStepStatus stepStatus;
        if (allDone || number < activeStep) {
            stepStatus = PipelineStepStatus.COMPLETED;
        } else if (number == activeStep) {
            stepStatus = failed ? PipelineStepStatus.FAILED : PipelineStepStatus.IN_PROGRESS;
        } else {
            stepStatus = PipelineStepStatus.PENDING;
        }
        return new PipelineStepProgress(number, stage, label, stepStatus);
    }
}
