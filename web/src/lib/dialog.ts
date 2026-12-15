// SPDX-License-Identifier: AGPL-3.0-or-later
import { flushSync } from 'svelte';

export function showDialog(dialog: HTMLDialogElement) {
  // Render conditional headings and controls before native modal focus runs.
  flushSync();
  if (dialog.open || !dialog.isConnected) return;
  const opener = document.activeElement;
  const parent = opener?.closest('dialog, main') ?? document.querySelector('main');
  const title = dialog.querySelector<HTMLElement>('h2[tabindex="-1"]');
  if (title) title.autofocus = true;
  dialog.showModal();

  dialog.addEventListener('close', () => {
    if (!parent?.isConnected || dialog.open) return;
    function fallback() {
      if (document.activeElement !== document.body) return;
      const target = parent?.querySelector<HTMLElement>('h1, h2') ?? parent;
      if (target instanceof HTMLElement) {
        target.tabIndex = -1;
        target.focus();
      }
    }
    if (document.activeElement === document.body && opener instanceof HTMLElement && opener !== document.body) opener.focus();
    if (!opener || opener === document.body || document.activeElement !== opener) {
      fallback();
      return;
    }

    // A refresh after save/delete can remove the restored button after close.
    const observer = new MutationObserver(() => {
      if (document.activeElement === opener && opener.isConnected) return;
      stop();
      if (!opener.isConnected) fallback();
    });
    function stop() {
      observer.disconnect();
      document.removeEventListener('focusin', stop);
    }
    document.addEventListener('focusin', stop);
    observer.observe(parent, { childList: true, subtree: true });
  }, { once: true });
}
