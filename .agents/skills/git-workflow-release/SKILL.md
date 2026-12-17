---
name: git-workflow-release
description: >-
  Google-style small atomic CL/PR discipline, Git branching, Conventional Commits, CI gate
  verification, and release/rollback governance for Odin (L6+), Loki (L5), and Thor (L4). Use when
  branching, structuring atomic commits, drafting PR descriptions, reviewing gates, and releasing.
---

# Git Workflow, Small CL Discipline & Release Governance

This skill defines Google-inspired Change List (CL) / Pull Request hygiene, branching, Conventional Commits, local pre-flight verification, and safe release/rollback governance for **Odin (L6+)**, **Loki (L5)**, and **Thor (L4)** in `llm-playground` (`com.techendear.app`).

---

## Small, Atomic CL / PR Principle (Google `eng-practices`)

- **One Logical Change per PR**: Each PR solves one coherent problem (one delivery phase slice, one endpoint/agent, one bugfix, one targeted refactor, or one CVE constraint). Never bundle unrelated refactors with functional behavior changes.
- **Keep Diffs Reviewable**: Prefer concise, self-contained PRs (`~100–400` lines of production diff excluding generated/test/OpenAPI fixtures) so Loki can perform a deep, thorough line-by-line review.
- **No Unrelated Noise**: Never commit secrets (`secrets.env` stays gitignored) or dirty runtime state (`bruno/environments/dev.bru` must stay clean and free of generated IDs).

---

## Branching Strategy

Branch short-lived topic branches directly off latest `main`:

| Branch Prefix | Usage | Example |
| :--- | :--- | :--- |
| `feature/` | New functional capability, agent, or endpoint | `feature/resume-three-agent-pipeline` |
| `fix/` | Defect fix, edge-case bug, test correction | `fix/pdf-magic-byte-validation` |
| `sec/` | CVE remediation, Gradle constraint, security hardening | `sec/constrain-tika-parsers` |
| `refactor/` | Behavior-preserving structural improvement | `refactor/extract-core-file-processor` |
| `chore/` | Build, Docker Compose, Gradle wrapper, CI workflow, docs | `chore/docker-mcp-coordinator-setup` |

### Branch Lifecycle
1. Sync `main` and create branch: `git checkout -b <prefix>/<slug> origin/main`.
2. Implement cleanly per the approved LLD along with full Tri-Deliverable artifacts.
3. Run the full local pre-flight verification chain (Gradle + OpenAPI JSON check + Bruno regression).
4. Push branch and open a Pull Request using [`.agents/templates/pr-template.md`](../../templates/pr-template.md).
5. Address Loki's 14-point review findings (`[BLOCKER]` items mandatory), obtain Odin's final architectural sign-off, verify CI `ci-gate` is green, and squash-merge to `main`.

---

## Conventional Commits Standard

```text
<type>(<scope>): <imperative summary <= 72 chars>

[optional body explaining WHY the change is needed and key trade-offs]

[optional footers: Closes #123, CVE-XXXX-YYYY, BREAKING CHANGE: ...]
```

### Allowed Types
- `feat`: New user-facing endpoint, core processor, MCP tool, or AI agent capability.
- `fix`: Bug fix.
- `sec`: Security patch, file-upload/prompt hardening, or CVE dependency constraint.
- `refactor`: Code restructuring without behavior change.
- `test`: New or improved unit, integration, or Bruno tests.
- `docs`: OpenAPI specs, ADRs, HLDs, LLDs, READMEs, or agent standards.
- `chore`: Gradle, Docker Compose, CI workflows, or tooling maintenance.
- `perf`: Latency, memory, token usage, or database query/index optimization.

---

## Pre-Push Quality Gate

Before pushing or marking a PR ready for review, **Thor** MUST pass every check locally with JDK 27 active:

```bash
# 1. Clean build, compilation, Spotless (Google Java Format 2.0.0 AOSP), full JUnit + Testcontainers suite & JaCoCo gate
./gradlew clean compileJava compileTestJava spotlessCheck test jacocoTestReport jacocoTestCoverageVerification

# 2. Validate static OpenAPI 3.1 JSON files
for f in src/main/resources/api-docs/*.json; do python3 -m json.tool "$f" > /dev/null; done

# 3. Run full Bruno API regression suite
./regression.sh ci

# 4. Verify git working tree has no unintended mutations (e.g. dev.bru and secrets.env clean)
git status --short
```

### Non-Negotiable Rules
- Never push if any step fails. Resolve formatting issues via `./gradlew spotlessApply`.
- Never disable tests, lower JaCoCo thresholds, or bypass `spotlessCheck` to force a green build.

---

## Pull Request Review & Merge Protocol

```mermaid
flowchart TD
    ThorDev["Thor (L4): Implement & Pass Pre-Flight"] --> PR["Open Atomic PR\n(with CI-GATES markers)"]
    PR --> CI["GitHub Actions ci.yml\nSpotless + Testcontainers + JaCoCo + Bruno"]
    CI --> LokiReview{"Loki (L5): 14-Point Google Code Review\n[BLOCKER] / [SUGGESTION] / [NIT]"}
    LokiReview -- "[BLOCKER] Changes Requested" --> ThorFix["Thor: Fix & Re-verify"]
    ThorFix --> CI
    LokiReview -- "LGTM" --> OdinReview{"Odin (L6+): Staff Architectural Sign-Off\n3-Way Parity, SLOs, Security & Rollback"}
    OdinReview -- "Revisions Required" --> ThorFix
    OdinReview -- "Approved & ci-gate Green" --> Merge["Squash & Merge to main"]
```

---

## PR Description Standard

Every PR MUST follow [`.agents/templates/pr-template.md`](../../templates/pr-template.md):
1. **Never remove or alter the `<!-- CI-GATES:START -->` ... `<!-- CI-GATES:END -->` comment markers**.
2. **High-Signal Context**: Explain *why* the change exists, link any ADR/HLD/LLD, list key modified components, and state the backward-compatibility and rollback plan.
3. **Create PR**:
   ```bash
   git diff --stat origin/main...HEAD
   gh pr create --title "<type>(<scope>): <summary>" --body-file pr-description.md --base main --head <branch-name>
   ```

---

## Release & Rollback Governance

1. **Backward-Compatible Persistence**: MongoDB schema and `index-config.yml` updates MUST remain compatible with the immediately previous container image during rolling deploys and rollbacks.
2. **Container & Local Docker Governance**:
   - Application and MCP containers run as non-root (`10001:10001`) with `--enable-native-access=ALL-UNNAMED` on Java 27.
3. **Rollback Plan**: Every PR and release documents how to revert cleanly (container tag rollback + index/schema compatibility confirmation).
