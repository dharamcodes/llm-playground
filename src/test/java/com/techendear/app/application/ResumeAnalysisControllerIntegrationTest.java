package com.techendear.app.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.techendear.app.agent.pipeline.ResumePipelineRecoveryRunner;
import com.techendear.app.core.fileprocessor.FileFormatType;
import com.techendear.app.mcp.client.McpCoordinatorGateway;
import com.techendear.app.resume.constant.AgentStage;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.JobState;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import com.techendear.app.resume.model.response.ExtractedResumeProfile;
import com.techendear.app.resume.model.response.ResumeAnalysisResponse;
import com.techendear.app.resume.model.response.ResumeUploadResponse;
import com.techendear.app.resume.repository.ResumeJobRepository;
import com.techendear.app.support.BaseTestSetup;
import com.techendear.app.support.TestFileFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.json.JsonMapper;

class ResumeAnalysisControllerIntegrationTest extends BaseTestSetup {

    @Autowired private JsonMapper jsonMapper;
    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private ResumeJobRepository resumeJobRepository;
    @Autowired private ResumePipelineRecoveryRunner recoveryRunner;
    @Autowired private McpCoordinatorGateway mcpGateway;

    @Test
    void uploadsPdfRunsFullThreeAgentPipelineAndReturnsCompleteScorecard() throws Exception {
        byte[] pdfBytes =
                TestFileFixtures.createPdf(
                        "Jane Doe - Senior Backend Engineer",
                        "jane.doe@example.com | +1 555 010 1234",
                        "Experience",
                        "- Reduced p99 checkout latency from 850ms to 140ms for 3M daily requests",
                        "- Responsible for various projects in a fast-paced environment",
                        "Skills",
                        "Java, Spring Boot, Kafka, Redis, MongoDB, AWS",
                        "Education",
                        "B.Tech Computer Science - State University");
        MockMultipartFile pdf =
                new MockMultipartFile("file", "jane-resume.pdf", "application/pdf", pdfBytes);

        String uploadJson =
                mockMvc.perform(
                                multipart("/api/v1/resumes")
                                        .file(pdf)
                                        .header("X-User-Id", "it-user-pdf")
                                        .param("targetRole", "Senior Backend Engineer")
                                        .param(
                                                "jobDescription",
                                                "Java 27, Spring Boot, Kafka, MongoDB"))
                        .andExpect(status().isAccepted())
                        .andExpect(header().exists("Location"))
                        .andExpect(jsonPath("$.idempotentReuse").value(false))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        ResumeUploadResponse upload = jsonMapper.readValue(uploadJson, ResumeUploadResponse.class);
        assertThat(upload.resumeId()).startsWith("RES-");

        // Poll GET /api/v1/resumes/{resumeId}/analysis via Awaitility until all 3 agents +
        // synthesizer complete
        ResumeAnalysisResponse[] holder = new ResumeAnalysisResponse[1];
        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> {
                    String body =
                            mockMvc.perform(
                                            get("/api/v1/resumes/{id}/analysis", upload.resumeId())
                                                    .header("X-User-Id", "it-user-pdf"))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString();
                    ResumeAnalysisResponse current =
                            jsonMapper.readValue(body, ResumeAnalysisResponse.class);
                    assertThat(current.status().name()).isEqualTo("COMPLETED");
                    holder[0] = current;
                });

        ResumeAnalysisResponse analysis = holder[0];
        assertThat(analysis.state()).isEqualTo(JobState.SUCCESS);
        assertThat(analysis.progress().currentStep()).isEqualTo(4);
        assertThat(analysis.progress().percentComplete()).isEqualTo(100);
        assertThat(analysis.progress().steps()).hasSize(4);
        assertThat(analysis.overallScore()).isBetween(0, 100);
        assertThat(analysis.verdict()).isNotNull();
        assertThat(analysis.extractedProfile().suggestion()).isNotBlank();
        assertThat(analysis.atsScore().suggestion()).isNotBlank();
        assertThat(analysis.aiSlop().suggestion()).isNotBlank();
        assertThat(analysis.hrSixSecondScan().suggestion()).isNotBlank();
        assertThat(analysis.hiringManagerSixSecondScan().suggestion()).isNotBlank();
        assertThat(analysis.resumeStructure().suggestion()).isNotBlank();
        assertThat(analysis.textStructure().suggestion()).isNotBlank();
        assertThat(analysis.impactQuantification().suggestion()).isNotBlank();
        assertThat(analysis.technicalCredibility().suggestion()).isNotBlank();
        assertThat(analysis.skillTraceability().suggestion()).isNotBlank();
        assertThat(analysis.stageAudits()).hasSize(4);
        assertThat(analysis.optimizationAreas()).isNotEmpty();
        assertThat(analysis.optimizationAreas())
                .allSatisfy(area -> assertThat(area.suggestion()).isNotBlank());

