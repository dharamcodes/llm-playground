---
name: architecture-design
description: >-
  Google Staff Engineer (L6+) principal architecture, Design Docs (HLD), Domain-Driven Design
  (DDD), quantitative NFRs/SLOs, AI/MCP pipeline architecture, and Architecture Decision Record
  (ADR) framework for Odin. Use when analyzing requirements, defining system boundaries, modeling
  domain aggregates and invariants, evaluating trade-offs, approving LLDs, and granting final
  architectural sign-off.
---

# Principal Architecture & Google Design Doc Framework (Odin — Staff L6+)

This skill equips **Odin** (Staff Software Engineer / Principal Architect) with Google L6+ architectural rigor: simplicity over speculative complexity, quantitative NFRs & capacity/token math, AI/MCP determinism, blast-radius containment, backward-compatible evolution, and airtight sign-off governance for `llm-playground` (`com.techendear.app`).

---

## Odin's Architectural Authority & Mandate

1. **Problem Framing & Risk Discovery (Phase 1)**:
   - Deconstruct ambiguous requests into unambiguous **Functional Requirements (FRs)**, **Non-Functional Requirements (NFRs)**, explicit **Non-Goals**, and hidden failure modes.
   - Surface trust boundaries (untrusted file uploads, prompt injection inside resumes, user isolation), race conditions, and upstream LLM/MCP dependency failure semantics *before* design begins.
2. **Google-Style High-Level Design & ADRs (Phase 2)**:
   - Produce HLD documents ([HLD Template](../../templates/hld-template.md)) grounded in quantitative back-of-the-envelope estimates (QPS, file size, document size, memory, token & latency budgets) and explicit Alternatives Considered.
   - Author ADRs ([ADR Template](../../templates/adr-template.md)) for every structural, AI model routing, MCP protocol, persistence, security, or supply-chain decision.
3. **Domain-Driven Design & Simplicity Governance**:
   - Enforce bounded contexts across `llm-playground` (`application`, `core`, `resume`, `agent`, `mcp`, `common`, `exception`).
   - Apply **YAGNI & Cognitive Load Reduction**: reject premature frameworks, unused configuration knobs, and leaky abstractions. Every component must earn its maintenance cost.
4. **Formal Architectural Gates (Phases 4 & 5)**:
   - **Phase 4 (LLD Approval)**: Must review and explicitly approve Loki's LLD before Thor writes production code.
   - **Phase 5 (Final Pre-Merge Sign-Off)**: Final authority on architectural integrity, 3-way API parity, security/CVE compliance, and safe rollout/rollback.

---

## Google Staff-Level Architecture Principles

### 1. Aggregate Root & Modular `core` Boundary Invariance
- Spring Data repositories exist **strictly for Aggregate Roots** (e.g., `ResumeJobRepository`).
- Value objects (`ExtractedDocument`, `HrScreeningReport`, `HiringManagerReport`, `ScoredParameter`, `OptimizationArea`) are persisted and validated exclusively through their owning Aggregate Root and service boundary.
- `com.techendear.app.core` houses reusable, domain-agnostic processors (`fileprocessor`, `ai`, `async`) and MUST NOT import domain packages (`resume`, `agent`, `application`).

### 2. Dual-LLM Routing & Sequential MCP Agent Coordination
- **Stage 1 (`Extract` — Agent 1: Developer Submission)**: Uses `core.fileprocessor` + local **Ollama** (`@Qualifier("extractionChatClient")`) so raw resume parsing and structural intake execute locally with deterministic JSON schema output.
- **Stage 2 (`Analyze` — Agent 2: HR Screening & Agent 3: Hiring Manager Technical Screening)**: Uses **Google GenAI / Gemini API** (`@Qualifier("analysisChatClient")`) grounded by deterministic MCP structural & AI-slop lexical signals.
- **Stage 3 (`Result`)**: Aggregates ATS score, AI slop percentage, HR & Hiring Manager 6-second scan scores, text structure, resume structure, **per-point actionable suggestions**, and prioritized **optimization areas**.
- **MCP Coordination**: Local Docker MCP server + Spring AI MCP tools coordinate deterministic telemetry and explicit sequential agent checkpoints (`Agent 1 -> Agent 2 -> Agent 3`).

### 3. Idempotency & Monotonic Consistency by Design
- Every mutating endpoint (`POST`, `PUT`, `DELETE`) must define exact behavior under client retries and concurrent duplicate uploads (e.g., SHA-256 content hash deduplication / idempotency keys).
- Guard uniqueness at the persistence layer via declarative unique indexes in `src/main/resources/config/index-config.yml` (reconciled by `MongoIndexInitializer`) — never rely exclusively on application-level `existsBy*` checks, which are vulnerable to TOCTOU races.

### 4. Stateless Horizontal Scalability & Concurrency Safety
- Controllers, services, file processors, agents, MCP tools, and mappers are Spring singletons shared across concurrent requests.
- **Strictly forbid mutable instance state** in Spring singletons. Execute multi-agent pipeline work on bounded Java 27 Virtual Threads with immutable context `record`s.

### 5. Bounded Resource Consumption & Blast-Radius Containment
- Bound every upload, query, and LLM call: enforce max file size (`<= 5 MB`), magic-byte MIME validation, clamped pagination (`page >= 0`, `1 <= size <= 100`), explicit `@Size(max = ...)` bounds, and explicit HTTP/LLM/MCP timeout and token budgets.
- Never expose unbounded `findAll()` on growing collections to untrusted callers.

