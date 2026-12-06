// SPDX-License-Identifier: AGPL-3.0-or-later
// Reading product barcodes (EAN-13/8, UPC-A/E) from the camera or a photo, and looking them up.
// Uses the browser's own BarcodeDetector where it has one; otherwise ZXing (WebAssembly), loaded
// from this server only when first needed (never from a CDN).

import type { SyncRecord } from './types';
import { api } from './api';

export interface FoodProduct {
  barcode: string;
  name?: string | null;
  brand?: string | null;
  quantity?: string | null;
  servingSize?: string | null;
  servingAmount?: number | null;
  unit: 'g' | 'ml' | string;
  /** Per 100 g (or ml), keyed like the nutrient catalog, plus "kcal". */
  per100: Record<string, number>;
  nutriScore?: string | null;
  novaGroup?: number | null;
  allergens: string[];
  hasPhoto: boolean;
  source: string;
}
export interface BarcodeResult {
  barcode: string;
  lookup: 'found' | 'not_found' | 'off' | 'unavailable';
  product?: FoodProduct | null;
  mine?: SyncRecord | null;
}

export const lookupBarcode = (code: string) => api.get<BarcodeResult>(`/food/barcode/${encodeURIComponent(code)}`);
export const fetchProductPhoto = (code: string) => api.post<{ id: string; credit: string }>(`/food/barcode/${encodeURIComponent(code)}/photo`);

/** Digits only, 8–14 long: worth looking up (the server checks the check digit). */
export const looksLikeBarcode = (s: string) => /^\d{8,14}$/.test(s.replace(/[\s-]/g, ''));

type Source = ImageBitmapSource;
type Reader = (src: Source) => Promise<string | null>;
let reader: Promise<Reader> | null = null;

const NATIVE_FORMATS = ['ean_13', 'ean_8', 'upc_a', 'upc_e'];

/** A function that finds a product barcode in an image (a video frame, a canvas or a photo). */
export function barcodeReader(): Promise<Reader> {
  reader ??= (async () => {
    const BD = (globalThis as unknown as { BarcodeDetector?: { new (o: { formats: string[] }): { detect(s: Source): Promise<{ rawValue: string }[]> }; getSupportedFormats(): Promise<string[]> } }).BarcodeDetector;
    if (BD) {
      const supported = await BD.getSupportedFormats().catch(() => [] as string[]);
      const formats = NATIVE_FORMATS.filter((f) => supported.includes(f));
      if (formats.length) {
        const d = new BD({ formats });
        return async (src: Source) => {
          const img = src instanceof Blob ? await createImageBitmap(src) : src;
          return (await d.detect(img).catch(() => []))[0]?.rawValue ?? null;
        };
      }
    }
    const [{ prepareZXingModule, readBarcodes }, wasmUrl] = await Promise.all([
      import('zxing-wasm/reader'),
      import('zxing-wasm/reader/zxing_reader.wasm?url').then((m) => m.default as string),
    ]);
    prepareZXingModule({ overrides: { locateFile: (path: string, prefix: string) => (path.endsWith('.wasm') ? wasmUrl : prefix + path) }, fireImmediately: true });
    return async (src: Source) => {
      const blobOrData = src instanceof Blob ? src : await toImageData(src);
      if (!blobOrData) return null;
      const found = await readBarcodes(blobOrData, { formats: ['EAN13', 'EAN8', 'UPCA', 'UPCE'], tryHarder: true, maxNumberOfSymbols: 1 });
      return found.find((r) => r.isValid)?.text ?? null;
    };
  })();
  return reader;
}

async function toImageData(src: Source): Promise<ImageData | null> {
  const bmp = src instanceof ImageBitmap ? src : await createImageBitmap(src as ImageBitmapSource);
  const c = new OffscreenCanvas(bmp.width, bmp.height);
  const ctx = c.getContext('2d');
  if (!ctx) return null;
  ctx.drawImage(bmp, 0, 0);
  return ctx.getImageData(0, 0, bmp.width, bmp.height);
}

/** Whether a live camera can be used here (browsers allow it only on HTTPS or localhost). */
export const cameraAvailable = () => !!navigator.mediaDevices?.getUserMedia && window.isSecureContext;
