import { useMemo, useState } from 'react';
import { formatBytes } from '@uch/core';
import { Copy, Layers, Search, X } from 'lucide-react';
import type { LocalItemRecord } from '../localVault';

interface Props {
  open: boolean;
  onClose: () => void;
  items: LocalItemRecord[];
  onSelectItem: (id: string) => void;
  onNotify: (msg: string, kind?: 'success' | 'warn' | 'error') => void;
}

export function QuickPanelModal({ open, onClose, items, onSelectItem, onNotify }: Props) {
  const [query, setQuery] = useState('');
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [delimiter, setDelimiter] = useState<'\\n' | '\\n---\\n' | ', '>('\\n');

  const readyItems = useMemo(
    () =>
      items
        .filter((i) => i.state === 'ready')
        .filter((i) => {
          if (!query.trim()) return true;
          const q = query.toLowerCase();
          return (
            i.title.toLowerCase().includes(q) ||
            i.tags.some((t) => t.toLowerCase().includes(q)) ||
            i.logicalType.toLowerCase().includes(q)
          );
        }),
    [items, query]
  );

  const composedText = useMemo(() => {
    const sep = delimiter === '\\n' ? '\n' : delimiter === '\\n---\\n' ? '\n---\n' : ', ';
    return selectedIds
      .map((id) => items.find((i) => i.id === id))
      .filter((i): i is LocalItemRecord => Boolean(i))
      .map((item) => {
        const ver = item.versions.find((v) => v.id === item.currentVersionId) ?? item.versions[0];
        if (ver.mime.startsWith('text/') || ver.mime === 'application/json') {
          return new TextDecoder().decode(ver.data);
        }
        return `[${item.title} (${formatBytes(ver.bytes)})]`;
      })
      .join(sep);
  }, [selectedIds, items, delimiter]);

  if (!open) return null;

  function toggleSelect(id: string) {
    setSelectedIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  }

  return (
    <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="Quick Access Panel">
      <div className="modal stack">
        <div className="between">
          <div className="row">
            <Search size={16} />
            <strong>Quick Access & Multi-Clip Composer</strong>
            <span className="pill">⌘K / Ctrl+K</span>
          </div>
          <button className="btn btn-sm" onClick={onClose} aria-label="Close quick panel">
            <X size={14} />
          </button>
        </div>

        <input
          className="input"
          autoFocus
          placeholder="Search clips, files, tags, types..."
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />

        <div className="item-list" style={{ maxHeight: 260, overflowY: 'auto' }}>
          {readyItems.length === 0 ? (
            <div className="muted">No matching items in your library.</div>
          ) : (
            readyItems.slice(0, 30).map((item) => {
              const ver = item.versions.find((v) => v.id === item.currentVersionId) ?? item.versions[0];
              const isText = ver.mime.startsWith('text/') || ver.mime === 'application/json';
              return (
                <div key={item.id} className="item-row" style={{ cursor: 'default' }}>
                  <label className="row" style={{ flex: 1, minWidth: 0, cursor: 'pointer' }}>
                    <input
                      type="checkbox"
                      checked={selectedIds.includes(item.id)}
                      onChange={() => toggleSelect(item.id)}
                    />
                    <div style={{ minWidth: 0 }}>
                      <div style={{ fontWeight: 600 }}>{item.title}</div>
                      <div className="muted">
                        {item.logicalType} • {formatBytes(ver.bytes)}
                        {item.isPinned ? ' • Pinned' : ''}
                      </div>
                    </div>
                  </label>
                  <div className="row">
                    {isText && (
                      <button
                        className="btn btn-sm"
                        onClick={() => {
                          const txt = new TextDecoder().decode(ver.data);
                          void navigator.clipboard.writeText(txt);
                          onNotify(`Copied "${item.title}" to clipboard (OUT-01).`, 'success');
                        }}
                      >
                        <Copy size={12} /> Copy
                      </button>
                    )}
                    <button
                      className="btn btn-sm btn-primary"
                      onClick={() => {
                        onSelectItem(item.id);
                        onClose();
                      }}
                    >
                      Open
                    </button>
                  </div>
                </div>
              );
            })
          )}
        </div>

        {selectedIds.length > 0 && (
          <div className="panel-muted stack">
            <div className="between">
              <div className="row">
                <Layers size={14} />
                <strong>Multi-clip composition ({selectedIds.length} selected)</strong>
              </div>
              <select
                className="select"
                style={{ width: 'auto' }}
                value={delimiter}
                onChange={(e) => setDelimiter(e.target.value as typeof delimiter)}
              >
                <option value="\n">Newline</option>
                <option value="\n---\n">Divider (---)</option>
                <option value=", ">Comma (, )</option>
              </select>
            </div>
            <textarea className="textarea mono" rows={4} readOnly value={composedText} />
            <div className="row">
              <button
                className="btn btn-primary btn-sm"
                onClick={() => {
                  void navigator.clipboard.writeText(composedText);
                  onNotify('Copied combined text composition to clipboard (UX-08).', 'success');
                }}
              >
                <Copy size={12} /> Copy Combined Text
              </button>
              <button className="btn btn-sm" onClick={() => setSelectedIds([])}>
                Clear selection
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
