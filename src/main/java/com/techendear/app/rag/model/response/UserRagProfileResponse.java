package com.techendear.app.rag.model.response;

import com.techendear.app.rag.constant.RoleFamily;
import java.util.List;

public record UserRagProfileResponse(
        String userId,
        RoleFamily preferredRoleFamily,
        String targetSeniority,
        int strictnessBias,
        int analysisCount,
        List<String> recurringWeaknesses,
        List<String> acceptedRewrites,
        List<Integer> scoreHistory) {

    public UserRagProfileResponse {
        recurringWeaknesses =
                recurringWeaknesses == null ? List.of() : List.copyOf(recurringWeaknesses);
        acceptedRewrites = acceptedRewrites == null ? List.of() : List.copyOf(acceptedRewrites);
        scoreHistory = scoreHistory == null ? List.of() : List.copyOf(scoreHistory);
    }
}
