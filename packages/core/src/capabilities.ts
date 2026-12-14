import type { CapabilityOperation, DestinationProfile } from './types.js';

export const DEFAULT_DESTINATION_PROFILES: DestinationProfile[] = [
  {
    id: 'email_10mb',
    label: 'Email attachment (10 MB user cap)',
    maxBytes: 10 * 1000 * 1000,
    sourceNote: 'User-entered / conservative SMTP limit (varies by provider)',
    verifiedDate: '2026-12-14',
    supportsMixedFiles: true,
    preferredFormats: ['application/pdf', 'image/jpeg', 'image/png', 'application/zip'],
  },
  {
    id: 'email_25mb',
    label: 'Email attachment (25 MB user cap)',
    maxBytes: 25 * 1000 * 1000,
    sourceNote: 'Common webmail attachment ceiling; MIME overhead applies',
    verifiedDate: '2026-12-14',
    supportsMixedFiles: true,
    preferredFormats: ['application/pdf', 'image/jpeg', 'image/png', 'application/zip'],
  },
  {
    id: 'whatsapp_media',
    label: 'WhatsApp share handoff',
    maxBytes: 16 * 1000 * 1000,
    sourceNote: 'Standard media handoff profile; larger files recommend hosted link',
    verifiedDate: '2026-12-14',
    supportsMixedFiles: false,
    preferredFormats: ['image/jpeg', 'image/png', 'video/mp4', 'application/pdf'],
  },
  {
    id: 'discord_free',
    label: 'Discord attachment (10 MB)',
    maxBytes: 10 * 1000 * 1000,
    sourceNote: 'Standard non-boosted upload limit',
    verifiedDate: '2026-12-14',
    supportsMixedFiles: true,
    preferredFormats: ['image/png', 'image/jpeg', 'image/webp', 'video/mp4', 'application/pdf'],
  },
  {
    id: 'hosted_link',
    label: 'UCH Hosted Share Link / QR',
    maxBytes: null,
    sourceNote: 'Bounded only by plan storage & bandwidth quota',
    verifiedDate: '2026-12-14',
    supportsMixedFiles: true,
    preferredFormats: ['*'],
  },
];

/** Machine-readable capability resolver derived from PRD Section 8 & TR-01. */
export function resolveCapabilities(
  mime: string,
  surface: 'web' | 'api' | 'desktop' | 'android'
): CapabilityOperation[] {
  const ops: CapabilityOperation[] = [];

  if (mime === 'application/pdf') {
    ops.push(
      { operation: 'pdf_optimize', label: 'Optimize & strip PDF metadata', execution: 'local', supported: true },
      { operation: 'pdf_extract', label: 'Extract / reorder / rotate pages', execution: 'local', supported: true },
      { operation: 'pdf_merge', label: 'Merge multiple PDFs', execution: 'local', supported: true },
      {
        operation: 'pdf_ocr',
        label: 'OCR scanned PDF',
        execution: 'cloud',
        supported: surface !== 'web',
        ...(surface === 'web'
          ? {
              reason: 'Local WASM OCR engine not bundled in browser runtime',
              alternatives: ['Authorize cloud OCR job', 'Keep original PDF'],
            }
          : {}),
      }
    );
  } else if (mime.startsWith('image/') && mime !== 'image/svg+xml') {
    ops.push(
      {
        operation: 'image_optimize',
        label: 'Resize, compress & convert (JPEG/PNG/WebP)',
        execution: 'local',
        supported: surface === 'web' || surface === 'desktop',
        ...(surface === 'api'
          ? { reason: 'Server raster image pipeline requires explicit cloud worker', alternatives: ['Use local browser optimizer'] }
          : {}),
      },
      {
        operation: 'image_to_pdf',
        label: 'Convert PNG/JPEG to PDF',
        execution: 'local',
        supported: mime === 'image/png' || mime === 'image/jpeg',
        ...(mime !== 'image/png' && mime !== 'image/jpeg'
          ? { reason: 'Convert to PNG or JPEG first before PDF packaging', alternatives: ['Convert to PNG/JPEG'] }
          : {}),
      }
    );
  } else if (mime === 'text/csv' || mime === 'text/tab-separated-values') {
    ops.push(
      { operation: 'table_to_csv', label: 'Normalize CSV (formula-safe)', execution: 'local', supported: true },
      { operation: 'table_to_json', label: 'Convert table to JSON', execution: 'local', supported: true }
    );
  } else if (mime.startsWith('text/') || mime === 'application/json') {
    ops.push(
      { operation: 'text_normalize', label: 'Normalize whitespace / strip HTML / deduplicate', execution: 'local', supported: true },
      { operation: 'table_parse', label: 'Parse delimited/HTML table', execution: 'local', supported: true }
    );
  } else if (mime === 'application/zip') {
    ops.push(
      { operation: 'zip_inspect', label: 'Inspect & safely extract archive', execution: 'local', supported: true }
    );
  } else if (mime.includes('officedocument')) {
    ops.push({
      operation: 'office_to_pdf',
      label: 'Render Office document to PDF',
      execution: 'cloud',
      supported: false,
      reason: 'Headless LibreOffice worker not active in this runtime',
      alternatives: ['Share original file via Hosted Link', 'Download original'],
    });
  } else {
    ops.push({
      operation: 'zip_bundle',
      label: 'Package into ZIP archive',
      execution: 'local',
      supported: true,
    });
  }

  return ops;
}
