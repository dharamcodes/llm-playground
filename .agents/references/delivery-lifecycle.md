# Multi-Agent Delivery Lifecycle (Google-Level Engineering Standard)

This manual specifies the end-to-end 5-phase engineering delivery lifecycle across **Odin (Staff L6+)**, **Loki (SDE3 L5)**, and **Thor (Developer L4)** for shipping high-reliability, low-defect software in `llm-playground` (`com.techendear.app`).

---

## Lifecycle Overview

```mermaid
flowchart TD
    subgraph P1["Phase 1: Requirement & Risk Analysis (Odin L6+)"]
        PRD["Business Need / Issue"] --> OdinReq["Deconstruct FRs, NFRs, Trust Boundaries & Edge Cases"]
        OdinReq --> Capacity["Quantify Latency, Token Budget, Throughput, Storage & Failure Modes"]
    end

    subgraph P2["Phase 2: High-Level Design & ADRs (Odin L6+)"]
        Capacity --> OdinHLD["Author Google-Style Design Doc (HLD) & ADRs"]
        OdinHLD --> Invariants["Lock Domain Aggregates, AI/MCP Contracts, SLOs & Rollout/Rollback Plan"]
    end

    subgraph P3["Phase 3: Low-Level Design (Loki L5)"]
        Invariants --> LokiLLD["Author Implementation-Ready LLD"]
        LokiLLD --> Contracts["Define Records, DefaultMapperConfig, ESR Indexes, MCP Tools & 6 Flows"]
    end

    subgraph P4["Phase 4: Architectural Approval Gate (Odin L6+)"]
        Contracts --> OdinGate{"Odin: Review LLD Against HLD & Invariants"}
        OdinGate -- "Revisions Required" --> LokiLLD
        OdinGate -- "Approved" --> ApprovedGate["Formal Implementation Clearance"]
    end

    subgraph P5["Phase 5: Deep Implementation & Quality Gates (Thor -> Loki -> Odin)"]
        ApprovedGate --> ThorImpl["Thor (L4): Production Java 27 + Tri-Deliverable"]
        ThorImpl --> ThorVerify["Thor: Pre-Flight (Spotless, JUnit/Testcontainers, JaCoCo, Bruno)"]
        ThorVerify --> LokiReview{"Loki (L5): 14-Point Google Code Review"}
        LokiReview -- "[BLOCKER] Changes Requested" --> ThorImpl
        LokiReview -- "LGTM (14/14 Passed)" --> OdinSignOff{"Odin (L6+): Final Architectural Sign-Off"}
        OdinSignOff -- "Revisions Required" --> ThorImpl
        OdinSignOff -- "Approved" --> Merge["Squash & Merge to main"]
    end
```

---

## Detailed Phase Breakdown

### Phase 1: Requirement & Risk Analysis (Odin — Staff L6+)
1. **Classify Scope**: Feature, Bugfix, Performance Optimization, Refactoring, or Security/CVE Patch.
2. **Deconstruct Requirements**:
   - Separate concrete **Goals** from explicit **Non-Goals** to prevent scope creep.
   - Define **Functional Requirements (FRs)** and **Non-Functional Requirements (NFRs)** with quantitative targets (P95/P99 latency, LLM token budgets, file-upload payload limits, availability SLO, throughput).
   - Identify trust boundaries (untrusted file uploads, prompt injection inside resume text, user data isolation), concurrency races, external LLM/MCP failure modes, and data migration risks.

### Phase 2: Architecture & High-Level Design (Odin — Staff L6+)
1. **Author Google-Style HLD** using [`.agents/templates/hld-template.md`](../templates/hld-template.md):
   - Context & Scope, Goals/Non-Goals, Domain Aggregates & Invariants, Modular Component Topology (`application`, `core`, `resume`, `agent`, `mcp`, `common`, `exception`), Capacity/Latency/Token Budget, Data Consistency & Idempotency, Failure Modes & Blast Radius, Security/CVE Surface, Observability (SLIs/SLOs/Golden Signals), and Rollout/Rollback Strategy.
2. **Enforce Aggregate Root & Simplicity Discipline**:
   - Repositories exist strictly for Aggregate Roots; reject unnecessary abstraction layers (YAGNI).
   - Wire and MongoDB schema evolution must be backward-compatible (expand-contract).
