---
name: test-engineering
description: >-
  Google Developer (L4) deep Java 27 production implementation craft, hermetic testing (Unit,
  Controller, Testcontainers MongoDB, deterministic LLM/MCP test doubles, BVA), static OpenAPI 3.1
  authoring with canonical ErrorType & messages/message.yml mapping, and Dual Bruno collections
  (in-memory caching) for Thor.
---

# Deep Java 27 Implementation, Hermetic Testing & Tri-Deliverable Framework (Thor — Developer L4)

This skill equips **Thor** (Software Engineer / Google L4) to write clean, idiomatic, production-hardened Java 27 code in `llm-playground` (`com.techendear.app`) and ship all three mandatory deliverables — **Hermetic Tests**, **Static OpenAPI 3.1 JSON**, and **Dual Bruno Collections** — ready to pass **Loki's (L5)** 14-point code review and **Odin's (L6+)** architectural sign-off on the first pass.

---

## Deep Google-Level Implementation Craft (Write Code Like a Google SWE)

Before writing tests or docs, Thor's production code MUST meet Google L4+ implementation quality:

1. **Cohesion & Control Flow**:
   - Keep methods small and single-purpose (one level of abstraction per method).
   - Use **guard clauses / early returns** at method entry to keep nesting depth `<= 2`.
   - Write self-documenting names; add comments **only** to explain *why* (non-obvious invariants, edge-case guards, external LLM/MCP quirks), never *what*.
2. **Java 27 & Effective Java Idioms**:
   - Immutable `record`s for all request/response DTOs, structured AI agent outputs, and value objects.
   - Defensive copies on collection boundaries (`List.copyOf`, `Set.copyOf`, `Collections.unmodifiable*`); never return `null` collections.
   - Exhaustive `switch` expressions on enums without unnecessary `default` branches.
   - Explicit `ZoneOffset.UTC` and `Locale.ROOT` for all date and case conversions (`trim().toLowerCase(Locale.ROOT)`).
   - Constructor injection (`@RequiredArgsConstructor` with `private final` fields) and explicit `@Qualifier` on dual-LLM `ChatClient` dependencies; zero mutable state in Spring singletons.
3. **Security, Performance & Error Rigor**:
   - Validate uploaded file magic bytes and size in `core.fileprocessor`, isolate extracted resume text inside prompt delimiters, enforce user ownership on analysis retrieval, and sanitize all untrusted log values with `LogSanitizerUtils.sanitizeForLog(...)`.
   - Never log API keys (`GOOGLE_API_KEY`, `OPENAI_API_KEY`), bearer tokens, or raw resume PII.
   - Throw `AppException(ErrorType)` or `ServerException(ErrorType)` only — zero bare `RuntimeException`s, zero swallowed exceptions.
   - Clamp pagination (`page >= 0`, `1 <= size <= 100`), verify every new query has an ESR-aligned index in `src/main/resources/config/index-config.yml`, and handle `DuplicateKeyException` -> `409 DATA_EXISTS (E0006)`.
   - Use `@Mapper(config = DefaultMapperConfig.class)` (`ReportingPolicy.ERROR`) for all MapStruct mappers.

---

## Thor's Mandatory Tri-Deliverable Standard

For **every API created or modified**, Thor ships three tightly synchronized deliverables:

1. **Complete Hermetic Test Pyramid**:
   - **Unit Tests**: Isolated tests for `core.fileprocessor` (PDF, DOCX, TXT, corrupt/spoofed files), MCP deterministic analyzers, each sequential agent (`DeveloperSubmissionAgent`, `HrScreeningAgent`, `HiringManagerTechnicalAgent`, `ResultOptimizationSynthesizer`), services, and mappers (JUnit 5 + Mockito + AssertJ deep assertions).
   - **Controller & Integration Tests**: `@SpringBootTest` + `MockMvc` + authentic Testcontainers `mongo:7.0` (`BaseTestSetup`) + deterministic Ollama/Gemini/MCP stubs verifying multipart upload, stage progression, real MongoDB queries, `index-config.yml` constraints, and `BaseEntity` auditing — with **zero live external API key dependency**.
   - **Boundary Value Analysis (BVA) & Negative/Security Tests**: Empty file, oversized file, spoofed magic bytes, image-only empty-text PDF, null/blank params, invalid score ranges, BOLA cross-user isolation, and LLM/MCP failure branches.
   - **Coverage**: Pass `>= 95%` line coverage CI hard gate in `build.gradle` and target `100%` critical decision branch coverage.
