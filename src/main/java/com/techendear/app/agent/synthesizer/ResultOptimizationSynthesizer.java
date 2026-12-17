package com.techendear.app.agent.synthesizer;

import com.techendear.app.agent.model.HiringManagerAgentOutput;
import com.techendear.app.agent.model.HrAgentOutput;
import com.techendear.app.mcp.model.AiSlopSignalReport;
import com.techendear.app.mcp.model.DocumentStructureReport;
import com.techendear.app.resume.constant.HiringVerdict;
import com.techendear.app.resume.constant.OptimizationPriority;
import com.techendear.app.resume.model.response.OptimizationArea;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Stage 3: deterministic result synthesis. No LLM call, so the composite score is reproducible. */
@Component
public class ResultOptimizationSynthesizer {

    static final int MAX_OPTIMIZATION_AREAS = 12;

    public record SynthesisResult(
            int overallScore, HiringVerdict verdict, List<OptimizationArea> optimizationAreas) {

        public SynthesisResult {
            optimizationAreas = List.copyOf(optimizationAreas);
        }
    }

    public SynthesisResult synthesize(
            HrAgentOutput hr,
            HiringManagerAgentOutput hm,
            DocumentStructureReport structure,
            AiSlopSignalReport slopSignals) {
        int overall = computeOverallScore(hr, hm);
        List<OptimizationArea> merged = new ArrayList<>();
        merged.addAll(deterministicAreas(structure, slopSignals));
        merged.addAll(hr.optimizationAreas());
        merged.addAll(hm.optimizationAreas());
        return new SynthesisResult(
                overall, HiringVerdict.fromScore(overall), rankAndDedupe(merged));
    }

    static int computeOverallScore(HrAgentOutput hr, HiringManagerAgentOutput hm) {
        double weighted =
                hr.atsScore().score() * 0.20
                        + hr.hrSixSecondScan().score() * 0.10
                        + hm.hiringManagerSixSecondScan().score() * 0.10
                        + hr.resumeStructure().score() * 0.10
                        + hr.textStructure().score() * 0.10
                        + hm.impactQuantification().score() * 0.15
                        + hm.technicalCredibility().score() * 0.10
                        + hm.skillTraceability().score() * 0.10
                        + (100 - hr.aiSlop().slopPercentage()) * 0.05;
        return Math.clamp(Math.round(weighted), 0, 100);
    }

    static List<OptimizationArea> deterministicAreas(
            DocumentStructureReport structure, AiSlopSignalReport slopSignals) {
        List<OptimizationArea> areas = new ArrayList<>();
        if (structure != null) {
            if (!structure.missingCoreSections().isEmpty()) {
                areas.add(
                        new OptimizationArea(
                                OptimizationPriority.P0_CRITICAL,
                                "Section Coverage",
                                "Missing core ATS sections: "
                                        + String.join(", ", structure.missingCoreSections()),
                                "",
                                "Add clearly labelled headings: "
                                        + String.join(", ", structure.missingCoreSections()),
                                12,
                                "Add the missing sections with standard heading names so ATS"
                                        + " parsers can map your content."));
            }
            if (!structure.hasContactEmail()) {
                areas.add(
                        new OptimizationArea(
                                OptimizationPriority.P0_CRITICAL,
                                "Contact Information",
                                "No email address was detected in the resume text.",
                                "",
                                "name.surname@example.com | +1 555 010 1234 | linkedin.com/in/you",
                                8,
                                "Place a professional email, phone, and LinkedIn URL in plain text"
                                        + " in the header (not in an image or header field)."));
            }
            if (structure.atsMultiColumnOrTableRisk()) {
                areas.add(
                        new OptimizationArea(
                                OptimizationPriority.P1_HIGH,
                                "ATS Layout",
                                "Table or multi-column layout detected, which commonly scrambles"
                                        + " ATS parsing order.",
                                "",
                                "Single-column layout with left-aligned headings and bullets",
                                8,
                                "Convert tables and side columns into a single-column flow."));
            }
            if (structure.bulletCount() > 0 && structure.quantificationRatioPercent() < 40.0) {
                areas.add(
                        new OptimizationArea(
                                OptimizationPriority.P1_HIGH,
                                "Impact Quantification",
                                "Only "
                                        + structure.quantificationRatioPercent()
                                        + "% of bullets contain a measurable metric.",
                                "",
                                "Reduced p99 latency from 800ms to 120ms by introducing Redis"
                                        + " read-through caching for 2M daily requests",
                                10,
                                "Add a concrete number (%, ms, $, users, RPS) to at least 60% of"
                                        + " your bullets."));
            }
        }
        if (slopSignals != null && slopSignals.deterministicBaselineSlopPercent() >= 35) {
            areas.add(
                    new OptimizationArea(
                            OptimizationPriority.P1_HIGH,
                            "AI Slop Reduction",
                            "Generic AI-style phrasing detected: "
                                    + String.join(", ", slopSignals.detectedBuzzwords()),
                            "",
                            "Replace buzzwords with the specific system, action, and result",
                            7,
                            "Delete filler adjectives and rewrite each flagged phrase as a concrete"
                                    + " action with a measurable result."));
        }
        return areas;
    }

    static List<OptimizationArea> rankAndDedupe(List<OptimizationArea> areas) {
        Map<String, OptimizationArea> unique = new LinkedHashMap<>();
        areas.stream()
                .sorted(
                        Comparator.comparing(OptimizationArea::priority)
                                .thenComparing(
                                        OptimizationArea::estimatedScoreLift,
                                        Comparator.reverseOrder()))
                .forEach(area ->
                        unique.putIfAbsent(
                                area.area().toLowerCase(Locale.ROOT)
                                        + "|"
                                        + area.issue().toLowerCase(Locale.ROOT),
                                area));
        return unique.values().stream().limit(MAX_OPTIMIZATION_AREAS).toList();
    }
}
