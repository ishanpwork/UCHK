import { describe, expect, it } from 'vitest';
import { PDFDocument, PDFName } from 'pdf-lib';
import { zipSync } from 'fflate';
import {
  createSafeZip,
  detectMimeFromBytes,
  detectSensitiveContent,
  extractPdfPages,
  extractSafeZip,
  generateShareQrSvg,
  inspectPdf,
  mergePdfs,
  neutralizeFormulaCell,
  optimizePdfStructure,
  parseTableInput,
  resolveCapabilities,
  resolveSnippetPlaceholders,
  sanitizeFilename,
  tableToCsv,
  tableToJson,
  transformText,
  UchError,
} from '../src/index.js';
import {
  decryptE2eePayload,
  encryptE2eePayload,
  validateExternalUrlForFetch,
} from '../src/node-crypto.js';

describe('MIME & signature detection (IN-14)', () => {
  it('detects PDF signature even with spoofed .png filename', () => {
    const fakePdf = new TextEncoder().encode('%PDF-1.7\n1 0 obj\n<<>>\nendobj');
    const res = detectMimeFromBytes(fakePdf, 'avatar.png');
    expect(res.detectedMime).toBe('application/pdf');
    expect(res.extensionMismatch).toBe(true);
    expect(res.logicalType).toBe('pdf');
  });

  it('flags executable binaries as potentially unsafe', () => {
    const mz = new Uint8Array([0x4d, 0x5a, 0x90, 0x00]);
    const res = detectMimeFromBytes(mz, 'invoice.pdf.exe');
    expect(res.potentiallyUnsafe).toBe(true);
    expect(res.detectedMime).toBe('application/x-msdownload');
  });

  it('sanitizes unsafe filenames', () => {
    expect(sanitizeFilename('../../etc/passwd')).toBe('passwd');
    expect(sanitizeFilename('...hidden<file>:1?.txt')).toBe('hidden_file__1_.txt');
  });
});

describe('Sensitive content detection (IN-03, NFR-13)', () => {
  it('flags credentials without leaking raw tokens in findings', () => {
    const fakeAws = 'AKIA1234567890ABCDEF';
    const scan = detectSensitiveContent(`aws_key=${fakeAws}`);
    expect(scan.hasSensitiveContent).toBe(true);
    expect(scan.findings[0].kind).toBe('aws_access_key');
    expect(scan.findings[0].maskedPreview).not.toBe(fakeAws);
    expect(scan.findings[0].maskedPreview).toContain('…');
  });
});

describe('Text, snippets & tables (TR-09, TR-10, LIB-18)', () => {
  it('strips HTML safely and normalizes whitespace', () => {
    const res = transformText('<p>Hello<script>alert(1)</script>   World</p>', 'strip_html');
    expect(res.output.trim()).toBe('Hello   World');
    expect(res.output).not.toContain('script');
  });

  it('rejects unresolved snippet placeholders', () => {
    expect(() => resolveSnippetPlaceholders('Hi {{name}}, code {{otp}}', { name: 'Ada' })).toThrow(
      UchError
    );
    expect(resolveSnippetPlaceholders('Hi {{name}}', { name: 'Ada' })).toBe('Hi Ada');
  });

  it('parses TSV/HTML tables and neutralizes formula injection by default', () => {
    const parsed = parseTableInput('name\tformula\nAlice\t=CMD("calc")\nBob\t42');
    expect(parsed.delimiter).toBe('\t');
    expect(parsed.rowCount).toBe(2);
    expect(neutralizeFormulaCell('=1+1')).toBe("'=1+1");
    const csv = tableToCsv(parsed);
    expect(csv).toContain("'=CMD");
    expect(tableToJson(parsed)[1]).toEqual({ name: 'Bob', formula: '42' });
  });
});

describe('Safe ZIP archive engine (TR-17, E2E-12)', () => {
  it('creates and extracts sanitized ZIPs without collisions', () => {
    const { bytes, manifest } = createSafeZip([
      { name: 'report.txt', data: new TextEncoder().encode('v1') },
      { name: 'report.txt', data: new TextEncoder().encode('v2') },
    ]);
    expect(manifest.map((m) => m.path)).toEqual(['report.txt', 'report_2.txt']);
    const extracted = extractSafeZip(bytes);
    expect(new TextDecoder().decode(extracted['report_2.txt'])).toBe('v2');
  });

  it('rejects path traversal entries', () => {
    const evilZip = zipSync({ '../../outside.txt': new TextEncoder().encode('pwn') });
    expect(() => extractSafeZip(evilZip)).toThrow(/Unsafe archive path/);
  });

  it('rejects decompression bombs exceeding size budget', () => {
    const big = new Uint8Array(2 * 1024 * 1024); // compressible 2 MiB zeros
    const zip = zipSync({ 'zeros.bin': big }, { level: 9 });
    expect(() =>
      extractSafeZip(zip, {
        maxEntries: 50,
        maxUncompressedBytes: 512 * 1024,
        maxDepth: 5,
        maxCompressionRatio: 20,
      })
    ).toThrow(/exceeds/);
  });
});

