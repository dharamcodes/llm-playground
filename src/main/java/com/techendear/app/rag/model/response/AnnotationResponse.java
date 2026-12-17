package com.techendear.app.rag.model.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.techendear.app.rag.constant.AnnotationSource;
import com.techendear.app.rag.constant.CriterionCategory;
import com.techendear.app.rag.constant.ExemplarTier;
import com.techendear.app.rag.constant.RoleFamily;
import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AnnotationResponse(
        String annotationId,
        ExemplarTier tier,
        CriterionCategory criterion,
        RoleFamily roleFamily,
        AnnotationSource source,
        String snippetText,
        String idealRewrite,
        int calibratedScore,
        Integer slopPercentage,
        String rationale,
        boolean verified,
        Instant createdAt) {}
