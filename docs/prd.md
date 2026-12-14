# Universal Content Hub — End-to-End Product Specification

- **Document type:** Product requirements document (PRD), functional specification and engineering acceptance contract
- **Status:** Proposed product definition; platform feasibility, commercial parameters and security design require validation
- **Date:** 14 December 2026
- **Working name:** Universal Content Hub (UCH); not a brand decision
- **Scope:** Complete product definition. This document deliberately contains no release phases, priority tiers, roadmap or delivery timelines.

---

## 1. Executive definition

UCH is a local-first, cross-platform utility for the complete lifecycle of digital content. It takes content from wherever users encounter it, preserves it in a searchable personal library, transforms it when necessary, distributes it through the most appropriate channel, and gives users control and measurable visibility over content shared through hosted links.

**Product promise:** Copy, upload, download or capture anything supported; find it on any connected device; prepare it for the task at hand; paste, attach, download or share it; measure and manage hosted sharing afterward.

The product is not merely a clipboard manager, file transfer service, cloud drive or collection of converters. Its differentiator is the continuity of the content object across these activities. A user should never have to download a transformed file, locate it, upload it to another utility and download it again just to complete one task.

### 1.1 Product model

- Copy / upload / download / import / capture
- Private content library
- Search / select / organize
- Transform / compress / convert / compose
- Output directly
- Paste / attach / download / device transfer
- Hosted link / QR / collection
- Recipient viewer
- Engagement analytics
- Update / revoke / expire / notify

Every operation can stand alone. A web visitor can compress a file without creating an account. An Android user can retrieve a clip without sharing it online. A professional can share a hosted proposal without installing a desktop agent. No user is required to traverse the entire lifecycle.

### 1.2 Value proposition and boundaries

- **Acquisition:** Individual, searchable web utilities, direct file-to-link, extensions and marketplace listings.
- **Retention:** Everyday capture, retrieval, keyboard/quick-access surfaces, reusable collections and offline history.
- **Distribution:** Recipient-facing links, QR codes and optional product attribution; recipients never need an account for public links.
- **Revenue:** Professional sharing, analytics, hosted storage, cross-device sync, advanced processing, team capabilities and paid local functionality.
- **Cost discipline:** Process locally when supported; store privately by default; upload only when explicitly requested or when an enabled sync policy permits it; account for every metered cloud resource.
- **Trust:** No advertising or sale of private clipboard/content data. No inference that copied credentials or personal information are safe to store. No hidden upload or keystroke logging.

### 1.3 Non-goals

UCH is not a password manager, universal operating-system replacement, full office editor, social network, CRM, payment processor for customer invoices, identity verification service, digital signature authority, DRM bypass service, or substitute for enterprise backup. It does not promise unlimited storage, arbitrary format conversion, guaranteed lossless compression, universal third-party attachment insertion, continuous iOS clipboard monitoring, visibility into recipients' offline activity, or automatic synchronization of arbitrary third-party documents. It must not circumvent operating-system permissions, work-profile policies, copyright controls or app restrictions.

---

## 2. Users, roles and problems

| Persona | Context | Primary job | Why existing workflow fails | Potential paid value |
| :--- | :--- | :--- | :--- | :--- |
| Everyday multitasker | Phone + laptop, messaging and browser | Retrieve and reuse content immediately | History is short, files scattered, repeated conversions | Cross-device convenience and history |
| Freelancer / agency | Creative assets, proposals, clients | Prepare and distribute content without friction | Multiple tools, versions, attachments, follow-ups | Professional links, branding, analytics |
| Sales / recruitment | Documents, decks, links and snippets | Send reusable material and understand engagement | Unclear recipient activity, stale copies | Recipient-specific links, notifications |
| Operations / analyst | Tables, PDFs, reports and web forms | Move and reformat content accurately | Manual copying, incompatible formats, file-size limits | Batch actions, reusable recipes |
| Creator / educator | Images, video, reference content | Publish collections that recipients can access | File-hosting and formatting fragmentation | Media processing and controlled hosting |
| Team administrator | Shared assets, policies and spend | Make reusable content safe and governed | Shadow tools, inconsistent retention, billing | Central controls, audit and workspace billing |
| Recipient | Receives a link or QR | View, verify and obtain the content | Sign-up walls, broken links, poor mobile viewers | Not required to pay to access permitted content |

**Actors:** Anonymous visitor; local-only user; authenticated account owner; workspace owner/admin/editor/viewer; external recipient; support operator; trust-and-safety moderator; service account/API client. Roles are orthogonal to subscription entitlement. An administrator cannot implicitly read another member's private library.

---

## 3. Jobs to be done (JTBD)

| ID | When... | I want to... | So I can... | Outcome / validation |
| :--- | :--- | :--- | :--- | :--- |
| J01 | I copy useful content | Retain it automatically where permitted | Reuse it without searching the source | Retrieve original clip from history |
| J02 | I receive a file or download it | Save it to a consistent library | Find it later regardless of source | Import succeeds without manual re-upload |
| J03 | I switch devices | Access selected content across devices | Continue work without emailing myself | Synced object and metadata available |
| J04 | I am typing in another app | Find and insert prior content directly | Avoid app switching | Paste text or use explicit file fallback |
| J05 | I face a file-size restriction | Reduce size to a target while preserving quality | Complete upload or attachment | Result fits limit or impossibility is explicit |
| J06 | A destination needs another format | Convert content directly | Avoid conversion websites | Valid, openable output |
| J07 | I need multiple items | Select, order and package them | Send one coherent deliverable | Correct collection, ZIP or compatible PDF |
| J08 | I want to share a large item | Generate a link or QR | Let others access it without installation | Recipient can open permitted content |
| J09 | I need confidentiality | Limit access and expiry | Control future access | Revoked/expired link fails server checks |
| J10 | I revise a document | Update the shared copy without changing the link | Avoid resending obsolete links | New revision visible; prior download unaffected |
| J11 | I send something important | See whether it was opened or downloaded | Follow up intelligently | Defined events visible with bot filtering |
| J12 | I need to attach something in a message | Retrieve a file and optimize it for the destination | Send without searching folders or switching utilities | Compatible file exported or handoff available |
| J13 | I repeatedly perform the same transformation | Save and reuse a recipe | Reduce repeated setup | Deterministic batch result |
| J14 | I handle sensitive material | Exclude it from capture/sync/sharing | Retain control over private data | Exclusion policy and private default enforced |
| J15 | I lose connectivity | Continue working locally | Avoid being blocked by cloud dependency | Local actions work; cloud operations queue or fail clearly |
| J16 | I need my data elsewhere | Export content, metadata and history | Avoid lock-in | Readable export with verified manifest |
| J17 | I manage a team | Apply policies without reading private clips | Govern shared workflows | Workspace policy enforced within its boundary |
| J18 | I discover a utility through search | Complete the task before signing up | Obtain immediate value | Anonymous supported operation completes |
| J19 | I receive a shared collection | Preview or download allowed items | Obtain information without friction | Accessible mobile/desktop viewer |
| J20 | I purchase functionality | Pay once or subscribe with transparent limits | Understand exactly what I receive | Entitlement is correct across eligible surfaces |
| J21 | A hosted share is abused | Report it | Prevent harmful use | Report ID, triage and appropriate enforcement |
| J22 | I want to move content between devices quickly | Transfer it directly or through an explicit relay | Avoid email or external hosting | Target device acknowledges receipt |

---

## 4. Product principles and interaction contract

1. **Capture once, use many times.** Original bytes and source representations are preserved when accessible. Transformations create derived versions; they never silently overwrite originals.
2. **Single-item first.** Selecting an item exposes contextual actions, not a giant toolbox. Multi-select adds only compatible actions.
3. **Explicit output.** Copy, download, export, device send and publish link are distinct actions. Publishing is never an automatic consequence of capture or conversion.
4. **No account wall for local utility.** Account required for persistent hosting, authenticated sync, cloud billing, API and workspace services; anonymous short-lived hosted sharing may be permitted under controlled abuse/quota policy.
5. **Private by default.** All new library objects are private. Public link is explicit and described as bearer access, not confidential sharing.
6. **Capability-aware UI.** Unsupported functions are hidden or shown disabled with explanation and valid fallback. Destination limits are editable, sourced or labelled user-entered; not hard-coded as universal truths.
7. **No false success.** Completion means bytes committed, artifact validated or host action actually accepted. Opening a share sheet is not a confirmed send.
8. **Minimal clicks.** Recent item reuse needs at most quick-panel invocation plus selection; common transforms should be one action after selecting a preset; recipient public preview needs no sign-up. These are UX goals, not promises across OS restrictions.
9. **Accessible by default.** Keyboard navigation, screen-reader labels, focus order, high contrast, scalable type, reduced motion and clear status feedback on every surface.
10. **Privacy-preserving intelligence.** OCR, classification and suggestions are optional, preferably local. No mandatory LLM or uploading private content for model training.

---

## 5. Platform and integration contract

Required product surfaces: web utilities and dashboard; hosted recipient pages; Android app plus optional default keyboard and share target; macOS native/background utility; Windows native/background utility; Chrome/Edge extension. iOS/iPadOS companion app and share extension are included as a proposed scope extension, with explicit lower capability. Firefox/Safari extension and Linux native client are not assumed without a separate technical decision; the website remains accessible there.

| Capability | Web | Chrome/Edge extension | Android | macOS / Windows | iOS/iPadOS |
| :--- | :--- | :--- | :--- | :--- | :--- |
| Manual input / file picker | Yes | Yes, within permissions | Yes | Yes | Yes |
| Automatic system clipboard capture | No general background guarantee | Limited to extension capabilities/permissions; no guarantee | Default IME or focused app, where OS permits | OS pasteboard/clipboard APIs with consent and applicable settings | No continuous background capture guarantee |
| Automatic download capture | Own downloads only; user imports others | Browser download events with permission; bytes need authorized access | Own downloads, share target or user-selected files; no unrestricted Downloads monitoring | Opt-in permitted watched folders | Own imports and share extension only |
| Global quick panel | Browser shortcut only | Browser shortcut | Keyboard / app / supported quick entry | System hotkey / tray | App / share extension; optional text keyboard subject to review |
| Rich content insertion | Browser-supported types | Browser-supported types | Only MIME types accepted by receiving app | Clipboard formats or drag/drop accepted by destination | Supported text via keyboard; share sheet for files |
| Local transforms | Browser-supported engines | Browser/companion | Supported native engines | Native engines | Supported native engines |
| Offline library | Session/cache where supported | Limited local storage | Yes | Yes | Yes |
| Hosted links, sync, analytics | Online | Online | Online | Online | Online |
| File provider / picker integration | Browser only | Browser only | DocumentsProvider where supported | Native file export / picker handoff; optional provider validated separately | File Provider feasibility subject to entitlements and review |

### 5.1 Communication apps

WhatsApp, Slack, Teams, Telegram, Gmail, Outlook, Discord and browser editors are target contexts, not guaranteed integrations or partnerships. Use public OS mechanisms: text insertion, accepted rich clipboard MIME, native share sheet, file chooser, drag/drop, hosted URL. Do not scrape private messages or automate unauthorized sending. First-party Slack/Teams integrations, where implemented, require explicit workspace authorization, scoped APIs and admin consent as applicable. They are not necessary for generic share-to-app behavior.

Maintain a tested capability registry per OS version, app version, target MIME and action. Treat unknown compatibility as unknown. Show an alternate action when the destination rejects content. Do not imply that a keyboard can attach arbitrary PDFs or ZIPs to any messenger. Android's default IME requirement creates an adoption tradeoff: offer full basic typing if users enable the keyboard, and preserve the existing keyboard through app/share-sheet alternatives when they do not.

---

## 6. Information architecture and screen inventory

| Surface | Views / controls |
| :--- | :--- |
| Public web | Home, individual utility pages, file-to-link, paste-to-link, upload, download result, pricing, help, status, privacy, terms, report abuse |
| Account | Sign in, device pairing, account recovery, plan/usage, payments, security, privacy, export/delete |
| Library | Recent, all, type filters, favorites, collections, templates/recipes, shared, trash, sync state, search results |
| Item detail | Preview, title, source, device, time, variants, size, actions, tags, permission/retention flags, activity |
| Quick panel | Search, recent clips, pinboard, filters, multi-select, copy/paste/attach/link, compact transform presets |
| Android keyboard | Basic typing, clipboard/library tab, search, recent/pinned, item preview, paste/prepare/share fallback, pause capture, privacy indicator |
| Composer | Collection title, ordered items, text notes, rename, replace, remove, output options, access settings, preview |
| Processing | Input selection, operation, settings, estimated output, comparison, progress, cancellation, result and failure recovery |
| Hosted shares | Create/manage links, revisions, policies, recipient links, analytics, notifications, revoke/expire |
| Recipient viewer | Access gate, title and owner attribution when configured, previews, downloads, copy, playback, report, privacy disclosure |
| Workspace | Shared library, members, invitations, roles, policy, audit, quota, billing, external sharing controls |
| Developer | API keys, scopes, examples, webhook subscriptions, delivery logs, quota |
| Operations | Health metrics, job queues, abuse cases, account support metadata, billing reconciliation, audit logs |

