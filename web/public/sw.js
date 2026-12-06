// SPDX-License-Identifier: AGPL-3.0-or-later
// Shows AnvilFit push notifications and opens the app when one is tapped.
self.addEventListener('push', (event) => {
  let msg = { title: 'AnvilFit', body: 'Something new', url: '#/' };
  try { msg = { ...msg, ...event.data.json() }; } catch { /* keep the defaults */ }
  event.waitUntil(self.registration.showNotification(msg.title, {
    body: msg.body, tag: msg.tag, icon: '/favicon.svg', badge: '/favicon.svg', data: { url: msg.url },
  }));
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  const url = new URL(`/${event.notification.data?.url ?? '#/'}`, self.location.origin).href;
  event.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    const win = wins.find((w) => new URL(w.url).origin === self.location.origin);
    if (win) { await win.focus(); return win.navigate(url); }
    return self.clients.openWindow(url);
  })());
});
