import fs from 'node:fs';
import path from 'node:path';
import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import {
  detectMimeFromBytes,
  detectSensitiveContent,
  opaqueId,
  sanitizeFilename,
  UchError,
} from '@uch/core';
import { sha256Hex, validateExternalUrlForFetch } from '@uch/core/node';
import { deleteBlobBytes, readBlobBytes, type ServerContext, writeBlobBytes } from '../db.js';
import { nowIso, requireAuth, withIdempotency } from '../auth-helpers.js';

export function registerContentAndCollectionRoutes(app: FastifyInstance, ctx: ServerContext): void {
  const initUploadSchema = z.object({
    filename: z.string().min(1).max(200),
    declared_mime: z.string().default('application/octet-stream'),
    expected_bytes: z.number().int().min(0).max(200 * 1024 * 1024),
    expected_sha256: z.string().optional(),
    title: z.string().max(200).optional(),
    storage_class: z.enum(['private_sync', 'hosted_pub']).default('private_sync'),
  });

  app.post('/v1/uploads', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = initUploadSchema.parse(req.body);
    return withIdempotency(ctx, principal.activeScopeId, 'uploads.init', req, reply, body, async () => {
      const uploadId = opaqueId('upl');
      const now = nowIso();
      ctx.db
        .prepare(
          `INSERT INTO uploads (id, owner_scope_id, created_by, filename, declared_mime, expected_bytes, expected_sha256, storage_class, state, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'initiated', ?)`
        )
        .run(
          uploadId,
          principal.activeScopeId,
          principal.accountId,
          sanitizeFilename(body.filename),
          body.declared_mime,
          body.expected_bytes,
          body.expected_sha256 ?? null,
          body.storage_class,
          now
        );
      return {
        status: 201,
        body: {
          upload_id: uploadId,
          part_url_template: `/v1/uploads/${uploadId}/parts/{partNumber}`,
          finalize_url: `/v1/uploads/${uploadId}/finalize`,
        },
      };
    });
  });

  app.put('/v1/uploads/:id/parts/:partNumber', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id, partNumber } = req.params as { id: string; partNumber: string };
    const partNum = Number(partNumber);
    if (!Number.isInteger(partNum) || partNum < 1) {
      throw new UchError('PROCESSING_FAILED', 'Invalid part number', { statusCode: 400 });
    }

    const upload = ctx.db
      .prepare(`SELECT id, owner_scope_id, state FROM uploads WHERE id = ?`)
      .get(id) as { id: string; owner_scope_id: string; state: string } | undefined;
    if (!upload || upload.owner_scope_id !== principal.activeScopeId) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Upload session not found', { statusCode: 404 });
    }
    if (upload.state !== 'initiated') {
      throw new UchError('CONFLICT', 'Upload is already finalized or cancelled', { statusCode: 409 });
    }

    const buf = await resolveRawBodyBytes(req.body);
    const partsDir = path.join(ctx.dataDir, 'blobs', 'temp_job', `parts_${id}`);
    fs.mkdirSync(partsDir, { recursive: true });
    const partPath = path.join(partsDir, `part_${partNum}`);
    fs.writeFileSync(partPath, buf);

    ctx.db
      .prepare(
        `INSERT INTO upload_parts (upload_id, part_number, bytes, sha256, part_path)
         VALUES (?, ?, ?, ?, ?)
         ON CONFLICT(upload_id, part_number) DO UPDATE SET bytes = excluded.bytes, sha256 = excluded.sha256, part_path = excluded.part_path`
      )
      .run(id, partNum, buf.byteLength, sha256Hex(buf), partPath);

    return { upload_id: id, part_number: partNum, bytes: buf.byteLength, sha256: sha256Hex(buf) };
  });

  const finalizeSchema = z.object({
    title: z.string().max(200).optional(),
    tags: z.array(z.string().max(40)).optional(),
    source_type: z.string().default('file_picker'),
    allow_sensitive: z.boolean().default(false),
  });

  app.post('/v1/uploads/:id/finalize', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const body = finalizeSchema.parse(req.body ?? {});

    return withIdempotency(ctx, principal.activeScopeId, `uploads.finalize.${id}`, req, reply, body, async () => {
      const upload = ctx.db
        .prepare(`SELECT * FROM uploads WHERE id = ?`)
        .get(id) as
        | {
            id: string;
            owner_scope_id: string;
            created_by: string;
            filename: string;
            declared_mime: string;
            expected_bytes: number;
            expected_sha256: string | null;
            storage_class: 'private_sync' | 'hosted_pub';
            state: string;
          }
        | undefined;

      if (!upload || upload.owner_scope_id !== principal.activeScopeId) {
        throw new UchError('SOURCE_UNAVAILABLE', 'Upload not found', { statusCode: 404 });
      }
      if (upload.state !== 'initiated') {
        throw new UchError('CONFLICT', 'Upload already finalized', { statusCode: 409 });
      }

      const parts = ctx.db
        .prepare(`SELECT part_number, part_path FROM upload_parts WHERE upload_id = ? ORDER BY part_number ASC`)
        .all(id) as Array<{ part_number: number; part_path: string }>;

      const buffers = parts.map((p) => fs.readFileSync(p.part_path));
      const fullBytes = Buffer.concat(buffers);

      if (upload.expected_bytes > 0 && fullBytes.byteLength !== upload.expected_bytes) {
        throw new UchError(
          'INTEGRITY_ERROR',
          `Uploaded byte count (${fullBytes.byteLength}) does not match expected (${upload.expected_bytes})`,
          { statusCode: 422 }
        );
      }

      const actualHash = sha256Hex(fullBytes);
      if (upload.expected_sha256 && actualHash !== upload.expected_sha256) {
        throw new UchError('INTEGRITY_ERROR', 'Checksum mismatch on upload finalization', {
          statusCode: 422,
        });
      }

      const mimeInfo = detectMimeFromBytes(fullBytes, upload.filename);
      const state = mimeInfo.potentiallyUnsafe ? 'quarantined' : 'ready';
      const now = nowIso();

      // Tenant-scoped deduplication (IN-12)
      let blob = ctx.db
        .prepare(
          `SELECT id, object_key FROM blobs
           WHERE owner_scope_id = ? AND storage_class = ? AND encryption_mode = 'server_at_rest' AND hash_sha256 = ?`
        )
        .get(principal.activeScopeId, upload.storage_class, actualHash) as
        | { id: string; object_key: string }
        | undefined;

      let blobId: string;
      if (blob) {
        blobId = blob.id;
        ctx.db.prepare(`UPDATE blobs SET reference_count = reference_count + 1 WHERE id = ?`).run(blobId);
      } else {
        blobId = opaqueId('blb');
        const objectKey = `${blobId}_${sanitizeFilename(upload.filename)}`;
        writeBlobBytes(ctx, upload.storage_class, objectKey, fullBytes);
        ctx.db
          .prepare(
            `INSERT INTO blobs (id, owner_scope_id, storage_class, object_key, bytes, hash_sha256, encryption_mode, integrity_state, reference_count, created_at)
             VALUES (?, ?, ?, ?, ?, ?, 'server_at_rest', ?, 1, ?)`
          )
          .run(
            blobId,
            principal.activeScopeId,
            upload.storage_class,
            objectKey,
            fullBytes.byteLength,
            actualHash,
            mimeInfo.potentiallyUnsafe ? 'quarantined' : 'verified',
            now
          );
      }

      const objectId = opaqueId('cnt');
      const versionId = opaqueId('ver');
      const title = body.title ?? upload.filename;

      ctx.db
        .prepare(
          `INSERT INTO content_objects (id, owner_scope_id, logical_type, title, original_version_id, current_private_version_id, state, tags_json, revision, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)`
        )
        .run(
          objectId,
          principal.activeScopeId,
          mimeInfo.logicalType,
          title,
          versionId,
          versionId,
          state,
          JSON.stringify(body.tags ?? []),
          now,
          now
        );

      ctx.db
        .prepare(
          `INSERT INTO content_versions (id, object_id, owner_scope_id, parent_version_ids, blob_id, mime, bytes, content_hash, metadata_json, representation_kind, signature_status, encryption_status, created_by, created_at)
           VALUES (?, ?, ?, '[]', ?, ?, ?, ?, ?, 'original', 'unsigned', 'server_at_rest', ?, ?)`
        )
        .run(
          versionId,
          objectId,
          principal.activeScopeId,
          blobId,
          mimeInfo.detectedMime,
          fullBytes.byteLength,
          actualHash,
          JSON.stringify({
            extension_mismatch: mimeInfo.extensionMismatch,
            mismatch_notes: mimeInfo.notes,
            original_filename: upload.filename,
          }),
          principal.accountId,
          now
        );

      ctx.db.prepare(`UPDATE uploads SET state = 'finalized' WHERE id = ?`).run(id);
      for (const p of parts) {
        if (fs.existsSync(p.part_path)) fs.unlinkSync(p.part_path);
      }

      return {
        status: 200,
        body: {
          object: {
            id: objectId,
            logical_type: mimeInfo.logicalType,
            title,
            state,
            original_version_id: versionId,
            current_private_version_id: versionId,
            mime: mimeInfo.detectedMime,
            bytes: fullBytes.byteLength,
            hash_sha256: actualHash,
            extension_mismatch: mimeInfo.extensionMismatch,
          },
        },
      };
    });
  });

  // Direct text/clip import convenience route
  const createTextSchema = z.object({
    title: z.string().min(1).max(200),
    text: z.string().min(1).max(2_000_000),
    logical_type: z.enum(['text', 'rich_text', 'url', 'table']).default('text'),
    mime: z.string().default('text/plain'),
    tags: z.array(z.string().max(40)).default([]),
    force_include_sensitive: z.boolean().default(false),
  });

  app.post('/v1/content/text', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = createTextSchema.parse(req.body);

    const secretScan = detectSensitiveContent(body.text);
    if (secretScan.hasSensitiveContent && !body.force_include_sensitive) {
      throw new UchError(
        'PERMISSION_DENIED',
        `Detected sensitive pattern (${secretScan.findings.map((f) => f.kind).join(', ')}); suppressed from persistence by default (IN-03).`,
        {
          statusCode: 422,
          remediation: 'Confirm explicit force_include_sensitive if you intentionally want to store this.',
        }
      );
    }

    const bytes = Buffer.from(body.text, 'utf8');
    const hash = sha256Hex(bytes);
    const now = nowIso();
    const blobId = opaqueId('blb');
    const objectKey = `${blobId}_clip.txt`;
    writeBlobBytes(ctx, 'private_sync', objectKey, bytes);

    ctx.db
      .prepare(
        `INSERT INTO blobs (id, owner_scope_id, storage_class, object_key, bytes, hash_sha256, encryption_mode, integrity_state, reference_count, created_at)
         VALUES (?, ?, 'private_sync', ?, ?, ?, 'server_at_rest', 'verified', 1, ?)`
      )
      .run(blobId, principal.activeScopeId, objectKey, bytes.byteLength, hash, now);

    const objectId = opaqueId('cnt');
    const versionId = opaqueId('ver');
    ctx.db
      .prepare(
        `INSERT INTO content_objects (id, owner_scope_id, logical_type, title, original_version_id, current_private_version_id, state, tags_json, revision, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, 'ready', ?, 1, ?, ?)`
      )
      .run(objectId, principal.activeScopeId, body.logical_type, body.title, versionId, versionId, JSON.stringify(body.tags), now, now);

    ctx.db
      .prepare(
        `INSERT INTO content_versions (id, object_id, owner_scope_id, parent_version_ids, blob_id, mime, bytes, content_hash, representation_kind, created_by, created_at)
         VALUES (?, ?, ?, '[]', ?, ?, ?, ?, 'original', ?, ?)`
      )
      .run(versionId, objectId, principal.activeScopeId, blobId, body.mime, bytes.byteLength, hash, principal.accountId, now);

    reply.code(201);
    return {
      id: objectId,
      version_id: versionId,
      title: body.title,
      logical_type: body.logical_type,
      mime: body.mime,
      bytes: bytes.byteLength,
      hash_sha256: hash,
      state: 'ready',
    };
  });

  // Explicit URL import with SSRF guard (IN-09, NFR-18)
  app.post('/v1/content/url-import', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = z.object({ url: z.string().url(), title: z.string().optional(), fetch_metadata: z.boolean().default(false) }).parse(req.body);
    const validated = await validateExternalUrlForFetch(body.url);

    let title = body.title ?? validated.hostname;
    if (body.fetch_metadata) {
      const resp = await fetch(validated.toString(), {
        method: 'GET',
        redirect: 'manual',
        signal: AbortSignal.timeout(4000),
      });
      if (resp.status >= 300 && resp.status < 400) {
        const loc = resp.headers.get('location');
        if (loc) await validateExternalUrlForFetch(new URL(loc, validated).toString());
      }
      if (resp.ok) {
        const html = (await resp.text()).slice(0, 65_536);
        const m = html.match(/<title[^>]*>([^<]{1,120})<\/title>/i);
        if (m) title = m[1].trim();
      }
    }

    const bytes = Buffer.from(validated.toString(), 'utf8');
    const hash = sha256Hex(bytes);
    const now = nowIso();
    const blobId = opaqueId('blb');
    const key = `${blobId}_url.txt`;
    writeBlobBytes(ctx, 'private_sync', key, bytes);

    ctx.db
      .prepare(
        `INSERT INTO blobs (id, owner_scope_id, storage_class, object_key, bytes, hash_sha256, encryption_mode, integrity_state, reference_count, created_at)
         VALUES (?, ?, 'private_sync', ?, ?, ?, 'server_at_rest', 'verified', 1, ?)`
      )
      .run(blobId, principal.activeScopeId, key, bytes.byteLength, hash, now);

    const objectId = opaqueId('cnt');
    const versionId = opaqueId('ver');
    ctx.db
      .prepare(
        `INSERT INTO content_objects (id, owner_scope_id, logical_type, title, original_version_id, current_private_version_id, state, revision, created_at, updated_at)
         VALUES (?, ?, 'url', ?, ?, ?, 'ready', 1, ?, ?)`
      )
      .run(objectId, principal.activeScopeId, title, versionId, versionId, now, now);

    ctx.db
      .prepare(
        `INSERT INTO content_versions (id, object_id, owner_scope_id, parent_version_ids, blob_id, mime, bytes, content_hash, representation_kind, created_by, created_at)
         VALUES (?, ?, ?, '[]', ?, 'text/uri-list', ?, ?, 'original', ?, ?)`
      )
      .run(versionId, objectId, principal.activeScopeId, blobId, bytes.byteLength, hash, principal.accountId, now);

    reply.code(201);
    return { id: objectId, version_id: versionId, title, url: validated.toString(), logical_type: 'url' };
  });

  app.get('/v1/content', async (req) => {
    const principal = requireAuth(ctx, req);
    const query = req.query as { type?: string; state?: string; q?: string; pinned?: string };
    const rows = ctx.db
      .prepare(
        `SELECT o.id, o.logical_type, o.title, o.state, o.is_pinned, o.is_favorite, o.tags_json, o.revision,
                o.original_version_id, o.current_private_version_id, o.created_at, o.updated_at,
                v.mime, v.bytes, v.content_hash, v.metadata_json
         FROM content_objects o
         LEFT JOIN content_versions v ON v.id = o.current_private_version_id
         WHERE o.owner_scope_id = ? AND o.state != 'deleted'
         ORDER BY o.is_pinned DESC, o.updated_at DESC`
      )
      .all(principal.activeScopeId) as Array<Record<string, unknown>>;

    const filtered = rows.filter((r) => {
      if (query.type && r.logical_type !== query.type) return false;
      if (query.state && r.state !== query.state) return false;
      if (!query.state && r.state === 'trashed') return false;
      if (query.pinned === 'true' && r.is_pinned !== 1) return false;
      if (query.q) {
        const needle = query.q.toLowerCase();
        const hay = `${String(r.title)} ${String(r.tags_json)}`.toLowerCase();
        if (!hay.includes(needle)) return false;
      }
      return true;
    });

    return { items: filtered };
  });

  app.get('/v1/content/:id', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const row = ctx.db
      .prepare(
        `SELECT o.*, v.mime, v.bytes, v.content_hash, v.metadata_json
         FROM content_objects o
         LEFT JOIN content_versions v ON v.id = o.current_private_version_id
         WHERE o.id = ? AND o.owner_scope_id = ? AND o.state != 'deleted'`
      )
      .get(id, principal.activeScopeId);
    if (!row) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Content object not found', { statusCode: 404 });
    }
    return { item: row };
  });

  app.get('/v1/content/:id/blob', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const { version_id } = req.query as { version_id?: string };

    const obj = ctx.db
      .prepare(`SELECT current_private_version_id, title FROM content_objects WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as { current_private_version_id: string; title: string } | undefined;
    if (!obj) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Content object not found', { statusCode: 404 });
    }
    const verId = version_id ?? obj.current_private_version_id;
    const ver = ctx.db
      .prepare(
        `SELECT v.mime, b.storage_class, b.object_key
         FROM content_versions v
         JOIN blobs b ON b.id = v.blob_id
         WHERE v.id = ? AND v.object_id = ?`
      )
      .get(verId, id) as { mime: string; storage_class: 'private_sync' | 'hosted_pub' | 'temp_job'; object_key: string } | undefined;

    if (!ver) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Version blob not found', { statusCode: 404 });
    }
    const bytes = readBlobBytes(ctx, ver.storage_class, ver.object_key);
    reply.header('Content-Type', ver.mime);
    reply.header('X-Content-Type-Options', 'nosniff');
    return reply.send(Buffer.from(bytes));
  });

  app.patch('/v1/content/:id', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const body = z
      .object({
        title: z.string().min(1).max(200).optional(),
        tags: z.array(z.string().max(40)).optional(),
        is_pinned: z.boolean().optional(),
        is_favorite: z.boolean().optional(),
        restore: z.boolean().optional(),
      })
      .parse(req.body);

    const existing = ctx.db
      .prepare(`SELECT * FROM content_objects WHERE id = ? AND owner_scope_id = ? AND state != 'deleted'`)
      .get(id, principal.activeScopeId) as { revision: number; state: string } | undefined;
    if (!existing) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Content object not found', { statusCode: 404 });
    }

    const ifMatch = req.headers['if-match'];
    if (ifMatch !== undefined && Number(ifMatch) !== existing.revision) {
      throw new UchError('CONFLICT', 'Object revision conflict; refresh before updating', {
        statusCode: 409,
      });
    }

    const nextRev = existing.revision + 1;
    const nextState = body.restore && existing.state === 'trashed' ? 'ready' : existing.state;
    const now = nowIso();

    ctx.db
      .prepare(
        `UPDATE content_objects
         SET title = COALESCE(?, title),
             tags_json = COALESCE(?, tags_json),
             is_pinned = COALESCE(?, is_pinned),
             is_favorite = COALESCE(?, is_favorite),
             state = ?,
             revision = ?,
             updated_at = ?
         WHERE id = ? AND owner_scope_id = ?`
      )
      .run(
        body.title ?? null,
        body.tags ? JSON.stringify(body.tags) : null,
        body.is_pinned !== undefined ? (body.is_pinned ? 1 : 0) : null,
        body.is_favorite !== undefined ? (body.is_favorite ? 1 : 0) : null,
        nextState,
        nextRev,
        now,
        id,
        principal.activeScopeId
      );

    return { id, revision: nextRev, state: nextState };
  });

  app.delete('/v1/content/:id', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const { permanent, keep_shares } = req.query as { permanent?: string; keep_shares?: string };
    const now = nowIso();

    const obj = ctx.db
      .prepare(`SELECT id, state FROM content_objects WHERE id = ? AND owner_scope_id = ? AND state != 'deleted'`)
      .get(id, principal.activeScopeId) as { id: string; state: string } | undefined;
    if (!obj) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Content object not found', { statusCode: 404 });
    }

    // LIB-11 / LIB-12: Default to revoking dependent shares unless explicitly preserved
    if (keep_shares !== 'true') {
      const shares = ctx.db
        .prepare(`SELECT id, source_object_ids_json FROM shares WHERE owner_scope_id = ? AND status = 'active'`)
        .all(principal.activeScopeId) as Array<{ id: string; source_object_ids_json: string }>;
      for (const s of shares) {
        const ids = JSON.parse(s.source_object_ids_json) as string[];
        if (ids.includes(id)) {
          ctx.db.prepare(`UPDATE shares SET status = 'revoked', updated_at = ? WHERE id = ?`).run(now, s.id);
        }
      }
    }

    if (permanent === 'true') {
      const versions = ctx.db
        .prepare(`SELECT blob_id FROM content_versions WHERE object_id = ?`)
        .all(id) as Array<{ blob_id: string | null }>;
      ctx.db
        .prepare(`UPDATE content_objects SET state = 'deleted', updated_at = ? WHERE id = ?`)
        .run(now, id);

      for (const v of versions) {
        if (!v.blob_id) continue;
        ctx.db.prepare(`UPDATE blobs SET reference_count = MAX(0, reference_count - 1) WHERE id = ?`).run(v.blob_id);
        const blob = ctx.db
          .prepare(`SELECT storage_class, object_key, reference_count FROM blobs WHERE id = ?`)
          .get(v.blob_id) as { storage_class: 'private_sync' | 'hosted_pub' | 'temp_job'; object_key: string; reference_count: number } | undefined;
        if (blob && blob.reference_count === 0) {
          deleteBlobBytes(ctx, blob.storage_class, blob.object_key);
          ctx.db.prepare(`UPDATE blobs SET integrity_state = 'deleted' WHERE id = ?`).run(v.blob_id);
        }
      }
      return { id, state: 'deleted' };
    }

    ctx.db
      .prepare(`UPDATE content_objects SET state = 'trashed', trashed_at = ?, updated_at = ? WHERE id = ?`)
      .run(now, now, id);
    return { id, state: 'trashed' };
  });

  app.get('/v1/content/:id/versions', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const versions = ctx.db
      .prepare(
        `SELECT id, object_id, parent_version_ids, mime, bytes, content_hash, metadata_json, representation_kind, signature_status, params_json, created_at
         FROM content_versions WHERE object_id = ? AND owner_scope_id = ? ORDER BY created_at ASC`
      )
      .all(id, principal.activeScopeId);
    return { versions };
  });

  // Collections (COL-01..COL-08)
  app.get('/v1/collections', async (req) => {
    const principal = requireAuth(ctx, req);
    const rows = ctx.db
      .prepare(`SELECT * FROM collections WHERE owner_scope_id = ? ORDER BY updated_at DESC`)
      .all(principal.activeScopeId);
    return { collections: rows };
  });

  const collectionItemInput = z.object({
    item_kind: z.enum(['content', 'note', 'separator', 'external_url']),
    object_id: z.string().optional(),
    version_id: z.string().optional(),
    variant_policy: z.enum(['pinned_version', 'follow_latest']).default('pinned_version'),
    note_sanitized: z.string().max(10_000).optional(),
    external_url: z.string().url().optional(),
  });

  app.post('/v1/collections', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = z
      .object({
        title: z.string().min(1).max(200),
        description: z.string().max(2000).optional(),
        is_template: z.boolean().default(false),
        items: z.array(collectionItemInput).default([]),
      })
      .parse(req.body);

    const colId = opaqueId('col');
    const now = nowIso();
    ctx.db
      .prepare(
        `INSERT INTO collections (id, owner_scope_id, title, description, draft_revision, is_template, created_by, created_at, updated_at)
         VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?)`
      )
      .run(colId, principal.activeScopeId, body.title, body.description ?? null, body.is_template ? 1 : 0, principal.accountId, now, now);

    body.items.forEach((item, index) => {
      ctx.db
        .prepare(
          `INSERT INTO collection_items (id, collection_id, item_kind, object_id, version_id, variant_policy, sort_order, note_sanitized, external_url, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
        )
        .run(
          opaqueId('cit'),
          colId,
          item.item_kind,
          item.object_id ?? null,
          item.version_id ?? null,
          item.variant_policy,
          index,
          item.note_sanitized ?? null,
          item.external_url ?? null,
          now
        );
    });

    reply.code(201);
    return { id: colId, title: body.title, draft_revision: 1 };
  });

  app.patch('/v1/collections/:id', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const body = z
      .object({
        title: z.string().min(1).max(200).optional(),
        description: z.string().max(2000).optional(),
        items: z.array(collectionItemInput).optional(),
      })
      .parse(req.body);

    const col = ctx.db
      .prepare(`SELECT * FROM collections WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as { draft_revision: number } | undefined;
    if (!col) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Collection not found', { statusCode: 404 });
    }
    const ifMatch = req.headers['if-match'];
    if (ifMatch !== undefined && Number(ifMatch) !== col.draft_revision) {
      throw new UchError('CONFLICT', 'Collection draft revision conflict', { statusCode: 409 });
    }

    const nextRev = col.draft_revision + 1;
    const now = nowIso();
    ctx.db
      .prepare(
        `UPDATE collections SET title = COALESCE(?, title), description = COALESCE(?, description), draft_revision = ?, updated_at = ? WHERE id = ?`
      )
      .run(body.title ?? null, body.description ?? null, nextRev, now, id);

    if (body.items) {
      ctx.db.prepare(`DELETE FROM collection_items WHERE collection_id = ?`).run(id);
      body.items.forEach((item, index) => {
        ctx.db
          .prepare(
            `INSERT INTO collection_items (id, collection_id, item_kind, object_id, version_id, variant_policy, sort_order, note_sanitized, external_url, created_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
          )
          .run(
            opaqueId('cit'),
            id,
            item.item_kind,
            item.object_id ?? null,
            item.version_id ?? null,
            item.variant_policy,
            index,
            item.note_sanitized ?? null,
            item.external_url ?? null,
            now
          );
      });
    }

    return { id, draft_revision: nextRev };
  });

  app.post('/v1/collections/:id/revisions', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const col = ctx.db
      .prepare(`SELECT * FROM collections WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as { id: string; title: string; description: string | null } | undefined;
    if (!col) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Collection not found', { statusCode: 404 });
    }

    const items = ctx.db
      .prepare(
        `SELECT ci.*, o.title as object_title, o.current_private_version_id, v.mime, v.bytes, v.content_hash
         FROM collection_items ci
         LEFT JOIN content_objects o ON o.id = ci.object_id
         LEFT JOIN content_versions v ON v.id = COALESCE(ci.version_id, o.current_private_version_id)
         WHERE ci.collection_id = ? ORDER BY ci.sort_order ASC`
      )
      .all(id);

    const lastRev = ctx.db
      .prepare(`SELECT MAX(revision_number) as max_rev FROM collection_revisions WHERE collection_id = ?`)
      .get(id) as { max_rev: number | null };
    const revNum = (lastRev.max_rev ?? 0) + 1;
    const revId = opaqueId('crev');
    const manifest = { title: col.title, description: col.description, items };

    ctx.db
      .prepare(
        `INSERT INTO collection_revisions (id, collection_id, revision_number, manifest_json, created_by, created_at)
         VALUES (?, ?, ?, ?, ?, ?)`
      )
      .run(revId, id, revNum, JSON.stringify(manifest), principal.accountId, nowIso());

    reply.code(201);
    return { id: revId, collection_id: id, revision_number: revNum, manifest };
  });

  app.get('/v1/collections/:id/manifest', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const col = ctx.db
      .prepare(`SELECT * FROM collections WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as { id: string; title: string; description: string | null; draft_revision: number } | undefined;
    if (!col) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Collection not found', { statusCode: 404 });
    }
    const items = ctx.db
      .prepare(
        `SELECT ci.*, o.title as object_title, v.mime, v.bytes, v.content_hash
         FROM collection_items ci
         LEFT JOIN content_objects o ON o.id = ci.object_id
         LEFT JOIN content_versions v ON v.id = COALESCE(ci.version_id, o.current_private_version_id)
         WHERE ci.collection_id = ? ORDER BY ci.sort_order ASC`
      )
      .all(id);
    return { collection: col, items };
  });
}

async function resolveRawBodyBytes(body: unknown): Promise<Uint8Array> {
  if (Buffer.isBuffer(body)) return body;
  if (body instanceof Uint8Array) return body;
  if (typeof body === 'string') return Buffer.from(body, 'utf8');
  if (body && typeof body === 'object' && 'data_b64' in body) {
    return Buffer.from(String((body as { data_b64: string }).data_b64), 'base64');
  }
  return Buffer.from(JSON.stringify(body ?? {}), 'utf8');
}