Global navigation uses Library, Tools, Shares, Devices and Settings. Compact surfaces expose task actions, not administrative menus. Empty, permission-denied, offline, quota-exceeded, expired, processing, partial-success and destructive confirmation states are required for every relevant view.

---

## 7. Functional requirements and acceptance criteria

All requirements in this section are part of the product definition, not release phases. *Shall* is normative. Criteria are expressed as observable acceptance checks; the QA suite shall derive positive, negative and permission-boundary cases. Parameters identified as configurable or proposed in section 13 are test configuration values until confirmed.

### 7.1 Onboarding, accounts, permissions

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| ACC-01 | Anonymous local utilities | Given a signed-out visitor with a supported file, when they run a local operation, output is downloadable without sign-in or network upload. No content is sent to telemetry. |
| ACC-02 | Account creation and sign-in | Verified email/passwordless or approved OAuth flow creates one account; repeated callbacks do not duplicate accounts. Expired links fail safely; errors do not reveal whether an email exists. |
| ACC-03 | Device enrollment | Pair a device using authenticated, expiring single-use challenge; owner sees device name, OS and last active timestamp. Replay or mismatched challenge rejected. |
| ACC-04 | Session control | User can sign out current or revoke remote sessions; revoked session cannot refresh or access server APIs; local cache handling disclosed. |
| ACC-05 | Permission education | Each permission is requested in context with purpose, allowed scope and decline path. Denial preserves unrelated actions. No broad filesystem or clipboard access during unrelated onboarding. |
| ACC-06 | Enable/disable capture | Capture starts only after explicit activation on each device; visible indicator and pause control exist. Pause stops collection without removing existing clips. |
| ACC-07 | Account recovery | Verified recovery flow restores account access; if end-to-end encryption recovery key is unavailable, unrecoverable content is clearly disclosed rather than silently reset. |
| ACC-08 | Local-to-account migration | User previews what will sync; local items remain local unless selected/policy-enabled. Importing repeatedly deduplicates without losing tags or versions. |
| ACC-09 | Preference control | User can manage notifications, language, accessibility, capture rules, retention, sync, bandwidth, default sharing policy. Changes are persisted and applied to relevant operations. |
| ACC-10 | Deletion and export | Self-service export and account deletion available; confirm destructive action; revoke shares/tokens and queue data erasure with clearly stated exceptions and backup policy. |
| ACC-11 | Accessibility and localization | Critical flows work with keyboard and screen readers; formatting adapts to locale/time zone; untranslated fields fall back safely; no essential controls depend solely on color. |

### 7.2 Capture and ingestion

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| IN-01 | System clipboard history | Given enabled capture and OS access, copy supported text/image/file reference; a history record appears with type, time and device. Permission errors are surfaced; no synthetic content is invented. |
| IN-02 | Rich representation preservation | Preserve accessible plain text, HTML/RTF, bitmap, URL and file-list representations of one copy event. Selecting plain-text output strips styling without changing original. |
| IN-03 | Sensitive clipboard handling | Respect OS sensitive/exclusion markers and explicit app/domain exclusions; detected secrets suppressed from persistence/sync by default. No captured keypresses. Detection limitations disclosed. |
| IN-04 | Explicit paste/import | Paste button or drop zone imports user-authorized clipboard content; when browser/OS blocks read, show native paste or file picker. |
| IN-05 | Files and folders | Multi-file selection and desktop drag/drop preserve filename, byte length and relative path when supplied. Folder import previews count/size, rejects unsafe paths and does not follow symlink escapes. |
| IN-06 | Downloads | User enables watch on allowed desktop folders or browser downloads. Capture only completed files after stable-write detection; ignore temporary/partial files and self-generated outputs by default. Unsupported automatic mobile capture falls back to share/import. |
| IN-07 | Share target | Receiving OS share intent imports text, URLs or files; display preview and action choices; invalid/expired URI access triggers reselect without crashing. |
| IN-08 | Screenshots and camera | User initiates capture or enables permitted screenshot-folder watcher; camera/scan flow supports preview, crop, rotate and multipage PDF. No stealth screen capture. |
| IN-09 | URL import | Save URL and user-visible metadata; explicit fetch only for permitted public resources. No private-network fetch, paywall bypass, credential forwarding or automatic crawling of copied private URLs. |
| IN-10 | Cloud picker imports | With user-authorized scoped provider access, import chosen file as a snapshot. Provider revocation stops future imports; no promise of continuous third-party sync. |
| IN-11 | File reference materialization | If a copied reference points to accessible bytes, stage them or retain labelled reference per user policy. If inaccessible, display reference-only/unavailable status and request original. Never mark reference as backed up. |
| IN-12 | Deduplication | Byte-identical content within one account is stored once when safe, with separate provenance events. Repeat intentional copies remain visible as history events. No cross-tenant deduplication oracle. |
| IN-13 | Resumable ingestion | Uploads stream in bounded chunks, show progress and resume verified chunks after interruption; partial data not published; cancel releases reservation and temporary data. |
| IN-14 | Validation | Detect actual MIME/signature, not extension alone; quarantine potentially harmful content, enforce size limits and safe archive expansion. Mismatched type is labelled rather than blindly rendered. |
| IN-15 | Provenance | Record capture method, available source app/URL, device, timestamp, original name and hash. Unknown source is explicitly unknown; never claim access to source metadata not provided. |
| IN-16 | Import status | Imported items transition pending→ready or failed/quarantined; failure identifies actionable cause. A retry creates no duplicate committed object. |
| IN-17 | Batch ingestion | Mixed files supported with individual progress, success and failure. Batch summary identifies failed items and allows targeted retry. |
| IN-18 | Capture exclusions | Pause by app, domain, device, incognito/private context where detectable, work-profile policy and manual private mode. Where classification unavailable, choose restrictive capture defaults. |
| IN-19 | Capture loop prevention | Writing a stored clip back to clipboard or exporting to watched folder does not create infinite duplicate captures; origin marker/event correlation and hash window verified. |

### 7.3 Personal library, storage and retrieval

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| LIB-01 | Unified content model | All supported objects appear in one timeline regardless of ingestion method; filters distinguish text, links, documents, images, audio, video, archives and other files. |
| LIB-02 | Item preview | Safe preview for supported MIME types; unsupported types show metadata/download option. Active HTML/scripts/macros never execute in privileged application context. |
| LIB-03 | Full-text search | Search filename, tags, text content and permitted OCR/extracted text; results show match context. Non-indexable/private/locked items are not falsely included. |
| LIB-04 | Filters and sorting | Combine type, device, date range, source, favorite, collection, shared state and local/cloud status; sorting stable; clear filters restores full result set. |
| LIB-05 | Favorites and pins | Pin reusable items, reorder and unpin; pinned objects exempt from auto-history eviction when permitted by quota, not from explicit deletion. |
| LIB-06 | Collections and folders | Create, rename, order, nest within supported depth and add/remove references without duplicating original bytes; prevent circular membership. |
| LIB-07 | Tags and smart collections | User creates tags and rule-based views; rule changes affect view only, not original content or sharing permissions. |
| LIB-08 | Rename and metadata | Rename display name and edit description/tags without changing original hash or breaking existing links. File export uses sanitized chosen name. |
| LIB-09 | Variants and lineage | Show original, derived variants and parent transformation; each has distinct hash/settings. Restoring original creates/selects a new revision rather than rewriting history. |
| LIB-10 | Retention | User configures history count/age and storage limits; evict only eligible local history with preview/explanation. Hosted or pinned objects are handled according to explicit dependency policy. |
| LIB-11 | Trash and restore | Soft-delete an item, show affected collections/shares, restore before configured trash expiry. A private delete must never leave a hosted link active without explicit user choice. |
| LIB-12 | Permanent erasure | Remove content, indexes, thumbnails, caches and references subject to declared backup/legal hold exceptions. If a separate hosted publication exists, user selects whether to revoke/delete it; deletion UI defaults to revoke dependent shares. |
| LIB-13 | Duplicate management | Show exact duplicates and optionally local similar-content suggestions; no automatic deletion of non-identical files. Merge metadata only after user confirmation. |
| LIB-14 | Storage location indicator | Each item displays local, synced, remote-only, reference-only, pending or unavailable state. Selecting remote-only offline shows availability error, not blank content. |
| LIB-15 | Bulk actions | Multi-select supports compatible tag, move, download, process, share or delete with preview. Partial failure does not roll back unrelated successful operations unless atomic batch explicitly selected. |
| LIB-16 | Data portability | Export originals, variants, metadata, collections and event history as a documented ZIP/JSON manifest; checksums verify exported objects; share secrets and credentials excluded. |
| LIB-17 | Index rebuild | Rebuild local search safely after corruption or schema upgrade; source data preserved, UI reports progress and partial availability. |
| LIB-18 | Reusable snippets | Create text/links/templates with named placeholders; preview resolved text and require values; never execute embedded code or secretly insert unresolved fields. |

### 7.4 Quick access, clipboard and keyboard

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| UX-01 | Global desktop panel | User-configurable shortcut opens compact searchable panel while another app is focused; conflicts detected, shortcut can be changed or disabled. |
| UX-02 | Clipboard insertion | Selecting text/rich item writes supported representation to OS clipboard or explicitly inserts where supported. Restore previous focus where permitted; no false claim of successful insertion when only copy occurred. |
| UX-03 | Paste variants | Offer plain text, formatted text, URL, image or file reference only when representations exist and platform permits; default preserves content meaning. |
| UX-04 | Android keyboard setup | Guide user through OS keyboard enable/select flow; no fake permission UI. Keyboard supports core text entry, locale layouts, cursor/backspace/enter and return to normal typing. App works without enabling keyboard. |
| UX-05 | Keyboard library tab | Search, filter, pin and select available items without leaving editor where allowed; text inserts at cursor; supported rich content uses negotiated MIME/URI grants. |
| UX-06 | Unsupported attachment fallback | If target does not accept selected MIME, offer native share, copy link, export or open file picker. No silent conversion/upload or auto-send. |
| UX-07 | Keyboard security | Do not capture keystrokes, password-field input or secure content. Hide previews on lock/secure context where detectable; pause access if vault locked. No network call for ordinary typing. |
| UX-08 | Multi-clip composition | User selects multiple text items, orders and chooses delimiter; preview exact final text; mixed files enter collection/attachment flow rather than invalid paste. |
| UX-09 | Quick transformation | Selected item exposes compatible compression/conversion presets; output preview and original retained. If action needs server upload, explicit confirmation precedes transfer. |
| UX-10 | Clipboard privacy shortcut | Quick toggle pauses all capture for configured duration or until resumed; status visible; capture state restored consistently on restart. |
| UX-11 | File picker handoff | Where OS/provider support exists, private library files accessible through system picker after authentication/authorization; selected item only shared with destination; revoke temporary grants appropriately. |
| UX-12 | Browser extension | Context menu/popup captures selected text, images, current tab link or explicitly permitted file; optional permissions requested on use, no broad page scraping by default. |
| UX-13 | Destination registry | For tested app/version/type pairs, choose supported output. Unknown/rejected result falls back. Registry records last test date and OS, not inferred success. |
| UX-14 | Accessibility on compact surfaces | Keyboard navigation, search focus, screen-reader announcements and adequate touch targets; all icons have text alternatives. |
| UX-15 | In-app integrations | Explicitly authorized Slack/Teams app action can return link or file through allowed APIs; user previews content/channel and confirms. Revoked scopes fail cleanly; no reading unrelated conversations. |

