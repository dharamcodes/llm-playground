package com.techendear.app.mcp.tools;

import com.techendear.app.mcp.model.AiSlopSignalReport;
import com.techendear.app.mcp.model.DocumentStructureReport;
import com.techendear.app.mcp.model.StageCheckpointResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

@Component
public class ResumeMcpTools {

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
    private static final Pattern PHONE_OR_LINK_PATTERN =
            Pattern.compile(
                    "(?i)(https?://|linkedin\\.com|github\\.com|\\+?\\d[\\d\\s().-]{7,}\\d)");
    private static final Pattern BULLET_PREFIX_PATTERN =
            Pattern.compile("^(\\s*[-*•‣▪◦]|\\s*\\d+\\.)\\s+.+");
    private static final Pattern METRIC_PATTERN =
            Pattern.compile(
                    "(?i)(\\d+(\\.\\d+)?\\s*(%|x|ms|s|sec|min|hrs?|k|m|b|tb|gb|mb|rps|qps|tps|users|services|apis)"
                            + "|\\$\\s*\\d+[\\d,.]*|\\b\\d{2,}\\b)");
    private static final Pattern TABLE_OR_COLUMN_RISK_PATTERN =
            Pattern.compile("(\\|.*\\|.*\\||\\S+\\s{6,}\\S+\\s{6,}\\S+)");

    private static final Map<String, Pattern> SECTION_PATTERNS = createSectionPatterns();

    private static final List<String> CORE_REQUIRED_SECTIONS =
            List.of("EXPERIENCE", "SKILLS", "EDUCATION");

    private static final List<String> AI_SLOP_BUZZWORDS =
            List.of(
                    "results-driven",
                    "spearheaded",
                    "synergized",
                    "cutting-edge",
                    "delve",
                    "testament to",
                    "dynamic environment",
                    "passionate visionary",
                    "seamlessly",
                    "transformative",
                    "tapestry",
                    "holistic",
                    "fast-paced environment",
                    "proven track record",
                    "thought leader",
                    "game-changing",
                    "leveraged",
                    "orchestrated",
                    "catalyze",
                    "paradigm");

    private static final List<String> VAGUE_CLAIM_PHRASES =
            List.of(
                    "responsible for",
                    "worked on",
                    "helped with",
                    "assisted in",
                    "involved in",
                    "improved performance",
                    "enhanced scalability",
                    "various projects",
                    "multiple tasks");

    private static final Map<String, String> ALLOWED_TRANSITIONS =
            Map.of(
                    "NONE", "AGENT_1_DEVELOPER_SUBMISSION",
                    "AGENT_1_DEVELOPER_SUBMISSION", "AGENT_2_HR_SCREENING",
                    "AGENT_2_HR_SCREENING", "AGENT_3_HIRING_MANAGER_TECHNICAL",
                    "AGENT_3_HIRING_MANAGER_TECHNICAL", "STAGE_3_RESULT_SYNTHESIS",
                    "STAGE_3_RESULT_SYNTHESIS", "COMPLETED");

    @McpTool(
            name = "parse_document_structure",
            description =
                    "Analyzes resume document structure, section coverage, bullet quantification, and ATS layout risks")
    public DocumentStructureReport parseDocumentStructure(
            @McpToolParam(
                            description = "Normalized plain text of the candidate resume",
                            required = true)
                    String resumeText) {
        String safeText = resumeText == null ? "" : resumeText.trim();
        if (safeText.isEmpty()) {
            return new DocumentStructureReport(
                    0, 0, 0, 0, 0.0, 0.0, false, false, List.of(), CORE_REQUIRED_SECTIONS, false);
        }

        String[] lines = safeText.split("\\R");
        int wordCount = safeText.split("\\s+").length;
        List<String> bullets = extractBullets(lines);
        int bulletCount = bullets.size();
        int quantifiedCount = 0;
        int totalBulletWords = 0;
        boolean layoutRisk = false;

        for (String line : lines) {
            if (TABLE_OR_COLUMN_RISK_PATTERN.matcher(line).find()) {
                layoutRisk = true;
            }
        }

        for (String bullet : bullets) {
            if (METRIC_PATTERN.matcher(bullet).find()) {
                quantifiedCount++;
            }
            totalBulletWords += bullet.trim().split("\\s+").length;
        }

        double quantRatio =
                bulletCount == 0 ? 0.0 : roundOneDecimal((quantifiedCount * 100.0) / bulletCount);
        double avgBulletWords =
                bulletCount == 0 ? 0.0 : roundOneDecimal((double) totalBulletWords / bulletCount);

        List<String> detectedSections = detectSections(lines);
        List<String> missingCore =
                CORE_REQUIRED_SECTIONS.stream()
                        .filter(req -> !detectedSections.contains(req))
                        .toList();

        boolean hasEmail = EMAIL_PATTERN.matcher(safeText).find();
        boolean hasPhoneOrLink = PHONE_OR_LINK_PATTERN.matcher(safeText).find();

        return new DocumentStructureReport(
                wordCount,
                lines.length,
                bulletCount,
                quantifiedCount,
                quantRatio,
                avgBulletWords,
                hasEmail,
                hasPhoneOrLink,
                detectedSections,
                missingCore,
                layoutRisk);
    }

