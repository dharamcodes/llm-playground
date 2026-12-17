package com.techendear.app.mcp.model;

import java.time.Instant;

public record StageCheckpointResult(
        String resumeId,
        String previousStage,
        String nextStage,
        boolean transitionAllowed,
        Instant checkpointedAt,
        String coordinatorNote) {}
