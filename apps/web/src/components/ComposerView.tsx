import { useState } from 'react';
import { createSafeZip, formatBytes } from '@uch/core';
import { ArrowDown, ArrowUp, Download, FolderPlus, Share2, Trash2 } from 'lucide-react';
import { apiRequest, type AuthSessionState, uploadBytesToCloud } from '../apiClient';
import { saveLocalItem, type LocalItemRecord } from '../localVault';
import { triggerDownload } from './ToolsView';

interface ComposerEntry {
  kind: 'item' | 'note' | 'url';
  itemId?: string;
  text?: string;
}

interface Props {
  items: LocalItemRecord[];
  session: AuthSessionState | null;
  onRefresh: () => void;
  onSharePublished: () => void;
  onNotify: (msg: string, kind?: 'success' | 'warn' | 'error') => void;
}

export function ComposerView({ items, session, onRefresh, onSharePublished, onNotify }: Props) {
  const [title, setTitle] = useState('Client Deliverable Package');
  const [entries, setEntries] = useState<ComposerEntry[]>([]);
  const [noteText, setNoteText] = useState('');
  const [urlText, setUrlText] = useState('');

  const readyItems = items.filter((i) => i.state === 'ready');

  function addItem(itemId: string) {
    setEntries((prev) => [...prev, { kind: 'item', itemId }]);
  }

  function move(idx: number, dir: -1 | 1) {
    setEntries((prev) => {
      const next = [...prev];
      const target = idx + dir;
      if (target < 0 || target >= next.length) return prev;
      [next[idx], next[target]] = [next[target], next[idx]];
      return next;
    });
  }

  function exportCollectionZip() {
    const files: Array<{ name: string; data: Uint8Array }> = [];
    const manifestLines: string[] = [`Collection: ${title}`, `Generated: ${new Date().toISOString()}`, ''];
    entries.forEach((e, i) => {
      if (e.kind === 'item' && e.itemId) {
        const it = items.find((x) => x.id === e.itemId);
        if (!it) return;
        const ver = it.versions.find((v) => v.id === it.currentVersionId) ?? it.versions[0];
        files.push({ name: it.title, data: ver.data });
        manifestLines.push(`${i + 1}. [FILE] ${it.title} (${ver.bytes} bytes, sha256=${ver.hashSha256})`);
      } else if (e.kind === 'note') {
        manifestLines.push(`${i + 1}. [NOTE] ${e.text}`);
      } else if (e.kind === 'url') {
        manifestLines.push(`${i + 1}. [EXTERNAL URL] ${e.text}`);
      }
    });
    files.push({ name: 'MANIFEST.txt', data: new TextEncoder().encode(manifestLines.join('\n')) });
    const { bytes } = createSafeZip(files);
    triggerDownload(bytes, `${title.toLowerCase().replace(/[^a-z0-9]+/g, '-')}.zip`, 'application/zip');
    onNotify(`Exported collection ZIP (${formatBytes(bytes.byteLength)}) with manifest (COL-08).`, 'success');
  }

  async function publishHostedCollection() {
    if (!session) {
      onNotify('Sign in (top right) to publish a hosted collection link.', 'warn');
      return;
    }
    if (entries.length === 0) {
      onNotify('Add at least one item or note before publishing.', 'warn');
      return;
    }
    try {
      const colItemsPayload: Array<Record<string, unknown>> = [];
      for (const e of entries) {
        if (e.kind === 'item' && e.itemId) {
          const it = items.find((x) => x.id === e.itemId);
          if (!it) continue;
          let cloudId = it.cloudObjectId;
          if (!cloudId) {
            const ver = it.versions.find((v) => v.id === it.currentVersionId) ?? it.versions[0];
            const up = await uploadBytesToCloud(session.sessionToken, it.title, ver.mime, ver.data, it.title);
            cloudId = up.id;
            await saveLocalItem({ ...it, cloudObjectId: cloudId, storageLocation: 'synced' });
          }
          colItemsPayload.push({ item_kind: 'content', object_id: cloudId });
        } else if (e.kind === 'note' && e.text) {
          colItemsPayload.push({ item_kind: 'note', note_sanitized: e.text });
        } else if (e.kind === 'url' && e.text) {
          colItemsPayload.push({ item_kind: 'external_url', external_url: e.text });
        }
      }

      const col = await apiRequest<{ id: string }>('/v1/collections', {
        method: 'POST',
        token: session.sessionToken,
        body: { title, items: colItemsPayload },
      });
      const share = await apiRequest<{ id: string }>('/v1/shares', {
        method: 'POST',
        token: session.sessionToken,
        body: { share_type: 'collection', title, collection_id: col.id, mode: 'anyone_with_link' },
      });
      await apiRequest(`/v1/shares/${share.id}/publish`, {
        method: 'POST',
        token: session.sessionToken,
        body: {},
      });
      onRefresh();
      onNotify('Published hosted collection! Manage permissions & analytics in Shares.', 'success');
      onSharePublished();
    } catch (e) {
      onNotify(e instanceof Error ? e.message : 'Failed to publish collection', 'error');
    }
  }

  return (
    <div className="stack">
      <div>
        <h1 className="h1">Deliverable Composer & Packaging</h1>
        <p className="muted" style={{ margin: 0 }}>
          Assemble ordered items, notes, and reference links into a verified ZIP or hosted collection (COL-01..COL-08).
        </p>
      </div>

      <div className="grid-2">
        <div className="panel stack">
          <h2 className="h2">Add from Private Library</h2>
          {readyItems.length === 0 ? (
            <div className="muted">No items in your Library yet.</div>
          ) : (
            readyItems.map((it) => {
              const ver = it.versions.find((v) => v.id === it.currentVersionId) ?? it.versions[0];
              return (
                <div key={it.id} className="between panel-muted">
                  <div>
                    <strong>{it.title}</strong>
                    <div className="muted">{it.logicalType} • {formatBytes(ver.bytes)}</div>
                  </div>
                  <button className="btn btn-sm" onClick={() => addItem(it.id)}>
                    <FolderPlus size={13} /> Add
                  </button>
                </div>
              );
            })
          )}

          <div className="stack" style={{ borderTop: '1px solid var(--border)', paddingTop: 12 }}>
            <strong style={{ fontSize: 13 }}>Add Section Note or Reference URL</strong>
            <div className="row">
              <input className="input" style={{ flex: 1 }} placeholder="Note or section label" value={noteText} onChange={(e) => setNoteText(e.target.value)} />
              <button
                className="btn btn-sm"
                disabled={!noteText.trim()}
                onClick={() => {
                  setEntries((p) => [...p, { kind: 'note', text: noteText.trim() }]);
                  setNoteText('');
                }}
              >
                Add Note
              </button>
            </div>
            <div className="row">
              <input className="input" style={{ flex: 1 }} placeholder="https://..." value={urlText} onChange={(e) => setUrlText(e.target.value)} />
              <button
                className="btn btn-sm"
                disabled={!urlText.trim()}
                onClick={() => {
                  setEntries((p) => [...p, { kind: 'url', text: urlText.trim() }]);
                  setUrlText('');
                }}
              >
                Add URL
              </button>
            </div>
          </div>
        </div>

        <div className="panel stack">
          <label className="stack" style={{ gap: 4 }}>
            <span className="muted">Collection Title</span>
            <input className="input" value={title} onChange={(e) => setTitle(e.target.value)} />
          </label>

          <div className="stack">
            {entries.length === 0 ? (
              <div className="muted">Your deliverable is empty. Add files, notes, or links from the left.</div>
            ) : (
              entries.map((e, idx) => {
                const it = e.itemId ? items.find((x) => x.id === e.itemId) : undefined;
                return (
                  <div key={idx} className="between panel-muted">
                    <div>
                      <span className="pill" style={{ marginRight: 8 }}>{e.kind}</span>
                      <strong>{it ? it.title : e.text}</strong>
                    </div>
                    <div className="row">
                      <button className="btn btn-sm" onClick={() => move(idx, -1)} aria-label="Move up"><ArrowUp size={12} /></button>
                      <button className="btn btn-sm" onClick={() => move(idx, 1)} aria-label="Move down"><ArrowDown size={12} /></button>
                      <button className="btn btn-sm btn-danger" onClick={() => setEntries((p) => p.filter((_, i) => i !== idx))} aria-label="Remove"><Trash2 size={12} /></button>
                    </div>
                  </div>
                );
              })
            )}
          </div>

          <div className="row">
            <button className="btn" disabled={entries.length === 0} onClick={exportCollectionZip}>
              <Download size={14} /> Export ZIP + Manifest
            </button>
            <button className="btn btn-primary" disabled={entries.length === 0} onClick={() => void publishHostedCollection()}>
              <Share2 size={14} /> Publish Hosted Collection
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
