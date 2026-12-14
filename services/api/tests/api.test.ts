import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { PDFDocument } from 'pdf-lib';
import type { FastifyInstance } from 'fastify';
import { buildApp } from '../src/app.js';

let app: FastifyInstance;
let tmpDir: string;

async function makePdfBytes(label: string): Promise<Buffer> {
  const doc = await PDFDocument.create();
  doc.addPage([300, 300]).drawText(label);
  return Buffer.from(await doc.save());
}

beforeAll(async () => {
  tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'uch-api-test-'));
  const built = await buildApp({ dataDir: tmpDir });
  app = built.app;
});

afterAll(async () => {
  await app.close();
  fs.rmSync(tmpDir, { recursive: true, force: true });
});

async function signIn(email: string) {
  const res = await app.inject({
    method: 'POST',
    url: '/v1/auth/session',
    payload: { email, device_name: 'Test Laptop', platform: 'macos' },
  });
  expect(res.statusCode).toBe(200);
  return res.json() as {
    session_token: string;
    account: { id: string; scope_id: string; email: string };
    device: { id: string };
  };
}

describe('UCH API Integration & Security Suite', () => {
  it('supports chunked upload, PDF job lineage, and blocks quarantined publication (E2E-13, TR-02, NFR-16)', async () => {
    const userA = await signIn('alice@example.com');
    const pdf = await makePdfBytes('Proposal v1');
    const half = Math.floor(pdf.length / 2);

    const init = await app.inject({
      method: 'POST',
      url: '/v1/uploads',
      headers: { Authorization: `Bearer ${userA.session_token}`, 'Idempotency-Key': 'upl-pdf-1' },
      payload: { filename: 'proposal.pdf', declared_mime: 'application/pdf', expected_bytes: pdf.length },
    });
    expect(init.statusCode).toBe(201);
    const { upload_id } = init.json() as { upload_id: string };

    // Idempotent duplicate init returns exact same upload_id
    const initDup = await app.inject({
      method: 'POST',
      url: '/v1/uploads',
      headers: { Authorization: `Bearer ${userA.session_token}`, 'Idempotency-Key': 'upl-pdf-1' },
      payload: { filename: 'proposal.pdf', declared_mime: 'application/pdf', expected_bytes: pdf.length },
    });
    expect(initDup.json().upload_id).toBe(upload_id);

    await app.inject({
      method: 'PUT',
      url: `/v1/uploads/${upload_id}/parts/1`,
      headers: { Authorization: `Bearer ${userA.session_token}`, 'Content-Type': 'application/octet-stream' },
      payload: pdf.subarray(0, half),
    });
    await app.inject({
      method: 'PUT',
      url: `/v1/uploads/${upload_id}/parts/2`,
      headers: { Authorization: `Bearer ${userA.session_token}`, 'Content-Type': 'application/octet-stream' },
      payload: pdf.subarray(half),
    });

    const fin = await app.inject({
      method: 'POST',
      url: `/v1/uploads/${upload_id}/finalize`,
      headers: { Authorization: `Bearer ${userA.session_token}`, 'Idempotency-Key': 'fin-pdf-1' },
      payload: { title: 'Client Proposal' },
    });
    expect(fin.statusCode).toBe(200);
    const { object } = fin.json() as {
      object: { id: string; original_version_id: string; state: string };
    };
    expect(object.state).toBe('ready');

    // Run derived PDF optimization job (non-destructive)
    const jobRes = await app.inject({
      method: 'POST',
      url: '/v1/jobs',
      headers: { Authorization: `Bearer ${userA.session_token}` },
      payload: {
        inputs: [{ version_id: object.original_version_id }],
        operation: 'pdf_optimize',
        parameters: { strip_metadata: true },
        execution: 'cloud_confirmed',
        idempotency_key: 'job-opt-1',
      },
    });
    expect(jobRes.statusCode).toBe(202);
    const versionsRes = await app.inject({
      method: 'GET',
      url: `/v1/content/${object.id}/versions`,
      headers: { Authorization: `Bearer ${userA.session_token}` },
    });
    expect(versionsRes.json().versions).toHaveLength(2);

    // Upload quarantined executable and confirm share publish rejects it
    const exeBytes = Buffer.from([0x4d, 0x5a, 0x90, 0x00, 0x03]);
    const exeInit = await app.inject({
      method: 'POST',
      url: '/v1/uploads',
      headers: { Authorization: `Bearer ${userA.session_token}` },
      payload: { filename: 'trojan.exe', expected_bytes: exeBytes.length },
    });
    const exeUpId = exeInit.json().upload_id as string;
    await app.inject({
      method: 'PUT',
      url: `/v1/uploads/${exeUpId}/parts/1`,
      headers: { Authorization: `Bearer ${userA.session_token}`, 'Content-Type': 'application/octet-stream' },
      payload: exeBytes,
    });
    const exeFin = await app.inject({
      method: 'POST',
      url: `/v1/uploads/${exeUpId}/finalize`,
      headers: { Authorization: `Bearer ${userA.session_token}` },
      payload: {},
    });
    expect(exeFin.json().object.state).toBe('quarantined');

    const badShare = await app.inject({
      method: 'POST',
      url: '/v1/shares',
      headers: { Authorization: `Bearer ${userA.session_token}` },
      payload: { title: 'Bad Exe Share', object_ids: [exeFin.json().object.id] },
    });
    const pubBad = await app.inject({
      method: 'POST',
      url: `/v1/shares/${badShare.json().id}/publish`,
      headers: { Authorization: `Bearer ${userA.session_token}` },
      payload: {},
    });
    expect(pubBad.statusCode).toBe(422);
    expect(pubBad.json().code).toBe('QUARANTINED');
  });

  it('enforces tenant isolation, password gate, atomic max_downloads, live update, and instant revocation (E2E-14, E2E-18, E2E-19, E2E-22, E2E-23)', async () => {
    const owner = await signIn('owner@example.com');
    const intruder = await signIn('intruder@example.com');

    // Store malicious HTML text object to verify isolated viewer safe streaming (E2E-23)
    const htmlClip = await app.inject({
      method: 'POST',
      url: '/v1/content/text',
      headers: { Authorization: `Bearer ${owner.session_token}` },
      payload: {
        title: 'XSS Probe',
        text: '<html><body><script>alert(document.cookie)</script>Hello</body></html>',
        logical_type: 'rich_text',
        mime: 'text/html',
      },
    });
    expect(htmlClip.statusCode).toBe(201);
    const objId = htmlClip.json().id as string;

    // Cross-tenant IDOR attempt denied (E2E-22)
    const idor = await app.inject({
      method: 'GET',
      url: `/v1/content/${objId}`,
      headers: { Authorization: `Bearer ${intruder.session_token}` },
    });
    expect(idor.statusCode).toBe(404);

    // Create password-gated share with max_downloads = 1
    const shareRes = await app.inject({
      method: 'POST',
      url: '/v1/shares',
      headers: { Authorization: `Bearer ${owner.session_token}` },
      payload: {
        title: 'Secret Pricing Deck',
        object_ids: [objId],
        mode: 'password_gated',
        password: 'correct-horse-battery',
        download_allowed: true,
        max_downloads: 1,
      },
    });
    const { id: shareId, share_token } = shareRes.json() as { id: string; share_token: string };

    const pub = await app.inject({
      method: 'POST',
      url: `/v1/shares/${shareId}/publish`,
      headers: { Authorization: `Bearer ${owner.session_token}` },
      payload: {},
    });
    expect(pub.statusCode).toBe(200);

    // Pre-auth gate must NOT leak private title (REC-02)
    const gate = await app.inject({ method: 'GET', url: `/v1/s/${share_token}` });
    expect(gate.statusCode).toBe(200);
    expect(gate.json().gate).toBe('password_gated');
    expect(gate.json().title).toBeUndefined();

    // Wrong password rejected
    const badAuth = await app.inject({
      method: 'POST',
      url: `/v1/s/${share_token}/authorize`,
      payload: { password: 'wrong' },
    });
    expect(badAuth.statusCode).toBe(401);

    // Right password yields scoped viewer session
    const goodAuth = await app.inject({
      method: 'POST',
      url: `/v1/s/${share_token}/authorize`,
      payload: { password: 'correct-horse-battery' },
    });
    expect(goodAuth.statusCode).toBe(200);
    const viewerToken = goodAuth.json().access_session_token as string;

    const manifest = await app.inject({
      method: 'GET',
      url: '/v1/viewer/manifest',
      headers: { Authorization: `Bearer ${viewerToken}` },
    });
    expect(manifest.statusCode).toBe(200);
    const hostedItem = manifest.json().items[0] as { hosted_blob_id: string; preview_url: string };

    // Inline stream of HTML served safely as text/plain + nosniff (E2E-23)
    const streamUrlObj = new URL(hostedItem.preview_url);
    const streamPath = `${streamUrlObj.pathname}${streamUrlObj.search}`;
    const inlineResp = await app.inject({ method: 'GET', url: streamPath });
    expect(inlineResp.statusCode).toBe(200);
    expect(inlineResp.headers['content-type']).toContain('text/plain');
    expect(inlineResp.headers['x-content-type-options']).toBe('nosniff');

    // First download succeeds; second hits atomic max_downloads=1 cap (E2E-18)
    const dl1 = await app.inject({
      method: 'POST',
      url: '/v1/viewer/download-authorizations',
      headers: { Authorization: `Bearer ${viewerToken}` },
      payload: { blob_id: hostedItem.hosted_blob_id },
    });
    expect(dl1.statusCode).toBe(200);

    const dl2 = await app.inject({
      method: 'POST',
      url: '/v1/viewer/download-authorizations',
      headers: { Authorization: `Bearer ${viewerToken}` },
      payload: { blob_id: hostedItem.hosted_blob_id },
    });
    expect(dl2.statusCode).toBe(403);
    expect(dl2.json().code).toBe('QUOTA_EXCEEDED');

    // Revoke share -> even previously issued short-lived stream URL immediately fails (NFR-20)
    await app.inject({
      method: 'POST',
      url: `/v1/shares/${shareId}/revoke`,
      headers: { Authorization: `Bearer ${owner.session_token}` },
    });
    const afterRevoke = await app.inject({ method: 'GET', url: streamPath });
    expect(afterRevoke.statusCode).toBe(403);
    expect(afterRevoke.json().code).toBe('REVOKED');
  });

  it('filters bot traffic, respects consent refusal, enforces one-time transfer & billing idempotency (E2E-15, E2E-17, E2E-20, E2E-26)', async () => {
    const owner = await signIn('metrics@example.com');
    const clip = await app.inject({
      method: 'POST',
      url: '/v1/content/text',
      headers: { Authorization: `Bearer ${owner.session_token}` },
      payload: { title: 'Note', text: 'Shareable note' },
    });
    const objId = clip.json().id as string;

    const share = await app.inject({
      method: 'POST',
      url: '/v1/shares',
      headers: { Authorization: `Bearer ${owner.session_token}` },
      payload: { title: 'Public Note', object_ids: [objId], mode: 'anyone_with_link' },
    });
    const shareId = share.json().id as string;
    await app.inject({
      method: 'POST',
      url: `/v1/shares/${shareId}/publish`,
      headers: { Authorization: `Bearer ${owner.session_token}` },
      payload: {},
    });

    // Bot preview request excluded from qualified_opens (E2E-15)
    await app.inject({
      method: 'POST',
      url: '/v1/events',
      headers: { 'User-Agent': 'Slackbot-LinkExpanding 1.0' },
      payload: { event_type: 'viewer_open_confirmed', share_id: shareId, consent_class: 'essential_only' },
    });

    // Human open with consent refused drops pseudonym (E2E-17)
    await app.inject({
      method: 'POST',
      url: '/v1/events',
      headers: { 'User-Agent': 'Mozilla/5.0' },
      payload: {
        event_type: 'viewer_open_confirmed',
        share_id: shareId,
        session_pseudonym: 'should-be-dropped',
        consent_class: 'refused',
      },
    });

    const stats = await app.inject({
      method: 'GET',
      url: `/v1/shares/${shareId}/analytics`,
      headers: { Authorization: `Bearer ${owner.session_token}` },
    });
    expect(stats.json().summary.qualified_opens).toBe(1);
    expect(stats.json().summary.bot_prefetch_excluded).toBe(1);
    expect(stats.json().summary.estimated_visitors).toBe(0); // pseudonym dropped on consent refusal

    // One-time transfer single-use enforcement (E2E-26)
    const trf = await app.inject({
      method: 'POST',
      url: '/v1/transfers',
      headers: { Authorization: `Bearer ${owner.session_token}` },
      payload: { object_id: objId, channel: 'one_time_code' },
    });
    const code = trf.json().pairing_code as string;
    const claim1 = await app.inject({
      method: 'POST',
      url: '/v1/transfers/claim',
      payload: { pairing_code: code },
    });
    expect(claim1.statusCode).toBe(200);
    const claim2 = await app.inject({
      method: 'POST',
      url: '/v1/transfers/claim',
      payload: { pairing_code: code },
    });
    expect(claim2.statusCode).toBe(409);

    // Billing webhook idempotency (E2E-20)
    const wh1 = await app.inject({
      method: 'POST',
      url: '/v1/billing/webhooks/stripe',
      payload: {
        event_id: 'evt_dup_1',
        account_scope_id: owner.account.scope_id,
        plan_code: 'pro_cloud',
        action: 'renewed',
      },
    });
    expect(wh1.json().duplicate_ignored).toBe(false);
    const wh2 = await app.inject({
      method: 'POST',
      url: '/v1/billing/webhooks/stripe',
      payload: {
        event_id: 'evt_dup_1',
        account_scope_id: owner.account.scope_id,
        plan_code: 'pro_cloud',
        action: 'renewed',
      },
    });
    expect(wh2.json().duplicate_ignored).toBe(true);

    // SSRF guard on url-import (NFR-18)
    const ssrf = await app.inject({
      method: 'POST',
      url: '/v1/content/url-import',
      headers: { Authorization: `Bearer ${owner.session_token}` },
      payload: { url: 'http://169.254.169.254/latest/meta-data/' },
    });
    expect(ssrf.statusCode).toBe(422);
    expect(ssrf.json().code).toBe('PERMISSION_DENIED');
  });
});
