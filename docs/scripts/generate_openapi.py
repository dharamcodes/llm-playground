import json
import re

ROOT = "/Users/dharam.codes/devspace/llm-playground"

messages = {}
with open(ROOT + "/src/main/resources/messages/message.yml") as f:
    for line in f:
        m = re.match(r'\s+(E\d{4}):\s+"(.*)"', line)
        if m:
            messages[m.group(1)] = m.group(2)

TS = "2026-12-17T03:54:12Z"
TS_DONE = "2026-12-17T03:54:21Z"


def app_err(code):
    return {"errorCode": code, "message": messages[code], "timestamp": TS}


def err_response(desc, codes, server=False):
    ref = "#/components/schemas/ServerErrorModel" if server else "#/components/schemas/AppErrorModel"
    examples = {}
    for c in codes:
        ex = app_err(c)
        if server:
            ex["uri"] = "/api/v1/resumes"
        examples[c] = {"summary": messages[c], "value": ex}
    return {"description": desc, "content": {"application/json": {"schema": {"$ref": ref}, "examples": examples}}}


user_header = {
    "name": "X-User-Id",
    "in": "header",
    "required": True,
    "description": "Caller identity used for owner isolation (1-64 chars: A-Z a-z 0-9 . _ @ -).",
    "schema": {
        "type": "string",
        "minLength": 1,
        "maxLength": 64,
        "pattern": "^[A-Za-z0-9._@-]{1,64}$",
        "example": "user-dharam-01",
    },
    "examples": {
        "defaultUser": {
            "summary": "Primary developer user",
            "value": "user-dharam-01",
        },
        "secondaryUser": {
            "summary": "Second user (triggers 403 E0005 on another user's resumeId)",
            "value": "user-other-02",
        },
    },
}

resume_id_param = {
    "name": "resumeId",
    "in": "path",
    "required": True,
    "description": "Server-generated Crockford Base32 resume job ID returned by POST /api/v1/resumes.",
    "schema": {
        "type": "string",
        "pattern": "^[A-Za-z0-9-]{1,64}$",
        "example": "RES-00000002",
    },
    "examples": {
        "validJob": {
            "summary": "Submitted resume job ID",
            "value": "RES-00000002",
        },
        "missingJob": {
            "summary": "Non-existent job ID (triggers 404 E0004)",
            "value": "RES-ZZZZZZZZ",
        },
    },
}

str_list = {"type": "array", "items": {"type": "string"}}
score = {"type": "integer", "minimum": 0, "maximum": 100}

