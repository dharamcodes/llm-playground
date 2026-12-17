package com.techendear.app.resume.model.response;

import com.techendear.app.resume.constant.OptimizationPriority;

public record OptimizationArea(
        OptimizationPriority priority,
        String area,
        String issue,
        String beforeSnippet,
        String suggestedAfterSnippet,
        int estimatedScoreLift,
        String suggestion) {}
