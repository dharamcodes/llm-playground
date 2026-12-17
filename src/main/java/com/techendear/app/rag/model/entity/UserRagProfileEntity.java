package com.techendear.app.rag.model.entity;

import com.techendear.app.common.model.BaseEntity;
import com.techendear.app.rag.constant.RoleFamily;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.mongodb.core.mapping.Document;

@Getter
@Setter
@Document(collection = "user_rag_profiles")
public class UserRagProfileEntity extends BaseEntity {

    private String userId;
    private RoleFamily preferredRoleFamily = RoleFamily.GENERAL;
    private String targetSeniority = "SENIOR";
    private int strictnessBias;
    private int analysisCount;

    private List<String> recurringWeaknesses = new ArrayList<>();
    private List<String> acceptedRewrites = new ArrayList<>();
    private List<Integer> scoreHistory = new ArrayList<>();

    public List<String> getRecurringWeaknesses() {
        return recurringWeaknesses == null ? List.of() : List.copyOf(recurringWeaknesses);
    }

    public void setRecurringWeaknesses(List<String> recurringWeaknesses) {
        this.recurringWeaknesses =
                recurringWeaknesses == null
                        ? new ArrayList<>()
                        : new ArrayList<>(recurringWeaknesses);
    }

    public List<String> getAcceptedRewrites() {
        return acceptedRewrites == null ? List.of() : List.copyOf(acceptedRewrites);
    }

    public void setAcceptedRewrites(List<String> acceptedRewrites) {
        this.acceptedRewrites =
                acceptedRewrites == null ? new ArrayList<>() : new ArrayList<>(acceptedRewrites);
    }

    public List<Integer> getScoreHistory() {
        return scoreHistory == null ? List.of() : List.copyOf(scoreHistory);
    }

    public void setScoreHistory(List<Integer> scoreHistory) {
        this.scoreHistory =
                scoreHistory == null ? new ArrayList<>() : new ArrayList<>(scoreHistory);
    }
}