schemas = {
    "JobState": {
        "type": "string",
        "enum": ["PENDING", "ANALYSING", "SUCCESS", "ERRORED"],
        "description": "High-level root lifecycle state across all file types (PDF, DOCX, TXT): PENDING (queued), ANALYSING (executing stages 1-4), SUCCESS (completed analysis ready), ERRORED (failed).",
    },
    "AnalysisStatus": {"type": "string", "enum": ["UPLOADED", "EXTRACTING", "ANALYZING_HR", "ANALYZING_HIRING_MANAGER", "SYNTHESIZING", "COMPLETED", "FAILED"]},
    "AgentStage": {"type": "string", "enum": ["AGENT_1_DEVELOPER_SUBMISSION", "AGENT_2_HR_SCREENING", "AGENT_3_HIRING_MANAGER_TECHNICAL", "STAGE_3_RESULT_SYNTHESIS"]},
    "PipelineStepStatus": {"type": "string", "enum": ["PENDING", "IN_PROGRESS", "COMPLETED", "FAILED"]},
    "PipelineStepProgress": {
        "type": "object",
        "required": ["step", "stage", "label", "status"],
        "properties": {
            "step": {"type": "integer", "minimum": 1, "maximum": 4},
            "stage": {"$ref": "#/components/schemas/AgentStage"},
            "label": {"type": "string"},
            "status": {"$ref": "#/components/schemas/PipelineStepStatus"},
        },
    },
    "PipelineProgress": {
        "type": "object",
        "required": ["currentStep", "totalSteps", "percentComplete", "message", "steps"],
        "properties": {
            "currentStep": {"type": "integer", "minimum": 0, "maximum": 4},
            "totalSteps": {"type": "integer", "example": 4},
            "percentComplete": {"type": "integer", "minimum": 0, "maximum": 100},
            "message": {"type": "string"},
            "steps": {"type": "array", "items": {"$ref": "#/components/schemas/PipelineStepProgress"}},
        },
    },
    "HiringVerdict": {"type": "string", "enum": ["STRONG_HIRE_SIGNAL", "SHORTLIST", "NEEDS_REVISION", "REJECT_LIKELY"]},
    "OptimizationPriority": {"type": "string", "enum": ["P0_CRITICAL", "P1_HIGH", "P2_MEDIUM"]},
    "ScoredCriterion": {
        "type": "object",
        "required": ["name", "score", "rationale", "suggestion"],
        "properties": {"name": {"type": "string"}, "score": score, "rationale": {"type": "string"}, "suggestion": {"type": "string", "minLength": 1}},
    },
    "SixSecondScanEvaluation": {
        "type": "object",
        "required": ["score", "firstImpression", "standoutSignals", "redFlags", "suggestion"],
        "properties": {"score": score, "firstImpression": {"type": "string"}, "standoutSignals": str_list, "redFlags": str_list, "suggestion": {"type": "string", "minLength": 1}},
    },
    "AiSlopAnalysis": {
        "type": "object",
        "required": ["slopPercentage", "flaggedPhrases", "rationale", "suggestion"],
        "properties": {
            "slopPercentage": {"type": "integer", "minimum": 0, "maximum": 100, "description": "0 = specific human writing, 100 = generic AI filler (lower is better)."},
            "flaggedPhrases": str_list,
            "rationale": {"type": "string"},
            "suggestion": {"type": "string", "minLength": 1},
        },
    },
    "ExtractedResumeProfile": {
        "type": "object",
        "required": ["candidateName", "currentTitle", "skills", "experienceHighlights", "education", "suggestion"],
        "properties": {
            "candidateName": {"type": "string"},
            "currentTitle": {"type": "string"},
            "totalYearsExperience": {"type": ["integer", "null"], "minimum": 0, "maximum": 60},
            "skills": str_list,
            "experienceHighlights": str_list,
            "education": str_list,
            "suggestion": {"type": "string", "minLength": 1},
        },
    },
    "OptimizationArea": {
        "type": "object",
        "required": ["priority", "area", "issue", "beforeSnippet", "suggestedAfterSnippet", "estimatedScoreLift", "suggestion"],
        "properties": {
            "priority": {"$ref": "#/components/schemas/OptimizationPriority"},
            "area": {"type": "string"},
            "issue": {"type": "string"},
            "beforeSnippet": {"type": "string"},
            "suggestedAfterSnippet": {"type": "string"},
            "estimatedScoreLift": {"type": "integer", "minimum": 0, "maximum": 30},
            "suggestion": {"type": "string", "minLength": 1},
        },
    },
    "AgentStageAudit": {
        "type": "object",
        "required": ["stage", "agentName", "provider", "startedAt", "completedAt", "degraded", "coordinatorNote"],
        "properties": {
            "stage": {"$ref": "#/components/schemas/AgentStage"},
            "agentName": {"type": "string"},
            "provider": {"type": "string"},
            "startedAt": {"type": "string", "format": "date-time"},
            "completedAt": {"type": "string", "format": "date-time"},
            "degraded": {"type": "boolean", "description": "True when the agent fell back to deterministic extraction."},
            "coordinatorNote": {"type": "string"},
        },
    },
    "ResumeSummaryItem": {
        "type": "object",
        "required": ["resumeId", "fileName", "format", "state", "status", "percentComplete", "submittedAt"],
        "properties": {
            "resumeId": {"type": "string", "example": "RES-00000002"},
            "fileName": {"type": "string", "example": "jane-doe-resume.pdf"},
            "format": {"type": "string", "enum": ["PDF", "DOCX", "TXT"]},
            "targetRole": {"type": "string", "example": "Senior Backend Engineer"},
            "state": {"$ref": "#/components/schemas/JobState"},
            "status": {"$ref": "#/components/schemas/AnalysisStatus"},
            "currentStage": {"$ref": "#/components/schemas/AgentStage"},
            "percentComplete": {"type": "integer", "minimum": 0, "maximum": 100},
            "overallScore": {"type": "integer", "minimum": 0, "maximum": 100},
            "verdict": {"$ref": "#/components/schemas/HiringVerdict"},
            "failureCode": {"type": "string"},
            "submittedAt": {"type": "string", "format": "date-time"},
            "completedAt": {"type": "string", "format": "date-time"},
        },
    },
    "ResumeListResponse": {
        "type": "object",
        "required": ["userId", "page", "size", "totalElements", "totalPages", "resumes"],
        "properties": {
            "userId": {"type": "string", "example": "user-dharam-01"},
            "page": {"type": "integer", "minimum": 0, "example": 0},
            "size": {"type": "integer", "minimum": 1, "maximum": 100, "example": 20},
            "totalElements": {"type": "integer", "example": 2},
            "totalPages": {"type": "integer", "example": 1},
            "resumes": {"type": "array", "items": {"$ref": "#/components/schemas/ResumeSummaryItem"}},
        },
    },
    "ResumeUploadResponse": {
        "type": "object",
        "required": ["resumeId", "userId", "fileName", "state", "status", "submittedAt", "idempotentReuse"],
        "properties": {
            "resumeId": {"type": "string", "example": "RES-00000002"},
            "userId": {"type": "string", "example": "user-dharam-01"},
            "fileName": {"type": "string", "example": "sample-resume.pdf"},
            "state": {"$ref": "#/components/schemas/JobState"},
            "status": {"$ref": "#/components/schemas/AnalysisStatus"},
            "submittedAt": {"type": "string", "format": "date-time", "example": TS},
            "idempotentReuse": {"type": "boolean", "example": False},
        },
    },
    "ResumeAnalysisResponse": {
        "type": "object",
        "description": "Root `state` is PENDING, ANALYSING, SUCCESS, or ERRORED. While running, null analysis fields are omitted and `progress` indicates the currently executing step. Once `state` is `SUCCESS` (`status` = `COMPLETED`), the full analysis payload is returned.",
        "required": ["resumeId", "userId", "fileName", "state", "status", "progress", "stageAudits", "submittedAt"],
        "properties": {
            "resumeId": {"type": "string"},
            "userId": {"type": "string"},
            "fileName": {"type": "string"},
            "targetRole": {"type": "string"},
            "state": {"$ref": "#/components/schemas/JobState"},
            "status": {"$ref": "#/components/schemas/AnalysisStatus"},
            "currentStage": {"$ref": "#/components/schemas/AgentStage"},
            "progress": {"$ref": "#/components/schemas/PipelineProgress"},
            "failureCode": {"type": "string", "example": "E0050"},
            "overallScore": {"type": "integer", "minimum": 0, "maximum": 100},
            "verdict": {"$ref": "#/components/schemas/HiringVerdict"},
            "extractedProfile": {"$ref": "#/components/schemas/ExtractedResumeProfile"},
            "atsScore": {"$ref": "#/components/schemas/ScoredCriterion"},
            "aiSlop": {"$ref": "#/components/schemas/AiSlopAnalysis"},
            "hrSixSecondScan": {"$ref": "#/components/schemas/SixSecondScanEvaluation"},
            "hiringManagerSixSecondScan": {"$ref": "#/components/schemas/SixSecondScanEvaluation"},
            "resumeStructure": {"$ref": "#/components/schemas/ScoredCriterion"},
            "textStructure": {"$ref": "#/components/schemas/ScoredCriterion"},
            "impactQuantification": {"$ref": "#/components/schemas/ScoredCriterion"},
            "technicalCredibility": {"$ref": "#/components/schemas/ScoredCriterion"},
            "skillTraceability": {"$ref": "#/components/schemas/ScoredCriterion"},
            "optimizationAreas": {"type": "array", "items": {"$ref": "#/components/schemas/OptimizationArea"}},
            "stageAudits": {"type": "array", "items": {"$ref": "#/components/schemas/AgentStageAudit"}},
            "ragTelemetry": {"$ref": "#/components/schemas/RagTelemetry"},
            "submittedAt": {"type": "string", "format": "date-time"},
            "completedAt": {"type": "string", "format": "date-time"},
        },
    },
    "RagTelemetry": {
        "type": "object",
        "required": ["enabled", "degraded", "topClassMatches", "poorAntiPatternMatches", "personalHistoryMatches", "retrievalLatencyMs"],
        "properties": {
            "enabled": {"type": "boolean"},
            "degraded": {"type": "boolean"},
            "topClassMatches": {"type": "integer"},
            "poorAntiPatternMatches": {"type": "integer"},
            "personalHistoryMatches": {"type": "integer"},
            "retrievalLatencyMs": {"type": "integer"},
        },
    },
    "ExemplarTier": {"type": "string", "enum": ["TOP_CLASS", "POOR_ANTI_PATTERN"]},
    "AnnotationSource": {"type": "string", "enum": ["SEED_CURATED", "HUMAN_ANNOTATED", "AUTO_HARVESTED"]},
    "CriterionCategory": {"type": "string", "enum": ["ATS", "AI_SLOP", "HR_SIX_SECOND_SCAN", "HIRING_MANAGER_SIX_SECOND_SCAN", "RESUME_STRUCTURE", "TEXT_STRUCTURE", "IMPACT_XYZ", "TECHNICAL_CREDIBILITY", "SKILL_TRACEABILITY"]},
    "RoleFamily": {"type": "string", "enum": ["BACKEND", "STAFF_ENGINEER", "FRONTEND", "DATA_ML", "DEVOPS_SRE", "GENERAL"]},
    "CreateAnnotationRequest": {
        "type": "object",
        "required": ["tier", "criterion", "snippetText", "calibratedScore", "rationale"],
        "properties": {
            "tier": {"$ref": "#/components/schemas/ExemplarTier"},
            "criterion": {"$ref": "#/components/schemas/CriterionCategory"},
            "roleFamily": {"$ref": "#/components/schemas/RoleFamily"},
            "snippetText": {"type": "string", "maxLength": 2000, "example": "Scaled Kafka payment ledger to 1,800 TPS at 99.99% availability, cutting p99 from 750ms to 110ms."},
            "idealRewrite": {"type": "string", "maxLength": 2000},
            "calibratedScore": {"type": "integer", "minimum": 0, "maximum": 100, "example": 94},
            "slopPercentage": {"type": "integer", "minimum": 0, "maximum": 100, "example": 5},
            "rationale": {"type": "string", "maxLength": 1000, "example": "Concrete throughput, latency delta, and availability SLA."},
        },
    },
    "AnnotationResponse": {
        "type": "object",
        "required": ["annotationId", "tier", "criterion", "roleFamily", "source", "snippetText", "calibratedScore", "rationale", "verified"],
        "properties": {
            "annotationId": {"type": "string", "example": "ANN-00000001"},
            "tier": {"$ref": "#/components/schemas/ExemplarTier"},
            "criterion": {"$ref": "#/components/schemas/CriterionCategory"},
            "roleFamily": {"$ref": "#/components/schemas/RoleFamily"},
            "source": {"$ref": "#/components/schemas/AnnotationSource"},
            "snippetText": {"type": "string"},
            "idealRewrite": {"type": "string"},
            "calibratedScore": {"type": "integer"},
            "slopPercentage": {"type": "integer"},
            "rationale": {"type": "string"},
            "verified": {"type": "boolean"},
            "createdAt": {"type": "string", "format": "date-time"},
        },
    },
    "AnnotationListResponse": {
        "type": "object",
        "required": ["page", "size", "totalElements", "totalPages", "annotations"],
        "properties": {
            "page": {"type": "integer"},
            "size": {"type": "integer"},
            "totalElements": {"type": "integer"},
            "totalPages": {"type": "integer"},
            "annotations": {"type": "array", "items": {"$ref": "#/components/schemas/AnnotationResponse"}},
        },
    },
    "ResumeFeedbackRequest": {
        "type": "object",
        "properties": {
            "helpfulnessRating": {"type": "integer", "minimum": 1, "maximum": 5, "example": 5},
            "strictnessAdjustment": {"type": "integer", "minimum": -10, "maximum": 10, "example": 2},
            "snippetTier": {"$ref": "#/components/schemas/ExemplarTier"},
            "criterion": {"$ref": "#/components/schemas/CriterionCategory"},
            "snippetText": {"type": "string", "maxLength": 2000},
            "acceptedRewrite": {"type": "string", "maxLength": 2000},
            "calibratedScore": {"type": "integer", "minimum": 0, "maximum": 100},
            "rationale": {"type": "string", "maxLength": 1000},
        },
    },
    "UserRagProfileRequest": {
        "type": "object",
        "properties": {
            "preferredRoleFamily": {"$ref": "#/components/schemas/RoleFamily"},
            "targetSeniority": {"type": "string", "maxLength": 32, "example": "STAFF"},
            "strictnessBias": {"type": "integer", "minimum": -10, "maximum": 10, "example": 3},
        },
    },
    "UserRagProfileResponse": {
        "type": "object",
        "required": ["userId", "preferredRoleFamily", "targetSeniority", "strictnessBias", "analysisCount", "recurringWeaknesses", "acceptedRewrites", "scoreHistory"],
        "properties": {
            "userId": {"type": "string"},
            "preferredRoleFamily": {"$ref": "#/components/schemas/RoleFamily"},
            "targetSeniority": {"type": "string"},
            "strictnessBias": {"type": "integer"},
            "analysisCount": {"type": "integer"},
            "recurringWeaknesses": str_list,
            "acceptedRewrites": str_list,
            "scoreHistory": {"type": "array", "items": {"type": "integer"}},
        },
    },
    "RagStatsResponse": {
        "type": "object",
        "required": ["ragEnabled", "chromaHealthy", "totalAnnotations", "topClassCount", "poorAntiPatternCount", "verifiedCount", "autoHarvestedCount", "userProfilesCount"],
        "properties": {
            "ragEnabled": {"type": "boolean"},
            "chromaHealthy": {"type": "boolean"},
            "totalAnnotations": {"type": "integer"},
            "topClassCount": {"type": "integer"},
            "poorAntiPatternCount": {"type": "integer"},
            "verifiedCount": {"type": "integer"},
            "autoHarvestedCount": {"type": "integer"},
            "userProfilesCount": {"type": "integer"},
        },
    },
    "RagReindexResponse": {
        "type": "object",
        "required": ["globalAnnotationsIndexed", "userMemoriesIndexed", "chromaHealthy"],
        "properties": {
            "globalAnnotationsIndexed": {"type": "integer"},
            "userMemoriesIndexed": {"type": "integer"},
            "chromaHealthy": {"type": "boolean"},
        },
    },
    "AppErrorModel": {
        "type": "object",
        "required": ["errorCode", "message", "timestamp"],
        "properties": {"errorCode": {"type": "string"}, "message": {"type": "string"}, "timestamp": {"type": "string", "format": "date-time"}},
    },
    "ServerErrorModel": {
        "type": "object",
        "required": ["errorCode", "message", "timestamp", "uri"],
        "properties": {"errorCode": {"type": "string"}, "message": {"type": "string"}, "timestamp": {"type": "string", "format": "date-time"}, "uri": {"type": "string"}},
    },
}

