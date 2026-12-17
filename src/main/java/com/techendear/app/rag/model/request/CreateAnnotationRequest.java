package com.techendear.app.rag.model.request;

import com.techendear.app.rag.constant.CriterionCategory;
import com.techendear.app.rag.constant.ExemplarTier;
import com.techendear.app.rag.constant.RoleFamily;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateAnnotationRequest(
        @NotNull ExemplarTier tier,
        @NotNull CriterionCategory criterion,
        RoleFamily roleFamily,
        @NotBlank @Size(max = 2000) String snippetText,
        @Size(max = 2000) String idealRewrite,
        @Min(0) @Max(100) int calibratedScore,
        @Min(0) @Max(100) Integer slopPercentage,
        @NotBlank @Size(max = 1000) String rationale) {}
