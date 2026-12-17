# AI-Friendly Flow Documentation Standards

This reference specifies how **Odin**, **Loki**, and **Thor** author deterministic, machine-parsable, visual flow documentation using Mermaid diagrams and structured Markdown across HLDs, LLDs, and feature briefs in `llm-playground` (`com.techendear.app`).

---

## The 6 Mandatory Flows

### Flow 1: Business Flow
- **Purpose**: Describes the end-to-end user journey, domain preconditions, 3-agent evaluation milestones, and business outcomes without infrastructure jargon.
- **Rules**:
  - Use ubiquitous domain language (`Candidate / Developer`, `ResumeJob`, `ExtractedResume`, `HrScreeningReport`, `HiringManagerReport`, `AtsScore`, `AiSlopReport`, `SixSecondScan`, `OptimizationArea`).
  - Explicitly state entry preconditions, actor permissions, and terminal business outcomes.
  - Render with a high-level `flowchart TD` or `flowchart LR`.

### Flow 2: Technical Flow
- **Purpose**: Maps exact runtime execution across application tiers, `core` file processors, MCP tool calls, Ollama/Gemini agents, thread boundaries, and MongoDB persistence.
- **Rules**:
  - Use `sequenceDiagram` with `autonumber`.
  - Include every participating component: `Client`, `ResumeAnalysisController`, `ResumeWorkflowServiceImpl`, `FileProcessor`, `McpCoordinator`, `DeveloperSubmissionAgent (Ollama)`, `HrScreeningAgent (Gemini)`, `HiringManagerTechnicalAgent (Gemini)`, `ResultOptimizationSynthesizer`, `ResumeServiceMapper`, `ResumeJobRepository`, and `MongoDB`.
  - Annotate file validation/normalization boundaries, MCP checkpoints, index-backed queries, and atomic stage updates.

### Flow 3: API Flow
- **Purpose**: Documents the exact HTTP transport contract synchronized with `src/main/resources/api-docs/*.json`.
- **Rules**:
  - Specify HTTP Method, path (`/api/v1/resumes`, `/api/v1/resumes/{resumeId}/analysis`), required headers (`Content-Type: multipart/form-data` or `application/json`, `X-User-Id` / `Authorization`, `X-Correlation-Id`), query/path parameters, and Jakarta validation constraints.
  - Provide exact request and response JSON examples for every supported status code (`2xx`, `4xx`, `5xx`).

### Flow 4: Error Flow
- **Purpose**: Exhaustively traces how every failure mode propagates to `ExceptionAdvice` and renders as a canonical error envelope.
- **Rules**:
  - Map every domain failure (`AppException` -> `AppErrorModel`) and infrastructure/LLM/MCP fault (`ServerException` -> `ServerErrorModel`).
  - Every `errorCode` and `message` MUST match `com.techendear.app.exception.constant.ErrorType` and `src/main/resources/messages/message.yml` character-for-character.
  - Categorize clearly into Client Errors (`4xx`) and Server Errors (`5xx`).

### Flow 5: Retry & Idempotency Flow
- **Purpose**: Defines retry safety, SHA-256 duplicate-upload semantics, MCP stage checkpointing, and failure recovery under LLM/network timeouts or duplicate client submissions.
- **Rules**:
  - Explicitly classify the operation's idempotency guarantee (naturally idempotent `GET`, or content-hash / idempotency-key guarded `POST` via compound index in `config/index-config.yml`).
  - Define exact behavior on `DuplicateKeyException` (`409 E0006`), Ollama/Gemini/MCP timeouts, malformed LLM structured JSON retries, and stage-level failure recording (`FAILED` status with failed stage diagnostic).
  - Document client/caller retry rules (which HTTP status codes are safe to retry vs. non-retryable `4xx`) and terminal failure handling.

### Flow 6: State Flow
- **Purpose**: Documents aggregate lifecycle states, valid transitions across the 3-agent pipeline, and forbidden transitions.
- **Rules**:
  - Use `stateDiagram-v2` with initial `[*]` and terminal states (`COMPLETED`, `FAILED`).
  - Label every transition with its triggering action/agent and guard condition (`UPLOADED -> EXTRACTING -> ANALYZING_HR -> ANALYZING_HIRING_MANAGER -> SYNTHESIZING -> COMPLETED`).
  - Document non-terminal/disallowed scenarios (e.g., polling analysis while `EXTRACTING` / `ANALYZING_*` returns `202 Accepted` or current stage progress without partial corrupt scores).

---

## Mermaid Syntax Guardrails

1. **Quote Labels Containing Special Characters**: Always wrap labels containing `()`, `[]`, `{}`, `/`, `:`, or `#` in double quotes:
   ```mermaid
   flowchart TD
       A["Validate Multipart File (FileMagicNumberValidator)"] --> B["Persist Job to MongoDB (index-config.yml)"]
   ```
2. **Line Breaks**: Use `\n` inside quoted strings instead of HTML `<br/>` or `<b>` tags.
3. **Supported Diagram Types**: Use exclusively `flowchart TD`, `flowchart LR`, `sequenceDiagram`, `stateDiagram-v2`, `classDiagram`, and `erDiagram`.
