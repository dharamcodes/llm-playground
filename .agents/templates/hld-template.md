# High-Level Design (HLD) — Google Design Doc Standard

## [Feature / System Name]

- **Author**: Odin (Staff Software Engineer — L6+)
- **Reviewer**: Loki (Senior Software Engineer III — L5)
- **Status**: `[DRAFT | UNDER REVIEW | APPROVED | SUPERSEDED]`
- **Date**: `[YYYY-MM-DD]`
- **Version**: `[1.0.0]`
- **Related ADRs**: `[e.g., ADR-001]`

---

## 1. Context, Scope & Objectives
- **Problem Statement**: [Exact user/system problem and why it must be solved now.]
- **Goals**: [Concrete, measurable business and technical outcomes.]
- **Non-Goals**: [Explicitly out-of-scope items to bound complexity and prevent scope creep.]
- **Assumptions & Dependencies**: [Ollama local runtime, Google GenAI API, local Docker MCP server, MongoDB 7.0 constraints.]

---

## 2. Domain Modeling & System Invariants

### 2.1 Bounded Contexts & Ownership
[Map ownership across `llm-playground` modules (`application`, `core`, `resume`, `agent`, `mcp`, `common`, `exception`) and define clear module boundaries.]

### 2.2 Aggregate Roots & Invariants
- **Aggregate Root**: `[EntityName]` (Collection: `[collection_name]`)
- **Non-Negotiable Invariants**:
  - [Invariant 1: e.g., Every evaluated parameter MUST carry a score, findings, and an actionable `suggestion`]
  - [Invariant 2: e.g., Stage 1 extraction runs exclusively on local Ollama; Stage 2/3 analysis runs on Google GenAI; transitions coordinate via MCP]
- **Consistency & Idempotency Model**: [Strong vs eventual consistency, SHA-256 content-hash deduplication, stage checkpoint retry safety.]

---

## 3. System Architecture & Topology

### 3.1 Component Diagram
```mermaid
flowchart TD
    Client["Client / Bruno"] --> App["llm-playground (Spring Boot 4.2 / Java 27)"]
    App --> Core["core.fileprocessor (Tika / PDFBox)"]
    App --> MCP["Local Docker MCP Coordinator"]
    App --> Ollama["Local Ollama LLM (Stage 1: Extraction)"]
    App --> Gemini["Google GenAI Gemini API (Stage 2/3: Deep Analysis)"]
    App --> Mongo[("MongoDB 7.0")]
```

### 3.2 Data Flow & Integration Strategy
[Describe REST upload & analysis retrieval flows, virtual-thread pipeline orchestration, MCP tool calls, Ollama/Gemini timeouts, and MongoDB persistence boundaries.]

---

## 4. Quantitative Capacity, Latency & NFR Matrix

### 4.1 Back-of-the-Envelope Estimates
- **Traffic (QPS)**: [Expected average / peak upload & analysis-poll QPS]
- **Token & File Budgets**: [Max upload size `<= 5 MB`, prompt/completion token estimates per agent]
- **Storage Growth**: [Average `ResumeJobEntity` bytes x projected document count / retention]

### 4.2 SLIs, SLOs & NFR Targets

| NFR Dimension | Target SLI / SLO | Architectural Strategy |
| :--- | :--- | :--- |
| **Scalability** | Horizontal scaling across N stateless instances | Stateless services, Java 27 Virtual Threads, externalized YAML/`secrets.env` |
| **Latency** | Upload accept P99 `< 300ms`, Get Analysis P99 `< 100ms`, Pipeline P95 `< 25s` | Async virtual-thread pipeline + ESR-aligned indexes in `config/index-config.yml` |
| **Availability** | `99.9%` (`43.2m`/month error budget) | Health probes (`/actuator/health`), bounded LLM/MCP timeouts, stage checkpoints |
| **Security** | Zero-trust uploads, prompt isolation, Zero Critical/High CVEs | Magic-byte validation, `<untrusted_resume>` delimiters, owner-scoped queries |
| **Observability** | Golden Signals + Per-Agent Stage Metrics | Micrometer timers/counters per agent stage, sanitized structured logs |

---

## 5. Failure Modes, Blast Radius & Security Threat Model

| Failure Scenario / Threat | Blast Radius | Detection Signal | Mitigation & Recovery |
| :--- | :--- | :--- | :--- |
| MongoDB transient error / timeout | Write/read path degraded | HTTP 5xx spike, actuator health down | Fail fast with `ServerException(INTERNAL_ERROR)`, safe client retry |
| Ollama / Gemini / MCP timeout or 5xx | Pipeline stage fails cleanly | Stage failure metrics & `FAILED` status | Bounded timeouts -> `502 E0050` / `504 E0051` + recorded failed stage |
| Malicious file / prompt injection | Parser exploit or score manipulation | Magic-byte rejection / delimiter audit | `FileMagicNumberValidator` + `<untrusted_resume_content>` isolation + score clamping |
| Cross-user BOLA / IDOR attempt | Unauthorized resume access | `403 ACCESS_DENIED` / `404` logs | Owner-scoped `(userId, resumeId)` queries |

---

## 6. Alternatives Considered & Trade-Offs
- **Alternative A**: [Summary & concrete reason rejected]
- **Alternative B**: [Summary & concrete reason rejected]

---

## 7. Rollout, Backward Compatibility & Rollback Plan
- **Contract Evolution**: [Confirm additive/backward-compatible REST DTOs and MongoDB schema.]
- **Index & Docker Rollout**: [Declarative index additions in `config/index-config.yml` and `docker-compose.yml` service healthchecks.]
- **Rollback Plan**: [Exact steps to revert container/release safely without data corruption.]

---

## 8. Sign-Off & Handover to LLD
- [ ] **Odin (Staff L6+) Approval**: `[PENDING | APPROVED]` — Date: `[YYYY-MM-DD]`
- [ ] Handed over to **Loki (SDE3 L5)** for implementation-ready Low-Level Design (LLD)
