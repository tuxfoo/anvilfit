// SPDX-License-Identifier: AGPL-3.0-or-later
import { assert, test } from './testSupport';
// @ts-ignore Node built-in
import { readFileSync } from 'node:fs';

function luminance(hex: string) {
  const [r, g, b] = [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16) / 255)
    .map(c => c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4);
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

test('text and chart tokens contrast against every light and dark surface', () => {
  const css: string = readFileSync(new URL('../app.css', import.meta.url), 'utf8');
  const roots = [...css.matchAll(/:root\s*\{([^}]+)\}/g)];
  const colors = new Map<string, string>();
  const themes = roots.filter(root => root[1].includes('--page:'));
  assert.equal(themes.length, 2);
  for (const root of themes) {
    for (const [, name, hex] of root[1].matchAll(/--([\w-]+):\s*(?:var\([\w-]+,\s*)?(#[a-f\d]{6})/gi)) colors.set(name, hex);
    function check(text: string, bg: string, minimum: number) {
      const [a, b] = [text, bg].map(key => luminance(colors.get(key)!) + 0.05);
      const ratio = Math.max(a / b, b / a);
      assert.ok(ratio >= minimum, text + ' on ' + bg + ' ' + ratio);
    }
    check('accent-ink', 'accent', 4.5);
    for (const bg of ['page', 'surface-1', 'surface-2']) {
      for (const name of ['text-primary', 'text-secondary', 'accent-text', 'danger', 'good-text', 'warning-text']) check(name, bg, 4.5);
      for (const name of ['axis', 'hr-line', 'series-1', 'series-2', 'series-3', 'zone-1', 'zone-2', 'zone-3', 'zone-4', 'zone-5']) check(name, bg, 3);
    }
  }
});
