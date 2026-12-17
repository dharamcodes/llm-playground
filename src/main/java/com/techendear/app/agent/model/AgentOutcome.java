package com.techendear.app.agent.model;

public record AgentOutcome<T>(T output, String provider, boolean degraded) {}
