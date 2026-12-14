import type { LogicalType } from './types.js';

export interface MimeInspection {
  detectedMime: string;
  claimedExtension: string | null;
  extensionMismatch: boolean;
  logicalType: LogicalType;
  potentiallyUnsafe: boolean;
  notes?: string;
}

const EXT_TO_MIME: Record<string, string> = {
  pdf: 'application/pdf',
  png: 'image/png',
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  webp: 'image/webp',
  gif: 'image/gif',
  svg: 'image/svg+xml',
  zip: 'application/zip',
  txt: 'text/plain',
  md: 'text/markdown',
  csv: 'text/csv',
  tsv: 'text/tab-separated-values',
  json: 'application/json',
  html: 'text/html',
  htm: 'text/html',
  mp4: 'video/mp4',
  webm: 'video/webm',
  mp3: 'audio/mpeg',
  wav: 'audio/wav',
  docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  xlsx: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  pptx: 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
};

const DANGEROUS_EXTENSIONS = new Set([
  'exe', 'dll', 'bat', 'cmd', 'msi', 'ps1', 'sh', 'vbs', 'js', 'scr', 'com', 'app', 'dmg',
]);

function startsWith(buf: Uint8Array, sig: number[], offset = 0): boolean {
  if (buf.length < offset + sig.length) return false;
  for (let i = 0; i < sig.length; i++) {
    if (buf[offset + i] !== sig[i]) return false;
  }
  return true;
}

function asciiAt(buf: Uint8Array, offset: number, text: string): boolean {
  if (buf.length < offset + text.length) return false;
  for (let i = 0; i < text.length; i++) {
    if (buf[offset + i] !== text.charCodeAt(i)) return false;
  }
  return true;
}

function isProbablyUtf8Text(buf: Uint8Array): boolean {
  const sample = buf.subarray(0, Math.min(buf.length, 4096));
  if (sample.length === 0) return true;
  let suspicious = 0;
  for (const b of sample) {
    if (b === 0) return false;
    if (b < 0x09 || (b > 0x0d && b < 0x20 && b !== 0x1b)) suspicious++;
  }
  return suspicious / sample.length < 0.02;
}

/** Detect MIME type from actual file signature bytes, never trusting extension alone (IN-14). */
export function detectMimeFromBytes(bytes: Uint8Array, filename?: string): MimeInspection {
  const extMatch = filename?.toLowerCase().match(/\.([a-z0-9]+)$/);
  const claimedExt = extMatch ? extMatch[1] : null;

  let detectedMime = 'application/octet-stream';

  if (asciiAt(bytes, 0, '%PDF-')) {
    detectedMime = 'application/pdf';
  } else if (startsWith(bytes, [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])) {
    detectedMime = 'image/png';
  } else if (startsWith(bytes, [0xff, 0xd8, 0xff])) {
    detectedMime = 'image/jpeg';
  } else if (asciiAt(bytes, 0, 'GIF87a') || asciiAt(bytes, 0, 'GIF89a')) {
    detectedMime = 'image/gif';
  } else if (asciiAt(bytes, 0, 'RIFF') && asciiAt(bytes, 8, 'WEBP')) {
    detectedMime = 'image/webp';
  } else if (asciiAt(bytes, 0, 'RIFF') && asciiAt(bytes, 8, 'WAVE')) {
    detectedMime = 'audio/wav';
  } else if (startsWith(bytes, [0x50, 0x4b, 0x03, 0x04]) || startsWith(bytes, [0x50, 0x4b, 0x05, 0x06])) {
    if (claimedExt === 'docx' || claimedExt === 'xlsx' || claimedExt === 'pptx') {
      detectedMime = EXT_TO_MIME[claimedExt];
    } else {
      detectedMime = 'application/zip';
    }
  } else if (asciiAt(bytes, 4, 'ftyp')) {
    detectedMime = 'video/mp4';
  } else if (startsWith(bytes, [0x1a, 0x45, 0xdf, 0xa3])) {
    detectedMime = 'video/webm';
  } else if (asciiAt(bytes, 0, 'ID3') || startsWith(bytes, [0xff, 0xfb])) {
    detectedMime = 'audio/mpeg';
  } else if (startsWith(bytes, [0x4d, 0x5a])) {
    detectedMime = 'application/x-msdownload';
  } else if (isProbablyUtf8Text(bytes)) {
    const head = new TextDecoder('utf-8', { fatal: false })
      .decode(bytes.subarray(0, 1024))
      .trimStart()
      .toLowerCase();
    if (head.startsWith('<svg') || (head.startsWith('<?xml') && head.includes('<svg'))) {
      detectedMime = 'image/svg+xml';
    } else if (head.startsWith('<!doctype html') || head.startsWith('<html')) {
      detectedMime = 'text/html';
    } else if (claimedExt && EXT_TO_MIME[claimedExt]?.startsWith('text/')) {
      detectedMime = EXT_TO_MIME[claimedExt];
    } else if (claimedExt === 'json' || head.startsWith('{') || head.startsWith('[')) {
      try {
        JSON.parse(new TextDecoder().decode(bytes));
        detectedMime = 'application/json';
      } catch {
        detectedMime = 'text/plain';
      }
    } else {
      detectedMime = 'text/plain';
    }
  }

  const expectedFromExt = claimedExt ? EXT_TO_MIME[claimedExt] : undefined;
  const extensionMismatch = Boolean(
    expectedFromExt &&
      expectedFromExt !== detectedMime &&
      !(expectedFromExt.startsWith('text/') && detectedMime === 'text/plain')
  );

  const potentiallyUnsafe =
    detectedMime === 'application/x-msdownload' ||
    (claimedExt !== null && DANGEROUS_EXTENSIONS.has(claimedExt));

  return {
    detectedMime,
    claimedExtension: claimedExt,
    extensionMismatch,
    logicalType: mimeToLogicalType(detectedMime),
    potentiallyUnsafe,
    ...(extensionMismatch
      ? { notes: `Extension .${claimedExt} does not match detected signature ${detectedMime}` }
      : {}),
  };
}

export function mimeToLogicalType(mime: string): LogicalType {
  if (mime === 'application/pdf') return 'pdf';
  if (mime.startsWith('image/')) return 'image';
  if (mime.startsWith('audio/')) return 'audio';
  if (mime.startsWith('video/')) return 'video';
  if (mime === 'application/zip') return 'archive';
  if (mime === 'text/csv' || mime === 'text/tab-separated-values') return 'table';
  if (mime === 'text/html' || mime === 'text/markdown' || mime === 'application/rtf') return 'rich_text';
  if (mime.includes('officedocument')) return 'office';
  if (mime.startsWith('text/') || mime === 'application/json') return 'text';
  return 'binary';
}

/** Sanitize user-provided filenames for export & safe storage (LIB-08, COL-05). */
export function sanitizeFilename(raw: string, fallback = 'untitled'): string {
  const base = raw.split(/[/\\]/).pop() ?? fallback;
  const cleaned = base
    .replace(/[\u0000-\u001f\u007f<>:"|?*]/g, '_')
    .replace(/^\.+/, '')
    .trim();
  return cleaned.length > 0 ? cleaned.slice(0, 180) : fallback;
}
