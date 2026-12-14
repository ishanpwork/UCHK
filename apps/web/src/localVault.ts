import { detectMimeFromBytes, detectSensitiveContent, opaqueId, sanitizeFilename, type LogicalType } from '@uch/core';

export interface LocalVersionRecord {
  id: string;
  objectId: string;
  parentVersionIds: string[];
  mime: string;
  bytes: number;
  hashSha256: string;
  kind: 'original' | 'derived';
  notes?: string;
  createdAt: string;
  data: Uint8Array;
}

export interface LocalItemRecord {
  id: string;
  cloudObjectId?: string;
  title: string;
  logicalType: LogicalType;
  sourceType: string;
  tags: string[];
  isPinned: boolean;
  isFavorite: boolean;
  state: 'ready' | 'trashed' | 'quarantined';
  storageLocation: 'local_only' | 'synced';
  originalVersionId: string;
  currentVersionId: string;
  createdAt: string;
  updatedAt: string;
  versions: LocalVersionRecord[];
}

export interface LocalSnippetRecord {
  id: string;
  title: string;
  bodyTemplate: string;
  placeholders: string[];
  updatedAt: string;
}

const DB_NAME = 'uch_local_vault_v1';
const DB_VERSION = 1;

function openDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains('items')) db.createObjectStore('items', { keyPath: 'id' });
      if (!db.objectStoreNames.contains('snippets')) db.createObjectStore('snippets', { keyPath: 'id' });
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

async function sha256HexBrowser(bytes: Uint8Array): Promise<string> {
  const copy = new Uint8Array(bytes.byteLength);
  copy.set(bytes);
  const digest = await crypto.subtle.digest('SHA-256', copy.buffer);
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
}

export async function listLocalItems(): Promise<LocalItemRecord[]> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction('items', 'readonly');
    const req = tx.objectStore('items').getAll();
    req.onsuccess = () => {
      const all = (req.result as LocalItemRecord[]).sort((a, b) =>
        Number(b.isPinned) - Number(a.isPinned) || b.updatedAt.localeCompare(a.updatedAt)
      );
      resolve(all);
    };
    req.onerror = () => reject(req.error);
  });
}

export async function saveLocalItem(item: LocalItemRecord): Promise<void> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction('items', 'readwrite');
    tx.objectStore('items').put(item);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

export async function deleteLocalItemPermanently(id: string): Promise<void> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction('items', 'readwrite');
    tx.objectStore('items').delete(id);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

export async function ingestLocalFile(
  file: File,
  sourceType = 'file_picker'
): Promise<LocalItemRecord> {
  const buf = new Uint8Array(await file.arrayBuffer());
  const mimeInfo = detectMimeFromBytes(buf, file.name);
  const hash = await sha256HexBrowser(buf);
  const now = new Date().toISOString();
  const objId = opaqueId('lcnt');
  const verId = opaqueId('lver');

  const record: LocalItemRecord = {
    id: objId,
    title: sanitizeFilename(file.name),
    logicalType: mimeInfo.logicalType,
    sourceType,
    tags: mimeInfo.extensionMismatch ? ['mime-mismatch'] : [],
    isPinned: false,
    isFavorite: false,
    state: mimeInfo.potentiallyUnsafe ? 'quarantined' : 'ready',
    storageLocation: 'local_only',
    originalVersionId: verId,
    currentVersionId: verId,
    createdAt: now,
    updatedAt: now,
    versions: [
      {
        id: verId,
        objectId: objId,
        parentVersionIds: [],
        mime: mimeInfo.detectedMime,
        bytes: buf.byteLength,
        hashSha256: hash,
        kind: 'original',
        notes: mimeInfo.notes,
        createdAt: now,
        data: buf,
      },
    ],
  };

  await saveLocalItem(record);
  return record;
}

export async function ingestLocalText(
  title: string,
  text: string,
  options?: { logicalType?: LogicalType; mime?: string; sourceType?: string; allowSensitive?: boolean }
): Promise<LocalItemRecord> {
  const scan = detectSensitiveContent(text);
  if (scan.hasSensitiveContent && !options?.allowSensitive) {
    throw new Error(
      `SENSITIVE_BLOCKED:${scan.findings.map((f) => `${f.kind} (${f.maskedPreview})`).join(', ')}`
    );
  }
  const data = new TextEncoder().encode(text);
  const hash = await sha256HexBrowser(data);
  const now = new Date().toISOString();
  const objId = opaqueId('lcnt');
  const verId = opaqueId('lver');
  const isUrl = /^https?:\/\/\S+$/i.test(text.trim());

  const record: LocalItemRecord = {
    id: objId,
    title: title.trim() || (isUrl ? new URL(text.trim()).hostname : 'Text clip'),
    logicalType: options?.logicalType ?? (isUrl ? 'url' : 'text'),
    sourceType: options?.sourceType ?? 'clipboard_paste',
    tags: [],
    isPinned: false,
    isFavorite: false,
    state: 'ready',
    storageLocation: 'local_only',
    originalVersionId: verId,
    currentVersionId: verId,
    createdAt: now,
    updatedAt: now,
    versions: [
      {
        id: verId,
        objectId: objId,
        parentVersionIds: [],
        mime: options?.mime ?? (isUrl ? 'text/uri-list' : 'text/plain'),
        bytes: data.byteLength,
        hashSha256: hash,
        kind: 'original',
        createdAt: now,
        data,
      },
    ],
  };

  await saveLocalItem(record);
  return record;
}

export async function addDerivedLocalVersion(
  item: LocalItemRecord,
  parentVersionId: string,
  bytes: Uint8Array,
  mime: string,
  notes: string
): Promise<LocalItemRecord> {
  const hash = await sha256HexBrowser(bytes);
  const verId = opaqueId('lver');
  const now = new Date().toISOString();
  const updated: LocalItemRecord = {
    ...item,
    currentVersionId: verId,
    updatedAt: now,
    versions: [
      ...item.versions,
      {
        id: verId,
        objectId: item.id,
        parentVersionIds: [parentVersionId],
        mime,
        bytes: bytes.byteLength,
        hashSha256: hash,
        kind: 'derived',
        notes,
        createdAt: now,
        data: bytes,
      },
    ],
  };
  await saveLocalItem(updated);
  return updated;
}

export async function listSnippets(): Promise<LocalSnippetRecord[]> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction('snippets', 'readonly');
    const req = tx.objectStore('snippets').getAll();
    req.onsuccess = () => resolve(req.result as LocalSnippetRecord[]);
    req.onerror = () => reject(req.error);
  });
}

export async function saveSnippet(snippet: LocalSnippetRecord): Promise<void> {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction('snippets', 'readwrite');
    tx.objectStore('snippets').put(snippet);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}
