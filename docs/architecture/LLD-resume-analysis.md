# Low-Level Design (LLD) — Implementation-Ready Specification

## Resume Deep-Analysis & 3-Agent MCP Pipeline (`v1.0.0`)

- **Author**: Loki (Senior Software Engineer III — L5)
- **Approver**: Odin (Staff Software Engineer — L6+)
- **Implementer**: Thor (Software Engineer — L4)
- **Status**: `APPROVED`
- **Date**: `2026-12-16`
- **Target Release**: `v1.0.0`
- **Parent HLD / ADRs**: [HLD-resume-analysis.md](./HLD-resume-analysis.md), [ADR-001](./ADR-001-dual-llm-and-docker-mcp.md)

---

## 1. Class & Package Architecture

### 1.1 Concrete Package Mapping
```text
com.techendear.app.
├── application/
│   ├── controller/ResumeAnalysisController.java
│   └── service/
│       ├── ResumeWorkflowService.java
│       ├── impl/ResumeWorkflowServiceImpl.java
│       └── mapper/ResumeServiceMapper.java
├── core/
│   ├── fileprocessor/
│   │   ├── FileFormatType.java
│   │   ├── FileProcessor.java
│   │   ├── FileProcessorRegistry.java
│   │   ├── PdfFileProcessor.java
│   │   ├── TikaFileProcessor.java
│   │   ├── model/ExtractedDocument.java
│   │   └── validator/FileMagicNumberValidator.java
│   ├── ai/
│   │   ├── ChatClientPort.java
│   │   ├── SpringAiChatClientAdapter.java
│   │   ├── config/DualAiProviderConfig.java
│   │   └── prompt/UntrustedPromptBuilder.java
│   └── async/PipelineVirtualThreadConfig.java
├── resume/
│   ├── constant/
│   │   ├── AgentStage.java
│   │   ├── AnalysisStatus.java
│   │   ├── HiringVerdict.java
│   │   └── OptimizationPriority.java
│   ├── model/
│   │   ├── entity/ResumeJobEntity.java
│   │   ├── request/ResumeUploadRequest.java
│   │   └── response/
│   │       ├── AiSlopAnalysis.java
│   │       ├── AgentStageAudit.java
│   │       ├── ExtractedResumeProfile.java
│   │       ├── OptimizationArea.java
│   │       ├── ResumeAnalysisResponse.java
│   │       ├── ResumeUploadResponse.java
│   │       ├── ScoredCriterion.java
│   │       └── SixSecondScanEvaluation.java
│   └── repository/ResumeJobRepository.java
├── agent/
│   ├── model/
│   │   ├── DeveloperAgentOutput.java
│   │   ├── HiringManagerAgentOutput.java
│   │   └── HrAgentOutput.java
│   ├── extractor/DeveloperSubmissionAgent.java
│   ├── hr/HrScreeningAgent.java
│   ├── hiringmanager/HiringManagerTechnicalAgent.java
│   ├── synthesizer/ResultOptimizationSynthesizer.java
│   └── pipeline/ResumePipelineOrchestrator.java
├── mcp/
│   ├── model/
│   │   ├── AiSlopSignalReport.java
│   │   ├── DocumentStructureReport.java
│   │   └── StageCheckpointResult.java
│   ├── tools/ResumeMcpTools.java
│   └── client/McpCoordinatorGateway.java
├── common/
│   ├── config/DefaultMapperConfig.java, MongoAuditConfig.java, OpenApiConfig.java
│   ├── constant/IndexOption.java
│   ├── identifier/Base32IdGen.java, Identifier.java, Base32IdGenListener.java, MongoBase32IdGen.java
│   ├── mapper/BaseMapper.java, MapperFactory.java, MapperType.java
│   ├── model/BaseEntity.java, Base32IdSeq.java
│   ├── mongo/MongoIndexInitializer.java
│   ├── props/FileUploadProps.java, MongoIndexProps.java, PipelineProps.java
│   └── util/LogSanitizerUtils.java
└── exception/
    ├── config/MessageConfig.java
    ├── constant/ErrorType.java
    ├── model/AppErrorModel.java, ServerErrorModel.java
    ├── AppException.java
    ├── ServerException.java
    └── ExceptionAdvice.java
```

