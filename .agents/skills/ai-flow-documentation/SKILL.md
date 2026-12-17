---
name: ai-flow-documentation
description: >-
  Standardized AI-friendly workflow and Mermaid diagramming specification for Odin (L6+), Loki
  (L5), and Thor (L4). Use when authoring Business, Technical, API, Error, Retry/Idempotency, and
  State Flows in HLDs, LLDs, and architectural docs.
---

# AI-Friendly Flow Documentation Framework

This skill guides **Odin (L6+)**, **Loki (L5)**, and **Thor (L4)** in authoring unambiguous, machine-parsable flow diagrams and specifications for every domain feature in `llm-playground` (`com.techendear.app`).

---

## The 6 Mandatory Flows

Every non-trivial feature HLD/LLD documents **all 6 foundational flows**:

```mermaid
flowchart TD
    subgraph Boundary["User & API Boundary"]
        BF["1. Business Flow\nUser journey & 3-agent domain milestones"]
        AF["3. API Flow\nHTTP methods, multipart/JSON schemas & status codes"]
    end

    subgraph Internal["Internal Architecture, Core, MCP & Persistence"]
        TF["2. Technical Flow\nController, Service, Core FileProcessor, MCP, Ollama/Gemini Agents, Repo, MongoDB"]
        SF["6. State Flow\nResumeJob states, legal & forbidden transitions"]
    end

    subgraph Resilience["Failure Modes & Recovery"]
        EF["4. Error Flow\nExceptionAdvice -> ErrorType & messages/message.yml"]
        RF["5. Retry & Idempotency Flow\nSHA-256 content hashes, MCP stage checkpoints, LLM timeouts"]
    end

    BF --> TF
    AF --> TF
    TF --> SF
    TF -. "Exceptions" .-> EF
    EF -. "Recovery / Retry" .-> RF
```

---

## Specification for Each Flow

### 1. Business Flow
- **Purpose**: End-to-end user journey, entry preconditions, actor permissions, 3-agent screening perspectives (Developer Submission, HR Screening, Hiring Manager Technical Screening), and business outcomes.
- **Format**: Numbered walkthrough + high-level `flowchart TD` or `flowchart LR`.

### 2. Technical Flow
- **Purpose**: Exact runtime execution across tiers, `core` file processors, MCP coordinator calls, Ollama/Gemini agents, mappers, repositories, and MongoDB.
- **Format**: `sequenceDiagram` with `autonumber` naming real components (`ResumeAnalysisController`, `ResumeWorkflowServiceImpl`, `FileProcessor`, `McpCoordinator`, `DeveloperSubmissionAgent`, `HrScreeningAgent`, `HiringManagerTechnicalAgent`, `ResultOptimizationSynthesizer`, `ResumeServiceMapper`, `ResumeJobRepository`, `MongoDB`).

### 3. API Flow
- **Purpose**: Exact wire contract synchronized with `src/main/resources/api-docs/<module>-api.json`.
- **Format**: Markdown table + multipart/JSON request/response examples covering:
  - Endpoints (`POST /api/v1/resumes`, `GET /api/v1/resumes/{resumeId}/analysis`), headers (`Content-Type`, `X-User-Id`, `X-Correlation-Id`), validation bounds, success codes (`200`/`201`/`202`), and every error code (`400`, `403`, `404`, `409`, `413`, `415`, `422`, `500`, `502`, `504`).

### 4. Error Flow
- **Purpose**: Complete mapping from failure trigger -> `AppException` / `ServerException` / Spring MVC handler in `ExceptionAdvice` -> canonical `AppErrorModel` / `ServerErrorModel`.
- **Rules**: Every `errorCode` and `message` MUST match `com.techendear.app.exception.constant.ErrorType` and `src/main/resources/messages/message.yml` character-for-character:
  - `@Valid` failure -> `400 VALIDATION_FAILED (E0039)`
  - Empty file -> `400 EMPTY_FILE (E0041)`
  - Oversized file -> `413 FILE_TOO_LARGE (E0042)`
  - Unsupported file magic bytes -> `415 UNSUPPORTED_FILE_TYPE (E0043)`
  - Corrupt / unreadable document -> `422 UNPROCESSABLE_DOCUMENT (E0044)`
  - BOLA / unauthorized access -> `403 ACCESS_DENIED (E0005)`
  - Missing entity -> `404 DATA_NOT_FOUND (E0004)`
  - Unique index collision -> `409 DATA_EXISTS (E0006)`
  - Upstream AI/MCP error or timeout -> `502 AI_PROVIDER_ERROR (E0050)` / `504 AI_PROVIDER_TIMEOUT (E0051)`
  - Unhandled fault -> `500 INTERNAL_ERROR (E0007)`

### 5. Retry & Idempotency Flow
- **Purpose**: Document duplicate-upload safety (SHA-256 content hash), unique index enforcement (`config/index-config.yml`), external Ollama/Gemini/MCP timeout behavior, and safe caller retry rules.
- **Format**: `sequenceDiagram` illustrating initial call, failure/collision branch, idempotent outcome or `409 E0006`, and safe recovery.

### 6. State Flow
- **Purpose**: Lifecycle states, guard conditions, and disallowed transitions of each Aggregate Root.
- **Format**: `stateDiagram-v2` with explicit initial `[*]` and terminal states:
  ```mermaid
  stateDiagram-v2
      [*] --> UPLOADED: POST /api/v1/resumes (Validated File)
      UPLOADED --> EXTRACTING: Agent 1 (Ollama Developer Submission)
      EXTRACTING --> ANALYZING_HR: Agent 2 (Gemini HR Screening)
      ANALYZING_HR --> ANALYZING_HIRING_MANAGER: Agent 3 (Gemini HM Technical)
      ANALYZING_HIRING_MANAGER --> COMPLETED: Synthesize Result & Optimization Areas
      EXTRACTING --> FAILED: Extraction / MCP Fault
      ANALYZING_HR --> FAILED: Gemini / Timeout Fault
      ANALYZING_HIRING_MANAGER --> FAILED: Gemini / Timeout Fault
      COMPLETED --> [*]
      FAILED --> [*]
  ```

---

## Mermaid Syntax Guardrails
1. **Always quote labels containing special characters** (`()`, `[]`, `{}`, `/`, `:`, `#`): `id["Validate Payload (@Valid)"]`.
2. **Never use raw HTML tags** (`<br>`, `<b>`); use `\n` inside quoted strings.
3. **Stick to supported diagram types**: `flowchart TD`, `flowchart LR`, `sequenceDiagram`, `stateDiagram-v2`, `classDiagram`, `erDiagram`.
4. **Keep reference aligned**: See [AI Flow Standards Reference](../../references/ai-flow-standards.md).