### 7.5 Transformation engine

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| TR-01 | Capability resolver | Given actual MIME, platform, file size and available engine, show valid operations. Unsupported combinations explain why and offer an alternative, never silently rename extension. |
| TR-02 | Non-destructive output | Every transform creates a derived object with parent ID, parameters, engine version, byte count and integrity hash. Original remains byte-identical unless explicitly deleted later. |
| TR-03 | Compression modes | Offer lossless where possible, balanced/high compression and target-size mode. Show output quality tradeoff and actual output size after processing. Never claim arbitrary target can be met. |
| TR-04 | Target size solver | For feasible target, generate valid output at/below byte cap. If not feasible under quality floor, show smallest achieved result and alternatives (split, lower quality, link). No success label above limit. |
| TR-05 | Image optimization | JPEG/PNG/WebP and supported HEIC/AVIF/GIF inputs: resize by pixels/aspect, quality, crop, rotate, compress, convert; preserve alpha or warn when flattening; EXIF policy explicit, GPS removal selectable. |
| TR-06 | PDF compression | Compress eligible embedded resources, preserve page count/order and legibility within selected settings. Detect encrypted/signed PDFs; no transformation without permitted password and explicit signature warning. |
| TR-07 | Video optimization | Supported containers/codecs: resolution, bitrate, frame rate, trim, audio track settings and target size. Output plays with audio/video sync; warn if HDR, subtitles or metadata lost. |
| TR-08 | Audio optimization | Supported MP3/AAC/WAV/FLAC/OGG where engine available: bitrate, channels, sample rate, trim and conversion; output duration within expected trim tolerance. |
| TR-09 | Text formatting | Plain text, rich text, Markdown and HTML sanitization; remove formatting, normalize whitespace, line endings, case, deduplicate lines, find/replace; preview exact diff. |
| TR-10 | Tabular conversion | Parse copied TSV/CSV/HTML tables into CSV/XLSX/JSON where supported; preview delimiter, encoding, row/column counts; preserve leading zeros when configured; neutralize formula injection on untrusted text export by default. |
| TR-11 | Office document conversion | DOCX/PPTX/XLSX to PDF where compatible rendering engine exists; disclose font/layout fidelity, preserve originals, never execute macros. Unsupported/password-protected documents fail with actionable status. |
| TR-12 | PDF editing | Merge, split, reorder, rotate, extract pages, image-to-PDF, PDF-to-image and page selection. Preview page count/order; corrupt input reports error; no unsupported embedding of executable content. |
| TR-13 | OCR and scanning | OCR images and scanned PDFs using selected language; create editable text or searchable PDF derivative; confidence/uncertain text surfaced, layout limitations explicit. Original scan preserved. |
| TR-14 | Extraction | Extract accessible text, images, pages, audio from supported sources; output labels source position where available. No DRM bypass or content recovery claims beyond supported extraction. |
| TR-15 | Redaction | Permanent redaction removes underlying recoverable text/image data in derived output, not visual overlay alone; verify search/extraction and metadata. Warn before sharing original. |
| TR-16 | Metadata cleanup | Show removable metadata categories; user selects strip/retain. Verify resulting file does not expose selected metadata via parser. Do not claim metadata removal for unsupported structures. |
| TR-17 | Archive utilities | ZIP creation, safe extraction and optional archive password where supported. Reject path traversal, symlink escape, decompression bombs, excessive nesting and resource caps. |
| TR-18 | Mixed batch transformations | Apply compatible operation across selected items, skip unsupported with reason, output summary and failed-item retry. Do not convert unrelated types silently. |
| TR-19 | Presets and recipes | Save ordered operations/settings with explicit inputs and output format. Running recipe validates each step and stops dependent steps on error; outputs traceable. |
| TR-20 | Before/after preview | Show available visual/text preview, byte sizes, percent change, page count/duration/dimensions; preview warnings for unavailable fidelity metrics. Results from actual output not assumed estimates. |
| TR-21 | Local execution | Supported local operations run without network and bounded CPU/memory; no private payload telemetry. Cancel terminates job and cleans temporary files. |
| TR-22 | Cloud execution | If local engine unavailable and user authorizes cloud processing, disclose uploaded scope, expected retention, quota/charge and privacy implications before submitting; sandbox and delete temporary bytes on policy. |
| TR-23 | Job lifecycle | Queue, running, succeeded, failed, cancelled, partial states; idempotent retries; progress honest (indeterminate if unknown); resume supported transfers, not unsupported arbitrary codec jobs. |
| TR-24 | Quality validation | Output MIME/signature validates; decoder opens result; expected page/frame/row counts checked where feasible; no corrupted artifact marked complete. |
| TR-25 | Signature handling | Signed PDF or signed document transformation warns that signature may be invalidated; default offer original or link; transformed output not labeled signed/verified unless independently validated. |
| TR-26 | Destination profiles | User chooses destination or enters exact cap/format/dimensions; curated registry shows verification date and overrides. Account-specific limits cannot be assumed; recommendations shown before transformation. |
| TR-27 | Processing cost estimate | For metered jobs, display estimated units and confirmation threshold; atomic reservation prevents over-quota execution, actual usage reconciled, failed attempts handled under published policy. |
| TR-28 | Reproducibility | Same recipe and engine version produce semantically equivalent output; store parameters and warnings. Exact byte equality only promised for deterministic engines. |

### 7.6 Composition and packaging

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| COL-01 | Multi-item collection | Create collection from mixed objects, assign title, description, order and chosen variants; membership references immutable content versions unless explicitly set to follow latest. |
| COL-02 | Notes and separators | Add plain/rich sanitized notes, section labels and reference URLs; recipient preview matches saved ordering; external links clearly distinguished. |
| COL-03 | Version selection | Select original or derivative per item; mark default variant. Changing selected version previews impact; no implicit publication of original when optimized variant selected. |
| COL-04 | Package formats | Export individual files, ZIP, compatible merged PDF or hosted collection. Mixed media unsuitable for PDF is explicitly excluded, linked or bundled per confirmation, never silently dropped. |
| COL-05 | Naming conflicts | Duplicate names resolved deterministically or through user choices; Unicode and illegal path characters sanitized; manifest preserves original names. |
| COL-06 | Templates | Save reusable collection structure, placeholders and default share settings without exposing old client files by default; creating new instance does not mutate template. |
| COL-07 | Draft versus published | Editing draft collection does not change published snapshot. User confirms publish/update; preview and revision summary available. |
| COL-08 | Batch export | ZIP/package manifest lists included items, variants, omissions and total bytes; output validates and downloads/exports successfully or fails explicitly. |

### 7.7 Distribution and device transfer

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| OUT-01 | Copy/paste output | Copy selected representation to native clipboard; confirmation says copied, not sent. Preserve prior history according to capture exclusions. |
| OUT-02 | Local download/export | Save via browser/native picker, use safe filename and exact bytes/hash; partial write removed or marked incomplete. Existing file overwrite requires explicit choice. |
| OUT-03 | Native share | User chooses share/attachment destination; pass only selected authorized bytes/URI. System handoff reported as handed off, not delivered or read. |
| OUT-04 | Drag and drop | Desktop panel/library can drag supported file or text into compatible application; unavailable target shows alternate export/copy. Temporary artifacts cleaned safely after use. |
| OUT-05 | Send to device | Select trusted online/offline device; transfer with encrypted authenticated channel, integrity check and recipient acknowledgement; no device discovered outside granted boundary. |
| OUT-06 | One-time transfer | Optional expiring pairing code or QR for one-time transfer to non-enrolled device; high-entropy secret, rate limits, sender/receiver confirmation and cancellation. Code not reusable after completion/expiry. |
| OUT-07 | Local network transfer | With explicit network permission, discover/pair nearby peer; encrypted transport and identity verification; fallback cloud relay only with consent and quota visibility. |
| OUT-08 | Destination recommendation | Compare output type and actual size against chosen profile; offer compress/convert/split/link. User retains final choice; no hidden publication. |
| OUT-09 | Link creation | User explicitly creates link for chosen item/collection/revision; cloud upload completes and safety checks pass before active link returned. Show access model and expiry first. |
| OUT-10 | QR codes | Generate scannable QR for valid share/transfer URL with configurable visual options; verify decoding; no QR that silently points to private internal path. |
| OUT-11 | Embed | Public or permitted hosted item embed code with controlled frame policy; access gates remain enforced; no unsupported format preview or scripts. |
| OUT-12 | Outbound history | Track completed local output attempts, hosted link IDs and transfer acknowledgement. Distinguish copy, handoff, downloaded locally and remotely confirmed events. |

### 7.8 Hosting, sharing and access control

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| SH-01 | File-to-link and text-to-link | Support one/multiple files, text, images, URL references and sanitized content collections. Public share URL generated only after object committed. |
| SH-02 | Share modes | Modes: anyone with link, password-gated, named verified recipients, workspace-only and disabled. Server checks mode on all preview/download paths; unlisted links labelled not equivalent to private. |
| SH-03 | Recipient access gate | Named recipient proves identity via expiring magic link/OTP/account as configured; forwarded token cannot bypass required verification. Password rate limits and reset/revoke available. |
| SH-04 | Expiry | User selects supported expiry or allowed no-expiry; UTC expiry enforced server-side including CDN token issuance. Link is denied after expiry; short-lived already issued streams handled as documented. |
| SH-05 | Revocation | Revoke link or recipient grant atomically; invalidate cache/tokens within specified bound, deny new access. Previously downloaded copies cannot be recalled. |
| SH-06 | Snapshot vs live | User selects immutable snapshot or updateable hosted share. Snapshot does not change when library item changes; live update requires explicit publishing action and version change. |
| SH-07 | Replace without new URL | Owner uploads/selects revised item, previews changes, publishes atomically; stable URL resolves new revision, previous version remains private unless policy says otherwise. No half-published collection. |
| SH-08 | Version history | Owner sees previous revisions and restores by publishing a new revision; access policy retained unless changed explicitly; analytics segmented by revision. |
| SH-09 | Download permissions | View-only mode omits download controls and restricts authorized download endpoint; disclose that screenshots, browser caching and other copying cannot be fully prevented. |
| SH-10 | Limits | Optional max downloads, views or recipient count; define counted event; enforce atomically against concurrent requests, with retry/resume rules to prevent accidental double-counting. |
| SH-11 | Branding | Configurable title, description, thumbnail, logo, colors and optional product attribution based on entitlement; sanitize all user text and validate accessibility/contrast. |
| SH-12 | Custom domain and slug | Validate ownership with DNS challenge, TLS and collision-safe slug; disallow impersonation/reserved names; deactivated domain no longer routes. Default share link remains available according to policy. |
| SH-13 | Recipient-specific links | Generate distinct token per recipient/campaign label; owner can revoke individually. Link token identifies invitation, not necessarily viewer identity absent verification. |
| SH-14 | Notifications and reminders | Owner opts into open/download/expiry/update digests; recipient updates only if explicitly subscribed or permitted and expected. Unsubscribe and rate limiting enforced. |
| SH-15 | Share inventory | List active/draft/expired/revoked/quarantined links with access, expiry, variants, size, last event and copy link. Filter and bulk revoke with confirmation. |
| SH-16 | Share duplication | Duplicate configuration into new independent link; default no inherited recipient tokens, analytics or credentials. Owner confirms published items. |
| SH-17 | Access-safe URL design | Cryptographically random non-enumerable tokens; secrets not in telemetry, referer or index; private routes noindex and no public previews. Signed file URLs short-lived and scoped. |
| SH-18 | Public content abuse controls | Report abuse on recipient page, uploader rate/quota controls, scanning/quarantine and takedown flow. Public upload limits and unsafe types policy enforced before access. |
| SH-19 | Hosted deletion | Removing hosted content revokes affected links or creates explicit unavailable state; purge derived public previews, CDN and tokens. Private original unaffected unless separately deleted. |
| SH-20 | Anonymous shares | If enabled by policy, verified ownership via claim secret, bounded TTL/size/traffic and abuse checks. No permanent anonymous link or ownership transfer without proof. |
| SH-21 | Publication policy | Workspace restrictions can disable external links, require authentication or enforce expiry. Effective policy shown before publication; API cannot bypass it. |
| SH-22 | Bandwidth and quota controls | Owner sees quota and approaching limit; rate-limit excess and show recipient-safe error, not a silent charge or exposure of account billing details. |
| SH-23 | Secure HTML/text previews | Render as escaped/sanitized content on isolated origin, strict CSP, no arbitrary script execution or external tracking pixels; executable files download only if allowed by policy. |
| SH-24 | External URL handling | External links open with appropriate warning/rel attributes, no credential leakage; optional archived snapshot only when authorized and technically supported, no claim of archiving private pages. |

### 7.9 Recipient experience

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| REC-01 | No-account public viewer | Open valid anyone-with-link share on mobile/desktop browser without installation/sign-up; keyboard accessible, title and content manifest visible. |
| REC-02 | Access gate and states | Protected link displays minimal non-sensitive gate; expired/revoked/quarantined/not-found show clear safe message without leaking private title or owner identity. |
| REC-03 | Previews | Supported PDFs, images, text, audio/video and safe document previews load progressively; unsupported formats provide permitted download or clear explanation. |
| REC-04 | Download | Single-item or all allowed items available; validate file bytes; show progress/resume where possible. View-only policy denies direct download API. |
| REC-05 | Collection navigation | Preserve author-defined sections/order, searchable items when appropriate, responsive layout; recipient can copy allowed text/links. |
| REC-06 | Media playback | Accessible playback controls, captions if provided, no forced autoplay, adaptive delivery when available. Analytics event emitted only by actual instrumented player activity. |
| REC-07 | Revision visibility | Display published update date/version label if configured; refresh obtains authorized latest revision, not stale cached previous variant. |
| REC-08 | Privacy and reporting | Accessible disclosure explaining analytics/access mode and abuse report; consent controls where required; refusal of optional analytics must not block basic permitted viewing. |
| REC-09 | Viewer resilience | Slow network shows placeholders and retry; partial preview failures do not break other collection items. No signed URL exposure in third-party scripts. |
| REC-10 | Viral attribution | Optional unobtrusive product link according to owner plan; never cover content or require recipient registration. |