    @McpTool(
            name = "compute_ai_slop_signals",
            description =
                    "Computes deterministic AI-slop lexical buzzword hits, unquantified vague claims, and baseline slop percentage")
    public AiSlopSignalReport computeAiSlopSignals(
            @McpToolParam(
                            description = "Normalized plain text of the candidate resume",
                            required = true)
                    String resumeText) {
        String safeText = resumeText == null ? "" : resumeText.trim();
        if (safeText.isEmpty()) {
            return new AiSlopSignalReport(0, 0, List.of(), 0, 0.0, 0);
        }

        String lower = safeText.toLowerCase(Locale.ROOT);
        Set<String> foundBuzzwords = new LinkedHashSet<>();
        int buzzwordHits = 0;
        for (String phrase : AI_SLOP_BUZZWORDS) {
            int count = countOccurrences(lower, phrase);
            if (count > 0) {
                foundBuzzwords.add(phrase);
                buzzwordHits += count;
            }
        }

        String[] lines = safeText.split("\\R");
        List<String> candidateLines = extractBullets(lines);
        if (candidateLines.isEmpty()) {
            candidateLines =
                    List.of(lines).stream()
                            .map(String::trim)
                            .filter(line -> line.split("\\s+").length >= 6)
                            .toList();
        }

        int vagueUnquantified = 0;
        List<Integer> wordLengths = new ArrayList<>();
        Set<String> leadingVerbs = new LinkedHashSet<>();

        for (String line : candidateLines) {
            String cleaned = line.replaceFirst("^(\\s*[-*•‣▪◦]|\\s*\\d+\\.)\\s*", "").trim();
            String lowerLine = cleaned.toLowerCase(Locale.ROOT);
            boolean hasMetric = METRIC_PATTERN.matcher(cleaned).find();
            boolean hasVaguePhrase = VAGUE_CLAIM_PHRASES.stream().anyMatch(lowerLine::contains);
            if (!hasMetric && hasVaguePhrase) {
                vagueUnquantified++;
            }
            String[] words = cleaned.split("\\s+");
            wordLengths.add(words.length);
            if (words.length > 0) {
                leadingVerbs.add(words[0].toLowerCase(Locale.ROOT));
            }
        }

        double uniformity = computeUniformityRatio(wordLengths, leadingVerbs.size());
        int totalAnalyzed = candidateLines.size();
        int rawSlop =
                (int)
                        Math.round(
                                Math.min(48.0, buzzwordHits * 7.5)
                                        + Math.min(32.0, vagueUnquantified * 8.0)
                                        + (uniformity * 20.0));
        int clampedSlop = Math.clamp(rawSlop, 0, 100);

        return new AiSlopSignalReport(
                totalAnalyzed,
                buzzwordHits,
                List.copyOf(foundBuzzwords),
                vagueUnquantified,
                uniformity,
                clampedSlop);
    }

