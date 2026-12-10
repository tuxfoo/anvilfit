// SPDX-License-Identifier: AGPL-3.0-or-later
// The portal's own look (gym name, logo, colour), set by its admins and coaches.
import { api } from './api';

export interface Branding { name: string | null; welcome: string | null; accentColor: string | null; logoUrl: string | null }

export const branding = $state<Branding>({ name: null, welcome: null, accentColor: null, logoUrl: null });

/** The name shown in the app: the gym's, or AnvilFit. */
export const brandName = () => branding.name ?? 'AnvilFit';

export async function loadBranding() {
  try { setBranding(await api.get<Branding>('/branding')); } catch { /* keep the default look */ }
}

export function setBranding(b: Branding) {
  Object.assign(branding, b);
  applyBranding(b);
}

/** Sets the page title and the accent colour (with a readable text colour on top of it). */
export function applyBranding(b: Branding) {
  document.title = b.name ? `${b.name} · AnvilFit` : 'AnvilFit';
  const root = document.documentElement.style;
  if (b.accentColor && /^#[0-9a-f]{6}$/i.test(b.accentColor)) {
    root.setProperty('--accent', b.accentColor);
    root.setProperty('--accent-ink', inkFor(b.accentColor));
    // Checked against each theme's lowest-contrast surface (cards and banners), not just the page.
    root.setProperty('--brand-text-light', readableOn(b.accentColor, '#f0f2f5', 0));
    root.setProperty('--brand-text-dark', readableOn(b.accentColor, '#222326', 255));
  } else {
    for (const v of ['--accent', '--accent-ink', '--brand-text-light', '--brand-text-dark']) root.removeProperty(v);
  }
}

function luminance(hex: string) {
  const c = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255)
    .map((v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
  return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
}

function contrast(a: string, b: string) {
  const [x, y] = [luminance(a), luminance(b)].sort((m, n) => n - m);
  return (x + 0.05) / (y + 0.05);
}

/** The colour, mixed toward black (toward = 0) or white (255) until text in it reads on the surface (4.5:1). */
function readableOn(hex: string, surface: string, toward: number) {
  const rgb = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
  for (let f = 0; f <= 1; f += 0.05) {
    const c = '#' + rgb.map((v) => Math.round(v + (toward - v) * f).toString(16).padStart(2, '0')).join('');
    if (contrast(c, surface) >= 4.5) return c;
  }
  return toward ? '#ffffff' : '#000000';
}

/** White or near-black text, whichever contrasts more with the colour. */
export function inkFor(hex: string) {
  const l = luminance(hex);
  return (1.05 / (l + 0.05)) >= ((l + 0.05) / 0.05) ? '#ffffff' : '#111418';
}

/** WCAG contrast of the colour against white (light theme surface); below 3 it is hard to see as text or a link. */
export function contrastOnWhite(hex: string) { return 1.05 / (luminance(hex) + 0.05); }
