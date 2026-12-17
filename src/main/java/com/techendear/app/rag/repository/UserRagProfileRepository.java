package com.techendear.app.rag.repository;

import com.techendear.app.rag.model.entity.UserRagProfileEntity;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRagProfileRepository extends MongoRepository<UserRagProfileEntity, String> {

    Optional<UserRagProfileEntity> findByUserId(String userId);
}
