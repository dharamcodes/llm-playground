package com.techendear.app.resume.model.response;

import com.techendear.app.resume.constant.AgentStage;
import java.time.Instant;

public record AgentStageAudit(
        AgentStage stage,
        String agentName,
        String provider,
        Instant startedAt,
        Instant completedAt,
        boolean degraded,
        String coordinatorNote) {}
