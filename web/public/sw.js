// SPDX-License-Identifier: AGPL-3.0-or-later
// Shows AnvilFit push notifications and opens the app when one is tapped.
//
// A push carries the English text and the facts behind it (`n`: type, kind, actor, member, mine,
// own). The page hands over its language's wording (pushText() in notifications.svelte.ts), kept
// here in the Cache API, so notifications read in the language the site is set to.

const TEXT = '/__anvilfit/push-text';

self.addEventListener('message', (event) => {
  // Only this site's own pages may change the stored wording (browsers already limit messages to
  // same-origin clients; checking costs nothing).
  const from = event.source && 'url' in event.source ? event.source.url : '';
  if (!from || new URL(from).origin !== self.location.origin) return;
  const text = event.data?.pushText;
  if (text && typeof text === 'object') {
    event.waitUntil(caches.open('anvilfit-push').then((c) => c.put(TEXT, new Response(JSON.stringify(text)))));
  }
});

async function wording() {
  try {
    const r = await (await caches.open('anvilfit-push')).match(TEXT);
    return r ? await r.json() : null;
  } catch { return null; }
}

/** The line for one item, like the bell's; null when it doesn't know the type (the English is used). */
function describe(n, T) {
  const s = (x) => (typeof x === 'string' ? x : null);
  const pick = (map, k) => (map && (map[k] ?? map.other)) || '';
  const v = { actor: n.actor || T.someone, member: n.member || T.someone, entry: pick(T.entry, n.kind), what: pick(T.thing, n.kind) };
  const fill = (tpl) => (tpl == null ? null : tpl.replace(/\{(\w+)\}/g, (m, k) => v[k] ?? m));
  switch (n.type) {
    case 'comment':
      if (n.kind === 'message') return fill(s(T.message));
      return fill(s(n.mine ? T.commentYours : n.own ? T.commentTheirs : T.commentMembers));
    case 'reaction': return fill(s(n.mine ? T.reactionYours : n.own ? T.reactionCommentTheirs : T.reactionCommentMembers));
    case 'coach_entry': return fill(s(n.kind === 'body_measurement' ? T.coachCheckIn : T.coachAdded));
    case 'member_entry': return fill(s(n.kind === 'body_measurement' ? T.memberCheckIn : n.kind === 'mood' ? T.memberMood : T.memberLogged));
    case 'task': return fill(s(T.task));
    case 'task_done': return fill(s(T.taskDone));
    case 'announcement': return fill(s(T.announcement));
    case 'group_chat': return fill(s(T.chat));
    case 'report': return fill(s(T.report));
    case 'record': return fill(s(n.mine ? T.recordYours : T.recordMember));
    case 'booking': return fill(s(T.booking && (T.booking[n.kind] ?? T.booking.other)));
    case 'test': return fill(s(T.test));
    default: return null;
  }
}

self.addEventListener('push', (event) => {
  let msg = { title: 'AnvilFit', body: 'Something new', url: '#/' };
  try { msg = { ...msg, ...event.data.json() }; } catch { /* keep the defaults */ }
  event.waitUntil((async () => {
    const T = msg.n ? await wording() : null;
    const body = (T && describe(msg.n, T)) || msg.body;
    await self.registration.showNotification(msg.title, {
      body, tag: msg.tag, icon: '/favicon.svg', badge: '/favicon.svg', data: { url: msg.url },
    });
  })());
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