upload_examples = {
    "newPdfUpload": {
        "summary": "New PDF resume accepted (202)",
        "value": {
            "resumeId": "RES-00000002",
            "userId": "user-dharam-01",
            "fileName": "jane-doe-resume.pdf",
            "state": "PENDING",
            "status": "UPLOADED",
            "submittedAt": TS,
            "idempotentReuse": False,
        },
    },
    "idempotentReuse": {
        "summary": "Duplicate upload of identical file & role reused",
        "value": {
            "resumeId": "RES-00000002",
            "userId": "user-dharam-01",
            "fileName": "jane-doe-resume.pdf",
            "state": "SUCCESS",
            "status": "COMPLETED",
            "submittedAt": TS,
            "idempotentReuse": True,
        },
    },
}

analysis_examples = {
    "completedDeepAnalysis": {
        "summary": "Completed 3-agent deep analysis scorecard",
        "value": {
            "resumeId": "RES-00000002",
            "userId": "user-dharam-01",
            "fileName": "jane-doe-resume.pdf",
            "targetRole": "Senior Backend Engineer",
            "state": "SUCCESS",
            "status": "COMPLETED",
            "currentStage": "STAGE_3_RESULT_SYNTHESIS",
            "progress": {
                "currentStep": 4,
                "totalSteps": 4,
                "percentComplete": 100,
                "message": "All 4 steps completed. Full resume analysis is ready.",
                "steps": [
                    {"step": 1, "stage": "AGENT_1_DEVELOPER_SUBMISSION", "label": "Extract - Agent 1 (Developer Intake / Ollama)", "status": "COMPLETED"},
                    {"step": 2, "stage": "AGENT_2_HR_SCREENING", "label": "Analyze - Agent 2 (HR Screening / Gemini)", "status": "COMPLETED"},
                    {"step": 3, "stage": "AGENT_3_HIRING_MANAGER_TECHNICAL", "label": "Analyze - Agent 3 (Hiring Manager Technical / Gemini)", "status": "COMPLETED"},
                    {"step": 4, "stage": "STAGE_3_RESULT_SYNTHESIS", "label": "Result - Composite Score & Optimization Areas", "status": "COMPLETED"},
                ],
            },
            "overallScore": 84,
            "verdict": "SHORTLIST",
            "extractedProfile": {
                "candidateName": "Jane Doe",
                "currentTitle": "Senior Backend Engineer",
                "totalYearsExperience": 7,
                "skills": ["Java", "Spring Boot", "Kafka", "Redis", "MongoDB", "PostgreSQL", "Kubernetes", "AWS"],
                "experienceHighlights": [
                    "Reduced p99 checkout latency from 850ms to 140ms by introducing Redis read-through caching for 3M daily requests",
                    "Led migration of 12 services from a monolith to Spring Boot microservices on Kubernetes, cutting deploy time by 70%",
                ],
                "education": ["B.Tech Computer Science - State University (2018)"],
                "suggestion": "Add a GitHub URL alongside LinkedIn in the header so automated intake parsers capture public code links.",
            },
            "atsScore": {
                "name": "ATS Compatibility",
                "score": 86,
                "rationale": "Single-column layout with standard section headings and strong Java/Spring Boot/Kafka keyword alignment.",
                "suggestion": "Add exact JD terms like 'distributed tracing' and 'Java 27' in the Skills section.",
            },
            "aiSlop": {
                "slopPercentage": 18,
                "flaggedPhrases": ["fast-paced environment", "various projects"],
                "rationale": "Most bullets contain authentic latency and scale metrics; one bullet relies on generic filler.",
                "suggestion": "Replace 'Responsible for various projects in a fast-paced environment' with a specific owned system and SLA.",
            },
            "hrSixSecondScan": {
                "score": 84,
                "firstImpression": "Strong 7-year senior backend trajectory with standout latency and deployment metrics above the fold.",
                "standoutSignals": ["850ms -> 140ms p99 latency drop", "12-service Kubernetes migration"],
                "redFlags": ["One vague filler bullet in current role"],
                "suggestion": "Promote the 40k events/sec Kafka throughput metric into your top 2-line Summary.",
            },
            "hiringManagerSixSecondScan": {
                "score": 85,
                "firstImpression": "Credible hands-on ownership of high-throughput Java distributed systems.",
                "standoutSignals": ["3M daily requests Redis cache", "Exactly-once Kafka pipeline at 40k/s"],
                "redFlags": ["No mention of architecture docs, on-call ownership, or mentoring scope"],
                "suggestion": "State team size mentored and primary architecture trade-offs owned in your latest role.",
            },
            "resumeStructure": {
                "name": "Resume Structure",
                "score": 88,
                "rationale": "Clean reverse-chronological order (Summary, Experience, Skills, Education) fits cleanly on one page.",
                "suggestion": "Group Skills by category (Languages, Frameworks, Data, Cloud) for faster visual scanning.",
            },
            "textStructure": {
                "name": "Text Structure",
                "score": 82,
                "rationale": "Concise past-tense bullets overall, weakened by two passive 'Responsible for / Worked on' lines.",
                "suggestion": "Start every bullet with a concrete engineering verb (Architected, Cut, Scaled, Eliminated).",
            },
            "impactQuantification": {
                "name": "Impact & Metric Quantification (XYZ)",
                "score": 84,
                "rationale": "Strong XYZ metrics on 3 of 5 bullets; 2 bullets lack measurable outcomes.",
                "suggestion": "Add query latency reduction (ms or %) to the reporting-queries bullet at Globex.",
            },
            "technicalCredibility": {
                "name": "Technical Depth & Credibility",
                "score": 87,
                "rationale": "Specific caching patterns, p99 percentiles, and exactly-once Kafka semantics demonstrate real depth.",
                "suggestion": "Briefly note your Redis cache invalidation strategy or Kafka partitioning key design.",
            },
            "skillTraceability": {
                "name": "Skill-to-Experience Traceability",
                "score": 79,
                "rationale": "MongoDB, PostgreSQL, and Terraform appear in Skills without corresponding Experience bullets.",
                "suggestion": "Tie PostgreSQL and Terraform to concrete delivery bullets or trim unreferenced tools.",
            },
            "optimizationAreas": [
                {
                    "priority": "P1_HIGH",
                    "area": "AI Slop Reduction",
                    "issue": "Generic filler bullet weakens senior technical signal.",
                    "beforeSnippet": "Responsible for various projects in a fast-paced environment",
                    "suggestedAfterSnippet": "Owned payment webhook dispatcher processing 500k events/day with 99.98% delivery SLA and automated dead-letter replay",
                    "estimatedScoreLift": 7,
                    "suggestion": "Replace generic responsibilities with an owned production component and measurable reliability metric.",
                },
                {
                    "priority": "P2_MEDIUM",
                    "area": "Skill Traceability",
                    "issue": "Listed skills PostgreSQL and Terraform are not backed by experience bullets.",
                    "beforeSnippet": "Worked on improving performance of reporting queries",
                    "suggestedAfterSnippet": "Cut PostgreSQL reporting query p95 from 4.2s to 320ms via composite covering indexes and Terraform-managed read replicas",
                    "estimatedScoreLift": 5,
                    "suggestion": "Back every key skill in your Skills section with at least one quantified experience bullet.",
                },
            ],
            "stageAudits": [
                {
                    "stage": "AGENT_1_DEVELOPER_SUBMISSION",
                    "agentName": "Agent 1 - Developer Resume Submission",
                    "provider": "ollama:gemma3:270m",
                    "startedAt": TS,
                    "completedAt": "2026-12-17T03:54:14Z",
                    "degraded": False,
                    "coordinatorNote": "MCP sequential transition authorized: NONE -> AGENT_1_DEVELOPER_SUBMISSION",
                },
                {
                    "stage": "AGENT_2_HR_SCREENING",
                    "agentName": "Agent 2 - HR Screening",
                    "provider": "google-genai:gemini-3.5-flash-lite",
                    "startedAt": "2026-12-17T03:54:14Z",
                    "completedAt": "2026-12-17T03:54:17Z",
                    "degraded": False,
                    "coordinatorNote": "MCP sequential transition authorized: AGENT_1_DEVELOPER_SUBMISSION -> AGENT_2_HR_SCREENING",
                },
                {
                    "stage": "AGENT_3_HIRING_MANAGER_TECHNICAL",
                    "agentName": "Agent 3 - Hiring Manager Technical Screening",
                    "provider": "google-genai:gemini-3.5-flash-lite",
                    "startedAt": "2026-12-17T03:54:17Z",
                    "completedAt": "2026-12-17T03:54:20Z",
                    "degraded": False,
                    "coordinatorNote": "MCP sequential transition authorized: AGENT_2_HR_SCREENING -> AGENT_3_HIRING_MANAGER_TECHNICAL",
                },
                {
                    "stage": "STAGE_3_RESULT_SYNTHESIS",
                    "agentName": "Stage 3 - Result & Optimization Synthesizer",
                    "provider": "deterministic",
                    "startedAt": "2026-12-17T03:54:20Z",
                    "completedAt": TS_DONE,
                    "degraded": False,
                    "coordinatorNote": "MCP sequential transition authorized: AGENT_3_HIRING_MANAGER_TECHNICAL -> STAGE_3_RESULT_SYNTHESIS",
                },
            ],
            "submittedAt": TS,
            "completedAt": TS_DONE,
        },
    },
    "inProgressAnalysis": {
        "summary": "Pipeline still running (no null analysis fields; shows exact executing step)",
        "value": {
            "resumeId": "RES-00000002",
            "userId": "user-dharam-01",
            "fileName": "jane-doe-resume.pdf",
            "targetRole": "Senior Backend Engineer",
            "state": "ANALYSING",
            "status": "ANALYZING_HR",
            "currentStage": "AGENT_2_HR_SCREENING",
            "progress": {
                "currentStep": 2,
                "totalSteps": 4,
                "percentComplete": 45,
                "message": "Step 2/4 executing: Agent 2 (Gemini) is running HR screening (ATS, AI slop, 6-second scan).",
                "steps": [
                    {"step": 1, "stage": "AGENT_1_DEVELOPER_SUBMISSION", "label": "Extract - Agent 1 (Developer Intake / Ollama)", "status": "COMPLETED"},
                    {"step": 2, "stage": "AGENT_2_HR_SCREENING", "label": "Analyze - Agent 2 (HR Screening / Gemini)", "status": "IN_PROGRESS"},
                    {"step": 3, "stage": "AGENT_3_HIRING_MANAGER_TECHNICAL", "label": "Analyze - Agent 3 (Hiring Manager Technical / Gemini)", "status": "PENDING"},
                    {"step": 4, "stage": "STAGE_3_RESULT_SYNTHESIS", "label": "Result - Composite Score & Optimization Areas", "status": "PENDING"},
                ],
            },
            "stageAudits": [
                {
                    "stage": "AGENT_1_DEVELOPER_SUBMISSION",
                    "agentName": "Agent 1 - Developer Resume Submission",
                    "provider": "ollama:gemma3:270m",
                    "startedAt": TS,
                    "completedAt": "2026-12-17T03:54:14Z",
                    "degraded": False,
                    "coordinatorNote": "MCP sequential transition authorized: NONE -> AGENT_1_DEVELOPER_SUBMISSION",
                }
            ],
            "submittedAt": TS,
        },
    },
}

