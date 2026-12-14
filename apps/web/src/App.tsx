import { useEffect, useState } from 'react';
import {
  ArrowLeftRight,
  FolderKanban,
  Library,
  PauseCircle,
  PlayCircle,
  Search,
  Settings,
  Share2,
  UserCheck,
  Wrench,
} from 'lucide-react';
import {
  apiRequest,
  loadStoredSession,
  saveStoredSession,
  type AuthSessionState,
} from './apiClient';
import {
  listLocalItems,
  listSnippets,
  type LocalItemRecord,
  type LocalSnippetRecord,
} from './localVault';
import { ToolsView } from './components/ToolsView';
import { LibraryView } from './components/LibraryView';
import { ComposerView } from './components/ComposerView';
import { SharesView } from './components/SharesView';
import { TransferAndSettingsView } from './components/TransferAndSettingsView';
import { QuickPanelModal } from './components/QuickPanelModal';

type NavTab = 'library' | 'tools' | 'composer' | 'shares' | 'transfer' | 'settings';

export function App() {
  const [nav, setNav] = useState<NavTab>('library');
  const [items, setItems] = useState<LocalItemRecord[]>([]);
  const [snippets, setSnippets] = useState<LocalSnippetRecord[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [capturePaused, setCapturePaused] = useState<boolean>(
    () => localStorage.getItem('uch_capture_paused') === 'true'
  );
  const [quickOpen, setQuickOpen] = useState(false);
  const [session, setSession] = useState<AuthSessionState | null>(() => loadStoredSession());
  const [authModalOpen, setAuthModalOpen] = useState(false);
  const [authEmail, setAuthEmail] = useState('');
  const [toast, setToast] = useState<{ msg: string; kind: 'success' | 'warn' | 'error' } | null>(null);

  function notify(msg: string, kind: 'success' | 'warn' | 'error' = 'success') {
    setToast({ msg, kind });
  }

  async function refreshLocal() {
    const [it, sn] = await Promise.all([listLocalItems(), listSnippets()]);
    setItems(it);
    setSnippets(sn);
  }

  useEffect(() => {
    void refreshLocal();
  }, []);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setQuickOpen((v) => !v);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

  function toggleCapture() {
    const next = !capturePaused;
    setCapturePaused(next);
    localStorage.setItem('uch_capture_paused', String(next));
    notify(next ? 'Capture paused across this browser session (ACC-06).' : 'Capture active.', 'warn');
  }

  async function handleSignIn(e: React.FormEvent) {
    e.preventDefault();
    if (!authEmail.trim()) return;
    try {
      const res = await apiRequest<{
        session_token: string;
        account: AuthSessionState['account'];
        device: AuthSessionState['device'];
      }>('/v1/auth/session', {
        method: 'POST',
        body: { email: authEmail.trim(), device_name: 'Web Workspace', platform: 'web' },
      });
      const nextSession: AuthSessionState = {
        sessionToken: res.session_token,
        account: res.account,
        device: res.device,
      };
      saveStoredSession(nextSession);
      setSession(nextSession);
      setAuthModalOpen(false);
      setAuthEmail('');
      notify(`Signed in as ${res.account.email}`, 'success');
    } catch (err) {
      notify(err instanceof Error ? err.message : 'Sign-in failed (is API server running?)', 'error');
    }
  }

  async function handleSignOut() {
    if (session) {
      try {
        await apiRequest('/v1/auth/logout', { method: 'POST', token: session.sessionToken, body: {} });
      } catch {
        // ignore offline logout
      }
    }
    saveStoredSession(null);
    setSession(null);
    notify('Signed out; local-only vault items remain on this device.', 'success');
  }

  return (
    <div className="app-shell">
      <aside className="sidebar" aria-label="Main navigation">
        <div className="brand">
          <div className="brand-mark">U</div>
          <div>
            <div className="brand-title">Universal Content Hub</div>
            <div className="brand-sub">Local-first • Private by default</div>
          </div>
        </div>

        <nav className="nav-list">
          {(
            [
              ['library', 'Library', Library],
              ['tools', 'Tools', Wrench],
              ['composer', 'Composer', FolderKanban],
              ['shares', 'Shares', Share2],
              ['transfer', 'Transfer', ArrowLeftRight],
              ['settings', 'Settings', Settings],
            ] as const
          ).map(([id, label, Icon]) => (
            <button
              key={id}
              type="button"
              className="nav-btn"
              aria-current={nav === id ? 'page' : undefined}
              onClick={() => setNav(id)}
            >
              <Icon size={16} />
              <span>{label}</span>
            </button>
          ))}
        </nav>

        <div className="panel-muted stack" style={{ marginTop: 'auto', gap: 6 }}>
          <strong style={{ fontSize: 12 }}>Privacy Boundary</strong>
          <span className="muted" style={{ fontSize: 12 }}>
            Local tools & library never upload bytes until you click Sync or Share.
          </span>
        </div>
      </aside>

      <div className="main-area">
        <header className="topbar">
          <div className="row">
            <button className="btn btn-sm" onClick={() => setQuickOpen(true)}>
              <Search size={13} /> Quick Panel (⌘K)
            </button>
            <button
              className={`btn btn-sm ${capturePaused ? 'btn-danger' : ''}`}
              onClick={toggleCapture}
              title="Toggle capture pause"
            >
              {capturePaused ? <PlayCircle size={13} /> : <PauseCircle size={13} />}
              {capturePaused ? 'Capture Paused' : 'Capture Active'}
            </button>
          </div>

          <div className="topbar-actions">
            {session ? (
              <span className="pill pill-accent">
                <UserCheck size={12} /> {session.account.email}
              </span>
            ) : (
              <button className="btn btn-sm btn-primary" onClick={() => setAuthModalOpen(true)}>
                Sign in for Sync & Hosted Shares
              </button>
            )}
          </div>
        </header>

        <main className="content-body stack">
          {toast && (
            <div
              className={`banner ${
                toast.kind === 'error' ? 'banner-error' : toast.kind === 'warn' ? 'banner-warn' : 'banner-success'
              }`}
              role="status"
            >
              <span>{toast.msg}</span>
              <button className="btn btn-sm" onClick={() => setToast(null)}>Dismiss</button>
            </div>
          )}

          {nav === 'library' && (
            <LibraryView
              items={items}
              snippets={snippets}
              selectedId={selectedId}
              onSelectId={setSelectedId}
              capturePaused={capturePaused}
              session={session}
              onRefresh={() => void refreshLocal()}
              onOpenShareCreated={() => setNav('shares')}
              onNotify={notify}
            />
          )}

          {nav === 'tools' && (
            <ToolsView onLibraryChanged={() => void refreshLocal()} onNotify={notify} />
          )}

          {nav === 'composer' && (
            <ComposerView
              items={items}
              session={session}
              onRefresh={() => void refreshLocal()}
              onSharePublished={() => setNav('shares')}
              onNotify={notify}
            />
          )}

          {nav === 'shares' && (
            <SharesView
              session={session}
              localItems={items}
              onRefreshLocal={() => void refreshLocal()}
              onNotify={notify}
            />
          )}

          {(nav === 'transfer' || nav === 'settings') && (
            <TransferAndSettingsView
              mode={nav}
              session={session}
              localItems={items}
              onRefreshLocal={() => void refreshLocal()}
              onSignOut={() => void handleSignOut()}
              onNotify={notify}
            />
          )}
        </main>
      </div>

      <QuickPanelModal
        open={quickOpen}
        onClose={() => setQuickOpen(false)}
        items={items}
        onSelectItem={(id) => {
          setSelectedId(id);
          setNav('library');
        }}
        onNotify={notify}
      />

      {authModalOpen && (
        <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="Sign in">
          <form className="modal stack" style={{ maxWidth: 420 }} onSubmit={(e) => void handleSignIn(e)}>
            <h2 className="h2" style={{ margin: 0 }}>Sign in to UCH Cloud</h2>
            <p className="muted" style={{ margin: 0 }}>
              Local tools & your private library work without an account. Sign in to enable hosted share links, analytics, and cross-device transfers.
            </p>
            <input
              className="input"
              type="email"
              required
              autoFocus
              placeholder="you@example.com"
              value={authEmail}
              onChange={(e) => setAuthEmail(e.target.value)}
            />
            <div className="row" style={{ justifyContent: 'flex-end' }}>
              <button type="button" className="btn" onClick={() => setAuthModalOpen(false)}>Cancel</button>
              <button type="submit" className="btn btn-primary">Continue</button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
}
