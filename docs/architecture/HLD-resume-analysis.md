# High-Level Design (HLD) — Google Design Doc Standard

## Resume Deep-Analysis & 3-Agent MCP Pipeline

- **Author**: Odin (Staff Software Engineer — L6+)
- **Reviewer**: Loki (Senior Software Engineer III — L5)
- **Status**: `APPROVED`
- **Date**: `2026-12-16`
- **Version**: `1.0.0`
- **Related ADRs**: [ADR-001](./ADR-001-dual-llm-and-docker-mcp.md)

---

## 1. Context, Scope & Objectives
- **Problem Statement**: Candidates uploading resumes lack objective, multi-perspective engineering feedback across ATS parsing compatibility, AI-generated "slop" saturation, recruiter 6-second visual triage, and hiring-manager 6-second technical scrutiny — coupled with concrete rewrite suggestions for every single weakness.
- **Goals**:
  1. Expose `POST /api/v1/resumes` (`202 Accepted`) for validated resume ingestion (`PDF`, `DOCX`, `TXT`) and `GET /api/v1/resumes/{resumeId}/analysis` (`200 OK`) for owner-scoped deep analysis retrieval.
  2. Execute a deterministic `Extract -> Analyze -> Result` pipeline driven sequentially by 3 specialized agents (`1. Developer Submission [Ollama]` -> `2. HR Screening [Google Gemini]` -> `3. Hiring Manager Technical Screening [Google Gemini]`), coordinated by local MCP tools.
  3. Attach an actionable `suggestion` to every scored parameter and sub-point, plus ranked `optimizationAreas`.
- **Non-Goals**:
  - Full OAuth2/OIDC user identity provider (owner scoping uses `X-User-Id` header in v1.0, extensible to JWT).
  - OCR on pure rasterized image-only scans (rejected cleanly with `422 UNPROCESSABLE_DOCUMENT E0044`).
- **Assumptions & Dependencies**: MongoDB `7.0`, local Ollama (`gemma3:270m`), Google GenAI (`gemini-3.5-flash-lite`), and local Docker MCP Coordinator.

---

## 2. Domain Modeling & System Invariants

### 2.1 Bounded Contexts & Ownership
- `application`: Thin HTTP controllers, workflow orchestration service, and MapStruct `DefaultMapperConfig` mappers.
- `core`: Domain-agnostic reusable infrastructure (`fileprocessor`, `ai`, `async`) — **zero imports from `resume`, `agent`, or `application`**.
- `resume`: `ResumeJobEntity` Aggregate Root, immutable request/response `record`s, and `ResumeJobRepository`.
- `agent`: Sequential 3-agent pipeline (`DeveloperSubmissionAgent`, `HrScreeningAgent`, `HiringManagerTechnicalAgent`, `ResultOptimizationSynthesizer`).
- `mcp`: Spring AI MCP tools (`ResumeMcpTools`) and local/Docker MCP coordinator gateway (`McpCoordinatorGateway`).
- `common` & `exception`: `BaseEntity`, `@Base32IdGen`, `MongoIndexInitializer`, `ErrorType`, `messages/message.yml`, and `ExceptionAdvice`.

### 2.2 Aggregate Roots & Invariants
- **Aggregate Root**: `ResumeJobEntity` (Collection: `resume_jobs`)
- **Non-Negotiable Invariants**:
  1. Every judged dimension (`atsScore`, `aiSlop`, `hrSixSecondScan`, `hiringManagerSixSecondScan`, `resumeStructure`, `textStructure`, `impactQuantification`, `technicalCredibility`) MUST contain a clamped score (`0..100`), findings, and a non-blank `suggestion`.
  2. `resumeId` (`@Base32IdGen`) is globally unique (`uniq_resume_id` in `config/index-config.yml`).
  3. Cross-user access to `resumeId` with a mismatched `X-User-Id` MUST fail closed with `403 ACCESS_DENIED (E0005)`.
  4. Stage transitions follow monotonic progression (`UPLOADED -> EXTRACTING -> ANALYZING_HR -> ANALYZING_HIRING_MANAGER -> SYNTHESIZING -> COMPLETED` or `FAILED`).

---

## 3. System Architecture & Topology

### 3.1 Component Diagram
```mermaid
flowchart TD
    Client["Client / Bruno"] --> App["llm-playground (Spring Boot 4.2 / Java 27)"]
    App --> Core["core.fileprocessor (Magic-Byte Validator + PDFBox / Tika)"]
    App --> MCP["Local Docker MCP Coordinator (:8090 / Spring AI MCP)"]
    App --> Ollama["Local Ollama LLM (Agent 1: Extraction)"]
    App --> Gemini["Google GenAI Gemini API (Agents 2 & 3: Analysis)"]
    App --> Mongo[("MongoDB 7.0 (resume_jobs)")]
```

