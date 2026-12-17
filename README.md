# `llm-playground` — AI Resume Deep-Analysis, Multi-Agent MCP & Self-Improving RAG Platform

**Stack**: Java 27 · Spring Boot 4.2 · Spring AI 2.1 · LangChain4j 1.25 · Ollama · Google Gemini · Spring AI MCP · ChromaDB 1.1 (API V2) · MongoDB 7.0 · Docker Compose · Bruno CLI

---

## Contents

1. [Overview](#1-overview)
2. [High-Level Architecture](#2-high-level-architecture)
3. [Flow 1 — User & Business Journey](#3-flow-1--user--business-journey)
4. [Flow 2 — Native-Terminal CLI & Public JD Link Extraction](#4-flow-2--native-terminal-cli--public-jd-link-extraction)
5. [Flow 3 — Multi-Agent Orchestration & Local MCP](#5-flow-3--multi-agent-orchestration--local-mcp)
6. [Flow 4 — Self-Improving & Personalized RAG (LangChain4j + ChromaDB V2)](#6-flow-4--self-improving--personalized-rag-langchain4j--chromadb-v2)
7. [Flow 5 — End-to-End Technical Sequence](#7-flow-5--end-to-end-technical-sequence)
8. [Flow 6 — Job Lifecycle & State Transitions](#8-flow-6--job-lifecycle--state-transitions)
9. [Flow 7 — Idempotency, Retry & Startup Checkpoint Recovery](#9-flow-7--idempotency-retry--startup-checkpoint-recovery)
10. [Flow 8 — Error Handling & Security Guardrails](#10-flow-8--error-handling--security-guardrails)
11. [REST API Reference](#11-rest-api-reference)
12. [Deployment, Quick Start & Verification](#12-deployment-quick-start--verification)
13. [Architecture Docs & References](#13-architecture-docs--references)

---

## 1. Overview

Single-prompt LLM resume reviewers suffer from three fundamental limitations:
1. **Score Variance & Missing Evidence**: Asking one generic model to score a resume produces drifting ratings and vague advice without deterministic ATS layout or lexical measurements.
2. **Missing Multi-Persona Funnel**: Real hiring evaluates a resume through distinct lenses — an **ATS parser**, an **HR recruiter doing a 6-second visual scan**, and a **Hiring Manager doing a 6-second technical depth audit**.
3. **Static Rubrics**: Traditional evaluators never learn from top-performing resumes, common anti-patterns, or a candidate's own revision history — and storing raw resumes in a vector database risks leaking PII across users.

`llm-playground` addresses these gaps by combining a **dual-LLM sequential 3-agent pipeline**, a **local Docker MCP coordinator** for deterministic structural/lexical telemetry, and a **contrastive, self-improving LangChain4j + ChromaDB RAG layer**:

- Ingests `PDF`, `DOCX`, and `TXT` resumes alongside a target role and Job Description (typed directly or extracted live from a public LinkedIn or company career link).
- Evaluates **9 quantified dimensions** — ATS Compatibility, AI Slop %, HR 6-Second Scan, Hiring Manager 6-Second Scan, Resume Structure, Text Structure, Impact Quantification (XYZ), Technical Credibility, and Skill Traceability.
- Guarantees a concrete, non-blank actionable **`suggestion`** on every single evaluated point, plus ranked `P0`/`P1`/`P2` optimization areas with Before -> After rewrites.
- Continuously improves through curated benchmarks, human annotations, user feedback, and PII-redacted auto-harvesting while keeping personalization strictly scoped per `X-User-Id`.

| Pillar | Technology | Rationale |
| :--- | :--- | :--- |
| **Dual-LLM Split** | Local **Ollama** (`gemma3:270m`) + Cloud **Google Gemini** (`gemini-3.5-flash-lite`, optional OpenAI/Ollama profiles) | Runs Stage 1 document extraction locally at zero API cost while reserving frontier reasoning for HR and Hiring Manager evaluation. |
| **Local MCP Coordinator** | Dockerized **Spring AI MCP Server** (`:8090/mcp`) | Anchors LLM evaluation in reproducible document layout and AI-slop lexical telemetry plus stage checkpointing. |
| **Contrastive RAG** | **LangChain4j `1.25.0`** + **ChromaDB `1.1.0` (API V2)** + in-process `AllMiniLmL6V2` (384-dim) | Retrieves `TOP_CLASS` and `POOR_ANTI_PATTERN` anchors plus per-user history with zero external embedding keys and full MongoDB rebuildability. |
| **Persistence & Resilience** | **MongoDB `7.0`** + Java 27 Virtual Threads + Startup Recovery Runner | ESR-indexed reads (`< 100 ms`), SHA-256 idempotent uploads, and automatic resumption of interrupted pipelines on restart. |
| **Contract & Quality Gates** | Static OpenAPI 3.1 JSON + Dual Bruno Suites + Testcontainers (`mongo:7.0`, `chromadb:1.1.0`) + JaCoCo `>= 95%` | Zero Swagger annotations in Java, hermetic CI tests, and Bruno-driven regression and CLI execution. |

---

## 2. High-Level Architecture

The platform is built as a **strictly bounded Modular Monolith** paired with **specialized local infrastructure containers** (MongoDB, ChromaDB, MCP Coordinator, and host or containerized Ollama). Avoiding premature microservices and message brokers keeps deployment to a single JAR, eliminates cross-service serialization overhead, and simplifies local debugging and rollback ([ADR-001](./docs/architecture/ADR-001-dual-llm-and-docker-mcp.md)).

### System Topology

```mermaid
flowchart TB
    subgraph Clients["Clients & CLI"]
        CLI["Native Terminal CLI (cli/init.sh)\nBruno CLI + Public JD Web Extractor"]
        Swagger["Swagger UI / OpenAPI 3.1\n(:8080/swagger-ui.html)"]
        Bruno["Bruno Regression Suite\n(./regression.sh)"]
    end

    subgraph App["llm-playground Application (:8080 · Java 27 / Spring Boot 4.2)"]
        API["application\nResumeAnalysisController & RagKnowledgeController"]
        Core["core (Domain-Agnostic)\nFileProcessor (PDFBox/Tika) · Dual ChatClient · LangChain4j RAG · Virtual Threads"]
        Orch["agent\nResumePipelineOrchestrator (3 Sequential Agents + Deterministic Synthesizer)"]
        RagMod["rag\nSeeder · Contrastive Retriever · PII-Safe Auto-Harvester · Feedback Service"]
        MCPClient["mcp\nMcpCoordinatorGateway + ResumeMcpTools"]
    end

    subgraph Infra["Docker Compose Stack & AI Providers"]
        MCP["Docker MCP Coordinator (:8090/mcp)\nSpring AI MCP Server (mcp-server profile)"]
        Ollama["Local Ollama (:11434)\ngemma3:270m (Stage 1 Extraction)"]
        Gemini["Google GenAI / Gemini API\ngemini-3.5-flash-lite (Stages 2 & 3 Analysis)"]
        Chroma[("ChromaDB 1.1.0 (:8000 · API V2)\nresume_exemplars_global\nresume_personalization_user")]
        Mongo[("MongoDB 7.0 (:27017)\nresume_jobs · rag_annotations\nuser_rag_profiles")]
    end

    CLI --> API
    Swagger --> API
    Bruno --> API

    API --> Core
    API --> Orch
    API --> RagMod

    Orch --> MCPClient
    Orch --> Ollama
    Orch --> Gemini
    Orch --> RagMod
    Orch --> Mongo

    MCPClient --> MCP
    RagMod --> Core
    Core --> Chroma
    RagMod --> Mongo
    MCP --> Mongo
```

### Bounded Contexts & Package Dependencies

```mermaid
flowchart LR
    Application["application\nControllers, Workflow Services, Mappers"]
    Agent["agent\nExtractor, HR, HM, Synthesizer, Orchestrator, Recovery"]
    Resume["resume\nResumeJobEntity, DTO Records, Repository"]
    Rag["rag\nAnnotations, User Profiles, Retriever, Harvester, Seeder"]
    Mcp["mcp\n@McpTool Telemetry & Gateway"]
    Core["core (Zero Domain Imports)\nfileprocessor · ai · rag · async"]
    Common["common & exception\nBaseEntity · @Base32IdGen · MongoIndexInitializer · ErrorType · ExceptionAdvice"]

    Application --> Agent
    Application --> Resume
    Application --> Rag
    Application --> Core
    Agent --> Core
    Agent --> Mcp
    Agent --> Rag
    Agent --> Resume
    Rag --> Core
    Resume --> Common
    Rag --> Common
    Application --> Common
```

- **`core` Isolation**: `com.techendear.app.core` houses reusable infrastructure (`PdfFileProcessor`, `DocxFileProcessor`, `TxtFileProcessor`, `FileMagicNumberValidator`, `SpringAiChatClientAdapter`, `LangChain4jVectorStoreAdapter`, `AnnotationPiiRedactor`, `ResumeTextChunker`) and has **zero imports** from `resume`, `agent`, `rag`, or `application`.
- **Non-Functional Targets**:

| Dimension | Target / Bound | Mechanism |
| :--- | :--- | :--- |
| **Upload Latency** | `POST /api/v1/resumes` P99 `< 300 ms` | Synchronous magic-byte and text validation, followed by async Java 27 Virtual Thread dispatch (`202 Accepted`) |
| **Read Latency** | `GET .../analysis` & `GET /resumes` P99 `< 100 ms` | ESR-aligned MongoDB indexes declared centrally in `src/main/resources/config/index-config.yml` |
| **Payload & Token Caps** | Max `5 MB` file, `30,000` chars resume, `15,000` chars JD, `<= 4,500` chars RAG context | Jakarta validation + `FileMagicNumberValidator` + `RagProps` |
| **Security & Isolation** | Fail-closed `X-User-Id` isolation + prompt-injection defense | Owner check (`403 E0005`), `<untrusted_resume_content>` delimiters, `LogSanitizerUtils`, PII redaction |
| **Fault Tolerance** | Zero orphaned jobs across restarts; zero pipeline failure if ChromaDB is down | `ResumePipelineRecoveryRunner` on startup + RAG graceful degradation (`degraded = true`) |

---

## 3. Flow 1 — User & Business Journey

From the user's perspective, the workflow moves linearly from setting role/JD context to iterating on concrete resume improvements:

```mermaid
flowchart LR
    U1["1. Set Context\nLogin + Target Role + Paste JD or Public LinkedIn/Career URL"] --> U2["2. Submit Resume\nUpload PDF / DOCX / TXT\nReceive 202 Accepted + resumeId"]
    U2 --> U3["3. Track 4-Step Pipeline\nExtract (Ollama) -> HR 6s (Gemini + RAG)\n-> HM 6s (Gemini + RAG) -> Result Synthesis"]
    U3 --> U4["4. Review Scorecard\n9 Scored Criteria, 6-Second Scans,\nRanked P0/P1/P2 Before -> After Rewrites"]
    U4 --> U5["5. Feedback & Iterate\nSubmit Feedback / Re-upload Improved Resume\nPersonalized RAG Tracks Progress"]
```

1. **Configure Context**: The user identifies themselves (`X-User-Id`), sets a target role, and provides a Job Description either as plain text or via a public career link.
2. **Submit Resume**: Uploading a `PDF`, `DOCX`, or `TXT` file returns `202 Accepted` immediately with a unique `resumeId` (`RES-XXXXXXXX`) and root state `PENDING`.
3. **Track Live Execution**: Polling `GET /api/v1/resumes/{resumeId}/analysis` returns a clean 4-step `progress` tracker (without `null` clutter) showing which stage is currently running.
4. **Act on Scorecard**: Once `state == SUCCESS`, the endpoint returns the complete extracted profile, 9 scored criteria, HR and Hiring Manager 6-second scans, ranked optimization areas, and RAG telemetry.
5. **Feedback & Revision Loop**: Submitting feedback or uploading a revised resume updates the user's personalized RAG profile so subsequent reviews recognize resolved issues and recurring patterns.

---

## 4. Flow 2 — Native-Terminal CLI & Public JD Link Extraction

To keep iteration fast without trapping the user inside a blocking REPL, the CLI (`cli/`) integrates natively into `zsh`/`bash` via `source cli/init.sh`. It stores session state in terminal environment variables (`RESUME_CLI_USER`, `RESUME_CLI_URL`, `RESUME_CLI_PROFILE`, `RESUME_CLI_JD`, `RESUME_CLI_JD_URL`), persists per-user settings in `cli/.resume-cli-config.json` (gitignored), and executes every API call through **Bruno CLI (`bru run`)** without mutating tracked files.

### Public JD Web Extraction Pipeline (`cli/jd_extractor.py`)

When a user supplies a public job posting URL (via `jd <url>`, `submit --jd-url <url>`, or directly at the `add JD :: ` prompt during `login`/`config --rewrite`), a zero-dependency 3-layer extractor parses the web page:

```mermaid
flowchart LR
    URL["Public Job URL\n(LinkedIn / Greenhouse / Lever / Ashby / Workday / Careers)"] --> Guard["SSRF & URL Guard\nPublic http(s) Only · Redirect Check\nLinkedIn currentJobId Canonicalizer"]
    Guard --> L1["Layer 1: JSON-LD\nschema.org/JobPosting\nTitle, Company, Location, Description"]
    L1 -- "Not Present" --> L2["Layer 2: ATS / LinkedIn Markup\nshow-more-less-html__markup · Workday · Greenhouse · Lever"]
    L2 -- "Not Present" --> L3["Layer 3: Heuristic HTML Scorer\nStrips Nav/Footer/Cookie/Scripts\nPreserves Headings & Bullets"]
    L1 --> Out["Clean Structured JD (<= 12,000 chars)\nSaved to Config + $RESUME_CLI_JD\nAuto-fills Empty Profile + Ready for Bruno Submit"]
    L2 --> Out
    L3 --> Out
```

- **LinkedIn Normalization**: Search and collection URLs containing `currentJobId=<id>` or `/jobs/view/<slug>-<id>` are canonicalized to `https://www.linkedin.com/jobs/view/<id>/`.
- **Security & Compliance**: Blocks loopback, private, and link-local IPs (including HTTP redirects), caps downloads at `2 MB` and `15s`, and never attempts to bypass CAPTCHAs or sign-in walls — instead returning an actionable message prompting the user to paste the JD text.
- **Bruno Compatibility**: `BrunoApiClient._sanitize_env_var(...)` flattens `\r`/`\n` sequences cleanly before passing `--env-var` arguments to `bru run` (whose parser enforces single-line `name=value`).

See [cli/README.md](./cli/README.md) for the full command reference.

---

## 5. Flow 3 — Multi-Agent Orchestration & Local MCP

Running extraction, HR screening, and deep technical evaluation inside a single prompt dilutes persona focus and produces noisy scores. Instead, `ResumePipelineOrchestrator` coordinates **three specialized agents sequentially** across two qualified Spring AI `ChatClient` beans (`DualAiProviderConfig`) and a **Dockerized Spring AI MCP Server (`mcp-coordinator` on `:8090/mcp`)**:

- **`@Qualifier("extractionChatClient")`** -> Local **Ollama** (`gemma3:270m`) handles raw document structuring locally.
- **`@Qualifier("analysisChatClient")`** -> **Google Gemini** (`gemini-3.5-flash-lite`, switchable via `openai` or `ollama` Spring profiles) handles deep HR and Hiring Manager reasoning.
- **Deterministic MCP Tools (`ResumeMcpTools`)** -> Compute reproducible document structure and lexical AI-slop metrics before the LLMs score, anchoring every evaluation in objective data.

### Sequential Agent & MCP Execution Flow

```mermaid
flowchart LR
    Upload["Validated Resume\n(PDFBox / Tika Text + Layout)"] --> MCP1["MCP Tool #1\nparse_document_structure\nSections, Contact, Columns, Density"]
    MCP1 --> A1["Step 1 · Agent 1 (Local Ollama)\nDeveloperSubmissionAgent\nExtracts Candidate Profile, Skills, Experience"]
    A1 --> CP1["MCP Tool #3\ncheckpoint_agent_stage"]

    CP1 --> MCP2["MCP Tool #2\ncompute_ai_slop_signals\nCliché Density, Buzzwords, Passive Voice"]
    MCP2 --> RAG["LangChain4j + ChromaDB\nContrastive RAG Retrieval\nTOP_CLASS + POOR + User History"]
    RAG --> A2["Step 2 · Agent 2 (Google Gemini)\nHrScreeningAgent\nATS · AI Slop % · HR 6s Scan · Structure"]
    A2 --> CP2["MCP Tool #3\ncheckpoint_agent_stage"]

    CP2 --> A3["Step 3 · Agent 3 (Google Gemini)\nHiringManagerTechnicalAgent\nHM 6s Scan · Impact XYZ · Tech Credibility · Traceability"]
    A3 --> CP3["MCP Tool #3\ncheckpoint_agent_stage"]

    CP3 --> S3["Step 4 · Stage 3 (Deterministic Java)\nResultOptimizationSynthesizer\nComposite Score · Verdict · Ranked P0/P1/P2 Fixes"]
    S3 --> Harvest["Post-Success Async Hook\nExemplarHarvester + UserRagProfile Update"]
```

### Stage 3 Deterministic Composite Scoring (`ResultOptimizationSynthesizer`)

Stage 3 executes **no LLM call** — the final score and verdict are computed deterministically in Java (`Math.clamp(Math.round(weighted), 0, 100)`):

| Criterion | Evaluated By | Weight | Contribution |
| :--- | :--- | :---: | :--- |
| **ATS Compatibility** | Agent 2 (HR + MCP Layout) | **20%** | `atsScore * 0.20` |
| **Impact Quantification (XYZ)** | Agent 3 (Hiring Manager) | **15%** | `impactQuantification * 0.15` |
| **HR 6-Second Scan** | Agent 2 (HR) | **10%** | `hrSixSecondScan * 0.10` |
| **Hiring Manager 6-Second Scan** | Agent 3 (Hiring Manager) | **10%** | `hiringManagerSixSecondScan * 0.10` |
| **Resume Structure** | Agent 2 (HR + MCP Sections) | **10%** | `resumeStructure * 0.10` |
| **Text Structure** | Agent 2 (HR) | **10%** | `textStructure * 0.10` |
| **Technical Credibility** | Agent 3 (Hiring Manager) | **10%** | `technicalCredibility * 0.10` |
| **Skill Traceability** | Agent 3 (Hiring Manager) | **10%** | `skillTraceability * 0.10` |
| **AI Slop Free Bonus** | Agent 2 (HR + MCP Lexical) | **5%** | `(100 - aiSlopPercentage) * 0.05` |

- **Hiring Verdict Bands**: `>= 85` -> `STRONG_HIRE_SIGNAL` · `70–84` -> `SHORTLIST` · `50–69` -> `NEEDS_REVISION` · `< 50` -> `REJECT_LIKELY`.
- **Deterministic P0 Guards**: Missing core ATS sections, missing plain-text contact email, or multi-column layout risk detected by MCP are always injected as `P0_CRITICAL` optimization areas alongside Agent 2 and Agent 3 findings.
- **Resilient Structured JSON Parsing**: `SpringAiChatClientAdapter` configures Jackson 3 with `ALLOW_BACKSLASH_ESCAPING_ANY_CHARACTER`, `ALLOW_UNESCAPED_CONTROL_CHARS`, and `ALLOW_TRAILING_COMMA` so minor LLM escape anomalies inside code/snippet strings never break deserialization.

---

## 6. Flow 4 — Self-Improving & Personalized RAG (LangChain4j + ChromaDB V2)

Static prompts cannot adapt to evolving hiring bars or remember how a candidate's resume evolved across revisions. The RAG pipeline grounds Agents 2 and 3 with **contrastive exemplars** (both `TOP_CLASS` benchmarks and `POOR_ANTI_PATTERN` failure cases for the target `roleFamily`) plus **user-scoped history**, while continuously improving as new analyses and feedback arrive ([ADR-002](./docs/architecture/ADR-002-langchain4j-chromadb-rag.md)).

### Storage & Isolation Model

| Store | Collection | Purpose | System of Record |
| :--- | :--- | :--- | :---: |
| **MongoDB 7.0** | `rag_annotations` | Canonical store for all `TOP_CLASS` & `POOR_ANTI_PATTERN` exemplars (seed, human, feedback, auto-harvested) | **Yes** |
| **MongoDB 7.0** | `user_rag_profiles` | Per-user `targetRoleFamily`, score trend history, recurring weaknesses, accepted rewrites & opt-in flag | **Yes** |
| **ChromaDB 1.1 (V2)** | `resume_exemplars_global` | 384-dim embeddings of PII-redacted global exemplars (`tier`, `roleFamily`, `criterion`, `verified`) | Rebuildable Index |
| **ChromaDB 1.1 (V2)** | `resume_personalization_user` | 384-dim embeddings of user revision lessons, strictly filtered by `metadata.userId == X-User-Id` | Rebuildable Index |

- **Zero-Key Local Embeddings**: Uses LangChain4j's in-process quantized `AllMiniLmL6V2QuantizedEmbeddingModel` (384-dim, deterministic offline/CI execution), configurable to Ollama (`nomic-embed-text`) via `app.rag.embedding.provider`.
- **Seed Knowledge Base**: `CuratedExemplarSeeder` idempotently seeds **14 verified `TOP_CLASS` and `POOR_ANTI_PATTERN` exemplars** across `BACKEND`, `STAFF_PRINCIPAL`, `FRONTEND`, `DATA_ML`, `DEVOPS_SRE`, and `GENERAL` on startup.

### Ingestion, Retrieval & Continuous Harvesting Flywheel

```mermaid
flowchart TD
    subgraph Ingestion["1. Knowledge Ingestion & PII Redaction"]
        Seed["CuratedExemplarSeeder\n(14 Verified Benchmarks)"]
        Human["Human Experts\nPOST /api/v1/rag/annotations\nPATCH .../verify"]
        Feedback["User Feedback\nPOST /api/v1/resumes/{id}/feedback\n(Ratings & Accepted Rewrites)"]
        PII["AnnotationPiiRedactor\nRedacts Email, Phone, URLs, Names"]
        MongoRag[("MongoDB 7.0\nrag_annotations & user_rag_profiles")]
        Embed["LangChain4j EmbeddingModel\nAllMiniLmL6V2 (384-dim)"]
        ChromaDB[("ChromaDB 1.1.0 (API V2)\nGlobal + User Collections")]

        Seed --> PII
        Human --> PII
        Feedback --> PII
        PII --> MongoRag
        MongoRag --> Embed
        Embed --> ChromaDB
    end

    subgraph Runtime["2. Contrastive Retrieval During Analysis"]
        Query["Resume + RoleFamily + X-User-Id"] --> Ret["ResumeRagRetriever\nTop-K TOP_CLASS + Top-K POOR_ANTI_PATTERN\n+ User Personalization (userId filter)\nBounded <= 4,500 chars"]
        ChromaDB --> Ret
        Ret --> Agents["Agents 2 & 3 (Gemini)\nGrounded Scoring + Personalized Rewrites\n+ ragTelemetry Attached to Response"]
        Ret -. "If ChromaDB Offline" .-> Degrade["Graceful Degradation\nragTelemetry.degraded = true\nPipeline Continues Normally"]
    end

    subgraph Flywheel["3. Anti-Drift Auto-Harvesting"]
        Agents --> Completed["Completed Analysis\n(state = SUCCESS)"]
        Completed --> Gate{"Auto-Harvest Gate\nScore >= 88 & Slop <= 15 (TOP_CLASS)\nOR Score <= 45 | Slop >= 55 (POOR)"}
        Gate -- "Qualifies" --> Harvester["ExemplarHarvester\nPII Redact -> SHA-256 Dedupe\nverified = false · Per-Tier Cap"]
        Harvester --> MongoRag
        Completed --> UserProf["Update UserRagProfileEntity\nScore History & Recurring Weaknesses"]
        UserProf --> MongoRag
    end
```

- **Anti-Drift Controls**: Auto-harvested exemplars are stored with `verified = false`, prioritized strictly below `SEED_CURATED` and `HUMAN_ANNOTATED` records, deduplicated via `(contentSha256, tier)`, and bounded per role/tier so unverified generations cannot cause model collapse.
- **Full Reindexability**: `POST /api/v1/rag/reindex` rebuilds ChromaDB cleanly from MongoDB at any time.

---

## 7. Flow 5 — End-to-End Technical Sequence

This sequence traces a complete request from upload through file extraction, virtual-thread dispatch, MCP telemetry, Ollama extraction, LangChain4j/ChromaDB retrieval, Gemini screening, deterministic synthesis, and final retrieval:

```mermaid
sequenceDiagram
    autonumber
    actor User as Client / CLI (Bruno)
    participant Ctrl as ResumeAnalysisController
    participant Svc as ResumeWorkflowServiceImpl
    participant Core as Core FileProcessor (PDFBox/Tika)
    participant Mongo as MongoDB 7.0
    participant Orch as ResumePipelineOrchestrator (Virtual Thread)
    participant MCP as Docker MCP Coordinator (:8090)
    participant Ollama as Local Ollama (gemma3:270m)
    participant RAG as ResumeRagRetriever (LangChain4j + ChromaDB)
    participant Gemini as Google Gemini (gemini-3.5-flash-lite)
    participant Synth as ResultOptimizationSynthesizer

    User->>Ctrl: POST /api/v1/resumes (multipart file, targetRole, jobDescription, X-User-Id)
    Ctrl->>Svc: submitResume(...)
    Svc->>Core: validateMagicBytes(<=5MB) & extractText + SHA-256
    Core-->>Svc: ExtractedDocument (text, pageCount, format, sha256)
    Svc->>Mongo: save ResumeJobEntity (state=PENDING, status=UPLOADED)
    Svc--)Orch: dispatch async on Java 27 Virtual Thread
    Svc-->>Ctrl: 202 Accepted (resumeId, state=PENDING, status=UPLOADED)
    Ctrl-->>User: 202 Accepted

    Orch->>MCP: parse_document_structure(rawText)
    MCP-->>Orch: DocumentStructureReport
    Orch->>Ollama: Agent 1 DeveloperSubmissionAgent (structured extraction)
    Ollama-->>Orch: ExtractedResumeProfile
    Orch->>Mongo: checkpoint (state=ANALYSING, status=ANALYZING_HR)

    Orch->>MCP: compute_ai_slop_signals(rawText)
    MCP-->>Orch: AiSlopSignalReport
    Orch->>RAG: retrieveContext(resume, roleFamily, userId)
    RAG-->>Orch: TOP_CLASS + POOR_ANTI_PATTERN + User History + RagTelemetry

    Orch->>Gemini: Agent 2 HrScreeningAgent (profile + structure + slop + RAG)
    Gemini-->>Orch: HrAgentOutput (ATS, AI Slop %, HR 6s, Resume/Text Structure)
    Orch->>Mongo: checkpoint (state=ANALYSING, status=ANALYZING_HIRING_MANAGER)

    Orch->>Gemini: Agent 3 HiringManagerTechnicalAgent (profile + HR + RAG)
    Gemini-->>Orch: HiringManagerAgentOutput (HM 6s, XYZ Impact, Tech Credibility, Traceability)

    Orch->>Synth: synthesize(hr, hm, structure, slopSignals)
    Synth-->>Orch: overallScore, verdict, ranked P0/P1/P2 optimizationAreas
    Orch->>Mongo: save final result (state=SUCCESS, status=COMPLETED)
    Orch->>RAG: ExemplarHarvester + update UserRagProfileEntity

    User->>Ctrl: GET /api/v1/resumes/{resumeId}/analysis (X-User-Id)
    Ctrl->>Mongo: findByResumeId + enforce owner == X-User-Id
    Mongo-->>Ctrl: ResumeJobEntity
    Ctrl-->>User: 200 OK (progress + complete deep analysis + ragTelemetry)
```

---

## 8. Flow 6 — Job Lifecycle & State Transitions

Every resume job tracks two coordinated state levels: a coarse root **`JobState`** (`PENDING`, `ANALYSING`, `SUCCESS`, `ERRORED`) for quick status badges and list views, and a granular **`AnalysisStatus`** (`UPLOADED`, `EXTRACTING`, `ANALYZING_HR`, `ANALYZING_HIRING_MANAGER`, `SYNTHESIZING`, `COMPLETED`, `FAILED`) powering the 4-step progress tracker.

```mermaid
stateDiagram-v2
    [*] --> PENDING: POST /api/v1/resumes (UPLOADED)
    PENDING --> ANALYSING: Virtual Thread Pickup (EXTRACTING)

    state ANALYSING {
        [*] --> EXTRACTING: Step 1 · Agent 1 (Local Ollama)
        EXTRACTING --> ANALYZING_HR: Step 2 · Agent 2 (Gemini + MCP + RAG)
        ANALYZING_HR --> ANALYZING_HIRING_MANAGER: Step 3 · Agent 3 (Gemini + RAG)
        ANALYZING_HIRING_MANAGER --> SYNTHESIZING: Step 4 · Deterministic Synthesizer
        SYNTHESIZING --> [*]
    }

    ANALYSING --> SUCCESS: COMPLETED (Full Analysis Returned + RAG Harvest)
    PENDING --> ERRORED: FAILED (Startup / Dispatch Fault)
    ANALYSING --> ERRORED: FAILED (Ollama / Gemini / MCP Fault + failureCode)
    SUCCESS --> [*]
    ERRORED --> [*]
```

---

## 9. Flow 7 — Idempotency, Retry & Startup Checkpoint Recovery

Duplicate uploads are deduplicated by `(userId, contentSha256, targetRole, jobDescriptionSha256)` so resubmitting the exact same resume for the same role and JD reuses the existing `resumeId` (`idempotentReuse: true`) without wasting LLM tokens. If the container restarts mid-pipeline, `ResumePipelineRecoveryRunner` queries MongoDB on `ApplicationReadyEvent` and resumes all `PENDING` or `ANALYSING` jobs from their last persisted stage checkpoint.

```mermaid
sequenceDiagram
    autonumber
    participant Client as Client / CLI
    participant Svc as ResumeWorkflowServiceImpl
    participant Mongo as MongoDB 7.0
    participant Recovery as ResumePipelineRecoveryRunner

    Note over Client,Mongo: 1. Idempotent Upload Deduplication
    Client->>Svc: POST /api/v1/resumes (same user + SHA-256 + role + JD)
    Svc->>Mongo: find existing job by (userId, contentSha256, targetRole, jobDescriptionSha256)
    alt Active or Completed Job Exists
        Mongo-->>Svc: Existing ResumeJobEntity
        Svc-->>Client: 202 Accepted (idempotentReuse = true, same resumeId)
    else New Content or Different JD/Role
        Svc->>Mongo: Insert new ResumeJobEntity (state = PENDING)
        Svc-->>Client: 202 Accepted (idempotentReuse = false, new resumeId)
    end

    Note over Mongo,Recovery: 2. Crash-Safe Startup Checkpoint Recovery
    Recovery->>Mongo: On ApplicationReadyEvent: find jobs in state PENDING or ANALYSING
    Mongo-->>Recovery: Interrupted jobs with last completed stage checkpoint
    loop Each Interrupted Job
        Recovery->>Recovery: Resume pipeline from last persisted stage (skips completed Agent 1/2 work)
    end
```

---

## 10. Flow 8 — Error Handling & Security Guardrails

All validation, authorization, file-parsing, and upstream faults route through `ExceptionAdvice` into canonical `AppErrorModel` / `ServerErrorModel` payloads mapped against `com.techendear.app.exception.constant.ErrorType` and `src/main/resources/messages/message.yml`:

| Trigger | HTTP Status | Error Code | Protection / Behavior |
| :--- | :---: | :---: | :--- |
| Invalid field / missing `X-User-Id` | `400 Bad Request` | `E0001` / `E0039` / `E0040` | Fail-fast Jakarta + header validation |
| Empty uploaded file (`0 bytes`) | `400 Bad Request` | `E0041` | Rejected before disk/DB write |
| File exceeds `5 MB` | `413 Payload Too Large` | `E0042` | Bounded upload size enforcement |
| Spoofed / unsupported binary header | `415 Unsupported Media Type` | `E0043` | `FileMagicNumberValidator` inspects binary magic bytes, not extension |
| Corrupt or image-only PDF / DOCX | `422 Unprocessable Entity` | `E0044` | Rejected cleanly when zero text can be extracted |
| Cross-user access (`X-User-Id` mismatch) | `403 Forbidden` | `E0005` | Strict BOLA / IDOR fail-closed ownership guard |
| Unknown `resumeId` / `annotationId` | `404 Not Found` | `E0004` / `E0053` | Canonical not-found error |
| Duplicate annotation `(sha256, tier)` | `409 Conflict` | `E0006` | MongoDB unique index enforcement |
| Upstream AI / ChromaDB failure or timeout | `502` / `504` | `E0050` / `E0051` / `E0052` | Async job transitions to `ERRORED` with `failureCode`; ChromaDB degrades gracefully |

Additional security controls enforced across all flows:
- **Prompt Injection Defense**: Candidate resume text is isolated inside `<untrusted_resume_content>` delimiters with explicit system guardrails and score clamping (`0..100`).
- **Log & Secret Hygiene**: User-controlled identifiers pass through `LogSanitizerUtils.sanitizeForLog(...)`; resume bodies, PII, and API keys are never logged.

---

## 11. REST API Reference

API contracts follow **Documentation-as-Configuration** — static OpenAPI 3.1 JSON files in `src/main/resources/api-docs/` (`openapi.json`, `resume-api.json`, `rag-api.json`) registered in `src/main/resources/config/springdoc-config.yml`, with **zero Swagger annotations in Java**.

- **Swagger UI**: `http://localhost:8080/swagger-ui.html`
- **Unified OpenAPI 3.1 Spec**: `http://localhost:8080/api-docs/openapi.json`

### Resume Analysis Endpoints (`/api/v1/resumes`)

| Method | Path | Header | Success | Description |
| :--- | :--- | :--- | :---: | :--- |
| `POST` | `/api/v1/resumes` | `X-User-Id` | `202 Accepted` | Upload `PDF`/`DOCX`/`TXT` (`<= 5 MB`) with optional `targetRole` & `jobDescription` (`<= 15,000` chars). |
| `GET` | `/api/v1/resumes` | `X-User-Id` | `200 OK` | Paginated list (`page`, `size`) of the user's resumes with `state`, `percentComplete`, `overallScore`, and `verdict`. |
| `GET` | `/api/v1/resumes/{resumeId}/analysis` | `X-User-Id` | `200 OK` | Returns 4-step `progress` while running and the full deep analysis + `ragTelemetry` once `state == SUCCESS`. |

### Self-Improving & Personalized RAG Endpoints (`/api/v1/rag` & Feedback)

| Method | Path | Header | Success | Description |
| :--- | :--- | :--- | :---: | :--- |
| `POST` | `/api/v1/rag/annotations` | `X-User-Id` | `201 Created` | Store a PII-redacted `TOP_CLASS` or `POOR_ANTI_PATTERN` exemplar in MongoDB & ChromaDB. |
| `GET` | `/api/v1/rag/annotations` | `X-User-Id` | `200 OK` | Query exemplars filtered by `tier`, `roleFamily`, `criterion`, and `verified`. |
| `PATCH` | `/api/v1/rag/annotations/{annotationId}/verify` | `X-User-Id` | `200 OK` | Promote/demote an exemplar's `verified` flag and sync vector metadata. |
| `DELETE` | `/api/v1/rag/annotations/{annotationId}` | `X-User-Id` | `204 No Content` | Remove an exemplar from MongoDB and ChromaDB. |
| `POST` | `/api/v1/resumes/{resumeId}/feedback` | `X-User-Id` | `200 OK` | Record helpfulness rating, accepted rewrites, and notes to personalize future evaluations. |
| `GET` / `PUT` | `/api/v1/rag/profile` | `X-User-Id` | `200 OK` | Read or update the user's RAG personalization profile (`targetRoleFamily`, `personalizationEnabled`, `focusCriteria`). |
| `POST` | `/api/v1/rag/reindex` | `X-User-Id` | `200 OK` | Rebuild ChromaDB V2 collections from MongoDB System of Record. |
| `GET` | `/api/v1/rag/stats` | `X-User-Id` | `200 OK` | Live ChromaDB health, exemplar counts by tier/source/verification, and personalized user profile count. |

---

## 12. Deployment, Quick Start & Verification

### Deploy Full Stack on Docker (`./deploy.sh`)

Create `secrets.env` (or `secret.env`, both gitignored) at the repo root:

```properties
GOOGLE_API_KEY=your-gemini-api-key
```

Start MongoDB (`:27017`), ChromaDB V2 (`:8000`), MCP Coordinator (`:8090`), and the API (`:8080`):

```bash
# Builds bootJar on host (warm Gradle cache), packages slim JRE image, starts stack & waits for health
./deploy.sh

# Optional: include containerized Ollama instead of native host Ollama
./deploy.sh --with-ollama

# Stop and remove containers
./deploy.sh --down
```

*(To run the Spring Boot app directly on the host against Dockerized infrastructure: `docker compose -f docker/docker-compose.yml up -d mongodb chromadb mcp-coordinator && ./gradlew bootRun`.)*

### Run End-to-End with the Native CLI

```zsh
# 1. Load native terminal commands & session env vars
source cli/init.sh --url http://localhost:8080

# 2. Verify API health & ChromaDB RAG knowledge base
health
rag-stats

# 3. Extract a JD live from a public LinkedIn or company career URL (saves & syncs $RESUME_CLI_JD)
jd https://www.linkedin.com/jobs/view/1234567890/

# 4. Submit a resume and inspect step-by-step progress & full scorecard
submit --resume bruno/fixtures/sample-resume.pdf
status --resumeId RES-00000001
show --resumeId RES-00000001
list --all
```

### Automated Tests & Quality Gates

```bash
# Google Java Format (Spotless) + Hermetic Unit & Testcontainers (Mongo 7.0 + Chroma 1.1.0) Tests + JaCoCo >= 95%
./gradlew spotlessCheck test jacocoTestReport jacocoTestCoverageVerification

# Automated Bruno CLI API regression suite (Resume + RAG collections)
./regression.sh

# CLI & Public JD Web Extractor unit tests
python3 -m unittest cli/test_resume_cli.py -v
```

---

## 13. Architecture Docs & References

- [ADR-001: Dual-LLM Coexistence & Docker MCP Coordinator](./docs/architecture/ADR-001-dual-llm-and-docker-mcp.md)
- [ADR-002: LangChain4j + ChromaDB Contrastive Self-Improving RAG](./docs/architecture/ADR-002-langchain4j-chromadb-rag.md)
- [HLD: Resume Deep-Analysis & 3-Agent MCP Pipeline](./docs/architecture/HLD-resume-analysis.md)
- [LLD: Resume Deep-Analysis Implementation Contracts](./docs/architecture/LLD-resume-analysis.md)
- [LLD: Self-Improving & Personalized RAG Pipeline](./docs/architecture/LLD-rag-self-improving-rating.md)
- [CLI Guide (`cli/README.md`)](./cli/README.md)
- [Engineering Standards (`AGENTS.md`)](./AGENTS.md)
