package com.techendear.app.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.techendear.app.core.rag.chunker.ResumeTextChunker;
import com.techendear.app.core.rag.config.LangChain4jRagConfig;
import com.techendear.app.core.rag.config.RagProps;
import com.techendear.app.core.rag.model.VectorChunk;
import com.techendear.app.core.rag.model.VectorMatch;
import com.techendear.app.core.rag.port.LangChain4jVectorStoreAdapter;
import com.techendear.app.core.rag.port.VectorStorePort;
import com.techendear.app.core.rag.sanitizer.AnnotationPiiRedactor;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.rag.constant.AnnotationSource;
import com.techendear.app.rag.constant.CriterionCategory;
import com.techendear.app.rag.constant.ExemplarTier;
import com.techendear.app.rag.constant.RoleFamily;
import com.techendear.app.rag.harvester.ExemplarHarvester;
import com.techendear.app.rag.model.entity.ResumeAnnotationEntity;
import com.techendear.app.rag.model.entity.UserRagProfileEntity;
import com.techendear.app.rag.model.request.CreateAnnotationRequest;
import com.techendear.app.rag.model.request.ResumeFeedbackRequest;
import com.techendear.app.rag.model.request.UserRagProfileRequest;
import com.techendear.app.rag.repository.ResumeAnnotationRepository;
import com.techendear.app.rag.repository.UserRagProfileRepository;
import com.techendear.app.rag.retriever.ResumeRagRetriever;
import com.techendear.app.rag.service.impl.RagKnowledgeServiceImpl;
import com.techendear.app.rag.service.mapper.RagServiceMapper;
import com.techendear.app.resume.constant.HiringVerdict;
import com.techendear.app.resume.constant.OptimizationPriority;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.model.response.AiSlopAnalysis;
import com.techendear.app.resume.model.response.ExtractedResumeProfile;
import com.techendear.app.resume.model.response.OptimizationArea;
import com.techendear.app.resume.repository.ResumeJobRepository;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

class RagUnitTest {

    private static final EmbeddingModel SHARED_MODEL = new AllMiniLmL6V2QuantizedEmbeddingModel();

    @Test
    void piiRedactorChunkerAndRoleFamilyCoverAllBranches() {
        AnnotationPiiRedactor redactor = new AnnotationPiiRedactor();
        assertThat(redactor.redact(null, "Jane Doe")).isEmpty();
        String redacted =
                redactor.redact(
                        "Jane Doe | jane.doe@example.com | +1 555-010-1234 | https://github.com/janedoe Built Kafka.",
                        "Jane Doe");
        assertThat(redacted)
                .contains(
                        "[REDACTED_CANDIDATE]",
                        "[REDACTED_EMAIL]",
                        "[REDACTED_PHONE]",
                        "[REDACTED_URL]",
                        "Built Kafka.")
                .doesNotContain("jane.doe@example.com", "555-010-1234", "github.com/janedoe");
        assertThat(redactor.sha256Hex("hello")).hasSize(64);

        ResumeTextChunker chunker = new ResumeTextChunker();
        assertThat(chunker.split("  ")).isEmpty();
        assertThat(chunker.split("Java Spring Boot Kafka. ".repeat(40))).hasSizeGreaterThan(1);

        assertThat(RoleFamily.inferFromTargetRole(null)).isEqualTo(RoleFamily.GENERAL);
        assertThat(RoleFamily.inferFromTargetRole("Staff Engineer"))
                .isEqualTo(RoleFamily.STAFF_ENGINEER);
        assertThat(RoleFamily.inferFromTargetRole("Java Backend Developer"))
                .isEqualTo(RoleFamily.BACKEND);
        assertThat(RoleFamily.inferFromTargetRole("React Frontend Engineer"))
                .isEqualTo(RoleFamily.FRONTEND);
        assertThat(RoleFamily.inferFromTargetRole("ML Data Scientist"))
                .isEqualTo(RoleFamily.DATA_ML);
        assertThat(RoleFamily.inferFromTargetRole("Cloud SRE DevOps"))
                .isEqualTo(RoleFamily.DEVOPS_SRE);
        assertThat(RoleFamily.inferFromTargetRole("Product Manager")).isEqualTo(RoleFamily.GENERAL);
    }