### 1.2 Class Diagram
```mermaid
classDiagram
    class ResumeAnalysisController {
        -ResumeWorkflowService workflowService
        +uploadResume(String userId, MultipartFile file, String targetRole, String jobDescription) ResponseEntity~ResumeUploadResponse~
        +getAnalysis(String userId, String resumeId) ResponseEntity~ResumeAnalysisResponse~
    }
    class ResumeWorkflowService {
        <<interface>>
        +uploadResume(ResumeUploadRequest, MultipartFile) ResumeUploadResponse
        +getAnalysis(String userId, String resumeId) ResumeAnalysisResponse
    }
    class ResumePipelineOrchestrator {
        -McpCoordinatorGateway mcpGateway
        -DeveloperSubmissionAgent developerAgent
        -HrScreeningAgent hrAgent
        -HiringManagerTechnicalAgent hiringManagerAgent
        -ResultOptimizationSynthesizer synthesizer
        +executePipeline(String jobId) void
    }
    ResumeAnalysisController --> ResumeWorkflowService
    ResumeWorkflowService ..> ResumePipelineOrchestrator
```

---

## 2. Data, Persistence & Index Design (MongoDB 7.0)

### 2.1 Document Entity (`resume_jobs`)
- Extends `BaseEntity` (`createdBy`, `createdAt`, `updatedBy`, `updatedAt`) and uses `@Base32IdGen` + `@Identifier String resumeId`.
- Stores immutable value snapshots for `extractedProfile`, `documentStructure`, `aiSlopSignals`, `atsScore`, `aiSlop`, `hrSixSecondScan`, `hiringManagerSixSecondScan`, `resumeStructure`, `textStructure`, `impactQuantification`, `technicalCredibility`, `skillTraceability`, `optimizationAreas`, and `stageAudits`.

### 2.2 Centralized Index Entries (`src/main/resources/config/index-config.yml`)

| Repository Method | Filter / Sort Fields | Index Name in `index-config.yml` | Key Order & Uniqueness |
| :--- | :--- | :--- | :--- |
| `findByResumeId(String)` | `resumeId` | `uniq_resume_id` | `{resumeId: 1}` (`unique: true`) |
| `findFirstByUserIdAndContentSha256OrderByCreatedAtDesc(...)` | `userId`, `contentSha256`, `createdAt` | `idx_user_hash_created` | `{userId: 1, contentSha256: 1, createdAt: -1}` |
| `findByUserIdOrderByCreatedAtDesc(String)` | `userId`, `createdAt` | `idx_user_created` | `{userId: 1, createdAt: -1}` |

---

## 3. API Contract & Canonical Error Mapping

| HTTP Method | Path | Headers | Success Status | Error Statuses (`ErrorType`) |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/resumes` | `X-User-Id`, `Content-Type: multipart/form-data` | `202 Accepted` | `400 (E0001/E0039/E0040/E0041)`, `413 (E0042)`, `415 (E0038/E0043)`, `422 (E0044)` |
| `GET` | `/api/v1/resumes/{resumeId}/analysis` | `X-User-Id` | `200 OK` | `400 (E0001/E0040)`, `403 (E0005)`, `404 (E0004)` |

---

## 4. The 6 Mandatory Flows

### 4.1 Business Flow
```mermaid
flowchart LR
    Upload["Candidate Uploads Resume\n(PDF / DOCX / TXT)"] --> Extract["Stage 1: Extract\nAgent 1 - Developer Intake (Ollama)"]
    Extract --> HrScan["Stage 2A: Analyze\nAgent 2 - HR Screening (Gemini)\nATS + AI Slop % + 6s Scan"]
    HrScan --> HmScan["Stage 2B: Analyze\nAgent 3 - Hiring Manager (Gemini)\n6s Tech Scan + XYZ Impact"]
    HmScan --> Result["Stage 3: Result\nComposite Score + Per-Point Suggestions\n+ Optimization Areas"]
```

### 4.2 Technical Flow
```mermaid
sequenceDiagram
    autonumber
    participant C as "Client"
    participant Ctrl as "ResumeAnalysisController"
    participant Svc as "ResumeWorkflowServiceImpl"
    participant FP as "FileProcessorRegistry"
    participant Repo as "ResumeJobRepository"
    participant Orch as "ResumePipelineOrchestrator"
    participant MCP as "McpCoordinatorGateway"
    participant Ollama as "DeveloperSubmissionAgent (Ollama)"
    participant Gemini as "Hr & HiringManager Agents (Gemini)"

    C->>Ctrl: POST /api/v1/resumes (X-User-Id, file, targetRole)
    Ctrl->>Svc: uploadResume(request, file)
    Svc->>FP: validateAndExtract(file)
    FP-->>Svc: ExtractedDocument (text, pageCount, sha256)
    Svc->>Repo: save(ResumeJobEntity status=UPLOADED)
    Svc--)Orch: submit on Virtual Thread
    Svc-->>C: 202 Accepted (ResumeUploadResponse)
    Orch->>MCP: parseDocumentStructure & checkpoint(EXTRACTING)
    Orch->>Ollama: extract(ExtractedDocument)
    Orch->>MCP: computeAiSlopSignals & checkpoint(ANALYZING_HR)
    Orch->>Gemini: evaluateHr & checkpoint(ANALYZING_HIRING_MANAGER)
    Orch->>Gemini: evaluateHiringManager & checkpoint(SYNTHESIZING)
    Orch->>Repo: save(status=COMPLETED, scorecard & optimizationAreas)
    C->>Ctrl: GET /api/v1/resumes/{resumeId}/analysis (X-User-Id)
    Ctrl->>Svc: getAnalysis(userId, resumeId)
    Svc->>Repo: findByResumeId(resumeId) + owner check
    Svc-->>C: 200 OK (ResumeAnalysisResponse)
