package com.techendear.app.rag.harvester;

import com.techendear.app.common.util.LogSanitizerUtils;
import com.techendear.app.core.rag.config.RagProps;
import com.techendear.app.core.rag.model.VectorChunk;
import com.techendear.app.core.rag.port.VectorStorePort;
import com.techendear.app.core.rag.sanitizer.AnnotationPiiRedactor;
import com.techendear.app.rag.constant.AnnotationSource;
import com.techendear.app.rag.constant.CriterionCategory;
import com.techendear.app.rag.constant.ExemplarTier;
import com.techendear.app.rag.constant.RoleFamily;
import com.techendear.app.rag.model.entity.ResumeAnnotationEntity;
import com.techendear.app.rag.model.entity.UserRagProfileEntity;
import com.techendear.app.rag.repository.ResumeAnnotationRepository;
import com.techendear.app.rag.repository.UserRagProfileRepository;
import com.techendear.app.rag.seed.CuratedExemplarSeeder;
import com.techendear.app.resume.constant.OptimizationPriority;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.model.response.OptimizationArea;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Continuous-learning post-analysis hook: updates per-user personalization memory and safely
 * auto-harvests PII-redacted, deduplicated, quota-bounded TOP_CLASS / POOR_ANTI_PATTERN exemplars.
 */
@Slf4j
@Component
public class ExemplarHarvester {

    private static final int TOP_CLASS_SCORE_THRESHOLD = 88;
    private static final int TOP_CLASS_MAX_SLOP = 15;
    private static final int POOR_SCORE_THRESHOLD = 45;
    private static final int POOR_SLOP_THRESHOLD = 55;
    private static final int MAX_SCORE_HISTORY = 10;
    private static final int MAX_RECURRING_WEAKNESSES = 8;

    private final RagProps ragProps;
    private final ResumeAnnotationRepository annotationRepository;
    private final UserRagProfileRepository userProfileRepository;
    private final VectorStorePort globalVectorStore;
    private final VectorStorePort userVectorStore;
    private final AnnotationPiiRedactor piiRedactor;

    public ExemplarHarvester(
            RagProps ragProps,
            ResumeAnnotationRepository annotationRepository,
            UserRagProfileRepository userProfileRepository,
            @Qualifier("globalExemplarVectorStore") VectorStorePort globalVectorStore,
            @Qualifier("userPersonalizationVectorStore") VectorStorePort userVectorStore,
            AnnotationPiiRedactor piiRedactor) {
        this.ragProps = ragProps;
        this.annotationRepository = annotationRepository;
        this.userProfileRepository = userProfileRepository;
        this.globalVectorStore = globalVectorStore;
        this.userVectorStore = userVectorStore;
        this.piiRedactor = piiRedactor;
    }

    public void harvestFromCompletedJob(ResumeJobEntity job) {
        if (!ragProps.isEnabled() || job == null || job.getOverallScore() == null) {
            return;
        }
        try {
            updateUserPersonalization(job);
            if (ragProps.isAutoHarvestEnabled()) {
                harvestGlobalExemplars(job);
            }
        } catch (RuntimeException ex) {
            log.warn(
                    "Continuous RAG harvest skipped safely resumeId={} cause={}",
                    LogSanitizerUtils.sanitizeForLog(job.getResumeId()),
                    LogSanitizerUtils.sanitizeForLog(ex.getClass().getSimpleName()));
        }
    }

    private void updateUserPersonalization(ResumeJobEntity job) {
        if (job.getUserId() == null || job.getUserId().isBlank()) {
            return;
        }
        UserRagProfileEntity profile =
                userProfileRepository
                        .findByUserId(job.getUserId())
                        .orElseGet(() -> {
                            UserRagProfileEntity created = new UserRagProfileEntity();
                            created.setUserId(job.getUserId());
                            return created;
                        });

        RoleFamily inferredRole = RoleFamily.inferFromTargetRole(job.getTargetRole());
        if (inferredRole != RoleFamily.GENERAL) {
            profile.setPreferredRoleFamily(inferredRole);
        }
        profile.setAnalysisCount(profile.getAnalysisCount() + 1);

        List<Integer> history = new ArrayList<>(profile.getScoreHistory());
        history.add(job.getOverallScore());
        if (history.size() > MAX_SCORE_HISTORY) {
            history = history.subList(history.size() - MAX_SCORE_HISTORY, history.size());
        }
        profile.setScoreHistory(history);

        Set<String> weaknesses = new LinkedHashSet<>(profile.getRecurringWeaknesses());
        for (OptimizationArea area : job.getOptimizationAreas()) {
            if (area.priority() == OptimizationPriority.P0_CRITICAL
                    || area.priority() == OptimizationPriority.P1_HIGH) {
                weaknesses.add(area.area() + ": " + area.issue());
            }
        }
        profile.setRecurringWeaknesses(
                weaknesses.stream().limit(MAX_RECURRING_WEAKNESSES).toList());
        userProfileRepository.save(profile);

        String memoryText =
                "Resume "
                        + job.getResumeId()
                        + " (role="
                        + (job.getTargetRole() == null ? "General" : job.getTargetRole())
                        + ", score="
                        + job.getOverallScore()
                        + ", verdict="
                        + job.getVerdict()
                        + "). Top focus areas: "
                        + String.join("; ", profile.getRecurringWeaknesses());
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("userId", job.getUserId());
        meta.put("resumeId", job.getResumeId());
        meta.put("kind", "ANALYSIS_HISTORY");
        meta.put("score", String.valueOf(job.getOverallScore()));
        try {
            userVectorStore.upsert(new VectorChunk("USER-" + job.getResumeId(), memoryText, meta));
        } catch (RuntimeException ex) {
            log.warn(
                    "Unable to index user personalization memory resumeId={} cause={}",
                    LogSanitizerUtils.sanitizeForLog(job.getResumeId()),
                    LogSanitizerUtils.sanitizeForLog(ex.getClass().getSimpleName()));
        }
    }

