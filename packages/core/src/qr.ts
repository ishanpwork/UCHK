import QRCode from 'qrcode';
import { UchError } from './types.js';

export async function generateShareQrSvg(
  url: string,
  options?: { darkColor?: string; lightColor?: string }
): Promise<string> {
  if (!/^https?:\/\//i.test(url)) {
    throw new UchError('PROCESSING_FAILED', 'QR target must be an explicit http(s) URL', {
      statusCode: 400,
    });
  }
  return QRCode.toString(url, {
    type: 'svg',
    margin: 2,
    width: 240,
    color: {
      dark: options?.darkColor ?? '#14181F',
      light: options?.lightColor ?? '#FFFFFF',
    },
  });
}
