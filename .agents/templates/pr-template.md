# Pull Request

## 📝 Description
<!-- Clear, concise summary of what changed and why. Reference related Issue / HLD / LLD / ADR. -->

### Motivation & Context
<!-- What problem does this solve? Include non-obvious design decisions or trade-offs. -->

### Scope & Rollback Plan
- **Key Components Changed**: <!-- Controllers / Services / Persistence / OpenAPI / Bruno / Config -->
- **Backward Compatibility & Rollback**: <!-- Confirm additive/backward-compatible contracts & safe revert steps -->

---

<!-- CI-GATES:START -->
### 🚦 Mandatory CI Gates
| Mandatory Check | Command / Verification | Status |
| :--- | :--- | :---: |
| **Code Formatting** | `./gradlew spotlessCheck` | 🔴 Pending |
| **Compilation** | `./gradlew compileJava compileTestJava` | 🔴 Pending |
| **Automated Tests** | `./gradlew test` | 🔴 Pending |
| **Coverage Verification** | `./gradlew jacocoTestCoverageVerification` | 🔴 Pending |

### 🐶 Bruno API Regression Results
| Metric | Result |
| :--- | :---: |
| **Status** | 🔴 Pending |
| **Requests** | - |
| **Tests** | - |
| **Assertions** | - |
| **Duration** | - |
<!-- CI-GATES:END -->

---

### ✅ Pre-Review Checklist (Thor -> Loki -> Odin)
- [ ] Matches approved LLD with zero unauthorized contract drift
- [ ] Zero Swagger/OpenAPI annotations in Java controllers; static OpenAPI 3.1 JSON updated & synced in `openapi.json`
- [ ] Dual Bruno collections (`bruno/regression-test/` & `bruno/raw-requests/`) updated without mutating `bruno/environments/dev.bru`
- [ ] Error responses map verbatim to `ErrorType` and `src/main/resources/messages/message.yml`
- [ ] Local pre-flight passed (`./gradlew spotlessCheck test jacocoTestCoverageVerification` & `./regression.sh ci`)
