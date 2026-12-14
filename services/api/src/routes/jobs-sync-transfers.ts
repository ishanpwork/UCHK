import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import {
  createSafeZip,
  DEFAULT_DESTINATION_PROFILES,
  extractPdfPages,
  mergePdfs,
  opaqueId,
  optimizePdfStructure,
  parseTableInput,
  resolveCapabilities,
  tableToCsv,
  tableToJson,
  transformText,
  UchError,
  type TextTransformOp,
} from '@uch/core';
import { randomToken, sha256Hex } from '@uch/core/node';
import { readBlobBytes, type ServerContext, writeBlobBytes } from '../db.js';
import { nowIso, requireAuth, withIdempotency } from '../auth-helpers.js';

export function registerJobSyncAndTransferRoutes(app: FastifyInstance, ctx: ServerContext): void {
  app.get('/v1/capabilities', async (req) => {
    const { mime, surface } = req.query as { mime?: string; surface?: 'web' | 'api' | 'desktop' | 'android' };
    return {
      version: '2026-12-14.1',
      destination_profiles: DEFAULT_DESTINATION_PROFILES,
      ...(mime ? { operations: resolveCapabilities(mime, surface ?? 'web') } : {}),
    };
  });

  const createJobSchema = z.object({
    inputs: z.array(z.object({ version_id: z.string() })).min(1),
    operation: z.enum([
      'pdf_optimize',
      'pdf_merge',
      'pdf_extract',
      'zip_bundle',
      'text_normalize',
      'table_to_csv',
      'table_to_json',
    ]),
    parameters: z.record(z.unknown()).default({}),
    execution: z.enum(['local_or_confirmed_cloud', 'cloud_confirmed']).default('cloud_confirmed'),
    idempotency_key: z.string().min(4),
  });

  app.post('/v1/jobs', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = createJobSchema.parse(req.body);

    const existingJob = ctx.db
      .prepare(`SELECT * FROM processing_jobs WHERE owner_scope_id = ? AND idempotency_key = ?`)
      .get(principal.activeScopeId, body.idempotency_key) as Record<string, unknown> | undefined;

    if (existingJob) {
      reply.code(200);
      return {
        id: existingJob.id,
        state: existingJob.state,
        operation: existingJob.operation,
        output_ids: JSON.parse(String(existingJob.output_ids_json)),
        warning_code: existingJob.warning_code,
        error_code: existingJob.error_code,
      };
    }

    // Reserve compute units atomically (TR-27, PAY-05)
    const ent = ctx.db
      .prepare(`SELECT quota_limits_json FROM entitlements WHERE owner_scope_id = ?`)
      .get(principal.accountScopeId) as { quota_limits_json: string } | undefined;
    const limits = ent ? (JSON.parse(ent.quota_limits_json) as { cloud_compute_units: number }) : { cloud_compute_units: 50 };
    const usedRow = ctx.db
      .prepare(
        `SELECT COALESCE(SUM(units), 0) as total FROM usage_ledger WHERE owner_scope_id = ? AND meter = 'cloud_compute_units'`
      )
      .get(principal.accountScopeId) as { total: number };
    const reservedRow = ctx.db
      .prepare(
        `SELECT COALESCE(SUM(reserved_units), 0) as total FROM usage_reservations WHERE owner_scope_id = ? AND meter = 'cloud_compute_units' AND state = 'reserved'`
      )
      .get(principal.accountScopeId) as { total: number };

    if (usedRow.total + reservedRow.total + 1 > limits.cloud_compute_units) {
      throw new UchError('QUOTA_EXCEEDED', 'Cloud compute unit quota exceeded', { statusCode: 402 });
    }

    const now = nowIso();
    const reservationId = opaqueId('res');
    ctx.db
      .prepare(
        `INSERT INTO usage_reservations (id, owner_scope_id, meter, reserved_units, idempotency_ref, state, expires_at, created_at)
         VALUES (?, ?, 'cloud_compute_units', 1, ?, 'reserved', ?, ?)`
      )
      .run(
        reservationId,
        principal.accountScopeId,
        `job_${body.idempotency_key}`,
        new Date(Date.now() + 3600_000).toISOString(),
        now
      );

    // Load authorized input versions
    const loadedInputs = body.inputs.map((inp) => {
      const ver = ctx.db
        .prepare(
          `SELECT v.*, b.storage_class, b.object_key, o.title as object_title
           FROM content_versions v
           JOIN content_objects o ON o.id = v.object_id
           JOIN blobs b ON b.id = v.blob_id
           WHERE v.id = ? AND v.owner_scope_id = ?`
        )
        .get(inp.version_id, principal.activeScopeId) as
        | {
            id: string;
            object_id: string;
            mime: string;
            bytes: number;
            storage_class: 'private_sync' | 'hosted_pub' | 'temp_job';
            object_key: string;
            object_title: string;
          }
        | undefined;
      if (!ver) {
        throw new UchError('SOURCE_UNAVAILABLE', `Input version not found: ${inp.version_id}`, {
          statusCode: 404,
        });
      }
      return {
        ...ver,
        data: readBlobBytes(ctx, ver.storage_class, ver.object_key),
      };
    });

    const jobId = opaqueId('job');
    let outBytes: Uint8Array;
    let outMime: string;
    let outTitle: string;
    let warningCode: string | null = null;
    let extraMeta: Record<string, unknown> = {};

    try {
      if (body.operation === 'pdf_optimize') {
        const res = await optimizePdfStructure(loadedInputs[0].data, {
          targetBytes: typeof body.parameters.target_bytes === 'number' ? body.parameters.target_bytes : undefined,
          stripMetadata: Boolean(body.parameters.strip_metadata),
          allowInvalidateSignature: Boolean(body.parameters.allow_invalidate_signature),
        });
        outBytes = res.bytes;
        outMime = 'application/pdf';
        outTitle = `${loadedInputs[0].object_title} (optimized)`;
        if (!res.targetMet) warningCode = 'TARGET_SIZE_UNREACHABLE';
        extraMeta = { pageCount: res.pageCount, targetMet: res.targetMet, warnings: res.warnings };
      } else if (body.operation === 'pdf_merge') {
        const res = await mergePdfs(
          loadedInputs.map((i) => i.data),
          { allowInvalidateSignature: Boolean(body.parameters.allow_invalidate_signature) }
        );
        outBytes = res.bytes;
        outMime = 'application/pdf';
        outTitle = 'Merged PDF';
        extraMeta = { pageCount: res.pageCount, warnings: res.warnings };
      } else if (body.operation === 'pdf_extract') {
        const pages = Array.isArray(body.parameters.pages)
          ? (body.parameters.pages as number[])
          : [0];
        const rotate = (body.parameters.rotate_degrees as 0 | 90 | 180 | 270 | undefined) ?? 0;
        const res = await extractPdfPages(loadedInputs[0].data, pages, {
          rotateDegrees: rotate,
          allowInvalidateSignature: Boolean(body.parameters.allow_invalidate_signature),
        });
        outBytes = res.bytes;
        outMime = 'application/pdf';
        outTitle = `${loadedInputs[0].object_title} (extracted)`;
        extraMeta = { pageCount: res.pageCount, warnings: res.warnings };
      } else if (body.operation === 'zip_bundle') {
        const zipped = createSafeZip(
          loadedInputs.map((i) => ({ name: i.object_title, data: i.data }))
        );
        outBytes = zipped.bytes;
        outMime = 'application/zip';
        outTitle = 'Packaged Archive.zip';
        extraMeta = { manifest: zipped.manifest };
      } else if (body.operation === 'text_normalize') {
        const text = new TextDecoder().decode(loadedInputs[0].data);
        const op = (body.parameters.mode as TextTransformOp | undefined) ?? 'normalize_whitespace';
        const res = transformText(text, op);
        outBytes = new TextEncoder().encode(res.output);
        outMime = 'text/plain';
        outTitle = `${loadedInputs[0].object_title} (formatted)`;
      } else {
        const raw = new TextDecoder().decode(loadedInputs[0].data);
        const parsed = parseTableInput(raw);
        if (body.operation === 'table_to_json') {
          outBytes = new TextEncoder().encode(JSON.stringify(tableToJson(parsed), null, 2));
          outMime = 'application/json';
          outTitle = `${loadedInputs[0].object_title}.json`;
        } else {
          outBytes = new TextEncoder().encode(tableToCsv(parsed, { neutralizeFormulas: true }));
          outMime = 'text/csv';
          outTitle = `${loadedInputs[0].object_title}.csv`;
        }
      }
    } catch (err) {
      // Release uncommitted reservation on failed job (Sec. 13.2)
      ctx.db
        .prepare(`UPDATE usage_reservations SET state = 'released' WHERE id = ?`)
        .run(reservationId);
      throw err;
    }

    // Store non-destructive derived ContentVersion (TR-02)
    const outHash = sha256Hex(outBytes);
    const outBlobId = opaqueId('blb');
    const outKey = `${outBlobId}_derived`;
    writeBlobBytes(ctx, 'private_sync', outKey, outBytes);

    ctx.db
      .prepare(
        `INSERT INTO blobs (id, owner_scope_id, storage_class, object_key, bytes, hash_sha256, encryption_mode, integrity_state, reference_count, created_at)
         VALUES (?, ?, 'private_sync', ?, ?, ?, 'server_at_rest', 'verified', 1, ?)`
      )
      .run(outBlobId, principal.activeScopeId, outKey, outBytes.byteLength, outHash, now);

    const outVersionId = opaqueId('ver');
    const targetObjectId = loadedInputs[0].object_id;
    ctx.db
      .prepare(
        `INSERT INTO content_versions (id, object_id, owner_scope_id, parent_version_ids, blob_id, mime, bytes, content_hash, metadata_json, representation_kind, params_json, created_by, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'derived', ?, ?, ?)`
      )
      .run(
        outVersionId,
        targetObjectId,
        principal.activeScopeId,
        JSON.stringify(loadedInputs.map((i) => i.id)),
        outBlobId,
        outMime,
        outBytes.byteLength,
        outHash,
        JSON.stringify({ ...extraMeta, derived_title: outTitle }),
        JSON.stringify(body.parameters),
        principal.accountId,
        now
      );

    ctx.db
      .prepare(
        `INSERT INTO processing_jobs (id, owner_scope_id, principal_id, idempotency_key, inputs_json, operation, params_json, engine_version, execution_mode, state, progress_pct, reservation_id, output_ids_json, warning_code, created_at, completed_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, 'uch-core-0.1.0', 'cloud', 'succeeded', 100, ?, ?, ?, ?, ?)`
      )
      .run(
        jobId,
        principal.activeScopeId,
        principal.accountId,
        body.idempotency_key,
        JSON.stringify(body.inputs),
        body.operation,
        JSON.stringify(body.parameters),
        reservationId,
        JSON.stringify([outVersionId]),
        warningCode,
        now,
        now
      );

    ctx.db
      .prepare(`UPDATE usage_reservations SET state = 'committed' WHERE id = ?`)
      .run(reservationId);
    ctx.db
      .prepare(
        `INSERT INTO usage_ledger (id, owner_scope_id, reservation_id, meter, units, price_version, idempotency_ref, created_at)
         VALUES (?, ?, ?, 'cloud_compute_units', 1, '2026-12', ?, ?)`
      )
      .run(opaqueId('ulg'), principal.accountScopeId, reservationId, `job_${jobId}`, now);

    reply.code(202);
    return {
      id: jobId,
      state: 'succeeded',
      operation: body.operation,
      output_ids: [outVersionId],
      object_id: targetObjectId,
      output_bytes: outBytes.byteLength,
      output_mime: outMime,
      warning_code: warningCode,
      metadata: extraMeta,
    };
  });

  app.get('/v1/jobs/:id', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const job = ctx.db
      .prepare(`SELECT * FROM processing_jobs WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as Record<string, unknown> | undefined;
    if (!job) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Job not found', { statusCode: 404 });
    }
    return {
      ...job,
      output_ids: JSON.parse(String(job.output_ids_json)),
    };
  });

  app.post('/v1/jobs/:id/cancel', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const job = ctx.db
      .prepare(`SELECT state, reservation_id FROM processing_jobs WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as { state: string; reservation_id: string | null } | undefined;
    if (!job) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Job not found', { statusCode: 404 });
    }
    if (job.state === 'succeeded' || job.state === 'failed') {
      return { id, state: job.state };
    }
    ctx.db.prepare(`UPDATE processing_jobs SET state = 'cancelled' WHERE id = ?`).run(id);
    if (job.reservation_id) {
      ctx.db.prepare(`UPDATE usage_reservations SET state = 'released' WHERE id = ?`).run(job.reservation_id);
    }
    return { id, state: 'cancelled' };
  });

  app.get('/v1/jobs/:id/outputs', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const job = ctx.db
      .prepare(`SELECT output_ids_json FROM processing_jobs WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as { output_ids_json: string } | undefined;
    if (!job) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Job not found', { statusCode: 404 });
    }
    const outputIds = JSON.parse(job.output_ids_json) as string[];
    const outputs = outputIds.map((vid) =>
      ctx.db
        .prepare(`SELECT id, object_id, mime, bytes, content_hash, metadata_json, created_at FROM content_versions WHERE id = ?`)
        .get(vid)
    );
    return { outputs };
  });

  // Sync delta endpoints (SY-04, SY-06)
  app.get('/v1/sync/delta', async (req) => {
    const principal = requireAuth(ctx, req);
    const { cursor } = req.query as { cursor?: string };
    const afterSeq = Number(cursor ?? 0);
    const mutations = ctx.db
      .prepare(
        `SELECT sequence, id, device_id, object_id, operation, base_revision, payload_enc, tombstone, created_at
         FROM sync_mutations WHERE scope_id = ? AND sequence > ? ORDER BY sequence ASC LIMIT 200`
      )
      .all(principal.activeScopeId, afterSeq) as Array<{ sequence: number }>;
    const nextCursor = mutations.length > 0 ? mutations[mutations.length - 1].sequence : afterSeq;
    return { mutations, next_cursor: nextCursor };
  });

  app.post('/v1/sync/mutations', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = z
      .object({
        device_id: z.string(),
        mutations: z.array(
          z.object({
            id: z.string(),
            object_id: z.string(),
            operation: z.enum(['upsert', 'tombstone', 'restore', 'tag_patch', 'collection_patch']),
            base_revision: z.number().int(),
            tombstone: z.boolean().default(false),
            payload_enc_b64: z.string().nullable().optional(),
          })
        ),
      })
      .parse(req.body);

    return withIdempotency(ctx, principal.activeScopeId, 'sync.mutations', req, reply, body, async () => {
      const dev = ctx.db
        .prepare(`SELECT trust_state FROM devices WHERE id = ? AND account_id = ?`)
        .get(body.device_id, principal.accountId) as { trust_state: string } | undefined;
      if (!dev || dev.trust_state !== 'trusted') {
        throw new UchError('REVOKED', 'Device is not trusted for sync', { statusCode: 403 });
      }

      const accepted: string[] = [];
      const conflicts: Array<{ mutation_id: string; reason: string }> = [];
      const now = nowIso();

      for (const m of body.mutations) {
        const existingObj = ctx.db
          .prepare(`SELECT revision, state FROM content_objects WHERE id = ? AND owner_scope_id = ?`)
          .get(m.object_id, principal.activeScopeId) as { revision: number; state: string } | undefined;

        if (existingObj && existingObj.state === 'deleted' && m.operation !== 'restore') {
          conflicts.push({ mutation_id: m.id, reason: 'Deletion tombstone wins against stale update (SY-06)' });
          continue;
        }
        if (existingObj && m.base_revision < existingObj.revision) {
          conflicts.push({ mutation_id: m.id, reason: `Revision ${m.base_revision} behind server ${existingObj.revision}` });
          continue;
        }

        ctx.db
          .prepare(
            `INSERT OR IGNORE INTO sync_mutations (id, scope_id, device_id, object_id, operation, base_revision, payload_enc, tombstone, created_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`
          )
          .run(
            m.id,
            principal.activeScopeId,
            body.device_id,
            m.object_id,
            m.operation,
            m.base_revision,
            m.payload_enc_b64 ?? null,
            m.tombstone ? 1 : 0,
            now
          );
        accepted.push(m.id);
      }

      return { status: 200, body: { accepted, conflicts } };
    });
  });

  app.post('/v1/sync/ack', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = z.object({ device_id: z.string(), cursor: z.number().int().min(0) }).parse(req.body);
    ctx.db
      .prepare(`UPDATE devices SET sync_cursor = ?, last_seen_at = ? WHERE id = ? AND account_id = ?`)
      .run(body.cursor, nowIso(), body.device_id, principal.accountId);
    reply.code(204);
    return null;
  });

  // Device & One-Time Code Transfers (OUT-05, OUT-06, E2E-26)
  app.post('/v1/transfers', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = z
      .object({
        object_id: z.string(),
        target_device_id: z.string().optional(),
        channel: z.enum(['enrolled_relay', 'one_time_code']).default('one_time_code'),
        ttl_minutes: z.number().int().min(1).max(60).default(15),
      })
      .parse(req.body);

    const obj = ctx.db
      .prepare(
        `SELECT o.id, o.title, v.id as version_id, v.mime, v.bytes, v.content_hash
         FROM content_objects o
         JOIN content_versions v ON v.id = o.current_private_version_id
         WHERE o.id = ? AND o.owner_scope_id = ? AND o.state = 'ready'`
      )
      .get(body.object_id, principal.activeScopeId) as
      | { id: string; title: string; version_id: string; mime: string; bytes: number; content_hash: string }
      | undefined;

    if (!obj) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Content object not available for transfer', {
        statusCode: 404,
      });
    }

    const transferId = opaqueId('trf');
    const pairingCode = body.channel === 'one_time_code' ? randomToken(16) : null;
    const expiresAt = new Date(Date.now() + body.ttl_minutes * 60_000).toISOString();

    ctx.db
      .prepare(
        `INSERT INTO transfers (id, sender_account_id, target_device_id, pairing_code_hash, manifest_json, channel, state, bytes, integrity_hash, expires_at, created_at)
         VALUES (?, ?, ?, ?, ?, ?, 'awaiting_acceptance', ?, ?, ?, ?)`
      )
      .run(
        transferId,
        principal.accountId,
        body.target_device_id ?? null,
        pairingCode ? sha256Hex(pairingCode) : null,
        JSON.stringify({ object_id: obj.id, version_id: obj.version_id, title: obj.title, mime: obj.mime }),
        body.channel,
        obj.bytes,
        obj.content_hash,
        expiresAt,
        nowIso()
      );

    reply.code(201);
    return {
      id: transferId,
      state: 'awaiting_acceptance',
      channel: body.channel,
      pairing_code: pairingCode,
      integrity_hash: obj.content_hash,
      bytes: obj.bytes,
      expires_at: expiresAt,
    };
  });

  app.get('/v1/transfers/:id', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const trf = ctx.db
      .prepare(`SELECT id, channel, state, bytes, integrity_hash, manifest_json, expires_at, created_at FROM transfers WHERE id = ? AND sender_account_id = ?`)
      .get(id, principal.accountId);
    if (!trf) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Transfer not found', { statusCode: 404 });
    }
    return trf;
  });

  // Accept one-time code transfer (non-enrolled receiver presents pairing_code)
  app.post('/v1/transfers/claim', async (req) => {
    const body = z.object({ pairing_code: z.string().min(8) }).parse(req.body);
    const codeHash = sha256Hex(body.pairing_code);
    const trf = ctx.db
      .prepare(`SELECT * FROM transfers WHERE pairing_code_hash = ?`)
      .get(codeHash) as
      | {
          id: string;
          sender_account_id: string;
          manifest_json: string;
          state: string;
          bytes: number;
          integrity_hash: string;
          expires_at: string;
        }
      | undefined;

    if (!trf) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Transfer code invalid', { statusCode: 404 });
    }
    if (trf.state !== 'awaiting_acceptance') {
      throw new UchError('CONFLICT', `Transfer already ${trf.state}; one-time code cannot be reused`, {
        statusCode: 409,
      });
    }
    if (trf.expires_at <= nowIso()) {
      ctx.db.prepare(`UPDATE transfers SET state = 'expired' WHERE id = ?`).run(trf.id);
      throw new UchError('EXPIRED', 'Transfer code has expired', { statusCode: 410 });
    }

    const manifest = JSON.parse(trf.manifest_json) as { version_id: string; title: string; mime: string };
    const ver = ctx.db
      .prepare(
        `SELECT b.storage_class, b.object_key FROM content_versions v JOIN blobs b ON b.id = v.blob_id WHERE v.id = ?`
      )
      .get(manifest.version_id) as { storage_class: 'private_sync' | 'hosted_pub' | 'temp_job'; object_key: string };

    const bytes = readBlobBytes(ctx, ver.storage_class, ver.object_key);
    ctx.db.prepare(`UPDATE transfers SET state = 'received' WHERE id = ?`).run(trf.id);

    return {
      transfer_id: trf.id,
      state: 'received',
      title: manifest.title,
      mime: manifest.mime,
      bytes: trf.bytes,
      integrity_hash: trf.integrity_hash,
      data_b64: Buffer.from(bytes).toString('base64'),
    };
  });

  app.post('/v1/transfers/:id/cancel', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const res = ctx.db
      .prepare(
        `UPDATE transfers SET state = 'cancelled' WHERE id = ? AND sender_account_id = ? AND state = 'awaiting_acceptance'`
      )
      .run(id, principal.accountId);
    if (res.changes === 0) {
      throw new UchError('CONFLICT', 'Transfer cannot be cancelled', { statusCode: 409 });
    }
    return { id, state: 'cancelled' };
  });
}
