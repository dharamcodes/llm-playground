package com.techendear.app.resume.repository;

import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ResumeJobRepository extends MongoRepository<ResumeJobEntity, String> {

    /** Backed by index {@code uniq_resume_id}. */
    Optional<ResumeJobEntity> findByResumeId(String resumeId);

    /** Backed by ESR index {@code idx_user_hash_created}. */
    Optional<ResumeJobEntity> findFirstByUserIdAndContentSha256OrderByCreatedAtDesc(
            String userId, String contentSha256);

    /** Backed by ESR index {@code idx_user_created}. */
    Page<ResumeJobEntity> findByUserIdOrderByCreatedAtDesc(String userId, Pageable pageable);

    /** Backed by ESR index {@code idx_status_created}. */
    List<ResumeJobEntity> findByStatusInOrderByCreatedAtAsc(List<AnalysisStatus> statuses);
}