```

### 4.3 API Flow
- **`POST /api/v1/resumes`**: Multipart fields `file` (required binary), `targetRole` (optional, `<= 120` chars), `jobDescription` (optional, `<= 5000` chars); header `X-User-Id` (required, `1..64` chars). Returns `202 Accepted` with `{ "resumeId": "...", "userId": "...", "fileName": "...", "status": "UPLOADED", "submittedAt": "..." }`.
- **`GET /api/v1/resumes/{resumeId}/analysis`**: Header `X-User-Id` (required). Returns `200 OK` with `ResumeAnalysisResponse` containing `overallScore`, `verdict`, `atsScore`, `aiSlop`, `hrSixSecondScan`, `hiringManagerSixSecondScan`, `resumeStructure`, `textStructure`, `impactQuantification`, `technicalCredibility`, `skillTraceability`, `optimizationAreas`, and `stageAudits`.

### 4.4 Error Flow
All domain exceptions (`AppException`) render `AppErrorModel` (`errorCode`, `message`, `timestamp`), and server exceptions (`ServerException`) render `ServerErrorModel` (`errorCode`, `message`, `timestamp`, `uri`) via `ExceptionAdvice` synced character-for-character with `src/main/resources/messages/message.yml`.

### 4.5 Retry & Idempotency Flow
- Duplicate identical resume upload (`(userId, contentSha256)`) when an identical `COMPLETED` or active job already exists returns the existing `ResumeUploadResponse` when `idempotentReuse=true` (or creates a fresh job when target role differs), preventing wasted LLM tokens on accidental client retries.
- `GET /api/v1/resumes/{resumeId}/analysis` is naturally idempotent.

### 4.6 State Flow
```mermaid
stateDiagram-v2
    [*] --> UPLOADED
    UPLOADED --> EXTRACTING
    EXTRACTING --> ANALYZING_HR
    ANALYZING_HR --> ANALYZING_HIRING_MANAGER
    ANALYZING_HIRING_MANAGER --> SYNTHESIZING
    SYNTHESIZING --> COMPLETED
    EXTRACTING --> FAILED
    ANALYZING_HR --> FAILED
    ANALYZING_HIRING_MANAGER --> FAILED
    SYNTHESIZING --> FAILED
    COMPLETED --> [*]
    FAILED --> [*]
```

---

## 5. Hermetic Test & Verification Plan
- **Unit Tests**: `FileMagicNumberValidatorTest`, `PdfFileProcessorTest`, `TikaFileProcessorTest`, `ResumeMcpToolsTest`, `DeveloperSubmissionAgentTest`, `HrScreeningAgentTest`, `HiringManagerTechnicalAgentTest`, `ResultOptimizationSynthesizerTest`, `ResumePipelineOrchestratorTest`, `ResumeWorkflowServiceImplTest`, `LogSanitizerUtilsTest`, `ExceptionAdviceTest`.
- **Testcontainers Integration Tests**: `ResumeAnalysisControllerIntegrationTest` (`mongo:7.0` + hermetic `ChatClientPort` stubs covering full 3-agent async lifecycle, BVA, BOLA `403`, corrupt/oversized/spoofed files, not-found `404`), `OpenApiIntegrationTest`.
- **Dual Bruno Suites**: `bruno/regression-test/resume/*.bru` + `bruno/raw-requests/resume/*.bru` + `./regression.sh`.

---

## 6. Gate Sign-Off
- [x] **Phase 4 — Odin (Staff L6+) LLD Approval**: `APPROVED` (`2026-12-16`)
- [x] **Phase 5 — Loki (SDE3 L5) 14-Point Code Review**: `APPROVED` (`2026-12-17` — 33 hermetic tests passing, 98.59% line / 100% class & method JaCoCo coverage, zero Swagger annotations, zero core domain leaks, ESR indexes verified)
- [x] **Phase 5 — Odin (Staff L6+) Final Merge Sign-Off**: `APPROVED` (`2026-12-17` — Dual-LLM isolation, MCP sequential coordination, 3-way API parity, Spotless & Docker Compose validated)
