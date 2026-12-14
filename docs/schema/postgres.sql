-- Universal Content Hub (UCH) — Canonical PostgreSQL Schema
-- Aligned with PRD Section 10 (Domain Model & Storage Architecture) and Section 11.3 (Domain Isolation)
-- Invariants:
--   1. All IDs are opaque (no PII encoded).
--   2. All timestamps are UTC (TIMESTAMPTZ), sizes are integer bytes (BIGINT), money is integer minor units + ISO-4217 currency.
--   3. Tenant/account/workspace isolation is enforced via explicit scope_id and composite foreign keys where applicable.
--   4. ContentVersion, CollectionRevision, ShareRevision, and AuditEvent records are append-only/immutable.

BEGIN;

-- ============================================================================
-- 1. TENANCY, ACCOUNTS, DEVICES & SESSIONS
-- ============================================================================

-- Tenant scopes unify personal accounts and workspaces for strict ownership isolation.
CREATE TABLE tenant_scopes (
    id              TEXT PRIMARY KEY, -- e.g. 'scp_<ulid>'
    scope_type      TEXT NOT NULL CHECK (scope_type IN ('account', 'workspace')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE accounts (
    id              TEXT PRIMARY KEY, -- e.g. 'acc_<ulid>'
    scope_id        TEXT NOT NULL UNIQUE REFERENCES tenant_scopes(id),
    locale          TEXT NOT NULL DEFAULT 'en-US',
    timezone        TEXT NOT NULL DEFAULT 'UTC',
    status          TEXT NOT NULL CHECK (status IN ('active', 'suspended', 'deletion_pending', 'deleted')),
    settings_json   JSONB NOT NULL DEFAULT '{}'::jsonb,
    deletion_state  TEXT NOT NULL DEFAULT 'none' CHECK (deletion_state IN ('none', 'requested', 'in_progress', 'completed')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE account_identities (
    id              TEXT PRIMARY KEY,
    account_id      TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    provider        TEXT NOT NULL CHECK (provider IN ('email_magic', 'google', 'apple', 'github', 'oidc', 'saml')),
    provider_sub    TEXT NOT NULL,
    email_hash      TEXT, -- HMAC/salted lookup hash; raw email stored encrypted or in minimal auth table
    verified_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (provider, provider_sub)
);

CREATE TABLE devices (
    id              TEXT PRIMARY KEY, -- e.g. 'dev_<ulid>'
    account_id      TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    device_name     TEXT NOT NULL,
    platform        TEXT NOT NULL CHECK (platform IN ('web', 'extension', 'macos', 'windows', 'android', 'ios')),
    app_version     TEXT NOT NULL,
    public_key      TEXT, -- Ed25519/X25519 device identity public key for E2EE & transfers
    trust_state     TEXT NOT NULL CHECK (trust_state IN ('pending', 'trusted', 'revoked')),
    last_seen_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    sync_cursor     BIGINT NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at      TIMESTAMPTZ
);

CREATE TABLE device_pairing_challenges (
    id              TEXT PRIMARY KEY,
    account_id      TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    challenge_hash  TEXT NOT NULL UNIQUE,
    expires_at      TIMESTAMPTZ NOT NULL,
    consumed_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE sessions (
    id              TEXT PRIMARY KEY,
    principal_id    TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    device_id       TEXT REFERENCES devices(id) ON DELETE SET NULL,
    token_hash      TEXT NOT NULL UNIQUE,
    expires_at      TIMESTAMPTZ NOT NULL,
    revoked_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- ============================================================================
-- 2. WORKSPACES, MEMBERSHIPS & GOVERNANCE (WS-01..WS-10)
-- ============================================================================

CREATE TABLE workspaces (
    id              TEXT PRIMARY KEY, -- e.g. 'wks_<ulid>'
    scope_id        TEXT NOT NULL UNIQUE REFERENCES tenant_scopes(id),
    owner_account_id TEXT NOT NULL REFERENCES accounts(id),
    name            TEXT NOT NULL,
    policy_version  INTEGER NOT NULL DEFAULT 1,
    policy_json     JSONB NOT NULL DEFAULT '{}'::jsonb, -- allowed share modes, mandatory expiry, retention, export rules
    sso_config_json JSONB,
    status          TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'suspended', 'deleted')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE workspace_memberships (
    id              TEXT PRIMARY KEY,
    workspace_id    TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    account_id      TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    role            TEXT NOT NULL CHECK (role IN ('owner', 'admin', 'editor', 'viewer')),
    status          TEXT NOT NULL CHECK (status IN ('active', 'suspended', 'removed')),
    invitation_id   TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (workspace_id, account_id)
);

CREATE TABLE workspace_invitations (
    id              TEXT PRIMARY KEY,
    workspace_id    TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    invited_by      TEXT NOT NULL REFERENCES accounts(id),
    role            TEXT NOT NULL CHECK (role IN ('admin', 'editor', 'viewer')),
    token_hash      TEXT NOT NULL UNIQUE,
    status          TEXT NOT NULL CHECK (status IN ('pending', 'accepted', 'revoked', 'expired')),
    expires_at      TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- ============================================================================
-- 3. BLOBS, CONTENT OBJECTS & IMMUTABLE VERSIONS (Sec. 10.1 - 10.3)
-- ============================================================================

-- Separate storage classes enforce Section 11.3 encryption & publication boundaries.
-- Deduplication is strictly scoped to (owner_scope_id, storage_class, encryption_mode, hash) to prevent cross-tenant oracles (IN-12).
CREATE TABLE blobs (
    id              TEXT PRIMARY KEY, -- e.g. 'blb_<ulid>'
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    storage_class   TEXT NOT NULL CHECK (storage_class IN ('private_sync', 'hosted_pub', 'temp_job')),
    object_key      TEXT NOT NULL UNIQUE,
    bytes           BIGINT NOT NULL CHECK (bytes >= 0),
    hash_sha256     TEXT NOT NULL,
    encryption_mode TEXT NOT NULL CHECK (encryption_mode IN ('e2ee_client', 'server_at_rest', 'none_ephemeral')),
    integrity_state TEXT NOT NULL CHECK (integrity_state IN ('pending', 'verified', 'corrupted', 'quarantined', 'deleted')),
    reference_count INTEGER NOT NULL DEFAULT 0 CHECK (reference_count >= 0),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_blobs_dedup ON blobs (owner_scope_id, storage_class, encryption_mode, hash_sha256)
    WHERE integrity_state = 'verified';

CREATE TABLE content_objects (
    id                          TEXT PRIMARY KEY, -- e.g. 'cnt_<ulid>'
    owner_scope_id              TEXT NOT NULL REFERENCES tenant_scopes(id),
    logical_type                TEXT NOT NULL CHECK (logical_type IN ('text', 'rich_text', 'url', 'table', 'image', 'pdf', 'office', 'audio', 'video', 'archive', 'binary')),
    title_enc                   BYTEA, -- Client-encrypted in private_sync mode; plaintext title only where non-E2EE
    original_version_id         TEXT,  -- FK added after content_versions created
    current_private_version_id  TEXT,
    state                       TEXT NOT NULL CHECK (state IN ('ingesting', 'ready', 'failed', 'quarantined', 'trashed', 'deletion_pending', 'deleted')),
    retention_class             TEXT NOT NULL DEFAULT 'standard' CHECK (retention_class IN ('history', 'pinned', 'standard', 'workspace_governed')),
    revision                    BIGINT NOT NULL DEFAULT 1, -- Optimistic concurrency / ETag precondition
    trashed_at                  TIMESTAMPTZ,
    created_at                  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_content_objects_scope_state ON content_objects (owner_scope_id, state, updated_at DESC);

-- Immutable content versions (TR-02, Sec. 10.2)
CREATE TABLE content_versions (
    id                  TEXT PRIMARY KEY, -- e.g. 'ver_<ulid>'
    object_id           TEXT NOT NULL REFERENCES content_objects(id) ON DELETE CASCADE,
    owner_scope_id      TEXT NOT NULL REFERENCES tenant_scopes(id),
    parent_version_ids  TEXT[] NOT NULL DEFAULT '{}',
    blob_id             TEXT REFERENCES blobs(id),
    mime                TEXT NOT NULL,
    bytes               BIGINT NOT NULL CHECK (bytes >= 0),
    content_hash        TEXT NOT NULL,
    metadata_json       JSONB NOT NULL DEFAULT '{}'::jsonb, -- dimensions, pages, duration_ms
    representation_kind TEXT NOT NULL CHECK (representation_kind IN ('original', 'derived', 'extracted', 'snapshot')),
    signature_status    TEXT NOT NULL DEFAULT 'unsigned' CHECK (signature_status IN ('unsigned', 'signed_detected', 'signature_invalidated')),
    encryption_status   TEXT NOT NULL CHECK (encryption_status IN ('e2ee_client', 'server_at_rest')),
    created_by          TEXT NOT NULL REFERENCES accounts(id),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

ALTER TABLE content_objects
    ADD CONSTRAINT fk_content_original_ver FOREIGN KEY (original_version_id) REFERENCES content_versions(id) DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT fk_content_current_ver  FOREIGN KEY (current_private_version_id) REFERENCES content_versions(id) DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE representations (
    id              TEXT PRIMARY KEY,
    version_id      TEXT NOT NULL REFERENCES content_versions(id) ON DELETE CASCADE,
    rep_type        TEXT NOT NULL CHECK (rep_type IN ('plain_text', 'html', 'rtf', 'markdown', 'bitmap', 'url', 'file_list', 'table_json')),
    blob_id         TEXT REFERENCES blobs(id),
    inline_payload_enc BYTEA,
    encoding        TEXT NOT NULL DEFAULT 'utf-8',
    fidelity_notes  TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE capture_events (
    id                  TEXT PRIMARY KEY,
    object_id           TEXT REFERENCES content_objects(id) ON DELETE SET NULL,
    version_id          TEXT REFERENCES content_versions(id) ON DELETE SET NULL,
    owner_scope_id      TEXT NOT NULL REFERENCES tenant_scopes(id),
    device_id           TEXT REFERENCES devices(id) ON DELETE SET NULL,
    source_type         TEXT NOT NULL CHECK (source_type IN ('clipboard', 'file_picker', 'drag_drop', 'watched_folder', 'browser_download', 'share_intent', 'screenshot', 'camera', 'url_import', 'cloud_picker', 'extension', 'api')),
    source_metadata_enc BYTEA, -- Encrypted permitted metadata (app/domain/original name); never stores excluded secrets
    exclusion_outcome   TEXT NOT NULL DEFAULT 'captured' CHECK (exclusion_outcome IN ('captured', 'excluded_sensitive', 'excluded_policy', 'dedup_event_only')),
    captured_at         TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE tags (
    id              TEXT PRIMARY KEY,
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    label           TEXT NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (owner_scope_id, label)
);

CREATE TABLE object_tags (
    id              TEXT PRIMARY KEY,
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    tag_id          TEXT NOT NULL REFERENCES tags(id) ON DELETE CASCADE,
    object_id       TEXT NOT NULL REFERENCES content_objects(id) ON DELETE CASCADE,
    UNIQUE (tag_id, object_id)
);

-- ============================================================================
-- 4. COLLECTIONS & IMMUTABLE REVISIONS (COL-01..COL-08)
-- ============================================================================

CREATE TABLE collections (
    id              TEXT PRIMARY KEY, -- e.g. 'col_<ulid>'
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    title           TEXT NOT NULL,
    description     TEXT,
    draft_revision  BIGINT NOT NULL DEFAULT 1,
    is_template     BOOLEAN NOT NULL DEFAULT FALSE,
    created_by      TEXT NOT NULL REFERENCES accounts(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE collection_items (
    id              TEXT PRIMARY KEY,
    collection_id   TEXT NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
    item_kind       TEXT NOT NULL CHECK (item_kind IN ('content', 'note', 'separator', 'external_url')),
    object_id       TEXT REFERENCES content_objects(id) ON DELETE SET NULL,
    version_id      TEXT REFERENCES content_versions(id) ON DELETE SET NULL,
    variant_policy  TEXT NOT NULL DEFAULT 'pinned_version' CHECK (variant_policy IN ('pinned_version', 'follow_latest')),
    sort_order      INTEGER NOT NULL,
    note_sanitized  TEXT,
    external_url    TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Immutable snapshot of a collection used as the basis for exports and shares.
CREATE TABLE collection_revisions (
    id              TEXT PRIMARY KEY, -- e.g. 'crev_<ulid>'
    collection_id   TEXT NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
    revision_number INTEGER NOT NULL,
    manifest_json   JSONB NOT NULL, -- Ordered immutable list of version_ids, hashes, notes, and exclusions
    created_by      TEXT NOT NULL REFERENCES accounts(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (collection_id, revision_number)
);

-- ============================================================================
-- 5. PROCESSING RECIPES & JOBS (TR-01..TR-28, Sec. 10.3)
-- ============================================================================

CREATE TABLE processing_recipes (
    id              TEXT PRIMARY KEY,
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    name            TEXT NOT NULL,
    version         INTEGER NOT NULL DEFAULT 1,
    steps_json      JSONB NOT NULL,
    input_schema    JSONB NOT NULL,
    output_policy   JSONB NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE processing_jobs (
    id              TEXT PRIMARY KEY, -- e.g. 'job_<ulid>'
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    principal_id    TEXT NOT NULL REFERENCES accounts(id),
    idempotency_key TEXT NOT NULL,
    inputs_json     JSONB NOT NULL,
    operation       TEXT NOT NULL,
    params_json     JSONB NOT NULL,
    engine_version  TEXT,
    execution_mode  TEXT NOT NULL CHECK (execution_mode IN ('local', 'cloud')),
    state           TEXT NOT NULL CHECK (state IN ('created', 'reserved', 'queued', 'running', 'succeeded', 'failed', 'cancelled', 'partial')),
    progress_pct    SMALLINT CHECK (progress_pct BETWEEN 0 AND 100),
    reservation_id  TEXT,
    output_ids      TEXT[] NOT NULL DEFAULT '{}',
    warning_code    TEXT,
    error_code      TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    started_at      TIMESTAMPTZ,
    completed_at    TIMESTAMPTZ,
    UNIQUE (owner_scope_id, idempotency_key)
);

-- ============================================================================
-- 6. HOSTED SHARES, ACCESS CONTROL & ANALYTICS (SH-01..SH-24, AN-01..AN-19)
-- ============================================================================

CREATE TABLE share_policies (
    id                      TEXT PRIMARY KEY,
    mode                    TEXT NOT NULL CHECK (mode IN ('anyone_with_link', 'password_gated', 'verified_recipients', 'workspace_only', 'disabled')),
    password_hash           TEXT,
    download_allowed        BOOLEAN NOT NULL DEFAULT TRUE,
    expires_at              TIMESTAMPTZ,
    max_views               INTEGER CHECK (max_views IS NULL OR max_views > 0),
    max_downloads           INTEGER CHECK (max_downloads IS NULL OR max_downloads > 0),
    max_recipients          INTEGER CHECK (max_recipients IS NULL OR max_recipients > 0),
    verification_method     TEXT CHECK (verification_method IN ('none', 'magic_link', 'otp', 'account')),
    workspace_policy_ref    TEXT,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE shares (
    id                      TEXT PRIMARY KEY, -- e.g. 'shr_<ulid>'
    owner_scope_id          TEXT NOT NULL REFERENCES tenant_scopes(id),
    created_by              TEXT REFERENCES accounts(id),
    token_hash              TEXT NOT NULL UNIQUE, -- Cryptographically random non-enumerable token hash (SH-17)
    claim_secret_hash       TEXT, -- For bounded anonymous shares if enabled (SH-20)
    share_type              TEXT NOT NULL CHECK (share_type IN ('single_item', 'collection', 'text_paste')),
    status                  TEXT NOT NULL CHECK (status IN ('draft', 'publishing', 'active', 'updating', 'publish_failed', 'expired', 'revoked', 'quarantined', 'deleted')),
    is_live_updatable       BOOLEAN NOT NULL DEFAULT FALSE,
    published_revision_id   TEXT, -- FK added after share_revisions
    policy_id               TEXT NOT NULL REFERENCES share_policies(id),
    policy_version          INTEGER NOT NULL DEFAULT 1,
    branding_json           JSONB NOT NULL DEFAULT '{}'::jsonb,
    custom_domain           TEXT,
    custom_slug             TEXT,
    view_count              INTEGER NOT NULL DEFAULT 0, -- Atomic limit enforcement (SH-10)
    download_count          INTEGER NOT NULL DEFAULT 0,
    expires_at              TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (custom_domain, custom_slug)
);

-- Separate hosted publication manifest pointing strictly to hosted_pub blobs (Sec. 11.3).
CREATE TABLE share_revisions (
    id              TEXT PRIMARY KEY, -- e.g. 'srev_<ulid>'
    share_id        TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
    revision_number INTEGER NOT NULL,
    manifest_json   JSONB NOT NULL, -- Ordered published blob IDs, sanitized notes, safe preview metadata
    published_by    TEXT REFERENCES accounts(id),
    published_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (share_id, revision_number)
);

ALTER TABLE shares
    ADD CONSTRAINT fk_shares_published_rev FOREIGN KEY (published_revision_id) REFERENCES share_revisions(id) DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE recipient_grants (
    id                      TEXT PRIMARY KEY,
    share_id                TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
    scoped_token_hash       TEXT NOT NULL UNIQUE,
    recipient_label         TEXT NOT NULL,
    verified_identity_ref   TEXT,
    status                  TEXT NOT NULL CHECK (status IN ('active', 'revoked', 'expired')),
    expires_at              TIMESTAMPTZ,
    consent_preferences     JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE access_sessions (
    id              TEXT PRIMARY KEY,
    share_id        TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
    grant_id        TEXT REFERENCES recipient_grants(id) ON DELETE SET NULL,
    principal_id    TEXT REFERENCES accounts(id) ON DELETE SET NULL,
    scope           TEXT NOT NULL CHECK (scope IN ('view', 'download')),
    expires_at      TIMESTAMPTZ NOT NULL,
    revoked_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE engagement_events (
    id                      TEXT PRIMARY KEY,
    event_type              TEXT NOT NULL CHECK (event_type IN ('viewer_request', 'viewer_open_confirmed', 'item_previewed', 'download_started', 'download_completed_observable', 'page_visible', 'media_play', 'media_progress', 'media_complete')),
    share_id                TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
    revision_id             TEXT REFERENCES share_revisions(id) ON DELETE SET NULL,
    item_id                 TEXT,
    session_pseudonym       TEXT, -- NULL when analytics consent refused (AN-14)
    recipient_confidence    TEXT NOT NULL CHECK (recipient_confidence IN ('verified_principal', 'invitation_token', 'anonymous')),
    traffic_class           TEXT NOT NULL CHECK (traffic_class IN ('human_qualified', 'bot_prefetch', 'owner_internal', 'unclassified')),
    consent_class           TEXT NOT NULL CHECK (consent_class IN ('consented', 'essential_only', 'refused')),
    geo_coarse_json         JSONB, -- Country/region + device/referrer class only; never raw IP (AN-09)
    metrics_json            JSONB NOT NULL DEFAULT '{}'::jsonb, -- active_ms, page_num, media_pct, download_tx_id
    schema_version          INTEGER NOT NULL DEFAULT 1,
    event_at                TIMESTAMPTZ NOT NULL,
    received_at             TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_engagement_share_time ON engagement_events (share_id, event_at DESC);

CREATE TABLE analytics_aggregates (
    scope_id        TEXT NOT NULL REFERENCES tenant_scopes(id),
    share_id        TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
    revision_id     TEXT NOT NULL,
    time_bucket     TIMESTAMPTZ NOT NULL, -- UTC hour or day bucket
    metric_version  INTEGER NOT NULL DEFAULT 1,
    dimensions_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    counts_json     JSONB NOT NULL,
    freshness_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (share_id, revision_id, time_bucket, metric_version)
);

CREATE TABLE notification_rules (
    id              TEXT PRIMARY KEY,
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    share_id        TEXT REFERENCES shares(id) ON DELETE CASCADE,
    event_condition TEXT NOT NULL CHECK (event_condition IN ('first_qualified_open', 'download', 'milestone', 'digest', 'expiry')),
    channel         TEXT NOT NULL CHECK (channel IN ('email', 'push', 'in_app')),
    quiet_hours_json JSONB,
    status          TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'paused')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE notification_deliveries (
    id              TEXT PRIMARY KEY,
    rule_id         TEXT NOT NULL REFERENCES notification_rules(id) ON DELETE CASCADE,
    event_id        TEXT NOT NULL,
    delivery_state  TEXT NOT NULL CHECK (delivery_state IN ('pending', 'sent', 'failed', 'suppressed')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (rule_id, event_id) -- Idempotent alert per event/rule (AN-12)
);

-- ============================================================================
-- 7. SYNC MUTATIONS & DEVICE TRANSFERS (SY-01..SY-12, OUT-05..OUT-07)
-- ============================================================================

CREATE TABLE sync_mutations (
    id              TEXT PRIMARY KEY,
    scope_id        TEXT NOT NULL REFERENCES tenant_scopes(id),
    device_id       TEXT NOT NULL REFERENCES devices(id),
    object_id       TEXT NOT NULL,
    operation       TEXT NOT NULL CHECK (operation IN ('upsert', 'tombstone', 'restore', 'tag_patch', 'collection_patch')),
    base_revision   BIGINT NOT NULL,
    sequence        BIGINT GENERATED ALWAYS AS IDENTITY,
    payload_enc     BYTEA, -- Encrypted mutation delta
    tombstone       BOOLEAN NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_sync_mutations_cursor ON sync_mutations (scope_id, sequence);

CREATE TABLE transfers (
    id                  TEXT PRIMARY KEY, -- e.g. 'trf_<ulid>'
    sender_account_id   TEXT NOT NULL REFERENCES accounts(id),
    target_device_id    TEXT REFERENCES devices(id),
    pairing_code_hash   TEXT UNIQUE, -- High-entropy single-use code for non-enrolled device (OUT-06)
    manifest_json       JSONB NOT NULL,
    channel             TEXT NOT NULL CHECK (channel IN ('enrolled_relay', 'one_time_code', 'lan_assisted')),
    state               TEXT NOT NULL CHECK (state IN ('created', 'awaiting_acceptance', 'transferring', 'verifying', 'received', 'cancelled', 'expired', 'failed')),
    bytes               BIGINT NOT NULL CHECK (bytes >= 0),
    integrity_hash      TEXT NOT NULL,
    expires_at          TIMESTAMPTZ NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- ============================================================================
-- 8. BILLING, ENTITLEMENTS & USAGE METERING (PAY-01..PAY-13)
-- ============================================================================

CREATE TABLE subscriptions (
    id                      TEXT PRIMARY KEY,
    owner_scope_id          TEXT NOT NULL REFERENCES tenant_scopes(id),
    provider                TEXT NOT NULL CHECK (provider IN ('stripe', 'google_play', 'apple_app_store', 'manual')),
    external_tx_ref         TEXT NOT NULL,
    plan_code               TEXT NOT NULL,
    state                   TEXT NOT NULL CHECK (state IN ('pending', 'active', 'grace', 'cancelled_pending_end', 'expired', 'refunded')),
    effective_from          TIMESTAMPTZ NOT NULL,
    effective_until         TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (provider, external_tx_ref)
);

CREATE TABLE entitlements (
    id              TEXT PRIMARY KEY,
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    source_sub_id   TEXT REFERENCES subscriptions(id) ON DELETE SET NULL,
    feature_grants  JSONB NOT NULL,
    quota_limits    JSONB NOT NULL,
    valid_until     TIMESTAMPTZ,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE usage_reservations (
    id              TEXT PRIMARY KEY,
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    meter           TEXT NOT NULL CHECK (meter IN ('storage_bytes', 'egress_bytes', 'cloud_compute_units', 'seats', 'analytics_retention')),
    reserved_units  BIGINT NOT NULL CHECK (reserved_units >= 0),
    idempotency_ref TEXT NOT NULL,
    state           TEXT NOT NULL CHECK (state IN ('reserved', 'committed', 'released', 'expired')),
    expires_at      TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (owner_scope_id, idempotency_ref)
);

CREATE TABLE usage_ledger (
    id              TEXT PRIMARY KEY,
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    reservation_id  TEXT REFERENCES usage_reservations(id),
    meter           TEXT NOT NULL,
    units           BIGINT NOT NULL, -- Positive for consumption, negative for credit/refund adjustment
    price_version   TEXT NOT NULL,
    idempotency_ref TEXT NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (owner_scope_id, idempotency_ref)
);

-- ============================================================================
-- 9. DEVELOPER API, WEBHOOKS, MODERATION & AUDIT (API-01..06, OPS-03..06)
-- ============================================================================

CREATE TABLE api_keys (
    id              TEXT PRIMARY KEY,
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    created_by      TEXT NOT NULL REFERENCES accounts(id),
    name            TEXT NOT NULL,
    secret_hash     TEXT NOT NULL UNIQUE,
    scopes          TEXT[] NOT NULL,
    last_used_at    TIMESTAMPTZ,
    revoked_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE webhook_subscriptions (
    id              TEXT PRIMARY KEY,
    owner_scope_id  TEXT NOT NULL REFERENCES tenant_scopes(id),
    endpoint_url    TEXT NOT NULL,
    events          TEXT[] NOT NULL,
    signing_secret_enc BYTEA NOT NULL,
    state           TEXT NOT NULL CHECK (state IN ('active', 'disabled', 'paused')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE webhook_deliveries (
    id              TEXT PRIMARY KEY,
    subscription_id TEXT NOT NULL REFERENCES webhook_subscriptions(id) ON DELETE CASCADE,
    event_id        TEXT NOT NULL,
    attempt_count   INTEGER NOT NULL DEFAULT 0,
    status          TEXT NOT NULL CHECK (status IN ('pending', 'delivered', 'retrying', 'dead_letter')),
    last_http_status INTEGER,
    next_retry_at   TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE abuse_reports (
    id              TEXT PRIMARY KEY,
    share_id        TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
    category        TEXT NOT NULL,
    report_metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    state           TEXT NOT NULL CHECK (state IN ('open', 'triaged', 'action_taken', 'dismissed')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE moderation_cases (
    id                  TEXT PRIMARY KEY,
    report_id           TEXT REFERENCES abuse_reports(id) ON DELETE SET NULL,
    share_id            TEXT NOT NULL REFERENCES shares(id),
    moderator_id        TEXT NOT NULL,
    action              TEXT NOT NULL CHECK (action IN ('quarantine', 'revoke', 'restore', 'dismiss')),
    reason              TEXT NOT NULL,
    evidence_retain_until TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Append-only audit log (WS-07, OPS-06). Never stores raw private clipboard content.
CREATE TABLE audit_events (
    id              TEXT PRIMARY KEY,
    scope_id        TEXT NOT NULL REFERENCES tenant_scopes(id),
    actor_id        TEXT NOT NULL,
    actor_type      TEXT NOT NULL CHECK (actor_type IN ('account', 'api_key', 'moderator', 'system')),
    action          TEXT NOT NULL,
    object_ref      TEXT NOT NULL,
    outcome         TEXT NOT NULL CHECK (outcome IN ('allowed', 'denied', 'failed')),
    metadata_json   JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE deletion_requests (
    id              TEXT PRIMARY KEY,
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    state           TEXT NOT NULL CHECK (state IN ('queued', 'processing', 'completed', 'partial_legal_hold')),
    exceptions_json JSONB NOT NULL DEFAULT '{}'::jsonb, -- Backup expiry & legal hold disclosures (NFR-27)
    requested_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at    TIMESTAMPTZ
);

CREATE TABLE idempotency_records (
    scope_id        TEXT NOT NULL,
    action_key      TEXT NOT NULL,
    idempotency_key TEXT NOT NULL,
    request_hash    TEXT NOT NULL,
    response_status INTEGER NOT NULL,
    response_body   JSONB NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (scope_id, action_key, idempotency_key)
);

COMMIT;
