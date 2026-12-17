# ADR-002: LangChain4j + Dockerized ChromaDB Contrastive RAG for Self-Improving Resume Rating

- **Status**: `ACCEPTED`
- **Date**: `2026-12-17`
- **Author**: Odin (Staff Software Engineer — L6+)
- **Supersedes / Extends**: [ADR-001](./ADR-001-dual-llm-and-docker-mcp.md)

## Context
Static system prompts alone cannot adapt a resume rating rubric to emerging engineering standards, domain-specific bar shifts, or an individual candidate's revision history. We need a Retrieval-Augmented Generation (RAG) layer that:
1. Grounds Agent 2 (HR Screening) and Agent 3 (Hiring Manager Technical Screening) with real **`TOP_CLASS`** and **`POOR_ANTI_PATTERN`** annotated resume exemplars.
2. Personalizes feedback across a user's resume iterations without leaking PII or cross-user data.
3. Runs cleanly in Spring Boot `4.2.0` / Java `27` alongside Spring AI `2.1.0`, MongoDB `7.0`, and Docker Compose.

## Decision
1. **Vector Database**: Run **ChromaDB (`chromadb/chroma:1.1.0`)** in Docker Compose on port `8000` using **Chroma API V2** (`/api/v2`), backed by persistent volume `chroma-data`.
2. **RAG Library**: Use **LangChain4j `1.x`** core modules (`langchain4j`, `langchain4j-chroma`, `langchain4j-embeddings-all-minilm-l6-v2-q`, `langchain4j-ollama`) wired programmatically inside `com.techendear.app.core.rag` (avoiding Spring Boot 3 starters that conflict with Spring Boot 4.2 autoconfiguration).
3. **Dual-Collection Isolation**:
   - `resume_exemplars_global`: PII-redacted `TOP_CLASS` and `POOR_ANTI_PATTERN` exemplars tagged by `tier`, `roleFamily`, `criterion`, `source`, `verified`.
   - `resume_personalization_user`: Strictly filtered by `userId == X-User-Id` for personal history, recurring weaknesses, and accepted rewrites.
4. **MongoDB as System of Record**: Persist all annotations (`rag_annotations`) and user personalization profiles (`user_rag_profiles`) in MongoDB 7.0 first; treat ChromaDB as a rebuildable vector index (`POST /api/v1/rag/reindex`).
5. **Default Embedding Model**: In-process quantized `AllMiniLmL6V2QuantizedEmbeddingModel` (384-dim, zero external model pull, deterministic offline/CI execution), configurable to Ollama (`nomic-embed-text`) via `app.rag.embedding.provider`.
6. **Anti-Drift & Resilience**: Auto-harvested exemplars (`score >= 88 && slop <= 15` or `score <= 45 || slop >= 55`) are PII-redacted, deduplicated by SHA-256, capped per role/tier, and stored as `verified = false` (lower priority than `SEED_CURATED` / `HUMAN_ANNOTATED`). ChromaDB outages degrade gracefully (`ragTelemetry.degraded = true`) without failing the resume pipeline.

## Consequences
- **Positive**: Contrastive calibration stabilizes ATS/slop/XYZ scores, personalized feedback tracks revision progress, zero external keys required for embeddings, and vector index is 100% rebuildable from MongoDB.
- **Trade-offs**: Adds ~100–250 ms retrieval latency and <= 4,500 chars (~1,100–1,500 tokens) prompt context per analysis, bounded strictly by `RagProps`.
