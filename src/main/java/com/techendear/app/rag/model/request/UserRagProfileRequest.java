package com.techendear.app.rag.model.request;

import com.techendear.app.rag.constant.RoleFamily;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record UserRagProfileRequest(
        RoleFamily preferredRoleFamily,
        @Size(max = 32) String targetSeniority,
        @Min(-10) @Max(10) Integer strictnessBias) {}
