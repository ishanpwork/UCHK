import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildApp } from './app.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const port = Number(process.env.PORT ?? 4000);
const dataDir = process.env.UCH_DATA_DIR ?? path.resolve(__dirname, '../../../data');

const { app } = await buildApp({
  dataDir,
  viewerOrigin: process.env.UCH_VIEWER_ORIGIN ?? 'http://localhost:3001',
  apiOrigin: process.env.UCH_API_ORIGIN ?? `http://localhost:${port}`,
});

await app.listen({ port, host: '0.0.0.0' });
console.log(`UCH API listening on http://localhost:${port} (dataDir=${dataDir})`);
