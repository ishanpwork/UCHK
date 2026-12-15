import fs from 'node:fs';
import path from 'node:path';
import Fastify, { type FastifyInstance } from 'fastify';
import cors from '@fastify/cors';
import { ZodError } from 'zod';
import { opaqueId, UchError } from '@uch/core';
import { sha256Hex } from '@uch/core/node';
import { initDatabase, type ServerContext } from './db.js';
import { registerAuthAndDeviceRoutes } from './routes/auth-devices.js';
import { registerContentAndCollectionRoutes } from './routes/content-collections.js';
import { registerJobSyncAndTransferRoutes } from './routes/jobs-sync-transfers.js';
import { registerSharesAndViewerRoutes } from './routes/shares-viewer.js';
import { registerAnalyticsBillingAndWorkspaceRoutes } from './routes/analytics-billing-workspaces.js';

export interface BuildAppOptions {
  dataDir: string;
  signingSecret?: string;
  viewerOrigin?: string;
  apiOrigin?: string;
}

export async function buildApp(options: BuildAppOptions): Promise<{ app: FastifyInstance; ctx: ServerContext }> {
  const ctx = initDatabase(options.dataDir, {
    signingSecret: options.signingSecret,
    viewerOrigin: options.viewerOrigin,
    apiOrigin: options.apiOrigin,
  });

  const app = Fastify({ logger: false, bodyLimit: 50 * 1024 * 1024 });

  // Allow raw binary bodies on chunked upload parts
  app.addContentTypeParser('application/octet-stream', { parseAs: 'buffer' }, (_req, body, done) => {
    done(null, body);
  });

  await app.register(cors, {
    origin: true,
    methods: ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS'],
    allowedHeaders: ['Content-Type', 'Authorization', 'Idempotency-Key', 'If-Match', 'X-Uch-Scope'],
  });

  app.addHook('onRequest', async (req, reply) => {
    const reqId = (req.headers['x-request-id'] as string | undefined) ?? opaqueId('req', 8);
    (req as { requestId?: string }).requestId = reqId;
    reply.header('X-Request-Id', reqId);
    reply.header('X-Content-Type-Options', 'nosniff');
  });

  app.setErrorHandler((err, req, reply) => {
    const reqId = (req as { requestId?: string }).requestId ?? opaqueId('req', 8);
    if (err instanceof UchError) {
      return reply.code(err.statusCode).send(err.toEnvelope(reqId));
    }
    if (err instanceof ZodError) {
      return reply.code(400).send({
        code: 'PROCESSING_FAILED',
        message: 'Request validation failed',
        retryable: false,
        request_id: reqId,
        field_errors: err.issues.map((i) => ({
          field: i.path.join('.') || 'body',
          reason: i.message,
        })),
      });
    }
    if (process.env.NODE_ENV !== 'production') {
      console.error('[uch-api unhandled]', err);
    }
    return reply.code(500).send({
      code: 'PROCESSING_FAILED',
      message: 'Internal server error',
      retryable: true,
      request_id: reqId,
    });
  });

  app.get('/health', async () => ({ status: 'ok', service: 'uch-api', timestamp: new Date().toISOString() }));

  // In-app Android APK update feed (OPS-07)
  const apkCandidatePath = path.resolve(ctx.dataDir, '../apps/android/uch-android-debug.apk');
  app.get('/v1/app/android/latest', async (req, reply) => {
    if (!fs.existsSync(apkCandidatePath)) {
      return reply.code(404).send({ message: 'No local Android APK build available' });
    }
    const bytes = fs.readFileSync(apkCandidatePath);
    const host = req.headers.host ?? 'localhost:4000';
    return {
      version_name: '0.4.1',
      version_code: 8,
      release_notes: 'Pixel Gboard feel overhaul: true borderless seamless keys with zero key separation, multi-touch rolling two-thumb typing, clean 3-word suggestion bar (removed redundant clipboard pill & top globe icon), clean clipboard icon, fixed digit hint spacing, and offline Hinglish (EN + Hinglish) support.',
      sha256: sha256Hex(bytes),
      apk_url: `http://${host}/v1/app/android/apk`,
    };
  });

  app.get('/v1/app/android/apk', async (_req, reply) => {
    if (!fs.existsSync(apkCandidatePath)) {
      return reply.code(404).send({ message: 'APK not built yet' });
    }
    reply.header('Content-Type', 'application/vnd.android.package-archive');
    reply.header('Content-Disposition', 'attachment; filename="uch-android.apk"');
    return reply.send(fs.readFileSync(apkCandidatePath));
  });

  registerAuthAndDeviceRoutes(app, ctx);
  registerContentAndCollectionRoutes(app, ctx);
  registerJobSyncAndTransferRoutes(app, ctx);
  registerSharesAndViewerRoutes(app, ctx);
  registerAnalyticsBillingAndWorkspaceRoutes(app, ctx);

  return { app, ctx };
}
