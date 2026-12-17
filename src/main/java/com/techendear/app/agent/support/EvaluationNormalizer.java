package com.techendear.app.agent.support;

import com.techendear.app.resume.constant.OptimizationPriority;
import com.techendear.app.resume.model.response.AiSlopAnalysis;
import com.techendear.app.resume.model.response.OptimizationArea;
import com.techendear.app.resume.model.response.ScoredCriterion;
import com.techendear.app.resume.model.response.SixSecondScanEvaluation;
import java.util.List;
import java.util.Objects;

/**
 * Enforces the pipeline invariants on raw LLM output: scores clamped to 0..100 and every judged
 * point carrying a non-blank suggestion. LLMs drift; the API contract must not.
 */
public final class EvaluationNormalizer {

    private static final int MAX_LIST_ITEMS = 20;
    private static final int MAX_SCORE_LIFT = 30;

    private EvaluationNormalizer() {}

    public static int clampScore(int score) {
        return Math.clamp(score, 0, 100);
    }

    public static String nonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    public static List<String> safeList(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(v -> !v.isEmpty())
                .distinct()
                .limit(MAX_LIST_ITEMS)
                .toList();
    }

    public static ScoredCriterion criterion(
            ScoredCriterion raw, String name, String fallbackSuggestion) {
        if (raw == null) {
            return new ScoredCriterion(
                    name,
                    0,
                    "Agent returned no evaluation for this criterion.",
                    fallbackSuggestion);
        }
        return new ScoredCriterion(
                name,
                clampScore(raw.score()),
                nonBlank(raw.rationale(), "No rationale provided by the evaluating agent."),
                nonBlank(raw.suggestion(), fallbackSuggestion));
    }

    public static SixSecondScanEvaluation scan(
            SixSecondScanEvaluation raw, String fallbackSuggestion) {
        if (raw == null) {
            return new SixSecondScanEvaluation(
                    0,
                    "Agent returned no six-second scan evaluation.",
                    List.of(),
                    List.of(),
                    fallbackSuggestion);
        }
        return new SixSecondScanEvaluation(
                clampScore(raw.score()),
                nonBlank(raw.firstImpression(), "No first impression recorded."),
                safeList(raw.standoutSignals()),
                safeList(raw.redFlags()),
                nonBlank(raw.suggestion(), fallbackSuggestion));
    }

    /**
     * Anchors the LLM slop estimate to the deterministic MCP baseline (60/40) so a single model
     * cannot unilaterally report 0% slop on buzzword-heavy text.
     */
    public static AiSlopAnalysis slop(
            AiSlopAnalysis raw,
            int deterministicBaseline,
            List<String> deterministicBuzzwords,
            String fallbackSuggestion) {
        int baseline = clampScore(deterministicBaseline);
        if (raw == null) {
            return new AiSlopAnalysis(
                    baseline,
                    safeList(deterministicBuzzwords),
                    "Derived solely from deterministic MCP lexical signals.",
                    fallbackSuggestion);
        }
        int blended = clampScore((int) Math.round(raw.slopPercentage() * 0.6 + baseline * 0.4));
        List<String> flagged =
                safeList(
                        java.util.stream.Stream.concat(
                                        safeList(raw.flaggedPhrases()).stream(),
                                        safeList(deterministicBuzzwords).stream())
                                .toList());
        return new AiSlopAnalysis(
                blended,
                flagged,
                nonBlank(raw.rationale(), "No rationale provided by the evaluating agent."),
                nonBlank(raw.suggestion(), fallbackSuggestion));
    }

    public static List<OptimizationArea> areas(List<OptimizationArea> raw) {
        if (raw == null) {
            return List.of();
        }
        return raw.stream().filter(Objects::nonNull).map(EvaluationNormalizer::area).toList();
    }

    private static OptimizationArea area(OptimizationArea raw) {
        String areaName = nonBlank(raw.area(), "General");
        return new OptimizationArea(
                raw.priority() == null ? OptimizationPriority.P2_MEDIUM : raw.priority(),
                areaName,
                nonBlank(raw.issue(), "Issue not described by the evaluating agent."),
                nonBlank(raw.beforeSnippet(), ""),
                nonBlank(raw.suggestedAfterSnippet(), ""),
                Math.clamp(raw.estimatedScoreLift(), 0, MAX_SCORE_LIFT),
                nonBlank(
                        raw.suggestion(),
                        "Rewrite the "
                                + areaName
                                + " content with a specific, quantified example."));
    }
}