describe('PDF inspection, transforms & signature guard (TR-04, TR-06, TR-12, TR-25)', () => {
  async function makeSamplePdf(pages = 2, title = 'Sample'): Promise<Uint8Array> {
    const doc = await PDFDocument.create();
    doc.setTitle(title);
    for (let i = 0; i < pages; i++) {
      const page = doc.addPage([400, 400]);
      page.drawText(`Page ${i + 1}`);
    }
    return doc.save();
  }

  it('merges, extracts pages, strips metadata, and checks unreachable targets honestly', async () => {
    const p1 = await makeSamplePdf(2, 'Confidential Author');
    const p2 = await makeSamplePdf(1, 'Second');
    const merged = await mergePdfs([p1, p2]);
    expect(merged.pageCount).toBe(3);

    const extracted = await extractPdfPages(merged.bytes, [0, 2], { rotateDegrees: 90 });
    expect(extracted.pageCount).toBe(2);

    const stripped = await optimizePdfStructure(p1, {
      stripMetadata: true,
      targetBytes: 50, // impossible cap -> E2E-11
    });
    expect(stripped.targetMet).toBe(false);
    expect(stripped.warnings.length).toBeGreaterThan(0);

    const inspected = await inspectPdf(stripped.bytes);
    expect(inspected.title).toBeUndefined();
  });

  it('flags signature markers with SIGNATURE_RISK unless explicitly confirmed', async () => {
    const doc = await PDFDocument.create();
    doc.addPage([400, 400]).drawText('Signed Agreement');
    const sigDict = doc.context.obj({
      Type: PDFName.of('Sig'),
      ByteRange: [0, 10, 20, 30],
    });
    const sigRef = doc.context.register(sigDict);
    doc.catalog.set(PDFName.of('Perms'), sigRef);
    const withSig = await doc.save();

    const info = await inspectPdf(withSig);
    expect(info.hasSignatureMarkers).toBe(true);
    await expect(optimizePdfStructure(withSig)).rejects.toMatchObject({ code: 'SIGNATURE_RISK' });
    const confirmed = await optimizePdfStructure(withSig, { allowInvalidateSignature: true });
    expect(confirmed.warnings[0]).toContain('no longer a valid signed copy');
  });
});

describe('Capabilities, QR, E2EE & SSRF (TR-01, OUT-10, SY-02, NFR-18)', () => {
  it('resolves capabilities and generates valid QR SVGs', async () => {
    const caps = resolveCapabilities('application/pdf', 'web');
    expect(caps.some((c) => c.operation === 'pdf_optimize' && c.supported)).toBe(true);
    const svg = await generateShareQrSvg('https://viewer.uch.example/s/abc123');
    expect(svg).toContain('<svg');
  });

  it('encrypts & decrypts E2EE payloads with AAD binding', () => {
    const key = new Uint8Array(32).fill(7);
    const plain = new TextEncoder().encode('private clipboard note');
    const enc = encryptE2eePayload(key, plain, 'scp_1|cnt_1|ver_1');
    const dec = decryptE2eePayload(key, enc, 'scp_1|cnt_1|ver_1');
    expect(new TextDecoder().decode(dec)).toBe('private clipboard note');
    expect(() => decryptE2eePayload(key, enc, 'scp_1|cnt_2|ver_1')).toThrow();
  });

  it('blocks private, loopback, metadata, and non-HTTP URLs (NFR-18)', async () => {
    await expect(validateExternalUrlForFetch('http://127.0.0.1:4000')).rejects.toThrow();
    await expect(validateExternalUrlForFetch('http://169.254.169.254/latest/meta-data')).rejects.toThrow();
    await expect(validateExternalUrlForFetch('http://10.0.0.5/secret')).rejects.toThrow();
    await expect(validateExternalUrlForFetch('file:///etc/passwd')).rejects.toThrow();
  });
});
