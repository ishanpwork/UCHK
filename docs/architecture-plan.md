# Universal Content Hub (UCH) — Architecture & Tech Stack Plan

- **Source specification:** [prd.md](./prd.md)
- **Status:** Confirmed stack & infrastructure baseline; contract design phase
- **Date:** 14 December 2026

### Locked-In Stack & Infrastructure Decisions

- **Shared Core (`uch-core`):** Rust compiled to native libraries (desktop/mobile) and WASM (web/extension)
- **Desktop (macOS / Windows):** Tauri 2 (Rust backend + TypeScript UI)
- **Web & Isolated Viewer:** Next.js (TypeScript) with separate origin for recipient viewer
- **Backend API:** TypeScript (Fastify) + OpenAPI 3.1
- **Infrastructure & Storage:** Portable Docker Compose stack (`PostgreSQL 16+`, `Redis/Valkey`, S3-compatible object storage via MinIO locally and Cloudflare R2 / S3 + CDN in production) with isolated sandboxed worker containers (`FFmpeg`, `LibreOffice`, `ClamAV`, `Tesseract`)

---

## 1. Architectural Drivers from the PRD

Every technology choice must satisfy the contractual constraints in [prd.md](./prd.md):

1. **Local-first & offline-capable (Sections 1, 4, NFR-07, NFR-15):** Core capture, private library, search, and supported transformations must run locally without mandatory network calls or payload telemetry.
2. **Strict domain separation (Section 11.3, SH-19, SY-11):**
   - **Private Sync Domain:** End-to-end encrypted payloads and sensitive metadata; server stores ciphertext only.
   - **Hosted Publication Domain:** Separate object store, isolated origin (`viewer` vs `app` domain for SH-23/NFR-19), server-readable only when explicitly published, with malware scanning and short-lived CDN tokens (`<= 60s` per Section 13.1).
   - **Cloud Processing Domain:** Ephemeral, isolated sandbox storage for explicitly authorized cloud transforms (TR-22).
3. **Low-latency compact surfaces (NFR-01, NFR-02, NFR-03):**
   - Desktop quick panel open `<= 250 ms` (p95) and local search `<= 300 ms` (p95) at 10k indexed items.
   - Native OS hooks required for macOS (`NSPasteboard`), Windows (`Win32` clipboard formats & exclusion markers), and Android (optional `InputMethodService` keyboard + `ShareCompat`/SAF).
4. **Shared domain invariants across surfaces (Sections 7.5, 8, 10):** Capability resolver, state machines (`Content`, `ProcessingJob`, `Share`, `Transfer`, `Subscription`), MIME/signature validation, and target-size solving should share a single canonical contract/core rather than diverging per platform.
5. **Security & parser isolation (NFR-16, NFR-17, NFR-18):** Untrusted parsers (PDF, SVG, Office, images, archives, video/audio) must execute in bounded, sandboxed workers (WASM / OS process sandbox / containerized workers) with strict memory/CPU/time budgets.

---

## 2. High-Level System Architecture

```
+-----------------------------------------------------------------------------------+
|                                  CLIENT SURFACES                                  |
|                                                                                   |
|  [Web/PWA + Tools]   [Chrome/Edge Ext]   [macOS / Windows]   [Android (+ IME)]    |
|  (Next.js / React)   (MV3 TypeScript)    (Tauri / Rust)      (Kotlin / Compose)   |
|         \                   |                   |                   /             |
|          +------------------+-------------------+------------------+              |
|                             |                                                     |
|                  Shared Core Engine (Rust -> Native + WASM)                       |
|       - Capability Resolver & MIME Sniffing     - Local SQLite + FTS5             |
|       - E2EE Crypto (XChaCha20-Poly1305 / X25519) - Content-Addressed Blob Store  |
|       - Local Transforms (Image/PDF/Text/CSV/ZIP) - Sync Delta & Conflict Engine  |
+-----------------------------------------------------------------------------------+
            | Explicit Sync (Ciphertext)     | Explicit Publish / Cloud Job / API
            v                                v
+-----------------------------------------------------------------------------------+
|                            CLOUD BACKEND & VIEWER                                 |
|                                                                                   |
|  [App & API Gateway] (HTTPS /v1, Idempotency, Rate Limits, Tenant Isolation)      |
|    ├── Identity, Device Trust, Workspaces & Policy (RBAC + Audit)                 |
|    ├── Sync Coordinator (Cursor deltas, tombstones, E2EE blob refs)               |
|    ├── Share & Publication Service (Immutable revisions, grants, revocation)      |
|    ├── Billing & Quota Ledger (Atomic reservations, Stripe / Play / App Store)    |
|    └── Analytics Ingress & Rollup (Bot filtering, consent gates, webhooks)        |
|                                                                                   |
|  [Isolated Viewer Origin] (Separate domain, strict CSP, short-lived CDN tokens)   |
|  [Sandboxed Worker Pool]  (Firecracker/gVisor containers: FFmpeg, LibreOffice,    |
|                            OCR, ClamAV/YARA scan, isolated temp storage)          |
|                                                                                   |
|  [Data Stores]                                                                    |
|    ├── PostgreSQL (Canonical metadata, state machines, ledger, audit)             |
|    ├── Redis / Valkey (Rate limits, short-lived sessions, job queues)             |
|    ├── S3 Bucket A: Private E2EE Sync Blobs                                       |
|    ├── S3 Bucket B: Ephemeral Cloud Job Storage (auto-expire TTL)                 |
|    └── S3 Bucket C: Hosted Publication Store + CDN                                |
+-----------------------------------------------------------------------------------+
```