### 7.10 Post-share analytics and control

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| AN-01 | Share-level overview | Show human-qualified opens, estimated visitors/sessions, file previews, downloads, last activity and selected date range. Metric definitions accessible; zero data differs from unavailable data. |
| AN-02 | Item and revision metrics | Attribute events to share, item and immutable version; sum only comparable event types. Updating link preserves previous analytics and enables revision filter. |
| AN-03 | Link open classification | Distinguish server request, client-confirmed viewer open, known bot/prefetch and unclassified traffic. Exclude known automation from human-qualified default metrics; no perfect bot detection claim. |
| AN-04 | Unique visitor estimate | Use privacy-approved pseudonymous session/visitor identifiers where permitted; label estimates, cross-device/browser limits and consent gaps. No fingerprinting to circumvent refusal. |
| AN-05 | Download tracking | Record authorized download start and completion only when server/client can observe defined condition. Range requests/retries deduplicated per download ID; never claim local save or offline read. |
| AN-06 | Document engagement | Instrument supported hosted viewer page visibility and active time; pause when hidden/inactive; record sampled intervals, not assumed attention. No instrumentation of locally downloaded PDF. |
| AN-07 | Video/audio engagement | Record user-initiated play, progress milestones, completion and active playback time within supported player; deduplicate seeking/replays and distinguish autoplay if allowed. |
| AN-08 | Recipient attribution | Verified recipient activity attributed to authenticated principal; recipient-token-only activity labelled invitation/possible recipient, not confirmed person. Anonymous remains anonymous. |
| AN-09 | Geography/device/referrer | Display coarse country/region and device/browser/referrer class only where permitted/available. VPNs, proxies, suppressed referrers and approximations labelled; no precise location tracking. |
| AN-10 | Activity timeline | Show time, event type, item/revision, permitted recipient label and confidence; owner/internal previews and automation filterable. Sensitive URL parameters removed. |
| AN-11 | Filters and reports | Filter by date/time zone, share, revision, item, recipient and traffic class. CSV export matches applied filters/metric definitions and respects role/retention. |
| AN-12 | Notifications | Configure first qualified open, download, milestone and digest; idempotent notification per event/rule, quiet hours and opt-out. Bot events not trigger human-open alerts by default. |
| AN-13 | Webhooks | Signed event delivery for authorized shares; event ID, retries, replay protection and delivery logs. No raw IP, secrets or private payload bytes in webhooks. |
| AN-14 | Privacy choices | Respect consent/opt-out and applicable lawful basis; separate essential security/access logs from optional engagement analytics. No optional identifiers before required consent. |
| AN-15 | Retention and deletion | Aggregate and raw event retention configurable by policy/plan; delete/anonymize subject data as required; show unavailable historical data rather than zeroing misleadingly. |
| AN-16 | Real-time/eventual status | Show ingestion freshness and latest processed event; dashboards tolerate late/out-of-order events, retries and aggregation delay without duplicates. |
| AN-17 | Sender follow-up | From analytics, owner can copy recipient link or send permitted reminder via opted channel; no automated unsolicited outreach based on anonymous activity. |
| AN-18 | Analytics scope disclosure | Every output flow distinguishes hosted measurable share from direct paste/attachment/local transfer. Direct file output never generates fictional recipient opens or read receipts. |
| AN-19 | Audit vs engagement | Access-denied, password attempts and owner policy changes appear in authorized audit/security views, not counted as successful content engagement. |

### 7.11 Cross-device synchronization and offline behavior

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| SY-01 | Selective sync | Per device, type, collection and item settings; local-only items never uploaded. Explicit selection previews bytes/quota and applies policy precedence. |
| SY-02 | Encrypted private sync | Client-encrypt private synced payloads with reviewed key design, authenticated device membership and secure storage; server cannot decrypt private content if E2EE mode is advertised. Metadata leakage documented. |
| SY-03 | Device list and trust | Display enrolled devices and last sync, remove device and revoke tokens/keys; future server access blocked. Offline cached data on revoked device cannot be guaranteed erased. |
| SY-04 | Sync transport | Chunked resumable transfer with integrity checks, idempotent mutations and cursor-based delta sync; interrupted or duplicate delivery does not corrupt state. |
| SY-05 | Offline actions | Capture, search indexed local content and supported transforms work offline. Cloud publish, sync and remote fetch show unavailable/queued state; no fake share URL. |
| SY-06 | Conflict resolution | Concurrent metadata edits use documented deterministic merge or conflict UI; content variants immutable; deletion tombstone wins against stale updates unless explicit restore. |
| SY-07 | Storage optimization | Remote-only placeholders, pin for offline, cache limits and Wi-Fi/battery settings. Eviction removes cache not remote original; local-only originals never evicted as cache. |
| SY-08 | Encryption recovery | New device requires approved device or recovery mechanism. Losing all keys may mean unrecoverable private data; user acknowledges and can export backup/recovery key safely. |
| SY-09 | Sync state visibility | Item/device status shows queued, syncing, synced, error or excluded; retry and pause. Clock skew doesn't reorder authoritative version incorrectly. |
| SY-10 | Logout and remote lock | User chooses remove local cache or preserve local-only data per policy; protected content inaccessible when logged out/locked; OS secure storage keys removed as appropriate. |
| SY-11 | Separate hosted publication | Publishing a private encrypted item creates an explicit independently authorized hosted copy; user is told this leaves private E2EE boundary if server-readable viewer/scanning is needed. Original sync remains private. |
| SY-12 | Sync policy consistency | Changing policy stops future transfers promptly; show what already uploaded exists and offer remove/revoke. Enabling sync must not retroactively upload excluded credentials. |

### 7.12 Workspace, collaboration and governance

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| WS-01 | Separate private/shared libraries | Content defaults private; explicit move/copy to workspace shows permissions and storage ownership; admin role does not confer private library access. |
| WS-02 | Roles | Owner manages billing/roles/policies, admin manages allowed workspace controls, editor creates/updates shared objects, viewer reads permitted objects. Server enforces every action; least privilege. |
| WS-03 | Invitations | Verified expiring invite, revocable; duplicate acceptance idempotent; external guests scoped to assigned collection/share only. |
| WS-04 | Shared collections | Authorized contributors add/update content with author/version history; conflict handling; changes to published share still require publish permission. |
| WS-05 | Workspace policies | Configure permitted sharing modes, mandatory expiry, allowed devices, retention, storage cap and export restrictions for workspace content; overrides individual settings where stricter. |
| WS-06 | Offboarding | Remove member, revoke workspace access/tokens and reassign owned workspace shares under policy. Private library unaffected. Prior downloaded bytes cannot be guaranteed recalled. |
| WS-07 | Workspace audit | Record invitations, role changes, publishing, access policy, export and deletion with actor/time/object/outcome; tamper-evident storage and restricted export. No raw private clipboard in audit. |
| WS-08 | Shared templates/recipes | Publish reusable assets and processing recipes to workspace, with versioning and author permissions; no unintended source client content. |
| WS-09 | Quotas and billing | Owner sees seat/storage/bandwidth/processing usage, policy and charges. Removing seat handles billing terms transparently. |
| WS-10 | Enterprise authentication | If supported, SSO/OIDC/SAML and enforced MFA for workspace; identity provider revocation and role mapping tested. No claim of enterprise certification merely because SSO exists. |

### 7.13 Monetization and billing

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| PAY-01 | Free use | Free local processing and defined history/basic sharing limits available without checkout. Limits visible before execution; no forced payment for retrieval of existing private originals. |
| PAY-02 | Product catalog | Support local one-time unlock, recurring cloud/pro and team entitlements, optional prepaid processing/storage credits. Pricing, currency, tax, billing cadence and quota explicit. |
| PAY-03 | Checkout | Web uses hosted PCI-compliant provider checkout; eligible mobile digital goods use applicable store billing rules. Never store raw card data; success requires verified provider event. |
| PAY-04 | Entitlements | Central entitlement service maps verified purchase to account/device scope. Retry, duplicate webhook and cross-device restore do not duplicate charges or credits. |
| PAY-05 | Usage metering | Atomic reservations and usage ledger for cloud bytes, egress, processing, seats and retained analytics; charge actual applicable units, not UI estimates. |
| PAY-06 | Quota UI | Show remaining quota, reset/renewal date and action-specific cost before expensive action; alert before limits; no silent paid overage unless explicitly opted in. |
| PAY-07 | Purchase restoration | User restores eligible mobile purchases, links verified receipt to account under policy, sees active entitlement; no transfer of purchase to unrelated account without proof. |
| PAY-08 | Renewal/cancellation | Billing portal or store management exposes renewal, cancel and invoice history; cancellation preserves paid access until applicable end date; show consequences beforehand. |
| PAY-09 | Failed payment | Display grace/read-only policy; avoid duplicate retries across providers; preserve export access; notify owner of impact on hosted links/sync. |
| PAY-10 | Downgrade | Existing data remains exportable; pause new over-quota operations and follow disclosed retention/hosting policy with warning. No immediate destructive deletion merely for downgrade. |
| PAY-11 | Refunds and disputes | Verified refund/chargeback adjusts entitlement and ledger idempotently; support references provider transaction ID; users informed according to applicable policy. |
| PAY-12 | Invoices and taxes | Download compliant receipts/invoices where required, correct tax/currency display and locale; no unsupported claim of tax treatment. |
| PAY-13 | Fraud controls | Rate-limit checkout/credits abuse, detect suspicious volume, require verified transactions; decisions logged and appeal/support available. |

### 7.14 Developer interfaces, automation and integrations

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| API-01 | Authenticated public API | Scoped credentials/OAuth for content import, jobs, collections, shares and analytics; all endpoints enforce ownership, quota and effective policy. |
| API-02 | API key lifecycle | Create scoped named key, display secret once, rotate/revoke, show last used. Revoked key rejected promptly; no secret in logs. |
| API-03 | Idempotency | Mutating calls accept idempotency key scoped to tenant/action; duplicate same request returns same outcome; conflicting request with same key returns conflict. |
| API-04 | Upload protocol | Initiate/resume/finalize multipart upload; signed URLs bound to tenant/object/part with expiry; checksum/size validation before commit. |
| API-05 | Job endpoints | Submit supported operation with validated schema, query/cancel job, retrieve authorized outputs; unsupported format or quota returns typed error. |
| API-06 | Webhook lifecycle | Subscribe to allowed events, verify endpoint, sign payloads with timestamp, bounded retries and dead-letter queue; rotate signing secret. |
| API-07 | Documentation | OpenAPI spec, sample code, error catalog, auth and rate-limit explanation; examples use safe dummy data, never real user tokens. |
| API-08 | Automation recipes | User-triggered or explicitly configured local rule can route new eligible item through recipe; preview, pause and loop prevention. Auto-publishing disabled unless separately authorized with narrow rule and visible policy. |
| API-09 | Integration revocation | Disconnect provider revokes stored tokens and future access; imported snapshots remain governed by local policy; no hidden background reauthorization. |
| API-10 | CLI and deep links | Authenticated CLI supports import, transform, share and status; deep links validate action and require confirmation for publishing/destructive tasks. No secrets on command line by default. |

### 7.15 Product support and operations

| ID | Requirement | Acceptance criteria |
| :--- | :--- | :--- |
| OPS-01 | In-app support | Search help, permission troubleshooting, supported formats, pricing and status; submit support ticket with user-selected diagnostics only. |
| OPS-02 | Privacy-safe diagnostics | User reviews diagnostic bundle; contains versions, error codes and job IDs, no clipboard bytes/tokens/private filenames unless explicitly attached. |
| OPS-03 | Moderator tooling | Report queue includes permitted hosted content/access metadata; role-restricted access and audit; private local/E2EE library not readable by staff. |
| OPS-04 | Takedown workflow | Authorized moderator can quarantine/revoke reported hosted share, notify owner when appropriate, preserve required evidence and support appeal. No arbitrary private-library deletion. |
| OPS-05 | Service health | Monitor upload, job, sync, viewer, billing and event pipeline availability; status page communicates incident scope and resolution without user data. |
| OPS-06 | Admin access | Support actions require reason, scoped role and logged elevation; no unrestricted impersonation or ability to decrypt private data. |
| OPS-07 | Updates | Signed client updates, release notes and compatibility checks; rollback/recovery for failed migrations; no new capture permissions silently enabled. |