    @Test
    void vectorStoreAdapterSupportsUpsertFilteredSearchRemoveAndErrorWrapping() {
        InMemoryEmbeddingStore<dev.langchain4j.data.segment.TextSegment> backing =
                new InMemoryEmbeddingStore<>();
        LangChain4jVectorStoreAdapter adapter =
                new LangChain4jVectorStoreAdapter(SHARED_MODEL, () -> backing, () -> true);

        assertThat(adapter.isHealthy()).isTrue();
        adapter.upsert(null);
        adapter.upsert(new VectorChunk("skip", "   ", Map.of()));
        assertThat(adapter.search("", 5, 0.5, Map.of())).isEmpty();

        adapter.upsert(
                new VectorChunk(
                        "ANN-1",
                        "Reduced Kafka p99 latency from 800ms to 100ms for 3M users",
                        Map.of("tier", "TOP_CLASS", "roleFamily", "BACKEND", "verified", "true")));
        adapter.upsert(
                new VectorChunk(
                        "ANN-2",
                        "Responsible for various tasks in a fast-paced environment",
                        Map.of(
                                "tier",
                                "POOR_ANTI_PATTERN",
                                "roleFamily",
                                "BACKEND",
                                "verified",
                                "true")));

        List<VectorMatch> topHits =
                adapter.search("Kafka latency optimization", 3, 0.3, Map.of("tier", "TOP_CLASS"));
        assertThat(topHits).hasSize(1);
        assertThat(topHits.getFirst().id()).isEqualTo("ANN-1");

        adapter.remove("ANN-1");
        adapter.remove("");
        adapter.removeAll();
        assertThat(adapter.search("Kafka", 3, 0.1, Map.of())).isEmpty();

        LangChain4jVectorStoreAdapter broken =
                new LangChain4jVectorStoreAdapter(
                        SHARED_MODEL,
                        () -> {
                            throw new IllegalStateException("chroma down");
                        },
                        () -> {
                            throw new IllegalStateException("probe failed");
                        });
        assertThat(broken.isHealthy()).isFalse();
        assertThatThrownBy(() -> broken.upsert(new VectorChunk("1", "valid text", Map.of())))
                .isInstanceOf(ServerException.class)
                .extracting(ex -> ((ServerException) ex).getErrorType())
                .isEqualTo(ErrorType.RAG_STORE_ERROR);
        assertThatThrownBy(() -> broken.search("q", 2, 0.5, Map.of()))
                .isInstanceOf(ServerException.class);
        assertThatThrownBy(() -> broken.remove("1")).isInstanceOf(ServerException.class);
        assertThatThrownBy(broken::removeAll).isInstanceOf(ServerException.class);

        LangChain4jRagConfig cfg = new LangChain4jRagConfig();
        RagProps props = new RagProps();
        props.getEmbedding().setProvider("ollama");
        assertThat(cfg.embeddingModel(props)).isNotNull();
        props.getEmbedding().setProvider("in-process");
        assertThat(cfg.embeddingModel(props)).isNotNull();
        assertThat(cfg.globalExemplarVectorStore(SHARED_MODEL, props)).isNotNull();
        assertThat(cfg.userPersonalizationVectorStore(SHARED_MODEL, props)).isNotNull();
    }