    private void harvestGlobalExemplars(ResumeJobEntity job) {
        RoleFamily roleFamily = RoleFamily.inferFromTargetRole(job.getTargetRole());
        String candidateName =
                job.getExtractedProfile() == null
                        ? null
                        : job.getExtractedProfile().candidateName();
        int score = job.getOverallScore();
        int slop = job.getAiSlop() == null ? 0 : job.getAiSlop().slopPercentage();

        if (score >= TOP_CLASS_SCORE_THRESHOLD
                && slop <= TOP_CLASS_MAX_SLOP
                && job.getExtractedProfile() != null
                && !job.getExtractedProfile().experienceHighlights().isEmpty()) {
            String highlight = job.getExtractedProfile().experienceHighlights().getFirst();
            persistAutoExemplar(
                    ExemplarTier.TOP_CLASS,
                    CriterionCategory.IMPACT_XYZ,
                    roleFamily,
                    highlight,
                    "",
                    score,
                    slop,
                    "Auto-harvested high-impact highlight from top-scoring resume.",
                    candidateName,
                    job);
        }

        if (score <= POOR_SCORE_THRESHOLD || slop >= POOR_SLOP_THRESHOLD) {
            job.getOptimizationAreas().stream()
                    .filter(area -> area.beforeSnippet() != null && !area.beforeSnippet().isBlank())
                    .findFirst()
                    .ifPresent(area ->
                            persistAutoExemplar(
                                    ExemplarTier.POOR_ANTI_PATTERN,
                                    slop >= POOR_SLOP_THRESHOLD
                                            ? CriterionCategory.AI_SLOP
                                            : CriterionCategory.IMPACT_XYZ,
                                    roleFamily,
                                    area.beforeSnippet(),
                                    area.suggestedAfterSnippet(),
                                    score,
                                    slop,
                                    area.issue(),
                                    candidateName,
                                    job));
        }
    }

    private void persistAutoExemplar(
            ExemplarTier tier,
            CriterionCategory criterion,
            RoleFamily roleFamily,
            String rawSnippet,
            String rawRewrite,
            int calibratedScore,
            int slopPercentage,
            String rationale,
            String candidateName,
            ResumeJobEntity job) {
        long existingCount =
                annotationRepository.countByTierAndRoleFamilyAndSource(
                        tier, roleFamily, AnnotationSource.AUTO_HARVESTED);
        if (existingCount >= ragProps.getMaxAutoHarvestedPerRoleTier()) {
            return;
        }
        String cleanSnippet = piiRedactor.redact(rawSnippet, candidateName);
        if (cleanSnippet.length() < 20) {
            return;
        }
        String sha = piiRedactor.sha256Hex(cleanSnippet);
        if (annotationRepository.findByContentSha256AndTier(sha, tier).isPresent()) {
            return;
        }

        ResumeAnnotationEntity entity = new ResumeAnnotationEntity();
        entity.setTier(tier);
        entity.setCriterion(criterion);
        entity.setRoleFamily(roleFamily);
        entity.setSource(AnnotationSource.AUTO_HARVESTED);
        entity.setSnippetText(cleanSnippet);
        entity.setIdealRewrite(
                rawRewrite == null ? "" : piiRedactor.redact(rawRewrite, candidateName));
        entity.setCalibratedScore(Math.clamp(calibratedScore, 0, 100));
        entity.setSlopPercentage(Math.clamp(slopPercentage, 0, 100));
        entity.setRationale(rationale);
        entity.setVerified(false);
        entity.setContentSha256(sha);
        entity.setCreatedByUserId(job.getUserId());
        entity.setSourceResumeId(job.getResumeId());

        ResumeAnnotationEntity saved = annotationRepository.save(entity);
        try {
            globalVectorStore.upsert(CuratedExemplarSeeder.toVectorChunk(saved));
        } catch (RuntimeException ex) {
            log.warn(
                    "Unable to upsert harvested exemplar to ChromaDB annotationId={}",
                    LogSanitizerUtils.sanitizeForLog(saved.getAnnotationId()));
        }
    }
}
