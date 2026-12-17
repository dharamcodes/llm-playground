package com.techendear.app.rag.model.request;

import com.techendear.app.rag.constant.CriterionCategory;
import com.techendear.app.rag.constant.ExemplarTier;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record ResumeFeedbackRequest(
        @Min(1) @Max(5) Integer helpfulnessRating,
        @Min(-10) @Max(10) Integer strictnessAdjustment,
        ExemplarTier snippetTier,
        CriterionCategory criterion,
        @Size(max = 2000) String snippetText,
        @Size(max = 2000) String acceptedRewrite,
        @Min(0) @Max(100) Integer calibratedScore,
        @Size(max = 1000) String rationale) {}
