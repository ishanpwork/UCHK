export interface ImageOptimizeOptions {
  targetFormat: 'image/jpeg' | 'image/webp' | 'image/png';
  quality: number; // 0.1 .. 1.0
  maxWidth?: number;
  maxHeight?: number;
  rotateDegrees?: 0 | 90 | 180 | 270;
  jpegBackground?: string;
  targetBytes?: number;
}

export interface ImageOptimizeResult {
  bytes: Uint8Array;
  mime: string;
  width: number;
  height: number;
  inputBytes: number;
  outputBytes: number;
  targetMet: boolean;
  warnings: string[];
}

function loadImageElement(blob: Blob): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const url = URL.createObjectURL(blob);
    const img = new Image();
    img.onload = () => {
      URL.revokeObjectURL(url);
      resolve(img);
    };
    img.onerror = () => {
      URL.revokeObjectURL(url);
      reject(new Error('Could not decode image in browser'));
    };
    img.src = url;
  });
}

function canvasToBlob(canvas: HTMLCanvasElement, mime: string, quality: number): Promise<Blob> {
  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (b) => (b ? resolve(b) : reject(new Error(`Browser could not encode ${mime}`))),
      mime,
      quality
    );
  });
}

/**
 * Local browser image optimization engine (TR-03, TR-04, TR-05, ACC-01).
 * Strips EXIF/GPS metadata automatically by rendering pixels to Canvas.
 */
export async function optimizeImageLocally(
  inputBytes: Uint8Array,
  inputMime: string,
  opts: ImageOptimizeOptions
): Promise<ImageOptimizeResult> {
  const copy = new Uint8Array(inputBytes.byteLength);
  copy.set(inputBytes);
  const img = await loadImageElement(new Blob([copy.buffer], { type: inputMime }));

  const rot = opts.rotateDegrees ?? 0;
  const rawW = img.naturalWidth;
  const rawH = img.naturalHeight;
  let scale = 1;
  if (opts.maxWidth && rawW > opts.maxWidth) scale = Math.min(scale, opts.maxWidth / rawW);
  if (opts.maxHeight && rawH > opts.maxHeight) scale = Math.min(scale, opts.maxHeight / rawH);

  const scaledW = Math.max(1, Math.round(rawW * scale));
  const scaledH = Math.max(1, Math.round(rawH * scale));

  const swap = rot === 90 || rot === 270;
  const canvas = document.createElement('canvas');
  canvas.width = swap ? scaledH : scaledW;
  canvas.height = swap ? scaledW : scaledH;

  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('2D canvas unavailable');

  const warnings: string[] = [];
  if (opts.targetFormat === 'image/jpeg') {
    ctx.fillStyle = opts.jpegBackground ?? '#FFFFFF';
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    if (inputMime === 'image/png' || inputMime === 'image/webp') {
      warnings.push('Transparency flattened onto solid background for JPEG export.');
    }
  }

  ctx.save();
  ctx.translate(canvas.width / 2, canvas.height / 2);
  ctx.rotate((rot * Math.PI) / 180);
  ctx.drawImage(img, -scaledW / 2, -scaledH / 2, scaledW, scaledH);
  ctx.restore();

  warnings.push('EXIF/GPS metadata removed during local re-encoding.');

  let bestBlob = await canvasToBlob(canvas, opts.targetFormat, opts.quality);
  let targetMet = true;

  if (opts.targetBytes && bestBlob.size > opts.targetBytes) {
    if (opts.targetFormat === 'image/png') {
      targetMet = false;
      warnings.push('Lossless PNG cannot iteratively lower quality; try JPEG or WebP for a byte cap.');
    } else {
      // Binary search quality down to 0.15 quality floor (TR-04)
      let low = 0.15;
      let high = opts.quality;
      let candidateUnderCap: Blob | null = null;
      for (let i = 0; i < 6; i++) {
        const mid = (low + high) / 2;
        const probe = await canvasToBlob(canvas, opts.targetFormat, mid);
        if (probe.size <= opts.targetBytes) {
          candidateUnderCap = probe;
          low = mid;
        } else {
          high = mid;
        }
      }
      if (candidateUnderCap) {
        bestBlob = candidateUnderCap;
      } else {
        bestBlob = await canvasToBlob(canvas, opts.targetFormat, 0.15);
        targetMet = bestBlob.size <= opts.targetBytes;
        if (!targetMet) {
          warnings.push(
            `Target cap (${opts.targetBytes} B) unreachable at 0.15 quality floor; smallest output is ${bestBlob.size} B.`
          );
        }
      }
    }
  }

  const outArr = new Uint8Array(await bestBlob.arrayBuffer());
  return {
    bytes: outArr,
    mime: bestBlob.type || opts.targetFormat,
    width: canvas.width,
    height: canvas.height,
    inputBytes: inputBytes.byteLength,
    outputBytes: outArr.byteLength,
    targetMet,
    warnings,
  };
}
