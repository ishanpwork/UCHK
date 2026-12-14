export interface SecretScanFinding {
  kind: string;
  maskedPreview: string;
}

export interface SecretScanResult {
  hasSensitiveContent: boolean;
  findings: SecretScanFinding[];
  disclaimer: string;
}

const SECRET_RULES: Array<{ kind: string; regex: RegExp }> = [
  { kind: 'aws_access_key', regex: /\bAKIA[0-9A-Z]{16}\b/g },
  { kind: 'github_token', regex: /\bgh[pousr]_[A-Za-z0-9_]{20,}\b/g },
  { kind: 'stripe_secret_key', regex: /\bsk_(live|test)_[0-9a-zA-Z]{16,}\b/g },
  { kind: 'private_key_pem', regex: /-----BEGIN [A-Z ]*PRIVATE KEY-----/g },
  { kind: 'jwt_token', regex: /\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b/g },
  { kind: 'bearer_auth', regex: /\bBearer\s+[A-Za-z0-9\-._~+/]+=*/gi },
];

function maskValue(value: string): string {
  if (value.length <= 8) return '********';
  return `${value.slice(0, 4)}…${value.slice(-4)}`;
}

/**
 * Heuristic secret detector for clipboard exclusion (IN-03, NFR-13).
 * Never returns raw matched secrets in findings (NFR-21).
 */
export function detectSensitiveContent(text: string): SecretScanResult {
  const findings: SecretScanFinding[] = [];
  for (const rule of SECRET_RULES) {
    const matches = text.match(rule.regex);
    if (matches) {
      for (const m of matches) {
        findings.push({ kind: rule.kind, maskedPreview: maskValue(m) });
      }
    }
  }
  return {
    hasSensitiveContent: findings.length > 0,
    findings,
    disclaimer:
      'Pattern-based secret detection reduces accidental capture but cannot identify all credentials or sensitive data.',
  };
}