    @Test
    void retrieverEnforcesVerifiedPriorityUserFilterAndGracefulDegradation() {
        RagProps props = new RagProps();
        props.getRetrieval().setMaxContextChars(600);
        VectorStorePort globalStore = mock(VectorStorePort.class);
        VectorStorePort userStore = mock(VectorStorePort.class);
        UserRagProfileRepository profileRepo = mock(UserRagProfileRepository.class);

        ResumeRagRetriever retriever =
                new ResumeRagRetriever(props, globalStore, userStore, profileRepo);

        // Disabled mode
        props.setEnabled(false);
        assertThat(
                        retriever
                                .retrieveCalibrationContext("u1", "Staff", "resume")
                                .telemetry()
                                .enabled())
                .isFalse();
        props.setEnabled(true);

        UserRagProfileEntity profile = new UserRagProfileEntity();
        profile.setUserId("u1");
        profile.setPreferredRoleFamily(RoleFamily.STAFF_ENGINEER);
        profile.setTargetSeniority("STAFF");
        profile.setScoreHistory(List.of(72, 81));
        profile.setRecurringWeaknesses(List.of("Add XYZ numbers"));
        when(profileRepo.findByUserId("u1")).thenReturn(Optional.of(profile));

        when(globalStore.search(anyString(), anyInt(), anyDouble(), anyMap()))
                .thenReturn(
                        List.of(
                                new VectorMatch(
                                        "A1",
                                        0.85,
                                        "Unverified example " + "x".repeat(250),
                                        Map.of("verified", "false")),
                                new VectorMatch(
                                        "A2",
                                        0.82,
                                        "Verified benchmark " + "y".repeat(250),
                                        Map.of("verified", "true"))));
        when(userStore.search(anyString(), anyInt(), anyDouble(), eq(Map.of("userId", "u1"))))
                .thenReturn(
                        List.of(
                                new VectorMatch(
                                        "U1",
                                        0.78,
                                        "Prior resume score 81",
                                        Map.of("userId", "u1"))));

        var result = retriever.retrieveCalibrationContext("u1", "Staff Engineer", "Java Kafka");
        assertThat(result.telemetry().degraded()).isFalse();
        assertThat(result.telemetry().topClassMatches()).isGreaterThanOrEqualTo(1);
        assertThat(result.telemetry().personalHistoryMatches()).isEqualTo(1);
        assertThat(result.calibrationContext().length()).isLessThanOrEqualTo(600);

        // Chroma failure degrades gracefully
        when(globalStore.search(anyString(), anyInt(), anyDouble(), anyMap()))
                .thenThrow(new ServerException(ErrorType.RAG_STORE_ERROR));
        var degraded = retriever.retrieveCalibrationContext("u1", "Staff Engineer", "Java Kafka");
        assertThat(degraded.telemetry().degraded()).isTrue();
    }

