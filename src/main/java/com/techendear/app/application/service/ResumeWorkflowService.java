package com.techendear.app.application.service;

import com.techendear.app.resume.model.request.ResumeUploadRequest;
import com.techendear.app.resume.model.response.ResumeAnalysisResponse;
import com.techendear.app.resume.model.response.ResumeListResponse;
import com.techendear.app.resume.model.response.ResumeUploadResponse;
import org.springframework.web.multipart.MultipartFile;

public interface ResumeWorkflowService {

    ResumeUploadResponse uploadResume(ResumeUploadRequest request, MultipartFile file);

    ResumeAnalysisResponse getAnalysis(String userId, String resumeId);

    ResumeListResponse listResumes(String userId, int page, int size);
}
