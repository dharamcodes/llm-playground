package com.techendear.app.application.controller;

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
import com.techendear.app.rag.service.RagKnowledgeService;
import jakarta.validation.Valid;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class RagKnowledgeController {

    private static final String USER_HEADER = "X-User-Id";

    private final RagKnowledgeService ragKnowledgeService;

    @PostMapping(
            value = "/rag/annotations",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AnnotationResponse> createAnnotation(
            @RequestHeader(USER_HEADER) String userId,
            @Valid @RequestBody CreateAnnotationRequest request) {
        AnnotationResponse created = ragKnowledgeService.createAnnotation(userId, request);
        return ResponseEntity.created(
                        URI.create("/api/v1/rag/annotations/" + created.annotationId()))
                .body(created);
    }

    @GetMapping(value = "/rag/annotations", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AnnotationListResponse> listAnnotations(
            @RequestHeader(USER_HEADER) String userId,
            @RequestParam(value = "tier", required = false) ExemplarTier tier,
            @RequestParam(value = "roleFamily", required = false) RoleFamily roleFamily,
            @RequestParam(value = "verified", required = false) Boolean verified,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return ResponseEntity.ok(
                ragKnowledgeService.listAnnotations(
                        userId, tier, roleFamily, verified, page, size));
    }

    @PatchMapping(
            value = "/rag/annotations/{annotationId}/verify",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AnnotationResponse> verifyAnnotation(
            @RequestHeader(USER_HEADER) String userId, @PathVariable String annotationId) {
        return ResponseEntity.ok(ragKnowledgeService.verifyAnnotation(userId, annotationId));
    }

    @DeleteMapping("/rag/annotations/{annotationId}")
    public ResponseEntity<Void> deleteAnnotation(
            @RequestHeader(USER_HEADER) String userId, @PathVariable String annotationId) {
        ragKnowledgeService.deleteAnnotation(userId, annotationId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(
            value = "/resumes/{resumeId}/feedback",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<UserRagProfileResponse> submitResumeFeedback(
            @RequestHeader(USER_HEADER) String userId,
            @PathVariable String resumeId,
            @Valid @RequestBody ResumeFeedbackRequest request) {
        return ResponseEntity.ok(
                ragKnowledgeService.submitResumeFeedback(userId, resumeId, request));
    }

    @GetMapping(value = "/rag/profile", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<UserRagProfileResponse> getUserProfile(
            @RequestHeader(USER_HEADER) String userId) {
        return ResponseEntity.ok(ragKnowledgeService.getUserProfile(userId));
    }

    @PutMapping(
            value = "/rag/profile",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<UserRagProfileResponse> updateUserProfile(
            @RequestHeader(USER_HEADER) String userId,
            @Valid @RequestBody UserRagProfileRequest request) {
        return ResponseEntity.ok(ragKnowledgeService.updateUserProfile(userId, request));
    }

    @PostMapping(value = "/rag/reindex", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<RagReindexResponse> reindex(@RequestHeader(USER_HEADER) String userId) {
        return ResponseEntity.ok(ragKnowledgeService.reindexChromaFromMongo(userId));
    }

    @GetMapping(value = "/rag/stats", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<RagStatsResponse> getStats(@RequestHeader(USER_HEADER) String userId) {
        return ResponseEntity.ok(ragKnowledgeService.getStats(userId));
    }
}
