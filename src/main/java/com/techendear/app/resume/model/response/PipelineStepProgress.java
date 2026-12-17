package com.techendear.app.resume.model.response;

import com.techendear.app.resume.constant.AgentStage;
import com.techendear.app.resume.constant.PipelineStepStatus;

public record PipelineStepProgress(
        int step, AgentStage stage, String label, PipelineStepStatus status) {}