3. **Author ADRs** using [`.agents/templates/adr-template.md`](../templates/adr-template.md) for any non-trivial architectural trade-off, AI model/MCP routing decision, persistence change, or library adoption.

### Phase 3: Low-Level Design (Loki — SDE3 L5)
1. **Author Implementation-Ready LLD** using [`.agents/templates/lld-template.md`](../templates/lld-template.md):
   - Exact class/interface/record definitions mapped to `com.techendear.app.{application, core, resume, agent, mcp, common, exception}`.
   - MongoDB document schemas (`extends BaseEntity`), Base32 `@Identifier` strategy where applicable, and declarative index entries in `src/main/resources/config/index-config.yml` verified against the **ESR rule**.
   - Structured LLM output `record` schemas (ensuring every scored dimension carries a concrete `suggestion`), MCP tool definitions, and dual-provider `ChatClient` qualifiers.
   - MapStruct mapper signatures using `@Mapper(config = DefaultMapperConfig.class)` (`ReportingPolicy.ERROR`).
   - Exact error table mapping every failure mode to `ErrorType` and verbatim strings in `src/main/resources/messages/message.yml`.
   - All **6 Mandatory Flows** (Business, Technical, API, Error, Retry/Idempotency, State).
   - Explicit test matrix for Thor (Unit, Controller/Integration with Testcontainers `mongo:7.0` + deterministic LLM/MCP test doubles, BVA, Security/File-Validation/Prompt-Boundary, Concurrency/Duplicate-Key, and Dual Bruno scenarios).

### Phase 4: LLD Approval Gate (Odin — Staff L6+)
1. Odin audits Loki's LLD for HLD fidelity, concurrency safety, query/index efficiency, file-upload & prompt-injection safety, user isolation, operational observability, and contract evolution safety.
2. **Hard Rule**: **No production code is written until Odin explicitly approves the LLD.**

### Phase 5: Implementation & Quality Gates (Thor -> Loki -> Odin)
1. **Thor (Developer L4) Implements & Verifies**:
   - Writes clean, idiomatic Java 27 code adhering strictly to [coding-standards.md](./coding-standards.md) and the approved LLD.
   - Delivers all three mandatory artifacts (**Tri-Deliverable Mandate**):
     1. **Complete Hermetic Tests**: Unit tests (JUnit 5 + Mockito + AssertJ deep assertions), Controller/Integration tests (`@SpringBootTest` + Testcontainers `mongo:7.0` via `BaseTestSetup` with hermetic LLM/MCP stubs), BVA, security/isolation, and negative branches. Passes JaCoCo verification (`>= 95%` line coverage CI gate & `100%` critical branch coverage target).
     2. **Static OpenAPI 3.1 JSON Specs**: `src/main/resources/api-docs/<module>-api.json` + unified `openapi.json`, registered in `src/main/resources/config/springdoc-config.yml`, verified in `OpenApiIntegrationTest`, zero Swagger annotations on Java controllers, canonical `ErrorType` + `messages/message.yml` mappings.
     3. **Dual Bruno Collections**: Sequentially numbered regression scenarios (`bruno/regression-test/<module>/*.bru`) and raw templates (`bruno/raw-requests/<module>/*.bru`), caching runtime state strictly in memory (`bru.setVar`) without modifying `bruno/environments/dev.bru`.
   - Runs local pre-flight verification:
     ```bash
     ./gradlew clean compileJava compileTestJava spotlessCheck test jacocoTestReport jacocoTestCoverageVerification
     ./regression.sh ci
     ```
   - Opens a small, atomic PR using [`.agents/templates/pr-template.md`](../templates/pr-template.md) preserving `<!-- CI-GATES:START -->` ... `<!-- CI-GATES:END -->`.
2. **Loki (SDE3 L5) Conducts 14-Point Google Code Review**:
   - Evaluates design, functionality, concurrency, performance/indexes, security/file-safety/log safety, complexity/readability, Tri-Deliverable parity, coverage, and Spotless compliance.
   - Tags every review comment with `[BLOCKER]`, `[SUGGESTION]`, or `[NIT]`. Approves once all 14 gates pass and overall code health strictly improves.
3. **Odin (Staff L6+) Grants Final Pre-Merge Sign-Off**:
   - Verifies architectural integrity, 3-way contract parity, SLO/observability posture, rollback safety, and zero Critical/High CVEs before squash-merging to `main`.
