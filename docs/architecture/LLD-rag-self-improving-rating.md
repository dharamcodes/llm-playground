# Low-Level Design (LLD): Self-Improving & Personalized RAG Pipeline

- **Author**: Loki (SDE3 — L5) | **Approver**: Odin (Staff — L6+)
- **Status**: `APPROVED` (`2026-12-17`)
- **Parent ADR**: [ADR-002](./ADR-002-langchain4j-chromadb-rag.md)

## 1. Concrete Package Contracts
- `com.techendear.app.core.rag` (domain-agnostic; zero `resume`/`rag`/`agent`/`application` imports):
  - `config/RagProps.java`, `config/LangChain4jRagConfig.java`
  - `model/VectorChunk.java`, `model/VectorMatch.java`
  - `port/VectorStorePort.java`, `port/LangChain4jVectorStoreAdapter.java`
  - `chunker/ResumeTextChunker.java`, `sanitizer/AnnotationPiiRedactor.java`
- `com.techendear.app.rag`:
  - `constant/{ExemplarTier, AnnotationSource, CriterionCategory, RoleFamily}.java`
  - `model/entity/{ResumeAnnotationEntity, UserRagProfileEntity}.java`
  - `model/request/{CreateAnnotationRequest, ResumeFeedbackRequest, UserRagProfileRequest}.java`
  - `model/response/{AnnotationResponse, AnnotationListResponse, UserRagProfileResponse, RagStatsResponse, RagTelemetry, RagReindexResponse}.java`
  - `repository/{ResumeAnnotationRepository, UserRagProfileRepository}.java`
  - `seed/CuratedExemplarSeeder.java`, `retriever/ResumeRagRetriever.java`, `harvester/ExemplarHarvester.java`
  - `service/RagKnowledgeService.java`, `service/impl/RagKnowledgeServiceImpl.java`, `service/mapper/RagServiceMapper.java`
- `com.techendear.app.application.controller.RagKnowledgeController`

## 2. MongoDB Collections & ESR Indexes (`src/main/resources/config/index-config.yml`)
| Collection | Index Name | Keys | Unique |
| :--- | :--- | :--- | :--- |
| `rag_annotations` | `uniq_annotation_id` | `{annotationId: 1}` | `true` |
| `rag_annotations` | `uniq_annotation_sha_tier` | `{contentSha256: 1, tier: 1}` | `true` |
| `rag_annotations` | `idx_tier_role_verified_created` | `{tier: 1, roleFamily: 1, verified: 1, createdAt: -1}` | `false` |
| `user_rag_profiles` | `uniq_rag_profile_user` | `{userId: 1}` | `true` |

## 3. REST API Surface & Canonical Error Mapping
| Method | Path | Header | Success | Errors |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/rag/annotations` | `X-User-Id` | `201 Created` | `400 (E0001/E0040)`, `409 (E0006)` |
| `GET` | `/api/v1/rag/annotations` | `X-User-Id` | `200 OK` | `400 (E0001/E0040)` |
| `PATCH` | `/api/v1/rag/annotations/{annotationId}/verify` | `X-User-Id` | `200 OK` | `400 (E0001/E0040)`, `404 (E0053)` |
| `DELETE` | `/api/v1/rag/annotations/{annotationId}` | `X-User-Id` | `204 No Content` | `400 (E0001/E0040)`, `404 (E0053)` |
| `POST` | `/api/v1/resumes/{resumeId}/feedback` | `X-User-Id` | `200 OK` | `400 (E0001/E0040)`, `403 (E0005)`, `404 (E0004)` |
| `GET` / `PUT` | `/api/v1/rag/profile` | `X-User-Id` | `200 OK` | `400 (E0001/E0040)` |
| `POST` | `/api/v1/rag/reindex` | `X-User-Id` | `200 OK` | `400 (E0040)`, `502 (E0052)` |
| `GET` | `/api/v1/rag/stats` | `X-User-Id` | `200 OK` | `400 (E0040)` |

## 4. Gate Sign-Off
- [x] **Phase 4 — Odin (Staff L6+) LLD Approval**: `APPROVED` (`2026-12-17`)
- [x] **Phase 5 — Loki (SDE3 L5) Code Review**: `APPROVED` (`2026-12-17` — 40 Java tests + 5 CLI tests passing, 96.75% line / 100% class JaCoCo coverage, zero Swagger annotations, zero core domain leaks, real ChromaDB 1.1.0 + MongoDB 7.0 Testcontainers verified)
- [x] **Phase 5 — Odin (Staff L6+) Final Merge Sign-Off**: `APPROVED` (`2026-12-17` — LangChain4j 1.25.0 + ChromaDB V2 contrastive RAG, PII redaction, anti-drift harvesting, 3-way OpenAPI/Bruno parity)