    @McpTool(
            name = "checkpoint_agent_stage",
            description =
                    "Coordinates and validates sequential 3-agent stage transitions for a resume analysis job")
    public StageCheckpointResult checkpointAgentStage(
            @McpToolParam(description = "Resume job identifier", required = true) String resumeId,
            @McpToolParam(description = "Previous completed stage name", required = true)
                    String currentStage,
            @McpToolParam(description = "Target next stage name", required = true)
                    String nextStage) {
        String normalizedCurrent =
                currentStage == null ? "NONE" : currentStage.trim().toUpperCase(Locale.ROOT);
        String normalizedNext = nextStage == null ? "" : nextStage.trim().toUpperCase(Locale.ROOT);
        String expectedNext = ALLOWED_TRANSITIONS.get(normalizedCurrent);
        boolean allowed = normalizedNext.equals(expectedNext);
        String note =
                allowed
                        ? "MCP sequential transition authorized: "
                                + normalizedCurrent
                                + " -> "
                                + normalizedNext
                        : "MCP transition rejected: expected "
                                + expectedNext
                                + " after "
                                + normalizedCurrent
                                + " but got "
                                + normalizedNext;

        return new StageCheckpointResult(
                resumeId, normalizedCurrent, normalizedNext, allowed, Instant.now(), note);
    }

    private static List<String> extractBullets(String[] lines) {
        List<String> bullets = new ArrayList<>();
        for (String line : lines) {
            if (BULLET_PREFIX_PATTERN.matcher(line).matches()) {
                bullets.add(line.trim());
            }
        }
        return bullets;
    }

    private static List<String> detectSections(String[] lines) {
        Set<String> found = new LinkedHashSet<>();
        for (String rawLine : lines) {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty() || trimmed.length() > 48) {
                continue;
            }
            String normalizedHeading = trimmed.replaceAll("[:\\-_#*]", "").trim();
            for (Map.Entry<String, Pattern> entry : SECTION_PATTERNS.entrySet()) {
                if (entry.getValue().matcher(normalizedHeading).matches()) {
                    found.add(entry.getKey());
                }
            }
        }
        return List.copyOf(found);
    }

    private static int countOccurrences(String text, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(sub, idx)) != -1) {
            count++;
            idx += sub.length();
        }
        return count;
    }

    private static double computeUniformityRatio(List<Integer> lengths, int uniqueVerbCount) {
        if (lengths.size() < 3) {
            return 0.0;
        }
        double mean = lengths.stream().mapToInt(Integer::intValue).average().orElse(0.0);
        if (mean <= 0.0) {
            return 0.0;
        }
        double variance =
                lengths.stream().mapToDouble(len -> Math.pow(len - mean, 2)).average().orElse(0.0);
        double stdDev = Math.sqrt(variance);
        double lengthUniformity = stdDev < 2.5 ? 0.65 : (stdDev < 4.0 ? 0.35 : 0.10);
        double verbRepetition = 1.0 - Math.min(1.0, (double) uniqueVerbCount / lengths.size());
        return roundOneDecimal(Math.min(1.0, (lengthUniformity * 0.6) + (verbRepetition * 0.4)));
    }

    private static double roundOneDecimal(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static Map<String, Pattern> createSectionPatterns() {
        Map<String, Pattern> patterns = new LinkedHashMap<>();
        patterns.put(
                "SUMMARY",
                Pattern.compile(
                        "(?i)^(professional\\s+)?(summary|profile|objective|about(\\s+me)?)$"));
        patterns.put(
                "EXPERIENCE",
                Pattern.compile(
                        "(?i)^(work\\s+|professional\\s+)?(experience|employment(\\s+history)?|career\\s+history)$"));
        patterns.put(
                "SKILLS",
                Pattern.compile(
                        "(?i)^(technical\\s+|core\\s+)?(skills|technologies|competencies|tech\\s+stack)$"));
        patterns.put(
                "EDUCATION",
                Pattern.compile("(?i)^(education|academic\\s+background|qualifications)$"));
        patterns.put(
                "PROJECTS", Pattern.compile("(?i)^(key\\s+|personal\\s+|notable\\s+)?projects$"));
        patterns.put(
                "CERTIFICATIONS",
                Pattern.compile(
                        "(?i)^(certifications?|licenses?(\\s+and\\s+certifications?)?|awards)$"));
        return Map.copyOf(patterns);
    }
}
