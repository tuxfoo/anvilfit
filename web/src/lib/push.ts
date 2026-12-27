// SPDX-License-Identifier: AGPL-3.0-or-later
// Push notifications on this device (Web Push): a service worker plus a subscription the server sends to.
import { api } from './api';
import { browserName, needsHomeScreen } from './device';
import { pushText } from './notifications.svelte';

export type PushState = 'unsupported' | 'homeScreen' | 'insecure' | 'denied' | 'off' | 'on';

const b64ToBytes = (s: string) => {
  const raw = atob(s.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - (s.length % 4)) % 4));
  return Uint8Array.from(raw, (c) => c.charCodeAt(0));
};

/** This device's name for the list of devices with notifications on ("Firefox on Android"). */
const label = () => browserName(navigator.userAgent);

async function registration() {
  return navigator.serviceWorker.register('/sw.js');
}

export async function pushState(): Promise<PushState> {
  if (!('serviceWorker' in navigator) || !('PushManager' in window) || !('Notification' in window)) {
    const standalone = matchMedia('(display-mode: standalone)').matches || (navigator as { standalone?: boolean }).standalone === true;
    return needsHomeScreen(navigator.userAgent, navigator.maxTouchPoints, standalone) ? 'homeScreen' : 'unsupported';
  }
  if (!window.isSecureContext) return 'insecure';
  if (Notification.permission === 'denied') return 'denied';
  const reg = await navigator.serviceWorker.getRegistration('/');
  const sub = await reg?.pushManager.getSubscription();
  return sub ? 'on' : 'off';
}

export async function enablePush(): Promise<PushState> {
  const permission = await Notification.requestPermission();
  if (permission !== 'granted') return permission === 'denied' ? 'denied' : 'off';
  const reg = await registration();
  await navigator.serviceWorker.ready;
  const { publicKey } = await api.get<{ publicKey: string }>('/push/key');
  let sub = await reg.pushManager.getSubscription();
  // A subscription made for another server key can't be reused.
  if (sub && sub.options.applicationServerKey) {
    const old = new Uint8Array(sub.options.applicationServerKey);
    const want = b64ToBytes(publicKey);
    if (old.length !== want.length || old.some((b, i) => b !== want[i])) { await sub.unsubscribe(); sub = null; }
  }
  await sharePushText();
  sub ??= await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: b64ToBytes(publicKey) });
  const json = sub.toJSON() as { endpoint: string; keys: { p256dh: string; auth: string } };
  await api.post('/push/subscriptions', { endpoint: json.endpoint, keys: json.keys, label: label() });
  return 'on';
}

export async function disablePush(): Promise<PushState> {
  const reg = await navigator.serviceWorker.getRegistration('/');
  const sub = await reg?.pushManager.getSubscription();
  if (sub) {
    // Locally first: if the server call fails (e.g. signed out already), the device still stops.
    const endpoint = sub.endpoint;
    await sub.unsubscribe();
    await api.del(`/push/subscriptions?endpoint=${encodeURIComponent(endpoint)}`).catch(() => {});
  }
  return 'off';
}

/** Gives the service worker this language's push wording (on start, on a language change, on turning push on). */
export async function sharePushText(): Promise<void> {
  if (!('serviceWorker' in navigator)) return;
  const reg = await navigator.serviceWorker.getRegistration('/').catch(() => undefined);
  reg?.active?.postMessage({ pushText: pushText() });
}
