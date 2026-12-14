export type ErrorCode =
  | 'UNSUPPORTED_FORMAT'
  | 'PERMISSION_DENIED'
  | 'SOURCE_UNAVAILABLE'
  | 'OFFLINE'
  | 'QUOTA_EXCEEDED'
  | 'TARGET_SIZE_UNREACHABLE'
  | 'SIGNATURE_RISK'
  | 'QUARANTINED'
  | 'CONFLICT'
  | 'EXPIRED'
  | 'REVOKED'
  | 'AUTH_REQUIRED'
  | 'RATE_LIMITED'
  | 'INTEGRITY_ERROR'
  | 'PROCESSING_FAILED';

export interface ErrorEnvelope {
  code: ErrorCode;
  message: string;
  retryable: boolean;
  request_id: string;
  field_errors?: Array<{ field: string; reason: string }>;
  remediation?: string;
}

export type LogicalType =
  | 'text'
  | 'rich_text'
  | 'url'
  | 'table'
  | 'image'
  | 'pdf'
  | 'office'
  | 'audio'
  | 'video'
  | 'archive'
  | 'binary';

export type ContentState =
  | 'ingesting'
  | 'ready'
  | 'failed'
  | 'quarantined'
  | 'trashed'
  | 'deletion_pending'
  | 'deleted';

export type JobState =
  | 'created'
  | 'reserved'
  | 'queued'
  | 'running'
  | 'succeeded'
  | 'failed'
  | 'cancelled'
  | 'partial';

export type ShareMode =
  | 'anyone_with_link'
  | 'password_gated'
  | 'verified_recipients'
  | 'workspace_only'
  | 'disabled';

export type ShareStatus =
  | 'draft'
  | 'publishing'
  | 'active'
  | 'updating'
  | 'publish_failed'
  | 'expired'
  | 'revoked'
  | 'quarantined'
  | 'deleted';

export type StorageLocationState =
  | 'local_only'
  | 'synced'
  | 'remote_only'
  | 'reference_only'
  | 'pending'
  | 'unavailable';

export interface DestinationProfile {
  id: string;
  label: string;
  maxBytes: number | null;
  sourceNote: string;
  verifiedDate: string;
  supportsMixedFiles: boolean;
  preferredFormats: string[];
}

export interface CapabilityOperation {
  operation: string;
  label: string;
  execution: 'local' | 'cloud';
  supported: boolean;
  reason?: string;
  alternatives?: string[];
}

/** Generate an opaque, URL-safe, non-PII identifier (PRD Section 10.1). */
export function opaqueId(prefix: string, randomBytesCount = 12): string {
  const bytes = new Uint8Array(randomBytesCount);
  globalThis.crypto.getRandomValues(bytes);
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${prefix}_${hex}`;
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  const kb = bytes / 1024;
  if (kb < 1024) return `${kb.toFixed(1)} KB (${(bytes / 1024).toFixed(1)} KiB)`;
  const mb = bytes / 1_000_000;
  const mib = bytes / (1024 * 1024);
  return `${mb.toFixed(2)} MB (${mib.toFixed(2)} MiB)`;
}

export class UchError extends Error {
  public readonly code: ErrorCode;
  public readonly statusCode: number;
  public readonly retryable: boolean;
  public readonly remediation?: string;

  constructor(
    code: ErrorCode,
    message: string,
    options?: { statusCode?: number; retryable?: boolean; remediation?: string }
  ) {
    super(message);
    this.name = 'UchError';
    this.code = code;
    this.statusCode = options?.statusCode ?? 400;
    this.retryable = options?.retryable ?? false;
    this.remediation = options?.remediation;
  }

  toEnvelope(requestId: string): ErrorEnvelope {
    return {
      code: this.code,
      message: this.message,
      retryable: this.retryable,
      request_id: requestId,
      ...(this.remediation ? { remediation: this.remediation } : {}),
    };
  }
}