---

## 8. Supported content and operation matrix

The format matrix is a normative product target, not a claim that each codec/library is installed or licensed. The capability resolver shall identify support by actual file type, platform, engine availability, resource budget and destination. The engineering team must maintain a versioned machine-readable matrix derived from tests. Unknown or unavailable conversion pairs must never appear as successfully supported.

| Input category | Capture / store | Preview / index | Transform targets and operations | Output |
| :--- | :--- | :--- | :--- | :--- |
| Plain text / Unicode | Exact UTF-8 representation | Search, preview | Normalize, replace, deduplicate, text transforms | Text, TXT, supported document/HTML, link |
| Rich text / HTML / RTF / Markdown | Original representation + plain text where available | Sanitized preview | Strip format, convert supported representations | Text, HTML, Markdown, PDF where supported |
| URLs | Original string + permitted metadata | Domain/title, open | Normalize explicit tracking-parameter removal; optional fetch snapshot | Copy URL, text, link, QR |
| Tables: TSV/CSV/HTML | Preserve raw table and source | Grid, searchable cells within limits | CSV/XLSX/JSON, PDF when supported | Clipboard table, file, collection |
| Images: JPG, PNG, WebP, GIF, HEIC, AVIF, TIFF, SVG | Original bytes | Safe thumbnail, optional OCR | Resize, crop, rotate, compress, conversion, image-to-PDF, metadata cleanup | Image, PDF, ZIP, hosted preview/link |
| PDF | Original bytes, encryption/signature status | Page preview, text extraction | Compress, merge, split, rotate, OCR, PDF-to-image, redact | PDF, images, text, ZIP, link |
| Office: DOCX, XLSX, PPTX, supported legacy formats | Original bytes | Text extraction and safe preview where available | Render to PDF; selected text/table extraction; no macro execution | Original, compatible PDF/text/table, link |
| Audio: MP3, AAC, WAV, FLAC, OGG | Original bytes | Player, duration | Transcode, trim, bitrate/sample rate/channel adjustment | Audio file, ZIP, hosted player/link |
| Video: MP4, MOV, WebM, MKV | Original bytes | Thumbnail/player, duration | Transcode, resize, trim, bitrate, frame rate, extract audio | Compatible MP4/WebM/audio, link |
| Archive: ZIP, supported other archive types | Original bytes | Safe manifest where readable | Create/extract safe archives; compression depends on contents | Archive, extracted files, link |
| Unknown/proprietary binaries | Store only if policy allows | Metadata, no unsafe rendering | None unless supported engine explicitly added | Download/transfer, policy-gated hosting |

### 8.1 Format-specific rules

- SVG preview must sanitize scripts, external references and active content or render isolated raster output. Do not execute user HTML or document macros.
- Preserve original animation when user chooses an animation-preserving target; otherwise explicitly warn about flattening. Image conversions with alpha-to-JPEG need a selected background.
- Video/audio processing must account for codec/container compatibility, rotation, aspect ratio, timestamps, optional tracks, subtitles and HDR. Do not promise equal quality from lossy transcoding.
- Encrypted source documents require user-authorized access; passwords never enter logs or persistent job metadata. A password entered for processing does not grant sharing authorization.
- File-size target is in actual bytes. UI labels decimal MB vs binary MiB; server limits compare integer bytes.
- Already-compressed formats may not shrink further. Explain tradeoff instead of performing destructive re-encoding invisibly.
- Preserve Unicode, locale-specific numbers, formula intent and text encodings when converting tables. Use explicit user mapping when ambiguous.
- File handling policy separates *can store*, *can safely preview*, *can transform*, *can publish*, and *can insert into target app*. These capabilities must not be conflated.

---

## 9. End-to-end user journeys and scenario acceptance tests

### 9.1 Highest-complexity journey: cross-device client deliverable

*This is a designed test fixture, not an observed customer or promised compression benchmark.*

**Fixture:** A proposal PDF (14 MB), 12 photos (48 MB), an Excel pricing range, reference URL, video (84 MB), previously copied company details and signed agreement PDF (6 MB). The user needs to share with one email recipient under a user-entered 10 MB attachment cap and another WhatsApp recipient. They later update pricing and inspect engagement.

| Step | User action | System behavior | Acceptance / alternate path |
| :--- | :--- | :--- | :--- |
| 1 | Download proposal on Mac | Opt-in watched folder captures stable completed file | Original hash matches; if monitoring disabled, manual import available |
| 2 | Save photos from WhatsApp on Android | Explicit Android share target/file picker imports selected images | All selected items imported; no unauthorized reading of chat storage |
| 3 | Copy pricing table on Windows | Clipboard agent captures supported representations | Table preview preserves rows and cells; unsupported representation marked unavailable |
| 4 | Copy URL and retrieve company details | Save URL and search private history | No automatic external fetch of private URL; excluded data not returned |
| 5 | Import video and signed agreement on phone | Stage files from granted sources | Original bytes retained; signed agreement flagged for signature risk |
| 6 | Open library on Android or desktop | Selectively synced items appear with device/state | E2EE private payloads remain private; offline remote-only items show limitation |
| 7 | Multi-select deliverable contents | Composer creates private draft | Seven content groups visible, ordered, with chosen variants |
| 8 | Set 10 MB email profile | Recommend compression or link strategy | Use actual output size and attachment overhead if applicable; cannot claim feasibility before output |
| 9 | Compress photos/proposal; convert table | Local engine runs where available; server fallback only with explicit consent | Valid derivatives and measured sizes; original signature preserved by keeping signed original if needed |
| 10 | Include video | Recommend hosted link or separate approved output if cap unattainable | Never silently remove video or destroy quality to fit |
| 11 | Prepare email output | User selects attachment bundle and/or hosted link | Total attachment bytes <= specified cap if system labels it fits; email handoff not delivery claim |
| 12 | Share to WhatsApp | Use compatible insertion or native share sheet; user confirms destination | If app cannot accept mixed files, share approved link or individual files; no auto-send |
| 13 | Publish protected collection | Choose access, recipient-specific links, expiry, download policy | Share active only after bytes committed, scanned where applicable and authorization enforced |
| 14 | Recipient opens from mobile | Render accessible viewer, access gate and analytics disclosure | No sign-up for public mode; protected content never displayed pre-auth |
| 15 | Recipient views proposal/downloads price | Instrument defined hosted events | Bots/prefetch and owner views filtered by default; downloaded offline reading not tracked |
| 16 | Copy revised pricing table next day | Capture new object/version and prepare replacement | Existing share unchanged until owner explicitly publishes |
| 17 | Publish new pricing revision | Stable URL points atomically to new revision | All viewers resolve authorized latest; old offline downloads remain unchanged |
| 18 | Review engagement and follow up | Dashboard segmented by revision and recipient confidence | Verified identities distinguished from token-labelled sessions; user initiates follow-up |
| 19 | Revoke recipient access | Revoke grant/tokens and block future requests | Cached authorized streams expire within defined bound; downloaded copies cannot be recalled |
| 20 | Export/delete private project | Export originals, variants and metadata; confirm hosted dependency | Download checksums verify; dependent shares revoked by default if deleting; no silent data loss |

### 9.2 Additional end-to-end tests

| ID | Journey | Required outcome |
| :--- | :--- | :--- |
| E2E-01 | Anonymous visitor searches for PDF compressor, drops PDF, chooses target, downloads | No account required for supported local operation; no payload upload; actual byte size verified; original unchanged |
| E2E-02 | Android user retains Gboard, receives photo, shares to UCH, compresses and returns via share sheet | Product works without changing default keyboard; no promise of background capture; native handoff status |
| E2E-03 | Android user enables UCH default keyboard, copies text, retrieves later inside Slack | Text inserted when allowed; keyboard works for normal typing; secure fields/excluded content not retained |
| E2E-04 | User selects PDF through keyboard in app accepting only text | Do not invoke incompatible commit; explicit attach/share/link alternatives, no surprise publication |
| E2E-05 | Mac user copies rich text and chooses plain paste | Original formatting retained as separate representation; pasted output plain; no recursive capture |
| E2E-06 | Windows copy file reference becomes inaccessible before import | Reference-only or failed state with reselect; never claim original bytes stored |
| E2E-07 | Browser user denies downloads/clipboard permissions | Manual upload/paste and local tools remain available; no repeated permission harassment |
| E2E-08 | Offline phone edits collection while desktop edits same metadata | Deterministic merge or conflict resolution; immutable content revisions preserved; no data loss |
| E2E-09 | Lost device revoked while offline | Future server access blocked; remaining offline copies cannot be guaranteed wiped; owner notified of boundary |
| E2E-10 | User pastes marked sensitive password and later enables sync | Excluded clip never appears in persistent history or sync queue; no password logged |
| E2E-11 | A 2 MB cap is impossible without violating quality floor | Explain failed cap, actual best output and alternative split/share; no misleading success |
| E2E-12 | Archive contains traversal path or decompression bomb | Reject/quarantine, no file outside sandbox, no resource exhaustion, clean temporary data |
| E2E-13 | Upload interrupted mid-chunk, retried twice | Resume verified parts; exactly one object and one storage usage commitment |
| E2E-14 | Recipient forwards password/named-recipient link | Password link accessible only with password; named link requires verification, cannot imply known viewer merely from token |
| E2E-15 | Link scanned by messaging preview bot before recipient opens | Server request may logged; bot excluded from default human-open metric and first-open alert |
| E2E-16 | Recipient downloads PDF and reads offline for 30 min | Download event only; no invented reading-time event |
| E2E-17 | Recipient declines optional analytics consent | Permitted content accessible; optional identifiers not set; dashboard indicates coverage limitations |
| E2E-18 | Two recipients concurrently request final permitted download | Atomic limit semantics allow only defined remaining authorization; retries follow documented rules |
| E2E-19 | Owner replaces published content while recipient viewing | Atomic revision transition; old authorized stream expires as specified; no mixed partial revision |
| E2E-20 | Subscription renewal webhook arrives twice out of order | Exactly one ledger update; entitlement from authoritative transaction state |
| E2E-21 | User downgrades with storage over quota | New expensive operations blocked; clear export, retention and share-impact notices; no immediate destructive loss |
| E2E-22 | Workspace member attempts accessing private object or another tenant ID | Denied consistently at API, search, preview, export, job and analytics endpoints |
| E2E-23 | Malicious hosted HTML attempts script execution and credential theft | Isolated sanitized preview, no privileged cookies or script access, abuse reporting available |
| E2E-24 | User exports then deletes account | Manifest verifies; sessions revoked; shares disabled; deletion state and backup exceptions documented |
| E2E-25 | User restores local app after crash during processing | Original intact, partial derivatives cleaned or recoverable, job state honest, retry available |
| E2E-26 | User pairs a nearby non-enrolled device | Single-use expiring transfer, receiver consent, exact hash, no public hosting unless explicitly chosen |
| E2E-27 | User sends to a connected device on metered mobile network | Bandwidth policy applied, queued or explicit override, integrity verified on receipt |
| E2E-28 | User attempts cloud conversion of private E2EE item | Explicit disclosure and authorization, separate temporary cloud copy, no implicit access to private sync vault |

---

## 10. Domain model and storage architecture

### 10.1 Canonical entities

Every entity has an opaque ID; tenant/account/workspace boundary enforced at persistence and API layers. All timestamps UTC, sizes integer bytes, money integer minor units + ISO currency. Immutable records are append-only except policy-driven erasure. Identifiers must not encode personal data.

