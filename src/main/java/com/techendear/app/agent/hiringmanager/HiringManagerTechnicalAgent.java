package com.techendear.app.agent.hiringmanager;

import static com.techendear.app.agent.support.EvaluationNormalizer.areas;
import static com.techendear.app.agent.support.EvaluationNormalizer.criterion;
import static com.techendear.app.agent.support.EvaluationNormalizer.scan;

import com.techendear.app.agent.model.AgentOutcome;
import com.techendear.app.agent.model.HiringManagerAgentOutput;
import com.techendear.app.agent.prompt.AgentPromptLoader;
import com.techendear.app.core.ai.ChatClientPort;
import com.techendear.app.core.ai.prompt.UntrustedPromptBuilder;
import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/** Agent 3: Hiring manager technical screening on the analysis (Gemini) model. */
@Component
public class HiringManagerTechnicalAgent {

    static final String AGENT_NAME = "Agent 3 - Hiring Manager Technical Screening";

    private final ChatClientPort analysisChatClient;
    private final UntrustedPromptBuilder promptBuilder;
    private final AgentPromptLoader promptLoader;

    public HiringManagerTechnicalAgent(
            @Qualifier("analysisChatClient") ChatClientPort analysisChatClient,
            UntrustedPromptBuilder promptBuilder,
            AgentPromptLoader promptLoader) {
        this.analysisChatClient = analysisChatClient;
        this.promptBuilder = promptBuilder;
        this.promptLoader = promptLoader;
    }

    public AgentOutcome<HiringManagerAgentOutput> evaluate(
            String resumeText, String targetRole, String jobDescription, String contextJson) {
        HiringManagerAgentOutput raw =
                analysisChatClient.generateStructured(
                        promptLoader.load(AgentPromptLoader.AGENT3_HIRING_MANAGER),
                        promptBuilder.wrapUntrustedResume(
                                resumeText, targetRole, jobDescription, contextJson),
                        HiringManagerAgentOutput.class);
        if (raw == null) {
            throw new ServerException(ErrorType.AI_PROVIDER_ERROR);
        }
        return new AgentOutcome<>(normalize(raw), analysisChatClient.providerName(), false);
    }

    static HiringManagerAgentOutput normalize(HiringManagerAgentOutput raw) {
        return new HiringManagerAgentOutput(
                scan(
                        raw.hiringManagerSixSecondScan(),
                        "Lead your most recent role with the system you owned, its scale (users, RPS,"
                                + " data volume), and the stack you used."),
                criterion(
                        raw.impactQuantification(),
                        "Impact & Metric Quantification (XYZ)",
                        "Rewrite bullets as 'Accomplished X, measured by Y, by doing Z' with a real"
                                + " number for latency, cost, revenue, or reliability."),
                criterion(
                        raw.technicalCredibility(),
                        "Technical Depth & Credibility",
                        "Name the specific architecture decision and trade-off you made (e.g. why"
                                + " Kafka over RabbitMQ) instead of listing technologies."),
                criterion(
                        raw.skillTraceability(),
                        "Skill-to-Experience Traceability",
                        "Remove skills you cannot point to in an Experience or Projects bullet, and"
                                + " add a bullet proving each core skill you keep."),
                areas(raw.optimizationAreas()));
    }
}
