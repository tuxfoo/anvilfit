// SPDX-License-Identifier: AGPL-3.0-or-later
// Map tile settings (set by the server admin) and Web Mercator maths for the route map.
import { api } from './api';

export interface MapSettings { enabled: boolean; tileUrl: string; attribution: string; maxZoom: number }

let settings: Promise<MapSettings> | null = null;
export function mapSettings(): Promise<MapSettings> {
  settings ??= api.get<MapSettings>('/meta/map').catch(() => ({ enabled: false, tileUrl: '', attribution: '', maxZoom: 19 }));
  return settings;
}
export function resetMapSettings() { settings = null; }

export const TILE = 256;

/** World pixel position of a point at zoom z. */
export function project(lat: number, lon: number, z: number): [number, number] {
  const size = TILE * 2 ** z;
  const s = Math.sin((Math.max(-85.05, Math.min(85.05, lat)) * Math.PI) / 180);
  return [((lon + 180) / 360) * size, (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * size];
}

/** The largest zoom at which the points fit in w×h (with padding). */
export function fitZoom(pts: { lat: number; lon: number }[], w: number, h: number, maxZoom: number, pad = 24): number {
  for (let z = Math.min(maxZoom, 18); z > 1; z--) {
    const xy = pts.map((p) => project(p.lat, p.lon, z));
    const xs = xy.map((p) => p[0]);
    const ys = xy.map((p) => p[1]);
    if (Math.max(...xs) - Math.min(...xs) <= w - 2 * pad && Math.max(...ys) - Math.min(...ys) <= h - 2 * pad) return z;
  }
  return 1;
}

export function tileSrc(template: string, z: number, x: number, y: number) {
  return template.replace('{z}', String(z)).replace('{x}', String(x)).replace('{y}', String(y));
}
