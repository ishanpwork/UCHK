import { useState } from 'react';
import {
  createSafeZip,
  extractPdfPages,
  formatBytes,
  imagesToPdf,
  inspectPdf,
  inspectSafeZip,
  mergePdfs,
  optimizePdfStructure,
  parseTableInput,
  tableToCsv,
  tableToJson,
  transformText,
  UchError,
  type TextTransformOp,
} from '@uch/core';
import { Download, FileArchive, FileText, Image as ImageIcon, Save, ShieldAlert, Table } from 'lucide-react';
import { optimizeImageLocally } from '../imageEngine';
import { addDerivedLocalVersion, ingestLocalFile, type LocalItemRecord } from '../localVault';

interface Props {
  onLibraryChanged: () => void;
  onNotify: (msg: string, kind?: 'success' | 'warn' | 'error') => void;
}

export function triggerDownload(bytes: Uint8Array, filename: string, mime: string): void {
  const copy = new Uint8Array(bytes.byteLength);
  copy.set(bytes);
  const url = URL.createObjectURL(new Blob([copy.buffer], { type: mime }));
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function ToolsView({ onLibraryChanged, onNotify }: Props) {
  const [tab, setTab] = useState<'image' | 'pdf' | 'text' | 'zip'>('image');

  // Image optimizer state
  const [imgFile, setImgFile] = useState<File | null>(null);
  const [imgBytes, setImgBytes] = useState<Uint8Array | null>(null);
  const [imgFormat, setImgFormat] = useState<'image/webp' | 'image/jpeg' | 'image/png'>('image/webp');
  const [imgQuality, setImgQuality] = useState(0.8);
  const [imgMaxWidth, setImgMaxWidth] = useState<string>('');
  const [imgTargetKb, setImgTargetKb] = useState<string>('');
  const [imgRotate, setImgRotate] = useState<0 | 90 | 180 | 270>(0);
  const [imgResult, setImgResult] = useState<{
    bytes: Uint8Array;
    mime: string;
    width: number;
    height: number;
    inputBytes: number;
    outputBytes: number;
    targetMet: boolean;
    warnings: string[];
    previewUrl: string;
  } | null>(null);

  // PDF studio state
  const [pdfFiles, setPdfFiles] = useState<File[]>([]);
  const [pdfInfo, setPdfInfo] = useState<Awaited<ReturnType<typeof inspectPdf>> | null>(null);
  const [pdfOp, setPdfOp] = useState<'optimize' | 'extract' | 'merge' | 'img2pdf'>('optimize');
  const [pdfPagesSpec, setPdfPagesSpec] = useState('1');
  const [pdfTargetKb, setPdfTargetKb] = useState('');
  const [pdfStripMeta, setPdfStripMeta] = useState(true);
  const [pdfAllowSigInvalidate, setPdfAllowSigInvalidate] = useState(false);
  const [pdfResult, setPdfResult] = useState<{
    bytes: Uint8Array;
    filename: string;
    pageCount: number;
    inputBytes: number;
    outputBytes: number;
    targetMet: boolean;
    warnings: string[];
  } | null>(null);

  // Text & Table state
  const [textInput, setTextInput] = useState('Name\tFormula\tAmount\nAlice\t=CMD("calc")\t0042\nBob\tOK\t150');
  const [textMode, setTextMode] = useState<TextTransformOp>('normalize_whitespace');
  const [findStr, setFindStr] = useState('');
  const [replaceStr, setReplaceStr] = useState('');
  const [textOutput, setTextOutput] = useState('');
  const [neutralizeFormulas, setNeutralizeFormulas] = useState(true);

  // ZIP state
  const [zipInspectFile, setZipInspectFile] = useState<File | null>(null);
  const [zipEntries, setZipEntries] = useState<Array<{ path: string; bytes: number }> | null>(null);
  const [zipBuildFiles, setZipBuildFiles] = useState<File[]>([]);

  async function handleSelectImage(file: File) {
    const arr = new Uint8Array(await file.arrayBuffer());
    setImgFile(file);
    setImgBytes(arr);
    setImgResult(null);
  }

  async function runImageOptimize() {
    if (!imgFile || !imgBytes) return;
    try {
      const res = await optimizeImageLocally(imgBytes, imgFile.type || 'image/png', {
        targetFormat: imgFormat,
        quality: imgQuality,
        maxWidth: imgMaxWidth ? Number(imgMaxWidth) : undefined,
        rotateDegrees: imgRotate,
        targetBytes: imgTargetKb ? Number(imgTargetKb) * 1000 : undefined,
      });
      const copy = new Uint8Array(res.bytes.byteLength);
      copy.set(res.bytes);
      const previewUrl = URL.createObjectURL(new Blob([copy.buffer], { type: res.mime }));
      setImgResult({ ...res, previewUrl });
      onNotify(
        res.targetMet
          ? `Optimized locally: ${formatBytes(res.outputBytes)}`
          : 'Target byte cap unreachable under quality floor; smallest output shown.',
        res.targetMet ? 'success' : 'warn'
      );
    } catch (e) {
      onNotify(e instanceof Error ? e.message : 'Image optimization failed', 'error');
    }
  }

  async function saveResultToLibrary(
    sourceFile: File | null,
    outBytes: Uint8Array,
    outMime: string,
    outName: string,
    notes: string
  ) {
    let item: LocalItemRecord;
    if (sourceFile) {
      const base = await ingestLocalFile(sourceFile, 'local_tool');
      item = await addDerivedLocalVersion(base, base.originalVersionId, outBytes, outMime, notes);
    } else {
      const f = new File([new Uint8Array(outBytes)], outName, { type: outMime });
      item = await ingestLocalFile(f, 'local_tool');
    }
    onLibraryChanged();
    onNotify(`Saved "${item.title}" with original + derived lineage to Local Library.`, 'success');
  }

  async function handleSelectPdfs(files: FileList | null) {
    if (!files || files.length === 0) return;
    const list = Array.from(files);
    setPdfFiles(list);
    setPdfResult(null);
    if (pdfOp !== 'img2pdf' && list[0].type === 'application/pdf') {
      try {
        const bytes = new Uint8Array(await list[0].arrayBuffer());
        setPdfInfo(await inspectPdf(bytes));
      } catch (e) {
        setPdfInfo(null);
        onNotify(e instanceof Error ? e.message : 'Invalid PDF', 'error');
      }
    } else {
      setPdfInfo(null);
    }
  }

  async function runPdfTool() {
    if (pdfFiles.length === 0) return;
    try {
      if (pdfOp === 'img2pdf') {
        const imgs: Array<{ bytes: Uint8Array; mime: 'image/png' | 'image/jpeg' }> = [];
        for (const f of pdfFiles) {
          const m = f.type === 'image/png' ? 'image/png' : f.type === 'image/jpeg' ? 'image/jpeg' : null;
          if (!m) throw new Error(`Only PNG/JPEG supported for Images-to-PDF (${f.name})`);
          imgs.push({ bytes: new Uint8Array(await f.arrayBuffer()), mime: m });
        }
        const res = await imagesToPdf(imgs);
        setPdfResult({ ...res, filename: 'images-packaged.pdf' });
        onNotify(`Created ${res.pageCount}-page PDF locally.`, 'success');
        return;
      }

      if (pdfOp === 'merge') {
        const bufs = await Promise.all(pdfFiles.map(async (f) => new Uint8Array(await f.arrayBuffer())));
        const res = await mergePdfs(bufs, { allowInvalidateSignature: pdfAllowSigInvalidate });
        setPdfResult({ ...res, filename: 'merged.pdf' });
        onNotify(`Merged ${pdfFiles.length} PDFs (${res.pageCount} pages).`, 'success');
        return;
      }

      const firstBytes = new Uint8Array(await pdfFiles[0].arrayBuffer());
      if (pdfOp === 'extract') {
        const indices = pdfPagesSpec
          .split(',')
          .map((s) => Number(s.trim()) - 1)
          .filter((n) => Number.isInteger(n) && n >= 0);
        const res = await extractPdfPages(firstBytes, indices, {
          allowInvalidateSignature: pdfAllowSigInvalidate,
        });
        setPdfResult({ ...res, filename: `extracted-${pdfFiles[0].name}` });
        onNotify(`Extracted ${res.pageCount} page(s) locally.`, 'success');
        return;
      }

      const res = await optimizePdfStructure(firstBytes, {
        stripMetadata: pdfStripMeta,
        targetBytes: pdfTargetKb ? Number(pdfTargetKb) * 1000 : undefined,
        allowInvalidateSignature: pdfAllowSigInvalidate,
      });
      setPdfResult({ ...res, filename: `optimized-${pdfFiles[0].name}` });
      onNotify(
        res.targetMet
          ? `PDF optimized locally (${formatBytes(res.outputBytes)}).`
          : 'Target cap unreachable structurally; smallest PDF shown.',
        res.targetMet ? 'success' : 'warn'
      );
    } catch (e) {
      if (e instanceof UchError && e.code === 'SIGNATURE_RISK') {
        onNotify(`${e.message} Check "Confirm signature invalidation" if you want a derived copy.`, 'warn');
      } else {
        onNotify(e instanceof Error ? e.message : 'PDF operation failed', 'error');
      }
    }
  }

  function runTextTransform() {
    const res = transformText(textInput, textMode, { find: findStr, replace: replaceStr });
    setTextOutput(res.output);
    onNotify(`Text transformed (${res.inputBytes} B -> ${res.outputBytes} B).`, 'success');
  }

  function runTableConvert(target: 'csv' | 'json') {
    const parsed = parseTableInput(textInput);
    if (target === 'csv') {
      setTextOutput(tableToCsv(parsed, { neutralizeFormulas }));
    } else {
      setTextOutput(JSON.stringify(tableToJson(parsed), null, 2));
    }
    onNotify(`Converted ${parsed.rowCount} rows × ${parsed.columnCount} columns locally.`, 'success');
  }

  async function handleInspectZip(file: File) {
    setZipInspectFile(file);
    try {
      const entries = inspectSafeZip(new Uint8Array(await file.arrayBuffer()));
      setZipEntries(entries);
      onNotify(`Archive validated safely (${entries.length} files).`, 'success');
    } catch (e) {
      setZipEntries(null);
      onNotify(e instanceof Error ? e.message : 'Unsafe or invalid ZIP rejected', 'error');
    }
  }

  async function handleCreateZip() {
    if (zipBuildFiles.length === 0) return;
    const items = await Promise.all(
      zipBuildFiles.map(async (f) => ({ name: f.name, data: new Uint8Array(await f.arrayBuffer()) }))
    );
    const { bytes, manifest } = createSafeZip(items);
    triggerDownload(bytes, 'uch-package.zip', 'application/zip');
    onNotify(`Created ZIP with ${manifest.length} sanitized files (${formatBytes(bytes.byteLength)}).`, 'success');
  }

  return (
    <div className="stack">
      <div className="between">
        <div>
          <h1 className="h1">Local Transformation Utilities</h1>
          <p className="muted" style={{ margin: 0 }}>
            Runs 100% locally in your browser with zero file uploads (ACC-01). Originals stay untouched.
          </p>
        </div>
        <span className="pill pill-local">Zero-Upload Local Engine</span>
      </div>

      <div className="tabs" role="tablist">
        <button className="tab-btn" role="tab" aria-selected={tab === 'image'} onClick={() => setTab('image')}>
          <ImageIcon size={14} style={{ marginRight: 6, verticalAlign: '-2px' }} />
          Image Optimizer
        </button>
        <button className="tab-btn" role="tab" aria-selected={tab === 'pdf'} onClick={() => setTab('pdf')}>
          <FileText size={14} style={{ marginRight: 6, verticalAlign: '-2px' }} />
          PDF Studio
        </button>
        <button className="tab-btn" role="tab" aria-selected={tab === 'text'} onClick={() => setTab('text')}>
          <Table size={14} style={{ marginRight: 6, verticalAlign: '-2px' }} />
          Text & Tables
        </button>
        <button className="tab-btn" role="tab" aria-selected={tab === 'zip'} onClick={() => setTab('zip')}>
          <FileArchive size={14} style={{ marginRight: 6, verticalAlign: '-2px' }} />
          Safe ZIP Archive
        </button>
      </div>

      {tab === 'image' && (
        <div className="grid-2">
          <div className="panel stack">
            <h2 className="h2">Input & Settings</h2>
            <label className="dropzone">
              <input
                type="file"
                accept="image/*"
                style={{ display: 'none' }}
                onChange={(e) => e.target.files?.[0] && void handleSelectImage(e.target.files[0])}
              />
              <div>{imgFile ? `${imgFile.name} (${formatBytes(imgFile.size)})` : 'Choose an image (PNG, JPG, WebP)'}</div>
              <div className="muted">EXIF & GPS metadata are stripped automatically.</div>
            </label>

            <div className="grid-2">
              <label className="stack" style={{ gap: 4 }}>
                <span className="muted">Output Format</span>
                <select className="select" value={imgFormat} onChange={(e) => setImgFormat(e.target.value as typeof imgFormat)}>
                  <option value="image/webp">WebP (best compression)</option>
                  <option value="image/jpeg">JPEG (photos)</option>
                  <option value="image/png">PNG (lossless)</option>
                </select>
              </label>
              <label className="stack" style={{ gap: 4 }}>
                <span className="muted">Quality ({Math.round(imgQuality * 100)}%)</span>
                <input
                  type="range"
                  min={0.15}
                  max={1}
                  step={0.05}
                  value={imgQuality}
                  onChange={(e) => setImgQuality(Number(e.target.value))}
                />
              </label>
              <label className="stack" style={{ gap: 4 }}>
                <span className="muted">Max Width (px, optional)</span>
                <input
                  className="input"
                  type="number"
                  placeholder="Original"
                  value={imgMaxWidth}
                  onChange={(e) => setImgMaxWidth(e.target.value)}
                />
              </label>
              <label className="stack" style={{ gap: 4 }}>
                <span className="muted">Target Size Cap (KB, optional)</span>
                <input
                  className="input"
                  type="number"
                  placeholder="No cap"
                  value={imgTargetKb}
                  onChange={(e) => setImgTargetKb(e.target.value)}
                />
              </label>
            </div>

            <div className="row">
              <span className="muted">Rotate:</span>
              {([0, 90, 180, 270] as const).map((deg) => (
                <button
                  key={deg}
                  type="button"
                  className={`btn btn-sm ${imgRotate === deg ? 'btn-primary' : ''}`}
                  onClick={() => setImgRotate(deg)}
                >
                  {deg}°
                </button>
              ))}
            </div>

            <button className="btn btn-primary" disabled={!imgBytes} onClick={() => void runImageOptimize()}>
              Optimize Locally
            </button>
          </div>

          <div className="panel stack">
            <h2 className="h2">Measured Output</h2>
            {!imgResult ? (
              <p className="muted">Run optimization to inspect actual output bytes and preview.</p>
            ) : (
              <>
                <div className={`banner ${imgResult.targetMet ? 'banner-success' : 'banner-warn'}`}>
                  <span>
                    {formatBytes(imgResult.inputBytes)} → <strong>{formatBytes(imgResult.outputBytes)}</strong> (
                    {Math.round((1 - imgResult.outputBytes / imgResult.inputBytes) * 100)}% saved, {imgResult.width}×
                    {imgResult.height})
                  </span>
                </div>
                {imgResult.warnings.map((w, i) => (
                  <div key={i} className="muted">• {w}</div>
                ))}
                <img
                  src={imgResult.previewUrl}
                  alt="Optimized output preview"
                  style={{ maxWidth: '100%', maxHeight: 240, objectFit: 'contain', borderRadius: 6, border: '1px solid var(--border)' }}
                />
                <div className="row">
                  <button
                    className="btn btn-primary"
                    onClick={() =>
                      triggerDownload(
                        imgResult.bytes,
                        `optimized-${imgFile?.name ?? 'image'}.${imgResult.mime.split('/')[1]}`,
                        imgResult.mime
                      )
                    }
                  >
                    <Download size={14} /> Download
                  </button>
                  <button
                    className="btn"
                    onClick={() =>
                      void saveResultToLibrary(
                        imgFile,
                        imgResult.bytes,
                        imgResult.mime,
                        `optimized-${imgFile?.name ?? 'image'}`,
                        `Image optimize (${imgResult.width}x${imgResult.height})`
                      )
                    }
                  >
                    <Save size={14} /> Save to Library
                  </button>
                </div>
              </>
            )}
          </div>
        </div>
      )}

      {tab === 'pdf' && (
        <div className="grid-2">
          <div className="panel stack">
            <h2 className="h2">PDF Operations</h2>
            <div className="row">
              {(
                [
                  ['optimize', 'Optimize & Strip Metadata'],
                  ['extract', 'Extract Pages'],
                  ['merge', 'Merge PDFs'],
                  ['img2pdf', 'Images → PDF'],
                ] as const
              ).map(([id, label]) => (
                <button
                  key={id}
                  className={`btn btn-sm ${pdfOp === id ? 'btn-primary' : ''}`}
                  onClick={() => setPdfOp(id)}
                >
                  {label}
                </button>
              ))}
            </div>

            <label className="dropzone">
              <input
                type="file"
                multiple={pdfOp === 'merge' || pdfOp === 'img2pdf'}
                accept={pdfOp === 'img2pdf' ? 'image/png,image/jpeg' : 'application/pdf'}
                style={{ display: 'none' }}
                onChange={(e) => void handleSelectPdfs(e.target.files)}
              />
              <div>
                {pdfFiles.length > 0
                  ? pdfFiles.map((f) => `${f.name} (${formatBytes(f.size)})`).join(', ')
                  : pdfOp === 'img2pdf'
                    ? 'Select PNG / JPEG images'
                    : 'Select PDF file(s)'}
              </div>
            </label>

            {pdfInfo && (
              <div className="panel-muted stack" style={{ gap: 4 }}>
                <div className="row">
                  <span className="pill">{pdfInfo.pageCount} pages</span>
                  {pdfInfo.hasSignatureMarkers && (
                    <span className="pill pill-warn">
                      <ShieldAlert size={12} /> Signature Detected (SIGNATURE_RISK)
                    </span>
                  )}
                  {pdfInfo.isEncrypted && <span className="pill pill-danger">Encrypted</span>}
                </div>
                {pdfInfo.title && <div className="muted">Title metadata: {pdfInfo.title}</div>}
              </div>
            )}

            {pdfOp === 'extract' && (
              <label className="stack" style={{ gap: 4 }}>
                <span className="muted">Pages to extract (1-based, comma-separated, e.g. 1,3)</span>
                <input className="input" value={pdfPagesSpec} onChange={(e) => setPdfPagesSpec(e.target.value)} />
              </label>
            )}

            {pdfOp === 'optimize' && (
              <div className="grid-2">
                <label className="stack" style={{ gap: 4 }}>
                  <span className="muted">Target Size Cap (KB, optional)</span>
                  <input
                    className="input"
                    type="number"
                    placeholder="e.g. 500"
                    value={pdfTargetKb}
                    onChange={(e) => setPdfTargetKb(e.target.value)}
                  />
                </label>
                <label className="row" style={{ alignSelf: 'end', paddingBottom: 8 }}>
                  <input type="checkbox" checked={pdfStripMeta} onChange={(e) => setPdfStripMeta(e.target.checked)} />
                  <span>Strip document metadata</span>
                </label>
              </div>
            )}

            {pdfInfo?.hasSignatureMarkers && (
              <label className="row">
                <input
                  type="checkbox"
                  checked={pdfAllowSigInvalidate}
                  onChange={(e) => setPdfAllowSigInvalidate(e.target.checked)}
                />
                <span className="muted">Confirm signature invalidation on derived copy (TR-25)</span>
              </label>
            )}

            <button className="btn btn-primary" disabled={pdfFiles.length === 0} onClick={() => void runPdfTool()}>
              Run Locally
            </button>
          </div>

          <div className="panel stack">
            <h2 className="h2">Result</h2>
            {!pdfResult ? (
              <p className="muted">Select PDF input(s) and run an operation.</p>
            ) : (
              <>
                <div className={`banner ${pdfResult.targetMet ? 'banner-success' : 'banner-warn'}`}>
                  <span>
                    {pdfResult.pageCount} page(s) • {formatBytes(pdfResult.inputBytes)} →{' '}
                    <strong>{formatBytes(pdfResult.outputBytes)}</strong>
                  </span>
                </div>
                {pdfResult.warnings.map((w, i) => (
                  <div key={i} className="muted">• {w}</div>
                ))}
                <div className="row">
                  <button
                    className="btn btn-primary"
                    onClick={() => triggerDownload(pdfResult.bytes, pdfResult.filename, 'application/pdf')}
                  >
                    <Download size={14} /> Download PDF
                  </button>
                  <button
                    className="btn"
                    onClick={() =>
                      void saveResultToLibrary(
                        pdfFiles.length === 1 && pdfOp !== 'img2pdf' ? pdfFiles[0] : null,
                        pdfResult.bytes,
                        'application/pdf',
                        pdfResult.filename,
                        `PDF ${pdfOp}`
                      )
                    }
                  >
                    <Save size={14} /> Save to Library
                  </button>
                </div>
              </>
            )}
          </div>
        </div>
      )}

      {tab === 'text' && (
        <div className="grid-2">
          <div className="panel stack">
            <h2 className="h2">Input Text or Table (TSV / CSV / HTML)</h2>
            <textarea className="textarea mono" rows={8} value={textInput} onChange={(e) => setTextInput(e.target.value)} />
            <div className="row">
              <select className="select" style={{ maxWidth: 240 }} value={textMode} onChange={(e) => setTextMode(e.target.value as TextTransformOp)}>
                <option value="normalize_whitespace">Normalize whitespace</option>
                <option value="strip_html">Strip HTML tags safely</option>
                <option value="deduplicate_lines">Deduplicate lines</option>
                <option value="normalize_line_endings">Normalize line endings</option>
                <option value="lowercase">lowercase</option>
                <option value="uppercase">UPPERCASE</option>
                <option value="titlecase">Title Case</option>
                <option value="find_replace">Find & Replace</option>
              </select>
              <button className="btn btn-primary" onClick={runTextTransform}>Transform Text</button>
            </div>
            {textMode === 'find_replace' && (
              <div className="row">
                <input className="input" placeholder="Find" value={findStr} onChange={(e) => setFindStr(e.target.value)} />
                <input className="input" placeholder="Replace with" value={replaceStr} onChange={(e) => setReplaceStr(e.target.value)} />
              </div>
            )}
            <div className="row">
              <button className="btn" onClick={() => runTableConvert('csv')}>Table → Safe CSV</button>
              <button className="btn" onClick={() => runTableConvert('json')}>Table → JSON</button>
              <label className="row">
                <input
                  type="checkbox"
                  checked={neutralizeFormulas}
                  onChange={(e) => setNeutralizeFormulas(e.target.checked)}
                />
                <span className="muted">Neutralize CSV formula injection (TR-10)</span>
              </label>
            </div>
          </div>

          <div className="panel stack">
            <h2 className="h2">Output Preview</h2>
            <textarea className="textarea mono" rows={10} readOnly value={textOutput} placeholder="Result will appear here..." />
            <div className="row">
              <button
                className="btn"
                disabled={!textOutput}
                onClick={() => {
                  void navigator.clipboard.writeText(textOutput);
                  onNotify('Copied output to clipboard (OUT-01).', 'success');
                }}
              >
                Copy Output
              </button>
              <button
                className="btn"
                disabled={!textOutput}
                onClick={() =>
                  triggerDownload(new TextEncoder().encode(textOutput), 'transformed.txt', 'text/plain')
                }
              >
                <Download size={14} /> Download
              </button>
            </div>
          </div>
        </div>
      )}

      {tab === 'zip' && (
        <div className="grid-2">
          <div className="panel stack">
            <h2 className="h2">Safe Archive Inspector (TR-17 / E2E-12)</h2>
            <p className="muted" style={{ margin: 0 }}>
              Rejects path traversal (`..`), excessive nesting, and decompression bombs before extraction.
            </p>
            <label className="dropzone">
              <input
                type="file"
                accept=".zip,application/zip"
                style={{ display: 'none' }}
                onChange={(e) => e.target.files?.[0] && void handleInspectZip(e.target.files[0])}
              />
              <div>{zipInspectFile ? zipInspectFile.name : 'Select a ZIP file to validate'}</div>
            </label>
            {zipEntries && (
              <div className="stack" style={{ gap: 6 }}>
                {zipEntries.map((e) => (
                  <div key={e.path} className="between panel-muted">
                    <span className="mono">{e.path}</span>
                    <span className="muted">{formatBytes(e.bytes)}</span>
                  </div>
                ))}
              </div>
            )}
          </div>

          <div className="panel stack">
            <h2 className="h2">Create Sanitized ZIP Package</h2>
            <label className="dropzone">
              <input
                type="file"
                multiple
                style={{ display: 'none' }}
                onChange={(e) => setZipBuildFiles(Array.from(e.target.files ?? []))}
              />
              <div>
                {zipBuildFiles.length > 0
                  ? `${zipBuildFiles.length} file(s) selected`
                  : 'Select multiple files to bundle safely'}
              </div>
            </label>
            <button className="btn btn-primary" disabled={zipBuildFiles.length === 0} onClick={() => void handleCreateZip()}>
              <Download size={14} /> Build & Download ZIP
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
