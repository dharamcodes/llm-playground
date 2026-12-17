package com.techendear.app.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.mcp.client.McpCoordinatorGateway;
import com.techendear.app.mcp.model.AiSlopSignalReport;
import com.techendear.app.mcp.model.DocumentStructureReport;
import com.techendear.app.mcp.model.StageCheckpointResult;
import com.techendear.app.mcp.tools.ResumeMcpTools;
import com.techendear.app.support.TestFileFixtures;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ResumeMcpUnitTest {

    private final ResumeMcpTools tools = new ResumeMcpTools();
    private final McpCoordinatorGateway gateway =
            new McpCoordinatorGateway(tools, JsonMapper.builder().build());

    @Test
    void parsesDocumentStructureWithSectionsMetricsAndTableRisk() {
        DocumentStructureReport report =
                gateway.parseDocumentStructure(TestFileFixtures.SAMPLE_RESUME_TEXT);
        assertThat(report.wordCount()).isGreaterThan(50);
        assertThat(report.bulletCount()).isEqualTo(3);
        assertThat(report.quantifiedBulletCount()).isEqualTo(2);
        assertThat(report.hasContactEmail()).isTrue();
        assertThat(report.hasPhoneOrLink()).isTrue();
        assertThat(report.detectedSections())
                .contains("SUMMARY", "EXPERIENCE", "SKILLS", "EDUCATION");
        assertThat(report.missingCoreSections()).isEmpty();
        assertThat(report.atsMultiColumnOrTableRisk()).isFalse();

        DocumentStructureReport empty = tools.parseDocumentStructure("   ");
        assertThat(empty.wordCount()).isZero();
        assertThat(empty.missingCoreSections())
                .containsExactly("EXPERIENCE", "SKILLS", "EDUCATION");

        DocumentStructureReport tableRisk =
                tools.parseDocumentStructure("| Role | Years | Stack |\nplain line");
        assertThat(tableRisk.atsMultiColumnOrTableRisk()).isTrue();
    }

    @Test
    void computesDeterministicAiSlopSignalsForBuzzwordHeavyAndEmptyText() {
        String slopText =
                """
                - Spearheaded transformative cutting-edge paradigm solutions in a fast-paced environment
                - Spearheaded holistic results-driven initiatives seamlessly with proven track record
                - Responsible for various projects and worked on multiple tasks in dynamic environment
                - Helped with improved performance and enhanced scalability across various projects
                """;
        AiSlopSignalReport report = gateway.computeAiSlopSignals(slopText);
        assertThat(report.buzzwordHitCount()).isGreaterThanOrEqualTo(6);
        assertThat(report.detectedBuzzwords()).contains("spearheaded", "fast-paced environment");
        assertThat(report.unquantifiedVagueClaimCount()).isGreaterThanOrEqualTo(2);
        assertThat(report.deterministicBaselineSlopPercent()).isGreaterThanOrEqualTo(50);

        AiSlopSignalReport paragraphOnly =
                tools.computeAiSlopSignals(
                        "Worked on various projects in a dynamic environment without bullets.\n"
                                + "Responsible for multiple tasks across teams without metrics.\n"
                                + "Assisted in improved performance across several services.");
        assertThat(paragraphOnly.totalBulletsAnalyzed()).isEqualTo(3);

        AiSlopSignalReport empty = tools.computeAiSlopSignals("");
        assertThat(empty.deterministicBaselineSlopPercent()).isZero();
    }

    @Test
    void enforcesSequentialStageCheckpointsAndWrapsGatewayErrors() {
        StageCheckpointResult step1 =
                gateway.checkpointStageOrThrow("RES-001", "NONE", "AGENT_1_DEVELOPER_SUBMISSION");
        assertThat(step1.transitionAllowed()).isTrue();
        assertThat(gateway.toTelemetryJson(step1)).contains("RES-001");

        StageCheckpointResult step2 =
                gateway.checkpointStageOrThrow(
                        "RES-001", "AGENT_1_DEVELOPER_SUBMISSION", "AGENT_2_HR_SCREENING");
        assertThat(step2.transitionAllowed()).isTrue();

        assertThatThrownBy(() ->
                        gateway.checkpointStageOrThrow(
                                "RES-001", "NONE", "AGENT_3_HIRING_MANAGER_TECHNICAL"))
                .isInstanceOf(ServerException.class)
                .extracting(ex -> ((ServerException) ex).getErrorType())
                .isEqualTo(ErrorType.MCP_COORDINATOR_ERROR);

        ResumeMcpTools failingTools = mock(ResumeMcpTools.class);
        JsonMapper failingMapper = mock(JsonMapper.class);
        when(failingTools.parseDocumentStructure(any())).thenThrow(new RuntimeException("boom"));
        when(failingTools.computeAiSlopSignals(any())).thenThrow(new RuntimeException("boom"));
        when(failingTools.checkpointAgentStage(any(), any(), any()))
                .thenThrow(new RuntimeException("boom"));
        when(failingMapper.writeValueAsString(any())).thenThrow(new RuntimeException("boom"));
        McpCoordinatorGateway failingGateway =
                new McpCoordinatorGateway(failingTools, failingMapper);

        assertThatThrownBy(() -> failingGateway.parseDocumentStructure("x"))
                .isInstanceOf(ServerException.class);
        assertThatThrownBy(() -> failingGateway.computeAiSlopSignals("x"))
                .isInstanceOf(ServerException.class);
        assertThatThrownBy(() -> failingGateway.checkpointStageOrThrow("1", "NONE", "X"))
                .isInstanceOf(ServerException.class);
        assertThatThrownBy(() -> failingGateway.toTelemetryJson("x"))
                .isInstanceOf(ServerException.class);
    }
}
