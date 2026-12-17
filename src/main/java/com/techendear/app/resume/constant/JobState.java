package com.techendear.app.resume.constant;

import java.util.List;

public enum JobState {
    PENDING,
    ANALYSING,
    SUCCESS,
    ERRORED;

    public static final List<AnalysisStatus> INCOMPLETE_STATUSES =
            List.of(
                    AnalysisStatus.UPLOADED,
                    AnalysisStatus.EXTRACTING,
                    AnalysisStatus.ANALYZING_HR,
                    AnalysisStatus.ANALYZING_HIRING_MANAGER,
                    AnalysisStatus.SYNTHESIZING);

    public static JobState fromStatus(AnalysisStatus status) {
        if (status == null || status == AnalysisStatus.UPLOADED) {
            return PENDING;
        }
        return switch (status) {
            case EXTRACTING, ANALYZING_HR, ANALYZING_HIRING_MANAGER, SYNTHESIZING -> ANALYSING;
            case COMPLETED -> SUCCESS;
            case FAILED -> ERRORED;
            default -> PENDING;
        };
    }

    public static JobState resolve(JobState explicitState, AnalysisStatus status) {
        return explicitState != null ? explicitState : fromStatus(status);
    }
}
