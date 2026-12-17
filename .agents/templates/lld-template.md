# Low-Level Design (LLD) — Implementation-Ready Specification

## [Feature / Module Name]

- **Author**: Loki (Senior Software Engineer III — L5)
- **Approver**: Odin (Staff Software Engineer — L6+)
- **Implementer**: Thor (Software Engineer — L4)
- **Status**: `[DRAFT | UNDER REVIEW | APPROVED | SUPERSEDED]`
- **Date**: `[YYYY-MM-DD]`
- **Target Release**: `[e.g., v1.0.0]`
- **Parent HLD / ADRs**: `[Link to HLD and relevant ADRs]`

---

## 1. Class & Package Architecture

### 1.1 Concrete Package Mapping
```text
com.techendear.app.
├── application/
│   ├── controller/          # [e.g., ResumeAnalysisController] (thin, zero Swagger annotations)
│   └── service/             # [e.g., ResumeWorkflowService]
│       ├── impl/            # [e.g., ResumeWorkflowServiceImpl] (stateless singleton)
│       └── mapper/          # [e.g., ResumeServiceMapper] (@Mapper(config = DefaultMapperConfig.class))
├── core/
│   ├── fileprocessor/       # [FileProcessor, TikaFileProcessor, FileMagicNumberValidator]
│   └── ai/                  # [DualAiProviderConfig, PromptTemplateResolver]
├── resume/
│   ├── constant/            # [AnalysisStatus, AgentStage, FileFormat]
│   ├── model/
│   │   ├── entity/          # [ResumeJobEntity @Document extending BaseEntity]
│   │   ├── request/         # [Immutable Java 27 record DTOs with Jakarta validation]
│   │   └── response/        # [Immutable Java 27 record DTOs with per-point suggestions]
│   └── repository/          # [ResumeJobRepository extends MongoRepository<ResumeJobEntity, String>]
├── agent/                   # [DeveloperSubmissionAgent, HrScreeningAgent, HiringManagerTechnicalAgent, ResultOptimizationSynthesizer]
├── mcp/                     # [McpCoordinatorClientConfig, ResumeMcpTools]
└── exception/
    └── constant/            # [Canonical ErrorType entries synced with messages/message.yml]
```

### 1.2 Class Diagram
```mermaid
classDiagram
    class ResumeAnalysisController {
        -ResumeWorkflowService service
        +uploadResume(String userId, MultipartFile file, String targetRole) ResponseEntity~ResumeUploadResponse~
        +getAnalysis(String userId, String resumeId) ResponseEntity~ResumeAnalysisResponse~
    }
    class ResumeWorkflowService {
        <<interface>>
        +uploadResume(ResumeUploadRequest, MultipartFile) ResumeUploadResponse
        +getAnalysis(String userId, String resumeId) ResumeAnalysisResponse
    }
    class ResumeWorkflowServiceImpl {
        -FileProcessor fileProcessor
        -ResumePipelineOrchestrator orchestrator
        -ResumeJobRepository repository
        -ResumeServiceMapper mapper
    }
    class ResumeJobRepository {
        <<interface>>
        +findByResumeIdAndUserId(String resumeId, String userId) Optional~ResumeJobEntity~
    }
    ResumeAnalysisController --> ResumeWorkflowService
    ResumeWorkflowServiceImpl ..|> ResumeWorkflowService
    ResumeWorkflowServiceImpl --> ResumeJobRepository
```

---

## 2. Data, Persistence & Index Design (MongoDB 7.0)

### 2.1 Document Entity
- **Collection Name**: `[collection_name]` (e.g., `resume_jobs`)
- **Auditing**: Extends `BaseEntity` (`@CreatedBy`, `@CreatedDate`, `@LastModifiedBy`, `@LastModifiedDate`).
- **ID Strategy**: MongoDB `@Id String id` + `@Base32IdGen` `@Identifier String resumeId`.
- **Immutability**: Defensive collection getters (`Collections.unmodifiableList(...)`).

```java
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
@Base32IdGen
@Document(collection = "resume_jobs")
public class ResumeJobEntity extends BaseEntity {
    @Id
    private String id;
    @Identifier
    private String resumeId;
    private String userId;
    private String contentSha256;
    private AnalysisStatus status;
    private List<OptimizationArea> optimizationAreas;

    public List<OptimizationArea> getOptimizationAreas() {
        return optimizationAreas == null ? List.of() : Collections.unmodifiableList(optimizationAreas);
    }
}
```

### 2.2 Centralized Index Entries (`src/main/resources/config/index-config.yml`)
Every repository query MUST be backed by an ESR-aligned index entry in `config/index-config.yml`:

