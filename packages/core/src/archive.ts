import { unzipSync, zipSync, type Zippable } from 'fflate';
import { sanitizeFilename } from './mime.js';
import { UchError } from './types.js';

export interface ArchiveLimits {
  maxEntries: number;
  maxUncompressedBytes: number;
  maxDepth: number;
  maxCompressionRatio: number;
}

export const DEFAULT_ARCHIVE_LIMITS: ArchiveLimits = {
  maxEntries: 500,
  maxUncompressedBytes: 100 * 1024 * 1024, // 100 MiB
  maxDepth: 12,
  maxCompressionRatio: 100,
};

export interface ArchiveManifestEntry {
  path: string;
  bytes: number;
}

export function isUnsafeArchivePath(entryPath: string): boolean {
  if (!entryPath || entryPath.includes('\0')) return true;
  if (entryPath.startsWith('/') || entryPath.startsWith('\\')) return true;
  if (/^[a-zA-Z]:/.test(entryPath)) return true; // Windows drive prefix
  const normalized = entryPath.replace(/\\/g, '/');
  const segments = normalized.split('/').filter((s) => s.length > 0);
  return segments.some((seg) => seg === '..' || seg === '.');
}

/**
 * Safely inspect and extract a ZIP archive, rejecting traversal, nesting,
 * excessive entries, and decompression bombs (IN-14, TR-17, E2E-12).
 */
export function extractSafeZip(
  zipBytes: Uint8Array,
  limits: ArchiveLimits = DEFAULT_ARCHIVE_LIMITS
): Record<string, Uint8Array> {
  if (zipBytes.length === 0) {
    throw new UchError('PROCESSING_FAILED', 'Archive is empty', { statusCode: 422 });
  }

  let totalUncompressed = 0;
  let entryCount = 0;

  let entries: Record<string, Uint8Array>;
  try {
    entries = unzipSync(zipBytes, {
      filter(file) {
        entryCount++;
        if (entryCount > limits.maxEntries) {
          throw new UchError(
            'QUARANTINED',
            `Archive exceeds max entry cap (${limits.maxEntries})`,
            { statusCode: 422 }
          );
        }
        if (isUnsafeArchivePath(file.name)) {
          throw new UchError(
            'QUARANTINED',
            `Unsafe archive path rejected: ${file.name}`,
            { statusCode: 422 }
          );
        }
        const depth = file.name.replace(/\\/g, '/').split('/').filter(Boolean).length;
        if (depth > limits.maxDepth) {
          throw new UchError(
            'QUARANTINED',
            `Archive nesting depth (${depth}) exceeds limit (${limits.maxDepth})`,
            { statusCode: 422 }
          );
        }
        totalUncompressed += file.originalSize;
        if (totalUncompressed > limits.maxUncompressedBytes) {
          throw new UchError(
            'QUARANTINED',
            `Archive uncompressed size exceeds cap (${limits.maxUncompressedBytes} bytes)`,
            { statusCode: 422 }
          );
        }
        if (
          file.size > 0 &&
          file.originalSize / file.size > limits.maxCompressionRatio &&
          file.originalSize > 1024 * 1024
        ) {
          throw new UchError(
            'QUARANTINED',
            `Suspicious compression ratio detected in ${file.name} (possible decompression bomb)`,
            { statusCode: 422 }
          );
        }
        return !file.name.endsWith('/');
      },
    });
  } catch (err) {
    if (err instanceof UchError) throw err;
    throw new UchError('PROCESSING_FAILED', 'Unable to read archive: invalid or unsupported ZIP', {
      statusCode: 422,
    });
  }

  // Post-decompression actual byte verification in case ZIP headers lied about originalSize
  let actualTotal = 0;
  for (const [path, data] of Object.entries(entries)) {
    if (isUnsafeArchivePath(path)) {
      throw new UchError('QUARANTINED', `Unsafe archive path rejected: ${path}`, { statusCode: 422 });
    }
    actualTotal += data.byteLength;
    if (actualTotal > limits.maxUncompressedBytes) {
      throw new UchError(
        'QUARANTINED',
        `Decompressed archive bytes exceed cap (${limits.maxUncompressedBytes})`,
        { statusCode: 422 }
      );
    }
  }
  if (
    zipBytes.byteLength > 0 &&
    actualTotal / zipBytes.byteLength > limits.maxCompressionRatio &&
    actualTotal > 1024 * 1024
  ) {
    throw new UchError('QUARANTINED', 'Archive decompression ratio exceeds safety budget', {
      statusCode: 422,
    });
  }

  return entries;
}

export function inspectSafeZip(
  zipBytes: Uint8Array,
  limits: ArchiveLimits = DEFAULT_ARCHIVE_LIMITS
): ArchiveManifestEntry[] {
  const extracted = extractSafeZip(zipBytes, limits);
  return Object.entries(extracted).map(([path, data]) => ({
    path,
    bytes: data.byteLength,
  }));
}

/** Create deterministic, path-sanitized ZIP with collision deduplication (COL-05, TR-17). */
export function createSafeZip(
  items: Array<{ name: string; data: Uint8Array }>
): { bytes: Uint8Array; manifest: ArchiveManifestEntry[] } {
  const usedNames = new Map<string, number>();
  const zipInput: Zippable = {};
  const manifest: ArchiveManifestEntry[] = [];

  for (const item of items) {
    const clean = sanitizeFilename(item.name);
    const count = usedNames.get(clean) ?? 0;
    usedNames.set(clean, count + 1);

    let finalName = clean;
    if (count > 0) {
      const dot = clean.lastIndexOf('.');
      finalName =
        dot > 0
          ? `${clean.slice(0, dot)}_${count + 1}${clean.slice(dot)}`
          : `${clean}_${count + 1}`;
    }
    zipInput[finalName] = item.data;
    manifest.push({ path: finalName, bytes: item.data.byteLength });
  }

  const bytes = zipSync(zipInput, { level: 6 });
  return { bytes, manifest };
}