paths = {
    "/api/v1/resumes": {
        "get": {
            "tags": ["Resume Analysis"],
            "operationId": "listResumes",
            "summary": "List all resumes for the logged-in user with current state and status",
            "description": "Returns a paginated list (newest first, backed by ESR index `idx_user_created`) of all resumes submitted by `X-User-Id` along with root `state` (`PENDING`, `ANALYSING`, `SUCCESS`, `ERRORED`), active stage, progress percentage, and final score when complete.",
            "parameters": [
                user_header,
                {
                    "name": "page",
                    "in": "query",
                    "required": False,
                    "description": "Zero-based page index (default 0).",
                    "schema": {"type": "integer", "minimum": 0, "default": 0, "example": 0},
                },
                {
                    "name": "size",
                    "in": "query",
                    "required": False,
                    "description": "Page size between 1 and 100 (default 20).",
                    "schema": {"type": "integer", "minimum": 1, "maximum": 100, "default": 20, "example": 20},
                },
            ],
            "responses": {
                "200": {
                    "description": "Paginated list of the user's resumes and current lifecycle states.",
                    "content": {
                        "application/json": {
                            "schema": {"$ref": "#/components/schemas/ResumeListResponse"},
                            "examples": {
                                "userResumes": {
                                    "summary": "Sample list with completed and analysing resumes",
                                    "value": {
                                        "userId": "user-dharam-01",
                                        "page": 0,
                                        "size": 20,
                                        "totalElements": 2,
                                        "totalPages": 1,
                                        "resumes": [
                                            {
                                                "resumeId": "RES-00000003",
                                                "fileName": "staff-resume.pdf",
                                                "format": "PDF",
                                                "targetRole": "Staff Engineer",
                                                "state": "ANALYSING",
                                                "status": "ANALYZING_HR",
                                                "currentStage": "AGENT_2_HR_SCREENING",
                                                "percentComplete": 45,
                                                "submittedAt": TS,
                                            },
                                            {
                                                "resumeId": "RES-00000002",
                                                "fileName": "jane-doe-resume.pdf",
                                                "format": "PDF",
                                                "targetRole": "Senior Backend Engineer",
                                                "state": "SUCCESS",
                                                "status": "COMPLETED",
                                                "currentStage": "STAGE_3_RESULT_SYNTHESIS",
                                                "percentComplete": 100,
                                                "overallScore": 84,
                                                "verdict": "SHORTLIST",
                                                "submittedAt": TS,
                                                "completedAt": TS_DONE,
                                            },
                                        ],
                                    },
                                }
                            },
                        }
                    },
                },
                "400": err_response("Invalid pagination bounds or missing X-User-Id header.", ["E0001", "E0040"]),
                "500": err_response("Unexpected server error.", ["E0007"], server=True),
            },
        },
        "post": {
            "tags": ["Resume Analysis"],
            "operationId": "uploadResume",
            "summary": "Upload a resume (PDF, DOCX, or TXT) and start the 3-agent analysis pipeline",
            "description": (
                "Accepts **PDF** (`.pdf`), **DOCX** (`.docx`), or **TXT** (`.txt`) resumes up to 5 MB. "
                "Validates magic-byte signatures, extracts text (PDFBox + Apache Tika fallback), persists the job, "
                "and runs Agent 1 (Ollama extraction) -> Agent 2 (Gemini HR screening) -> Agent 3 (Gemini hiring-manager technical screening) "
                "-> Stage 3 synthesis asynchronously. Copy the returned `resumeId` and pass it with the same `X-User-Id` to "
                "`GET /api/v1/resumes/{resumeId}/analysis`."
            ),
            "parameters": [user_header],
            "requestBody": {
                "required": True,
                "content": {
                    "multipart/form-data": {
                        "schema": {
                            "type": "object",
                            "required": ["file"],
                            "properties": {
                                "file": {
                                    "type": "string",
                                    "format": "binary",
                                    "description": "Resume file to analyze: PDF (.pdf), Word (.docx), or Plain Text (.txt), max 5 MB.",
                                },
                                "targetRole": {
                                    "type": "string",
                                    "maxLength": 120,
                                    "description": "Optional target job title to calibrate ATS and technical screening.",
                                    "example": "Senior Backend Engineer",
                                },
                                "jobDescription": {
                                    "type": "string",
                                    "maxLength": 15000,
                                    "description": "Optional job description text or key requirements.",
                                    "example": "Java 27, Spring Boot 4, MongoDB, Kafka, Redis, Kubernetes, distributed systems, p99 latency optimization",
                                },
                            },
                        },
                        "encoding": {
                            "file": {
                                "contentType": "application/pdf, application/vnd.openxmlformats-officedocument.wordprocessingml.document, text/plain"
                            }
                        },
                    }
                },
            },
            "responses": {
                "202": {
                    "description": "Resume accepted; 3-agent pipeline running asynchronously.",
                    "headers": {
                        "Location": {
                            "schema": {"type": "string", "example": "/api/v1/resumes/RES-00000002/analysis"},
                            "description": "URL of the analysis resource.",
                        }
                    },
                    "content": {
                        "application/json": {
                            "schema": {"$ref": "#/components/schemas/ResumeUploadResponse"},
                            "examples": upload_examples,
                        }
                    },
                },
                "400": err_response("Validation failure, missing file, missing header, or empty file.", ["E0001", "E0039", "E0040", "E0041"]),
                "405": err_response("HTTP method not supported.", ["E0016"]),
                "413": err_response("File exceeds the maximum size.", ["E0042"]),
                "415": err_response("Unsupported media type or failed magic-byte verification.", ["E0038", "E0043"]),
                "422": err_response("Document has no extractable text.", ["E0044"]),
                "500": err_response("Unexpected server error.", ["E0007"], server=True),
            },
        }
    },
    "/api/v1/resumes/{resumeId}/analysis": {
        "get": {
            "tags": ["Resume Analysis"],
            "operationId": "getResumeAnalysis",
            "summary": "Get live pipeline progress or the completed deep analysis",
            "description": (
                "Returns the current stage progress (`UPLOADED`, `EXTRACTING`, `ANALYZING_HR`, `ANALYZING_HIRING_MANAGER`, `SYNTHESIZING`) "
                "or the `COMPLETED` deep analysis scorecard with an actionable `suggestion` on every evaluated point. "
                "Use the same `X-User-Id` that uploaded the resume."
            ),
            "parameters": [user_header, resume_id_param],
            "responses": {
                "200": {
                    "description": "Current analysis state or completed deep-analysis scorecard.",
                    "content": {
                        "application/json": {
                            "schema": {"$ref": "#/components/schemas/ResumeAnalysisResponse"},
                            "examples": analysis_examples,
                        }
                    },
                },
                "400": err_response("Invalid resumeId or missing header.", ["E0001", "E0040"]),
                "403": err_response("Job belongs to a different user.", ["E0005"]),
                "404": err_response("Job not found.", ["E0004"]),
                "405": err_response("HTTP method not supported.", ["E0016"]),
                "500": err_response("Unexpected server error.", ["E0007"], server=True),
            },
        }
    },
}


