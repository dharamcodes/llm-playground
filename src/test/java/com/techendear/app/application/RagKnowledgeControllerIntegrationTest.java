package com.techendear.app.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.techendear.app.rag.model.response.AnnotationResponse;
import com.techendear.app.rag.retriever.ResumeRagRetriever;
import com.techendear.app.support.BaseTestSetup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

class RagKnowledgeControllerIntegrationTest extends BaseTestSetup {

    @Autowired private JsonMapper jsonMapper;
    @Autowired private ResumeRagRetriever ragRetriever;

    @Test
    void exercisesFullLangChain4jChromaDbV2RagLifecycleAndPersonalization() throws Exception {
        // 1. Seeded curated exemplars exist in MongoDB and ChromaDB V2 is healthy
        mockMvc.perform(get("/api/v1/rag/stats").header("X-User-Id", "rag-it-user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ragEnabled").value(true))
                .andExpect(jsonPath("$.chromaHealthy").value(true))
                .andExpect(jsonPath("$.topClassCount").isNumber())
                .andExpect(jsonPath("$.poorAntiPatternCount").isNumber());

        // 2. Create human-verified TOP_CLASS exemplar with PII (verify email & phone are redacted!)
        String createBody =
                """
                {
                  "tier": "TOP_CLASS",
                  "criterion": "IMPACT_XYZ",
                  "roleFamily": "STAFF_ENGINEER",
                  "snippetText": "Contact me at leak@example.com or 555-123-4567: Scaled gRPC billing engine to 4,500 TPS at 99.99% availability saving $600k/year.",
                  "idealRewrite": "",
                  "calibratedScore": 96,
                  "slopPercentage": 3,
                  "rationale": "Clear architecture, throughput, SLA, and cost savings."
                }
                """;

        String createdJson =
                mockMvc.perform(
                                post("/api/v1/rag/annotations")
                                        .header("X-User-Id", "rag-it-user")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(createBody))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.tier").value("TOP_CLASS"))
                        .andExpect(jsonPath("$.verified").value(true))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        AnnotationResponse created = jsonMapper.readValue(createdJson, AnnotationResponse.class);
        assertThat(created.annotationId()).startsWith("ANN-");
        assertThat(created.snippetText())
                .contains("[REDACTED_EMAIL]", "[REDACTED_PHONE]")
                .doesNotContain("leak@example.com", "555-123-4567");

        // Duplicate returns 409 E0006
        mockMvc.perform(
                        post("/api/v1/rag/annotations")
                                .header("X-User-Id", "rag-it-user")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(createBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("E0006"));

        // 3. Real ChromaDB V2 semantic retrieval finds both TOP_CLASS and POOR_ANTI_PATTERN
        // exemplars
        ResumeRagRetriever.RagRetrievalResult retrieved =
                ragRetriever.retrieveCalibrationContext(
                        "rag-it-user",
                        "Staff Engineer",
                        "Scaled gRPC billing microservices throughput and latency SLA");
        assertThat(retrieved.telemetry().enabled()).isTrue();
        assertThat(retrieved.telemetry().degraded()).isFalse();
        assertThat(retrieved.telemetry().topClassMatches()).isGreaterThanOrEqualTo(1);
        assertThat(retrieved.calibrationContext()).contains("TOP_CLASS_BENCHMARKS");

        // 4. List, verify, update personalization profile, reindex ChromaDB from MongoDB, and
        // delete
        mockMvc.perform(
                        get("/api/v1/rag/annotations")
                                .header("X-User-Id", "rag-it-user")
                                .param("tier", "TOP_CLASS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").isNumber());

        mockMvc.perform(
                        patch("/api/v1/rag/annotations/{id}/verify", created.annotationId())
                                .header("X-User-Id", "rag-it-user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true));

        mockMvc.perform(
                        put("/api/v1/rag/profile")
                                .header("X-User-Id", "rag-it-user")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "preferredRoleFamily": "STAFF_ENGINEER",
                                          "targetSeniority": "STAFF",
                                          "strictnessBias": 3
                                        }
                                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetSeniority").value("STAFF"))
                .andExpect(jsonPath("$.strictnessBias").value(3));

        mockMvc.perform(get("/api/v1/rag/profile").header("X-User-Id", "rag-it-user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("rag-it-user"));

        mockMvc.perform(post("/api/v1/rag/reindex").header("X-User-Id", "rag-it-user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chromaHealthy").value(true))
                .andExpect(jsonPath("$.globalAnnotationsIndexed").isNumber());

        mockMvc.perform(
                        delete("/api/v1/rag/annotations/{id}", created.annotationId())
                                .header("X-User-Id", "rag-it-user"))
                .andExpect(status().isNoContent());

        mockMvc.perform(
                        patch("/api/v1/rag/annotations/{id}/verify", created.annotationId())
                                .header("X-User-Id", "rag-it-user"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("E0053"));
    }
}