| Repository Method | Filter / Sort Fields | Index Name in `index-config.yml` | Key Order & Uniqueness |
| :--- | :--- | :--- | :--- |
| `findByResumeIdAndUserId(String, String)` | `resumeId`, `userId` | `uniq_resume_id` | `{resumeId: 1}` (`unique: true`) |
| `findFirstByUserIdAndContentSha256OrderByCreatedAtDesc(...)` | `userId`, `contentSha256`, `createdAt` | `idx_user_sha256_created` | `{userId: 1, contentSha256: 1, createdAt: -1}` |

---

## 3. API Contract & Canonical Error Mapping

### 3.1 Endpoints Summary
| HTTP Method | Path | Request Type | Success Status | Error Statuses (`ErrorType`) |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/resumes` | `multipart/form-data` | `202 Accepted` | `400 (E0039/E0040/E0041)`, `413 (E0042)`, `415 (E0043)`, `422 (E0044)` |
| `GET` | `/api/v1/resumes/{resumeId}/analysis` | Path + Header/Query | `200 OK` | `400 (E0001)`, `403 (E0005)`, `404 (E0004)`, `502 (E0050)`, `504 (E0051)` |

### 3.2 Request / Response Records & Validation Bounds
```java
public record ScoredCriterion(
        int score,
        String verdict,
        List<String> findings,
        String suggestion) {}
```

### 3.3 Static OpenAPI 3.1 & Error Mapping Contract
- Spec file: `src/main/resources/api-docs/<module>-api.json` + mirrored in `src/main/resources/api-docs/openapi.json`.
- Registration: `src/main/resources/config/springdoc-config.yml` + asserted in `OpenApiIntegrationTest`.
- Every error payload uses `AppErrorModel` (`errorCode`, `message`, `timestamp`) mapped verbatim to `ErrorType` and `src/main/resources/messages/message.yml`.

---

## 4. Concurrency, Performance & Security Invariants

- **Statelessness**: Zero mutable fields in controllers, services, file processors, agents, MCP tools, or mappers.
- **Dual-LLM & MCP Isolation**: Explicit `@Qualifier("extractionChatClient")` (Ollama) and `@Qualifier("analysisChatClient")` (Google GenAI); sequential agent barriers coordinated via MCP.
- **File & Prompt Safety**: Magic-byte verification, max file-size bounds, `<untrusted_resume_content>` prompt delimiters, and `LogSanitizerUtils.sanitizeForLog(...)`.

---

## 5. The 6 Mandatory Flows
Document all 6 flows per [`.agents/references/ai-flow-standards.md`](../references/ai-flow-standards.md):
1. **Business Flow** (`flowchart TD`)
2. **Technical Flow** (`sequenceDiagram` with `autonumber`)
3. **API Flow** (exact HTTP contract + JSON examples)
4. **Error Flow** (exception -> `ExceptionAdvice` -> `AppErrorModel` / `ServerErrorModel`)
5. **Retry & Idempotency Flow** (SHA-256 deduplication, stage checkpointing & timeout handling)
6. **State Flow** (`stateDiagram-v2` lifecycle & forbidden transitions)

---

## 6. Hermetic Test & Verification Plan (Mandate for Thor)
- **Unit Tests** (JUnit 5 + Mockito + AssertJ): 100% of business branches, file processors, MCP tools, 3 sequential agents, BVA, and error translation.
- **Controller & Testcontainers Integration Tests** (`@SpringBootTest` + `MockMvc` + `BaseTestSetup` with `mongo:7.0` + deterministic LLM/MCP stubs): Real query execution, unique index enforcement from `index-config.yml`, auditing timestamps, `OpenApiIntegrationTest` parity.
- **Coverage Goal**: Pass CI hard gate (`>= 95%` line coverage) and meet `100%` critical branch coverage target.
- **Dual Bruno Collections**:
  - `bruno/regression-test/<module>/*.bru` (happy upload & analysis, validation, unsupported file type, BOLA, not-found; in-memory `bru.setVar` caching only).
  - `bruno/raw-requests/<module>/*.bru` (standalone documented request templates).

---

## 7. Gate Sign-Off
- [ ] **Phase 4 — Odin (Staff L6+) LLD Approval**: `[PENDING | APPROVED]`
- [ ] **Phase 5 — Loki (SDE3 L5) 14-Point Code Review**: `[PENDING | APPROVED]`
- [ ] **Phase 5 — Odin (Staff L6+) Final Merge Sign-Off**: `[PENDING | APPROVED]`
