# UCH Security, E2EE & Domain Isolation Specification

- **Source specification:** [prd.md](../prd.md) (Sections 7.2, 7.11, 11.3, 14, 16)
- **Status:** Draft security architecture — requires independent cryptographic & penetration review prior to production claims (`Sec. 11.3`, `NFR-24`)

---

## 1. Four-Domain Isolation Model

UCH strictly separates private user storage from server-readable processing and public sharing. A feature must never conflate or silently bridge these domains.

| Domain | Storage & Origin | Encryption Model | Server Readability | Allowed Operations |
| :--- | :--- | :--- | :--- | :--- |
| **1. Local-Only** | Client vault (`sqlite-local` + OS blob dir) | OS keystore (macOS Keychain, Windows DPAPI/Credential Guard, Android Keystore, iOS Keychain) | **None** (never leaves device) | Capture, search (`FTS5`), local transforms, collections, local export (`ACC-01`, `NFR-15`) |
| **2. Private Sync** | `private_sync` S3 bucket + encrypted metadata rows | **E2EE Client-Side AEAD** (`XChaCha20-Poly1305` / `AES-256-GCM`) | **Ciphertext only** (server cannot decrypt payloads or `*_enc` fields) | Multi-device sync (`SY-01`..`SY-12`), encrypted backups (`SY-08`) |
| **3. Cloud Processing** | `temp_job` S3 bucket (auto-expire TTL) | TLS in transit; server-managed encryption at rest; ephemeral worker RAM/disk | **Temporarily readable** after explicit user consent (`TR-22`, `E2E-28`) | Sandboxed `FFmpeg`, `LibreOffice`, heavy OCR, batch cloud jobs |
| **4. Hosted Publication** | `hosted_pub` S3 bucket + **isolated viewer origin** (`viewer.<domain>`) | TLS in transit; server-managed encryption at rest; short-lived signed CDN URLs (`<= 60s`) | **Server-readable** for ClamAV scanning, streaming, and safe preview generation | Public/password/verified shares (`SH-01`..`SH-24`), engagement analytics (`AN-*`) |

---

## 2. Private Sync E2EE Key Hierarchy (`SY-02`, `SY-03`, `SY-08`, `ACC-07`)

> **Constraint:** Use standard, audited cryptographic primitives (`RustCrypto` / `libsodium` / `ring`). Never invent custom cryptography (`NFR-12`).

### 2.1 Key Material
1. **Device Identity Keypair (`DIK_pub`, `DIK_priv`):** `Ed25519` + `X25519` generated locally on device during setup; private key pinned in OS hardware-backed keystore where available.
2. **Account Root Key (`ARK`):** 256-bit random master key generated on the user's first sync-enabled device.
   - Exported to the user as a **Recovery Key** (e.g., 24-word BIP-39-style mnemonic or high-entropy formatted token) with explicit warning (`ACC-07`, `SY-08`).
   - Never sent to UCH servers in plaintext. Optionally wrapped client-side with a user recovery passphrase via `Argon2id` if user opts into passphrase-assisted recovery.