| Entity | Key fields / responsibilities |
| :--- | :--- |
| Account | `id`, verified identities, `locale`, `status`, `settings`, `created_at`, `deletion_state` |
| Device | `id`, `account_id`, `platform`, `app_version`, `public_key`, `trust_state`, `last_seen`, `sync_cursor` |
| Session | `id`, `principal_id`, `device_id`, token_hash/reference, `expiry`, `revoked_at` |
| Workspace / Membership | `id`, `owner`, `policy_version`, `member_id`, `role`, `status`, `invitation_id` |
| ContentObject | `id`, `owner_scope`, `logical_type`, `title`, `original_version_id`, `current_private_version_id`, `state`, `created_at`, `retention_class` |
| ContentVersion | `id`, `object_id`, `parent_version_ids`, `blob_id`, `mime`, `bytes`, `content_hash`, dimensions/pages/duration if known, `representation_kind`, signature/encryption status, `created_by`, `created_at` |
| Blob | `id`, `owner_scope`, `storage_class`, `object_key`, `bytes`, `hash`, `encryption_mode`, `integrity_state`, `reference_count`; local blobs may exist only on device |
| Representation | `id`, `version_id`, `type`, `blob_id` or structured data, `encoding`, `fidelity_notes` |
| CaptureEvent | `id`, `object_id`/`version_id`, `device_id`, `source_type`, permitted source metadata, `captured_at`, exclusion outcome without sensitive payload |
| Tag / ObjectTag | `id`, `scope`, `label`, `object_id` |
| Collection / CollectionItem | `id`, `owner`, `title`, `draft_revision`, `item_id`, object/version reference, `order`, `note`, `variant_policy` |
| CollectionRevision | `id`, `collection_id`, immutable ordered manifest, `revision_number`, `created_by`, `created_at` |
| ProcessingRecipe | `id`, `owner`, `version`, `steps`, `input_schema`, `output_policy` |
| ProcessingJob | `id`, `principal`, `inputs`, `operation`, `params`, `engine_version`, `state`, `progress`, `reservation_id`, `output_ids`, warning/error code, timestamps |
| Share | `id`, `owner`, `token_hash`, `share_type`, `status`, `published_revision_id`, `policy_version`, `expiry`, `branding`, `domain`, `quota_reference` |
| ShareRevision | `id`, `share_id`, immutable manifest of published blobs/variants, `revision_number`, `published_at`, `actor` |
| SharePolicy | `id`, `mode`, `download_allowed`, `expiry`, count limits, verification requirements, workspace policy ref |
| RecipientGrant | `id`, `share_id`, `scoped_token_hash`, recipient label/verified identity ref, `status`, `expiry`, `consent_preferences` |
| AccessSession | `id`, `share_id`, `grant_id`, principal if verified, `scope`, `expiry`, `revoked_at` |
| EngagementEvent | `id`, `event_type`, `share_id`, `revision_id`, `item_id`, access/session pseudonym if permitted, `recipient_confidence`, `event_at`, `received_at`, `traffic_class`, `consent_class`, `schema_version` |
| AnalyticsAggregate | `scope`, `time_bucket`, `metric_version`, `dimensions`, counts/durations, coverage/freshness |
| NotificationRule / Delivery | `id`, `owner`, `scope`, `event_condition`, `channel`, `quiet_hours`, `status`, `event_id`, `delivery_state` |
| SyncMutation | `id`, `scope`, `device_id`, `object_id`, `operation`, `base_revision`, `sequence`, `tombstone`, `acknowledgement` |
| Transfer | `id`, `sender`, recipient/device grant, `manifest`, `channel`, `state`, `bytes`, `expiry`, `integrity_result` |
| Subscription / Entitlement | `id`, account/workspace, `provider`, `external_transaction_ref`, `plan`, `state`, effective dates, feature grants |
| UsageLedger / Reservation | `id`, `scope`, `meter`, `units`, `idempotency_ref`, `state`, `applicable_price_version`, `timestamp` |
| APIKey / WebhookSubscription | `id`, `principal`, secret_hash/reference, `scopes`, `endpoint`, `state`, rotation metadata |
| AbuseReport / ModerationCase | `id`, `share_id`, `category`, `report_metadata`, `state`, `moderator_action`, `reason`, `evidence_retention` |
| AuditEvent / DeletionRequest | `id`, `actor`, `scope`, `action`, `object_reference`, `outcome`, `timestamp`, request/state, legal/backup exception metadata |

### 10.2 Logical constraints

- `ContentObject` owns one or more immutable `ContentVersions`; a version may have multiple representations and parent versions (merge/compose).
- Physical blob identity and logical content identity differ. Byte deduplication must not merge unrelated ownership, retention or permissions. Private E2EE ciphertext may prevent server-side deduplication; do not weaken encryption to obtain global deduplication.
- Collections hold ordered references, not duplicate bytes. Publication resolves exact immutable versions into a separate hosted manifest, eliminating race conditions and accidental latest-version exposure.
- Shares are independent of content objects and have their own access policy, lifecycle and analytics. A direct paste is not a share record unless explicitly published.
- Reference counts are derived/validated before garbage collection. No object deleted while a live authorized reference requires it, except explicit revocation/deletion policy; transactional updates and periodic reconciliation required.
- Local-only identifiers may later be associated with cloud IDs without altering original content hashes. No global server metadata record required for local-only actions.
- Sync metadata and private search indexes should be client-side or encrypted where feasible. Cloud service must not imply full encrypted search while using plaintext private content.

### 10.3 State machines

- **Content:** `ingesting -> ready | failed | quarantined`; `ready -> trashed -> restored (ready) | deletion_pending -> deleted`
- **ProcessingJob:** `created -> reserved -> queued -> running`; `running -> succeeded | failed | cancelled | partial`; `terminal -> retry` (new attempt, same logical job/idempotency relationship)
- **Share:** `draft -> publishing -> active | publish_failed`; `active -> updating -> active (new revision) | active (old revision on failure)`; `active -> expired | revoked | quarantined -> deleted`; `expired/revoked -> active` only via explicit allowed reactivation and fresh policy checks
- **Transfer:** `created -> awaiting_acceptance -> transferring -> verifying -> received`; `any nonterminal -> cancelled | expired | failed`
- **Subscription:** `pending -> active -> grace | cancelled_pending_end | expired | refunded`; provider reconciliation resolves authoritative status; no payment state inferred from UI redirect.

---

## 11. System design and service boundaries

This is a reference architecture; implementation languages, database vendors, cloud provider and codebase structure are deliberately not prescribed. Security properties and interfaces are contractual; implementation choices require engineering review.

```
Client surfaces
  - Web/PWA + extension
  - macOS / Windows agents
  - Android / iOS clients
  - Android keyboard + native share / picker
  - Local capture, storage, index, transforms
        |
        | Explicit sync / publish / cloud job
        v
Authenticated API gateway
  ├── Identity, devices, policy, entitlements
  ├── Sync and content metadata
  ├── Processing jobs / sandbox workers
  ├── Publication and share service
  ├── Billing / usage ledger
  ├── Private encrypted blob store
  ├── Isolated temporary job storage
  ├── Separate hosted publication store
  ├── Access-gated viewer / CDN
  ├── Analytics event ingress
  │     └── Event processing, bot classification, aggregation
  │     └── Dashboard / notifications / webhooks
  ├── Abuse scanning and moderation
  └── Audit / observability
```

### 11.1 Local client components

- **Native capture adapter:** OS clipboard watcher where allowed, file-picker/share receivers, download watcher, browser extension bridge. Capability probe on startup and permission change.
- **Local database:** encrypted or OS-protected metadata, object index, version graph, settings, sync queue, retention jobs. Migrations transactional and recoverable.
- **Blob store:** content-addressed within trusted scope, atomic writes, integrity checks, reference tracking, temporary work area with quota.
- **Search:** incremental index with Unicode normalization, filename/text/OCR/tag fields and configurable exclusion. Locked or deleted items removed from index.
- **Transformation runner:** bounded native/WASM engines selected by capability resolver; per-job isolation, resource budgets, cancellation and output validation.
- **Quick panel/keyboard:** low-latency read-only query into local service with authorized commands. Keyboard process has minimal permissions and no typing telemetry.
- **Sync/transfer agent:** encrypted queue, network/battery preferences, backoff, integrity verification, conflict resolver and UI state.

### 11.2 Cloud components

- **Identity/policy:** account verification, device trust, session revocation, workspace roles, policy evaluation and rate limiting.
- **Content metadata/sync:** cursor deltas, optimistic concurrency, tombstones, private encrypted blob references, device key distribution.
- **Upload coordinator:** signed multipart URLs, reservation, finalization checksum, quarantine states, orphan cleanup.
- **Cloud processing:** job scheduler, isolated workers, engine versioning, temporary inputs/outputs, cancellation and retry; no worker broad access to private vault.
- **Hosted publication:** separate store, immutable revisions, access grants, short-lived CDN authorization, safe previews, custom domains and revocation.
- **Analytics:** event ingestion, idempotency, traffic classification, consent validation, rollups, retention and export. Raw events not exposed to ordinary recipients.
- **Notifications/webhooks:** rule evaluation, deduplication, delivery retries, opt-out, signing, logs.
- **Billing:** provider adapters, authoritative webhook verification, entitlement evaluator, quota reservation/usage reconciliation, invoice references.
- **Operations:** telemetry, audit, moderation, abuse controls, incident response, backup/restore and customer support access boundaries.

### 11.3 Encryption boundary (critical decision)

| Data path | Required privacy behavior |
| :--- | :--- |
| Local-only | Never transmitted except explicit user action; OS-protected keys and local encrypted vault as appropriate |
| Private device sync | Proposed end-to-end encryption for payloads and sensitive metadata, with independently reviewed key enrollment/recovery; server stores ciphertext |
| Cloud transform | User explicitly authorizes a distinct temporary readable copy if server must process content; strict retention and worker isolation |
| Hosted public/protected share | Explicit publication of distinct copy; server-readable where necessary for scanning, streaming and preview; encrypted transport/at rest, access control. Do not claim end-to-end encryption for server-readable hosted files |
| Analytics | Minimum necessary event metadata; no original file or clipboard content in event stream |

End-to-end encrypted public links with client-side decryption, server malware scanning and unrestricted previews have conflicting requirements. This spec chooses separate private-sync and hosted-publication domains rather than claiming incompatible guarantees. A future security design review must settle encryption primitives, key rotation, recovery, metadata leakage and workspace key sharing before production claims.

### 11.4 API contract sketch

All routes versioned (`/v1`), HTTPS, explicit authorization, JSON schemas, consistent typed errors, correlation IDs and pagination. Public viewer endpoints use scoped access sessions, not owner API tokens. This is a semantic interface contract; exact path naming can be adjusted without changing behavior.

| Area | Representative operations |
| :--- | :--- |
| Account/devices | `POST /auth/session`; `GET /devices`; `POST /devices/pair`; `DELETE /devices/{id}`; `GET /account/export`; `POST /account/deletion` |
| Content | `POST /uploads`; `PUT` signed part; `POST /uploads/{id}/finalize`; `GET /content`; `GET /content/{id}`; `PATCH /content/{id}`; `DELETE /content/{id}`; `GET /content/{id}/versions` |
| Collections | `POST /collections`; `PATCH /collections/{id}`; `POST /collections/{id}/revisions`; `GET /collections/{id}/manifest` |
| Jobs | `GET /capabilities`; `POST /jobs`; `GET /jobs/{id}`; `POST /jobs/{id}/cancel`; `GET /jobs/{id}/outputs` |
| Sync | `GET /sync/delta?cursor=...`; `POST /sync/mutations`; `POST /sync/ack` |
| Transfers | `POST /transfers`; `POST /transfers/{id}/accept`; `POST /transfers/{id}/cancel`; `GET /transfers/{id}` |
| Shares | `POST /shares`; `POST /shares/{id}/publish`; `PATCH /shares/{id}/policy`; `POST /shares/{id}/revoke`; `POST /shares/{id}/grants`; `DELETE /shares/{id}/grants/{grantId}` |
| Recipient viewer | `GET /s/{token}`; `POST /s/{token}/authorize`; `GET /viewer/manifest`; `POST /viewer/download-authorizations`; `GET` scoped object stream |
| Analytics | `POST /events`; `GET /shares/{id}/analytics`; `GET /shares/{id}/activity`; `POST /analytics/exports` |
| Billing | `GET /plans`; `GET /entitlements`; `GET /usage`; `POST /checkout`; `POST /billing/webhooks/{provider}`; `GET /billing/portal` |
| Workspace/admin | `GET /workspaces`; `POST /workspaces/{id}/invites`; `PATCH /workspaces/{id}/policy`; `GET /workspaces/{id}/audit` |
| Developer/support | `POST /api-keys`; `DELETE /api-keys/{id}`; `POST /webhooks`; `GET /webhooks/{id}/deliveries`; `POST /abuse/reports` |

Example processing request (illustrative schema):

```json
{
  "inputs": [{"version_id": "ver_example"}],
  "operation": "compress_pdf",
  "parameters": {"target_bytes": 1048576, "quality_floor": "balanced"},
  "execution": "local_or_confirmed_cloud",
  "idempotency_key": "unique-request-key"
}
```

Error envelope: `code`, safe `message`, `retryable`, `request_id`, optional field errors and permitted remediation. Standard codes include `UNSUPPORTED_FORMAT`, `PERMISSION_DENIED`, `SOURCE_UNAVAILABLE`, `OFFLINE`, `QUOTA_EXCEEDED`, `TARGET_SIZE_UNREACHABLE`, `SIGNATURE_RISK`, `QUARANTINED`, `CONFLICT`, `EXPIRED`, `REVOKED`, `AUTH_REQUIRED`, `RATE_LIMITED`, `INTEGRITY_ERROR`, `PROCESSING_FAILED`. Public errors must not reveal private object existence. For concurrent mutation use revision/ETag preconditions; return conflict, not silent last-write loss.

---

## 12. Analytics definitions, instrumentation and success metrics

### 12.1 Post-share metric dictionary

