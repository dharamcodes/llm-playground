package com.techendear.app.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.techendear.app.exception.config.MessageConfig;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.support.BaseTestSetup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class OpenApiIntegrationTest extends BaseTestSetup {

    @Autowired private MessageConfig messageConfig;

    @Test
    void servesStaticOpenApi31SpecsSynchronizedWithCanonicalMessages() throws Exception {
        String unified =
                mockMvc.perform(get("/api-docs/openapi.json"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.openapi").value("3.1.0"))
                        .andExpect(
                                jsonPath("$.paths['/api/v1/resumes'].post.operationId")
                                        .value("uploadResume"))
                        .andExpect(
                                jsonPath("$.paths['/api/v1/resumes'].get.operationId")
                                        .value("listResumes"))
                        .andExpect(
                                jsonPath(
                                                "$.paths['/api/v1/resumes/{resumeId}/analysis'].get.operationId")
                                        .value("getResumeAnalysis"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        String moduleSpec =
                mockMvc.perform(get("/api-docs/resume-api.json"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.openapi").value("3.1.0"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        mockMvc.perform(get("/api-docs/rag-api.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").value("3.1.0"))
                .andExpect(
                        jsonPath("$.paths['/api/v1/rag/annotations'].post.operationId")
                                .value("createAnnotation"))
                .andExpect(
                        jsonPath("$.paths['/api/v1/rag/stats'].get.operationId")
                                .value("getRagStats"));

        mockMvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());

        for (ErrorType expectedInSpec :
                new ErrorType[] {
                    ErrorType.VALIDATION_ERROR,
                    ErrorType.RESUME_JOB_NOT_FOUND,
                    ErrorType.ACCESS_DENIED,
                    ErrorType.EMPTY_FILE,
                    ErrorType.FILE_TOO_LARGE,
                    ErrorType.INVALID_FILE_SIGNATURE,
                    ErrorType.UNPROCESSABLE_DOCUMENT
                }) {
            assertThat(unified).contains(expectedInSpec.getCode());
            assertThat(unified).contains(messageConfig.getMessage(expectedInSpec));
            assertThat(moduleSpec).contains(messageConfig.getMessage(expectedInSpec));
        }
    }
}