### 3.2 Data Flow & Integration Strategy
1. `POST /api/v1/resumes` validates `X-User-Id` and file magic bytes (`<= 5 MB`), extracts clean text + page/layout stats via `core.fileprocessor`, computes SHA-256 hash, persists `ResumeJobEntity` (`UPLOADED`), dispatches the job onto a bounded Java 27 Virtual Thread, and returns `202 Accepted`.
2. `ResumePipelineOrchestrator` coordinates the 3 agents sequentially via `McpCoordinatorGateway`, persisting checkpoints after each stage.
3. `GET /api/v1/resumes/{resumeId}/analysis` enforces `X-User-Id` ownership and maps `ResumeJobEntity` via `ResumeServiceMapper` to `ResumeAnalysisResponse`.

---

## 4. Quantitative Capacity, Latency & NFR Matrix

### 4.1 Back-of-the-Envelope Estimates
- **Traffic**: `5–20` uploads/min local/team peak; `50–200` poll reads/min.
- **File & Token Bounds**: Max upload `5 MB`; extracted resume text capped at `30,000` chars (`~7,500` tokens); structured completion capped at `~2,500` tokens/agent.
- **Storage Growth**: `~25 KB` per `ResumeJobEntity` (`100,000` analyses `~= 2.5 GB` in MongoDB).

### 4.2 SLIs, SLOs & NFR Targets

| NFR Dimension | Target SLI / SLO | Architectural Strategy |
| :--- | :--- | :--- |
| **Scalability** | Stateless horizontal scale | Stateless singletons, Java 27 Virtual Threads, externalized `secrets.env` |
| **Latency** | Upload P99 `< 300ms`, Poll Read P99 `< 100ms`, Pipeline P95 `< 25s` | Async virtual-thread dispatch + ESR indexes in `config/index-config.yml` |
| **Availability** | `99.9%` API availability | Actuator probes, bounded LLM/MCP timeouts, stage failure isolation |
| **Security** | Zero-trust uploads, prompt isolation, Zero Critical/High CVEs | Magic-byte validator, `<untrusted_resume_content>` delimiters, `LogSanitizerUtils` |
| **Observability** | Golden Signals + Stage Timings | Per-stage checkpoint timestamps & failure diagnostics, Actuator metrics |

---

## 5. Failure Modes, Blast Radius & Security Threat Model

| Failure Scenario / Threat | Blast Radius | Detection Signal | Mitigation & Recovery |
| :--- | :--- | :--- | :--- |
| Spoofed / corrupt binary upload | Single request rejected | `415 E0043` / `422 E0044` | `FileMagicNumberValidator` + Tika/PDFBox exception translation before DB write |
| Prompt injection inside resume | Single job scoring attempt | Delimiter guard + score bounds | `<untrusted_resume_content>` tags + system guardrail + `Math.clamp(0, 100)` |
| Ollama / Gemini / MCP fault | Single async job transitions to `FAILED` | `status=FAILED`, `failedStage` | Recorded cleanly on `ResumeJobEntity`; API remains `200 OK` reporting failure details |
| Cross-user BOLA read attempt | Unauthorized read blocked | `403 E0005` | Owner check comparing normalized `X-User-Id` against `entity.getUserId()` |

---

## 6. Alternatives Considered & Trade-Offs
- **Synchronous Blocking Upload (`POST` waits 20s)**: Rejected due to HTTP proxy timeout risks and poor UX during 3 sequential LLM agent calls.
- **Unqualified Auto-Configured `ChatClient`**: Rejected because Ollama and Google GenAI must coexist in one runtime.

---

## 7. Rollout, Backward Compatibility & Rollback Plan
- **Contract Evolution**: Versioned under `/api/v1/resumes`; additive response fields only.
- **Index & Docker Rollout**: `MongoIndexInitializer` creates indexes idempotently on startup; `docker/docker-compose.yml` isolates local services.
- **Rollback Plan**: Revert container tag / git commit; MongoDB collections remain backward-compatible.

---

## 8. Sign-Off & Handover to LLD
- [x] **Odin (Staff L6+) Approval**: `APPROVED` — Date: `2026-12-16`
- [x] Handed over to **Loki (SDE3 L5)** for implementation-ready Low-Level Design (LLD)
