// SPDX-License-Identifier: AGPL-3.0-or-later
import { registerHooks } from 'node:module';
import en from '../src/i18n/en.json' with { type: 'json' };

// Resolve Vite's extensionless imports and supply only the Svelte state these helpers read.
registerHooks({
  resolve(name, context, next) {
    if (name === './i18n.svelte' || name === './session.svelte' || (name === './api' && !/\/(api\.test|media)\.ts$/.test(context.parentURL ?? ''))) {
      return { url: import.meta.url, shortCircuit: true };
    }
    if (name === '../i18n/en.json') return { ...next(name, context), importAttributes: { type: 'json' } };
    return next(/^\.\/\w+$/.test(name) ? name + '.ts' : name, context);
  },
});

export const api = {};
export const session = {
  nutrients: ['proteinG', 'carbsG', 'fatG', 'fiberG', 'sugarG', 'ironMg', 'sodiumMg'].map(key => ({ key })),
};
export const intlLocale = () => 'en';
const message = key => key.split('.').reduce((obj, part) => obj?.[part], en);
export const t = (key, values = {}) => message(key).replace(/\{(\w+)\}/g, (_, name) => values[name]);
export const tx = (key, fallback) => message(key) ?? fallback;
