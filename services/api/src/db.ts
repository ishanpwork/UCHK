import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { sha256Hex } from '@uch/core/node';
import { UchError } from '@uch/core';

export type StorageClass = 'private_sync' | 'hosted_pub' | 'temp_job';

export interface ServerContext {
  db: DatabaseSync;
  dataDir: string;
  signingSecret: string;
  viewerOrigin: string;
  apiOrigin: string;
}

export function initDatabase(dataDir: string, options?: { signingSecret?: string; viewerOrigin?: string; apiOrigin?: string }): ServerContext {
  fs.mkdirSync(dataDir, { recursive: true });
  for (const cls of ['private_sync', 'hosted_pub', 'temp_job'] as const) {
    fs.mkdirSync(path.join(dataDir, 'blobs', cls), { recursive: true });
  }

  const dbPath = path.join(dataDir, 'uch-server.db');
  const db = new DatabaseSync(dbPath);
  db.exec('PRAGMA journal_mode = WAL;');
  db.exec('PRAGMA foreign_keys = ON;');

  db.exec(`
    CREATE TABLE IF NOT EXISTS tenant_scopes (
      id TEXT PRIMARY KEY,
      scope_type TEXT NOT NULL CHECK (scope_type IN ('account', 'workspace')),
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS accounts (
      id TEXT PRIMARY KEY,
      scope_id TEXT NOT NULL UNIQUE REFERENCES tenant_scopes(id),
      email TEXT NOT NULL UNIQUE,
      display_name TEXT NOT NULL,
      locale TEXT NOT NULL DEFAULT 'en-US',
      status TEXT NOT NULL DEFAULT 'active',
      settings_json TEXT NOT NULL DEFAULT '{}',
      deletion_state TEXT NOT NULL DEFAULT 'none',
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS devices (
      id TEXT PRIMARY KEY,
      account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
      device_name TEXT NOT NULL,
      platform TEXT NOT NULL,
      app_version TEXT NOT NULL,
      public_key TEXT,
      trust_state TEXT NOT NULL CHECK (trust_state IN ('pending', 'trusted', 'revoked')),
      last_seen_at TEXT NOT NULL,
      sync_cursor INTEGER NOT NULL DEFAULT 0,
      created_at TEXT NOT NULL,
      revoked_at TEXT
    );

    CREATE TABLE IF NOT EXISTS device_pairing_challenges (
      id TEXT PRIMARY KEY,
      account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
      challenge_hash TEXT NOT NULL UNIQUE,
      expires_at TEXT NOT NULL,
      consumed_at TEXT,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS sessions (
      id TEXT PRIMARY KEY,
      principal_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
      device_id TEXT REFERENCES devices(id) ON DELETE SET NULL,
      token_hash TEXT NOT NULL UNIQUE,
      expires_at TEXT NOT NULL,
      revoked_at TEXT,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS workspaces (
      id TEXT PRIMARY KEY,
      scope_id TEXT NOT NULL UNIQUE REFERENCES tenant_scopes(id),
      owner_account_id TEXT NOT NULL REFERENCES accounts(id),
      name TEXT NOT NULL,
      policy_version INTEGER NOT NULL DEFAULT 1,
      policy_json TEXT NOT NULL DEFAULT '{}',
      status TEXT NOT NULL DEFAULT 'active',
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS workspace_memberships (
      id TEXT PRIMARY KEY,
      workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
      account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
      role TEXT NOT NULL CHECK (role IN ('owner', 'admin', 'editor', 'viewer')),
      status TEXT NOT NULL DEFAULT 'active',
      created_at TEXT NOT NULL,
      UNIQUE (workspace_id, account_id)
    );

    CREATE TABLE IF NOT EXISTS workspace_invitations (
      id TEXT PRIMARY KEY,
      workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
      invited_by TEXT NOT NULL REFERENCES accounts(id),
      email TEXT NOT NULL,
      role TEXT NOT NULL CHECK (role IN ('admin', 'editor', 'viewer')),
      token_hash TEXT NOT NULL UNIQUE,
      status TEXT NOT NULL CHECK (status IN ('pending', 'accepted', 'revoked', 'expired')),
      expires_at TEXT NOT NULL,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS blobs (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      storage_class TEXT NOT NULL CHECK (storage_class IN ('private_sync', 'hosted_pub', 'temp_job')),
      object_key TEXT NOT NULL UNIQUE,
      bytes INTEGER NOT NULL,
      hash_sha256 TEXT NOT NULL,
      encryption_mode TEXT NOT NULL,
      integrity_state TEXT NOT NULL,
      reference_count INTEGER NOT NULL DEFAULT 0,
      created_at TEXT NOT NULL
    );
    CREATE INDEX IF NOT EXISTS idx_blobs_dedup ON blobs (owner_scope_id, storage_class, encryption_mode, hash_sha256);

    CREATE TABLE IF NOT EXISTS uploads (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      created_by TEXT NOT NULL REFERENCES accounts(id),
      filename TEXT NOT NULL,
      declared_mime TEXT NOT NULL,
      expected_bytes INTEGER NOT NULL,
      expected_sha256 TEXT,
      storage_class TEXT NOT NULL DEFAULT 'private_sync',
      state TEXT NOT NULL CHECK (state IN ('initiated', 'finalized', 'cancelled')),
      reservation_id TEXT,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS upload_parts (
      upload_id TEXT NOT NULL REFERENCES uploads(id) ON DELETE CASCADE,
      part_number INTEGER NOT NULL,
      bytes INTEGER NOT NULL,
      sha256 TEXT NOT NULL,
      part_path TEXT NOT NULL,
      PRIMARY KEY (upload_id, part_number)
    );

    CREATE TABLE IF NOT EXISTS content_objects (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      logical_type TEXT NOT NULL,
      title TEXT NOT NULL,
      original_version_id TEXT,
      current_private_version_id TEXT,
      state TEXT NOT NULL CHECK (state IN ('ingesting', 'ready', 'failed', 'quarantined', 'trashed', 'deletion_pending', 'deleted')),
      retention_class TEXT NOT NULL DEFAULT 'standard',
      is_pinned INTEGER NOT NULL DEFAULT 0,
      is_favorite INTEGER NOT NULL DEFAULT 0,
      tags_json TEXT NOT NULL DEFAULT '[]',
      revision INTEGER NOT NULL DEFAULT 1,
      trashed_at TEXT,
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS content_versions (
      id TEXT PRIMARY KEY,
      object_id TEXT NOT NULL REFERENCES content_objects(id) ON DELETE CASCADE,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      parent_version_ids TEXT NOT NULL DEFAULT '[]',
      blob_id TEXT REFERENCES blobs(id),
      mime TEXT NOT NULL,
      bytes INTEGER NOT NULL,
      content_hash TEXT NOT NULL,
      metadata_json TEXT NOT NULL DEFAULT '{}',
      representation_kind TEXT NOT NULL,
      signature_status TEXT NOT NULL DEFAULT 'unsigned',
      encryption_status TEXT NOT NULL DEFAULT 'server_at_rest',
      params_json TEXT,
      created_by TEXT NOT NULL REFERENCES accounts(id),
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS collections (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      title TEXT NOT NULL,
      description TEXT,
      draft_revision INTEGER NOT NULL DEFAULT 1,
      is_template INTEGER NOT NULL DEFAULT 0,
      created_by TEXT NOT NULL REFERENCES accounts(id),
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS collection_items (
      id TEXT PRIMARY KEY,
      collection_id TEXT NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
      item_kind TEXT NOT NULL CHECK (item_kind IN ('content', 'note', 'separator', 'external_url')),
      object_id TEXT REFERENCES content_objects(id) ON DELETE SET NULL,
      version_id TEXT REFERENCES content_versions(id) ON DELETE SET NULL,
      variant_policy TEXT NOT NULL DEFAULT 'pinned_version',
      sort_order INTEGER NOT NULL,
      note_sanitized TEXT,
      external_url TEXT,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS collection_revisions (
      id TEXT PRIMARY KEY,
      collection_id TEXT NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
      revision_number INTEGER NOT NULL,
      manifest_json TEXT NOT NULL,
      created_by TEXT NOT NULL REFERENCES accounts(id),
      created_at TEXT NOT NULL,
      UNIQUE (collection_id, revision_number)
    );

    CREATE TABLE IF NOT EXISTS processing_jobs (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      principal_id TEXT NOT NULL REFERENCES accounts(id),
      idempotency_key TEXT NOT NULL,
      inputs_json TEXT NOT NULL,
      operation TEXT NOT NULL,
      params_json TEXT NOT NULL,
      engine_version TEXT NOT NULL,
      execution_mode TEXT NOT NULL DEFAULT 'cloud',
      state TEXT NOT NULL,
      progress_pct INTEGER,
      reservation_id TEXT,
      output_ids_json TEXT NOT NULL DEFAULT '[]',
      warning_code TEXT,
      error_code TEXT,
      created_at TEXT NOT NULL,
      completed_at TEXT,
      UNIQUE (owner_scope_id, idempotency_key)
    );

    CREATE TABLE IF NOT EXISTS share_policies (
      id TEXT PRIMARY KEY,
      mode TEXT NOT NULL,
      password_hash TEXT,
      download_allowed INTEGER NOT NULL DEFAULT 1,
      expires_at TEXT,
      max_views INTEGER,
      max_downloads INTEGER,
      max_recipients INTEGER,
      verification_method TEXT,
      workspace_policy_ref TEXT,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS shares (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      created_by TEXT REFERENCES accounts(id),
      token_hash TEXT NOT NULL UNIQUE,
      raw_token_preview TEXT NOT NULL,
      share_type TEXT NOT NULL,
      title TEXT NOT NULL,
      status TEXT NOT NULL,
      is_live_updatable INTEGER NOT NULL DEFAULT 0,
      published_revision_id TEXT,
      policy_id TEXT NOT NULL REFERENCES share_policies(id),
      policy_version INTEGER NOT NULL DEFAULT 1,
      branding_json TEXT NOT NULL DEFAULT '{}',
      source_object_ids_json TEXT NOT NULL DEFAULT '[]',
      collection_id TEXT,
      view_count INTEGER NOT NULL DEFAULT 0,
      download_count INTEGER NOT NULL DEFAULT 0,
      expires_at TEXT,
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS share_revisions (
      id TEXT PRIMARY KEY,
      share_id TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
      revision_number INTEGER NOT NULL,
      manifest_json TEXT NOT NULL,
      published_by TEXT REFERENCES accounts(id),
      published_at TEXT NOT NULL,
      UNIQUE (share_id, revision_number)
    );

    CREATE TABLE IF NOT EXISTS recipient_grants (
      id TEXT PRIMARY KEY,
      share_id TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
      scoped_token_hash TEXT NOT NULL UNIQUE,
      recipient_label TEXT NOT NULL,
      verified_identity_ref TEXT,
      otp_hash TEXT,
      status TEXT NOT NULL CHECK (status IN ('active', 'revoked', 'expired')),
      expires_at TEXT,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS access_sessions (
      id TEXT PRIMARY KEY,
      share_id TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
      grant_id TEXT REFERENCES recipient_grants(id) ON DELETE SET NULL,
      principal_id TEXT,
      scope TEXT NOT NULL,
      token_hash TEXT NOT NULL UNIQUE,
      expires_at TEXT NOT NULL,
      revoked_at TEXT,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS engagement_events (
      id TEXT PRIMARY KEY,
      event_type TEXT NOT NULL,
      share_id TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
      revision_id TEXT,
      item_id TEXT,
      session_pseudonym TEXT,
      recipient_confidence TEXT NOT NULL,
      traffic_class TEXT NOT NULL,
      consent_class TEXT NOT NULL,
      geo_coarse_json TEXT NOT NULL DEFAULT '{}',
      metrics_json TEXT NOT NULL DEFAULT '{}',
      event_at TEXT NOT NULL,
      received_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS sync_mutations (
      sequence INTEGER PRIMARY KEY AUTOINCREMENT,
      id TEXT NOT NULL UNIQUE,
      scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      device_id TEXT NOT NULL REFERENCES devices(id),
      object_id TEXT NOT NULL,
      operation TEXT NOT NULL,
      base_revision INTEGER NOT NULL,
      payload_enc TEXT,
      tombstone INTEGER NOT NULL DEFAULT 0,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS transfers (
      id TEXT PRIMARY KEY,
      sender_account_id TEXT NOT NULL REFERENCES accounts(id),
      target_device_id TEXT,
      pairing_code_hash TEXT UNIQUE,
      manifest_json TEXT NOT NULL,
      channel TEXT NOT NULL,
      state TEXT NOT NULL,
      bytes INTEGER NOT NULL,
      integrity_hash TEXT NOT NULL,
      expires_at TEXT NOT NULL,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS entitlements (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL UNIQUE REFERENCES tenant_scopes(id),
      plan_code TEXT NOT NULL,
      feature_grants_json TEXT NOT NULL,
      quota_limits_json TEXT NOT NULL,
      valid_until TEXT,
      updated_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS usage_reservations (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      meter TEXT NOT NULL,
      reserved_units INTEGER NOT NULL,
      idempotency_ref TEXT NOT NULL,
      state TEXT NOT NULL CHECK (state IN ('reserved', 'committed', 'released', 'expired')),
      expires_at TEXT NOT NULL,
      created_at TEXT NOT NULL,
      UNIQUE (owner_scope_id, idempotency_ref)
    );

    CREATE TABLE IF NOT EXISTS usage_ledger (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      reservation_id TEXT REFERENCES usage_reservations(id),
      meter TEXT NOT NULL,
      units INTEGER NOT NULL,
      price_version TEXT NOT NULL,
      idempotency_ref TEXT NOT NULL,
      created_at TEXT NOT NULL,
      UNIQUE (owner_scope_id, idempotency_ref)
    );

    CREATE TABLE IF NOT EXISTS api_keys (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      created_by TEXT NOT NULL REFERENCES accounts(id),
      name TEXT NOT NULL,
      secret_hash TEXT NOT NULL UNIQUE,
      scopes_json TEXT NOT NULL,
      last_used_at TEXT,
      revoked_at TEXT,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS webhook_subscriptions (
      id TEXT PRIMARY KEY,
      owner_scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      endpoint_url TEXT NOT NULL,
      events_json TEXT NOT NULL,
      signing_secret TEXT NOT NULL,
      state TEXT NOT NULL DEFAULT 'active',
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS webhook_deliveries (
      id TEXT PRIMARY KEY,
      subscription_id TEXT NOT NULL REFERENCES webhook_subscriptions(id) ON DELETE CASCADE,
      event_id TEXT NOT NULL,
      attempt_count INTEGER NOT NULL DEFAULT 0,
      status TEXT NOT NULL,
      last_http_status INTEGER,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS abuse_reports (
      id TEXT PRIMARY KEY,
      share_id TEXT NOT NULL REFERENCES shares(id) ON DELETE CASCADE,
      category TEXT NOT NULL,
      notes TEXT,
      state TEXT NOT NULL DEFAULT 'open',
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS audit_events (
      id TEXT PRIMARY KEY,
      scope_id TEXT NOT NULL REFERENCES tenant_scopes(id),
      actor_id TEXT NOT NULL,
      actor_type TEXT NOT NULL,
      action TEXT NOT NULL,
      object_ref TEXT NOT NULL,
      outcome TEXT NOT NULL,
      metadata_json TEXT NOT NULL DEFAULT '{}',
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS idempotency_records (
      scope_id TEXT NOT NULL,
      action_key TEXT NOT NULL,
      idempotency_key TEXT NOT NULL,
      request_hash TEXT NOT NULL,
      response_status INTEGER NOT NULL,
      response_body TEXT NOT NULL,
      expires_at TEXT NOT NULL,
      PRIMARY KEY (scope_id, action_key, idempotency_key)
    );
  `);

  return {
    db,
    dataDir,
    signingSecret: options?.signingSecret ?? process.env.UCH_SIGNING_SECRET ?? 'uch-dev-local-signing-secret-change-in-prod',
    viewerOrigin: options?.viewerOrigin ?? process.env.UCH_VIEWER_ORIGIN ?? 'http://localhost:3001',
    apiOrigin: options?.apiOrigin ?? process.env.UCH_API_ORIGIN ?? 'http://localhost:4000',
  };
}

