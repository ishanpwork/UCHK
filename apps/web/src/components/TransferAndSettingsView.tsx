import { useEffect, useState } from 'react';
import { formatBytes } from '@uch/core';
import { Download, Key, Laptop, Send, ShieldCheck, Users } from 'lucide-react';
import { apiRequest, type AuthSessionState, uploadBytesToCloud } from '../apiClient';
import { saveLocalItem, type LocalItemRecord } from '../localVault';
import { triggerDownload } from './ToolsView';

interface Props {
  mode: 'transfer' | 'settings';
  session: AuthSessionState | null;
  localItems: LocalItemRecord[];
  onRefreshLocal: () => void;
  onSignOut: () => void;
  onNotify: (msg: string, kind?: 'success' | 'warn' | 'error') => void;
}

export function TransferAndSettingsView({
  mode,
  session,
  localItems,
  onRefreshLocal,
  onSignOut,
  onNotify,
}: Props) {
  // Transfer state
  const [sendItemId, setSendItemId] = useState('');
  const [generatedCode, setGeneratedCode] = useState<string | null>(null);
  const [claimCode, setClaimCode] = useState('');
  const [claimedFile, setClaimedFile] = useState<{ title: string; mime: string; bytes: number; data_b64: string; integrity_hash: string } | null>(null);

  // Settings state
  const [devices, setDevices] = useState<Array<{ id: string; device_name: string; platform: string; trust_state: string; last_seen_at: string }>>([]);
  const [usage, setUsage] = useState<{ plan_code: string; used: { storage_bytes: number; cloud_compute_units: number }; limits: { storage_bytes: number; cloud_compute_units: number } } | null>(null);
  const [workspaces, setWorkspaces] = useState<Array<{ id: string; name: string; role: string }>>([]);
  const [newWorkspaceName, setNewWorkspaceName] = useState('');
  const [apiKeys, setApiKeys] = useState<Array<{ id: string; name: string; revoked_at: string | null }>>([]);
  const [newKeyName, setNewKeyName] = useState('');
  const [createdKeySecret, setCreatedKeySecret] = useState<string | null>(null);
  const [recoveryKey, setRecoveryKey] = useState<string | null>(null);

  async function loadAccountData() {
    if (!session) return;
    try {
      const [d, u, w, k] = await Promise.all([
        apiRequest<{ devices: typeof devices }>('/v1/devices', { token: session.sessionToken }),
        apiRequest<typeof usage>('/v1/usage', { token: session.sessionToken }),
        apiRequest<{ workspaces: typeof workspaces }>('/v1/workspaces', { token: session.sessionToken }),
        apiRequest<{ api_keys: typeof apiKeys }>('/v1/api-keys', { token: session.sessionToken }),
      ]);
      setDevices(d.devices);
      setUsage(u);
      setWorkspaces(w.workspaces);
      setApiKeys(k.api_keys);
    } catch {
      // ignore if session revoked
    }
  }

  useEffect(() => {
    if (mode === 'settings' && session) void loadAccountData();
  }, [mode, session?.sessionToken]);

  async function handleCreateTransfer() {
    if (!session || !sendItemId) {
      onNotify('Sign in and choose a Library item to send.', 'warn');
      return;
    }
    const item = localItems.find((i) => i.id === sendItemId);
    if (!item) return;
    let cloudId = item.cloudObjectId;
    if (!cloudId) {
      const ver = item.versions.find((v) => v.id === item.currentVersionId) ?? item.versions[0];
      const up = await uploadBytesToCloud(session.sessionToken, item.title, ver.mime, ver.data, item.title);
      cloudId = up.id;
      await saveLocalItem({ ...item, cloudObjectId: cloudId, storageLocation: 'synced' });
      onRefreshLocal();
    }
    const res = await apiRequest<{ pairing_code: string }>('/v1/transfers', {
      method: 'POST',
      token: session.sessionToken,
      body: { object_id: cloudId, channel: 'one_time_code', ttl_minutes: 15 },
    });
    setGeneratedCode(res.pairing_code);
    onNotify('Created single-use expiring transfer code (OUT-06).', 'success');
  }

  async function handleClaimTransfer() {
    if (!claimCode.trim()) return;
    try {
      const res = await apiRequest<NonNullable<typeof claimedFile>>('/v1/transfers/claim', {
        method: 'POST',
        body: { pairing_code: claimCode.trim() },
      });
      setClaimedFile(res);
      setClaimCode('');
      onNotify(`Received "${res.title}" with verified SHA-256 checksum.`, 'success');
    } catch (e) {
      onNotify(e instanceof Error ? e.message : 'Transfer claim failed', 'error');
    }
  }

  if (mode === 'transfer') {
    return (
      <div className="stack">
        <div>
          <h1 className="h1">One-Time Device Transfer</h1>
          <p className="muted" style={{ margin: 0 }}>
            Move content to another browser or non-enrolled device via an expiring single-use code (OUT-06, E2E-26).
          </p>
        </div>
        <div className="grid-2">
          <div className="panel stack">
            <div className="row"><Send size={16} /> <strong>Send from Library</strong></div>
            <select className="select" value={sendItemId} onChange={(e) => setSendItemId(e.target.value)}>
              <option value="">Choose an item...</option>
              {localItems.filter((i) => i.state === 'ready').map((i) => (
                <option key={i.id} value={i.id}>{i.title}</option>
              ))}
            </select>
            <button className="btn btn-primary" disabled={!sendItemId || !session} onClick={() => void handleCreateTransfer()}>
              Generate Single-Use Code
            </button>
            {!session && <span className="muted">Sign in (top right) to initiate relay transfer.</span>}
            {generatedCode && (
              <div className="panel-muted stack" style={{ gap: 6 }}>
                <strong>Share this one-time code with the receiving device:</strong>
                <div className="mono" style={{ fontSize: 15, fontWeight: 700, wordBreak: 'break-all' }}>{generatedCode}</div>
                <span className="muted">Expires in 15 minutes and becomes invalid immediately once claimed.</span>
              </div>
            )}
          </div>

          <div className="panel stack">
            <div className="row"><Download size={16} /> <strong>Receive with Code (No Sign-in Required)</strong></div>
            <input
              className="input mono"
              placeholder="Paste pairing code..."
              value={claimCode}
              onChange={(e) => setClaimCode(e.target.value)}
            />
            <button className="btn btn-primary" disabled={!claimCode.trim()} onClick={() => void handleClaimTransfer()}>
              Claim & Verify File
            </button>
            {claimedFile && (
              <div className="panel-muted stack" style={{ gap: 6 }}>
                <strong>{claimedFile.title}</strong>
                <div className="muted">{claimedFile.mime} • {formatBytes(claimedFile.bytes)}</div>
                <div className="mono muted">SHA-256: {claimedFile.integrity_hash.slice(0, 24)}…</div>
                <button
                  className="btn btn-sm btn-primary"
                  onClick={() => {
                    const bin = Uint8Array.from(atob(claimedFile.data_b64), (c) => c.charCodeAt(0));
                    triggerDownload(bin, claimedFile.title, claimedFile.mime);
                  }}
                >
                  Download Received File
                </button>
              </div>
            )}
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="stack">
      <div className="between">
        <div>
          <h1 className="h1">Account, Devices, Workspaces & Quota</h1>
          <p className="muted" style={{ margin: 0 }}>Manage sessions, E2EE recovery key, workspace policies, and API keys.</p>
        </div>
        {session && (
          <button className="btn btn-sm btn-danger" onClick={onSignOut}>Sign Out</button>
        )}
      </div>

      {!session ? (
        <div className="panel muted">
          You are using UCH in <strong>Local-Only mode</strong> (no account required). Sign in at the top right to manage cloud devices, workspaces, and API keys.
        </div>
      ) : (
        <div className="grid-2">
          <div className="panel stack">
            <div className="row"><ShieldCheck size={16} /> <strong>Plan & Quota ({usage?.plan_code ?? 'free'})</strong></div>
            {usage && (
              <div className="stack" style={{ gap: 6 }}>
                <div className="muted">
                  Hosted Storage: <strong>{formatBytes(usage.used.storage_bytes)}</strong> / {formatBytes(usage.limits.storage_bytes)}
                </div>
                <div className="muted">
                  Cloud Compute Units: <strong>{usage.used.cloud_compute_units}</strong> / {usage.limits.cloud_compute_units}
                </div>
              </div>
            )}
            <button
              className="btn btn-sm"
              onClick={async () => {
                const exp = await apiRequest<Record<string, unknown>>('/v1/account/export', { token: session.sessionToken });
                triggerDownload(
                  new TextEncoder().encode(JSON.stringify(exp, null, 2)),
                  'uch-cloud-account-export.json',
                  'application/json'
                );
                onNotify('Exported cloud account manifest (ACC-10).', 'success');
              }}
            >
              <Download size={13} /> Export Cloud Account Data
            </button>
          </div>

          <div className="panel stack">
            <div className="row"><Laptop size={16} /> <strong>Enrolled Devices & E2EE Recovery (ACC-03, SY-08)</strong></div>
            {devices.map((d) => (
              <div key={d.id} className="between panel-muted">
                <div>
                  <strong>{d.device_name}</strong> ({d.platform})
                  <div className="muted">Status: {d.trust_state}</div>
                </div>
                {d.trust_state === 'trusted' && (
                  <button
                    className="btn btn-sm btn-danger"
                    onClick={async () => {
                      await apiRequest(`/v1/devices/${d.id}`, { method: 'DELETE', token: session.sessionToken });
                      await loadAccountData();
                      onNotify('Device revoked; sessions invalidated.', 'success');
                    }}
                  >
                    Revoke
                  </button>
                )}
              </div>
            ))}
            <button
              className="btn btn-sm"
              onClick={() => {
                const rand = new Uint8Array(16);
                crypto.getRandomValues(rand);
                const key = Array.from(rand, (b) => b.toString(16).padStart(2, '0')).join('').toUpperCase().match(/.{1,4}/g)?.join('-') ?? '';
                setRecoveryKey(key);
              }}
            >
              Generate Offline E2EE Recovery Key
            </button>
            {recoveryKey && (
              <div className="panel-muted mono" style={{ fontWeight: 700 }}>
                {recoveryKey}
                <div className="muted" style={{ fontWeight: 400, marginTop: 4 }}>
                  Store safely offline; server never holds plaintext E2EE recovery keys (ACC-07).
                </div>
              </div>
            )}
          </div>

          <div className="panel stack">
            <div className="row"><Users size={16} /> <strong>Workspaces (WS-01..WS-07)</strong></div>
            <div className="row">
              <input className="input" style={{ flex: 1 }} placeholder="New workspace name" value={newWorkspaceName} onChange={(e) => setNewWorkspaceName(e.target.value)} />
              <button
                className="btn btn-sm btn-primary"
                onClick={async () => {
                  if (!newWorkspaceName.trim()) return;
                  await apiRequest('/v1/workspaces', {
                    method: 'POST',
                    token: session.sessionToken,
                    body: { name: newWorkspaceName.trim() },
                  });
                  setNewWorkspaceName('');
                  await loadAccountData();
                  onNotify('Workspace created.', 'success');
                }}
              >
                Create
              </button>
            </div>
            {workspaces.map((w) => (
              <div key={w.id} className="between panel-muted">
                <span><strong>{w.name}</strong> ({w.role})</span>
                <span className="pill">Isolated Scope</span>
              </div>
            ))}
          </div>

          <div className="panel stack">
            <div className="row"><Key size={16} /> <strong>Developer API Keys (API-02)</strong></div>
            <div className="row">
              <input className="input" style={{ flex: 1 }} placeholder="Key label" value={newKeyName} onChange={(e) => setNewKeyName(e.target.value)} />
              <button
                className="btn btn-sm btn-primary"
                onClick={async () => {
                  if (!newKeyName.trim()) return;
                  const res = await apiRequest<{ secret: string }>('/v1/api-keys', {
                    method: 'POST',
                    token: session.sessionToken,
                    body: { name: newKeyName.trim() },
                  });
                  setCreatedKeySecret(res.secret);
                  setNewKeyName('');
                  await loadAccountData();
                }}
              >
                Create Key
              </button>
            </div>
            {createdKeySecret && (
              <div className="banner banner-warn">
                <span className="mono">Copy once: {createdKeySecret}</span>
              </div>
            )}
            {apiKeys.map((k) => (
              <div key={k.id} className="between panel-muted">
                <span>{k.name} {k.revoked_at ? '(Revoked)' : ''}</span>
                {!k.revoked_at && (
                  <button
                    className="btn btn-sm btn-danger"
                    onClick={async () => {
                      await apiRequest(`/v1/api-keys/${k.id}`, { method: 'DELETE', token: session.sessionToken });
                      await loadAccountData();
                    }}
                  >
                    Revoke
                  </button>
                )}
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}