2. **OpenAPI 3.1 Documentation-as-Configuration**:
   - Static JSON specs in `src/main/resources/api-docs/<module>-api.json` + mirrored in `src/main/resources/api-docs/openapi.json`.
   - **Zero Swagger annotations** (`@Operation`, `@ApiResponses`, `@Tag`, `@Parameter`, `@Schema`) in Java controllers or DTOs.
   - Every error response (`400`, `401`, `403`, `404`, `405`, `409`, `413`, `415`, `422`, `500`, `502`, `504`) maps strictly to `com.techendear.app.exception.constant.ErrorType` and verbatim messages in `src/main/resources/messages/message.yml` via `AppErrorModel` / `ServerErrorModel`.
   - Registered in `src/main/resources/config/springdoc-config.yml` and verified in `OpenApiIntegrationTest`.
3. **Dual Bruno Collections (Zero File Mutation)**:
   - **Automated Regression Suite** (`bruno/regression-test/<module>/*.bru`): Sequentially numbered scenarios with Chai assertions and dynamic in-memory variable chaining via `bruno/configuration.js`.
   - **Raw Request Templates** (`bruno/raw-requests/<module>/*.bru`): Standalone, parameterizable requests with `docs { ... }` blocks for manual developer testing.
4. **Spotless Cleanliness**: Google Java Format `2.0.0` (AOSP; `./gradlew spotlessCheck`).

---

## The Hermetic Testing Pyramid

```mermaid
flowchart TD
    E2E["3. Dual Bruno API Collections\nbruno/regression-test/<module>/*.bru & bruno/raw-requests/<module>/*.bru\nEnd-to-end multipart upload, analysis retrieval, BOLA, BVA & cleanup"] --> IT["2. Controller & Testcontainers Integration Tests\n@SpringBootTest + MockMvc + BaseTestSetup (mongo:7.0) + Hermetic LLM/MCP Stubs\nReal MongoDB queries, index-config.yml constraints, 3-agent pipeline & auditing"]
    IT --> Unit["1. Isolated Hermetic Unit Tests\nJUnit 5 + Mockito + AssertJ\nCore file processors, MCP tools, 3 sequential agents, services, mappers & 100% error branches"]
```

---

## Google Testing Principles (Hermetic, Deterministic, Behavior-Focused)

### 1. Test Behavior, Not Implementation Details
- Assert observable outputs, state transitions, and persisted records rather than brittle internal helper call orders.
- **Zero Flakiness & Zero External Network Coupling**: Never use `Thread.sleep(...)` (use `Awaitility` with bounded timeouts where async virtual-thread jobs are verified), wall-clock race assumptions, or live Google API calls in unit/integration tests.

### 2. Clear BDD Naming & AAA / Given-When-Then Structure
Use descriptive `@DisplayName` and method names stating scenario and expected outcome:
```java
@Test
@DisplayName("Should complete 3-agent resume analysis and attach suggestions for every scored point")
void shouldCompleteThreeAgentAnalysisWhenValidPdfUploaded() {
    // Given
    MockMultipartFile pdfFile = new MockMultipartFile(
            "file", "senior-backend-resume.pdf", "application/pdf", validPdfBytes);

    // When
    ResumeUploadResponse upload = workflowService.uploadResume("user-42", "Staff Engineer", pdfFile);
    ResumeAnalysisResponse analysis = workflowService.getAnalysis("user-42", upload.resumeId());

    // Then
    assertThat(analysis)
            .isNotNull()
            .satisfies(res -> {
                assertThat(res.status()).isEqualTo(AnalysisStatus.COMPLETED);
                assertThat(res.atsScore().score()).isBetween(0, 100);
                assertThat(res.atsScore().suggestion()).isNotBlank();
                assertThat(res.aiSlop().percentage()).isBetween(0, 100);
                assertThat(res.hrSixSecondScan().suggestion()).isNotBlank();
                assertThat(res.hiringManagerSixSecondScan().suggestion()).isNotBlank();
                assertThat(res.optimizationAreas()).isNotEmpty();
            });
}
```