| Metric | Definition | Exclusions / limitations |
| :--- | :--- | :--- |
| Raw requests | Server requests to viewer route | Includes bots, link previews, retries, scanners; not a readership metric |
| Qualified opens | Valid authorized viewer session with client-side confirmation, after known automated traffic filtering where instrumentation permitted | May undercount browsers blocking scripts/consent; remaining bots possible; separate unclassified count |
| Estimated visitors | Distinct permitted pseudonymous IDs in chosen reporting period | Not unique humans; cross-device/browser fragmentation, consent gaps |
| Preview events | Authorized item opened in supported viewer | Thumbnail requests and preload not automatically previews |
| Download starts | Authorized user-initiated download transaction accepted | Range/retry deduplication by transaction ID; not saved-to-disk proof |
| Observable download completions | Successful full-byte delivery where reliable server/client evidence exists | No proof recipient opened or retained file; unknown completion separately classified |
| Active reading time | Sum of sampled visible/active viewer intervals, capped per heartbeat/session | Estimates interaction time, not actual reading or comprehension; offline PDF excluded |
| Pages viewed | Distinct pages meeting defined visibility threshold in instrumented viewer | Render/preload alone not counted |
| Media play / completion | Player event + progress milestones; completion by defined duration threshold | Seeking, autoplay, replay differentiated; not attention proof |
| Last activity | Most recent included event timestamp for selected filters | Late events may change result; display freshness |
| Recipient attribution | Verified authenticated grant holder or invitation-token class | Token-only activity cannot prove identity; anonymous remains anonymous |
| Geography | Coarse location derived from permitted network metadata | VPN/proxy/unknown caveat; no exact address |

### 12.2 Event taxonomy

Product telemetry is distinct from owner-visible engagement analytics. Neither pipeline stores raw clipboard values, filenames, full private URLs, document text, file bytes, passwords, access tokens, API keys or exact location. Use random IDs, category/size buckets and sanitized error codes. Essential operational and security logs use separately governed access/retention. For local-only mode, no telemetry beyond explicitly consented diagnostics where permitted.

| Domain | Events |
| :--- | :--- |
| Acquisition | `utility_viewed`, `utility_started`, `utility_completed`, `install_started`, `install_completed`, `signup_completed` |
| Capture | `capture_enabled`, `capture_paused`, `import_started`, `import_completed`, `import_failed` (type/size bucket only) |
| Retrieval | `search_executed` (no query text), `item_retrieved`, `item_pasted`, `pin_created`, `collection_created` |
| Processing | `job_started`, `job_completed`, `job_failed`, `job_cancelled`, `target_met`, `target_unmet` (operation, engine, size/duration buckets) |
| Transfer | `transfer_started`, `transfer_verified`, `transfer_failed`, `share_handoff_initiated` |
| Hosting | `share_publish_started`, `share_published`, `share_updated`, `share_revoked`, `share_expired` |
| Recipient | `viewer_request`, `viewer_open_confirmed`, `item_previewed`, `download_started`, `download_completed_observable`, `page_visible`, `media_play`, `media_progress`, `media_complete` |
| Sync | `device_paired`, `sync_queued`, `sync_completed`, `sync_failed`, `conflict_resolved` |
| Revenue | `paywall_viewed`, `checkout_started`, `purchase_verified`, `subscription_renewed`, `downgrade`, `cancellation`, `refund`, `quota_reached` |
| Safety | `abuse_report_received`, `moderation_action`, `access_denied`, `security_event` (restricted logs) |

### 12.3 Product success measures

**North star:** Weekly users who successfully reuse or distribute at least one previously captured content object (not merely copy count, raw link views or registrations). For account-linked measurement use consented events; local-only usage remains unobserved unless opted in. Report measurable cohort and coverage explicitly.

| Dimension | Metric / formula | Reason |
| :--- | :--- | :--- |
| Activation | Users completing first successful task / eligible new visitors or installs (separate cohorts) | Measures value, not sign-up |
| Habit | Weekly active retrieving users; median successful retrievals per active measured user | Distinguishes genuine clipboard utility from one-off conversion |
| Retention | D7/D30 return task completion by acquisition cohort, for observable users | Tests recurring behavior |
| Workflow value | Median task time and manual app-switch count vs benchmark workflow in user tests | Directly measures consolidation value |
| Cross-device | Paired accounts with verified cross-device retrieval / paired accounts | Measures ecosystem utility |
| Sharing | Published shares with at least one qualified recipient open / published shares | Measures recipient reach |
| Virality | Attributed new active users / eligible exposed recipient sessions | Measures recipient distribution, privacy constraints respected |
| Processing quality | Valid successful outputs / attempted supported jobs; target met / eligible target jobs | Guardrail for compression/conversion |
| Reliability | Successful capture/retrieval/transfer among supported attempts | Prevents hidden data loss |
| Revenue | Free-to-paid by cohort; net recurring revenue; gross retention; refund rate; contribution margin by plan | Validates monetization |
| Trust | Privacy complaints, unauthorized access incidents, false capture reports, deletion completion, abuse response | Non-negotiable guardrail |

No baseline, forecast, conversion assumption or numeric business success target is claimed as established. Establish baseline via privacy-safe measurement and task tests. Product instrumentation must not compromise the core privacy proposition to improve attribution.

---

## 13. Commercial model and configurable product limits

These are proposed commercial structures, not approved prices or a roadmap. Avoid unlimited cloud promises. One-time local licenses must not silently include indefinite hosting, storage or server processing.

| Capability | Free | Local paid license | Cloud/Professional subscription | Team subscription |
| :--- | :--- | :--- | :--- | :--- |
| Local capture/history | Configurable basic limits | Expanded local history and automation | Expanded | Expanded under policy |
| Local conversion/compression | Basic supported tools | Advanced and batch tools | Advanced | Advanced |
| Search, pins, collections | Basic | Expanded | Expanded | Private + shared |
| Cross-device sync | Limited or excluded per policy | Not included unless separately purchased | Metered encrypted sync | Workspace and personal boundaries |
| Hosted links / QR | Bounded size, lifetime, traffic | Free-tier hosted entitlements only | Larger quotas, custom access/branding | Governed sharing and workspace quotas |
| Analytics | Basic qualified opens/downloads | Free-tier hosted analytics | Detailed engagement, retention, notifications | Team analytics/audit |
| Cloud processing | Small allowance or paid credits | Separate credits | Allowance + explicit top-up | Pooled allowance |
| Custom domains/API/webhooks | Restricted | Restricted | Plan-defined | Plan-defined and policy-controlled |
| Governance | Individual settings | Individual settings | Individual settings | Roles, policies, audit, billing |

Pricing candidates from prior discussion ($19.99 local one-time and $2.99/month sync) are unvalidated hypotheses, not required pricing. Model actual storage, egress, conversion compute, fraud, refunds, support, payment/store fees and taxes before publishing any price. Support one-time top-ups and subscriptions with clear entitlements and no double payment. Local feature unlocks should remain available offline with signed cached entitlement and reasonable verification rules; no always-online requirement for basic local operations.

### 13.1 Configuration register (values require owner/engineering approval)

| Configuration | Proposed starting test value / rule | Why it is configurable |
| :--- | :--- | :--- |
| Anonymous local jobs | Per-engine device resource limits | Browser/device memory and CPU vary |
| Anonymous hosted link | Disabled unless abuse/ownership model approved; if enabled use bounded TTL, bytes, traffic | Abuse and storage exposure |
| File size per import/job/share | Per surface/operation and plan; test small, boundary and oversized inputs | Codec/browser/OS/resource variation |
| Local history retention | User-configurable by age/count/bytes; suggested default 30 days, pins exempt within quota | Privacy and disk space |
| Trash retention | Suggested 30 days, user can permanently delete sooner | Recovery vs privacy |
| Private sync retention | Account policy, deletion and backup exceptions disclosed | User control and infrastructure |
| Hosted expiry | User-selected; no-expiry only where plan and policy permit | Privacy and cost |
| Signed access token TTL | Proposed <= 60 seconds for new object authorization; streaming/resume exceptions documented | Revocation vs playback/download continuity |
| Raw analytics retention | Proposed 30 days subject to law, plan, consent and need | Data minimization |
| Aggregate retention | Plan/policy-defined; no indefinite personal analytics by default | Cost and privacy |
| Workspace quota, free quota, credits | Set after unit economics validation; enforced server-side | Sustainability |
| Target quality floor | Per codec/operation, user override with preview | Avoid destructive compression |
| Max archive expansion/depth | Hard per-job sandbox budget; test adversarial fixtures | Security |
| Recovery / key revocation | Reviewed protocol and UI disclosure | E2EE and offline-device limitations |

### 13.2 Unit economics contract

For each plan and operation calculate: net recognized revenue (after refunds, taxes where excluded and payment/store fees) minus attributable storage GB-month, egress GB, processing compute, scanning/preview/OCR, notification delivery, support, fraud and infrastructure allocation. Track gross contribution per hosted share, synced account and processing job. Reserve quota before accepting costly work; reclaim uncommitted reservations; avoid charging users for failed system jobs unless a disclosed, legally appropriate policy applies. Public shares must have traffic-abuse limits to prevent a viral link generating unbounded cost.

---

## 14. Non-functional requirements, security and trust

Numbers below are proposed engineering acceptance targets, not measured current performance or delivery timelines. Benchmark environment, payload and network conditions must be documented. Where OS constraints prevent guarantees, measure eligible attempts separately and disclose limitation.

| ID | Requirement | Acceptance / test target |
| :--- | :--- | :--- |
| NFR-01 | Quick panel responsiveness | p95 open <= 250 ms on warm supported desktop client; benchmark with 10k indexed clips on declared reference hardware. |
| NFR-02 | Search responsiveness | p95 local metadata/text query <= 300 ms for 10k indexed items; long OCR/indexing does not block typing. |
| NFR-03 | Capture latency | p95 eligible small-text capture <= 1 s from observed OS event; large file capture reports staging/progress. |
| NFR-04 | Viewer responsiveness | p75 LCP <= 2.5 s for representative small public viewer on defined mobile network; large media loaded progressively. |
| NFR-05 | Cloud reliability | Proposed 99.9% monthly availability objective for core authenticated and recipient APIs; measure separately for upload, publish, viewer and sync. |
| NFR-06 | Data integrity | Every committed blob verified against expected checksum; corrupted output never active/published; fault tests cover disk full and interrupted writes. |
| NFR-07 | Offline resilience | Supported local operations complete with airplane mode; no mandatory cloud call to access local-only history. |
| NFR-08 | Resource bounds | Background agent respects battery/memory/CPU budgets; no continuous expensive OCR on battery by default; job memory limits and cancellation verified per surface. |
| NFR-09 | Accessibility | Web/recipient interfaces target WCAG 2.2 AA; test critical flows with screen reader, zoom, keyboard and reduced motion; native accessibility APIs for clients. |
| NFR-10 | Transport security | TLS for all network paths; no sensitive tokens/content over plaintext; certificate validation enabled; signed client distribution. |
| NFR-11 | Tenant isolation | Automated authorization tests for every resource route, cross-account object ID, cache, search, analytics, jobs, CDN and exports; deny by default. |
| NFR-12 | Storage and key security | Encryption at rest, OS secure key stores, scoped service keys, rotation and key-recovery protocol; no custom cryptography without review. |
| NFR-13 | Sensitive capture | Test password manager exclusion markers, secure input, pause mode, denylist, work profile restrictions, secret patterns and false positives. Disclose that secret detection is imperfect. |
| NFR-14 | No keylogging | Keyboard/extension does not persist raw typed keystrokes or collect unrelated message contents; code review and network inspection verify. |
| NFR-15 | No silent uploads | Network inspection proves local-only capture/processing does not send file payload or private clipboard data. Sync/publish/cloud-job authorization explicitly scoped. |
| NFR-16 | Publication safety | Malware scanning/quarantine for server-readable hosted inputs, file signature validation, safe preview, archive limits, isolation and report workflow. E2EE private content cannot be server-scanned in plaintext. |
| NFR-17 | Parser isolation | Malicious PDF, SVG, Office, image and media fixtures cannot execute code or access privileged filesystem/network; sandbox least privilege and dependency patching. |
| NFR-18 | SSRF prevention | URL import/webhook fetch restrict schemes, validate resolved addresses and redirect chain, block private/loopback/link-local/metadata endpoints, enforce DNS and byte/time budgets. |
| NFR-19 | Web security | CSP, CSRF controls for cookie-auth actions, XSS prevention, safe content-disposition, isolated viewer origin, rate limiting, secure cookie settings, no token leakage through logs/referrers. |
| NFR-20 | Access revocation | New authorizations denied immediately after authoritative revoke; already issued tokens expire within configured bound; CDN purge and streaming behavior tested and documented. |
| NFR-21 | Logging hygiene | Automated checks reject secrets, raw content and full private URLs in logs/crash reports/events; restricted operational access audited. |
| NFR-22 | Privacy controls | Data map, consent where required, retention/deletion, export/access requests and privacy notice tested; analytics refusal never bypassed with fingerprinting. |
| NFR-23 | Backup/recovery | Proposed cloud metadata RPO <= 24 h and RTO <= 8 h for declared disaster class; encrypted backups, restore drill, integrity verification and documented exclusions. Local-only data not assumed backed up. |
| NFR-24 | Secure development | Threat modeling, dependency/license inventory, SBOM, vulnerability scanning, secret scanning, code signing, security review and penetration testing for public sharing/auth/keyboard. |
| NFR-25 | Observability | Correlation IDs, health metrics, structured safe errors, queue lag and alerting; operator can diagnose issue without reading private content. |
| NFR-26 | Scalability | Stateless APIs where feasible, horizontal processing workers, per-tenant quotas, backpressure and load tests at declared workload; no unbounded queues. |
| NFR-27 | Data deletion | Erasure jobs idempotent, cover derived objects/indexes/caches; documented bounded backup expiry and legal hold. No falsely immediate hard-delete claim if backups remain. |
| NFR-28 | Compatibility | Maintain tested OS/browser/app version matrix; graceful unsupported state after permission or API change; no unsupported universal compatibility claim. |
| NFR-29 | Internationalization | Unicode filenames/text, RTL-ready layout, locale/timezone/currency formatting, translatable UI and safe fallback; no locale-based data loss. |
| NFR-30 | Payment correctness | Verified provider signatures, replay defense, atomic ledger, reconciliation and audited refund/entitlement changes. |
| NFR-31 | Incident readiness | Document containment, token revocation, credential rotation, customer notification and applicable breach reporting obligations; test recovery exercises. |
| NFR-32 | Data ownership and portability | User can export their available originals/metadata regardless of paid status within disclosed limits; no hostage data design. |

