-- Universal Content Hub (UCH) — Local Client SQLite Schema (`uch-core`)
-- Used on macOS/Windows (Tauri), Android, iOS, and Web/OPFS WASM fallback.
-- Supports:
--   - 100% offline capture, library, search, transforms, and collections (NFR-07, NFR-15)
--   - p95 <= 300 ms full-text search across 10k+ items via FTS5 (NFR-02)
--   - Local-to-account migration & delta sync outbox without rewriting content hashes (ACC-08, SY-04)

PRAGMA journal_mode = WAL;
PRAGMA foreign_keys = ON;

CREATE TABLE local_settings (
    key             TEXT PRIMARY KEY,
    value_json      TEXT NOT NULL,
    updated_at      TEXT NOT NULL -- ISO-8601 UTC
);

-- Content-addressed local blob storage (LIB-14, NFR-06)
CREATE TABLE local_blobs (
    id              TEXT PRIMARY KEY,
    cloud_blob_id   TEXT,
    local_path      TEXT, -- Relative path inside app vault; NULL if remote_only or reference_only
    bytes           INTEGER NOT NULL CHECK (bytes >= 0),
    hash_sha256     TEXT NOT NULL,
    storage_state   TEXT NOT NULL CHECK (storage_state IN ('local_only', 'synced', 'remote_only', 'reference_only', 'pending', 'unavailable')),
    pinned_offline  INTEGER NOT NULL DEFAULT 0 CHECK (pinned_offline IN (0, 1)),
    reference_count INTEGER NOT NULL DEFAULT 0 CHECK (reference_count >= 0),
    last_verified_at TEXT,
    created_at      TEXT NOT NULL
);

CREATE INDEX idx_local_blobs_hash ON local_blobs (hash_sha256);

CREATE TABLE local_objects (
    id                          TEXT PRIMARY KEY, -- Local opaque ID; syncable without changing hashes
    cloud_object_id             TEXT UNIQUE,
    logical_type                TEXT NOT NULL,
    title                       TEXT NOT NULL,
    original_version_id         TEXT,
    current_private_version_id  TEXT,
    state                       TEXT NOT NULL CHECK (state IN ('ingesting', 'ready', 'failed', 'quarantined', 'trashed', 'deleted')),
    retention_class             TEXT NOT NULL DEFAULT 'history' CHECK (retention_class IN ('history', 'pinned', 'standard')),
    is_pinned                   INTEGER NOT NULL DEFAULT 0 CHECK (is_pinned IN (0, 1)),
    is_favorite                 INTEGER NOT NULL DEFAULT 0 CHECK (is_favorite IN (0, 1)),
    is_locked_excluded          INTEGER NOT NULL DEFAULT 0 CHECK (is_locked_excluded IN (0, 1)), -- Excluded from search index when locked (LIB-03)
    sync_policy                 TEXT NOT NULL DEFAULT 'local_only' CHECK (sync_policy IN ('local_only', 'sync_enabled', 'excluded')),
    sync_state                  TEXT NOT NULL DEFAULT 'excluded' CHECK (sync_state IN ('queued', 'syncing', 'synced', 'error', 'excluded')),
    local_revision              INTEGER NOT NULL DEFAULT 1,
    cloud_revision              INTEGER,
    trashed_at                  TEXT,
    created_at                  TEXT NOT NULL,
    updated_at                  TEXT NOT NULL
);

CREATE INDEX idx_local_objects_timeline ON local_objects (state, is_pinned DESC, updated_at DESC);

CREATE TABLE local_versions (
    id                  TEXT PRIMARY KEY,
    object_id           TEXT NOT NULL REFERENCES local_objects(id) ON DELETE CASCADE,
    parent_version_ids  TEXT NOT NULL DEFAULT '[]', -- JSON array
    blob_id             TEXT REFERENCES local_blobs(id),
    mime                TEXT NOT NULL,
    bytes               INTEGER NOT NULL CHECK (bytes >= 0),
    content_hash        TEXT NOT NULL,
    metadata_json       TEXT NOT NULL DEFAULT '{}',
    representation_kind TEXT NOT NULL CHECK (representation_kind IN ('original', 'derived', 'extracted', 'snapshot')),
    signature_status    TEXT NOT NULL DEFAULT 'unsigned',
    params_json         TEXT, -- Transformation parameters for lineage (LIB-09, TR-02)
    engine_version      TEXT,
    created_at          TEXT NOT NULL
);

CREATE TABLE local_representations (
    id              TEXT PRIMARY KEY,
    version_id      TEXT NOT NULL REFERENCES local_versions(id) ON DELETE CASCADE,
    rep_type        TEXT NOT NULL,
    blob_id         TEXT REFERENCES local_blobs(id),
    inline_text     TEXT,
    encoding        TEXT NOT NULL DEFAULT 'utf-8',
    fidelity_notes  TEXT,
    created_at      TEXT NOT NULL
);

