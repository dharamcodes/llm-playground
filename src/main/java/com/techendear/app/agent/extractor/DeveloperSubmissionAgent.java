package com.techendear.app.agent.extractor;

import static com.techendear.app.agent.support.EvaluationNormalizer.nonBlank;
import static com.techendear.app.agent.support.EvaluationNormalizer.safeList;

import com.techendear.app.agent.model.AgentOutcome;
import com.techendear.app.agent.model.DeveloperAgentOutput;
import com.techendear.app.agent.prompt.AgentPromptLoader;
import com.techendear.app.common.util.LogSanitizerUtils;
import com.techendear.app.core.ai.ChatClientPort;
import com.techendear.app.core.ai.prompt.UntrustedPromptBuilder;
import com.techendear.app.resume.model.response.ExtractedResumeProfile;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Agent 1: Developer submission intake. Uses the local Ollama extraction model. Small local models
 * frequently emit malformed JSON, so a deterministic fallback keeps the pipeline moving and the
 * audit trail marks the stage as degraded.
 */
@Slf4j
@Component
public class DeveloperSubmissionAgent {

    static final String AGENT_NAME = "Agent 1 - Developer Resume Submission";
    static final String DEFAULT_SUGGESTION =
            "Use standard section headings (Summary, Experience, Skills, Education) and a single-column"
                    + " layout so automated parsers extract every field reliably.";

    private static final List<String> KNOWN_SKILLS =
            List.of(
                    "java",
                    "kotlin",
                    "python",
                    "go",
                    "golang",
                    "rust",
                    "c++",
                    "c#",
                    "typescript",
                    "javascript",
                    "sql",
                    "spring boot",
                    "spring",
                    "react",
                    "angular",
                    "node.js",
                    "django",
                    "kafka",
                    "rabbitmq",
                    "redis",
                    "mongodb",
                    "postgresql",
                    "mysql",
                    "cassandra",
                    "elasticsearch",
                    "docker",
                    "kubernetes",
                    "terraform",
                    "aws",
                    "gcp",
                    "azure",
                    "graphql",
                    "grpc",
                    "microservices",
                    "ci/cd",
                    "jenkins",
                    "git",
                    "linux",
                    "spark",
                    "airflow",
                    "pytorch",
                    "tensorflow");

    private final ChatClientPort extractionChatClient;
    private final UntrustedPromptBuilder promptBuilder;
    private final AgentPromptLoader promptLoader;

    public DeveloperSubmissionAgent(
            @Qualifier("extractionChatClient") ChatClientPort extractionChatClient,
            UntrustedPromptBuilder promptBuilder,
            AgentPromptLoader promptLoader) {
        this.extractionChatClient = extractionChatClient;
        this.promptBuilder = promptBuilder;
        this.promptLoader = promptLoader;
    }

    public AgentOutcome<ExtractedResumeProfile> extract(
            String resumeText, String targetRole, String structureTelemetryJson) {
        String provider = extractionChatClient.providerName();
        try {
            DeveloperAgentOutput raw =
                    extractionChatClient.generateStructured(
                            promptLoader.load(AgentPromptLoader.AGENT1_EXTRACTION),
                            promptBuilder.wrapUntrustedResume(
                                    resumeText, targetRole, null, structureTelemetryJson),
                            DeveloperAgentOutput.class);
            return new AgentOutcome<>(normalize(raw, resumeText), provider, false);
        } catch (RuntimeException ex) {
            log.warn(
                    "Agent 1 extraction degraded to deterministic fallback provider={} cause={}",
                    LogSanitizerUtils.sanitizeForLog(provider),
                    LogSanitizerUtils.sanitizeForLog(ex.getClass().getSimpleName()));
            return new AgentOutcome<>(deterministicProfile(resumeText), provider, true);
        }
    }

    ExtractedResumeProfile normalize(DeveloperAgentOutput raw, String resumeText) {
        if (raw == null) {
            return deterministicProfile(resumeText);
        }
        Integer years = raw.totalYearsExperience();
        Integer boundedYears = years == null ? null : Math.clamp(years, 0, 60);
        List<String> skills = safeList(raw.skills());
        return new ExtractedResumeProfile(
                nonBlank(raw.candidateName(), firstMeaningfulLine(resumeText)),
                nonBlank(raw.currentTitle(), "Not detected"),
                boundedYears,
                skills.isEmpty() ? detectSkills(resumeText) : skills,
                safeList(raw.experienceHighlights()),
                safeList(raw.education()),
                nonBlank(raw.suggestion(), DEFAULT_SUGGESTION));
    }

    ExtractedResumeProfile deterministicProfile(String resumeText) {
        List<String> highlights =
                Arrays.stream(safeText(resumeText).split("\\R"))
                        .map(String::trim)
                        .filter(line -> line.matches("^([-*•‣▪◦]|\\d+\\.)\\s+.+"))
                        .map(line -> line.replaceFirst("^([-*•‣▪◦]|\\d+\\.)\\s+", ""))
                        .limit(8)
                        .toList();
        return new ExtractedResumeProfile(
                firstMeaningfulLine(resumeText),
                "Not detected",
                null,
                detectSkills(resumeText),
                highlights,
                List.of(),
                DEFAULT_SUGGESTION);
    }

    static List<String> detectSkills(String resumeText) {
        String lower = " " + safeText(resumeText).toLowerCase(Locale.ROOT) + " ";
        return KNOWN_SKILLS.stream()
                .filter(skill ->
                        lower.matches(
                                "(?s).*[^a-z0-9]"
                                        + java.util.regex.Pattern.quote(skill)
                                        + "[^a-z0-9].*"))
                .toList();
    }

    static String firstMeaningfulLine(String resumeText) {
        return Arrays.stream(safeText(resumeText).split("\\R"))
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .findFirst()
                .map(line -> line.length() > 80 ? line.substring(0, 80) : line)
                .orElse("Unknown Candidate");
    }

    private static String safeText(String text) {
        return text == null ? "" : text;
    }
}