---

## 3. Recommended Tech Stack (with Alternatives)

### 3.1 Shared Core Library (`uch-core`)
- **Recommendation:** **Rust** compiled to native libraries (macOS/Windows/Android JNI/iOS UniFFI) and **WebAssembly (WASM)** for Web & Browser Extensions.
- **Why:**
  - Single implementation of content-addressed hashing, MIME/magic-byte validation (`IN-14`), capability matrix resolution (`TR-01`), archive path-traversal/zip-bomb protection (`TR-17`), E2EE crypto (`ring` / `RustCrypto`), and sync state reconciliation (`SY-06`).
  - Powers instant local search (`SQLite` + `FTS5`) and image/PDF/text transforms without duplicating business logic across 5+ platforms.
- **Alternative:** TypeScript core for Web/Backend + native Swift/Kotlin/C# per client (lower initial Rust barrier, higher cross-platform drift risk).

### 3.2 Client Surfaces
| Surface | Recommended Stack | Key Native Integrations & Notes | Alternative |
| :--- | :--- | :--- | :--- |
| **Web App & Anonymous Utilities** | **Next.js (TypeScript) + React + Tailwind** | Runs `uch-core` WASM + Web Workers for zero-upload local utilities (`ACC-01`); PWA offline cache; strict CSP. | SvelteKit / Remix + Vite |
| **Isolated Recipient Viewer** | **Dedicated lightweight web app on separate origin** | Separate origin (`viewer.<domain>`) isolates untrusted previews (`SH-23`, `NFR-19`), minimal JS footprint for `NFR-04` (`LCP <= 2.5s`), consent-gated analytics. | Static edge-rendered routes |
| **Chrome / Edge Extension** | **Manifest V3 (TypeScript + Vite/CRXJS)** | `contextMenus`, optional `downloads` & `clipboardRead`, popup quick-capture, optional native messaging bridge to desktop app. | Plain MV3 bundle |
| **macOS & Windows Desktop** | **Tauri 2 (Rust backend + TypeScript UI)** | Low memory footprint for background agent (`NFR-08`) and `< 250ms` warm quick-panel (`NFR-01`); native Rust bindings to `NSPasteboard` (macOS) & Win32 clipboard formats/exclusion markers (`Windows`). | Electron (faster web parity, heavier idle RAM/battery) or fully native Swift + WinUI 3 (best OS fidelity, 2x codebase) |
| **Android App + Optional IME** | **Kotlin + Jetpack Compose** (+ Rust core via `uniffi` / JNI) | `InputMethodService` for optional keyboard (`UX-04`), `CommitContent` API for rich MIME, `DocumentsProvider` (`UX-11`), Share Target (`IN-07`), Google Play Billing. | React Native / Flutter (still requires native Kotlin for IME & `DocumentsProvider`) |
| **iOS / iPadOS Companion** *(proposed extension)* | **Swift + SwiftUI** (+ Rust core via `uniffi`) | Share Extension (`IN-07`), `UIPasteControl`, StoreKit 2; explicitly scoped without continuous background clipboard monitoring. | — |

### 3.3 Local & Cloud Processing Engines
| Capability | Local Engine (Client / WASM / Native) | Cloud Sandbox Engine (Explicit Consent Only) |
| :--- | :--- | :--- |
| **Images** (`TR-05`) | `image-rs` / `libvips` / WebCodecs / Canvas | `libvips` + `ImageMagick` (strict policy.xml) |
| **PDF** (`TR-06`, `TR-12`, `TR-15`) | `pdfium` / `lopdf` / `qpdf` (WASM/native) | `qpdf` + `ghostscript` / `pdfium` (sandboxed) |
| **Video / Audio** (`TR-07`, `TR-08`) | Native OS (`AVFoundation` / `MediaCodec` / `MediaFoundation`) or `ffmpeg.wasm` for small web clips | `FFmpeg` in gVisor/Firecracker container |
| **OCR** (`TR-13`) | OS native (`Apple Vision`, `Windows OCR`, `ML Kit`) or `tesseract` | `Tesseract` / PaddleOCR in worker |
| **Office -> PDF** (`TR-11`) | Best-effort client viewer or cloud fallback | Headless `LibreOffice` (macros disabled, no network) |
| **Tables / Text / ZIP** (`TR-09`, `TR-10`, `TR-17`) | Shared Rust/TS engines (100% local) | Same Rust/worker engine |
| **Malware Scan** (`NFR-16`) | N/A (local-only private) | `ClamAV` + file-type/YARA rules on hosted uploads |