CREATE TABLE local_capture_events (
    id                  TEXT PRIMARY KEY,
    object_id           TEXT REFERENCES local_objects(id) ON DELETE CASCADE,
    version_id          TEXT REFERENCES local_versions(id) ON DELETE CASCADE,
    source_type         TEXT NOT NULL,
    source_app_or_url   TEXT, -- Explicitly 'unknown' if OS does not provide (IN-15)
    original_filename   TEXT,
    captured_at         TEXT NOT NULL
);

CREATE TABLE local_tags (
    id              TEXT PRIMARY KEY,
    label           TEXT NOT NULL UNIQUE
);

CREATE TABLE local_object_tags (
    tag_id          TEXT NOT NULL REFERENCES local_tags(id) ON DELETE CASCADE,
    object_id       TEXT NOT NULL REFERENCES local_objects(id) ON DELETE CASCADE,
    PRIMARY KEY (tag_id, object_id)
);

CREATE TABLE local_collections (
    id              TEXT PRIMARY KEY,
    cloud_id        TEXT UNIQUE,
    title           TEXT NOT NULL,
    description     TEXT,
    is_template     INTEGER NOT NULL DEFAULT 0,
    draft_revision  INTEGER NOT NULL DEFAULT 1,
    updated_at      TEXT NOT NULL
);

CREATE TABLE local_collection_items (
    id              TEXT PRIMARY KEY,
    collection_id   TEXT NOT NULL REFERENCES local_collections(id) ON DELETE CASCADE,
    item_kind       TEXT NOT NULL,
    object_id       TEXT REFERENCES local_objects(id) ON DELETE SET NULL,
    version_id      TEXT REFERENCES local_versions(id) ON DELETE SET NULL,
    variant_policy  TEXT NOT NULL DEFAULT 'pinned_version',
    sort_order      INTEGER NOT NULL,
    note_sanitized  TEXT,
    external_url    TEXT
);

-- Reusable snippets with placeholders (LIB-18)
CREATE TABLE local_snippets (
    id              TEXT PRIMARY KEY,
    title           TEXT NOT NULL,
    body_template   TEXT NOT NULL,
    placeholders    TEXT NOT NULL DEFAULT '[]', -- JSON array of named placeholders
    updated_at      TEXT NOT NULL
);

CREATE TABLE local_jobs (
    id              TEXT PRIMARY KEY,
    inputs_json     TEXT NOT NULL,
    operation       TEXT NOT NULL,
    params_json     TEXT NOT NULL,
    state           TEXT NOT NULL CHECK (state IN ('created', 'queued', 'running', 'succeeded', 'failed', 'cancelled', 'partial')),
    progress_pct    INTEGER,
    output_ids      TEXT NOT NULL DEFAULT '[]',
    error_code      TEXT,
    created_at      TEXT NOT NULL,
    completed_at    TEXT
);

-- Full-text search index (LIB-03, NFR-02). Only non-locked, non-deleted objects are indexed.
CREATE VIRTUAL TABLE local_search_fts USING fts5(
    object_id UNINDEXED,
    title,
    tags,
    text_body,
    ocr_text,
    source_label,
    tokenize = 'unicode61 remove_diacritics 2'
);

-- Delta sync outbox for offline mutations (SY-04, SY-05)
CREATE TABLE sync_outbox (
    id              TEXT PRIMARY KEY,
    object_id       TEXT NOT NULL,
    operation       TEXT NOT NULL,
    base_revision   INTEGER NOT NULL,
    payload_json    TEXT NOT NULL,
    attempts        INTEGER NOT NULL DEFAULT 0,
    last_error      TEXT,
    created_at      TEXT NOT NULL
);

-- Signed offline entitlement cache (Sec. 13: local paid features work offline)
CREATE TABLE cached_entitlements (
    account_id      TEXT PRIMARY KEY,
    payload_json    TEXT NOT NULL,
    signature       TEXT NOT NULL,
    verified_at     TEXT NOT NULL,
    expires_at      TEXT NOT NULL
);

-- Tested destination compatibility registry (Sec. 5.1, UX-13)
CREATE TABLE destination_registry (
    id              TEXT PRIMARY KEY,
    os_name         TEXT NOT NULL,
    os_version      TEXT NOT NULL,
    app_id          TEXT NOT NULL,
    app_version     TEXT NOT NULL,
    target_mime     TEXT NOT NULL,
    supported_action TEXT NOT NULL CHECK (supported_action IN ('direct_paste', 'rich_commit', 'share_sheet', 'file_picker', 'link_only', 'unsupported')),
    max_bytes       INTEGER,
    last_tested_at  TEXT NOT NULL
);