export function writeBlobBytes(
  ctx: ServerContext,
  storageClass: StorageClass,
  objectKey: string,
  bytes: Uint8Array
): string {
  const safeKey = path.basename(objectKey);
  const fullPath = path.join(ctx.dataDir, 'blobs', storageClass, safeKey);
  const tmpPath = `${fullPath}.tmp-${Date.now()}-${Math.random().toString(16).slice(2)}`;
  fs.writeFileSync(tmpPath, bytes);
  fs.renameSync(tmpPath, fullPath);
  const actualHash = sha256Hex(bytes);
  return actualHash;
}

export function readBlobBytes(
  ctx: ServerContext,
  storageClass: StorageClass,
  objectKey: string
): Uint8Array {
  const safeKey = path.basename(objectKey);
  const fullPath = path.join(ctx.dataDir, 'blobs', storageClass, safeKey);
  if (!fs.existsSync(fullPath)) {
    throw new UchError('SOURCE_UNAVAILABLE', 'Stored blob bytes are unavailable', {
      statusCode: 404,
    });
  }
  return fs.readFileSync(fullPath);
}

export function deleteBlobBytes(ctx: ServerContext, storageClass: StorageClass, objectKey: string): void {
  const safeKey = path.basename(objectKey);
  const fullPath = path.join(ctx.dataDir, 'blobs', storageClass, safeKey);
  if (fs.existsSync(fullPath)) {
    fs.unlinkSync(fullPath);
  }
}
