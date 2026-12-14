import { PDFDict, PDFDocument, PDFName, degrees } from 'pdf-lib';
import { UchError } from './types.js';

export interface PdfInspection {
  pageCount: number;
  isEncrypted: boolean;
  hasSignatureMarkers: boolean;
  title?: string;
  author?: string;
  subject?: string;
  creator?: string;
  producer?: string;
  bytes: number;
}

export interface PdfTransformResult {
  bytes: Uint8Array;
  pageCount: number;
  inputBytes: number;
  outputBytes: number;
  targetBytes?: number;
  targetMet: boolean;
  warnings: string[];
}

function scanPdfMarkers(bytes: Uint8Array, doc?: PDFDocument): { isEncrypted: boolean; hasSignatureMarkers: boolean } {
  const text = new TextDecoder('latin1').decode(bytes);
  const isEncrypted = /\/Encrypt\b/.test(text);
  let hasSignatureMarkers = /\/Type\s*\/Sig\b/.test(text) || /\/ByteRange\s*\[/.test(text);

  if (!hasSignatureMarkers && doc) {
    for (const [, obj] of doc.context.enumerateIndirectObjects()) {
      if (obj instanceof PDFDict) {
        const typeVal = obj.get(PDFName.of('Type'));
        const hasByteRange = obj.has(PDFName.of('ByteRange'));
        if (
          hasByteRange ||
          (typeVal instanceof PDFName && typeVal.decodeText() === 'Sig')
        ) {
          hasSignatureMarkers = true;
          break;
        }
      }
    }
  }
  return { isEncrypted, hasSignatureMarkers };
}

export async function inspectPdf(pdfBytes: Uint8Array): Promise<PdfInspection> {
  const rawMarkers = scanPdfMarkers(pdfBytes);
  if (rawMarkers.isEncrypted) {
    return {
      pageCount: 0,
      isEncrypted: true,
      hasSignatureMarkers: rawMarkers.hasSignatureMarkers,
      bytes: pdfBytes.byteLength,
    };
  }
  try {
    const doc = await PDFDocument.load(pdfBytes, { updateMetadata: false });
    const markers = scanPdfMarkers(pdfBytes, doc);
    return {
      pageCount: doc.getPageCount(),
      isEncrypted: false,
      hasSignatureMarkers: markers.hasSignatureMarkers,
      title: doc.getTitle(),
      author: doc.getAuthor(),
      subject: doc.getSubject(),
      creator: doc.getCreator(),
      producer: doc.getProducer(),
      bytes: pdfBytes.byteLength,
    };
  } catch {
    throw new UchError('PROCESSING_FAILED', 'Invalid or corrupted PDF file', { statusCode: 422 });
  }
}

async function loadAndAssertPdf(
  bytes: Uint8Array,
  options?: { allowInvalidateSignature?: boolean }
): Promise<{ doc: PDFDocument; warnings: string[] }> {
  const rawMarkers = scanPdfMarkers(bytes);
  if (rawMarkers.isEncrypted) {
    throw new UchError(
      'PERMISSION_DENIED',
      'Encrypted PDF cannot be transformed without unlocking first',
      { statusCode: 422, remediation: 'Unlock the PDF or share the original encrypted file.' }
    );
  }
  let doc: PDFDocument;
  try {
    doc = await PDFDocument.load(bytes, { updateMetadata: false });
  } catch {
    throw new UchError('PROCESSING_FAILED', 'Invalid or corrupted PDF file', { statusCode: 422 });
  }
  const markers = scanPdfMarkers(bytes, doc);
  const warnings: string[] = [];
  if (markers.hasSignatureMarkers) {
    if (!options?.allowInvalidateSignature) {
      throw new UchError(
        'SIGNATURE_RISK',
        'PDF contains digital signature markers; modifying it will invalidate signatures.',
        {
          statusCode: 422,
          remediation: 'Confirm signature invalidation or keep/share the original signed PDF.',
        }
      );
    }
    warnings.push(
      'Digital signature markers were present; this derived PDF is no longer a valid signed copy.'
    );
  }
  return { doc, warnings };
}

export async function optimizePdfStructure(
  pdfBytes: Uint8Array,
  options?: { targetBytes?: number; stripMetadata?: boolean; allowInvalidateSignature?: boolean }
): Promise<PdfTransformResult> {
  const { doc: src, warnings } = await loadAndAssertPdf(pdfBytes, options);
  const out = await PDFDocument.create();
  const copied = await out.copyPages(src, src.getPageIndices());
  for (const page of copied) {
    out.addPage(page);
  }
  if (!options?.stripMetadata) {
    if (src.getTitle()) out.setTitle(src.getTitle()!);
    if (src.getAuthor()) out.setAuthor(src.getAuthor()!);
  }
  const saved = await out.save({ useObjectStreams: true, addDefaultPage: false });
  const targetMet =
    options?.targetBytes === undefined ? true : saved.byteLength <= options.targetBytes;
  if (!targetMet) {
    warnings.push(
      `Smallest structural output (${saved.byteLength} bytes) exceeds target (${options!.targetBytes} bytes).`
    );
  }
  return {
    bytes: saved,
    pageCount: out.getPageCount(),
    inputBytes: pdfBytes.byteLength,
    outputBytes: saved.byteLength,
    targetBytes: options?.targetBytes,
    targetMet,
    warnings,
  };
}

export async function mergePdfs(
  inputs: Uint8Array[],
  options?: { allowInvalidateSignature?: boolean }
): Promise<PdfTransformResult> {
  if (inputs.length === 0) {
    throw new UchError('PROCESSING_FAILED', 'At least one PDF is required to merge', {
      statusCode: 400,
    });
  }
  const warnings: string[] = [];
  let inputBytes = 0;
  const out = await PDFDocument.create();
  for (const buf of inputs) {
    inputBytes += buf.byteLength;
    const loaded = await loadAndAssertPdf(buf, options);
    warnings.push(...loaded.warnings);
    const pages = await out.copyPages(loaded.doc, loaded.doc.getPageIndices());
    pages.forEach((p) => out.addPage(p));
  }
  const saved = await out.save({ useObjectStreams: true });
  return {
    bytes: saved,
    pageCount: out.getPageCount(),
    inputBytes,
    outputBytes: saved.byteLength,
    targetMet: true,
    warnings: Array.from(new Set(warnings)),
  };
}

export async function extractPdfPages(
  pdfBytes: Uint8Array,
  zeroBasedPageIndices: number[],
  options?: { rotateDegrees?: 0 | 90 | 180 | 270; allowInvalidateSignature?: boolean }
): Promise<PdfTransformResult> {
  const { doc: src, warnings } = await loadAndAssertPdf(pdfBytes, options);
  const total = src.getPageCount();
  const validIndices = zeroBasedPageIndices.filter((i) => i >= 0 && i < total);
  if (validIndices.length === 0) {
    throw new UchError(
      'PROCESSING_FAILED',
      `No valid pages selected (document has ${total} pages)`,
      { statusCode: 422 }
    );
  }
  const out = await PDFDocument.create();
  const copied = await out.copyPages(src, validIndices);
  for (const page of copied) {
    if (options?.rotateDegrees) {
      page.setRotation(degrees((page.getRotation().angle + options.rotateDegrees) % 360));
    }
    out.addPage(page);
  }
  const saved = await out.save({ useObjectStreams: true });
  return {
    bytes: saved,
    pageCount: out.getPageCount(),
    inputBytes: pdfBytes.byteLength,
    outputBytes: saved.byteLength,
    targetMet: true,
    warnings,
  };
}

export async function stripPdfMetadata(
  pdfBytes: Uint8Array,
  options?: { allowInvalidateSignature?: boolean }
): Promise<PdfTransformResult> {
  return optimizePdfStructure(pdfBytes, {
    stripMetadata: true,
    allowInvalidateSignature: options?.allowInvalidateSignature,
  });
}

export async function imagesToPdf(
  images: Array<{ bytes: Uint8Array; mime: 'image/png' | 'image/jpeg' }>
): Promise<PdfTransformResult> {
  if (images.length === 0) {
    throw new UchError('PROCESSING_FAILED', 'At least one PNG or JPEG image is required', {
      statusCode: 400,
    });
  }
  const doc = await PDFDocument.create();
  let inputBytes = 0;
  for (const img of images) {
    inputBytes += img.bytes.byteLength;
    const embedded =
      img.mime === 'image/png' ? await doc.embedPng(img.bytes) : await doc.embedJpg(img.bytes);
    const page = doc.addPage([embedded.width, embedded.height]);
    page.drawImage(embedded, { x: 0, y: 0, width: embedded.width, height: embedded.height });
  }
  const saved = await doc.save({ useObjectStreams: true });
  return {
    bytes: saved,
    pageCount: doc.getPageCount(),
    inputBytes,
    outputBytes: saved.byteLength,
    targetMet: true,
    warnings: [],
  };
}
