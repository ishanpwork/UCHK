# UCH Engineering Acceptance & QA Traceability Matrix

- **Contract:** [prd.md](../prd.md) Section 15.2 & 15.3
- **Rule:** Every requirement in Section 7 and NFR in Section 14 maps to concrete test IDs, fixtures, platforms, and evidence. Skipped tests require an explicit rationale and capability restriction; they never count as passing.

## Traceability Register

| requirement_id | test_id | platform | app_version | fixture | expected | actual | result | evidence | known_limitation |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| ACC-01 | T-ACC-01-WEB | web | pending | `sample-5mb.pdf` | Local PDF compression completes & downloads with zero upload requests | — | `not_run` | — | Browser memory cap applies |
| ACC-02..04 | T-ACC-AUTH-01 | api, web | pending | `auth-magic-link` | Idempotent signup, replay-proof device pair, instant session revoke | — | `not_run` | — | — |
| IN-01..03 | T-IN-CLIP-01 | macos, windows, android | pending | `concealed-secret-clip` | Rich representations preserved; OS exclusion markers & secrets suppressed | — | `not_run` | — | Heuristic secret detection imperfect (NFR-13) |
| IN-14, TR-17 | T-SEC-ZIP-01 | uch-core, worker | pending | `zip-traversal-bomb.zip` | Path traversal & decompression bomb rejected with zero disk exhaustion | — | `not_run` | — | — |
| IN-19 | T-IN-LOOP-01 | macos, windows | pending | `writeback-clipboard` | Writing stored clip to clipboard does not trigger recursive capture | — | `not_run` | — | — |
| LIB-03, NFR-02 | T-PERF-FTS-01 | uch-core | pending | `10k-clips-corpus` | p95 local search <= 300 ms; locked/excluded items absent | — | `not_run` | — | — |
| UX-01, NFR-01 | T-PERF-PANEL-01 | macos, windows | pending | `10k-clips-corpus` | p95 warm quick panel open <= 250 ms; non-destructive plain paste | — | `not_run` | — | — |
| UX-04..07 | T-AND-IME-01 | android | pending | `ime-password-field` | Basic typing works; no keystroke logging or network call; attach fallback shown | — | `not_run` | — | Depends on OS `CommitContent` support |
| TR-02..04, E2E-11 | T-TR-CAP-01 | uch-core, web | pending | `infeasible-2mb.pdf` | Original untouched; impossible cap reports `TARGET_SIZE_UNREACHABLE` + alternatives | — | `not_run` | — | — |
| TR-06, TR-25 | T-TR-SIG-01 | uch-core, worker | pending | `signed-contract.pdf` | Signature detected (`SIGNATURE_RISK`); warns before invalidating | — | `not_run` | — | — |
| COL-01..08 | T-COL-PKG-01 | web, desktop | pending | `client-deliverable-mix` | Ordered immutable revision; mixed media not silently dropped from PDF export | — | `not_run` | — | — |
| SH-02..07, E2E-18 | T-SH-ATOMIC-01 | api, viewer | pending | `concurrent-dl-cap` | Atomic `max_downloads` enforcement; live replacement transitions atomically | — | `not_run` | — | — |
| SH-23, NFR-19, E2E-23 | T-SEC-XSS-01 | viewer | pending | `malicious-script.html` | Isolated origin, strict CSP blocks script execution & cookie/token access | — | `not_run` | — | — |
| AN-03..08, E2E-15..17 | T-AN-BOT-01 | api, viewer | pending | `preview-bot-ua` | Bot excluded from qualified opens; consent refusal omits session pseudonym | — | `not_run` | — | — |
| SY-02..08, E2E-09 | T-SY-E2EE-01 | uch-core, api | pending | `revoked-device-sync` | Server sees ciphertext only; revoked device blocked from new epoch keys | — | `not_run` | — | Offline cache on compromised device cannot be guaranteed wiped |
| WS-01..07, E2E-22 | T-WS-ISOL-01 | api | pending | `cross-tenant-idor` | Admin cannot read member private library; cross-tenant IDs denied everywhere | — | `not_run` | — | — |
| PAY-03..11, E2E-20 | T-PAY-IDEM-01 | api | pending | `duplicate-renewal-webhook` | Out-of-order/duplicate billing webhooks yield exactly one ledger entry | — | `not_run` | — | — |
| NFR-18 | T-SEC-SSRF-01 | api, worker | pending | `ssrf-metadata-redirect` | Private IP / `169.254.169.254` / redirect bypass blocked | — | `not_run` | — | — |
| NFR-21 | T-SEC-LOGS-01 | api, uch-core | pending | `secret-payload-harness` | Zero secrets, clipboard bytes, or private URLs in logs/telemetry | — | `not_run` | — | — |
| E2E-01..28 | T-E2E-SUITE | all | pending | `e2e-master-fixtures` | Full acceptance coverage for PRD Section 9.1 (20-step journey) and Section 9.2 (E2E-01..28) | — | `not_run` | — | — |
