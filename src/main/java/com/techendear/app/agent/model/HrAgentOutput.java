package com.techendear.app.agent.model;

import com.techendear.app.resume.model.response.AiSlopAnalysis;
import com.techendear.app.resume.model.response.OptimizationArea;
import com.techendear.app.resume.model.response.ScoredCriterion;
import com.techendear.app.resume.model.response.SixSecondScanEvaluation;
import java.util.List;

public record HrAgentOutput(
        ScoredCriterion atsScore,
        AiSlopAnalysis aiSlop,
        SixSecondScanEvaluation hrSixSecondScan,
        ScoredCriterion resumeStructure,
        ScoredCriterion textStructure,
        List<OptimizationArea> optimizationAreas) {}