### 14.1 Threat model

| Threat | Required controls | Residual limitation |
| :--- | :--- | :--- |
| Clipboard captures credential, OTP or medical/private data | Opt-in capture; sensitive markers; exclusion rules; local-only default; pause; no keylogging; short retention; secret heuristics | No classifier can identify all sensitive data; user control remains essential |
| Stolen device/account takeover | OS key store, vault lock, device trust, MFA where supported, session revoke, recovery protocol | Offline cached bytes may remain on compromised device |
| Cross-tenant data exposure | Owner-scoped storage/query/authorization, scoped CDN tokens, tests and audit | Implementation flaws still require independent testing |
| Public link leaked or forwarded | Explicit bearer-link disclosure, verification modes, expiry/revoke and recipient grant | Downloaded copies and screenshots cannot be recalled |
| Malicious file / codec exploit | Quarantine, sandbox, memory limits, parser hardening and patching | Scanning cannot guarantee all malware detected |
| Tracking misuse | Minimal/coarse analytics, disclosure, consent policy, verified attribution only, abuse reporting | Some tracking limited by browser settings and jurisdiction |
| Sync corruption or stale deletion resurrection | Checksums, immutable versions, idempotency, tombstones, backup and conflict policy | Local-only data loss possible without user backup |
| Billing/traffic abuse | Rate limits, quota reservations, verified payment webhooks, safe share limits | Fraud and abusive public links require operational response |
| Worker reads private data | Separate encryption/publication/processing domains, scoped credentials, temporary copies | Explicit cloud processing/hosting may involve server-readable content |
| Extension/keyboard supply-chain compromise | Minimal permissions, signed distribution, SBOM, dependency review, reproducible/reviewed updates | Marketplace and OS trust assumptions apply |

### 14.2 Privacy, legal and platform compliance

- Maintain data inventory, purpose, lawful basis, retention, processor/subprocessor list, data residency and cross-border transfer assessment for supported markets. GDPR/UK GDPR, applicable Indian privacy requirements, applicable US state privacy laws and other local laws require legal review; this document does not certify compliance.
- Publish privacy notice, terms of use, acceptable use, copyright/reporting process, tracking disclosure, retention/deletion and support contact. Where applicable obtain consent before non-essential analytics storage/access and honor withdrawal; do not treat a public link as blanket consent.
- No user-content model training or sale of private data. Optional external processing requires affirmative informed authorization, vendor disclosures and contract review.
- Hosted UGC needs moderation/reporting, prohibited content policy, takedown/appeal and appropriate legal process. Staff access restricted to necessary hosted content; never open encrypted private libraries by default.
- App stores: review keyboard/network access, data safety/privacy labels, permission declarations, user-generated content moderation, digital goods payment policies and platform entitlements. Mobile checkout must comply with applicable regional/store rules, which may differ.
- Accessibility, codec/patent and OSS licenses, font/rendering licenses and redistribution obligations must be reviewed before shipping engines. No DRM circumvention or unauthorized protected content fetch.

---

## 15. Quality assurance and engineering acceptance contract

### 15.1 Required test coverage

| Test layer | Coverage |
| :--- | :--- |
| Unit | Format detection, normalization, deduplication, limits, secret exclusions, policy evaluator, state transitions, quota math, event classification |
| Contract | API schema, signed upload/download scopes, version preconditions, webhook signatures, error codes, client capability registry |
| Integration | Local capture→blob→index; upload→scan→publish; processing→variant; sync→conflict; viewer→events→dashboard; payment→ledger→entitlement |
| End-to-end | All E2E scenarios in section 9 plus every supported acquisition/processing/output path |
| Device/app compatibility | Real Android keyboard/IME + share targets; macOS/Windows clipboard, hotkeys and folder permissions; Chrome/Edge; iOS companion; Slack/WhatsApp/Gmail/Teams target compatibility as tested |
| Security | Tenant IDOR, token replay, leaked links, SSRF, malicious files, MIME spoofing, archive traversal, XSS, consent bypass, secrets/logs, compromised device, billing replay |
| Reliability | Network loss, disk full, process kill, server timeout, revoked permissions, restart, interrupted upload, clock skew, concurrent revisions and duplicate messages |
| Data fidelity | Gold fixtures for text/table/PDF/image/audio/video; original checksum, target sizes, page counts, pixel dimensions, codec compatibility, Unicode and signed document handling |
| Performance | Declared reference hardware, dataset and network; p50/p95/p99 where applicable; idle CPU/battery/memory, queue throughput, egress and job resource use |
| Accessibility | Automated checks plus manual screen-reader, keyboard, touch, zoom, contrast and error-state review |
| Privacy | Network capture proving local-only behavior; opt-out, exclusion, sensitive content, retention, export/delete and backup lifecycle tests |
| Commercial | Anonymous free task, checkout, verified purchase, restore, cancellation, downgrade, quota, duplicate billing events and plan policy enforcement |

### 15.2 Acceptance evidence per requirement

Every requirement ID in section 7 and NFR ID in section 14 maps to one or more test IDs, test fixtures, supported surfaces, expected outcomes and evidence. Use a traceability table in the engineering repository with `requirement_id`, `test_id`, `platform`, `app_version`, `fixture`, `expected`, `actual`, `result`, `evidence`, `known_limitation`. A skipped test requires explicit rationale and a capability restriction; it cannot be treated as passing. No phase/timeline or priority assignment is implied by these IDs.

### 15.3 Universal definition of done

A feature is complete only when its positive flow, denied permission, unsupported platform/type, offline/network failure, quota failure (where applicable), cancellation, retry/idempotency, security boundary, accessibility, localization and telemetry hygiene have been tested. Documentation and capability claims match verified behavior. No mock data, illustrative compression result, synthetic recipient event or simulated checkout may appear as live success in production.

---

## 16. Explicit decisions, dependencies and unresolved questions

The following decisions were made to turn the conversation into a coherent product contract. They are proposals, not prior user approvals. The document does not hide them behind a roadmap or release phase.

| Decision / dependency | Proposed position | What must be validated |
| :--- | :--- | :--- |
| Core architecture | Single content object and immutable derivatives; separate hosted publication | Cross-platform implementation and storage cost |
| Platforms | Android, macOS, Windows, web and Chrome/Edge; iOS companion included as proposed scope extension | OS versions, marketplace approval, iOS keyboard/file-provider limitations |
| Android default keyboard | Optional full basic keyboard plus independent share/import fallback | Actual permission behavior, rich content interoperability and adoption cost |
| Desktop capture | Explicit opt-in clipboard agent and allowed folders | macOS pasteboard permission behavior, Windows clipboard formats and source exclusions |
| Private sync | E2EE payloads with reviewed keys/recovery | Protocol design, metadata leakage, conflict resolution, device revocation |
| Hosted analytics | Measurable only through instrumented hosted surfaces | Bot filtering, consent, retention, metric coverage and legal basis |
| Sharing policy | Private-by-default; explicit public/password/verified modes | Access cache/revocation behavior, abuse and data safety |
| Processing | Local-first, explicit cloud fallback | Codec availability/licenses, supported conversions, mobile battery/memory, output fidelity |
| Team / API / CLI | Included to support professional use and extensibility | Commercial demand, policy needs, API abuse and governance cost |
| Billing | Free, local paid, metered professional and team entitlements | Willingness to pay, provider/store rules, contribution margin |
| Geography | Global product, English-first UI with internationalization support | Legal markets, currencies, payment availability, hosting/data residency |
| Integrations | OS-native distribution as default; scoped Slack/Teams/other integrations only where feasible | Real app-by-app acceptance, platform API scopes and review |
| Naming and visual identity | Working name only | Brand, domain, trademark, design system |
| Vendor/stack | Not selected; reference architecture is vendor-neutral | Engineering evaluation and operating-cost model |
| Commercial limits and performance targets | Configurable proposals in sections 13–14 | Benchmarking, legal review and owner approval |

**Research limitations:** This specification is based on the product concept developed in this conversation, with official technical documentation checked for important platform boundaries. It is not a competitor audit, market sizing study, legal opinion, penetration test, validated pricing model or proof of app-by-app compatibility. No applications were installed or interoperability tests executed. Exact codecs, device versions, storage/traffic limits, entitlements, encryption implementation and regulatory obligations must be confirmed before claiming support. There is no evidence yet that combining these services produces paid conversion or sustainable retention; those are business hypotheses.

---

## 17. Technical references

Official or authoritative sources checked 14 December 2026. These support the platform constraints, not the proposed product features or business forecasts.

- Android Open Source Project — Android 10 clipboard access change: https://source.android.com/docs/whatsnew/android-10-release
- Android Developers — Copy and paste: https://developer.android.com/develop/ui/views/touch-and-input/copy-paste
- Android Developers — Receive rich content: https://developer.android.com/develop/ui/views/receive-rich-content
- Android Developers — Image keyboard support / Commit Content API: https://developer.android.com/develop/ui/views/touch-and-input/image-keyboard
- Android Developers — Secure clipboard handling: https://developer.android.com/privacy-and-security/risks/secure-clipboard-handling
- Android Developers — Storage Access Framework: https://developer.android.com/training/data-storage/shared/documents-files
- Android Developers — Android 11 storage restrictions: https://developer.android.com/about/versions/11/privacy/storage
- Apple Developer — AppKit NSPasteboard: https://developer.apple.com/documentation/appkit/nspasteboard/
- Apple Developer — Custom keyboard open access: https://developer.apple.com/documentation/uikit/configuring-open-access-for-a-custom-keyboard
- Apple Developer — UIPasteControl: https://developer.apple.com/documentation/uikit/uipastecontrol
- Apple Developer — App Store Review Guidelines: https://developer.apple.com/app-store/review/guidelines/
- Microsoft Learn — Using the clipboard: https://learn.microsoft.com/en-us/windows/win32/dataxchg/using-the-clipboard
- Microsoft Learn — Clipboard formats, including history/cloud exclusion formats: https://learn.microsoft.com/en-us/windows/win32/dataxchg/clipboard-formats
- Chrome for Developers — Extension API reference: https://developer.chrome.com/docs/extensions/reference/api
- Chrome for Developers — Permissions: https://developer.chrome.com/docs/extensions/reference/permissions-list
- MDN — Clipboard API and browser security restrictions: https://developer.mozilla.org/en-US/docs/Web/API/Clipboard_API
- W3C — Clipboard API and events: https://www.w3.org/TR/clipboard-apis/
- Android Developers — Google Play billing: https://developer.android.com/google/play/billing
- ICO — Storage/access technologies exceptions and analytics guidance: https://ico.org.uk/for-organisations/direct-marketing-and-privacy-and-electronic-communications/guidance-on-the-use-of-storage-and-access-technologies/what-are-the-exceptions/

*End of specification. All capabilities in the document describe the intended complete product, subject to explicit platform boundaries and unresolved decisions. No delivery phases, timeline or release prioritization are included.*
