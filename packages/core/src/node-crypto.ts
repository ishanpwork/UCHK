import crypto from 'node:crypto';
import dns from 'node:dns/promises';
import net from 'node:net';
import { UchError } from './types.js';

export function sha256Hex(data: Uint8Array | string): string {
  return crypto.createHash('sha256').update(data).digest('hex');
}

export function hmacSha256Hex(secret: string, data: string): string {
  return crypto.createHmac('sha256', secret).update(data).digest('hex');
}

export function randomToken(bytes = 24): string {
  return crypto.randomBytes(bytes).toString('base64url');
}

export function hashPassword(password: string): string {
  const salt = crypto.randomBytes(16).toString('hex');
  const derived = crypto.scryptSync(password, salt, 64).toString('hex');
  return `${salt}:${derived}`;
}

export function verifyPassword(password: string, stored: string): boolean {
  const [salt, expectedHex] = stored.split(':');
  if (!salt || !expectedHex) return false;
  const actual = crypto.scryptSync(password, salt, 64);
  const expected = Buffer.from(expectedHex, 'hex');
  if (actual.length !== expected.length) return false;
  return crypto.timingSafeEqual(actual, expected);
}

/** Generate X25519 keypair + 24-token recovery key for E2EE private sync (SY-02, SY-08). */
export function generateDeviceKeypair(): { publicKeyPem: string; privateKeyPem: string } {
  const { publicKey, privateKey } = crypto.generateKeyPairSync('x25519', {
    publicKeyEncoding: { type: 'spki', format: 'pem' },
    privateKeyEncoding: { type: 'pkcs8', format: 'pem' },
  });
  return { publicKeyPem: publicKey, privateKeyPem: privateKey };
}

export function generateRecoveryKey(): string {
  const raw = crypto.randomBytes(16).toString('hex').toUpperCase();
  return raw.match(/.{1,4}/g)?.join('-') ?? raw;
}

/** AES-256-GCM authenticated encryption with AAD binding (scope|object|version). */
export function encryptE2eePayload(
  keyBytes32: Uint8Array,
  plaintext: Uint8Array,
  aadContext: string
): { ivB64: string; tagB64: string; ciphertextB64: string } {
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', keyBytes32, iv);
  cipher.setAAD(Buffer.from(aadContext, 'utf8'));
  const encrypted = Buffer.concat([cipher.update(plaintext), cipher.final()]);
  const tag = cipher.getAuthTag();
  return {
    ivB64: iv.toString('base64'),
    tagB64: tag.toString('base64'),
    ciphertextB64: encrypted.toString('base64'),
  };
}

export function decryptE2eePayload(
  keyBytes32: Uint8Array,
  payload: { ivB64: string; tagB64: string; ciphertextB64: string },
  aadContext: string
): Uint8Array {
  const decipher = crypto.createDecipheriv(
    'aes-256-gcm',
    keyBytes32,
    Buffer.from(payload.ivB64, 'base64')
  );
  decipher.setAAD(Buffer.from(aadContext, 'utf8'));
  decipher.setAuthTag(Buffer.from(payload.tagB64, 'base64'));
  return Buffer.concat([
    decipher.update(Buffer.from(payload.ciphertextB64, 'base64')),
    decipher.final(),
  ]);
}

function isPrivateOrReservedIpv4(ip: string): boolean {
  const parts = ip.split('.').map(Number);
  if (parts.length !== 4 || parts.some((n) => Number.isNaN(n))) return true;
  const [a, b] = parts;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 169 && b === 254) return true; // Link-local & cloud metadata 169.254.169.254
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  if (a === 100 && b >= 64 && b <= 127) return true; // CGNAT
  if (a >= 224) return true; // Multicast/reserved
  return false;
}

function isPrivateOrReservedIp(ip: string): boolean {
  if (net.isIPv4(ip)) return isPrivateOrReservedIpv4(ip);
  if (net.isIPv6(ip)) {
    const lower = ip.toLowerCase();
    if (lower === '::1' || lower === '::') return true;
    if (lower.startsWith('fe80:') || lower.startsWith('fc') || lower.startsWith('fd')) return true;
    if (lower.startsWith('::ffff:')) {
      return isPrivateOrReservedIpv4(lower.slice(7));
    }
    return false;
  }
  return true;
}

/**
 * SSRF validator for URL imports and webhooks (IN-09, API-06, NFR-18).
 * Blocks non-HTTP(S) schemes and private/loopback/link-local/metadata IPs.
 */
export async function validateExternalUrlForFetch(rawUrl: string): Promise<URL> {
  let parsed: URL;
  try {
    parsed = new URL(rawUrl);
  } catch {
    throw new UchError('PROCESSING_FAILED', 'Invalid URL format', { statusCode: 400 });
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new UchError('PERMISSION_DENIED', 'Only http and https URLs are permitted', {
      statusCode: 422,
    });
  }
  const host = parsed.hostname;
  if (host === 'localhost' || host.endsWith('.local') || host.endsWith('.internal')) {
    throw new UchError('PERMISSION_DENIED', 'Private or local network URLs are blocked', {
      statusCode: 422,
    });
  }
  if (net.isIP(host)) {
    if (isPrivateOrReservedIp(host)) {
      throw new UchError('PERMISSION_DENIED', 'Target IP address is in a blocked private range', {
        statusCode: 422,
      });
    }
    return parsed;
  }

  let resolved: Array<{ address: string }>;
  try {
    resolved = await dns.lookup(host, { all: true });
  } catch {
    throw new UchError('SOURCE_UNAVAILABLE', `Unable to resolve host: ${host}`, {
      statusCode: 422,
    });
  }
  if (resolved.length === 0 || resolved.some((r) => isPrivateOrReservedIp(r.address))) {
    throw new UchError('PERMISSION_DENIED', 'Resolved host IP is in a blocked private range', {
      statusCode: 422,
    });
  }
  return parsed;
}
