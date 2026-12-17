package com.techendear.app.rag.service.impl;

import com.techendear.app.common.util.LogSanitizerUtils;
import com.techendear.app.core.rag.config.RagProps;
import com.techendear.app.core.rag.model.VectorChunk;
import com.techendear.app.core.rag.port.VectorStorePort;
import com.techendear.app.core.rag.sanitizer.AnnotationPiiRedactor;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.rag.constant.AnnotationSource;
import com.techendear.app.rag.constant.CriterionCategory;
import com.techendear.app.rag.constant.ExemplarTier;
import com.techendear.app.rag.constant.RoleFamily;
import com.techendear.app.rag.model.entity.ResumeAnnotationEntity;
import com.techendear.app.rag.model.entity.UserRagProfileEntity;
import com.techendear.app.rag.model.request.CreateAnnotationRequest;
import com.techendear.app.rag.model.request.ResumeFeedbackRequest;
import com.techendear.app.rag.model.request.UserRagProfileRequest;
import com.techendear.app.rag.model.response.AnnotationListResponse;
import com.techendear.app.rag.model.response.AnnotationResponse;
import com.techendear.app.rag.model.response.RagReindexResponse;
import com.techendear.app.rag.model.response.RagStatsResponse;
import com.techendear.app.rag.model.response.UserRagProfileResponse;
import com.techendear.app.rag.repository.ResumeAnnotationRepository;
import com.techendear.app.rag.repository.UserRagProfileRepository;
import com.techendear.app.rag.seed.CuratedExemplarSeeder;
import com.techendear.app.rag.service.RagKnowledgeService;
import com.techendear.app.rag.service.mapper.RagServiceMapper;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.repository.ResumeJobRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class RagKnowledgeServiceImpl implements RagKnowledgeService {

    private static final Pattern USER_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._@-]{1,64}$");
    private static final Pattern ID_PATTERN = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_ACCEPTED_REWRITES = 15;

    private final RagProps ragProps;
    private final ResumeAnnotationRepository annotationRepository;
    private final UserRagProfileRepository userProfileRepository;
    private final ResumeJobRepository resumeJobRepository;
    private final VectorStorePort globalVectorStore;
    private final VectorStorePort userVectorStore;
    private final AnnotationPiiRedactor piiRedactor;
    private final RagServiceMapper mapper;

    public RagKnowledgeServiceImpl(
            RagProps ragProps,
            ResumeAnnotationRepository annotationRepository,
            UserRagProfileRepository userProfileRepository,
            ResumeJobRepository resumeJobRepository,
            @Qualifier("globalExemplarVectorStore") VectorStorePort globalVectorStore,
            @Qualifier("userPersonalizationVectorStore") VectorStorePort userVectorStore,
            AnnotationPiiRedactor piiRedactor,
            RagServiceMapper mapper) {
        this.ragProps = ragProps;
        this.annotationRepository = annotationRepository;
        this.userProfileRepository = userProfileRepository;
        this.resumeJobRepository = resumeJobRepository;
        this.globalVectorStore = globalVectorStore;
        this.userVectorStore = userVectorStore;
        this.piiRedactor = piiRedactor;
        this.mapper = mapper;
    }

    @Override
    public AnnotationResponse createAnnotation(String userId, CreateAnnotationRequest request) {
        String owner = requireUserId(userId);
        String cleanSnippet = piiRedactor.redact(request.snippetText(), null);
        if (cleanSnippet.isBlank()) {
            throw new AppException(
                    ErrorType.VALIDATION_ERROR, "snippetText is blank after redaction");
        }
        String sha = piiRedactor.sha256Hex(cleanSnippet);
        if (annotationRepository.findByContentSha256AndTier(sha, request.tier()).isPresent()) {
            throw new AppException(
                    ErrorType.CONFLICT_ERROR, "duplicate exemplar already annotated");
        }

        ResumeAnnotationEntity entity = new ResumeAnnotationEntity();
        entity.setTier(request.tier());
        entity.setCriterion(request.criterion());
        entity.setRoleFamily(
                request.roleFamily() == null ? RoleFamily.GENERAL : request.roleFamily());
        entity.setSource(AnnotationSource.HUMAN_ANNOTATED);
        entity.setSnippetText(cleanSnippet);
        entity.setIdealRewrite(
                request.idealRewrite() == null
                        ? ""
                        : piiRedactor.redact(request.idealRewrite(), null));
        entity.setCalibratedScore(Math.clamp(request.calibratedScore(), 0, 100));
        entity.setSlopPercentage(request.slopPercentage());
        entity.setRationale(request.rationale().trim());
        entity.setVerified(true);
        entity.setContentSha256(sha);
        entity.setCreatedByUserId(owner);

        ResumeAnnotationEntity saved = annotationRepository.save(entity);
        upsertGlobalQuietly(saved);
        return mapper.toAnnotationResponse(saved);
    }

    @Override
    public AnnotationListResponse listAnnotations(
            String userId,
            ExemplarTier tier,
            RoleFamily roleFamily,
            Boolean verified,
            int page,
            int size) {
        requireUserId(userId);
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new AppException(ErrorType.VALIDATION_ERROR, "invalid pagination bounds");
        }
        PageRequest pageable = PageRequest.of(page, size);
        Page<ResumeAnnotationEntity> result;
        if (tier != null && roleFamily != null && verified != null) {
            result =
                    annotationRepository.findByTierAndRoleFamilyAndVerifiedOrderByCreatedAtDesc(
                            tier, roleFamily, verified, pageable);
        } else if (tier != null) {
            result = annotationRepository.findByTierOrderByCreatedAtDesc(tier, pageable);
        } else {
            result = annotationRepository.findAllByOrderByCreatedAtDesc(pageable);
        }
        return new AnnotationListResponse(
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages(),
                result.getContent().stream().map(mapper::toAnnotationResponse).toList());
    }

    @Override
    public AnnotationResponse verifyAnnotation(String userId, String annotationId) {
        requireUserId(userId);
        String id = requireId(annotationId, "annotationId");
        ResumeAnnotationEntity entity =
                annotationRepository
                        .findByAnnotationId(id)
                        .orElseThrow(() -> new AppException(ErrorType.ANNOTATION_NOT_FOUND));
        entity.setVerified(true);
        ResumeAnnotationEntity saved = annotationRepository.save(entity);
        upsertGlobalQuietly(saved);
        return mapper.toAnnotationResponse(saved);
    }

    @Override
    public void deleteAnnotation(String userId, String annotationId) {
        requireUserId(userId);
        String id = requireId(annotationId, "annotationId");
        ResumeAnnotationEntity entity =
                annotationRepository
                        .findByAnnotationId(id)
                        .orElseThrow(() -> new AppException(ErrorType.ANNOTATION_NOT_FOUND));
        annotationRepository.delete(entity);
        try {
            globalVectorStore.remove(id);
        } catch (RuntimeException ex) {
            log.warn(
                    "Unable to remove vector from ChromaDB annotationId={}",
                    LogSanitizerUtils.sanitizeForLog(id));
        }
    }

    @Override
    public UserRagProfileResponse submitResumeFeedback(
            String userId, String resumeId, ResumeFeedbackRequest request) {
        String owner = requireUserId(userId);
        String normalizedResumeId = requireId(resumeId, "resumeId");
        ResumeJobEntity job =
                resumeJobRepository
                        .findByResumeId(normalizedResumeId)
                        .orElseThrow(() -> new AppException(ErrorType.RESUME_JOB_NOT_FOUND));
        if (!owner.equals(job.getUserId())) {
            throw new AppException(ErrorType.ACCESS_DENIED);
        }

        UserRagProfileEntity profile = getOrCreateProfile(owner);
        if (request.strictnessAdjustment() != null) {
            profile.setStrictnessBias(
                    Math.clamp(
                            profile.getStrictnessBias() + request.strictnessAdjustment(), -10, 10));
        }
        if (request.acceptedRewrite() != null && !request.acceptedRewrite().isBlank()) {
            List<String> rewrites = new ArrayList<>(profile.getAcceptedRewrites());
            rewrites.add(request.acceptedRewrite().trim());
            if (rewrites.size() > MAX_ACCEPTED_REWRITES) {
                rewrites =
                        rewrites.subList(rewrites.size() - MAX_ACCEPTED_REWRITES, rewrites.size());
            }
            profile.setAcceptedRewrites(rewrites);
            indexUserRewriteQuietly(owner, normalizedResumeId, request.acceptedRewrite().trim());
        }
        UserRagProfileEntity savedProfile = userProfileRepository.save(profile);

        if (request.snippetTier() != null
                && request.snippetText() != null
                && !request.snippetText().isBlank()) {
            String candidateName =
                    job.getExtractedProfile() == null
                            ? null
                            : job.getExtractedProfile().candidateName();
            String cleanSnippet = piiRedactor.redact(request.snippetText(), candidateName);
            String sha = piiRedactor.sha256Hex(cleanSnippet);
            if (!cleanSnippet.isBlank()
                    && annotationRepository
                            .findByContentSha256AndTier(sha, request.snippetTier())
                            .isEmpty()) {
                ResumeAnnotationEntity ann = new ResumeAnnotationEntity();
                ann.setTier(request.snippetTier());
                ann.setCriterion(
                        request.criterion() == null
                                ? CriterionCategory.IMPACT_XYZ
                                : request.criterion());
                ann.setRoleFamily(RoleFamily.inferFromTargetRole(job.getTargetRole()));
                ann.setSource(AnnotationSource.HUMAN_ANNOTATED);
                ann.setSnippetText(cleanSnippet);
                ann.setIdealRewrite(
                        request.acceptedRewrite() == null
                                ? ""
                                : piiRedactor.redact(request.acceptedRewrite(), candidateName));
                int defaultScore = request.snippetTier() == ExemplarTier.TOP_CLASS ? 92 : 35;
                ann.setCalibratedScore(
                        request.calibratedScore() == null
                                ? defaultScore
                                : Math.clamp(request.calibratedScore(), 0, 100));
                ann.setRationale(
                        request.rationale() == null || request.rationale().isBlank()
                                ? "User-verified feedback exemplar from resume "
                                        + normalizedResumeId
                                : request.rationale().trim());
                ann.setVerified(true);
                ann.setContentSha256(sha);
                ann.setCreatedByUserId(owner);
                ann.setSourceResumeId(normalizedResumeId);
                ResumeAnnotationEntity savedAnn = annotationRepository.save(ann);
                upsertGlobalQuietly(savedAnn);
            }
        }

        return mapper.toUserProfileResponse(savedProfile);
    }

    @Override
    public UserRagProfileResponse getUserProfile(String userId) {
        String owner = requireUserId(userId);
        return mapper.toUserProfileResponse(getOrCreateProfile(owner));
    }

    @Override
    public UserRagProfileResponse updateUserProfile(String userId, UserRagProfileRequest request) {
        String owner = requireUserId(userId);
        UserRagProfileEntity profile = getOrCreateProfile(owner);
        if (request.preferredRoleFamily() != null) {
            profile.setPreferredRoleFamily(request.preferredRoleFamily());
        }
        if (request.targetSeniority() != null && !request.targetSeniority().isBlank()) {
            profile.setTargetSeniority(request.targetSeniority().trim().toUpperCase(Locale.ROOT));
        }
        if (request.strictnessBias() != null) {
            profile.setStrictnessBias(Math.clamp(request.strictnessBias(), -10, 10));
        }
        return mapper.toUserProfileResponse(userProfileRepository.save(profile));
    }

    @Override
    public RagReindexResponse reindexChromaFromMongo(String userId) {
        requireUserId(userId);
        globalVectorStore.removeAll();
        userVectorStore.removeAll();

        int globalIndexed = 0;
        for (ResumeAnnotationEntity annotation : annotationRepository.findAll()) {
            globalVectorStore.upsert(CuratedExemplarSeeder.toVectorChunk(annotation));
            globalIndexed++;
        }

        int userIndexed = 0;
        for (UserRagProfileEntity profile : userProfileRepository.findAll()) {
            for (int i = 0; i < profile.getAcceptedRewrites().size(); i++) {
                String rewrite = profile.getAcceptedRewrites().get(i);
                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("userId", profile.getUserId());
                meta.put("kind", "ACCEPTED_REWRITE");
                userVectorStore.upsert(
                        new VectorChunk(
                                "REWRITE-" + profile.getUserId() + "-" + i,
                                "Accepted user rewrite ("
                                        + profile.getTargetSeniority()
                                        + "): "
                                        + rewrite,
                                meta));
                userIndexed++;
            }
        }

        return new RagReindexResponse(globalIndexed, userIndexed, globalVectorStore.isHealthy());
    }

    @Override
    public RagStatsResponse getStats(String userId) {
        requireUserId(userId);
        return new RagStatsResponse(
                ragProps.isEnabled(),
                globalVectorStore.isHealthy(),
                annotationRepository.count(),
                annotationRepository.countByTier(ExemplarTier.TOP_CLASS),
                annotationRepository.countByTier(ExemplarTier.POOR_ANTI_PATTERN),
                annotationRepository.countByVerified(true),
                annotationRepository.countBySource(AnnotationSource.AUTO_HARVESTED),
                userProfileRepository.count());
    }

    private UserRagProfileEntity getOrCreateProfile(String userId) {
        return userProfileRepository
                .findByUserId(userId)
                .orElseGet(() -> {
                    UserRagProfileEntity created = new UserRagProfileEntity();
                    created.setUserId(userId);
                    return userProfileRepository.save(created);
                });
    }

    private void upsertGlobalQuietly(ResumeAnnotationEntity entity) {
        try {
            globalVectorStore.upsert(CuratedExemplarSeeder.toVectorChunk(entity));
        } catch (RuntimeException ex) {
            log.warn(
                    "ChromaDB unavailable during upsert annotationId={}",
                    LogSanitizerUtils.sanitizeForLog(entity.getAnnotationId()));
        }
    }

    private void indexUserRewriteQuietly(String userId, String resumeId, String rewrite) {
        try {
            Map<String, String> meta = new LinkedHashMap<>();
            meta.put("userId", userId);
            meta.put("resumeId", resumeId);
            meta.put("kind", "ACCEPTED_REWRITE");
            userVectorStore.upsert(
                    new VectorChunk(
                            "FEEDBACK-"
                                    + resumeId
                                    + "-"
                                    + piiRedactor.sha256Hex(rewrite).substring(0, 8),
                            "User-accepted strong rewrite: " + rewrite,
                            meta));
        } catch (RuntimeException ex) {
            log.warn(
                    "ChromaDB unavailable during user feedback upsert resumeId={}",
                    LogSanitizerUtils.sanitizeForLog(resumeId));
        }
    }

    private static String requireUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new AppException(ErrorType.MISSING_USER_HEADER);
        }
        String trimmed = userId.trim();
        if (!USER_ID_PATTERN.matcher(trimmed).matches()) {
            throw new AppException(ErrorType.VALIDATION_ERROR, "invalid X-User-Id format");
        }
        return trimmed;
    }

    private static String requireId(String rawId, String fieldName) {
        String trimmed = rawId == null ? "" : rawId.trim();
        if (!ID_PATTERN.matcher(trimmed).matches()) {
            throw new AppException(ErrorType.VALIDATION_ERROR, "invalid " + fieldName + " format");
        }
        return trimmed;
    }
}
