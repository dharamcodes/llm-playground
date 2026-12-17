# Architecture Decision Record (ADR)

## ADR-001: Dual-LLM Coexistence (Local Ollama + Google GenAI) Coordinated via Local Docker MCP Server

- **Status**: `ACCEPTED`
- **Author**: Odin (Staff Software Engineer — L6+)
- **Reviewer**: Loki (Senior Software Engineer III — L5)
- **Date**: `2026-12-16`
- **Deciders**: Odin, Loki
- **Relevant Issues / PRs**: `Resume Deep-Analysis Platform v1.0.0`

---

### 1. Context & Problem Statement
The Resume Deep-Analysis Platform must ingest untrusted candidate resumes (`PDF`, `DOCX`, `TXT`), extract structured sections locally using **Ollama**, perform deep multi-persona evaluation (ATS Score, AI Slop %, HR 6-second scan, Hiring Manager 6-second technical scan, Resume Structure, Text Structure, and per-point actionable suggestions + optimization areas) using **Google GenAI (Gemini API)**, and coordinate sequential 3-agent job execution (`1. Developer Submission` -> `2. HR Screening` -> `3. Hiring Manager Technical Screening`) via a local **Model Context Protocol (MCP)** server in Docker with MongoDB `7.0` persistence.

Spring AI's default `ChatClientAutoConfiguration` assumes a single active `ChatModel` per JVM and fails with `NoUniqueBeanDefinitionException` when multiple model starters are active simultaneously without explicit bean qualification. Furthermore, pure LLM scoring of ATS layout and AI-slop percentage suffers from variance unless grounded by deterministic structural and lexical telemetry.

### 2. Decision Drivers & Quantitative Constraints
- **Upload Latency Budget**: `POST /api/v1/resumes` P99 `< 300ms` via asynchronous `202 Accepted` dispatch onto bounded Java 27 Virtual Threads.
- **Read Latency Budget**: `GET /api/v1/resumes/{resumeId}/analysis` P99 `< 100ms` backed by ESR-aligned MongoDB `7.0` indexes.
- **Pipeline Determinism**: Stage 1 raw extraction must execute locally on Ollama (`gemma3:270m`), while Stages 2–3 deep text evaluations execute on Google GenAI (`gemini-3.5-flash-lite`), grounded by deterministic MCP tools.
- **Hermetic Testability**: `./gradlew test` must pass `>= 95%` JaCoCo line coverage against Testcontainers `mongo:7.0` with zero live external Google API calls.

### 3. Considered Options
- **Option 1**: **Explicit Dual `ChatClient` Qualifiers (`extractionChatClient` + `analysisChatClient`) + Spring AI MCP Server/Tools (Docker Compose + In-Process Gateway)**
- **Option 2**: **Separate Microservices per Agent communicating over Kafka/RabbitMQ**
- **Option 3**: **Single Cloud LLM without Local Extraction or Deterministic MCP Signals**

### 4. Decision Outcome
**Chosen Option**: `Option 1`, because it preserves a clean modular monolith (`com.techendear.app.{application, core, resume, agent, mcp, common, exception}`), runs both Ollama and Google GenAI side-by-side without Spring bean collisions, provides a real Dockerized Spring AI MCP Server (`mcp-coordinator`) for deterministic structural/AI-slop telemetry and sequential stage checkpointing, and avoids premature distributed message-broker complexity (YAGNI).

#### Positive Consequences
- Clean separation between domain-agnostic `core` (`fileprocessor`, `ai`, `async`) and domain/agent orchestration (`resume`, `agent`, `mcp`).
- Deterministic MCP tools (`parseDocumentStructure`, `computeAiSlopSignals`, `checkpointAgentStage`) ground LLM evaluations in reproducible metrics.
- Host Apple Silicon Ollama acceleration (`host.docker.internal:11434`) works seamlessly alongside Dockerized `mongo:7.0` and `mcp-coordinator`.

#### Negative Consequences, Risks & Mitigations
- **Multi-starter autoconfiguration collisions** -> **Mitigation**: Disable default single-model `spring.ai.chat.client.enabled=false` and register explicit `@Qualifier("extractionChatClient")` and `@Qualifier("analysisChatClient")` beans in `DualAiProviderConfig`.
- **Untrusted resume files & prompt injection** -> **Mitigation**: Enforce magic-byte validation (`FileMagicNumberValidator`), `<= 5 MB` upload cap, and `<untrusted_resume_content>` prompt delimiters.

---

### 5. Trade-Off Matrix

| Option | Complexity | Performance / Latency | Operability & Rollback | Security / CVE Surface | Verdict |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Option 1 (Chosen)** | Low-Moderate (Modular Monolith + Docker MCP) | Fast (`202` `< 300ms`; local Ollama + Gemini Flash-Lite) | Single JAR + `docker-compose.yml`, trivial rollback | Minimal, BOM-governed Spring AI + Tika/PDFBox | **Selected** |
| **Option 2 (Microservices + Broker)** | High (4 deployables + broker) | Extra serialization & network hops | Multi-service deployment coordination | Larger container & broker attack surface | Rejected (YAGNI) |
| **Option 3 (Single Cloud LLM Only)** | Low | Violates local extraction & MCP requirement | High score variance without MCP signals | Raw unparsed binary sent externally | Rejected |

---

### 6. Security, Supply Chain & Operability Impact
- **CVE & Dependency Surface**: Governed by Spring Boot `4.2.0` BOM and Spring AI `2.1.0` BOM (`spring-ai-tika-document-reader`, `spring-ai-pdf-document-reader`, `spring-ai-starter-mcp-server-webmvc`, `spring-ai-starter-mcp-client`).
- **Trust Boundaries & Data Protection**: Magic-byte verification, XXE-safe document extraction, `<untrusted_resume_content>` prompt isolation, `X-User-Id` owner scoping, and `LogSanitizerUtils` CRLF/PII protection.
- **Observability & Reversibility**: Actuator health checks, stage checkpoint timestamps in `ResumeJobEntity`, and backward-compatible declarative MongoDB indexes (`config/index-config.yml`).