    @Test
    void harvesterUpdatesUserMemoryAndAutoHarvestsTopAndPoorExemplars() {
        RagProps props = new RagProps();
        ResumeAnnotationRepository annRepo = mock(ResumeAnnotationRepository.class);
        UserRagProfileRepository profileRepo = mock(UserRagProfileRepository.class);
        VectorStorePort globalStore = mock(VectorStorePort.class);
        VectorStorePort userStore = mock(VectorStorePort.class);
        AnnotationPiiRedactor redactor = new AnnotationPiiRedactor();

        ExemplarHarvester harvester =
                new ExemplarHarvester(
                        props, annRepo, profileRepo, globalStore, userStore, redactor);

        when(profileRepo.findByUserId("u1")).thenReturn(Optional.empty());
        when(profileRepo.save(any(UserRagProfileEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(annRepo.countByTierAndRoleFamilyAndSource(
                        any(), any(), eq(AnnotationSource.AUTO_HARVESTED)))
                .thenReturn(0L);
        when(annRepo.findByContentSha256AndTier(anyString(), any())).thenReturn(Optional.empty());
        when(annRepo.save(any(ResumeAnnotationEntity.class)))
                .thenAnswer(inv -> {
                    ResumeAnnotationEntity e = inv.getArgument(0);
                    e.setAnnotationId("ANN-AUTO-1");
                    return e;
                });

        ResumeJobEntity topJob = new ResumeJobEntity();
        topJob.setResumeId("RES-TOP");
        topJob.setUserId("u1");
        topJob.setTargetRole("Staff Backend Engineer");
        topJob.setOverallScore(92);
        topJob.setVerdict(HiringVerdict.STRONG_HIRE_SIGNAL);
        topJob.setAiSlop(new AiSlopAnalysis(8, List.of(), "Natural", "Keep it up."));
        topJob.setExtractedProfile(
                new ExtractedResumeProfile(
                        "Jane Doe",
                        "Staff Engineer",
                        9,
                        List.of("Java"),
                        List.of(
                                "Jane Doe reduced p99 latency from 800ms to 110ms for jane@example.com"),
                        List.of(),
                        "Tip"));
        topJob.setOptimizationAreas(
                List.of(
                        new OptimizationArea(
                                OptimizationPriority.P1_HIGH,
                                "Traceability",
                                "Back Terraform with bullet",
                                "",
                                "",
                                4,
                                "Add bullet")));

        harvester.harvestFromCompletedJob(topJob);
        verify(profileRepo).save(any(UserRagProfileEntity.class));
        verify(userStore).upsert(any(VectorChunk.class));
        verify(globalStore).upsert(any(VectorChunk.class));

        // Poor / high-slop resume harvests POOR_ANTI_PATTERN
        ResumeJobEntity poorJob = new ResumeJobEntity();
        poorJob.setResumeId("RES-POOR");
        poorJob.setUserId("u1");
        poorJob.setTargetRole("Backend Engineer");
        poorJob.setOverallScore(40);
        poorJob.setVerdict(HiringVerdict.REJECT_LIKELY);
        poorJob.setAiSlop(new AiSlopAnalysis(70, List.of("spearheaded"), "Generic", "Rewrite."));
        poorJob.setOptimizationAreas(
                List.of(
                        new OptimizationArea(
                                OptimizationPriority.P0_CRITICAL,
                                "AI Slop",
                                "Generic filler",
                                "Results-driven visionary who spearheaded various projects seamlessly",
                                "Built Java service handling 500k daily requests",
                                15,
                                "Rewrite concretely")));
        harvester.harvestFromCompletedJob(poorJob);
        verify(annRepo, org.mockito.Mockito.times(2)).save(any(ResumeAnnotationEntity.class));

        // Null / disabled skip cleanly
        harvester.harvestFromCompletedJob(null);
        props.setEnabled(false);
        harvester.harvestFromCompletedJob(topJob);
    }

    @Test
    void ragKnowledgeServiceCoversCrudFeedbackProfileReindexAndErrorPaths() {
        RagProps props = new RagProps();
        ResumeAnnotationRepository annRepo = mock(ResumeAnnotationRepository.class);
        UserRagProfileRepository profileRepo = mock(UserRagProfileRepository.class);
        ResumeJobRepository jobRepo = mock(ResumeJobRepository.class);
        VectorStorePort globalStore = mock(VectorStorePort.class);
        VectorStorePort userStore = mock(VectorStorePort.class);
        RagServiceMapper mapper = Mappers.getMapper(RagServiceMapper.class);
        assertThat(mapper.mapperType()).isNotNull();

        RagKnowledgeServiceImpl service =
                new RagKnowledgeServiceImpl(
                        props,
                        annRepo,
                        profileRepo,
                        jobRepo,
                        globalStore,
                        userStore,
                        new AnnotationPiiRedactor(),
                        mapper);

        when(annRepo.findByContentSha256AndTier(anyString(), any())).thenReturn(Optional.empty());
        when(annRepo.save(any(ResumeAnnotationEntity.class)))
                .thenAnswer(inv -> {
                    ResumeAnnotationEntity e = inv.getArgument(0);
                    if (e.getAnnotationId() == null) {
                        e.setAnnotationId("ANN-0001");
                    }
                    return e;
                });

        CreateAnnotationRequest createReq =
                new CreateAnnotationRequest(
                        ExemplarTier.TOP_CLASS,
                        CriterionCategory.IMPACT_XYZ,
                        RoleFamily.STAFF_ENGINEER,
                        "Cut checkout latency from 800ms to 120ms for 3M users",
                        "",
                        94,
                        5,
                        "Strong XYZ metric");
        var created = service.createAnnotation("u1", createReq);
        assertThat(created.annotationId()).isEqualTo("ANN-0001");
        assertThat(created.verified()).isTrue();

        // Duplicate throws 409 CONFLICT_ERROR
        when(annRepo.findByContentSha256AndTier(anyString(), eq(ExemplarTier.TOP_CLASS)))
                .thenReturn(Optional.of(new ResumeAnnotationEntity()));
        assertThatThrownBy(() -> service.createAnnotation("u1", createReq))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.CONFLICT_ERROR);

        // List branches & invalid pagination
        when(annRepo.findAllByOrderByCreatedAtDesc(any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(annRepo.findByTierOrderByCreatedAtDesc(
                        eq(ExemplarTier.TOP_CLASS), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(annRepo.findByTierAndRoleFamilyAndVerifiedOrderByCreatedAtDesc(
                        eq(ExemplarTier.TOP_CLASS),
                        eq(RoleFamily.BACKEND),
                        eq(true),
                        any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        assertThat(service.listAnnotations("u1", null, null, null, 0, 10).annotations()).isEmpty();
        assertThat(
                        service.listAnnotations("u1", ExemplarTier.TOP_CLASS, null, null, 0, 10)
                                .annotations())
                .isEmpty();
        assertThat(
                        service.listAnnotations(
                                        "u1",
                                        ExemplarTier.TOP_CLASS,
                                        RoleFamily.BACKEND,
                                        true,
                                        0,
                                        10)
                                .annotations())
                .isEmpty();
        assertThatThrownBy(() -> service.listAnnotations("u1", null, null, null, -1, 10))
                .isInstanceOf(AppException.class);

        // Verify & Delete + Not Found
        ResumeAnnotationEntity existing = new ResumeAnnotationEntity();
        existing.setAnnotationId("ANN-0001");
        existing.setTier(ExemplarTier.TOP_CLASS);
        existing.setCriterion(CriterionCategory.ATS);
        existing.setRoleFamily(RoleFamily.GENERAL);
        existing.setSource(AnnotationSource.AUTO_HARVESTED);
        existing.setSnippetText("Clean single column layout");
        when(annRepo.findByAnnotationId("ANN-0001")).thenReturn(Optional.of(existing));
        assertThat(service.verifyAnnotation("u1", "ANN-0001").verified()).isTrue();

        doThrow(new RuntimeException("chroma offline")).when(globalStore).remove("ANN-0001");
        service.deleteAnnotation("u1", "ANN-0001");
        verify(annRepo).delete(existing);

        when(annRepo.findByAnnotationId("ANN-404")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.verifyAnnotation("u1", "ANN-404"))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.ANNOTATION_NOT_FOUND);

        // Feedback owner isolation & happy path
        ResumeJobEntity job = new ResumeJobEntity();
        job.setResumeId("RES-1");
        job.setUserId("u1");
        job.setTargetRole("Staff Engineer");
        when(jobRepo.findByResumeId("RES-1")).thenReturn(Optional.of(job));
        when(profileRepo.findByUserId("u1")).thenReturn(Optional.empty());
        when(profileRepo.save(any(UserRagProfileEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(annRepo.findByContentSha256AndTier(anyString(), eq(ExemplarTier.POOR_ANTI_PATTERN)))
                .thenReturn(Optional.empty());

        ResumeFeedbackRequest fb =
                new ResumeFeedbackRequest(
                        5,
                        2,
                        ExemplarTier.POOR_ANTI_PATTERN,
                        CriterionCategory.AI_SLOP,
                        "Worked on various projects dynamically",
                        "Owned payment ledger handling 1,500 TPS at 99.99% SLA",
                        35,
                        "Too vague");
        assertThatThrownBy(() -> service.submitResumeFeedback("other", "RES-1", fb))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.ACCESS_DENIED);

        var updatedProfile = service.submitResumeFeedback("u1", "RES-1", fb);
        assertThat(updatedProfile.strictnessBias()).isEqualTo(2);
        assertThat(updatedProfile.acceptedRewrites()).hasSize(1);

        // Profile update, stats, reindex
        var patched =
                service.updateUserProfile(
                        "u1", new UserRagProfileRequest(RoleFamily.BACKEND, "staff", -3));
        assertThat(patched.targetSeniority()).isEqualTo("STAFF");
        assertThat(patched.strictnessBias()).isEqualTo(-3);

        UserRagProfileEntity storedProfile = new UserRagProfileEntity();
        storedProfile.setUserId("u1");
        storedProfile.setAcceptedRewrites(List.of("Rewrote bullet"));
        when(annRepo.findAll()).thenReturn(List.of(existing));
        when(profileRepo.findAll()).thenReturn(List.of(storedProfile));
        when(globalStore.isHealthy()).thenReturn(true);
        var reindexed = service.reindexChromaFromMongo("u1");
        assertThat(reindexed.globalAnnotationsIndexed()).isEqualTo(1);
        assertThat(reindexed.userMemoriesIndexed()).isEqualTo(1);
        assertThat(service.getStats("u1").chromaHealthy()).isTrue();
    }
}
