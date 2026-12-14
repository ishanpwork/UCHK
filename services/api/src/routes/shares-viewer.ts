import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { generateShareQrSvg, opaqueId, sanitizeFilename, UchError } from '@uch/core';
import { hashPassword, hmacSha256Hex, randomToken, sha256Hex, verifyPassword } from '@uch/core/node';
import { readBlobBytes, type ServerContext, writeBlobBytes } from '../db.js';
import { nowIso, requireAuth, withIdempotency } from '../auth-helpers.js';

interface HostedManifestItem {
  item_id: string;
  item_kind: 'content' | 'note' | 'separator' | 'external_url';
  title: string;
  mime?: string;
  bytes?: number;
  content_hash?: string;
  hosted_blob_id?: string;
  note_sanitized?: string;
  external_url?: string;
}

export function registerSharesAndViewerRoutes(app: FastifyInstance, ctx: ServerContext): void {
  const createShareSchema = z.object({
    share_type: z.enum(['single_item', 'collection', 'text_paste']).default('single_item'),
    title: z.string().min(1).max(200),
    object_ids: z.array(z.string()).default([]),
    collection_id: z.string().optional(),
    is_live_updatable: z.boolean().default(false),
    mode: z
      .enum(['anyone_with_link', 'password_gated', 'verified_recipients', 'workspace_only', 'disabled'])
      .default('anyone_with_link'),
    password: z.string().min(4).max(128).optional(),
    download_allowed: z.boolean().default(true),
    expires_at: z.string().datetime().nullable().optional(),
    max_views: z.number().int().positive().nullable().optional(),
    max_downloads: z.number().int().positive().nullable().optional(),
    branding: z
      .object({
        accent_color: z.string().optional(),
        description: z.string().max(500).optional(),
        show_attribution: z.boolean().default(true),
      })
      .default({ show_attribution: true }),
  });

  app.get('/v1/shares', async (req) => {
    const principal = requireAuth(ctx, req);
    const rows = ctx.db
      .prepare(
        `SELECT s.*, p.mode, p.download_allowed, p.max_views, p.max_downloads
         FROM shares s
         JOIN share_policies p ON p.id = s.policy_id
         WHERE s.owner_scope_id = ? AND s.status != 'deleted'
         ORDER BY s.updated_at DESC`
      )
      .all(principal.activeScopeId) as Array<Record<string, unknown>>;

    return {
      shares: rows.map((s) => ({
        ...s,
        viewer_url: `${ctx.viewerOrigin}/s/${String(s.raw_token_preview)}`,
      })),
    };
  });

  app.post('/v1/shares', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = createShareSchema.parse(req.body);
    return withIdempotency(ctx, principal.activeScopeId, 'shares.create', req, reply, body, async () => {
      if (body.mode === 'password_gated' && !body.password) {
        throw new UchError('PROCESSING_FAILED', 'Password is required for password_gated share', {
          statusCode: 400,
        });
      }

      const policyId = opaqueId('pol');
      const now = nowIso();
      ctx.db
        .prepare(
          `INSERT INTO share_policies (id, mode, password_hash, download_allowed, expires_at, max_views, max_downloads, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?)`
        )
        .run(
          policyId,
          body.mode,
          body.password ? hashPassword(body.password) : null,
          body.download_allowed ? 1 : 0,
          body.expires_at ?? null,
          body.max_views ?? null,
          body.max_downloads ?? null,
          now
        );

      const rawToken = randomToken(18);
      const shareId = opaqueId('shr');
      ctx.db
        .prepare(
          `INSERT INTO shares (id, owner_scope_id, created_by, token_hash, raw_token_preview, share_type, title, status, is_live_updatable, policy_id, branding_json, source_object_ids_json, collection_id, expires_at, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, 'draft', ?, ?, ?, ?, ?, ?, ?, ?)`
        )
        .run(
          shareId,
          principal.activeScopeId,
          principal.accountId,
          sha256Hex(rawToken),
          rawToken,
          body.share_type,
          body.title,
          body.is_live_updatable ? 1 : 0,
          policyId,
          JSON.stringify(body.branding),
          JSON.stringify(body.object_ids),
          body.collection_id ?? null,
          body.expires_at ?? null,
          now,
          now
        );

      return {
        status: 201,
        body: {
          id: shareId,
          status: 'draft',
          share_token: rawToken,
          viewer_url: `${ctx.viewerOrigin}/s/${rawToken}`,
        },
      };
    });
  });

  // Atomically publish or update share revision (SH-07, SY-11, NFR-16)
  app.post('/v1/shares/:id/publish', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const body = z
      .object({
        object_ids: z.array(z.string()).optional(),
        version_overrides: z.record(z.string()).optional(),
      })
      .parse(req.body ?? {});

    const share = ctx.db
      .prepare(`SELECT * FROM shares WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as
      | {
          id: string;
          title: string;
          status: string;
          collection_id: string | null;
          source_object_ids_json: string;
          raw_token_preview: string;
        }
      | undefined;

    if (!share) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }
    if (share.status === 'revoked' || share.status === 'quarantined') {
      throw new UchError('REVOKED', `Cannot publish a ${share.status} share`, { statusCode: 409 });
    }

    const now = nowIso();
    const manifestItems: HostedManifestItem[] = [];
    const sourceObjectIds = new Set<string>(body.object_ids ?? (JSON.parse(share.source_object_ids_json) as string[]));

    const publishObject = (objectId: string, explicitVersionId?: string, displayTitle?: string) => {
      const obj = ctx.db
        .prepare(`SELECT id, title, state, current_private_version_id FROM content_objects WHERE id = ? AND owner_scope_id = ?`)
        .get(objectId, principal.activeScopeId) as
        | { id: string; title: string; state: string; current_private_version_id: string }
        | undefined;
      if (!obj || obj.state === 'deleted' || obj.state === 'trashed') {
        throw new UchError('SOURCE_UNAVAILABLE', `Object unavailable for publication: ${objectId}`, {
          statusCode: 404,
        });
      }
      if (obj.state === 'quarantined') {
        throw new UchError(
          'QUARANTINED',
          `Object "${obj.title}" is quarantined (potentially unsafe) and cannot be published (NFR-16)`,
          { statusCode: 422 }
        );
      }
      const verId = explicitVersionId ?? obj.current_private_version_id;
      const ver = ctx.db
        .prepare(
          `SELECT v.id, v.mime, v.bytes, v.content_hash, b.storage_class, b.object_key
           FROM content_versions v
           JOIN blobs b ON b.id = v.blob_id
           WHERE v.id = ? AND v.object_id = ?`
        )
        .get(verId, obj.id) as
        | {
            id: string;
            mime: string;
            bytes: number;
            content_hash: string;
            storage_class: 'private_sync' | 'hosted_pub' | 'temp_job';
            object_key: string;
          }
        | undefined;
      if (!ver) {
        throw new UchError('SOURCE_UNAVAILABLE', 'Selected version not found', { statusCode: 404 });
      }

      // Copy explicitly into separate hosted_pub domain (Sec. 11.3, SY-11)
      const bytes = readBlobBytes(ctx, ver.storage_class, ver.object_key);
      const hostedBlobId = opaqueId('hblb');
      const hostedKey = `${hostedBlobId}_${sanitizeFilename(obj.title)}`;
      writeBlobBytes(ctx, 'hosted_pub', hostedKey, bytes);
      ctx.db
        .prepare(
          `INSERT INTO blobs (id, owner_scope_id, storage_class, object_key, bytes, hash_sha256, encryption_mode, integrity_state, reference_count, created_at)
           VALUES (?, ?, 'hosted_pub', ?, ?, ?, 'server_at_rest', 'verified', 1, ?)`
        )
        .run(hostedBlobId, principal.activeScopeId, hostedKey, bytes.byteLength, ver.content_hash, now);

      manifestItems.push({
        item_id: ver.id,
        item_kind: 'content',
        title: displayTitle ?? obj.title,
        mime: ver.mime,
        bytes: ver.bytes,
        content_hash: ver.content_hash,
        hosted_blob_id: hostedBlobId,
      });
    };

    if (share.collection_id) {
      const cItems = ctx.db
        .prepare(`SELECT * FROM collection_items WHERE collection_id = ? ORDER BY sort_order ASC`)
        .all(share.collection_id) as Array<{
          id: string;
          item_kind: 'content' | 'note' | 'separator' | 'external_url';
          object_id: string | null;
          version_id: string | null;
          note_sanitized: string | null;
          external_url: string | null;
        }>;
      for (const ci of cItems) {
        if (ci.item_kind === 'content' && ci.object_id) {
          sourceObjectIds.add(ci.object_id);
          publishObject(ci.object_id, body.version_overrides?.[ci.object_id] ?? ci.version_id ?? undefined);
        } else {
          manifestItems.push({
            item_id: ci.id,
            item_kind: ci.item_kind,
            title: ci.note_sanitized ?? ci.external_url ?? 'Section',
            note_sanitized: ci.note_sanitized ?? undefined,
            external_url: ci.external_url ?? undefined,
          });
        }
      }
    } else {
      for (const oid of sourceObjectIds) {
        publishObject(oid, body.version_overrides?.[oid]);
      }
    }

    if (manifestItems.length === 0) {
      throw new UchError('PROCESSING_FAILED', 'Cannot publish an empty share', { statusCode: 400 });
    }

    const lastRev = ctx.db
      .prepare(`SELECT MAX(revision_number) as max_rev FROM share_revisions WHERE share_id = ?`)
      .get(id) as { max_rev: number | null };
    const revNum = (lastRev.max_rev ?? 0) + 1;
    const revId = opaqueId('srev');

    ctx.db
      .prepare(
        `INSERT INTO share_revisions (id, share_id, revision_number, manifest_json, published_by, published_at)
         VALUES (?, ?, ?, ?, ?, ?)`
      )
      .run(revId, id, revNum, JSON.stringify({ items: manifestItems }), principal.accountId, now);

    ctx.db
      .prepare(
        `UPDATE shares
         SET status = 'active',
             published_revision_id = ?,
             source_object_ids_json = ?,
             updated_at = ?
         WHERE id = ?`
      )
      .run(revId, JSON.stringify(Array.from(sourceObjectIds)), now, id);

    return {
      share_id: id,
      status: 'active',
      published_revision_id: revId,
      revision_number: revNum,
      viewer_url: `${ctx.viewerOrigin}/s/${share.raw_token_preview}`,
      manifest: manifestItems,
    };
  });

  app.patch('/v1/shares/:id/policy', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const body = z
      .object({
        mode: z
          .enum(['anyone_with_link', 'password_gated', 'verified_recipients', 'workspace_only', 'disabled'])
          .optional(),
        password: z.string().min(4).max(128).optional(),
        download_allowed: z.boolean().optional(),
        expires_at: z.string().datetime().nullable().optional(),
        max_views: z.number().int().positive().nullable().optional(),
        max_downloads: z.number().int().positive().nullable().optional(),
      })
      .parse(req.body);

    const share = ctx.db
      .prepare(`SELECT policy_id, policy_version FROM shares WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as { policy_id: string; policy_version: number } | undefined;
    if (!share) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }

    ctx.db
      .prepare(
        `UPDATE share_policies
         SET mode = COALESCE(?, mode),
             password_hash = COALESCE(?, password_hash),
             download_allowed = COALESCE(?, download_allowed),
             expires_at = COALESCE(?, expires_at),
             max_views = COALESCE(?, max_views),
             max_downloads = COALESCE(?, max_downloads)
         WHERE id = ?`
      )
      .run(
        body.mode ?? null,
        body.password ? hashPassword(body.password) : null,
        body.download_allowed !== undefined ? (body.download_allowed ? 1 : 0) : null,
        body.expires_at !== undefined ? body.expires_at : null,
        body.max_views !== undefined ? body.max_views : null,
        body.max_downloads !== undefined ? body.max_downloads : null,
        share.policy_id
      );

    ctx.db
      .prepare(
        `UPDATE shares SET policy_version = policy_version + 1, expires_at = COALESCE(?, expires_at), updated_at = ? WHERE id = ?`
      )
      .run(body.expires_at !== undefined ? body.expires_at : null, nowIso(), id);

    return { share_id: id, policy_version: share.policy_version + 1 };
  });

  app.post('/v1/shares/:id/revoke', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const now = nowIso();
    const res = ctx.db
      .prepare(`UPDATE shares SET status = 'revoked', updated_at = ? WHERE id = ? AND owner_scope_id = ?`)
      .run(now, id, principal.activeScopeId);
    if (res.changes === 0) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }
    ctx.db.prepare(`UPDATE access_sessions SET revoked_at = ? WHERE share_id = ?`).run(now, id);
    return { share_id: id, status: 'revoked' };
  });

  app.post('/v1/shares/:id/grants', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const body = z
      .object({
        recipient_label: z.string().min(1).max(120),
        verified_identity_ref: z.string().optional(),
        otp_code: z.string().min(4).max(32).optional(),
      })
      .parse(req.body);

    const share = ctx.db
      .prepare(`SELECT raw_token_preview FROM shares WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as { raw_token_preview: string } | undefined;
    if (!share) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }

    const grantToken = randomToken(16);
    const grantId = opaqueId('grn');
    const otp = body.otp_code ?? String(Math.floor(100000 + Math.random() * 900000));

    ctx.db
      .prepare(
        `INSERT INTO recipient_grants (id, share_id, scoped_token_hash, recipient_label, verified_identity_ref, otp_hash, status, created_at)
         VALUES (?, ?, ?, ?, ?, ?, 'active', ?)`
      )
      .run(
        grantId,
        id,
        sha256Hex(grantToken),
        body.recipient_label,
        body.verified_identity_ref ?? null,
        hashPassword(otp),
        nowIso()
      );

    reply.code(201);
    return {
      grant_id: grantId,
      recipient_label: body.recipient_label,
      grant_token: grantToken,
      verification_otp: otp,
      recipient_url: `${ctx.viewerOrigin}/s/${share.raw_token_preview}?g=${grantToken}`,
    };
  });

  app.delete('/v1/shares/:id/grants/:grantId', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const { id, grantId } = req.params as { id: string; grantId: string };
    const share = ctx.db
      .prepare(`SELECT id FROM shares WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId);
    if (!share) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }
    ctx.db.prepare(`UPDATE recipient_grants SET status = 'revoked' WHERE id = ? AND share_id = ?`).run(grantId, id);
    ctx.db.prepare(`UPDATE access_sessions SET revoked_at = ? WHERE grant_id = ?`).run(nowIso(), grantId);
    reply.code(204);
    return null;
  });

  app.get('/v1/shares/:id/qr', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const share = ctx.db
      .prepare(`SELECT raw_token_preview FROM shares WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId) as { raw_token_preview: string } | undefined;
    if (!share) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }
    const svg = await generateShareQrSvg(`${ctx.viewerOrigin}/s/${share.raw_token_preview}`);
    reply.header('Content-Type', 'image/svg+xml');
    return reply.send(svg);
  });

  // ============================================================================
  // ISOLATED RECIPIENT VIEWER ROUTES (REC-01..REC-10, SH-02..SH-10, NFR-19..20)
  // ============================================================================

  function loadShareByToken(rawToken: string) {
    const share = ctx.db
      .prepare(
        `SELECT s.*, p.mode, p.password_hash, p.download_allowed, p.expires_at as policy_expires_at,
                p.max_views, p.max_downloads
         FROM shares s
         JOIN share_policies p ON p.id = s.policy_id
         WHERE s.token_hash = ?`
      )
      .get(sha256Hex(rawToken)) as
      | {
          id: string;
          share_type: string;
          title: string;
          status: string;
          published_revision_id: string | null;
          branding_json: string;
          view_count: number;
          download_count: number;
          expires_at: string | null;
          mode: string;
          password_hash: string | null;
          download_allowed: number;
          policy_expires_at: string | null;
          max_views: number | null;
          max_downloads: number | null;
        }
      | undefined;
    return share;
  }

  function validateShareAvailable(share: ReturnType<typeof loadShareByToken>): NonNullable<ReturnType<typeof loadShareByToken>> {
    if (!share || share.status === 'deleted') {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share link not found', { statusCode: 404 });
    }
    if (share.status === 'revoked' || share.mode === 'disabled') {
      throw new UchError('REVOKED', 'This share link has been revoked or disabled', { statusCode: 410 });
    }
    if (share.status === 'quarantined') {
      throw new UchError('QUARANTINED', 'This share is unavailable due to safety review', {
        statusCode: 451,
      });
    }
    if (share.status !== 'active' || !share.published_revision_id) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share is not currently published', { statusCode: 404 });
    }
    const exp = share.policy_expires_at ?? share.expires_at;
    if (exp && exp <= nowIso()) {
      ctx.db.prepare(`UPDATE shares SET status = 'expired' WHERE id = ?`).run(share.id);
      throw new UchError('EXPIRED', 'This share link has expired', { statusCode: 410 });
    }
    return share;
  }

  // Non-leaking access gate check (REC-02)
  app.get('/v1/s/:token', async (req) => {
    const { token } = req.params as { token: string };
    const { g } = req.query as { g?: string };
    const share = validateShareAvailable(loadShareByToken(token));

    if (share.mode === 'anyone_with_link') {
      // Automatically issue scoped view session for public link (REC-01)
      let grantId: string | null = null;
      if (g) {
        const grant = ctx.db
          .prepare(`SELECT id, status FROM recipient_grants WHERE scoped_token_hash = ? AND share_id = ?`)
          .get(sha256Hex(g), share.id) as { id: string; status: string } | undefined;
        if (!grant || grant.status !== 'active') {
          throw new UchError('REVOKED', 'Recipient invitation link has been revoked', { statusCode: 403 });
        }
        grantId = grant.id;
      }
      const accessToken = `vses_${randomToken(24)}`;
      const exp = new Date(Date.now() + 3600_000).toISOString();
      ctx.db
        .prepare(
          `INSERT INTO access_sessions (id, share_id, grant_id, scope, token_hash, expires_at, created_at)
           VALUES (?, ?, ?, 'view', ?, ?, ?)`
        )
        .run(opaqueId('ases'), share.id, grantId, sha256Hex(accessToken), exp, nowIso());

      return {
        gate: 'open',
        access_session_token: accessToken,
        title: share.title,
        branding: JSON.parse(share.branding_json),
      };
    }

    // Protected link: NEVER leak private title or owner identity pre-auth (REC-02)
    return {
      gate: share.mode,
      requires_grant_token: share.mode === 'verified_recipients',
      message: 'Verification is required to view this shared content.',
    };
  });

  app.post('/v1/s/:token/authorize', async (req) => {
    const { token } = req.params as { token: string };
    const share = validateShareAvailable(loadShareByToken(token));
    const body = z
      .object({
        password: z.string().optional(),
        grant_token: z.string().optional(),
        otp_code: z.string().optional(),
      })
      .parse(req.body ?? {});

    let grantId: string | null = null;
    if (share.mode === 'password_gated') {
      if (!body.password || !share.password_hash || !verifyPassword(body.password, share.password_hash)) {
        throw new UchError('AUTH_REQUIRED', 'Incorrect share password', { statusCode: 401 });
      }
    } else if (share.mode === 'verified_recipients') {
      if (!body.grant_token || !body.otp_code) {
        throw new UchError('AUTH_REQUIRED', 'Recipient grant token and verification OTP required', {
          statusCode: 401,
        });
      }
      const grant = ctx.db
        .prepare(`SELECT id, otp_hash, status FROM recipient_grants WHERE scoped_token_hash = ? AND share_id = ?`)
        .get(sha256Hex(body.grant_token), share.id) as
        | { id: string; otp_hash: string; status: string }
        | undefined;
      if (!grant || grant.status !== 'active' || !verifyPassword(body.otp_code, grant.otp_hash)) {
        throw new UchError('AUTH_REQUIRED', 'Invalid or revoked recipient verification', {
          statusCode: 401,
        });
      }
      grantId = grant.id;
    } else if (share.mode === 'workspace_only') {
      const principal = requireAuth(ctx, req);
      const owns = ctx.db
        .prepare(`SELECT id FROM shares WHERE id = ? AND owner_scope_id = ?`)
        .get(share.id, principal.activeScopeId);
      if (!owns) {
        throw new UchError('PERMISSION_DENIED', 'Workspace membership required', { statusCode: 403 });
      }
    }

    const accessToken = `vses_${randomToken(24)}`;
    const exp = new Date(Date.now() + 3600_000).toISOString();
    ctx.db
      .prepare(
        `INSERT INTO access_sessions (id, share_id, grant_id, scope, token_hash, expires_at, created_at)
         VALUES (?, ?, ?, 'view', ?, ?, ?)`
      )
      .run(opaqueId('ases'), share.id, grantId, sha256Hex(accessToken), exp, nowIso());

    return {
      access_session_token: accessToken,
      expires_at: exp,
    };
  });

  function requireViewerSession(req: { headers: Record<string, string | string[] | undefined> }) {
    const auth = req.headers.authorization;
    if (!auth || typeof auth !== 'string' || !auth.startsWith('Bearer ')) {
      throw new UchError('AUTH_REQUIRED', 'Viewer access session required', { statusCode: 401 });
    }
    const token = auth.slice(7).trim();
    const row = ctx.db
      .prepare(
        `SELECT a.*, s.token_hash as share_token_hash, s.status as share_status, s.published_revision_id,
                s.title, s.branding_json, s.expires_at as share_expires_at,
                p.download_allowed, p.expires_at as policy_expires_at, p.max_views, p.max_downloads
         FROM access_sessions a
         JOIN shares s ON s.id = a.share_id
         JOIN share_policies p ON p.id = s.policy_id
         WHERE a.token_hash = ?`
      )
      .get(sha256Hex(token)) as
      | {
          id: string;
          share_id: string;
          grant_id: string | null;
          expires_at: string;
          revoked_at: string | null;
          share_status: string;
          published_revision_id: string;
          title: string;
          branding_json: string;
          share_expires_at: string | null;
          download_allowed: number;
          policy_expires_at: string | null;
          max_views: number | null;
          max_downloads: number | null;
        }
      | undefined;

    const now = nowIso();
    if (!row || row.revoked_at || row.share_status !== 'active') {
      throw new UchError('REVOKED', 'Share access has been revoked', { statusCode: 403 });
    }
    const shareExp = row.policy_expires_at ?? row.share_expires_at;
    if (row.expires_at <= now || (shareExp && shareExp <= now)) {
      throw new UchError('EXPIRED', 'Access session or share has expired', { statusCode: 410 });
    }
    if (row.grant_id) {
      const gr = ctx.db
        .prepare(`SELECT status FROM recipient_grants WHERE id = ?`)
        .get(row.grant_id) as { status: string } | undefined;
      if (!gr || gr.status !== 'active') {
        throw new UchError('REVOKED', 'Recipient grant revoked', { statusCode: 403 });
      }
    }
    return row;
  }

  function signStreamToken(
    sessionId: string,
    shareId: string,
    revisionId: string,
    blobId: string,
    disposition: 'inline' | 'attachment'
  ): string {
    const expEpoch = Math.floor(Date.now() / 1000) + 60; // <= 60s TTL per Sec. 13.1
    const payload = Buffer.from(
      JSON.stringify({ sid: sessionId, sh: shareId, rev: revisionId, blb: blobId, disp: disposition, exp: expEpoch })
    ).toString('base64url');
    const sig = hmacSha256Hex(ctx.signingSecret, payload);
    return `${payload}.${sig}`;
  }

  app.get('/v1/viewer/manifest', async (req) => {
    const session = requireViewerSession(req);
    if (session.max_views !== null) {
      const updated = ctx.db
        .prepare(`UPDATE shares SET view_count = view_count + 1 WHERE id = ? AND view_count < ?`)
        .run(session.share_id, session.max_views);
      if (updated.changes === 0) {
        throw new UchError('QUOTA_EXCEEDED', 'Maximum share view limit reached', { statusCode: 403 });
      }
    } else {
      ctx.db.prepare(`UPDATE shares SET view_count = view_count + 1 WHERE id = ?`).run(session.share_id);
    }

    const rev = ctx.db
      .prepare(`SELECT id, revision_number, manifest_json, published_at FROM share_revisions WHERE id = ?`)
      .get(session.published_revision_id) as {
        id: string;
        revision_number: number;
        manifest_json: string;
        published_at: string;
      };

    const parsed = JSON.parse(rev.manifest_json) as { items: HostedManifestItem[] };
    const items = parsed.items.map((item) => {
      if (item.item_kind !== 'content' || !item.hosted_blob_id) return item;
      const previewToken = signStreamToken(
        session.id,
        session.share_id,
        rev.id,
        item.hosted_blob_id,
        'inline'
      );
      return {
        ...item,
        preview_url: `${ctx.apiOrigin}/v1/viewer/stream?token=${encodeURIComponent(previewToken)}`,
      };
    });

    return {
      share_id: session.share_id,
      title: session.title,
      revision_id: rev.id,
      revision_number: rev.revision_number,
      published_at: rev.published_at,
      download_allowed: session.download_allowed === 1,
      branding: JSON.parse(session.branding_json),
      items,
    };
  });

  app.post('/v1/viewer/download-authorizations', async (req) => {
    const session = requireViewerSession(req);
    if (session.download_allowed !== 1) {
      throw new UchError(
        'PERMISSION_DENIED',
        'Downloads are disabled by the share owner (view-only mode)',
        { statusCode: 403 }
      );
    }

    const body = z.object({ blob_id: z.string() }).parse(req.body);
    const rev = ctx.db
      .prepare(`SELECT manifest_json FROM share_revisions WHERE id = ?`)
      .get(session.published_revision_id) as { manifest_json: string };
    const parsed = JSON.parse(rev.manifest_json) as { items: HostedManifestItem[] };
    const match = parsed.items.find((i) => i.hosted_blob_id === body.blob_id);
    if (!match) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Requested file is not in this published revision', {
        statusCode: 404,
      });
    }

    // Atomic max_downloads cap (SH-10, E2E-18)
    if (session.max_downloads !== null) {
      const updated = ctx.db
        .prepare(`UPDATE shares SET download_count = download_count + 1 WHERE id = ? AND download_count < ?`)
        .run(session.share_id, session.max_downloads);
      if (updated.changes === 0) {
        throw new UchError('QUOTA_EXCEEDED', 'Maximum download limit reached for this share', {
          statusCode: 403,
        });
      }
    } else {
      ctx.db.prepare(`UPDATE shares SET download_count = download_count + 1 WHERE id = ?`).run(session.share_id);
    }

    const dlToken = signStreamToken(
      session.id,
      session.share_id,
      session.published_revision_id,
      body.blob_id,
      'attachment'
    );

    return {
      download_tx_id: opaqueId('dltx'),
      download_url: `${ctx.apiOrigin}/v1/viewer/stream?token=${encodeURIComponent(dlToken)}`,
      expires_in_seconds: 60,
    };
  });

  app.get('/v1/viewer/stream', async (req, reply) => {
    const { token: streamToken } = req.query as { token?: string };
    if (!streamToken) {
      throw new UchError('AUTH_REQUIRED', 'Stream token is required', { statusCode: 401 });
    }
    const [payloadB64, sig] = streamToken.split('.');
    if (!payloadB64 || !sig || hmacSha256Hex(ctx.signingSecret, payloadB64) !== sig) {
      throw new UchError('PERMISSION_DENIED', 'Invalid stream authorization signature', {
        statusCode: 403,
      });
    }
    const payload = JSON.parse(Buffer.from(payloadB64, 'base64url').toString('utf8')) as {
      sid: string;
      sh: string;
      rev: string;
      blb: string;
      disp: 'inline' | 'attachment';
      exp: number;
    };
    if (payload.exp < Math.floor(Date.now() / 1000)) {
      throw new UchError('EXPIRED', 'Short-lived stream token expired (<= 60s TTL)', {
        statusCode: 410,
      });
    }

    // Re-check live revocation (NFR-20)
    const live = ctx.db
      .prepare(
        `SELECT s.status, a.revoked_at, p.download_allowed
         FROM access_sessions a
         JOIN shares s ON s.id = a.share_id
         JOIN share_policies p ON p.id = s.policy_id
         WHERE a.id = ? AND s.id = ?`
      )
      .get(payload.sid, payload.sh) as
      | { status: string; revoked_at: string | null; download_allowed: number }
      | undefined;

    if (!live || live.revoked_at || live.status !== 'active') {
      throw new UchError('REVOKED', 'Share or session was revoked', { statusCode: 403 });
    }
    if (payload.disp === 'attachment' && live.download_allowed !== 1) {
      throw new UchError('PERMISSION_DENIED', 'Downloads disabled', { statusCode: 403 });
    }

    const blob = ctx.db
      .prepare(`SELECT storage_class, object_key FROM blobs WHERE id = ? AND storage_class = 'hosted_pub'`)
      .get(payload.blb) as { storage_class: 'hosted_pub'; object_key: string } | undefined;
    if (!blob) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Hosted blob unavailable', { statusCode: 404 });
    }

    const revRow = ctx.db
      .prepare(`SELECT manifest_json FROM share_revisions WHERE id = ?`)
      .get(payload.rev) as { manifest_json: string } | undefined;
    const items = revRow ? (JSON.parse(revRow.manifest_json) as { items: HostedManifestItem[] }).items : [];
    const meta = items.find((i) => i.hosted_blob_id === payload.blb);
    const mime = meta?.mime ?? 'application/octet-stream';
    const filename = sanitizeFilename(meta?.title ?? 'shared-file');

    const bytes = readBlobBytes(ctx, blob.storage_class, blob.object_key);
    reply.header('X-Content-Type-Options', 'nosniff');
    reply.header('Cache-Control', 'no-store');
    // Force download for HTML/SVG on inline stream or serve safe text/plain to prevent XSS (SH-23, E2E-23)
    const safeMime =
      payload.disp === 'inline' && (mime === 'text/html' || mime === 'image/svg+xml')
        ? 'text/plain; charset=utf-8'
        : mime;
    reply.header('Content-Type', safeMime);
    reply.header(
      'Content-Disposition',
      `${payload.disp}; filename="${filename}"`
    );
    return reply.send(Buffer.from(bytes));
  });
}