### 3. Deep AssertJ Assertions & Exact Error Verification
- **Forbidden**: Weak checks like `assertNotNull(response)` or `assertTrue(list.size() > 0)`.
- **Required**: Verify exact `AppException` / `ServerException` class and `ErrorType`:
  ```java
  assertThatThrownBy(() -> workflowService.uploadResume("user-42", "Backend Engineer", spoofedExeFile))
          .isInstanceOf(AppException.class)
          .extracting(ex -> ((AppException) ex).getErrorType())
          .isEqualTo(ErrorType.UNSUPPORTED_FILE_TYPE);

  verify(resumeJobRepository, never()).save(any());
  ```

### 4. Boundary Value Analysis (BVA) Matrix
| Category | Test Inputs | Expected Outcome |
| :--- | :--- | :--- |
| **Missing / Empty File** | `0`-byte file or missing `file` part | `400 EMPTY_FILE (E0041)` / `MISSING_PARAMETER (E0040)` |
| **Oversized File** | `> 5 MB` upload | `413 FILE_TOO_LARGE (E0042)` |
| **Spoofed / Unsupported MIME** | `.pdf` filename containing `.exe`/ZIP non-DOCX bytes | `415 UNSUPPORTED_FILE_TYPE (E0043)` |
| **Unextractable Scanned PDF** | Image-only PDF yielding blank text | `422 UNPROCESSABLE_DOCUMENT (E0044)` |
| **Blank / Oversized Metadata** | `""` on `@NotBlank` `userId` or `targetRole > 120` chars | `400 VALIDATION_FAILED (E0039)` |
| **Cross-User BOLA Access** | `user-B` requesting `user-A`'s `resumeId` | `403 ACCESS_DENIED (E0005)` / `404 DATA_NOT_FOUND (E0004)` |
| **Upstream LLM / MCP Fault** | Ollama / Gemini / MCP timeout or invalid schema | `502 AI_PROVIDER_ERROR (E0050)` / `504 AI_PROVIDER_TIMEOUT (E0051)` |

### 5. Authentic Testcontainers MongoDB Integration (`BaseTestSetup`)
Extend `com.techendear.app.common.BaseTestSetup` (which manages the shared `mongo:7.0` `ContainerSetup`, dynamic `spring.mongodb.uri`, `MockMvc`, `ObjectMapper`, and deterministic `@TestConfiguration` LLM/MCP stubs):
- Verify real `DuplicateKeyException` and compound index queries from `src/main/resources/config/index-config.yml`.
- Verify `BaseEntity` auditing (`createdBy`, `createdAt`, `updatedBy`, `updatedAt`) and `@Base32IdGen` identifier generation.
- Verify `OpenApiIntegrationTest` for every static spec registered in `config/springdoc-config.yml`.

---

## Static OpenAPI 3.1 & Canonical Error Mapping

Maintain all specs under `src/main/resources/api-docs/<module>-api.json` + unified `openapi.json` and register in `src/main/resources/config/springdoc-config.yml`. Every error example MUST match `ErrorType` and `src/main/resources/messages/message.yml` character-for-character:

