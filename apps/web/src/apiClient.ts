export const API_ORIGIN =
  (import.meta as { env?: Record<string, string> }).env?.VITE_API_ORIGIN ?? 'http://localhost:4000';

export const VIEWER_ORIGIN =
  (import.meta as { env?: Record<string, string> }).env?.VITE_VIEWER_ORIGIN ?? 'http://localhost:3001';

export interface AuthSessionState {
  sessionToken: string;
  account: { id: string; scope_id: string; email: string; display_name: string };
  device: { id: string; device_name: string; platform: string };
}

const SESSION_KEY = 'uch_auth_session_v1';

export function loadStoredSession(): AuthSessionState | null {
  try {
    const raw = localStorage.getItem(SESSION_KEY);
    return raw ? (JSON.parse(raw) as AuthSessionState) : null;
  } catch {
    return null;
  }
}

export function saveStoredSession(s: AuthSessionState | null): void {
  if (!s) localStorage.removeItem(SESSION_KEY);
  else localStorage.setItem(SESSION_KEY, JSON.stringify(s));
}

export async function apiRequest<T>(
  path: string,
  options?: {
    method?: string;
    token?: string | null;
    body?: unknown;
    rawBytes?: Uint8Array;
    idempotencyKey?: string;
    scopeId?: string;
  }
): Promise<T> {
  const headers: Record<string, string> = {};
  if (options?.token) headers['Authorization'] = `Bearer ${options.token}`;
  if (options?.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey;
  if (options?.scopeId) headers['X-Uch-Scope'] = options.scopeId;

  let bodyPayload: BodyInit | undefined;
  if (options?.rawBytes) {
    headers['Content-Type'] = 'application/octet-stream';
    const copy = new Uint8Array(options.rawBytes.byteLength);
    copy.set(options.rawBytes);
    bodyPayload = copy.buffer;
  } else if (options?.body !== undefined) {
    headers['Content-Type'] = 'application/json';
    bodyPayload = JSON.stringify(options.body);
  }

  const res = await fetch(`${API_ORIGIN}${path}`, {
    method: options?.method ?? 'GET',
    headers,
    body: bodyPayload,
  });

  if (res.status === 204) return undefined as T;
  const text = await res.text();
  const data = text ? JSON.parse(text) : {};
  if (!res.ok) {
    const msg = data?.message ?? `Request failed (${res.status})`;
    const err = new Error(msg) as Error & { code?: string; remediation?: string };
    err.code = data?.code;
    err.remediation = data?.remediation;
    throw err;
  }
  return data as T;
}

export async function uploadBytesToCloud(
  token: string,
  filename: string,
  mime: string,
  bytes: Uint8Array,
  title: string,
  scopeId?: string
): Promise<{ id: string; original_version_id: string }> {
  const init = await apiRequest<{ upload_id: string }>('/v1/uploads', {
    method: 'POST',
    token,
    scopeId,
    idempotencyKey: `upl_${Date.now()}_${Math.random().toString(16).slice(2)}`,
    body: {
      filename,
      declared_mime: mime,
      expected_bytes: bytes.byteLength,
      title,
    },
  });

  const chunkSize = 1024 * 1024;
  let partNum = 1;
  for (let offset = 0; offset < Math.max(bytes.byteLength, 1); offset += chunkSize) {
    const slice = bytes.subarray(offset, offset + chunkSize);
    await apiRequest(`/v1/uploads/${init.upload_id}/parts/${partNum}`, {
      method: 'PUT',
      token,
      scopeId,
      rawBytes: slice,
    });
    partNum++;
  }

  const fin = await apiRequest<{ object: { id: string; original_version_id: string } }>(
    `/v1/uploads/${init.upload_id}/finalize`,
    {
      method: 'POST',
      token,
      scopeId,
      idempotencyKey: `fin_${init.upload_id}`,
      body: { title },
    }
  );

  return fin.object;
}
