import { useMemo, useState } from 'react';
import {
  DEFAULT_DESTINATION_PROFILES,
  extractPlaceholders,
  formatBytes,
  opaqueId,
  resolveCapabilities,
  resolveSnippetPlaceholders,
} from '@uch/core';
import {
  ClipboardPaste,
  CloudUpload,
  Copy,
  Download,
  Pin,
  Plus,
  Share2,
  Sparkles,
  Trash2,
} from 'lucide-react';
import {
  deleteLocalItemPermanently,
  ingestLocalFile,
  ingestLocalText,
  saveLocalItem,
  saveSnippet,
  type LocalItemRecord,
  type LocalSnippetRecord,
} from '../localVault';
import { apiRequest, type AuthSessionState, uploadBytesToCloud } from '../apiClient';
import { triggerDownload } from './ToolsView';

interface Props {
  items: LocalItemRecord[];
  snippets: LocalSnippetRecord[];
  selectedId: string | null;
  onSelectId: (id: string | null) => void;
  capturePaused: boolean;
  session: AuthSessionState | null;
  onRefresh: () => void;
  onOpenShareCreated: () => void;
  onNotify: (msg: string, kind?: 'success' | 'warn' | 'error') => void;
}

export function LibraryView({
  items,
  snippets,
  selectedId,
  onSelectId,
  capturePaused,
  session,
  onRefresh,
  onOpenShareCreated,
  onNotify,
}: Props) {
  const [search, setSearch] = useState('');
  const [typeFilter, setTypeFilter] = useState('all');
  const [showTrash, setShowTrash] = useState(false);
  const [pasteTitle, setPasteTitle] = useState('');
  const [pasteBody, setPasteBody] = useState('');
  const [sensitivePending, setSensitivePending] = useState<{ title: string; text: string; reason: string } | null>(null);
  const [destId, setDestId] = useState('email_10mb');

  // Snippets state
  const [snipTitle, setSnipTitle] = useState('');
  const [snipBody, setSnipBody] = useState('Hi {{client}}, please review {{document}} by {{date}}.');
  const [activeSnippet, setActiveSnippet] = useState<LocalSnippetRecord | null>(null);
  const [snipVars, setSnipVars] = useState<Record<string, string>>({});

  const visibleItems = useMemo(() => {
    return items.filter((item) => {
      if (showTrash ? item.state !== 'trashed' : item.state === 'trashed') return false;
      if (typeFilter !== 'all' && item.logicalType !== typeFilter) return false;
      if (search.trim()) {
        const q = search.toLowerCase();
        const ver = item.versions.find((v) => v.id === item.currentVersionId) ?? item.versions[0];
        const previewTxt =
          ver.mime.startsWith('text/') || ver.mime === 'application/json'
            ? new TextDecoder().decode(ver.data).slice(0, 2000).toLowerCase()
            : '';
        if (
          !item.title.toLowerCase().includes(q) &&
          !item.tags.some((t) => t.toLowerCase().includes(q)) &&
          !previewTxt.includes(q)
        ) {
          return false;
        }
      }
      return true;
    });
  }, [items, showTrash, typeFilter, search]);

  const selectedItem = items.find((i) => i.id === selectedId) ?? null;
  const selectedVersion = selectedItem
    ? selectedItem.versions.find((v) => v.id === selectedItem.currentVersionId) ?? selectedItem.versions[0]
    : null;

  async function handleFiles(fileList: FileList | null) {
    if (!fileList || fileList.length === 0) return;
    if (capturePaused) {
      onNotify('Capture is paused. Resume capture in the top bar or import explicitly after resuming.', 'warn');
      return;
    }
    let count = 0;
    for (const f of Array.from(fileList)) {
      await ingestLocalFile(f, 'file_picker');
      count++;
    }
    onRefresh();
    onNotify(`Imported ${count} file(s) into Private Local Library.`, 'success');
  }

  async function handleAddText(forceSensitive = false) {
    if (capturePaused) {
      onNotify('Capture is paused. Resume capture in the top bar first.', 'warn');
      return;
    }
    const body = sensitivePending ? sensitivePending.text : pasteBody;
    const title = sensitivePending ? sensitivePending.title : pasteTitle;
    if (!body.trim()) return;
    try {
      const created = await ingestLocalText(title, body, { allowSensitive: forceSensitive });
      setPasteTitle('');
      setPasteBody('');
      setSensitivePending(null);
      onRefresh();
      onSelectId(created.id);
      onNotify(`Saved "${created.title}" privately.`, 'success');
    } catch (e) {
      const msg = e instanceof Error ? e.message : 'Failed to save clip';
      if (msg.startsWith('SENSITIVE_BLOCKED:')) {
        setSensitivePending({ title, text: body, reason: msg.replace('SENSITIVE_BLOCKED:', '') });
      } else {
        onNotify(msg, 'error');
      }
    }
  }

  async function handleClipboardButton() {
    try {
      const txt = await navigator.clipboard.readText();
      if (!txt) {
        onNotify('Clipboard is empty or non-text.', 'warn');
        return;
      }
      setPasteBody(txt);
      if (!pasteTitle) setPasteTitle('Clipboard clip');
      onNotify('Read text from clipboard. Review and click Save Clip.', 'success');
    } catch {
      onNotify('Browser blocked automatic clipboard read; paste manually into the box below (IN-04).', 'warn');
    }
  }

  async function handleTogglePin(item: LocalItemRecord) {
    await saveLocalItem({ ...item, isPinned: !item.isPinned, updatedAt: new Date().toISOString() });
    onRefresh();
  }

  async function handleTrashOrDelete(item: LocalItemRecord) {
    if (item.state === 'trashed') {
      await deleteLocalItemPermanently(item.id);
      if (selectedId === item.id) onSelectId(null);
      onRefresh();
      onNotify('Permanently erased from local library.', 'success');
    } else {
      await saveLocalItem({ ...item, state: 'trashed', updatedAt: new Date().toISOString() });
      onRefresh();
      onNotify('Moved to Trash.', 'success');
    }
  }

  async function handleSyncItem(item: LocalItemRecord): Promise<string | null> {
    if (!session) {
      onNotify('Sign in (top right) to sync or publish items to the cloud.', 'warn');
      return null;
    }
    if (item.state === 'quarantined') {
      onNotify('Quarantined files cannot be published or synced as safe assets.', 'error');
      return null;
    }
    if (item.cloudObjectId) return item.cloudObjectId;
    const ver = item.versions.find((v) => v.id === item.currentVersionId) ?? item.versions[0];
    try {
      const uploaded = await uploadBytesToCloud(
        session.sessionToken,
        item.title,
        ver.mime,
        ver.data,
        item.title
      );
      await saveLocalItem({
        ...item,
        cloudObjectId: uploaded.id,
        storageLocation: 'synced',
        updatedAt: new Date().toISOString(),
      });
      onRefresh();
      onNotify(`Synced "${item.title}" to your cloud account.`, 'success');
      return uploaded.id;
    } catch (e) {
      onNotify(e instanceof Error ? e.message : 'Sync failed', 'error');
      return null;
    }
  }

  async function handleQuickPublishShare(item: LocalItemRecord) {
    const cloudId = await handleSyncItem(item);
    if (!cloudId || !session) return;
    try {
      const created = await apiRequest<{ id: string; viewer_url: string }>('/v1/shares', {
        method: 'POST',
        token: session.sessionToken,
        body: { title: item.title, object_ids: [cloudId], mode: 'anyone_with_link' },
      });
      await apiRequest(`/v1/shares/${created.id}/publish`, {
        method: 'POST',
        token: session.sessionToken,
        body: {},
      });
      onNotify(`Published Hosted Share! Open Shares tab to configure access or copy link.`, 'success');
      onOpenShareCreated();
    } catch (e) {
      onNotify(e instanceof Error ? e.message : 'Failed to publish share', 'error');
    }
  }

  async function handleCreateSnippet() {
    if (!snipTitle.trim() || !snipBody.trim()) return;
    const placeholders = extractPlaceholders(snipBody);
    await saveSnippet({
      id: opaqueId('snp'),
      title: snipTitle.trim(),
      bodyTemplate: snipBody,
      placeholders,
      updatedAt: new Date().toISOString(),
    });
    setSnipTitle('');
    onRefresh();
    onNotify('Saved reusable snippet.', 'success');
  }

  function handleResolveSnippet() {
    if (!activeSnippet) return;
    try {
      const resolved = resolveSnippetPlaceholders(activeSnippet.bodyTemplate, snipVars);
      void navigator.clipboard.writeText(resolved);
      onNotify('Resolved snippet and copied to clipboard (LIB-18).', 'success');
    } catch (e) {
      onNotify(e instanceof Error ? e.message : 'Missing placeholder values', 'error');
    }
  }

  const destProfile = DEFAULT_DESTINATION_PROFILES.find((d) => d.id === destId) ?? DEFAULT_DESTINATION_PROFILES[0];

  return (
    <div className="stack">
      <div className="between">
        <div>
          <h1 className="h1">Private Content Library</h1>
          <p className="muted" style={{ margin: 0 }}>
            Local-first vault. All new items stay private on your device unless you explicitly sync or publish.
          </p>
        </div>
        <div className="row">
          <button
            className="btn btn-sm"
            onClick={() => {
              const manifest = {
                exported_at: new Date().toISOString(),
                items: items.map((i) => ({
                  id: i.id,
                  title: i.title,
                  logicalType: i.logicalType,
                  versions: i.versions.map((v) => ({
                    id: v.id,
                    mime: v.mime,
                    bytes: v.bytes,
                    hashSha256: v.hashSha256,
                    kind: v.kind,
                  })),
                })),
              };
              triggerDownload(
                new TextEncoder().encode(JSON.stringify(manifest, null, 2)),
                'uch-local-export-manifest.json',
                'application/json'
              );
              onNotify('Exported portable library manifest (LIB-16).', 'success');
            }}
          >
            <Download size={13} /> Export Manifest
          </button>
          <button className={`btn btn-sm ${showTrash ? 'btn-primary' : ''}`} onClick={() => setShowTrash(!showTrash)}>
            <Trash2 size={13} /> {showTrash ? 'Viewing Trash' : 'Trash'}
          </button>
        </div>
      </div>

      {/* Capture / Import Strip */}
      <div className="grid-2">
        <div className="panel stack">
          <div className="between">
            <strong>Quick Capture (Text / URL / Table)</strong>
            <button className="btn btn-sm" onClick={() => void handleClipboardButton()}>
              <ClipboardPaste size={13} /> Paste from Clipboard
            </button>
          </div>
          <input
            className="input"
            placeholder="Title (optional)"
            value={pasteTitle}
            onChange={(e) => setPasteTitle(e.target.value)}
          />
          <textarea
            className="textarea"
            rows={3}
            placeholder="Paste text, links, notes, or TSV/CSV rows..."
            value={pasteBody}
            onChange={(e) => setPasteBody(e.target.value)}
          />
          {sensitivePending && (
            <div className="banner banner-warn">
              <span>
                <strong>Sensitive data suppressed (IN-03):</strong> {sensitivePending.reason}
              </span>
              <div className="row">
                <button className="btn btn-sm" onClick={() => setSensitivePending(null)}>Discard</button>
                <button className="btn btn-sm btn-danger" onClick={() => void handleAddText(true)}>Save Anyway</button>
              </div>
            </div>
          )}
          <button className="btn btn-primary" disabled={!pasteBody.trim()} onClick={() => void handleAddText(false)}>
            <Plus size={14} /> Save Clip to Private Library
          </button>
        </div>

        <label
          className="dropzone stack"
          style={{ justifyContent: 'center' }}
          onDragOver={(e) => e.preventDefault()}
          onDrop={(e) => {
            e.preventDefault();
            void handleFiles(e.dataTransfer.files);
          }}
        >
          <input type="file" multiple style={{ display: 'none' }} onChange={(e) => void handleFiles(e.target.files)} />
          <strong>Drop files here or click to import</strong>
          <span className="muted">
            PDFs, images, text, tables, archives, media — magic-byte verified locally (IN-14).
          </span>
        </label>
      </div>

      {/* Search & Filters */}
      <div className="row">
        <input
          className="input"
          style={{ maxWidth: 320 }}
          placeholder="Search title, tags, or text..."
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />
        <select className="select" style={{ maxWidth: 180 }} value={typeFilter} onChange={(e) => setTypeFilter(e.target.value)}>
          <option value="all">All types</option>
          <option value="text">Text</option>
          <option value="rich_text">Rich text / HTML</option>
          <option value="url">Links</option>
          <option value="table">Tables</option>
          <option value="image">Images</option>
          <option value="pdf">PDFs</option>
          <option value="archive">Archives</option>
        </select>
        <span className="muted">{visibleItems.length} item(s)</span>
      </div>

      {/* Main Split View: List + Single-Item Inspector */}
      <div className="split-workspace">
        <div className="item-list">
          {visibleItems.length === 0 ? (
            <div className="panel muted">
              No items match your current view. Import a file, paste a clip, or run a Local Tool to save items here.
            </div>
          ) : (
            visibleItems.map((item) => {
              const ver = item.versions.find((v) => v.id === item.currentVersionId) ?? item.versions[0];
              return (
                <button
                  key={item.id}
                  type="button"
                  className="item-row"
                  data-selected={selectedItem?.id === item.id}
                  onClick={() => onSelectId(item.id)}
                >
                  <div style={{ minWidth: 0 }}>
                    <div className="row" style={{ gap: 6 }}>
                      {item.isPinned && <Pin size={13} color="var(--accent)" />}
                      <strong style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                        {item.title}
                      </strong>
                    </div>
                    <div className="muted">
                      {item.logicalType} • {formatBytes(ver.bytes)} • {item.versions.length} version(s)
                    </div>
                  </div>
                  <div className="row">
                    {item.state === 'quarantined' ? (
                      <span className="pill pill-danger">Quarantined</span>
                    ) : (
                      <span className={`pill ${item.storageLocation === 'synced' ? 'pill-accent' : 'pill-local'}`}>
                        {item.storageLocation === 'synced' ? 'Synced' : 'Local Only'}
                      </span>
                    )}
                  </div>
                </button>
              );
            })
          )}
        </div>

        {/* Single-Item Detail Inspector (Principle #2: Single-item first) */}
        <div className="panel stack">
          {!selectedItem || !selectedVersion ? (
            <div className="muted">Select an item to preview, inspect version lineage, check destination limits, or share.</div>
          ) : (
            <>
              <div className="between">
                <strong style={{ fontSize: 16 }}>{selectedItem.title}</strong>
                <div className="row">
                  <button
                    className="btn btn-sm"
                    title="Pin / Unpin"
                    onClick={() => void handleTogglePin(selectedItem)}
                  >
                    <Pin size={13} /> {selectedItem.isPinned ? 'Unpin' : 'Pin'}
                  </button>
                  {selectedItem.state === 'trashed' && (
                    <button
                      className="btn btn-sm btn-primary"
                      onClick={async () => {
                        await saveLocalItem({ ...selectedItem, state: 'ready', updatedAt: new Date().toISOString() });
                        onRefresh();
                      }}
                    >
                      Restore
                    </button>
                  )}
                  <button
                    className="btn btn-sm btn-danger"
                    onClick={() => void handleTrashOrDelete(selectedItem)}
                  >
                    <Trash2 size={13} /> {selectedItem.state === 'trashed' ? 'Erase' : 'Trash'}
                  </button>
                </div>
              </div>

              <div className="row">
                <span className="pill">{selectedVersion.mime}</span>
                <span className="pill">{formatBytes(selectedVersion.bytes)}</span>
              </div>

              {/* Safe Preview (LIB-02: never execute HTML/scripts) */}
              {selectedVersion.mime.startsWith('text/') || selectedVersion.mime === 'application/json' ? (
                <textarea
                  className="textarea mono"
                  rows={5}
                  readOnly
                  value={new TextDecoder().decode(selectedVersion.data).slice(0, 8000)}
                />
              ) : selectedVersion.mime.startsWith('image/') && selectedVersion.mime !== 'image/svg+xml' ? (
                <img
                  src={URL.createObjectURL(
                    new Blob([new Uint8Array(selectedVersion.data)], { type: selectedVersion.mime })
                  )}
                  alt={selectedItem.title}
                  style={{ maxWidth: '100%', maxHeight: 180, objectFit: 'contain', borderRadius: 6 }}
                />
              ) : (
                <div className="panel-muted muted">
                  Binary preview disabled for safety; download or publish via Isolated Viewer.
                </div>
              )}

              {/* Explicit Output Actions */}
              <div className="row">
                {(selectedVersion.mime.startsWith('text/') || selectedVersion.mime === 'application/json') && (
                  <button
                    className="btn btn-sm"
                    onClick={() => {
                      void navigator.clipboard.writeText(new TextDecoder().decode(selectedVersion.data));
                      onNotify('Copied to clipboard (OUT-01).', 'success');
                    }}
                  >
                    <Copy size={13} /> Copy
                  </button>
                )}
                <button
                  className="btn btn-sm"
                  onClick={() => triggerDownload(selectedVersion.data, selectedItem.title, selectedVersion.mime)}
                >
                  <Download size={13} /> Download
                </button>
                <button className="btn btn-sm" onClick={() => void handleSyncItem(selectedItem)}>
                  <CloudUpload size={13} /> {selectedItem.cloudObjectId ? 'Synced' : 'Sync'}
                </button>
                <button className="btn btn-sm btn-primary" onClick={() => void handleQuickPublishShare(selectedItem)}>
                  <Share2 size={13} /> Share Link
                </button>
              </div>

              {/* Destination Profile Compatibility Check (TR-26, OUT-08) */}
              <div className="panel-muted stack" style={{ gap: 6 }}>
                <div className="between">
                  <strong style={{ fontSize: 13 }}>Destination Size Check</strong>
                  <select className="select" style={{ width: 'auto' }} value={destId} onChange={(e) => setDestId(e.target.value)}>
                    {DEFAULT_DESTINATION_PROFILES.map((p) => (
                      <option key={p.id} value={p.id}>{p.label}</option>
                    ))}
                  </select>
                </div>
                <div className="muted">
                  {destProfile.maxBytes === null
                    ? 'Fits: Hosted links have no single-attachment cap (subject to plan quota).'
                    : selectedVersion.bytes <= destProfile.maxBytes
                      ? `Fits (${formatBytes(selectedVersion.bytes)} ≤ ${formatBytes(destProfile.maxBytes)}).`
                      : `Exceeds cap by ${formatBytes(selectedVersion.bytes - destProfile.maxBytes)} — compress in Tools or send a Hosted Link.`}
                </div>
              </div>

              {/* Version Lineage (LIB-09) */}
              <div className="stack" style={{ gap: 6 }}>
                <strong style={{ fontSize: 13 }}>Version Lineage ({selectedItem.versions.length})</strong>
                {selectedItem.versions.map((v) => (
                  <div key={v.id} className="between panel-muted" style={{ padding: '8px 10px' }}>
                    <div>
                      <div style={{ fontSize: 12, fontWeight: 600 }}>
                        {v.kind.toUpperCase()} {v.id === selectedItem.currentVersionId ? '(Active)' : ''}
                      </div>
                      <div className="muted mono">
                        {v.bytes} B • {v.hashSha256.slice(0, 12)}…
                      </div>
                    </div>
                    {v.id !== selectedItem.currentVersionId && (
                      <button
                        className="btn btn-sm"
                        onClick={async () => {
                          await saveLocalItem({ ...selectedItem, currentVersionId: v.id });
                          onRefresh();
                        }}
                      >
                        Select
                      </button>
                    )}
                  </div>
                ))}
              </div>

              {/* Supported Local/Cloud Capabilities (TR-01) */}
              <div className="stack" style={{ gap: 4 }}>
                <strong style={{ fontSize: 13 }}>Capability Resolver</strong>
                {resolveCapabilities(selectedVersion.mime, 'web').map((c) => (
                  <div key={c.operation} className="muted">
                    • {c.label}: {c.supported ? `Ready (${c.execution})` : `Unavailable (${c.reason})`}
                  </div>
                ))}
              </div>
            </>
          )}
        </div>
      </div>

      {/* Reusable Snippets with Placeholders (LIB-18) */}
      <div className="panel stack">
        <div className="row">
          <Sparkles size={16} />
          <h2 className="h2" style={{ margin: 0 }}>Reusable Snippets with Placeholders (LIB-18)</h2>
        </div>
        <div className="grid-2">
          <div className="stack">
            <input className="input" placeholder="Snippet title" value={snipTitle} onChange={(e) => setSnipTitle(e.target.value)} />
            <textarea className="textarea" rows={3} value={snipBody} onChange={(e) => setSnipBody(e.target.value)} />
            <button className="btn btn-primary" onClick={() => void handleCreateSnippet()}>Save Snippet Template</button>
          </div>
          <div className="stack">
            {snippets.length === 0 ? (
              <div className="muted">No snippets yet. Add placeholders like {"{{client}}"} and resolve before copying.</div>
            ) : (
              snippets.map((s) => (
                <div key={s.id} className="between panel-muted">
                  <div>
                    <strong>{s.title}</strong>
                    <div className="muted">Placeholders: {s.placeholders.join(', ') || 'none'}</div>
                  </div>
                  <button
                    className="btn btn-sm"
                    onClick={() => {
                      setActiveSnippet(s);
                      setSnipVars({});
                    }}
                  >
                    Use
                  </button>
                </div>
              ))
            )}
            {activeSnippet && (
              <div className="panel stack">
                <strong>Resolve "{activeSnippet.title}"</strong>
                {activeSnippet.placeholders.map((ph) => (
                  <input
                    key={ph}
                    className="input"
                    placeholder={`Value for ${ph}`}
                    value={snipVars[ph] ?? ''}
                    onChange={(e) => setSnipVars((prev) => ({ ...prev, [ph]: e.target.value }))}
                  />
                ))}
                <button className="btn btn-primary btn-sm" onClick={handleResolveSnippet}>
                  Resolve & Copy Text
                </button>
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