3. **Key-Encryption Key (`SyncEpochKey_n`):** Derived from `ARK` (or rotated epoch key wrapped to each trusted device's `DIK_pub`). Rotated whenever a device is revoked (`SY-03`).
4. **Per-Blob / Per-Object Data Encryption Key (`DEK`):** Random 256-bit key per `Blob` and per `ContentObject` metadata record, encrypted with `XChaCha20-Poly1305` (with AAD binding `owner_scope_id || object_id || version_id` to prevent ciphertext swapping across objects/tenants).

### 2.2 Device Enrollment (`ACC-03`)
1. New device generates (`DIK_pub`, `DIK_priv`) and displays/scans a short-lived single-use pairing challenge (`device_pairing_challenges`).
2. Existing trusted device verifies the authenticated challenge, displays device name/OS/fingerprint for user confirmation, and wraps the current `SyncEpochKey_n` to the new device's `DIK_pub`.
3. If no trusted device is online, the user enters their offline **Recovery Key** (`ARK`) on the new device (`ACC-07`).

### 2.3 Device Revocation (`SY-03`, `SY-10`)
1. Owner revokes device `dev_X` via API (`DELETE /v1/devices/{id}`).
2. Server marks `devices.trust_state = 'revoked'` and immediately revokes all `sessions` for `dev_X`.
3. Remaining trusted devices rotate `SyncEpochKey_{n+1}` and re-wrap only for active `trusted` devices. Future synced objects cannot be decrypted by `dev_X`.
4. **Disclosed limitation (`SY-03`, `E2E-09`):** Locally cached ciphertext/plaintext already decrypted on an offline compromised device cannot be guaranteed remotely wiped.

### 2.4 Documented Metadata Leakage (`SY-02`)
Even with E2EE payloads and encrypted titles/metadata (`title_enc`, `source_metadata_enc`, `payload_enc`), the server **does observe**:
- Account ID, workspace ID, device IDs, platform, and sync timestamps.
- Opaque object IDs, ciphertext byte lengths (bucketed/padded where practical, exact billing byte counts), and object reference counts.
- Whether an object belongs to `private_sync` vs `hosted_pub`.
- **Search limitation (`Sec. 10.2`):** Full-text search (`FTS5`) runs **strictly client-side** on decrypted local devices. The cloud server never builds plaintext full-text search indexes over E2EE private items.

---

## 3. Explicit Bridge: Private E2EE -> Cloud Job / Hosted Share (`SY-11`, `TR-22`, `E2E-28`)

Because the server cannot decrypt `private_sync` blobs:
1. **Cloud Transform (`TR-22`):** Client prompts user with exact file scope, temporary retention TTL, and quota cost. Upon confirmation, client decrypts locally and uploads a **distinct temporary copy** over TLS to `temp_job` storage, receives derived output, re-encrypts into `private_sync`, and `temp_job` bytes are deleted.
2. **Hosted Share Publication (`SY-11`):** Client prompts user that publishing creates a distinct **server-readable copy** in `hosted_pub` (required for malware scanning, view-only streaming, PDF/image safe previews, and recipient browser access without keys). The original `ContentObject` and `private_sync` blob remain encrypted and untouched.

---

## 4. Untrusted Input, Viewer Isolation & SSRF Controls

### 4.1 Isolated Recipient Viewer (`SH-23`, `NFR-19`)
- Hosted viewer runs on a **separate origin** (e.g., `https://viewer.uch.example`, distinct from `https://app.uch.example`).
- Strict `Content-Security-Policy`: `default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data:; media-src 'self' blob:; frame-ancestors ...` (controlled embed policy `OUT-11`).
- HTML/Markdown/SVG previews are sanitized and/or rasterized server-side; user scripts, external tracking pixels, and inline event handlers are stripped.
- Downloads enforce `Content-Disposition: attachment` and `X-Content-Type-Options: nosniff`.
- Short-lived object stream URLs expire in **`<= 60 seconds`** (`Sec. 13.1`) and are bound to `share_id`, `revision_id`, and `access_session_id`.

### 4.2 Parser & Archive Sandboxing (`IN-14`, `TR-17`, `NFR-17`)
- MIME detection inspects **magic bytes / file signatures**, never trusting file extensions alone. Mismatches are flagged (`IN-14`).
- Cloud worker containers run rootless with read-only rootfs, no outbound network (`--network=none`), seccomp/gVisor isolation, and hard memory/CPU/wall-clock caps.
- Archive extraction enforces: max uncompressed bytes, max compression ratio (zip-bomb protection), max directory depth, max file count, rejection of `..` path traversal, and rejection of symlinks/hardlinks escaping sandbox.

### 4.3 SSRF Prevention (`IN-09`, `API-06`, `NFR-18`)
Applies to explicit URL imports and webhook deliveries:
- Allow `http://` and `https://` schemes only.
- Resolve DNS and validate **every resolved IP** (and every HTTP redirect target) against a deny-list covering RFC1918 private ranges, loopback (`127.0.0.0/8`, `::1`), link-local (`169.254.0.0/16`, `fe80::/10`), cloud metadata IPs (`169.254.169.254`), and CGNAT/multicast.
- Enforce connect/read timeouts, max redirect hops, and max response byte cap.

### 4.4 Sensitive Clipboard & No-Keylogging Contract (`IN-03`, `UX-07`, `NFR-13`, `NFR-14`, `NFR-21`)
- Respect OS exclusion markers:
  - Windows: `ExcludeClipboardContentFromMonitorProcessing`, `CanIncludeInClipboardHistory`, `CanUploadClipboardContentToCloud`.
  - macOS: `org.nspasteboard.ConcealedType`, `org.nspasteboard.TransientType`, `org.nspasteboard.AutoGeneratedType`.
  - Android 13+: `ClipDescription.EXTRA_IS_SENSITIVE`.
- Suppress detected secrets (API tokens, private keys, credit card/OTP heuristics) from persistence and sync by default, while disclosing to users that pattern detection is imperfect (`NFR-13`).
- Android IME (`UX-07`) and browser extension (`UX-12`) never persist raw keystrokes, never capture password/secure-input fields, and make zero network requests during ordinary typing (`NFR-14`).
- Structured logs, crash reports, and analytics events (`Sec. 12.2`, `NFR-21`) pass through a scrubbing pipeline rejecting secrets, raw clipboard strings, private filenames, and full private URLs.
