package com.techendear.app.resume.model.response;

import java.util.List;

public record SixSecondScanEvaluation(
        int score,
        String firstImpression,
        List<String> standoutSignals,
        List<String> redFlags,
        String suggestion) {

    public SixSecondScanEvaluation {
        standoutSignals = standoutSignals == null ? List.of() : List.copyOf(standoutSignals);
        redFlags = redFlags == null ? List.of() : List.copyOf(redFlags);
    }
}
