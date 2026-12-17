package com.techendear.app.mcp.client;

import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.mcp.model.AiSlopSignalReport;
import com.techendear.app.mcp.model.DocumentStructureReport;
import com.techendear.app.mcp.model.StageCheckpointResult;
import com.techendear.app.mcp.tools.ResumeMcpTools;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
public class McpCoordinatorGateway {

    private final ResumeMcpTools resumeMcpTools;
    private final JsonMapper jsonMapper;

    public DocumentStructureReport parseDocumentStructure(String resumeText) {
        try {
            return resumeMcpTools.parseDocumentStructure(resumeText);
        } catch (RuntimeException ex) {
            throw new ServerException(ErrorType.MCP_COORDINATOR_ERROR, ex);
        }
    }

    public AiSlopSignalReport computeAiSlopSignals(String resumeText) {
        try {
            return resumeMcpTools.computeAiSlopSignals(resumeText);
        } catch (RuntimeException ex) {
            throw new ServerException(ErrorType.MCP_COORDINATOR_ERROR, ex);
        }
    }

    public StageCheckpointResult checkpointStageOrThrow(
            String resumeId, String currentStage, String nextStage) {
        StageCheckpointResult result;
        try {
            result = resumeMcpTools.checkpointAgentStage(resumeId, currentStage, nextStage);
        } catch (RuntimeException ex) {
            throw new ServerException(ErrorType.MCP_COORDINATOR_ERROR, ex);
        }
        if (!result.transitionAllowed()) {
            throw new ServerException(ErrorType.MCP_COORDINATOR_ERROR);
        }
        return result;
    }

    public String toTelemetryJson(Object telemetryPayload) {
        try {
            return jsonMapper.writeValueAsString(telemetryPayload);
        } catch (RuntimeException ex) {
            throw new ServerException(ErrorType.MCP_COORDINATOR_ERROR, ex);
        }
    }
}