| HTTP Status | `ErrorType` Enum | Code | Exact Message (`messages/message.yml`) | Typical Trigger |
| :--- | :--- | :--- | :--- | :--- |
| `400` | `INVALID_PARAMETER` | `E0001` | `Invalid parameter.` | Invalid query/path param or business-rule parameter error |
| `400` | `INVALID_JSON_FORMAT` | `E0016` | `Invalid JSON format.` | Malformed JSON body (`HttpMessageNotReadableException`) |
| `400` | `VALIDATION_FAILED` | `E0039` | `Validation failed.` | Jakarta `@Valid` / `ConstraintViolationException` failure |
| `400` | `MISSING_PARAMETER` | `E0040` | `Required parameter is missing.` | Missing required `@RequestParam` / `@RequestPart` |
| `400` | `EMPTY_FILE` | `E0041` | `Uploaded file is empty.` | Zero-byte multipart upload |
| `403` | `ACCESS_DENIED` | `E0005` | `Access denied.` | Cross-user BOLA violation or unauthorized access |
| `404` | `DATA_NOT_FOUND` | `E0004` | `Data not found.` | `resumeId` or user analysis absent |
| `405` | `METHOD_NOT_ALLOWED` | `E0037` | `HTTP method not allowed.` | Unsupported HTTP verb on route |
| `409` | `DATA_EXISTS` | `E0006` | `Data already exists.` | Duplicate idempotency key / active collision |
| `413` | `FILE_TOO_LARGE` | `E0042` | `Uploaded file exceeds maximum allowed size.` | Multipart payload exceeds max bytes |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | `E0038` | `Unsupported media type.` | Unsupported `Content-Type` header |
| `415` | `UNSUPPORTED_FILE_TYPE` | `E0043` | `Unsupported resume file format. Allowed formats: PDF, DOCX, TXT.` | Magic-byte check rejected file format |
| `422` | `UNPROCESSABLE_DOCUMENT` | `E0044` | `Unable to extract readable text from document.` | Corrupt or image-only PDF without extractable text |
| `500` | `INTERNAL_ERROR` | `E0007` | `Internal server error.` | Unhandled runtime fault |
| `502` | `AI_PROVIDER_ERROR` | `E0050` | `AI analysis provider returned an error.` | Ollama, Gemini, or MCP execution fault |
| `504` | `AI_PROVIDER_TIMEOUT` | `E0051` | `AI analysis timed out.` | Upstream LLM or MCP timeout |

---

## Mandatory Dual Bruno API Collections

### 1. Automated Regression Scenarios (`bruno/regression-test/<module>/*.bru`)
- **Sequential Ordering**: Include `folder.bru` and sequentially numbered requests (`01-upload-resume-pdf-success.bru`, `02-get-resume-analysis-success.bru`, validation, unsupported file type, cross-user BOLA, not-found).
- **In-Memory Runtime Variable Caching (Zero File Mutation)**:
  - Keep all per-run identifiers (`runId`, `userId`, `resumeId`) **empty** in `bruno/environments/dev.bru`.
  - Generate and chain all runtime identifiers exclusively through `bruno/configuration.js` (`config.setShared(bru, key, val)` -> `bru.setVar` **only**; **never** call `bru.setEnvVar`), so running Bruno or `./regression.sh` never modifies tracked files in git.

### 2. Raw Manual Request Templates (`bruno/raw-requests/<module>/*.bru`)
- Include `folder.bru` and standalone, parameterizable requests using `{{baseUrl}}` and a `docs { ... }` block summarizing purpose, parameters, and status codes.

---

## Local Pre-Flight Verification

Before opening a PR for Loki's 14-point review, Thor executes:

```bash
# 1. Clean compile, Spotless (Google Java Format 2.0.0 AOSP), full JUnit + Testcontainers suite, JaCoCo gate
./gradlew clean compileJava compileTestJava spotlessCheck test jacocoTestReport jacocoTestCoverageVerification

# 2. Validate static OpenAPI JSON syntax
for f in src/main/resources/api-docs/*.json; do python3 -m json.tool "$f" > /dev/null; done

# 3. Execute full Bruno regression suite
./regression.sh ci
```
