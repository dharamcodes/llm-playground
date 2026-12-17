package com.techendear.app.application.controller;

import com.techendear.app.application.service.ResumeWorkflowService;
import com.techendear.app.resume.model.request.ResumeUploadRequest;
import com.techendear.app.resume.model.response.ResumeAnalysisResponse;
import com.techendear.app.resume.model.response.ResumeListResponse;
import com.techendear.app.resume.model.response.ResumeUploadResponse;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/resumes")
@RequiredArgsConstructor
public class ResumeAnalysisController {

    static final String USER_HEADER = "X-User-Id";

    private final ResumeWorkflowService workflowService;

    @PostMapping(
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ResumeUploadResponse> uploadResume(
            @RequestHeader(USER_HEADER) String userId,
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "targetRole", required = false) String targetRole,
            @RequestParam(value = "jobDescription", required = false) String jobDescription) {
        ResumeUploadResponse response =
                workflowService.uploadResume(
                        new ResumeUploadRequest(userId, targetRole, jobDescription), file);
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/resumes/" + response.resumeId() + "/analysis"))
                .body(response);
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ResumeListResponse> listResumes(
            @RequestHeader(USER_HEADER) String userId,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return ResponseEntity.ok(workflowService.listResumes(userId, page, size));
    }

    @GetMapping(value = "/{resumeId}/analysis", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ResumeAnalysisResponse> getAnalysis(
            @RequestHeader(USER_HEADER) String userId, @PathVariable String resumeId) {
        return ResponseEntity.ok(workflowService.getAnalysis(userId, resumeId));
    }
}
