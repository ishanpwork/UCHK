import { useEffect, useState } from 'react';
import { BarChart3, Copy, Download, ExternalLink, QrCode, RefreshCw, ShieldOff, UserPlus } from 'lucide-react';
import { apiRequest, API_ORIGIN, type AuthSessionState, uploadBytesToCloud } from '../apiClient';
import { saveLocalItem, type LocalItemRecord } from '../localVault';
import { triggerDownload } from './ToolsView';

interface ShareRow {
  id: string;
  title: string;
  status: string;
  mode: string;
  download_allowed: number;
  max_downloads: number | null;
  view_count: number;
  download_count: number;
  viewer_url: string;
  published_revision_id: string | null;
  expires_at: string | null;
}

interface AnalyticsPayload {
  freshness_at: string;
  metric_definitions: Record<string, string>;
  summary: {
    raw_requests: number;
    qualified_opens: number;
    estimated_visitors: number;
    preview_events: number;
    download_starts: number;
    observable_download_completions: number;
    active_reading_ms: number;
    bot_prefetch_excluded: number;
    last_activity_at: string | null;
  };
}

interface Props {
  session: AuthSessionState | null;
  localItems: LocalItemRecord[];
  onRefreshLocal: () => void;
  onNotify: (msg: string, kind?: 'success' | 'warn' | 'error') => void;
}

