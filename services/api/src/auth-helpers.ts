import type { FastifyReply, FastifyRequest } from 'fastify';
import { opaqueId, UchError } from '@uch/core';
import { sha256Hex } from '@uch/core/node';
import type { ServerContext } from './db.js';

export interface AuthPrincipal {
  accountId: string;
  accountScopeId: string;
  activeScopeId: string;
  deviceId: string | null;
  authKind: 'session' | 'api_key';
  scopes: string[];
}

export function nowIso(): string {
  return new Date().toISOString();
}

export function requireAuth(ctx: ServerContext, req: FastifyRequest): AuthPrincipal {
  const header = req.headers.authorization;
  if (!header?.startsWith('Bearer ')) {
    throw new UchError('AUTH_REQUIRED', 'Authentication required', { statusCode: 401 });
  }
  const rawToken = header.slice(7).trim();
  const tokenHash = sha256Hex(rawToken);
  const now = nowIso();

  if (rawToken.startsWith('uch_key_')) {
    const keyRow = ctx.db
      .prepare(
        `SELECT id, owner_scope_id, created_by, scopes_json, revoked_at
         FROM api_keys WHERE secret_hash = ?`
      )
      .get(tokenHash) as
      | { id: string; owner_scope_id: string; created_by: string; scopes_json: string; revoked_at: string | null }
      | undefined;

    if (!keyRow || keyRow.revoked_at) {
      throw new UchError('REVOKED', 'API key is invalid or revoked', { statusCode: 401 });
    }
    ctx.db.prepare(`UPDATE api_keys SET last_used_at = ? WHERE id = ?`).run(now, keyRow.id);
    const acc = ctx.db
      .prepare(`SELECT scope_id FROM accounts WHERE id = ?`)
      .get(keyRow.created_by) as { scope_id: string };
    return {
      accountId: keyRow.created_by,
      accountScopeId: acc.scope_id,
      activeScopeId: keyRow.owner_scope_id,
      deviceId: null,
      authKind: 'api_key',
      scopes: JSON.parse(keyRow.scopes_json) as string[],
    };
  }

  const session = ctx.db
    .prepare(
      `SELECT s.id, s.principal_id, s.device_id, s.expires_at, s.revoked_at, a.scope_id, a.status
       FROM sessions s
       JOIN accounts a ON a.id = s.principal_id
       WHERE s.token_hash = ?`
    )
    .get(tokenHash) as
    | {
        id: string;
        principal_id: string;
        device_id: string | null;
        expires_at: string;
        revoked_at: string | null;
        scope_id: string;
        status: string;
      }
    | undefined;

  if (!session || session.revoked_at || session.status !== 'active') {
    throw new UchError('REVOKED', 'Session is invalid or revoked', { statusCode: 401 });
  }
  if (session.expires_at <= now) {
    throw new UchError('EXPIRED', 'Session has expired', { statusCode: 401 });
  }

  // Optional workspace context header with strict membership verification (NFR-11, WS-02)
  const requestedScope = req.headers['x-uch-scope'] as string | undefined;
  let activeScopeId = session.scope_id;
  if (requestedScope && requestedScope !== session.scope_id) {
    const member = ctx.db
      .prepare(
        `SELECT wm.role FROM workspaces w
         JOIN workspace_memberships wm ON wm.workspace_id = w.id
         WHERE w.scope_id = ? AND wm.account_id = ? AND wm.status = 'active'`
      )
      .get(requestedScope, session.principal_id) as { role: string } | undefined;
    if (!member) {
      throw new UchError('PERMISSION_DENIED', 'Not authorized for requested workspace scope', {
        statusCode: 403,
      });
    }
    activeScopeId = requestedScope;
  }

  return {
    accountId: session.principal_id,
    accountScopeId: session.scope_id,
    activeScopeId,
    deviceId: session.device_id,
    authKind: 'session',
    scopes: ['*'],
  };
}

export function assertWorkspaceRole(
  ctx: ServerContext,
  workspaceId: string,
  accountId: string,
  allowedRoles: Array<'owner' | 'admin' | 'editor' | 'viewer'>
): { role: string; scopeId: string } {
  const row = ctx.db
    .prepare(
      `SELECT w.scope_id, wm.role FROM workspaces w
       JOIN workspace_memberships wm ON wm.workspace_id = w.id
       WHERE w.id = ? AND wm.account_id = ? AND wm.status = 'active'`
    )
    .get(workspaceId, accountId) as { scope_id: string; role: string } | undefined;

  if (!row) {
    throw new UchError('PERMISSION_DENIED', 'Workspace not accessible', { statusCode: 403 });
  }
  if (!allowedRoles.includes(row.role as 'owner' | 'admin' | 'editor' | 'viewer')) {
    throw new UchError('PERMISSION_DENIED', `Role ${row.role} cannot perform this action`, {
      statusCode: 403,
    });
  }
  return { role: row.role, scopeId: row.scope_id };
}

export async function withIdempotency<T>(
  ctx: ServerContext,
  scopeId: string,
  actionKey: string,
  req: FastifyRequest,
  reply: FastifyReply,
  bodyForHash: unknown,
  handler: () => Promise<{ status: number; body: T }>
): Promise<T> {
  const key = req.headers['idempotency-key'];
  if (!key || typeof key !== 'string') {
    const res = await handler();
    reply.code(res.status);
    return res.body;
  }

  const reqHash = sha256Hex(JSON.stringify(bodyForHash ?? {}));
  const existing = ctx.db
    .prepare(
      `SELECT request_hash, response_status, response_body FROM idempotency_records
       WHERE scope_id = ? AND action_key = ? AND idempotency_key = ?`
    )
    .get(scopeId, actionKey, key) as
    | { request_hash: string; response_status: number; response_body: string }
    | undefined;

  if (existing) {
    if (existing.request_hash !== reqHash) {
      throw new UchError(
        'CONFLICT',
        'Idempotency-Key reused with different request parameters',
        { statusCode: 409 }
      );
    }
    reply.code(existing.response_status);
    return JSON.parse(existing.response_body) as T;
  }

  const result = await handler();
  const expiresAt = new Date(Date.now() + 24 * 3600 * 1000).toISOString();
  ctx.db
    .prepare(
      `INSERT INTO idempotency_records (scope_id, action_key, idempotency_key, request_hash, response_status, response_body, expires_at)
       VALUES (?, ?, ?, ?, ?, ?, ?)`
    )
    .run(scopeId, actionKey, key, reqHash, result.status, JSON.stringify(result.body), expiresAt);

  reply.code(result.status);
  return result.body;
}

export function recordAudit(
  ctx: ServerContext,
  scopeId: string,
  actorId: string,
  actorType: 'account' | 'api_key' | 'moderator' | 'system',
  action: string,
  objectRef: string,
  outcome: 'allowed' | 'denied' | 'failed',
  metadata: Record<string, unknown> = {}
): void {
  ctx.db
    .prepare(
      `INSERT INTO audit_events (id, scope_id, actor_id, actor_type, action, object_ref, outcome, metadata_json, created_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`
    )
    .run(
      opaqueId('aud'),
      scopeId,
      actorId,
      actorType,
      action,
      objectRef,
      outcome,
      JSON.stringify(metadata),
      nowIso()
    );
}
