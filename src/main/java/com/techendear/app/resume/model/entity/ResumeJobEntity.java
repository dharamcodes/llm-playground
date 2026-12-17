package com.techendear.app.resume.model.entity;

import com.techendear.app.common.identifier.Base32IdGen;
import com.techendear.app.common.identifier.Identifier;
import com.techendear.app.common.model.BaseEntity;
import com.techendear.app.core.fileprocessor.FileFormatType;
import com.techendear.app.mcp.model.AiSlopSignalReport;
import com.techendear.app.mcp.model.DocumentStructureReport;
import com.techendear.app.rag.model.response.RagTelemetry;
import com.techendear.app.resume.constant.AgentStage;
import com.techendear.app.resume.constant.AnalysisStatus;
import com.techendear.app.resume.constant.HiringVerdict;
import com.techendear.app.resume.constant.JobState;
import com.techendear.app.resume.model.response.AgentStageAudit;
import com.techendear.app.resume.model.response.AiSlopAnalysis;
import com.techendear.app.resume.model.response.ExtractedResumeProfile;
import com.techendear.app.resume.model.response.OptimizationArea;
import com.techendear.app.resume.model.response.ScoredCriterion;
import com.techendear.app.resume.model.response.SixSecondScanEvaluation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.mongodb.core.mapping.Document;

@Getter
@Setter
@Base32IdGen(prefix = "RES")
@Document(collection = "resume_jobs")
public class ResumeJobEntity extends BaseEntity {

    @Identifier private String resumeId;

    private String userId;
    private String fileName;
    private FileFormatType format;
    private long sizeBytes;
    private int pageCount;
    private String contentSha256;
    private String targetRole;
    private String jobDescription;
    private String normalizedText;

    private JobState state;
    private AnalysisStatus status;
    private AgentStage currentStage;
    private String failureCode;

    private DocumentStructureReport documentStructure;
    private AiSlopSignalReport aiSlopSignals;
    private ExtractedResumeProfile extractedProfile;

    private ScoredCriterion atsScore;
    private AiSlopAnalysis aiSlop;
    private SixSecondScanEvaluation hrSixSecondScan;
    private SixSecondScanEvaluation hiringManagerSixSecondScan;
    private ScoredCriterion resumeStructure;
    private ScoredCriterion textStructure;
    private ScoredCriterion impactQuantification;
    private ScoredCriterion technicalCredibility;
    private ScoredCriterion skillTraceability;

    private Integer overallScore;
    private HiringVerdict verdict;
    private RagTelemetry ragTelemetry;
    private Instant completedAt;

    private List<OptimizationArea> hrOptimizationAreas = new ArrayList<>();
    private List<OptimizationArea> hmOptimizationAreas = new ArrayList<>();
    private List<OptimizationArea> optimizationAreas = new ArrayList<>();
    private List<AgentStageAudit> stageAudits = new ArrayList<>();

    public List<OptimizationArea> getHrOptimizationAreas() {
        return hrOptimizationAreas == null ? List.of() : List.copyOf(hrOptimizationAreas);
    }

    public void setHrOptimizationAreas(List<OptimizationArea> hrOptimizationAreas) {
        this.hrOptimizationAreas =
                hrOptimizationAreas == null
                        ? new ArrayList<>()
                        : new ArrayList<>(hrOptimizationAreas);
    }

    public List<OptimizationArea> getHmOptimizationAreas() {
        return hmOptimizationAreas == null ? List.of() : List.copyOf(hmOptimizationAreas);
    }

    public void setHmOptimizationAreas(List<OptimizationArea> hmOptimizationAreas) {
        this.hmOptimizationAreas =
                hmOptimizationAreas == null
                        ? new ArrayList<>()
                        : new ArrayList<>(hmOptimizationAreas);
    }

    public List<OptimizationArea> getOptimizationAreas() {
        return optimizationAreas == null ? List.of() : List.copyOf(optimizationAreas);
    }

    public void setOptimizationAreas(List<OptimizationArea> optimizationAreas) {
        this.optimizationAreas =
                optimizationAreas == null ? new ArrayList<>() : new ArrayList<>(optimizationAreas);
    }

    public List<AgentStageAudit> getStageAudits() {
        return stageAudits == null ? List.of() : List.copyOf(stageAudits);
    }

    public void setStageAudits(List<AgentStageAudit> stageAudits) {
        this.stageAudits = stageAudits == null ? new ArrayList<>() : new ArrayList<>(stageAudits);
    }

    public void addStageAudit(AgentStageAudit audit) {
        if (stageAudits == null) {
            stageAudits = new ArrayList<>();
        }
        stageAudits.add(audit);
    }
}