export function SharesView({ session, localItems, onRefreshLocal, onNotify }: Props) {
  const [shares, setShares] = useState<ShareRow[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [qrSvg, setQrSvg] = useState<string | null>(null);
  const [analytics, setAnalytics] = useState<AnalyticsPayload | null>(null);

  // Policy edit fields
  const [mode, setMode] = useState('anyone_with_link');
  const [password, setPassword] = useState('');
  const [downloadAllowed, setDownloadAllowed] = useState(true);
  const [maxDownloads, setMaxDownloads] = useState('');
  const [recipientLabel, setRecipientLabel] = useState('');
  const [lastGrant, setLastGrant] = useState<{ recipient_url: string; verification_otp: string } | null>(null);
  const [replaceItemId, setReplaceItemId] = useState('');

  async function loadShares() {
    if (!session) return;
    try {
      const res = await apiRequest<{ shares: ShareRow[] }>('/v1/shares', { token: session.sessionToken });
      setShares(res.shares);
      if (!selectedId && res.shares.length > 0) setSelectedId(res.shares[0].id);
    } catch (e) {
      onNotify(e instanceof Error ? e.message : 'Failed to load shares', 'error');
    }
  }

  useEffect(() => {
    void loadShares();
  }, [session?.sessionToken]);

  const selectedShare = shares.find((s) => s.id === selectedId) ?? null;

  useEffect(() => {
    if (!session || !selectedShare) {
      setQrSvg(null);
      setAnalytics(null);
      return;
    }
    setMode(selectedShare.mode);
    setDownloadAllowed(selectedShare.download_allowed === 1);
    setMaxDownloads(selectedShare.max_downloads ? String(selectedShare.max_downloads) : '');
    setLastGrant(null);

    void (async () => {
      try {
        const qrRes = await fetch(`${API_ORIGIN}/v1/shares/${selectedShare.id}/qr`, {
          headers: { Authorization: `Bearer ${session.sessionToken}` },
        });
        if (qrRes.ok) setQrSvg(await qrRes.text());
        const an = await apiRequest<AnalyticsPayload>(`/v1/shares/${selectedShare.id}/analytics`, {
          token: session.sessionToken,
        });
        setAnalytics(an);
      } catch {
        // ignore transient refresh error
      }
    })();
  }, [selectedShare?.id, session?.sessionToken]);

  if (!session) {
    return (
      <div className="panel stack">
        <h1 className="h1">Hosted Shares & Analytics</h1>
        <p className="muted" style={{ margin: 0 }}>
          Sign in (top right) to publish hosted links, configure password/OTP gates, generate QR codes, and view engagement analytics.
        </p>
      </div>
    );
  }

  async function applyPolicy() {
    if (!selectedShare || !session) return;
    try {
      await apiRequest(`/v1/shares/${selectedShare.id}/policy`, {
        method: 'PATCH',
        token: session.sessionToken,
        body: {
          mode,
          ...(mode === 'password_gated' && password ? { password } : {}),
          download_allowed: downloadAllowed,
          max_downloads: maxDownloads ? Number(maxDownloads) : null,
        },
      });
      setPassword('');
      await loadShares();
      onNotify('Share access policy updated.', 'success');
    } catch (e) {
      onNotify(e instanceof Error ? e.message : 'Policy update failed', 'error');
    }
  }

  async function revokeShare() {
    if (!selectedShare || !session) return;
    await apiRequest(`/v1/shares/${selectedShare.id}/revoke`, {
      method: 'POST',
      token: session.sessionToken,
      body: {},
    });
    await loadShares();
    onNotify('Share revoked atomically. Future viewer/download requests are blocked.', 'success');
  }

  async function createGrant() {
    if (!selectedShare || !session || !recipientLabel.trim()) return;
    const res = await apiRequest<{ recipient_url: string; verification_otp: string }>(
      `/v1/shares/${selectedShare.id}/grants`,
      {
        method: 'POST',
        token: session.sessionToken,
        body: { recipient_label: recipientLabel.trim() },
      }
    );
    setLastGrant(res);
    setRecipientLabel('');
    onNotify('Created recipient-specific link & OTP.', 'success');
  }

  async function replacePublishedItem() {
    if (!selectedShare || !session || !replaceItemId) return;
    const item = localItems.find((i) => i.id === replaceItemId);
    if (!item) return;
    let cloudId = item.cloudObjectId;
    if (!cloudId) {
      const ver = item.versions.find((v) => v.id === item.currentVersionId) ?? item.versions[0];
      const up = await uploadBytesToCloud(session.sessionToken, item.title, ver.mime, ver.data, item.title);
      cloudId = up.id;
      await saveLocalItem({ ...item, cloudObjectId: cloudId, storageLocation: 'synced' });
      onRefreshLocal();
    }
    await apiRequest(`/v1/shares/${selectedShare.id}/publish`, {
      method: 'POST',
      token: session.sessionToken,
      body: { object_ids: [cloudId] },
    });
    await loadShares();
    onNotify('Published new revision atomically without changing the share URL (SH-07).', 'success');
  }

  async function exportAnalyticsCsv() {
    if (!selectedShare || !session) return;
    const res = await fetch(`${API_ORIGIN}/v1/analytics/exports`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${session.sessionToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ share_id: selectedShare.id }),
    });
    const csv = await res.text();
    triggerDownload(new TextEncoder().encode(csv), `analytics-${selectedShare.id}.csv`, 'text/csv');
  }

  return (
    <div className="stack">
      <div className="between">
        <div>
          <h1 className="h1">Hosted Shares & Post-Share Analytics</h1>
          <p className="muted" style={{ margin: 0 }}>
            Public links open in the isolated Viewer origin (`localhost:3001`) with no recipient sign-up wall.
          </p>
        </div>
        <button className="btn btn-sm" onClick={() => void loadShares()}>
          <RefreshCw size={13} /> Refresh
        </button>
      </div>

      <div className="split-workspace">
        <div className="item-list">
          {shares.length === 0 ? (
            <div className="panel muted">
              No hosted shares yet. Select any item in Library and click <strong>Share Link</strong>.
            </div>
          ) : (
            shares.map((s) => (
              <button
                key={s.id}
                type="button"
                className="item-row"
                data-selected={selectedShare?.id === s.id}
                onClick={() => setSelectedId(s.id)}
              >
                <div>
                  <strong>{s.title}</strong>
                  <div className="muted">
                    {s.mode} • {s.view_count} views • {s.download_count} downloads
                  </div>
                </div>
                <span className={`pill ${s.status === 'active' ? 'pill-local' : 'pill-danger'}`}>
                  {s.status}
                </span>
              </button>
            ))
          )}
        </div>

        <div className="panel stack">
          {!selectedShare ? (
            <div className="muted">Select a share to manage access, QR code, revisions, or analytics.</div>
          ) : (
            <>
              <div className="between">
                <strong style={{ fontSize: 16 }}>{selectedShare.title}</strong>
                {selectedShare.status === 'active' && (
                  <button className="btn btn-sm btn-danger" onClick={() => void revokeShare()}>
                    <ShieldOff size={13} /> Revoke Link
                  </button>
                )}
              </div>

              <div className="panel-muted stack" style={{ gap: 8 }}>
                <div className="mono" style={{ wordBreak: 'break-all' }}>{selectedShare.viewer_url}</div>
                <div className="row">
                  <button
                    className="btn btn-sm"
                    onClick={() => {
                      void navigator.clipboard.writeText(selectedShare.viewer_url);
                      onNotify('Copied viewer link.', 'success');
                    }}
                  >
                    <Copy size={13} /> Copy URL
                  </button>
                  <a className="btn btn-sm btn-primary" href={selectedShare.viewer_url} target="_blank" rel="noreferrer">
                    <ExternalLink size={13} /> Open Recipient Viewer
                  </a>
                </div>
              </div>

              {qrSvg && (
                <div className="row">
                  <div
                    style={{ width: 112, height: 112, border: '1px solid var(--border)', borderRadius: 6, overflow: 'hidden', background: '#fff' }}
                    dangerouslySetInnerHTML={{ __html: qrSvg }}
                  />
                  <div className="stack" style={{ gap: 4, flex: 1 }}>
                    <div className="row"><QrCode size={14} /> <strong>Scannable Share QR (OUT-10)</strong></div>
                    <span className="muted">Points directly to the public/gated viewer URL, never a private internal path.</span>
                  </div>
                </div>
              )}

              {/* Access Policy Controls */}
              <div className="panel-muted stack" style={{ gap: 8 }}>
                <strong style={{ fontSize: 13 }}>Access Control (SH-02..SH-10)</strong>
                <select className="select" value={mode} onChange={(e) => setMode(e.target.value)}>
                  <option value="anyone_with_link">Anyone with link (bearer access)</option>
                  <option value="password_gated">Password-gated</option>
                  <option value="verified_recipients">Named verified recipients (grant + OTP)</option>
                  <option value="disabled">Disabled</option>
                </select>
                {mode === 'password_gated' && (
                  <input
                    className="input"
                    type="password"
                    placeholder="Set new share password"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                  />
                )}
                <div className="row">
                  <label className="row">
                    <input type="checkbox" checked={downloadAllowed} onChange={(e) => setDownloadAllowed(e.target.checked)} />
                    <span>Allow downloads</span>
                  </label>
                  <input
                    className="input"
                    style={{ maxWidth: 150 }}
                    type="number"
                    placeholder="Max downloads"
                    value={maxDownloads}
                    onChange={(e) => setMaxDownloads(e.target.value)}
                  />
                </div>
                <button className="btn btn-sm btn-primary" onClick={() => void applyPolicy()}>Save Policy</button>
              </div>

              {/* Recipient-specific link */}
              <div className="panel-muted stack" style={{ gap: 8 }}>
                <strong style={{ fontSize: 13 }}>Recipient-Specific Link / OTP (SH-13)</strong>
                <div className="row">
                  <input
                    className="input"
                    style={{ flex: 1 }}
                    placeholder="Recipient label (e.g. Acme Legal)"
                    value={recipientLabel}
                    onChange={(e) => setRecipientLabel(e.target.value)}
                  />
                  <button className="btn btn-sm" onClick={() => void createGrant()}>
                    <UserPlus size={13} /> Issue
                  </button>
                </div>
                {lastGrant && (
                  <div className="stack" style={{ gap: 4 }}>
                    <div className="mono" style={{ wordBreak: 'break-all' }}>{lastGrant.recipient_url}</div>
                    <div className="muted">Verification OTP (for verified mode): <strong>{lastGrant.verification_otp}</strong></div>
                  </div>
                )}
              </div>

              {/* Atomic Replace without changing URL (SH-07) */}
              <div className="panel-muted stack" style={{ gap: 8 }}>
                <strong style={{ fontSize: 13 }}>Update Content Without Changing URL (SH-07)</strong>
                <div className="row">
                  <select className="select" style={{ flex: 1 }} value={replaceItemId} onChange={(e) => setReplaceItemId(e.target.value)}>
                    <option value="">Select replacement from Library...</option>
                    {localItems.filter((i) => i.state === 'ready').map((i) => (
                      <option key={i.id} value={i.id}>{i.title}</option>
                    ))}
                  </select>
                  <button className="btn btn-sm" disabled={!replaceItemId} onClick={() => void replacePublishedItem()}>
                    Publish Revision
                  </button>
                </div>
              </div>

              {/* Engagement Analytics (AN-01..AN-11) */}
              {analytics && (
                <div className="stack" style={{ gap: 8 }}>
                  <div className="between">
                    <div className="row"><BarChart3 size={15} /> <strong>Engagement Analytics (Bot-Filtered)</strong></div>
                    <button className="btn btn-sm" onClick={() => void exportAnalyticsCsv()}>
                      <Download size={12} /> CSV
                    </button>
                  </div>
                  <div className="grid-2" style={{ gap: 8 }}>
                    <div className="panel-muted">
                      <div className="muted">Qualified Opens</div>
                      <strong style={{ fontSize: 18 }}>{analytics.summary.qualified_opens}</strong>
                    </div>
                    <div className="panel-muted">
                      <div className="muted">Est. Consented Visitors</div>
                      <strong style={{ fontSize: 18 }}>{analytics.summary.estimated_visitors}</strong>
                    </div>
                    <div className="panel-muted">
                      <div className="muted">Downloads (Start / Done)</div>
                      <strong style={{ fontSize: 18 }}>
                        {analytics.summary.download_starts} / {analytics.summary.observable_download_completions}
                      </strong>
                    </div>
                    <div className="panel-muted">
                      <div className="muted">Bots Filtered / Active Read</div>
                      <strong style={{ fontSize: 18 }}>
                        {analytics.summary.bot_prefetch_excluded} bots • {Math.round(analytics.summary.active_reading_ms / 1000)}s
                      </strong>
                    </div>
                  </div>
                </div>
              )}
            </>
          )}
        </div>
      </div>
    </div>
  );
}
