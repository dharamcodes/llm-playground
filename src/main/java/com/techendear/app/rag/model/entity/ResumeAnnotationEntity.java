package com.techendear.app.rag.model.entity;

import com.techendear.app.common.identifier.Base32IdGen;
import com.techendear.app.common.identifier.Identifier;
import com.techendear.app.common.model.BaseEntity;
import com.techendear.app.rag.constant.AnnotationSource;
import com.techendear.app.rag.constant.CriterionCategory;
import com.techendear.app.rag.constant.ExemplarTier;
import com.techendear.app.rag.constant.RoleFamily;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.mongodb.core.mapping.Document;

@Getter
@Setter
@Base32IdGen(prefix = "ANN")
@Document(collection = "rag_annotations")
public class ResumeAnnotationEntity extends BaseEntity {

    @Identifier private String annotationId;

    private ExemplarTier tier;
    private CriterionCategory criterion;
    private RoleFamily roleFamily;
    private AnnotationSource source;

    private String snippetText;
    private String idealRewrite;
    private int calibratedScore;
    private Integer slopPercentage;
    private String rationale;

    private boolean verified;
    private String contentSha256;
    private String createdByUserId;
    private String sourceResumeId;
}