        // Verify cross-user BOLA returns 403 E0005
        mockMvc.perform(
                        get("/api/v1/resumes/{id}/analysis", upload.resumeId())
                                .header("X-User-Id", "attacker-user"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("E0005"));

        // Verify identical re-upload triggers idempotent reuse
        mockMvc.perform(
                        multipart("/api/v1/resumes")
                                .file(pdf)
                                .header("X-User-Id", "it-user-pdf")
                                .param("targetRole", "Senior Backend Engineer"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.idempotentReuse").value(true))
                .andExpect(jsonPath("$.resumeId").value(upload.resumeId()));

        // Verify GET /api/v1/resumes lists the user's resumes with root state & score, isolated per
        // user
        mockMvc.perform(
                        get("/api/v1/resumes")
                                .header("X-User-Id", "it-user-pdf")
                                .param("page", "0")
                                .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("it-user-pdf"))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.resumes[0].resumeId").value(upload.resumeId()))
                .andExpect(jsonPath("$.resumes[0].state").value("SUCCESS"))
                .andExpect(jsonPath("$.resumes[0].percentComplete").value(100))
                .andExpect(jsonPath("$.resumes[0].overallScore").isNumber());

        mockMvc.perform(get("/api/v1/resumes").header("X-User-Id", "empty-other-user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.resumes").isEmpty());

        mockMvc.perform(
                        get("/api/v1/resumes")
                                .header("X-User-Id", "it-user-pdf")
                                .param("size", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("E0001"));

        // Verify declarative ESR indexes were created on resume_jobs collection
        List<String> indexNames = new ArrayList<>();
        for (Document doc : mongoTemplate.getCollection("resume_jobs").listIndexes()) {
            indexNames.add(doc.getString("name"));
        }
        assertThat(indexNames)
                .contains(
                        "uniq_resume_id",
                        "idx_user_hash_created",
                        "idx_user_created",
                        "idx_status_created");
    }

    @Test
    void uploadsDocxAndTxtAndRecoversInterruptedJobOnStartup() throws Exception {
        MockMultipartFile docx =
                new MockMultipartFile(
                        "file",
                        "candidate.docx",
                        FileFormatType.DOCX.getMimeType(),
                        TestFileFixtures.createDocx(TestFileFixtures.SAMPLE_RESUME_TEXT));

        mockMvc.perform(multipart("/api/v1/resumes").file(docx).header("X-User-Id", "it-user-docx"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.fileName").value("candidate.docx"))
                .andExpect(jsonPath("$.state").value("PENDING"));

        MockMultipartFile txt =
                new MockMultipartFile(
                        "file",
                        "candidate.txt",
                        "text/plain",
                        TestFileFixtures.SAMPLE_RESUME_TEXT.getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/resumes").file(txt).header("X-User-Id", "it-user-txt"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.fileName").value("candidate.txt"))
                .andExpect(jsonPath("$.state").value("PENDING"));

        // Simulate an interrupted DOCX job left mid-pipeline (Stage 1 done, interrupted in
        // ANALYZING_HR)
        ResumeJobEntity interrupted = new ResumeJobEntity();
        interrupted.setUserId("it-user-recover");
        interrupted.setFileName("interrupted.docx");
        interrupted.setFormat(FileFormatType.DOCX);
        interrupted.setContentSha256("recover-sha-001");
        interrupted.setNormalizedText(TestFileFixtures.SAMPLE_RESUME_TEXT);
        interrupted.setState(JobState.ANALYSING);
        interrupted.setStatus(AnalysisStatus.ANALYZING_HR);
        interrupted.setCurrentStage(AgentStage.AGENT_2_HR_SCREENING);
        interrupted.setDocumentStructure(
                mcpGateway.parseDocumentStructure(TestFileFixtures.SAMPLE_RESUME_TEXT));
        interrupted.setExtractedProfile(
                new ExtractedResumeProfile(
                        "Jane Doe",
                        "Senior Backend Engineer",
                        7,
                        List.of("Java", "Spring Boot"),
                        List.of("Reduced latency"),
                        List.of("B.Tech"),
                        "Add GitHub link."));
        ResumeJobEntity saved = resumeJobRepository.save(interrupted);

        int recovered = recoveryRunner.recoverPendingJobs();
        assertThat(recovered).isGreaterThanOrEqualTo(1);

        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(() ->
                        mockMvc.perform(
                                        get("/api/v1/resumes/{id}/analysis", saved.getResumeId())
                                                .header("X-User-Id", "it-user-recover"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.state").value("SUCCESS"))
                                .andExpect(jsonPath("$.status").value("COMPLETED"))
                                .andExpect(jsonPath("$.overallScore").isNumber()));
    }

    @Test
    void enforcesCanonicalErrorResponsesForNegativeAndSecurityScenarios() throws Exception {
        // 404 Not Found
        mockMvc.perform(
                        get("/api/v1/resumes/RES-ZZZZZZZZ/analysis")
                                .header("X-User-Id", "it-user-neg"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("E0004"));

        // 400 Missing X-User-Id
        MockMultipartFile txt =
                new MockMultipartFile(
                        "file",
                        "ok.txt",
                        "text/plain",
                        TestFileFixtures.SAMPLE_RESUME_TEXT.getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/resumes").file(txt))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("E0040"));

        // 400 Empty file
        MockMultipartFile empty =
                new MockMultipartFile("file", "empty.txt", "text/plain", new byte[0]);
        mockMvc.perform(multipart("/api/v1/resumes").file(empty).header("X-User-Id", "it-user-neg"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("E0041"));

        // 415 Spoofed PDF
        MockMultipartFile spoofed =
                new MockMultipartFile(
                        "file",
                        "spoof.pdf",
                        "application/pdf",
                        "plain text pretending to be PDF".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(
                        multipart("/api/v1/resumes")
                                .file(spoofed)
                                .header("X-User-Id", "it-user-neg"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.errorCode").value("E0043"));

        // 422 Blank PDF
        MockMultipartFile blankPdf =
                new MockMultipartFile(
                        "file", "blank.pdf", "application/pdf", TestFileFixtures.createPdf());
        mockMvc.perform(
                        multipart("/api/v1/resumes")
                                .file(blankPdf)
                                .header("X-User-Id", "it-user-neg"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("E0044"));

        // 405 Method Not Allowed
        mockMvc.perform(delete("/api/v1/resumes").header("X-User-Id", "it-user-neg"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.errorCode").value("E0016"));
    }
}
