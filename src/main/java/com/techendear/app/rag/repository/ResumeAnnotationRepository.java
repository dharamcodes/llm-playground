package com.techendear.app.rag.repository;

import com.techendear.app.rag.constant.AnnotationSource;
import com.techendear.app.rag.constant.ExemplarTier;
import com.techendear.app.rag.constant.RoleFamily;
import com.techendear.app.rag.model.entity.ResumeAnnotationEntity;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ResumeAnnotationRepository
        extends MongoRepository<ResumeAnnotationEntity, String> {

    Optional<ResumeAnnotationEntity> findByAnnotationId(String annotationId);

    Optional<ResumeAnnotationEntity> findByContentSha256AndTier(
            String contentSha256, ExemplarTier tier);

    Page<ResumeAnnotationEntity> findByTierAndRoleFamilyAndVerifiedOrderByCreatedAtDesc(
            ExemplarTier tier, RoleFamily roleFamily, boolean verified, Pageable pageable);

    Page<ResumeAnnotationEntity> findByTierOrderByCreatedAtDesc(
            ExemplarTier tier, Pageable pageable);

    Page<ResumeAnnotationEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);

    long countByTier(ExemplarTier tier);

    long countByVerified(boolean verified);

    long countBySource(AnnotationSource source);

    long countByTierAndRoleFamilyAndSource(
            ExemplarTier tier, RoleFamily roleFamily, AnnotationSource source);
}
