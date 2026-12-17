package com.techendear.app.rag.seed;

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
import com.techendear.app.rag.repository.ResumeAnnotationRepository;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 10)
public class CuratedExemplarSeeder implements ApplicationListener<ApplicationReadyEvent> {

    private static final String SEED_RESOURCE = "rag/seed-exemplars.json";

    private final RagProps ragProps;
    private final ResumeAnnotationRepository annotationRepository;
    private final VectorStorePort globalVectorStore;
    private final AnnotationPiiRedactor piiRedactor;
    private final JsonMapper jsonMapper;

    public CuratedExemplarSeeder(
            RagProps ragProps,
            ResumeAnnotationRepository annotationRepository,
            @Qualifier("globalExemplarVectorStore") VectorStorePort globalVectorStore,
            AnnotationPiiRedactor piiRedactor,
            JsonMapper jsonMapper) {
        this.ragProps = ragProps;
        this.annotationRepository = annotationRepository;
        this.globalVectorStore = globalVectorStore;
        this.piiRedactor = piiRedactor;
        this.jsonMapper = jsonMapper;
    }

    public record SeedRecord(
            ExemplarTier tier,
            CriterionCategory criterion,
            RoleFamily roleFamily,
            String snippetText,
            String idealRewrite,
            int calibratedScore,
            Integer slopPercentage,
            String rationale) {}

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        seedCuratedExemplars();
    }

    public int seedCuratedExemplars() {
        if (!ragProps.isEnabled() || !ragProps.isSeedOnStartup()) {
            return 0;
        }
        List<SeedRecord> records = loadSeedRecords();
        int seeded = 0;
        for (SeedRecord record : records) {
            String cleanText = piiRedactor.redact(record.snippetText(), null);
            String sha = piiRedactor.sha256Hex(cleanText);
            if (annotationRepository.findByContentSha256AndTier(sha, record.tier()).isPresent()) {
                continue;
            }
            ResumeAnnotationEntity entity = new ResumeAnnotationEntity();
            entity.setTier(record.tier());
            entity.setCriterion(record.criterion());
            entity.setRoleFamily(
                    record.roleFamily() == null ? RoleFamily.GENERAL : record.roleFamily());
            entity.setSource(AnnotationSource.SEED_CURATED);
            entity.setSnippetText(cleanText);
            entity.setIdealRewrite(
                    record.idealRewrite() == null ? "" : record.idealRewrite().trim());
            entity.setCalibratedScore(Math.clamp(record.calibratedScore(), 0, 100));
            entity.setSlopPercentage(record.slopPercentage());
            entity.setRationale(record.rationale());
            entity.setVerified(true);
            entity.setContentSha256(sha);
            entity.setCreatedByUserId("system-seed");
            ResumeAnnotationEntity saved = annotationRepository.save(entity);
            indexQuietly(saved);
            seeded++;
        }
        if (seeded > 0) {
            log.info("Seeded {} curated TOP_CLASS/POOR_ANTI_PATTERN RAG exemplars", seeded);
        }
        return seeded;
    }

    public static VectorChunk toVectorChunk(ResumeAnnotationEntity entity) {
        StringBuilder text = new StringBuilder();
        text.append("[")
                .append(entity.getTier())
                .append(" | ")
                .append(entity.getCriterion())
                .append(" | ")
                .append(entity.getRoleFamily())
                .append(" | score=")
                .append(entity.getCalibratedScore())
                .append("] ")
                .append(entity.getSnippetText());
        if (entity.getRationale() != null && !entity.getRationale().isBlank()) {
            text.append(" | Rationale: ").append(entity.getRationale());
        }
        if (entity.getIdealRewrite() != null && !entity.getIdealRewrite().isBlank()) {
            text.append(" | IdealRewrite: ").append(entity.getIdealRewrite());
        }

        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("annotationId", entity.getAnnotationId());
        meta.put("tier", entity.getTier().name());
        meta.put("criterion", entity.getCriterion().name());
        meta.put("roleFamily", entity.getRoleFamily().name());
        meta.put("source", entity.getSource().name());
        meta.put("verified", String.valueOf(entity.isVerified()));
        meta.put("calibratedScore", String.valueOf(entity.getCalibratedScore()));
        return new VectorChunk(entity.getAnnotationId(), text.toString(), meta);
    }

    private void indexQuietly(ResumeAnnotationEntity entity) {
        try {
            globalVectorStore.upsert(toVectorChunk(entity));
        } catch (RuntimeException ex) {
            log.warn(
                    "ChromaDB unavailable during exemplar seed annotationId={} cause={}",
                    LogSanitizerUtils.sanitizeForLog(entity.getAnnotationId()),
                    LogSanitizerUtils.sanitizeForLog(ex.getClass().getSimpleName()));
        }
    }

    private List<SeedRecord> loadSeedRecords() {
        try (InputStream in = new ClassPathResource(SEED_RESOURCE).getInputStream()) {
            return jsonMapper.readValue(in, new TypeReference<>() {});
        } catch (IOException ex) {
            log.warn("Unable to read seed exemplars from {}: {}", SEED_RESOURCE, ex.getMessage());
            return List.of();
        }
    }
}
