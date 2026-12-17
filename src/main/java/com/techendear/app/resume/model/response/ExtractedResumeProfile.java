package com.techendear.app.resume.model.response;

import java.util.List;

public record ExtractedResumeProfile(
        String candidateName,
        String currentTitle,
        Integer totalYearsExperience,
        List<String> skills,
        List<String> experienceHighlights,
        List<String> education,
        String suggestion) {

    public ExtractedResumeProfile {
        skills = skills == null ? List.of() : List.copyOf(skills);
        experienceHighlights =
                experienceHighlights == null ? List.of() : List.copyOf(experienceHighlights);
        education = education == null ? List.of() : List.copyOf(education);
    }
}
