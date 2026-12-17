package com.techendear.app.agent.model;

import com.techendear.app.resume.model.response.OptimizationArea;
import com.techendear.app.resume.model.response.ScoredCriterion;
import com.techendear.app.resume.model.response.SixSecondScanEvaluation;
import java.util.List;

public record HiringManagerAgentOutput(
        SixSecondScanEvaluation hiringManagerSixSecondScan,
        ScoredCriterion impactQuantification,
        ScoredCriterion technicalCredibility,
        ScoredCriterion skillTraceability,
        List<OptimizationArea> optimizationAreas) {}
