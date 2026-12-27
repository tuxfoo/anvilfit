import { t } from './i18n.svelte';
// SPDX-License-Identifier: AGPL-3.0-or-later
// Friendly names for signed-in devices: "Firefox on Linux", not a user-agent string.

/** "Firefox on Linux" from a user-agent string. */
export function browserName(ua: string): string {
  const browser =
    /Edg\//.test(ua) ? 'Edge' :
    /OPR\/|Opera/.test(ua) ? 'Opera' :
    /Vivaldi/.test(ua) ? 'Vivaldi' :
    /Firefox\//.test(ua) ? 'Firefox' :
    /Chrome\//.test(ua) ? 'Chrome' :
    /Safari\//.test(ua) ? 'Safari' : t('device.aBrowser');
  const os =
    /Android/.test(ua) ? 'Android' :
    /iPhone|iPad|iPod/.test(ua) ? 'iOS' :
    /Mac OS X|Macintosh/.test(ua) ? 'macOS' :
    /Windows/.test(ua) ? 'Windows' :
    /CrOS/.test(ua) ? 'ChromeOS' :
    /Linux|X11/.test(ua) ? 'Linux' : '';
  return os ? t('device.on', { browser, os }) : browser;
}

/**
 * An iPhone or iPad browser outside a home-screen web app: there, web push only works once the site is
 * added to the home screen and opened from it. (iPadOS reports itself as a Mac with a touch screen.)
 */
export function needsHomeScreen(ua: string, touchPoints: number, standalone: boolean): boolean {
  const apple = /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && touchPoints > 1);
  return apple && !standalone;
}

/** The label to show for a session. Older web sign-ins stored "Web (<start of user agent>)". */
export function deviceLabel(label: string): string {
  const m = /^Web \((.*)\)?$/.exec(label);
  return m ? browserName(m[1]) : label;
}