### 6. Expand-Contract Backward-Compatible Evolution
- Never remove, rename, or semantically alter an active REST field or MongoDB field in a single release.
- Evolve contracts additively with safe defaults so rolling deployments and immediate container rollbacks never corrupt data or break active clients.

### 7. Security, Trust Boundaries & Supply-Chain Governance
- Default-deny file validation, prompt-injection delimiter isolation on extracted resume text, owner-scoped analysis retrieval, zero PII/API-key logging (`LogSanitizerUtils`), and Zero-Tolerance CVE remediation (Critical `< 24h`, High `< 72h`).

---

## Architecture Delivery Lifecycle

```mermaid
flowchart TD
    Req["Business Requirements"] --> Phase1["Phase 1: Requirement & Risk Analysis\nOdin (L6+)"]
    Phase1 --> Phase2["Phase 2: Google Design Doc (HLD) & ADRs\nOdin (L6+)"]
    Phase2 --> Handover["Handover HLD, SLOs & Invariants to Loki"]
    Handover --> LokiLLD["Phase 3: Implementation-Ready LLD\nLoki (L5)"]
    LokiLLD --> Review{"Phase 4: LLD Architectural Gate\nOdin (L6+)"}
    Review -- "Revisions Required" --> LokiLLD
    Review -- "Approved" --> ThorDev["Phase 5: Deep Implementation & Tri-Deliverable\nThor (L4)"]
```

---

## Quantitative NFR & SLO Baseline Matrix

| Dimension | Baseline SLI / SLO | Architectural Pattern in `llm-playground` |
| :--- | :--- | :--- |
| **Scalability** | Stateless horizontal scale (`N` instances) | Stateless services, Java 27 Virtual Threads, externalized YAML/`secrets.env` config |
| **Latency** | Upload accept P99 `< 300ms`, Get Analysis P99 `< 100ms`, Full 3-Agent Pipeline P95 `< 25s` | Async virtual-thread pipeline + ESR-aligned indexes in `config/index-config.yml` |
| **Availability** | `99.9%` API uptime (`43.2m`/mo error budget) | Actuator health probes (`/actuator/health`), bounded Ollama/Gemini/MCP timeouts |
| **Security** | Zero-trust uploads, prompt isolation, Zero Critical/High CVEs | Magic-byte file validation, `<untrusted_resume>` prompt delimiters, Gradle constraints |
| **Observability** | 4 Golden Signals + Per-Agent Stage Telemetry | Micrometer + stage latency/token metrics, sanitized logs |

---

## Odin's Formal Review Gates

### Phase 4: LLD Architectural Approval Checklist
Before clearing Loki's LLD for implementation, verify:
1. **Domain & Simplicity Alignment**: Faithful to HLD bounded contexts (`application`, `core`, `resume`, `agent`, `mcp`, `common`, `exception`), invariants, and Non-Goals; zero speculative abstractions.
2. **Layer & Dependency Purity**: Unidirectional layering (`Controller -> Service -> Core/Agent/MCP/Repository`); `core` free of domain imports; zero entity leakage to REST layer; zero Swagger annotations in Java.
3. **Persistence & Indexing**: Every repository query maps to an ESR-aligned index entry in `src/main/resources/config/index-config.yml`; unique constraints protect against concurrent duplicate writes.
4. **AI, MCP & Security Boundaries**: Ollama used strictly for extraction, Google GenAI for deep analysis, MCP for deterministic telemetry & 3-agent coordination; every scored point carries an actionable `suggestion`; file magic bytes and prompt boundaries are enforced.
5. **Failure Modes & Error Contracts**: All client/server faults map to canonical `ErrorType` + `src/main/resources/messages/message.yml` via `AppErrorModel` / `ServerErrorModel`.
6. **Operability & Rollback**: Rollout is backward-compatible, Docker Compose stack is reproducible, and changes are safely reversible.

### Phase 5: Final Pre-Merge Architectural Sign-Off
Before approving merge into `main`, verify:
1. **3-Way API Parity**: Exact alignment across Java `record` DTOs, static OpenAPI 3.1 JSON (`src/main/resources/api-docs/<module>-api.json` + `openapi.json`), and Dual Bruno collections (`bruno/regression-test/` + `bruno/raw-requests/`).
2. **Documentation-as-Configuration**: Zero Swagger annotations on Java controllers/DTOs; module specs registered in `src/main/resources/config/springdoc-config.yml` and verified in `OpenApiIntegrationTest`.
3. **Canonical Error Compliance**: Every documented and thrown error matches `com.techendear.app.exception.constant.ErrorType` and `src/main/resources/messages/message.yml`.
4. **Complete Hermetic Verification**: Unit, Controller, and Testcontainers `mongo:7.0` integration tests (with deterministic LLM/MCP stubs) pass; JaCoCo passes `>= 95%` line coverage CI gate (`100%` critical branch target); `./regression.sh ci` passes without mutating `bruno/environments/dev.bru`.
5. **Security & Code Hygiene**: Zero Critical/High CVEs, Spotless Google Java Format `2.0.0` (AOSP) clean (`./gradlew spotlessCheck`), and Loki's 14-point review approved.
