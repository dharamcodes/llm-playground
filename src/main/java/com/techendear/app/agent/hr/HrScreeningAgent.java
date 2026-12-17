package com.techendear.app.agent.hr;

import static com.techendear.app.agent.support.EvaluationNormalizer.areas;
import static com.techendear.app.agent.support.EvaluationNormalizer.criterion;
import static com.techendear.app.agent.support.EvaluationNormalizer.scan;
import static com.techendear.app.agent.support.EvaluationNormalizer.slop;

import com.techendear.app.agent.model.AgentOutcome;
import com.techendear.app.agent.model.HrAgentOutput;
import com.techendear.app.agent.prompt.AgentPromptLoader;
import com.techendear.app.core.ai.ChatClientPort;
import com.techendear.app.core.ai.prompt.UntrustedPromptBuilder;
import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.mcp.model.AiSlopSignalReport;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/** Agent 2: HR screening on the analysis (Gemini) model. */
@Component
public class HrScreeningAgent {

    static final String AGENT_NAME = "Agent 2 - HR Screening";

    private final ChatClientPort analysisChatClient;
    private final UntrustedPromptBuilder promptBuilder;
    private final AgentPromptLoader promptLoader;

    public HrScreeningAgent(
            @Qualifier("analysisChatClient") ChatClientPort analysisChatClient,
            UntrustedPromptBuilder promptBuilder,
            AgentPromptLoader promptLoader) {
        this.analysisChatClient = analysisChatClient;
        this.promptBuilder = promptBuilder;
        this.promptLoader = promptLoader;
    }

    public AgentOutcome<HrAgentOutput> evaluate(
            String resumeText,
            String targetRole,
            String jobDescription,
            String telemetryJson,
            AiSlopSignalReport slopSignals) {
        HrAgentOutput raw =
                analysisChatClient.generateStructured(
                        promptLoader.load(AgentPromptLoader.AGENT2_HR),
                        promptBuilder.wrapUntrustedResume(
                                resumeText, targetRole, jobDescription, telemetryJson),
                        HrAgentOutput.class);
        if (raw == null) {
            throw new ServerException(ErrorType.AI_PROVIDER_ERROR);
        }
        return new AgentOutcome<>(
                normalize(raw, slopSignals), analysisChatClient.providerName(), false);
    }

    static HrAgentOutput normalize(HrAgentOutput raw, AiSlopSignalReport slopSignals) {
        int baseline = slopSignals == null ? 0 : slopSignals.deterministicBaselineSlopPercent();
        return new HrAgentOutput(
                criterion(
                        raw.atsScore(),
                        "ATS Compatibility",
                        "Mirror the exact keywords from the target job description in your Skills and"
                                + " Experience sections and keep a single-column layout."),
                slop(
                        raw.aiSlop(),
                        baseline,
                        slopSignals == null ? null : slopSignals.detectedBuzzwords(),
                        "Replace generic buzzwords with concrete project names, technologies, and"
                                + " measured outcomes written in your own voice."),
                scan(
                        raw.hrSixSecondScan(),
                        "Put your current title, most recent employer, and one quantified headline"
                                + " achievement in the top third of page one."),
                criterion(
                        raw.resumeStructure(),
                        "Resume Structure",
                        "Order sections as Summary, Experience, Skills, Projects, Education and keep"
                                + " the resume to one page per 5-7 years of experience."),
                criterion(
                        raw.textStructure(),
                        "Text Structure",
                        "Start every bullet with a strong past-tense action verb and keep bullets"
                                + " under two lines."),
                areas(raw.optimizationAreas()));
    }
}
