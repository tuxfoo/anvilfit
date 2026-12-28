// SPDX-License-Identifier: AGPL-3.0-or-later
const lost = () => { const a = document.activeElement; return !a || a === document.body || !document.contains(a); };

/**
 * For an editor that replaces the button that opened it: that button is gone, so focus would
 * drop to the page and keyboard users start again from the top. Move it to the first field,
 * and when the editor closes (save or cancel), back to the page's main action or heading.
 * Only acts when focus really was lost (never takes it from something the user is in).
 */
export function focusFirstField(node: HTMLElement) {
  if (lost()) node.querySelector<HTMLElement>('input:not([type=hidden]):not(:disabled), textarea:not(:disabled), select:not(:disabled)')?.focus();
  return {
    destroy() {
      requestAnimationFrame(() => {
        if (!lost()) return;
        const target = document.querySelector<HTMLElement>('.head button.primary:not(:disabled)') ?? document.querySelector<HTMLElement>('main h1, h1');
        if (target && target.tagName === 'H1' && !target.hasAttribute('tabindex')) target.setAttribute('tabindex', '-1');
        target?.focus();
      });
    },
  };
}

/** Move focus into a newly opened picker or editor tool, even if its trigger still has focus. */
export function focusOnOpen(node: HTMLElement) {
  node.focus();
}

/** Make scrollable content usable with arrow keys without adding a tab stop when it fits. */
export function focusOverflow(node: HTMLElement) {
  const observer = new ResizeObserver(() => {
    if (node.scrollWidth > node.clientWidth || node.scrollHeight > node.clientHeight) node.tabIndex = 0;
    else node.removeAttribute('tabindex');
  });
  observer.observe(node);
  const table = node.querySelector('table');
  if (table) observer.observe(table);
  return { destroy: () => observer.disconnect() };
}

/** Selecting an already-open chat (including an automatically selected one) skips the list. */
export function selectConversation(button: HTMLButtonElement, navigate: () => void) {
  const heading = button.closest('.layout')?.querySelector<HTMLElement>('h2');
  if (heading && button.getAttribute('aria-current') === 'true') heading.focus();
  else navigate();
}

/** Remember the chosen row while a conversation replaces the list on narrow screens. */
export function focusConversation(heading: HTMLElement) {
  const opener = heading.closest('.layout')?.querySelector<HTMLButtonElement>('button[aria-current=true]');
  if (lost() || opener === document.activeElement) heading.focus();
  return {
    destroy() {
      requestAnimationFrame(() => { if (lost() && opener?.isConnected) opener.focus(); });
    },
  };
}

/** Escape dismisses the expanded reaction choices before the containing dialog. */
export function reactionPicker(node: HTMLElement) {
  function dismiss(e: KeyboardEvent) {
    const trigger = node.querySelector<HTMLButtonElement>('button[aria-expanded=true]');
    if (e.key !== 'Escape' || !trigger) return;
    e.preventDefault();
    trigger.focus();
    trigger.click();
  }
  node.addEventListener('keydown', dismiss);
  return { destroy: () => node.removeEventListener('keydown', dismiss) };
}

/** Account setup replaces its trigger as each step opens. Return to the section
 * heading only when the step closes without another control taking focus. */
export function accountStep(node: HTMLElement) {
  const heading = node.closest('section')?.querySelector('h2');
  node.focus();
  return {
    destroy() {
      requestAnimationFrame(() => {
        if (heading?.isConnected && lost()) {
          heading.tabIndex = -1;
          heading.focus();
        }
      });
    },
  };
}
