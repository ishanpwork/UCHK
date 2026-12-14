import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { opaqueId, UchError } from '@uch/core';
import { generateDeviceKeypair, randomToken, sha256Hex } from '@uch/core/node';
import type { ServerContext } from '../db.js';
import { nowIso, requireAuth, withIdempotency } from '../auth-helpers.js';

export function registerAuthAndDeviceRoutes(app: FastifyInstance, ctx: ServerContext): void {
  const sessionBody = z.object({
    email: z.string().email(),
    display_name: z.string().min(1).max(80).optional(),
    device_name: z.string().min(1).max(80).default('Web Browser'),
    platform: z.enum(['web', 'extension', 'macos', 'windows', 'android', 'ios']).default('web'),
  });

  app.post('/v1/auth/session', async (req, reply) => {
    const body = sessionBody.parse(req.body);
    const email = body.email.toLowerCase().trim();
    const now = nowIso();

    let account = ctx.db
      .prepare(`SELECT id, scope_id, email, display_name, status FROM accounts WHERE email = ?`)
      .get(email) as
      | { id: string; scope_id: string; email: string; display_name: string; status: string }
      | undefined;

    if (!account) {
      const accountId = opaqueId('acc');
      const scopeId = opaqueId('scp');
      const displayName = body.display_name ?? email.split('@')[0];

      ctx.db
        .prepare(`INSERT INTO tenant_scopes (id, scope_type, created_at) VALUES (?, 'account', ?)`)
        .run(scopeId, now);
      ctx.db
        .prepare(
          `INSERT INTO accounts (id, scope_id, email, display_name, status, created_at, updated_at)
           VALUES (?, ?, ?, ?, 'active', ?, ?)`
        )
        .run(accountId, scopeId, email, displayName, now, now);

      // Default free entitlement (PAY-01)
      ctx.db
        .prepare(
          `INSERT INTO entitlements (id, owner_scope_id, plan_code, feature_grants_json, quota_limits_json, updated_at)
           VALUES (?, ?, 'free', ?, ?, ?)`
        )
        .run(
          opaqueId('ent'),
          scopeId,
          JSON.stringify({ local_tools: true, hosted_shares: true, max_share_days: 30 }),
          JSON.stringify({
            storage_bytes: 500 * 1024 * 1024, // 500 MiB free hosted quota
            cloud_compute_units: 50,
            egress_bytes: 2 * 1024 * 1024 * 1024,
          }),
          now
        );

      account = { id: accountId, scope_id: scopeId, email, display_name: displayName, status: 'active' };
    } else if (account.status !== 'active') {
      throw new UchError('PERMISSION_DENIED', 'Account is not active', { statusCode: 403 });
    }

    const deviceId = opaqueId('dev');
    const keys = generateDeviceKeypair();
    ctx.db
      .prepare(
        `INSERT INTO devices (id, account_id, device_name, platform, app_version, public_key, trust_state, last_seen_at, created_at)
         VALUES (?, ?, ?, ?, '0.1.0', ?, 'trusted', ?, ?)`
      )
      .run(deviceId, account.id, body.device_name, body.platform, keys.publicKeyPem, now, now);

    const rawToken = `uch_ses_${randomToken(24)}`;
    const sessionId = opaqueId('ses');
    const expiresAt = new Date(Date.now() + 7 * 24 * 3600 * 1000).toISOString();
    ctx.db
      .prepare(
        `INSERT INTO sessions (id, principal_id, device_id, token_hash, expires_at, created_at)
         VALUES (?, ?, ?, ?, ?, ?)`
      )
      .run(sessionId, account.id, deviceId, sha256Hex(rawToken), expiresAt, now);

    reply.code(200);
    return {
      session_token: rawToken,
      expires_at: expiresAt,
      account: {
        id: account.id,
        scope_id: account.scope_id,
        email: account.email,
        display_name: account.display_name,
      },
      device: { id: deviceId, device_name: body.device_name, platform: body.platform },
    };
  });

  app.post('/v1/auth/logout', async (req) => {
    const principal = requireAuth(ctx, req);
    const header = req.headers.authorization?.slice(7).trim() ?? '';
    ctx.db
      .prepare(`UPDATE sessions SET revoked_at = ? WHERE token_hash = ? AND principal_id = ?`)
      .run(nowIso(), sha256Hex(header), principal.accountId);
    return { ok: true };
  });

  app.get('/v1/devices', async (req) => {
    const principal = requireAuth(ctx, req);
    const rows = ctx.db
      .prepare(
        `SELECT id, device_name, platform, app_version, public_key, trust_state, last_seen_at, sync_cursor, created_at, revoked_at
         FROM devices WHERE account_id = ? ORDER BY created_at DESC`
      )
      .all(principal.accountId);
    return { devices: rows };
  });

  app.post('/v1/devices/pair/challenge', async (req) => {
    const principal = requireAuth(ctx, req);
    const challenge = `pair_${randomToken(18)}`;
    const expiresAt = new Date(Date.now() + 5 * 60 * 1000).toISOString();
    ctx.db
      .prepare(
        `INSERT INTO device_pairing_challenges (id, account_id, challenge_hash, expires_at, created_at)
         VALUES (?, ?, ?, ?, ?)`
      )
      .run(opaqueId('pch'), principal.accountId, sha256Hex(challenge), expiresAt, nowIso());
    return { challenge_token: challenge, expires_at: expiresAt };
  });

  const pairBody = z.object({
    challenge_token: z.string().min(10),
    device_name: z.string().min(1).max(80),
    platform: z.enum(['web', 'extension', 'macos', 'windows', 'android', 'ios']),
    public_key: z.string().min(10).optional(),
  });

  app.post('/v1/devices/pair', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = pairBody.parse(req.body);
    return withIdempotency(ctx, principal.accountScopeId, 'devices.pair', req, reply, body, async () => {
      const challengeHash = sha256Hex(body.challenge_token);
      const row = ctx.db
        .prepare(
          `SELECT id, account_id, expires_at, consumed_at FROM device_pairing_challenges
           WHERE challenge_hash = ?`
        )
        .get(challengeHash) as
        | { id: string; account_id: string; expires_at: string; consumed_at: string | null }
        | undefined;

      const now = nowIso();
      if (!row || row.account_id !== principal.accountId) {
        throw new UchError('PERMISSION_DENIED', 'Invalid pairing challenge', { statusCode: 403 });
      }
      if (row.consumed_at) {
        throw new UchError('CONFLICT', 'Pairing challenge has already been consumed', {
          statusCode: 409,
        });
      }
      if (row.expires_at <= now) {
        throw new UchError('EXPIRED', 'Pairing challenge has expired', { statusCode: 410 });
      }

      ctx.db
        .prepare(`UPDATE device_pairing_challenges SET consumed_at = ? WHERE id = ?`)
        .run(now, row.id);

      const deviceId = opaqueId('dev');
      const pub = body.public_key ?? generateDeviceKeypair().publicKeyPem;
      ctx.db
        .prepare(
          `INSERT INTO devices (id, account_id, device_name, platform, app_version, public_key, trust_state, last_seen_at, created_at)
           VALUES (?, ?, ?, ?, '0.1.0', ?, 'trusted', ?, ?)`
        )
        .run(deviceId, principal.accountId, body.device_name, body.platform, pub, now, now);

      return {
        status: 201,
        body: { id: deviceId, device_name: body.device_name, platform: body.platform, trust_state: 'trusted' },
      };
    });
  });

  app.delete('/v1/devices/:id', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const now = nowIso();
    const res = ctx.db
      .prepare(
        `UPDATE devices SET trust_state = 'revoked', revoked_at = ?
         WHERE id = ? AND account_id = ?`
      )
      .run(now, id, principal.accountId);
    if (res.changes === 0) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Device not found', { statusCode: 404 });
    }
    ctx.db
      .prepare(`UPDATE sessions SET revoked_at = ? WHERE device_id = ? AND principal_id = ?`)
      .run(now, id, principal.accountId);
    reply.code(204);
    return null;
  });

  app.get('/v1/account/export', async (req) => {
    const principal = requireAuth(ctx, req);
    const account = ctx.db
      .prepare(`SELECT id, scope_id, email, display_name, locale, created_at FROM accounts WHERE id = ?`)
      .get(principal.accountId);
    const objects = ctx.db
      .prepare(`SELECT * FROM content_objects WHERE owner_scope_id = ? AND state != 'deleted'`)
      .all(principal.accountScopeId);
    const versions = ctx.db
      .prepare(
        `SELECT id, object_id, parent_version_ids, mime, bytes, content_hash, representation_kind, signature_status, created_at
         FROM content_versions WHERE owner_scope_id = ?`
      )
      .all(principal.accountScopeId);
    const collections = ctx.db
      .prepare(`SELECT id, title, description, draft_revision, created_at FROM collections WHERE owner_scope_id = ?`)
      .all(principal.accountScopeId);

    return {
      exported_at: nowIso(),
      account,
      objects,
      versions,
      collections,
      note: 'Share secrets, credentials, and raw session tokens are excluded per LIB-16.',
    };
  });

  app.post('/v1/account/deletion', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const now = nowIso();
    ctx.db
      .prepare(`UPDATE shares SET status = 'revoked', updated_at = ? WHERE owner_scope_id = ?`)
      .run(now, principal.accountScopeId);
    ctx.db
      .prepare(`UPDATE sessions SET revoked_at = ? WHERE principal_id = ?`)
      .run(now, principal.accountId);
    ctx.db
      .prepare(`UPDATE content_objects SET state = 'deleted', updated_at = ? WHERE owner_scope_id = ?`)
      .run(now, principal.accountScopeId);
    ctx.db
      .prepare(`UPDATE accounts SET status = 'deleted', deletion_state = 'completed', updated_at = ? WHERE id = ?`)
      .run(now, principal.accountId);

    reply.code(202);
    return {
      deletion_state: 'completed',
      revoked_shares_and_sessions: true,
      backup_exception_notice:
        'Active records, shares, and sessions are revoked immediately; encrypted backups expire within 24 hours per NFR-23/NFR-27.',
    };
  });
}
