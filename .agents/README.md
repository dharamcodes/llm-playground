# Multi-Agent Delivery Organization: Directory Structure & Skills Index

This directory (`.agents/`) houses the autonomous multi-agent software engineering framework for `llm-playground` (`com.techendear.app`), aligned with **Google-level engineering standards** across Architecture (L6+ Staff), Low-Level Design & Review (L5 SDE3), and Production Implementation & Verification (L4 Developer).

---

## Agent Roster & Responsibilities

1. **Odin — Staff Software Engineer (L6+ / Principal Architect)**
   - Technical vision, Google-style Design Docs (HLD), Domain-Driven Design (DDD), ADRs, and cross-cutting invariants across modular packages (`application`, `core`, `resume`, `agent`, `mcp`, `common`, `exception`).
   - Quantitative NFRs (SLIs/SLOs, error budgets, LLM token/latency math), file-upload & prompt-injection trust boundaries, blast-radius analysis, and expand-contract evolution.
   - Zero-Tolerance policy for Critical (`< 24h`) and High (`< 72h`) CVEs.
   - Formal gatekeeper for Phase 4 (LLD approval) and Phase 5 (final pre-merge sign-off).

2. **Loki — Senior Software Engineer III / SDE3 (L5)**
   - Implementation-ready Low-Level Design (LLD), exact Java 27 contracts, structured AI output `record`s, dual-LLM `ChatClient` routing (Ollama + Google GenAI), MCP tool contracts, MapStruct `DefaultMapperConfig` mappers, and ESR-aligned MongoDB index specifications (`config/index-config.yml`).
   - Concurrency (Java 27 Virtual Threads), allocation/query/token performance, and canonical `ErrorType` + `messages/message.yml` contract design.
   - Transitive CVE root-cause analysis (`dependencyInsight`) and surgical Gradle constraints.
   - Google `eng-practices` code review authority (14-point rubric with `[BLOCKER]` / `[SUGGESTION]` / `[NIT]` clarity).

3. **Thor — Software Engineer / Developer (L4)**
   - Production-hardened Java 27 implementation adhering strictly to approved LLDs and Effective Java idioms.
   - Tri-Deliverable execution: complete hermetic test pyramid (Unit + Controller + Testcontainers `mongo:7.0` + deterministic LLM/MCP stubs + BVA), static OpenAPI 3.1 JSON specs (zero Swagger annotations in controllers), and Dual Bruno collections (`regression-test` + `raw-requests`) with in-memory runtime caching (`bru.setVar`).
   - Coverage verification (`>= 95%` line coverage CI gate in `build.gradle`, `100%` critical branch coverage target) and Spotless Google Java Format `2.0.0` (AOSP).

---

## Directory Layout

```text
.agents/
├── skills/                               # Modular agent skills (auto-discovered)
│   ├── architecture-design/SKILL.md      # Odin (L6+): Google Design Docs, DDD, ADRs, SLOs, Sign-Off
│   ├── low-level-design/SKILL.md         # Loki (L5): LLD, Contracts, ESR Indexes, 14-Point Code Review
│   ├── test-engineering/SKILL.md         # Thor (L4): Deep Java 27, Hermetic Tests, OpenAPI 3.1, Dual Bruno
│   ├── api-design-docs/SKILL.md          # Doc-as-Config, OpenAPI 3.1 JSON, ErrorType & messages/message.yml
│   ├── ai-flow-documentation/SKILL.md    # 6 Mandatory Flows (Business, Tech, API, Error, Retry, State)
│   ├── git-workflow-release/SKILL.md     # Small Atomic CLs/PRs, Conventional Commits, CI Gates, Rollback
│   ├── run-workflow/SKILL.md             # Dynamic multi-agent workflow orchestration
│   └── vulnerability-management/SKILL.md # CVE Triage, Gradle Constraints, Dependency Submission, CWE Top 25
├── templates/                            # Standardized engineering templates
│   ├── adr-template.md                   # Architecture Decision Record template
│   ├── hld-template.md                   # Google-style High-Level Design template
│   ├── lld-template.md                   # Implementation-ready Low-Level Design template
│   └── pr-template.md                    # Pull Request template (synced with CI-GATES markers)
└── references/                           # Deep-dive engineering manuals
    ├── delivery-lifecycle.md             # 5-phase delivery process & review handoffs
    ├── coding-standards.md               # Deep Java 27, Modular Core/Agent/MCP Layering, Security & MongoDB
    └── ai-flow-standards.md              # Mermaid diagramming guardrails & 6 flow specifications
```

---

## Pre-Flight Verification Commands

Ensure **JDK 27** is active (`java -version` reports Java 27, e.g., via SDKMAN `sdk use java 27.0.1.1-open` or setting `JAVA_HOME`), then run:

```bash
# 1. Compile main and test sources
./gradlew compileJava compileTestJava

# 2. Enforce Spotless formatting (Google Java Format 2.0.0 AOSP, YAML, Gradle, Markdown)
./gradlew spotlessCheck

# 3. Execute full JUnit 5 + Testcontainers MongoDB suite & JaCoCo coverage gate
./gradlew test jacocoTestReport jacocoTestCoverageVerification

# 4. Execute full Bruno API regression suite (isolated CI mode or local dev)
./regression.sh ci
```
