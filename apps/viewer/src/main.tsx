import { StrictMode, useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { formatBytes } from '@uch/core';
import { AlertTriangle, Copy, Download, ExternalLink, Lock, ShieldCheck } from 'lucide-react';
import './styles.css';

const API_ORIGIN =
  (import.meta as { env?: Record<string, string> }).env?.VITE_API_ORIGIN ?? 'http://localhost:4000';

interface ManifestItem {
  item_id: string;
  item_kind: 'content' | 'note' | 'separator' | 'external_url';
  title: string;
  mime?: string;
  bytes?: number;
  hosted_blob_id?: string;
  preview_url?: string;
  note_sanitized?: string;
  external_url?: string;
}

interface ManifestPayload {
  share_id: string;
  title: string;
  revision_id: string;
  revision_number: number;
  published_at: string;
  download_allowed: boolean;
  branding: { description?: string; show_attribution?: boolean };
  items: ManifestItem[];
}

function getInitialToken(): { token: string; grantToken: string } {
  const pathMatch = window.location.pathname.match(/\/s\/([^/]+)/);
  const params = new URLSearchParams(window.location.search);
  return {
    token: pathMatch ? decodeURIComponent(pathMatch[1]) : '',
    grantToken: params.get('g') ?? '',
  };
}

function ViewerApp() {
  const initial = getInitialToken();
  const [token, setToken] = useState(initial.token);
  const [tokenInput, setTokenInput] = useState(initial.token);
  const [grantToken] = useState(initial.grantToken);
  const [gate, setGate] = useState<string | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [password, setPassword] = useState('');
  const [otp, setOtp] = useState('');
  const [sessionToken, setSessionToken] = useState<string | null>(null);
  const [manifest, setManifest] = useState<ManifestPayload | null>(null);
  const [textPreviews, setTextPreviews] = useState<Record<string, string>>({});
  const [consent, setConsent] = useState<'pending' | 'consented' | 'refused'>('pending');
  const [reportOpen, setReportOpen] = useState(false);
  const [reportCat, setReportCat] = useState('other');
  const [reportNotes, setReportNotes] = useState('');
  const [reportResult, setReportResult] = useState<string | null>(null);

  const pseudonymRef = useRef<string>(
    typeof crypto.randomUUID === 'function' ? crypto.randomUUID() : String(Math.random())
  );

  async function sendEvent(
    eventType: string,
    extra?: { itemId?: string; metrics?: Record<string, unknown> },
    overrideManifest?: ManifestPayload,
    overrideConsent?: 'pending' | 'consented' | 'refused'
  ) {
    const m = overrideManifest ?? manifest;
    const c = overrideConsent ?? consent;
    if (!m || c === 'pending') return;
    try {
      await fetch(`${API_ORIGIN}/v1/events`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          event_type: eventType,
          share_id: m.share_id,
          revision_id: m.revision_id,
          item_id: extra?.itemId,
          consent_class: c === 'consented' ? 'consented' : 'refused',
          ...(c === 'consented' ? { session_pseudonym: pseudonymRef.current } : {}),
          metrics: extra?.metrics ?? {},
        }),
      });
    } catch {
      // telemetry best-effort
    }
  }

  async function loadManifest(accessTok: string) {
    const res = await fetch(`${API_ORIGIN}/v1/viewer/manifest`, {
      headers: { Authorization: `Bearer ${accessTok}` },
    });
    const data = await res.json();
    if (!res.ok) {
      throw new Error(data.message ?? 'Unable to load shared content');
    }
    setManifest(data as ManifestPayload);
    setGate(null);
    setErrorMsg(null);

    // Fetch safe text previews for text/HTML/SVG items (SH-23 serves escaped text/plain)
    for (const item of (data as ManifestPayload).items) {
      if (
        item.preview_url &&
        item.mime &&
        (item.mime.startsWith('text/') || item.mime === 'application/json' || item.mime === 'image/svg+xml')
      ) {
        fetch(item.preview_url)
          .then((r) => r.text())
          .then((txt) => setTextPreviews((p) => ({ ...p, [item.item_id]: txt.slice(0, 20000) })))
          .catch(() => {});
      }
    }
  }

  useEffect(() => {
    if (!token) return;
    setErrorMsg(null);
    setManifest(null);
    setSessionToken(null);

    void (async () => {
      try {
        const qs = grantToken ? `?g=${encodeURIComponent(grantToken)}` : '';
        const res = await fetch(`${API_ORIGIN}/v1/s/${encodeURIComponent(token)}${qs}`);
        const data = await res.json();
        if (!res.ok) {
          setErrorMsg(data.message ?? 'This share link is unavailable.');
          setGate(null);
          return;
        }
        if (data.gate === 'open' && data.access_session_token) {
          setSessionToken(data.access_session_token);
          await loadManifest(data.access_session_token);
        } else {
          setGate(data.gate);
        }
      } catch {
        setErrorMsg('Cannot reach share service.');
      }
    })();
  }, [token, grantToken]);

  // Active reading-time heartbeat when visible (AN-06)
  useEffect(() => {
    if (!manifest || consent === 'pending') return;
    const timer = setInterval(() => {
      if (document.visibilityState === 'visible') {
        void sendEvent('page_visible', { metrics: { active_ms: 10000 } });
      }
    }, 10000);
    return () => clearInterval(timer);
  }, [manifest?.share_id, consent]);

  async function handleUnlock(e: React.FormEvent) {
    e.preventDefault();
    setErrorMsg(null);
    try {
      const res = await fetch(`${API_ORIGIN}/v1/s/${encodeURIComponent(token)}/authorize`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          ...(gate === 'password_gated' ? { password } : {}),
          ...(gate === 'verified_recipients' ? { grant_token: grantToken, otp_code: otp } : {}),
        }),
      });
      const data = await res.json();
      if (!res.ok) {
        setErrorMsg(data.message ?? 'Verification failed');
        return;
      }
      setSessionToken(data.access_session_token);
      await loadManifest(data.access_session_token);
    } catch {
      setErrorMsg('Verification request failed.');
    }
  }

  async function handleDownload(item: ManifestItem) {
    if (!sessionToken || !item.hosted_blob_id) return;
    try {
      const res = await fetch(`${API_ORIGIN}/v1/viewer/download-authorizations`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${sessionToken}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({ blob_id: item.hosted_blob_id }),
      });
      const data = await res.json();
      if (!res.ok) {
        setErrorMsg(data.message ?? 'Download blocked');
        return;
      }
      void sendEvent('download_started', {
        itemId: item.item_id,
        metrics: { download_tx_id: data.download_tx_id },
      });
      const fileResp = await fetch(data.download_url);
      if (!fileResp.ok) throw new Error('Download stream expired or revoked');
      const blob = await fileResp.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = item.title;
      a.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      void sendEvent('download_completed_observable', {
        itemId: item.item_id,
        metrics: { download_tx_id: data.download_tx_id },
      });
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : 'Download failed');
    }
  }

  async function submitAbuseReport(e: React.FormEvent) {
    e.preventDefault();
    const res = await fetch(`${API_ORIGIN}/v1/abuse/reports`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ share_token: token, category: reportCat, notes: reportNotes }),
    });
    const data = await res.json();
    if (res.ok) {
      setReportResult(`Report logged (ID: ${data.report_id}).`);
      setReportNotes('');
    }
  }

  return (
    <div className="wrap">
      <header className="between">
        <div className="row">
          <ShieldCheck size={18} color="#0f52ba" />
          <strong>UCH Isolated Recipient Viewer</strong>
          <span className="pill">Origin Isolated (SH-23)</span>
        </div>
        {token && (
          <button className="btn" onClick={() => setReportOpen(!reportOpen)}>
            <AlertTriangle size={14} /> Report Abuse
          </button>
        )}
      </header>

      {!token && (
        <div className="card">
          <h1 style={{ margin: 0, fontSize: 20 }}>Open a Shared Link</h1>
          <p className="muted" style={{ margin: 0 }}>
            Paste a share token or open `/s/&lt;token&gt;` directly from a UCH Share link. No account required for public links.
          </p>
          <div className="row">
            <input
              className="input"
              style={{ flex: 1 }}
              placeholder="Share token..."
              value={tokenInput}
              onChange={(e) => setTokenInput(e.target.value)}
            />
            <button
              className="btn btn-primary"
              onClick={() => {
                const clean = tokenInput.split('/s/').pop()?.split('?')[0] ?? tokenInput;
                setToken(clean.trim());
              }}
            >
              Open Share
            </button>
          </div>
        </div>
      )}

      {errorMsg && (
        <div className="card" style={{ borderColor: '#f3c6c6', background: '#feecec' }} role="alert">
          <strong style={{ color: '#b91c1c' }}>{errorMsg}</strong>
          <span className="muted">Protected metadata is not exposed when links are invalid, expired, or revoked (REC-02).</span>
        </div>
      )}

      {gate && !manifest && (
        <form className="card" onSubmit={(e) => void handleUnlock(e)}>
          <div className="row">
            <Lock size={16} />
            <strong>Verification Required</strong>
          </div>
          <p className="muted" style={{ margin: 0 }}>
            {gate === 'password_gated'
              ? 'Enter the password provided by the sender.'
              : 'Enter the recipient verification OTP.'}
          </p>
          {gate === 'password_gated' ? (
            <input
              className="input"
              type="password"
              required
              autoFocus
              placeholder="Share password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
            />
          ) : (
            <input
              className="input mono"
              required
              autoFocus
              placeholder="6-digit OTP"
              value={otp}
              onChange={(e) => setOtp(e.target.value)}
            />
          )}
          <div>
            <button type="submit" className="btn btn-primary">Unlock Shared Content</button>
          </div>
        </form>
      )}

      {manifest && (
        <>
          {consent === 'pending' && (
            <div className="card" style={{ background: '#f0f2f6' }}>
              <strong>Privacy & Analytics Notice (REC-08 / E2E-17)</strong>
              <p className="muted" style={{ margin: 0 }}>
                The sender measures opens, previews, and downloads on this hosted viewer. Refusing optional analytics does not block viewing or permitted downloads.
              </p>
              <div className="row">
                <button
                  className="btn btn-primary"
                  onClick={() => {
                    setConsent('consented');
                    void sendEvent('viewer_open_confirmed', {}, manifest, 'consented');
                  }}
                >
                  Allow Analytics
                </button>
                <button
                  className="btn"
                  onClick={() => {
                    setConsent('refused');
                    void sendEvent('viewer_open_confirmed', {}, manifest, 'refused');
                  }}
                >
                  Decline Optional Analytics
                </button>
              </div>
            </div>
          )}

          <div className="card">
            <div className="between">
              <div>
                <h1 style={{ margin: 0, fontSize: 22 }}>{manifest.title}</h1>
                <div className="muted">
                  Revision #{manifest.revision_number} • Published {new Date(manifest.published_at).toLocaleString()}
                </div>
              </div>
              <span className="pill">
                {manifest.download_allowed ? 'Downloads Permitted' : 'View-Only Mode (SH-09)'}
              </span>
            </div>
            {manifest.branding?.description && <p style={{ margin: 0 }}>{manifest.branding.description}</p>}
          </div>

          {manifest.items.map((item) => (
            <div key={item.item_id} className="card">
              {item.item_kind === 'note' ? (
                <p style={{ margin: 0 }}>{item.note_sanitized}</p>
              ) : item.item_kind === 'external_url' ? (
                <div className="between">
                  <span className="mono">{item.external_url}</span>
                  <a className="btn" href={item.external_url} target="_blank" rel="noopener noreferrer nofollow">
                    <ExternalLink size={14} /> Open External URL
                  </a>
                </div>
              ) : (
                <>
                  <div className="between">
                    <div>
                      <strong>{item.title}</strong>
                      <div className="muted">
                        {item.mime} {item.bytes !== undefined ? `• ${formatBytes(item.bytes)}` : ''}
                      </div>
                    </div>
                    <div className="row">
                      {textPreviews[item.item_id] !== undefined && (
                        <button
                          className="btn"
                          onClick={() => {
                            void navigator.clipboard.writeText(textPreviews[item.item_id]);
                          }}
                        >
                          <Copy size={13} /> Copy Text
                        </button>
                      )}
                      {manifest.download_allowed && (
                        <button className="btn btn-primary" onClick={() => void handleDownload(item)}>
                          <Download size={14} /> Download
                        </button>
                      )}
                    </div>
                  </div>

                  {item.preview_url && item.mime?.startsWith('image/') && item.mime !== 'image/svg+xml' && (
                    <img
                      src={item.preview_url}
                      alt={item.title}
                      onLoad={() => void sendEvent('item_previewed', { itemId: item.item_id })}
                      style={{ maxWidth: '100%', maxHeight: 420, objectFit: 'contain', borderRadius: 6 }}
                    />
                  )}

                  {item.preview_url && item.mime === 'application/pdf' && (
                    <iframe
                      title={item.title}
                      src={item.preview_url}
                      onLoad={() => void sendEvent('item_previewed', { itemId: item.item_id })}
                      style={{ width: '100%', height: 460, border: '1px solid var(--border)', borderRadius: 6 }}
                    />
                  )}

                  {item.preview_url && item.mime?.startsWith('video/') && (
                    <video
                      controls
                      src={item.preview_url}
                      onPlay={() => void sendEvent('media_play', { itemId: item.item_id })}
                      onEnded={() => void sendEvent('media_complete', { itemId: item.item_id })}
                      style={{ width: '100%', maxHeight: 420, borderRadius: 6 }}
                    />
                  )}

                  {item.preview_url && item.mime?.startsWith('audio/') && (
                    <audio
                      controls
                      src={item.preview_url}
                      onPlay={() => void sendEvent('media_play', { itemId: item.item_id })}
                      onEnded={() => void sendEvent('media_complete', { itemId: item.item_id })}
                      style={{ width: '100%' }}
                    />
                  )}

                  {textPreviews[item.item_id] !== undefined && (
                    <pre
                      className="mono"
                      style={{
                        background: '#f7f8fa',
                        padding: 12,
                        borderRadius: 6,
                        border: '1px solid var(--border)',
                        whiteSpace: 'pre-wrap',
                        overflowX: 'auto',
                        margin: 0,
                      }}
                    >
                      {textPreviews[item.item_id]}
                    </pre>
                  )}
                </>
              )}
            </div>
          ))}
        </>
      )}

      {reportOpen && (
        <form className="card" onSubmit={(e) => void submitAbuseReport(e)}>
          <strong>Report Abuse (SH-18)</strong>
          <select className="select" value={reportCat} onChange={(e) => setReportCat(e.target.value)}>
            <option value="malware">Malware or unsafe file</option>
            <option value="phishing">Phishing or credential theft</option>
            <option value="copyright">Copyright infringement</option>
            <option value="harassment">Harassment</option>
            <option value="other">Other</option>
          </select>
          <textarea
            className="textarea"
            rows={3}
            placeholder="Describe the issue..."
            value={reportNotes}
            onChange={(e) => setReportNotes(e.target.value)}
          />
          <div className="row">
            <button type="submit" className="btn btn-danger">Submit Report</button>
            {reportResult && <span className="muted">{reportResult}</span>}
          </div>
        </form>
      )}
    </div>
  );
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <ViewerApp />
  </StrictMode>
);