rag_paths = {
    "/api/v1/rag/annotations": {
        "post": {
            "tags": ["RAG Knowledge Base"],
            "operationId": "createAnnotation",
            "summary": "Add a verified TOP_CLASS or POOR_ANTI_PATTERN resume exemplar (PII-redacted & embedded into ChromaDB)",
            "parameters": [user_header],
            "requestBody": {"required": True, "content": {"application/json": {"schema": {"$ref": "#/components/schemas/CreateAnnotationRequest"}}}},
            "responses": {
                "201": {"description": "Annotation saved in MongoDB and synced to ChromaDB.", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/AnnotationResponse"}}}},
                "400": err_response("Validation failure or missing X-User-Id.", ["E0001", "E0040"]),
                "409": err_response("Duplicate exemplar already annotated.", ["E0006"]),
            },
        },
        "get": {
            "tags": ["RAG Knowledge Base"],
            "operationId": "listAnnotations",
            "summary": "List annotated TOP_CLASS and POOR_ANTI_PATTERN resume exemplars",
            "parameters": [
                user_header,
                {"name": "tier", "in": "query", "required": False, "schema": {"$ref": "#/components/schemas/ExemplarTier"}},
                {"name": "roleFamily", "in": "query", "required": False, "schema": {"$ref": "#/components/schemas/RoleFamily"}},
                {"name": "verified", "in": "query", "required": False, "schema": {"type": "boolean"}},
                {"name": "page", "in": "query", "required": False, "schema": {"type": "integer", "default": 0}},
                {"name": "size", "in": "query", "required": False, "schema": {"type": "integer", "default": 20}},
            ],
            "responses": {
                "200": {"description": "Paginated annotations.", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/AnnotationListResponse"}}}},
                "400": err_response("Invalid pagination or missing header.", ["E0001", "E0040"]),
            },
        },
    },
    "/api/v1/rag/annotations/{annotationId}/verify": {
        "patch": {
            "tags": ["RAG Knowledge Base"],
            "operationId": "verifyAnnotation",
            "summary": "Promote an auto-harvested exemplar to verified=true",
            "parameters": [user_header, {"name": "annotationId", "in": "path", "required": True, "schema": {"type": "string", "example": "ANN-00000001"}}],
            "responses": {
                "200": {"description": "Exemplar verified.", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/AnnotationResponse"}}}},
                "404": err_response("Annotation not found.", ["E0053"]),
            },
        }
    },
    "/api/v1/rag/annotations/{annotationId}": {
        "delete": {
            "tags": ["RAG Knowledge Base"],
            "operationId": "deleteAnnotation",
            "summary": "Delete an exemplar from MongoDB and ChromaDB",
            "parameters": [user_header, {"name": "annotationId", "in": "path", "required": True, "schema": {"type": "string", "example": "ANN-00000001"}}],
            "responses": {
                "204": {"description": "Annotation deleted."},
                "404": err_response("Annotation not found.", ["E0053"]),
            },
        }
    },
    "/api/v1/resumes/{resumeId}/feedback": {
        "post": {
            "tags": ["RAG Knowledge Base"],
            "operationId": "submitResumeFeedback",
            "summary": "Submit feedback/rewrite on a completed resume to personalize & improve future ratings",
            "parameters": [user_header, resume_id_param],
            "requestBody": {"required": True, "content": {"application/json": {"schema": {"$ref": "#/components/schemas/ResumeFeedbackRequest"}}}},
            "responses": {
                "200": {"description": "Personalization profile and exemplar store updated.", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/UserRagProfileResponse"}}}},
                "403": err_response("Access denied.", ["E0005"]),
                "404": err_response("Resume job not found.", ["E0004"]),
            },
        }
    },
    "/api/v1/rag/profile": {
        "get": {
            "tags": ["RAG Knowledge Base"],
            "operationId": "getUserRagProfile",
            "summary": "Get caller's RAG personalization profile & score trajectory",
            "parameters": [user_header],
            "responses": {"200": {"description": "User personalization profile.", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/UserRagProfileResponse"}}}}},
        },
        "put": {
            "tags": ["RAG Knowledge Base"],
            "operationId": "updateUserRagProfile",
            "summary": "Update caller's target role family, seniority bar, and strictness bias",
            "parameters": [user_header],
            "requestBody": {"required": True, "content": {"application/json": {"schema": {"$ref": "#/components/schemas/UserRagProfileRequest"}}}},
            "responses": {"200": {"description": "Updated profile.", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/UserRagProfileResponse"}}}}},
        },
    },
    "/api/v1/rag/reindex": {
        "post": {
            "tags": ["RAG Knowledge Base"],
            "operationId": "reindexChromaFromMongo",
            "summary": "Rebuild ChromaDB collections cleanly from MongoDB source-of-truth records",
            "parameters": [user_header],
            "responses": {
                "200": {"description": "Reindex completed.", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/RagReindexResponse"}}}},
                "502": err_response("ChromaDB unavailable.", ["E0052"], server=True),
            },
        }
    },
    "/api/v1/rag/stats": {
        "get": {
            "tags": ["RAG Knowledge Base"],
            "operationId": "getRagStats",
            "summary": "Get RAG knowledge-base metrics and ChromaDB health",
            "parameters": [user_header],
            "responses": {"200": {"description": "RAG statistics.", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/RagStatsResponse"}}}}},
        }
    },
}


def spec(title, description, spec_paths, spec_tags):
    return {
        "openapi": "3.1.0",
        "info": {"title": title, "version": "1.0.0", "description": description},
        "servers": [{"url": "http://localhost:8080", "description": "Local"}],
        "tags": spec_tags,
        "paths": spec_paths,
        "components": {"schemas": schemas},
    }


resume_tags = [{"name": "Resume Analysis", "description": "Resume upload (PDF, DOCX, TXT) and 3-agent deep analysis"}]
rag_tags = [{"name": "RAG Knowledge Base", "description": "Self-improving ChromaDB + LangChain4j exemplars, feedback, and personalization"}]

with open(ROOT + "/src/main/resources/api-docs/resume-api.json", "w") as f:
    json.dump(spec("Resume Deep-Analysis API", "Upload PDF, DOCX, or TXT resumes and retrieve ATS, AI-slop, 6-second scan, structure, and technical scores with a suggestion for every point.", paths, resume_tags), f, indent=2)
    f.write("\n")

with open(ROOT + "/src/main/resources/api-docs/rag-api.json", "w") as f:
    json.dump(spec("Self-Improving RAG & Personalization API", "LangChain4j + ChromaDB V2 annotated exemplars (TOP_CLASS & POOR_ANTI_PATTERN), feedback loop, and per-user personalization.", rag_paths, rag_tags), f, indent=2)
    f.write("\n")

all_paths = {**paths, **rag_paths}
with open(ROOT + "/src/main/resources/api-docs/openapi.json", "w") as f:
    json.dump(spec("LLM Playground Platform API", "Unified API for Resume Deep-Analysis and Self-Improving LangChain4j + ChromaDB RAG.", all_paths, resume_tags + rag_tags), f, indent=2)
    f.write("\n")

print("Generated OpenAPI specs with Swagger UI examples.")
