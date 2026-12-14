import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { opaqueId, UchError } from '@uch/core';
import { randomToken, sha256Hex, validateExternalUrlForFetch } from '@uch/core/node';
import type { ServerContext } from '../db.js';
import { assertWorkspaceRole, nowIso, recordAudit, requireAuth } from '../auth-helpers.js';

const BOT_UA_PATTERN =
  /(bot|crawler|spider|slackbot|whatsapp|discordbot|facebookexternalhit|twitterbot|telegrambot|linkedinbot|googlebot|bingpreview|curl|wget)/i;

export function registerAnalyticsBillingAndWorkspaceRoutes(
  app: FastifyInstance,
  ctx: ServerContext
): void {
  // ============================================================================
  // ANALYTICS & ABUSE (AN-01..AN-19, SH-18)
  // ============================================================================

  const eventBodySchema = z.object({
    event_type: z.enum([
      'viewer_request',
      'viewer_open_confirmed',
      'item_previewed',
      'download_started',
      'download_completed_observable',
      'page_visible',
      'media_play',
      'media_progress',
      'media_complete',
    ]),
    share_id: z.string(),
    revision_id: z.string().optional(),
    item_id: z.string().optional(),
    session_pseudonym: z.string().max(120).optional(),
    consent_class: z.enum(['consented', 'essential_only', 'refused']).default('essential_only'),
    is_owner_preview: z.boolean().default(false),
    metrics: z.record(z.unknown()).default({}),
  });

  app.post('/v1/events', async (req, reply) => {
    const body = eventBodySchema.parse(req.body);
    const ua = String(req.headers['user-agent'] ?? '');
    const isBot = BOT_UA_PATTERN.test(ua);

    let trafficClass: 'human_qualified' | 'bot_prefetch' | 'owner_internal' | 'unclassified' =
      'human_qualified';
    if (isBot) trafficClass = 'bot_prefetch';
    else if (body.is_owner_preview) trafficClass = 'owner_internal';
    else if (body.event_type === 'viewer_request') trafficClass = 'unclassified';

    // AN-14 / E2E-17: Never store optional visitor pseudonym when consent refused
    const safePseudonym = body.consent_class === 'consented' ? (body.session_pseudonym ?? null) : null;
    const now = nowIso();

    ctx.db
      .prepare(
        `INSERT INTO engagement_events (id, event_type, share_id, revision_id, item_id, session_pseudonym, recipient_confidence, traffic_class, consent_class, geo_coarse_json, metrics_json, event_at, received_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, '{}', ?, ?, ?)`
      )
      .run(
        opaqueId('evt'),
        body.event_type,
        body.share_id,
        body.revision_id ?? null,
        body.item_id ?? null,
        safePseudonym,
        'anonymous',
        trafficClass,
        body.consent_class,
        JSON.stringify(body.metrics),
        now,
        now
      );

    reply.code(202);
    return { accepted: true, traffic_class: trafficClass };
  });

  app.get('/v1/shares/:id/analytics', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const { revision_id, include_bots } = req.query as { revision_id?: string; include_bots?: string };

    const share = ctx.db
      .prepare(`SELECT id FROM shares WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId);
    if (!share) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }

    const events = ctx.db
      .prepare(`SELECT * FROM engagement_events WHERE share_id = ? ORDER BY event_at DESC`)
      .all(id) as Array<{
      event_type: string;
      revision_id: string | null;
      session_pseudonym: string | null;
      traffic_class: string;
      consent_class: string;
      metrics_json: string;
      event_at: string;
    }>;

    const filtered = events.filter((e) => {
      if (revision_id && e.revision_id !== revision_id) return false;
      if (include_bots !== 'true' && e.traffic_class === 'bot_prefetch') return false;
      return e.traffic_class !== 'owner_internal';
    });

    const visitors = new Set(filtered.map((e) => e.session_pseudonym).filter(Boolean));
    const qualifiedOpens = filtered.filter((e) => e.event_type === 'viewer_open_confirmed').length;
    const previews = filtered.filter((e) => e.event_type === 'item_previewed').length;
    const downloadStarts = filtered.filter((e) => e.event_type === 'download_started').length;
    const downloadCompletions = filtered.filter(
      (e) => e.event_type === 'download_completed_observable'
    ).length;
    const botFilteredCount = events.filter((e) => e.traffic_class === 'bot_prefetch').length;
    const activeMs = filtered
      .filter((e) => e.event_type === 'page_visible')
      .reduce((sum, e) => {
        const m = JSON.parse(e.metrics_json) as { active_ms?: number };
        return sum + Math.min(Number(m.active_ms ?? 0), 60_000);
      }, 0);

    return {
      share_id: id,
      freshness_at: nowIso(),
      metric_definitions: {
        qualified_opens: 'Client-confirmed viewer opens excluding known bots and owner previews',
        estimated_visitors: 'Distinct consented pseudonymous IDs; excludes consent-refused sessions',
        active_reading_ms: 'Sampled visible viewer intervals only; offline downloaded reading is unobserved',
      },
      summary: {
        raw_requests: events.length,
        qualified_opens: qualifiedOpens,
        estimated_visitors: visitors.size,
        preview_events: previews,
        download_starts: downloadStarts,
        observable_download_completions: downloadCompletions,
        active_reading_ms: activeMs,
        bot_prefetch_excluded: botFilteredCount,
        last_activity_at: filtered[0]?.event_at ?? null,
      },
    };
  });

  app.get('/v1/shares/:id/activity', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const share = ctx.db
      .prepare(`SELECT id FROM shares WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId);
    if (!share) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }
    const events = ctx.db
      .prepare(
        `SELECT id, event_type, revision_id, item_id, recipient_confidence, traffic_class, consent_class, metrics_json, event_at
         FROM engagement_events WHERE share_id = ? ORDER BY event_at DESC LIMIT 200`
      )
      .all(id);
    return { events };
  });

  app.post('/v1/analytics/exports', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = z.object({ share_id: z.string() }).parse(req.body);
    const share = ctx.db
      .prepare(`SELECT id FROM shares WHERE id = ? AND owner_scope_id = ?`)
      .get(body.share_id, principal.activeScopeId);
    if (!share) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }
    const rows = ctx.db
      .prepare(
        `SELECT id, event_type, revision_id, traffic_class, consent_class, event_at
         FROM engagement_events WHERE share_id = ? ORDER BY event_at DESC`
      )
      .all(body.share_id) as Array<Record<string, string>>;
    const header = 'event_id,event_type,revision_id,traffic_class,consent_class,event_at';
    const lines = rows.map(
      (r) => `${r.id},${r.event_type},${r.revision_id ?? ''},${r.traffic_class},${r.consent_class},${r.event_at}`
    );
    reply.header('Content-Type', 'text/csv; charset=utf-8');
    return reply.send([header, ...lines].join('\n'));
  });

  app.post('/v1/abuse/reports', async (req, reply) => {
    const body = z
      .object({
        share_token: z.string(),
        category: z.enum(['malware', 'copyright', 'phishing', 'harassment', 'other']),
        notes: z.string().max(1000).optional(),
      })
      .parse(req.body);

    const share = ctx.db
      .prepare(`SELECT id FROM shares WHERE token_hash = ?`)
      .get(sha256Hex(body.share_token)) as { id: string } | undefined;
    if (!share) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Share not found', { statusCode: 404 });
    }
    const reportId = opaqueId('rep');
    ctx.db
      .prepare(
        `INSERT INTO abuse_reports (id, share_id, category, notes, state, created_at)
         VALUES (?, ?, ?, ?, 'open', ?)`
      )
      .run(reportId, share.id, body.category, body.notes ?? null, nowIso());

    reply.code(201);
    return { report_id: reportId, status: 'open' };
  });

  // ============================================================================
  // PLANS, ENTITLEMENTS, USAGE & BILLING (PAY-01..PAY-13)
  // ============================================================================

  const PLANS = [
    {
      code: 'free',
      name: 'Free Local & Starter Hosting',
      price_minor: 0,
      currency: 'USD',
      cadence: 'none',
      quotas: { storage_bytes: 500 * 1024 * 1024, cloud_compute_units: 50, egress_bytes: 2 * 1024 * 1024 * 1024 },
      notes: 'Proposed starting configuration (PRD Sec. 13.1)',
    },
    {
      code: 'pro_cloud',
      name: 'Professional Cloud & Sharing (Proposed)',
      price_minor: 299,
      currency: 'USD',
      cadence: 'monthly',
      quotas: { storage_bytes: 50 * 1024 * 1024 * 1024, cloud_compute_units: 2000, egress_bytes: 200 * 1024 * 1024 * 1024 },
      notes: 'Unvalidated commercial proposal from PRD Sec. 13',
    },
  ];

  app.get('/v1/plans', async () => ({ plans: PLANS }));

  app.get('/v1/entitlements', async (req) => {
    const principal = requireAuth(ctx, req);
    const ent = ctx.db
      .prepare(`SELECT * FROM entitlements WHERE owner_scope_id = ?`)
      .get(principal.accountScopeId) as Record<string, unknown> | undefined;
    return {
      entitlement: ent ?? { plan_code: 'free', feature_grants_json: '{}', quota_limits_json: '{}' },
    };
  });

  app.get('/v1/usage', async (req) => {
    const principal = requireAuth(ctx, req);
    const storageRow = ctx.db
      .prepare(`SELECT COALESCE(SUM(bytes), 0) as total FROM blobs WHERE owner_scope_id = ? AND integrity_state != 'deleted'`)
      .get(principal.accountScopeId) as { total: number };
    const computeRow = ctx.db
      .prepare(`SELECT COALESCE(SUM(units), 0) as total FROM usage_ledger WHERE owner_scope_id = ? AND meter = 'cloud_compute_units'`)
      .get(principal.accountScopeId) as { total: number };
    const ent = ctx.db
      .prepare(`SELECT plan_code, quota_limits_json FROM entitlements WHERE owner_scope_id = ?`)
      .get(principal.accountScopeId) as { plan_code: string; quota_limits_json: string } | undefined;

    return {
      plan_code: ent?.plan_code ?? 'free',
      limits: ent ? JSON.parse(ent.quota_limits_json) : {},
      used: {
        storage_bytes: storageRow.total,
        cloud_compute_units: computeRow.total,
      },
    };
  });

  // Idempotent billing webhook handler (PAY-04, E2E-20)
  app.post('/v1/billing/webhooks/:provider', async (req) => {
    const { provider } = req.params as { provider: string };
    const body = z
      .object({
        event_id: z.string(),
        account_scope_id: z.string(),
        plan_code: z.enum(['free', 'pro_cloud']),
        action: z.enum(['activated', 'renewed', 'cancelled', 'refunded']),
      })
      .parse(req.body);

    const idemRef = `billing_${provider}_${body.event_id}`;
    const existing = ctx.db
      .prepare(`SELECT id FROM usage_ledger WHERE owner_scope_id = ? AND idempotency_ref = ?`)
      .get(body.account_scope_id, idemRef);

    if (existing) {
      return { reconciled: true, duplicate_ignored: true };
    }

    const plan = PLANS.find((p) => p.code === (body.action === 'refunded' ? 'free' : body.plan_code)) ?? PLANS[0];
    const now = nowIso();
    ctx.db
      .prepare(
        `UPDATE entitlements SET plan_code = ?, quota_limits_json = ?, updated_at = ? WHERE owner_scope_id = ?`
      )
      .run(plan.code, JSON.stringify(plan.quotas), now, body.account_scope_id);

    ctx.db
      .prepare(
        `INSERT INTO usage_ledger (id, owner_scope_id, meter, units, price_version, idempotency_ref, created_at)
         VALUES (?, ?, 'billing_event', 1, '2026-12', ?, ?)`
      )
      .run(opaqueId('ulg'), body.account_scope_id, idemRef, now);

    return { reconciled: true, duplicate_ignored: false, plan_code: plan.code };
  });

  // ============================================================================
  // WORKSPACES & GOVERNANCE (WS-01..WS-07, E2E-22)
  // ============================================================================

  app.get('/v1/workspaces', async (req) => {
    const principal = requireAuth(ctx, req);
    const rows = ctx.db
      .prepare(
        `SELECT w.id, w.scope_id, w.name, w.policy_version, w.policy_json, wm.role
         FROM workspaces w
         JOIN workspace_memberships wm ON wm.workspace_id = w.id
         WHERE wm.account_id = ? AND wm.status = 'active'`
      )
      .all(principal.accountId);
    return { workspaces: rows };
  });

  app.post('/v1/workspaces', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = z.object({ name: z.string().min(1).max(100) }).parse(req.body);
    const wksId = opaqueId('wks');
    const scopeId = opaqueId('scp');
    const now = nowIso();

    ctx.db
      .prepare(`INSERT INTO tenant_scopes (id, scope_type, created_at) VALUES (?, 'workspace', ?)`)
      .run(scopeId, now);
    ctx.db
      .prepare(
        `INSERT INTO workspaces (id, scope_id, owner_account_id, name, policy_version, policy_json, created_at, updated_at)
         VALUES (?, ?, ?, ?, 1, ?, ?, ?)`
      )
      .run(
        wksId,
        scopeId,
        principal.accountId,
        body.name,
        JSON.stringify({ allow_external_links: true, require_expiry: false }),
        now,
        now
      );
    ctx.db
      .prepare(
        `INSERT INTO workspace_memberships (id, workspace_id, account_id, role, status, created_at)
         VALUES (?, ?, ?, 'owner', 'active', ?)`
      )
      .run(opaqueId('wmb'), wksId, principal.accountId, now);

    recordAudit(ctx, scopeId, principal.accountId, 'account', 'workspace.created', wksId, 'allowed');
    reply.code(201);
    return { id: wksId, scope_id: scopeId, name: body.name, role: 'owner' };
  });

  app.post('/v1/workspaces/:id/invites', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const { scopeId } = assertWorkspaceRole(ctx, id, principal.accountId, ['owner', 'admin']);
    const body = z
      .object({ email: z.string().email(), role: z.enum(['admin', 'editor', 'viewer']) })
      .parse(req.body);

    const rawToken = randomToken(16);
    const invId = opaqueId('winv');
    const exp = new Date(Date.now() + 7 * 24 * 3600_000).toISOString();
    ctx.db
      .prepare(
        `INSERT INTO workspace_invitations (id, workspace_id, invited_by, email, role, token_hash, status, expires_at, created_at)
         VALUES (?, ?, ?, ?, ?, ?, 'pending', ?, ?)`
      )
      .run(invId, id, principal.accountId, body.email.toLowerCase(), body.role, sha256Hex(rawToken), exp, nowIso());

    recordAudit(ctx, scopeId, principal.accountId, 'account', 'workspace.invite_sent', invId, 'allowed', {
      role: body.role,
    });
    reply.code(201);
    return { invitation_id: invId, invite_token: rawToken, expires_at: exp };
  });

  app.post('/v1/workspaces/invites/:token/accept', async (req) => {
    const principal = requireAuth(ctx, req);
    const { token } = req.params as { token: string };
    const inv = ctx.db
      .prepare(`SELECT * FROM workspace_invitations WHERE token_hash = ?`)
      .get(sha256Hex(token)) as
      | { id: string; workspace_id: string; role: string; status: string; expires_at: string }
      | undefined;

    if (!inv || inv.status === 'revoked') {
      throw new UchError('REVOKED', 'Invitation not found or revoked', { statusCode: 404 });
    }
    if (inv.expires_at <= nowIso()) {
      throw new UchError('EXPIRED', 'Invitation has expired', { statusCode: 410 });
    }
    if (inv.status === 'accepted') {
      return { workspace_id: inv.workspace_id, role: inv.role, idempotent: true };
    }

    const now = nowIso();
    ctx.db
      .prepare(
        `INSERT OR IGNORE INTO workspace_memberships (id, workspace_id, account_id, role, status, created_at)
         VALUES (?, ?, ?, ?, 'active', ?)`
      )
      .run(opaqueId('wmb'), inv.workspace_id, principal.accountId, inv.role, now);
    ctx.db.prepare(`UPDATE workspace_invitations SET status = 'accepted' WHERE id = ?`).run(inv.id);
    return { workspace_id: inv.workspace_id, role: inv.role };
  });

  app.patch('/v1/workspaces/:id/policy', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const { scopeId } = assertWorkspaceRole(ctx, id, principal.accountId, ['owner', 'admin']);
    const policy = z.record(z.unknown()).parse(req.body);
    ctx.db
      .prepare(
        `UPDATE workspaces SET policy_json = ?, policy_version = policy_version + 1, updated_at = ? WHERE id = ?`
      )
      .run(JSON.stringify(policy), nowIso(), id);
    recordAudit(ctx, scopeId, principal.accountId, 'account', 'workspace.policy_updated', id, 'allowed');
    return { workspace_id: id, policy };
  });

  app.get('/v1/workspaces/:id/audit', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const { scopeId } = assertWorkspaceRole(ctx, id, principal.accountId, ['owner', 'admin']);
    const events = ctx.db
      .prepare(`SELECT * FROM audit_events WHERE scope_id = ? ORDER BY created_at DESC LIMIT 200`)
      .all(scopeId);
    return { audit_events: events };
  });

  // ============================================================================
  // API KEYS & WEBHOOKS (API-01..API-06)
  // ============================================================================

  app.get('/v1/api-keys', async (req) => {
    const principal = requireAuth(ctx, req);
    const keys = ctx.db
      .prepare(`SELECT id, name, scopes_json, last_used_at, revoked_at, created_at FROM api_keys WHERE owner_scope_id = ?`)
      .all(principal.activeScopeId);
    return { api_keys: keys };
  });

  app.post('/v1/api-keys', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = z
      .object({ name: z.string().min(1).max(80), scopes: z.array(z.string()).default(['content:read', 'shares:write']) })
      .parse(req.body);
    const rawSecret = `uch_key_${randomToken(24)}`;
    const id = opaqueId('key');
    ctx.db
      .prepare(
        `INSERT INTO api_keys (id, owner_scope_id, created_by, name, secret_hash, scopes_json, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?)`
      )
      .run(id, principal.activeScopeId, principal.accountId, body.name, sha256Hex(rawSecret), JSON.stringify(body.scopes), nowIso());
    reply.code(201);
    return {
      id,
      name: body.name,
      secret: rawSecret,
      notice: 'Displayed once; store securely.',
    };
  });

  app.delete('/v1/api-keys/:id', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    ctx.db
      .prepare(`UPDATE api_keys SET revoked_at = ? WHERE id = ? AND owner_scope_id = ?`)
      .run(nowIso(), id, principal.activeScopeId);
    reply.code(204);
    return null;
  });

  app.post('/v1/webhooks', async (req, reply) => {
    const principal = requireAuth(ctx, req);
    const body = z
      .object({ endpoint_url: z.string().url(), events: z.array(z.string()).min(1) })
      .parse(req.body);
    await validateExternalUrlForFetch(body.endpoint_url);
    const id = opaqueId('whk');
    const signingSecret = `whsec_${randomToken(20)}`;
    ctx.db
      .prepare(
        `INSERT INTO webhook_subscriptions (id, owner_scope_id, endpoint_url, events_json, signing_secret, state, created_at)
         VALUES (?, ?, ?, ?, ?, 'active', ?)`
      )
      .run(id, principal.activeScopeId, body.endpoint_url, JSON.stringify(body.events), signingSecret, nowIso());
    reply.code(201);
    return { id, endpoint_url: body.endpoint_url, signing_secret: signingSecret };
  });

  app.get('/v1/webhooks/:id/deliveries', async (req) => {
    const principal = requireAuth(ctx, req);
    const { id } = req.params as { id: string };
    const sub = ctx.db
      .prepare(`SELECT id FROM webhook_subscriptions WHERE id = ? AND owner_scope_id = ?`)
      .get(id, principal.activeScopeId);
    if (!sub) {
      throw new UchError('SOURCE_UNAVAILABLE', 'Webhook subscription not found', { statusCode: 404 });
    }
    const deliveries = ctx.db
      .prepare(`SELECT * FROM webhook_deliveries WHERE subscription_id = ? ORDER BY created_at DESC`)
      .all(id);
    return { deliveries };
  });
}
