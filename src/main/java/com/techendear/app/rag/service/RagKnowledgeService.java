package com.techendear.app.rag.service;

import com.techendear.app.rag.constant.ExemplarTier;
import com.techendear.app.rag.constant.RoleFamily;
import com.techendear.app.rag.model.request.CreateAnnotationRequest;
import com.techendear.app.rag.model.request.ResumeFeedbackRequest;
import com.techendear.app.rag.model.request.UserRagProfileRequest;
import com.techendear.app.rag.model.response.AnnotationListResponse;
import com.techendear.app.rag.model.response.AnnotationResponse;
import com.techendear.app.rag.model.response.RagReindexResponse;
import com.techendear.app.rag.model.response.RagStatsResponse;
import com.techendear.app.rag.model.response.UserRagProfileResponse;

public interface RagKnowledgeService {

    AnnotationResponse createAnnotation(String userId, CreateAnnotationRequest request);

    AnnotationListResponse listAnnotations(
            String userId,
            ExemplarTier tier,
            RoleFamily roleFamily,
            Boolean verified,
            int page,
            int size);

    AnnotationResponse verifyAnnotation(String userId, String annotationId);

    void deleteAnnotation(String userId, String annotationId);

    UserRagProfileResponse submitResumeFeedback(
            String userId, String resumeId, ResumeFeedbackRequest request);

    UserRagProfileResponse getUserProfile(String userId);

    UserRagProfileResponse updateUserProfile(String userId, UserRagProfileRequest request);

    RagReindexResponse reindexChromaFromMongo(String userId);

    RagStatsResponse getStats(String userId);
}
