package com.techendear.app.common.model;

import java.time.Instant;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;

@Getter
@Setter
public abstract class BaseEntity {

    @Id private String id;

    @CreatedBy private String createdBy;

    @CreatedDate private Instant createdAt;

    @LastModifiedBy private String updatedBy;

    @LastModifiedDate private Instant updatedAt;
}
