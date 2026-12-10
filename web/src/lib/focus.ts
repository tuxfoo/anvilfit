// SPDX-License-Identifier: AGPL-3.0-or-later
/**
 * For an editor that replaces the button that opened it: that button is gone, so focus would
 * drop to the page and keyboard users start again from the top. Move it to the first field,
 * but only when focus really was lost (never take it from something the user is in).
 */
export function focusFirstField(node: HTMLElement) {
  const a = document.activeElement;
  if (a && a !== document.body && document.contains(a)) return;
  node.querySelector<HTMLElement>('input:not([type=hidden]):not(:disabled), textarea:not(:disabled), select:not(:disabled)')?.focus();
}
