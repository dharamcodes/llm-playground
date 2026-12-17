---
name: api-design-docs
description: >-
  Documentation-as-Configuration, static OpenAPI 3.1 contract management, and canonical ErrorType &
  messages/message.yml mapping for Thor (Developer L4), Loki (SDE3 L5), and Odin (Staff L6+). Use
  when designing, authoring, and reviewing REST specs in src/main/resources/api-docs/ and Bruno
  collections.
---

# Documentation-as-Configuration & Google API Design Standards

This skill guides **Thor** (L4 authoring), **Loki** (L5 review), and **Odin** (L6+ contract governance) in maintaining authoritative static OpenAPI 3.1 JSON specifications, enforcing Google-style resource-oriented REST conventions, and preserving 100% 3-way parity across Java code, OpenAPI JSON, and Dual Bruno collections in `llm-playground` (`com.techendear.app`).

---

## The Documentation-as-Configuration Standard

1. **Authoritative Static Specs**: REST contracts live as versioned OpenAPI 3.1 JSON files in `src/main/resources/api-docs/<module>-api.json` (e.g., `resume-api.json`) and are mirrored in `src/main/resources/api-docs/openapi.json`.
2. **Zero Swagger Annotations in Java**: Controllers and DTO records MUST NEVER carry `@Operation`, `@ApiResponses`, `@ApiResponse`, `@Tag`, `@Parameter`, or `@Schema`. Keep production Java code clean and free of documentation noise.
3. **The 3-Way Parity Law**: An API change is incomplete unless all three representations are 100% identical in paths, HTTP methods, field names, types, validation bounds, and error codes:
   - Java Request/Response `record`s and `@RestController` routes.
   - Static OpenAPI 3.1 specs (`src/main/resources/api-docs/<module>-api.json` + `openapi.json`).
   - Dual Bruno suites (`bruno/regression-test/<module>/*.bru` + `bruno/raw-requests/<module>/*.bru`).
4. **SpringDoc Discovery & Integration Verification**:
   - Register every module spec once in `src/main/resources/config/springdoc-config.yml` (imported by `src/main/resources/application.yml`).
   - Serve static specs via `OpenApiConfig` (`/docs/**` -> `classpath:/api-docs/`, active when `@Profile("!prod")`).
   - Assert every spec URL and schema title in `OpenApiIntegrationTest`.

---

## API Documentation Layout

```text
src/main/resources/api-docs/
├── openapi.json               # Unified API catalog (all modules synchronized)
└── resume-api.json            # /api/v1/resumes (Upload Resume & Get Deep Resume Analysis)
```

---

## Canonical Error Envelopes & Exact `messages/message.yml` Mapping

### 1. Canonical Envelope (`AppErrorModel` / `ServerErrorModel`)
All client/domain errors (`AppException` and Spring MVC binding/validation exceptions in `ExceptionAdvice`) return `AppErrorModel`:
```json
{
  "errorCode": "E0001",
  "message": "Invalid parameter.",
  "timestamp": "2026-12-16T08:00:00Z"
}
```
Server exceptions (`ServerException`) return `ServerErrorModel` (`errorCode`, `message`, `timestamp`, `uri`).

> [!IMPORTANT]
> Never invent ad-hoc error fields (`code`, `status`, `error`, `details`) outside `AppErrorModel` / `ServerErrorModel`.

### 2. Verbatim `ErrorType` <-> `src/main/resources/messages/message.yml` Table
Every documented error response MUST use an enum constant from `com.techendear.app.exception.constant.ErrorType` and its character-for-character string from `src/main/resources/messages/message.yml`:

| HTTP Status | `ErrorType` Enum | Code | Exact Message (`messages/message.yml`) | Scenario |
| :--- | :--- | :--- | :--- | :--- |
| `400` | `INVALID_PARAMETER` | `E0001` | `Invalid parameter.` | Invalid param value or business-rule parameter error |
| `400` | `INVALID_JSON_FORMAT` | `E0016` | `Invalid JSON format.` | Malformed or unreadable JSON payload |
| `400` | `VALIDATION_FAILED` | `E0039` | `Validation failed.` | Jakarta Bean Validation (`@Valid`) failure |
| `400` | `MISSING_PARAMETER` | `E0040` | `Required parameter is missing.` | Missing required query/path/multipart parameter |
| `400` | `EMPTY_FILE` | `E0041` | `Uploaded file is empty.` | Zero-byte uploaded resume |
| `403` | `ACCESS_DENIED` | `E0005` | `Access denied.` | Cross-user BOLA/IDOR violation |
| `404` | `DATA_NOT_FOUND` | `E0004` | `Data not found.` | Resume job or analysis not found |
| `405` | `METHOD_NOT_ALLOWED` | `E0037` | `HTTP method not allowed.` | Unsupported HTTP method on path |
| `409` | `DATA_EXISTS` | `E0006` | `Data already exists.` | Unique constraint collision |
| `413` | `FILE_TOO_LARGE` | `E0042` | `Uploaded file exceeds maximum allowed size.` | Multipart file exceeds size cap |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | `E0038` | `Unsupported media type.` | Unsupported request `Content-Type` |
| `415` | `UNSUPPORTED_FILE_TYPE` | `E0043` | `Unsupported resume file format. Allowed formats: PDF, DOCX, TXT.` | Rejected magic-byte file type |
| `422` | `UNPROCESSABLE_DOCUMENT` | `E0044` | `Unable to extract readable text from document.` | Corrupt or image-only document |
| `500` | `INTERNAL_ERROR` | `E0007` | `Internal server error.` | Unhandled server error |
| `502` | `AI_PROVIDER_ERROR` | `E0050` | `AI analysis provider returned an error.` | Ollama, Google GenAI, or MCP failure |
| `504` | `AI_PROVIDER_TIMEOUT` | `E0051` | `AI analysis timed out.` | Ollama, Google GenAI, or MCP timeout |

---

## Google Resource-Oriented REST Design Rules (AIP-Inspired)

1. **Predictable Resource Paths & Shallow Nesting**: Version under `/api/v1/<resource>`; keep sub-resource nesting `<= 2` levels (e.g., `POST /api/v1/resumes`, `GET /api/v1/resumes/{resumeId}/analysis`).
2. **Bounded Payloads & Pagination**: Multipart uploads MUST declare `multipart/form-data` binary schema with explicit size/format constraints; any listing endpoint MUST clamp pagination (`page >= 0`, `1 <= size <= 100`, returning `PagedResponse<T>`).
3. **Consistent Status Semantics**: `202 Accepted` (async job accepted) or `201 Created` for resume upload, `200 OK` for completed/in-progress analysis retrieval, `404` when target is absent, `415`/`422` for invalid documents.
4. **Backward-Compatible Evolution**: Never remove or rename fields or narrow accepted enums in place; introduce new fields additively with safe defaults.
5. **No Dead Specs**: Whenever an endpoint or DTO is removed from Java code, remove its paths and schemas from both `<module>-api.json` and `openapi.json` in the same PR.

---

## Delivery & Review Flow

```mermaid
flowchart LR
    Thor["Thor (L4)\nClean Controllers + Static OpenAPI 3.1 JSON\n+ Dual Bruno Collections"] --> Loki["Loki (L5)\n14-Point Review: 3-Way Parity,\nErrorType & message.yml Match"]
    Loki -- "LGTM" --> Odin["Odin (L6+)\nContract Evolution & Final Sign-Off"]
    Loki -- "[BLOCKER]" --> Thor
    Odin -- "Revisions" --> Thor
```
