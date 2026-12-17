package com.techendear.app.rag.retriever;

import com.techendear.app.common.util.LogSanitizerUtils;
import com.techendear.app.core.rag.config.RagProps;
import com.techendear.app.core.rag.model.VectorMatch;
import com.techendear.app.core.rag.port.VectorStorePort;
import com.techendear.app.rag.constant.ExemplarTier;
import com.techendear.app.rag.constant.RoleFamily;
import com.techendear.app.rag.model.entity.UserRagProfileEntity;
import com.techendear.app.rag.model.response.RagTelemetry;
import com.techendear.app.rag.repository.UserRagProfileRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Contrastive RAG retriever: fetches TOP_CLASS exemplars, POOR_ANTI_PATTERN exemplars, and strictly
 * user-scoped personalization history from ChromaDB via LangChain4j within a strict token/char cap.
 */
@Slf4j
@Component
public class ResumeRagRetriever {

    private final RagProps ragProps;
    private final VectorStorePort globalVectorStore;
    private final VectorStorePort userVectorStore;
    private final UserRagProfileRepository userProfileRepository;

    public ResumeRagRetriever(
            RagProps ragProps,
            @Qualifier("globalExemplarVectorStore") VectorStorePort globalVectorStore,
            @Qualifier("userPersonalizationVectorStore") VectorStorePort userVectorStore,
            UserRagProfileRepository userProfileRepository) {
        this.ragProps = ragProps;
        this.globalVectorStore = globalVectorStore;
        this.userVectorStore = userVectorStore;
        this.userProfileRepository = userProfileRepository;
    }

    public record RagRetrievalResult(String calibrationContext, RagTelemetry telemetry) {}

    public RagRetrievalResult retrieveCalibrationContext(
            String userId, String targetRole, String resumeQueryText) {
        if (!ragProps.isEnabled()) {
            return new RagRetrievalResult("", new RagTelemetry(false, false, 0, 0, 0, 0L));
        }

        long startedNanos = System.nanoTime();
        String boundedQuery =
                resumeQueryText == null
                        ? ""
                        : resumeQueryText.substring(0, Math.min(resumeQueryText.length(), 1200));
        UserRagProfileEntity profile =
                userId == null ? null : userProfileRepository.findByUserId(userId).orElse(null);
        RoleFamily roleFamily = resolveRoleFamily(targetRole, profile);

        List<VectorMatch> topClass = List.of();
        List<VectorMatch> poorExamples = List.of();
        List<VectorMatch> personalHistory = List.of();
        boolean degraded = false;

        try {
            topClass =
                    searchTierWithPriority(
                            boundedQuery,
                            ExemplarTier.TOP_CLASS,
                            roleFamily,
                            ragProps.getRetrieval().getTopKGood());
            poorExamples =
                    searchTierWithPriority(
                            boundedQuery,
                            ExemplarTier.POOR_ANTI_PATTERN,
                            roleFamily,
                            ragProps.getRetrieval().getTopKPoor());
            if (userId != null && !userId.isBlank()) {
                personalHistory =
                        userVectorStore.search(
                                boundedQuery,
                                ragProps.getRetrieval().getTopKUser(),
                                ragProps.getRetrieval().getMinScore(),
                                Map.of("userId", userId));
            }
        } catch (RuntimeException ex) {
            degraded = true;
            log.warn(
                    "RAG retrieval degraded gracefully userId={} cause={}",
                    LogSanitizerUtils.sanitizeForLog(userId),
                    LogSanitizerUtils.sanitizeForLog(ex.getClass().getSimpleName()));
        }

        long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L;
        String context =
                formatContext(roleFamily, profile, topClass, poorExamples, personalHistory);
        RagTelemetry telemetry =
                new RagTelemetry(
                        true,
                        degraded,
                        topClass.size(),
                        poorExamples.size(),
                        personalHistory.size(),
                        elapsedMs);
        return new RagRetrievalResult(context, telemetry);
    }

    private List<VectorMatch> searchTierWithPriority(
            String query, ExemplarTier tier, RoleFamily roleFamily, int topK) {
        if (topK <= 0) {
            return List.of();
        }
        double minScore = ragProps.getRetrieval().getMinScore();
        Map<String, VectorMatch> merged = new LinkedHashMap<>();

        if (roleFamily != RoleFamily.GENERAL) {
            for (VectorMatch match :
                    globalVectorStore.search(
                            query,
                            topK,
                            minScore,
                            Map.of("tier", tier.name(), "roleFamily", roleFamily.name()))) {
                merged.putIfAbsent(match.id(), match);
            }
        }
        if (merged.size() < topK) {
            for (VectorMatch match :
                    globalVectorStore.search(
                            query, topK * 2, minScore, Map.of("tier", tier.name()))) {
                merged.putIfAbsent(match.id(), match);
            }
        }

        // Prioritize human-verified exemplars over auto-harvested ones (anti-drift guardrail)
        return merged.values().stream()
                .sorted(
                        Comparator.comparingDouble((VectorMatch m) ->
                                        "true".equalsIgnoreCase(m.metadata().get("verified"))
                                                ? m.score()
                                                : m.score() * 0.75)
                                .reversed())
                .limit(topK)
                .toList();
    }

    private RoleFamily resolveRoleFamily(String targetRole, UserRagProfileEntity profile) {
        RoleFamily inferred = RoleFamily.inferFromTargetRole(targetRole);
        if (inferred != RoleFamily.GENERAL) {
            return inferred;
        }
        if (profile != null && profile.getPreferredRoleFamily() != null) {
            return profile.getPreferredRoleFamily();
        }
        return RoleFamily.GENERAL;
    }

    private String formatContext(
            RoleFamily roleFamily,
            UserRagProfileEntity profile,
            List<VectorMatch> topClass,
            List<VectorMatch> poorExamples,
            List<VectorMatch> personalHistory) {
        if (topClass.isEmpty()
                && poorExamples.isEmpty()
                && personalHistory.isEmpty()
                && profile == null) {
            return "";
        }
        List<String> sections = new ArrayList<>();
        sections.add("role_family: " + roleFamily.name());

        if (profile != null) {
            sections.add(
                    "user_personalization: targetSeniority="
                            + profile.getTargetSeniority()
                            + ", strictnessBias="
                            + profile.getStrictnessBias()
                            + ", priorAnalyses="
                            + profile.getAnalysisCount()
                            + ", scoreHistory="
                            + profile.getScoreHistory()
                            + ", recurringWeaknesses="
                            + profile.getRecurringWeaknesses());
        }
        if (!topClass.isEmpty()) {
            sections.add("TOP_CLASS_BENCHMARKS (anchor for 88-96 scores):");
            for (VectorMatch match : topClass) {
                sections.add("- " + match.text());
            }
        }
        if (!poorExamples.isEmpty()) {
            sections.add("POOR_ANTI_PATTERNS (anchor for <=45 scores / high AI slop):");
            for (VectorMatch match : poorExamples) {
                sections.add("- " + match.text());
            }
        }
        if (!personalHistory.isEmpty()) {
            sections.add(
                    "USER_PAST_HISTORY (personalize delta feedback & avoid repeating fixed tips):");
            for (VectorMatch match : personalHistory) {
                sections.add("- " + match.text());
            }
        }

        String joined = String.join("\n", sections);
        int maxChars = Math.max(500, ragProps.getRetrieval().getMaxContextChars());
        if (joined.length() <= maxChars) {
            return joined;
        }
        return joined.substring(0, maxChars).trim();
    }
}
