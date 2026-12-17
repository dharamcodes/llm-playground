package com.techendear.app.resume.model.response;

import java.util.List;

public record AiSlopAnalysis(
        int slopPercentage, List<String> flaggedPhrases, String rationale, String suggestion) {

    public AiSlopAnalysis {
        flaggedPhrases = flaggedPhrases == null ? List.of() : List.copyOf(flaggedPhrases);
    }
}
