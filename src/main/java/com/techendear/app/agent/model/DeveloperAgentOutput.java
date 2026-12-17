package com.techendear.app.agent.model;

import java.util.List;

public record DeveloperAgentOutput(
        String candidateName,
        String currentTitle,
        Integer totalYearsExperience,
        List<String> skills,
        List<String> experienceHighlights,
        List<String> education,
        String suggestion) {}