### 3.4 Backend & Infrastructure
- **API Service:** **TypeScript (Fastify / NestJS)** or **Go** or **Rust (Axum)**.
  - *Recommendation:* **Go** or **TypeScript (Fastify)** for rapid API/billing/webhook/OAuth iteration while calling sandboxed worker binaries for heavy processing; OR **Rust (Axum)** if sharing validation/capability schemas natively with `uch-core`.
  - Use **OpenAPI 3.1** as the single source of truth for `/v1` routes (`API-07`), generating typed SDKs for web, extension, desktop, and mobile.
- **Primary Database:** **PostgreSQL 16+** (ACID transactions for reference counts, atomic download caps `SH-10`, usage reservations `PAY-05`, RBAC, and cursor sync).
- **Queue / Cache / Rate Limiting:** **Redis / Valkey** + **BullMQ / Temporal / NATS** (or cloud-native SQS/Cloud Tasks) for processing jobs, webhook retries with dead-letter queues (`API-06`), and sliding-window rate limits.
- **Object Storage & CDN:** **S3-compatible object storage** (AWS S3 / Cloudflare R2 / GCS) with 3 physically/logically isolated buckets (`private-sync`, `temp-jobs`, `hosted-shares`) + CDN supporting signed short-lived URLs (`<= 60s`) and instant edge revocation (`NFR-20`).
- **Analytics Store:** PostgreSQL partitioned tables or **ClickHouse** for `EngagementEvent` rollups (`AN-01`–`AN-16`) and bot-traffic classification.
- **Auth & Billing:**
  - Auth: Passwordless magic link + OAuth2/OIDC (plus enterprise SAML/OIDC for `WS-10`), short-lived JWT + opaque revocable refresh tokens in Redis/Postgres (`ACC-04`).
  - Billing: **Stripe** (web checkout, customer portal, tax, webhooks) + **Google Play Billing** + **Apple StoreKit** unified behind a central Entitlement Ledger (`PAY-04`).

---

## 4. Proposed Monorepo Structure

```text
UCHK/
├── docs/
│   ├── prd.md                    # Canonical Product Requirements Document
│   ├── architecture-plan.md      # This blueprint
│   ├── openapi/                  # /v1 OpenAPI 3.1 contract
│   ├── security/                 # Threat model, E2EE key protocol, capability matrix
│   └── qa/                       # Requirement-to-test traceability matrix (Sec 15.2)
├── crates/
│   ├── uch-core/                 # Domain model, state machines, capability resolver, crypto, sync
│   ├── uch-transforms/           # Local image/PDF/text/table/archive engines
│   └── uch-wasm/                 # WASM bindings for web & browser extension
├── services/
│   ├── api/                      # Core REST API (Auth, Content, Sync, Shares, Billing, Workspaces)
│   ├── worker/                   # Sandboxed cloud processing, scanning, preview generation
│   └── analytics/                # Event ingestion, bot filtering, rollups, webhooks
├── apps/
│   ├── web/                      # Public utilities, dashboard, account, workspace UI
│   ├── viewer/                   # Isolated-origin recipient share viewer
│   ├── extension/                # Chrome / Edge MV3 extension
│   ├── desktop/                  # Tauri app (macOS + Windows agent, quick panel, tray)
│   ├── android/                  # Kotlin app + optional IME keyboard + DocumentsProvider
│   └── ios/                      # Swift companion + Share Extension (proposed scope)
└── tests/
    ├── fixtures/                 # Adversarial & gold test files (PDF, SVG, ZIP bombs, tables)
    └── e2e/                      # End-to-end tests mapped to Section 9 & Section 15.2
```

---

## 5. Next Contract Deliverables

Before scaffolding application code, the following contract documents formalize the domain invariants, security boundaries, and APIs:

1. **Database & Local Storage Schema:** [postgres.sql](./schema/postgres.sql) and [sqlite-local.sql](./schema/sqlite-local.sql)
2. **E2EE & Security Boundary Design:** [e2ee-and-boundaries.md](./security/e2ee-and-boundaries.md)
3. **OpenAPI 3.1 `/v1` Specification:** [v1.yaml](./openapi/v1.yaml)
4. **QA Traceability Matrix:** [traceability-matrix.md](./qa/traceability-matrix.md)
