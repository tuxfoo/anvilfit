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

  const trap = trapFocus(dialog);
  dialog.addEventListener('close', () => {
    trap.destroy();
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

export function trapFocus(dialog: HTMLElement) {
  // Native modals make the background inert, but Firefox can still tab into
  // browser chrome. Recheck the ends as fields appear or become disabled.
  function wrapFocus(event: KeyboardEvent) {
    if (event.key !== 'Tab' || event.defaultPrevented || event.ctrlKey || event.altKey || event.metaKey) return;
    if ((event.target as Element).closest('dialog, [role=dialog]') !== dialog) return;
    const controls = [...dialog.querySelectorAll<HTMLElement>('button, input, select, textarea, a[href], summary, [tabindex]')]
      .filter(el => el.tabIndex >= 0 && !el.matches(':disabled') && !el.closest('[inert]') && el.checkVisibility({ visibilityProperty: true }));
    const first = controls[0], last = controls.at(-1);
    if (!first || !last) {
      event.preventDefault();
      return;
    }
    if (event.shiftKey ? event.target === first || event.target === dialog || (event.target as HTMLElement).tabIndex < 0 : event.target === last) {
      event.preventDefault();
      (event.shiftKey ? last : first).focus();
    }
  }
  dialog.addEventListener('keydown', wrapFocus);
  return { destroy: () => dialog.removeEventListener('keydown', wrapFocus) };
}
