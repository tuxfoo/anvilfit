<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Scheduling: book your coaches' sessions and keep them in your calendar; coaches publish sessions
     (a class, or open one-to-one slots), see who booked, and move or cancel them. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { focusOnOpen } from '../lib/focus';
  import Resource from '../components/Resource.svelte';
  import { onceWhileBusy } from '../lib/resilience';
  import { latestOnly } from '../lib/latest';
  import { tick } from 'svelte';
  import { t } from '../lib/i18n.svelte';
  import { api } from '../lib/api';
  import { addDays, isoToZoned, longDate, nowZoned, num, time, todayIn, zonedToIso } from '../lib/format';
  import { go, route } from '../lib/router.svelte';
  import { session, tz, type PersonRef } from '../lib/session.svelte';
  import { downloadIcs, feedUrls, type BookableSession, type SessionInput } from '../lib/bookings';

  const isStaff = $derived(!!session.me?.isStaff);
  const tab = $derived(isStaff && route.params.get('tab') === 'run' ? 'run' : 'book');

  let sessions = $state<BookableSession[] | null>(null);
  let mine = $state<BookableSession[] | null>(null);
  let groups = $state<{ id: string; name: string }[]>([]);
  let error = $state('');
  let notice = $state('');
  let busy = $state(false);
  let feed = $state<{ active: boolean; url?: string; webcal?: string } | null>(null);
  let copied = $state(false);

  const gate = latestOnly();
  async function load() {
    const run = gate.start();
    try {
      const data = await api.get<BookableSession[]>(tab === 'book' ? '/bookings/sessions' : `/coach/sessions?from=${new Date(Date.now() - 86_400_000).toISOString()}&to=${new Date(Date.now() + 120 * 86_400_000).toISOString()}`);
      if (gate.stale(run)) return;
      if (tab === 'book') sessions = data;
      else mine = data;
    } catch (e) { if (!gate.stale(run)) error = e instanceof Error ? e.message : t('schedule.couldNotLoad'); }
  }
  $effect(() => { void tab; error = ''; notice = ''; load(); });

  async function act(fn: () => Promise<unknown>, done?: string) {
    if (busy) return false;
    busy = true; error = ''; notice = '';
    try { await fn(); await load(); if (done) notice = done; return true; }
    catch (e) {
      error = e instanceof Error ? e.message : t('common.somethingWrong');
      // The message shows at the top; on a phone the button pressed is far below it.
      await tick(); document.querySelector('.schedule-error')?.scrollIntoView({ block: 'center', behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth' });
      return false;
    }
    finally { busy = false; }
  }

  // ---- members ----

  const upcoming = $derived((sessions ?? []).filter((s) => s.mine));
  const open = $derived((sessions ?? []).filter((s) => !s.mine && !s.cancelled));
  /** Sessions by day (in the reader's time zone), soonest first. */
  function byDay(list: BookableSession[]) {
    const days = new Map<string, BookableSession[]>();
    for (const s of list) {
      const d = isoToZoned(s.startsAt, tz()).slice(0, 10);
      days.set(d, [...(days.get(d) ?? []), s]);
    }
    return [...days.entries()];
  }
  const when = (s: BookableSession) => `${time(s.startsAt, tz())}–${time(s.endsAt, tz())}`;
  const left = (s: BookableSession) => s.capacity - s.booked;
  const who = (p: PersonRef) => p.displayName || p.email;

  const book = (s: BookableSession) => act(() => api.post(`/bookings/sessions/${s.id}/book`), t('schedule.booked', { title: s.title }));
  async function unbook(s: BookableSession) {
    if (!confirm(t('schedule.confirmUnbook', { title: s.title }))) return;
    await act(() => api.del(`/bookings/sessions/${s.id}/book`));
  }
  async function addToCalendar(s: BookableSession) {
    try { await downloadIcs(s); } catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  }

  const newFeed = onceWhileBusy(async () => {
    if (feed?.active && !confirm(t('schedule.confirmNewFeed'))) return;
    try {
      const { token } = await api.post<{ token: string }>('/bookings/feed');
      const u = feedUrls(token);
      feed = { active: true, url: u.https, webcal: u.webcal };
      copied = false;
    } catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  });
  const stopFeed = onceWhileBusy(async () => {
    if (!confirm(t('schedule.confirmStopFeed'))) return;
    try { await api.del('/bookings/feed'); feed = { active: false }; } catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); }
  });
  async function copy() {
    if (!feed?.url) return;
    try { await navigator.clipboard.writeText(feed.url); copied = true; } catch { /* the field can be copied by hand */ }
  }

  // ---- coaches ----

  /** Today, unless 18:00 has passed: the form shouldn't start on a time that can't be published. */
  const firstDate = () => (nowZoned(tz()).slice(11) < '18:00' ? todayIn(tz()) : addDays(todayIn(tz()), 1));
  const blank = () => ({ title: '', description: '', location: '', date: firstDate(), start: '18:00', end: '19:00', capacity: 1, groupId: '', slots: false, slotMinutes: 30, weeks: 1 });
  let form = $state(blank());
  let editing = $state<{ id: string; title: string; location: string; description: string; date: string; start: string; end: string; capacity: number } | null>(null);

  /** How many sessions the form makes, to show before publishing. */
  const count = $derived.by(() => {
    const [sh, sm] = form.start.split(':').map(Number), [eh, em] = form.end.split(':').map(Number);
    const minutes = eh * 60 + em - (sh * 60 + sm);
    if (!(minutes > 0)) return 0;
    const per = form.slots ? Math.floor(minutes / Math.max(5, form.slotMinutes || 0)) : 1;
    return per * Math.max(1, form.weeks || 1);
  });

  const timeProblem = $derived(count > 200 ? t('schedule.tooMany') : count ? '' :
    form.slots && form.end > form.start ? t('schedule.slotTooLong') : t('schedule.endAfterStart'));

  async function publish(e: SubmitEvent) {
    e.preventDefault();
    const body: SessionInput = {
      title: form.title, description: form.description, location: form.location,
      startsAt: zonedToIso(`${form.date}T${form.start}`, tz()), endsAt: zonedToIso(`${form.date}T${form.end}`, tz()),
      capacity: form.capacity, groupId: form.groupId || null, slotMinutes: form.slots ? form.slotMinutes : null, weeks: form.weeks,
    };
    if (await act(() => api.post('/coach/sessions', body), t('schedule.published', { count: count }))) form = { ...blank(), date: form.date };
  }
  function startEdit(s: BookableSession) {
    const start = isoToZoned(s.startsAt, tz());
    editing = { id: s.id, title: s.title, location: s.location, description: s.description, date: start.slice(0, 10), start: start.slice(11, 16), end: isoToZoned(s.endsAt, tz()).slice(11, 16), capacity: s.capacity };
  }
  async function saveEdit() {
    const e = editing;
    if (!e) return;
    const body = { title: e.title, location: e.location, description: e.description, startsAt: zonedToIso(`${e.date}T${e.start}`, tz()), endsAt: zonedToIso(`${e.date}T${e.end}`, tz()), capacity: e.capacity };
    if (await act(() => api.put(`/coach/sessions/${e.id}`, body), t('schedule.saved'))) editing = null;
  }
  async function cancelSession(s: BookableSession) {
    if (!confirm(s.booked ? t('schedule.confirmCancelBooked', { count: s.booked }) : t('schedule.confirmCancel'))) return;
    await act(() => api.del(`/coach/sessions/${s.id}`));
  }
  async function removeAttendee(s: BookableSession, p: PersonRef) {
    if (!confirm(t('schedule.confirmRemove', { name: who(p) }))) return;
    await act(() => api.del(`/coach/sessions/${s.id}/bookings/${p.id}`));
  }

  keepDraft('Schedule', () => editing || form.title || form.description || form.location || form.groupId ? { form, editing } : undefined, (draft) => {
    ({ form, editing } = draft);
  });
</script>

<Resource read={() => api.get<{ active: boolean }>('/bookings/feed')} apply={(f) => { feed = f; }} />
{#if session.me?.isStaff}<Resource read={() => api.get<{ id: string; name: string }[]>('/coach/groups')} apply={(g) => { groups = g; }} />{/if}

<h1>{t('schedule.title')}</h1>
{#if isStaff}
  <div class="tabs" role="group" aria-label={t('schedule.title')}>
    <button aria-pressed={tab === 'book'} class:active={tab === 'book'} onclick={() => go('schedule')}>{t('schedule.tabBook')}</button>
    <button aria-pressed={tab === 'run'} class:active={tab === 'run'} onclick={() => go('schedule', { tab: 'run' })}>{t('schedule.tabRun')}</button>
  </div>
{/if}
{#if error}<p class="error schedule-error" role="alert">{error} <button type="button" onclick={() => { error = ''; load(); }}>{t('common.reload')}</button></p>{/if}
<p class="ok" role="status" class:sr-only={!notice}>{notice}</p>

{#if tab === 'book'}
  <section class="card">
    <h2>{t('schedule.yourBookings')}</h2>
    {#if !sessions}{#if !error}<p class="muted small">{t('common.loading')}</p>{/if}
    {:else if !upcoming.length}<p class="muted small">{t('schedule.noBookings')}</p>
    {:else}
      <ul class="list">
        {#each upcoming as s (s.id)}
          <li class:cancelled={s.cancelled}>
            <div class="what">
              <strong>{s.title}</strong>
              <span class="small muted">{[longDate(isoToZoned(s.startsAt, tz()).slice(0, 10)), when(s), s.location, t('schedule.with', { name: who(s.coach) })].filter(Boolean).join(' · ')}</span>
              {#if s.cancelled}<span class="small badge danger">{t('schedule.cancelledByCoach')}</span>{/if}
            </div>
            {#if !s.cancelled}
              <span class="acts">
                <button class="small-btn" onclick={() => addToCalendar(s)}>{t('schedule.addToCalendar')}</button>
                <button class="small-btn" disabled={busy} onclick={() => unbook(s)}>{t('schedule.cancelBooking')}</button>
              </span>
            {/if}
          </li>
        {/each}
      </ul>
    {/if}
  </section>

  <section class="card">
    <h2>{t('schedule.available')}</h2>
    {#if sessions && !open.length}
      <p class="muted small">{t('schedule.noneAvailable')}</p>
    {/if}
    {#each byDay(open) as [day, list] (day)}
      <h3>{longDate(day)}</h3>
      <ul class="list">
        {#each list as s (s.id)}
          <li>
            <div class="what">
              <strong>{s.title}</strong>
              <span class="small muted">{[when(s), s.location, t('schedule.with', { name: who(s.coach) }), s.groupName ? t('schedule.forGroup', { name: s.groupName }) : ''].filter(Boolean).join(' · ')}</span>
              {#if s.description}<span class="small desc">{s.description}</span>{/if}
            </div>
            <span class="acts">
              <span class="small" class:muted={left(s) > 0}>{left(s) > 0 ? (s.capacity === 1 ? t('schedule.free') : t('schedule.placesLeft', { count: left(s) })) : t('schedule.full')}</span>
              <button class="primary small-btn" disabled={busy || left(s) <= 0} onclick={() => book(s)}>{t('schedule.book')}</button>
            </span>
          </li>
        {/each}
      </ul>
    {/each}
  </section>
{:else}
  <form class="card publish" onsubmit={publish}>
    <h2>{t('schedule.publishTitle')}</h2>
    <p class="small muted">{t('schedule.publishHint')}</p>
    <div class="fields">
      <label>{t('schedule.sessionTitle')}<input bind:value={form.title} maxlength="120" required placeholder={t('schedule.titlePlaceholder')} /></label>
      <label>{t('schedule.place')}<input bind:value={form.location} maxlength="200" placeholder={t('schedule.placePlaceholder')} /></label>
      <label>{t('schedule.date')}<input type="date" bind:value={form.date} required /></label>
      <label>{t('schedule.from')}<input type="time" bind:value={form.start} aria-invalid={!!timeProblem} aria-describedby="session-count" required /></label>
      <label>{t('schedule.to')}<input type="time" bind:value={form.end} aria-invalid={!!timeProblem} aria-describedby="session-count" required /></label>
      <label>{t('schedule.places')}<input type="number" min="1" max="500" bind:value={form.capacity} required /></label>
      <label>{t('schedule.whoCanBook')}
        <select bind:value={form.groupId}>
          <option value="">{t('schedule.allMembers')}</option>
          {#each groups as g}<option value={g.id}>{t('schedule.groupOnly', { name: g.name })}</option>{/each}
        </select>
      </label>
      <label>{t('schedule.repeat')}<select bind:value={form.weeks}>
        <option value={1}>{t('schedule.once')}</option>
        {#each [2, 4, 6, 8, 12, 26] as w}<option value={w}>{t('schedule.weeks', { count: w })}</option>{/each}
      </select></label>
    </div>
    <label class="check"><input type="checkbox" bind:checked={form.slots} /> {t('schedule.splitSlots')}</label>
    {#if form.slots}
      <label class="inline">{t('schedule.slotLength')}<input type="number" min="5" max="480" step="5" required bind:value={form.slotMinutes} aria-invalid={!!timeProblem} aria-describedby="session-count" style="width: 90px" /></label>
    {/if}
    <label>{t('schedule.description')}<textarea bind:value={form.description} rows="2" maxlength="2000" placeholder={t('schedule.descriptionPlaceholder')}></textarea></label>
    <div class="row end">
      <span class="small muted" id="session-count" aria-live="polite">{timeProblem || t('schedule.willMake', { count })}</span>
      <button class="primary" disabled={busy || !count || count > 200 || !form.title.trim()}>{t('schedule.publish')}</button>
    </div>
  </form>

  <section class="card">
    <h2>{t('schedule.yourSessions')}</h2>
    {#if !mine}{#if !error}<p class="muted small">{t('common.loading')}</p>{/if}
    {:else if !mine.length}<p class="muted small">{t('schedule.noSessions')}</p>{/if}
    {#each byDay(mine ?? []) as [day, list] (day)}
      <h3>{longDate(day)}</h3>
      <ul class="list">
        {#each list as s (s.id)}
          <li class:cancelled={s.cancelled}>
            {#if editing?.id === s.id}
              <form class="edit" onsubmit={(e) => { e.preventDefault(); saveEdit(); }}>
                <div class="fields">
                  <label>{t('schedule.sessionTitle')}<input required use:focusOnOpen bind:value={editing.title} maxlength="120" /></label>
                  <label>{t('schedule.place')}<input bind:value={editing.location} maxlength="200" /></label>
                  <label>{t('schedule.date')}<input type="date" required bind:value={editing.date} /></label>
                  <label>{t('schedule.from')}<input type="time" required bind:value={editing.start} /></label>
                  <label>{t('schedule.to')}<input type="time" required bind:value={editing.end} /></label>
                  <label>{t('schedule.places')}<input type="number" min={Math.max(1, s.booked)} max="500" required bind:value={editing.capacity} /></label>
                </div>
                <label>{t('schedule.description')}<textarea bind:value={editing.description} rows="2" maxlength="2000"></textarea></label>
                {#if s.booked}<p class="small muted">{t('schedule.movingTells', { count: s.booked })}</p>{/if}
                <div class="row end"><button type="button" onclick={() => (editing = null)}>{t('common.cancel')}</button><button class="primary" disabled={busy} type="submit">{t('common.save')}</button></div>
              </form>
            {:else}
              <div class="what">
                <strong>{s.title}</strong>
                <span class="small muted">{[when(s), s.location, s.groupName ? t('schedule.forGroup', { name: s.groupName }) : '', t('schedule.bookedOf', { booked: num(s.booked), capacity: num(s.capacity) })].filter(Boolean).join(' · ')}</span>
                {#if s.cancelled}<span class="small badge danger">{t('schedule.cancelled')}</span>{/if}
                {#if s.attendees?.length}
                  <span class="people small">
                    {#each s.attendees as p (p.id)}
                      <span class="person">{who(p)}{#if !s.cancelled}<button class="x" aria-label={t('schedule.removeLabel', { name: who(p) })} onclick={() => removeAttendee(s, p)}>✕</button>{/if}</span>
                    {/each}
                  </span>
                {/if}
              </div>
              {#if !s.cancelled}
                <span class="acts">
                  <button class="small-btn" onclick={() => startEdit(s)}>{t('common.edit')}</button>
                  <button class="small-btn" disabled={busy} onclick={() => cancelSession(s)}>{t('schedule.cancelSession')}</button>
                </span>
              {/if}
            {/if}
          </li>
        {/each}
      </ul>
    {/each}
  </section>
{/if}

<section class="card">
  <h2>{t('schedule.calendarTitle')}</h2>
  <p class="small muted">{tab === 'run' ? t('schedule.calendarHintCoach') : t('schedule.calendarHint')}</p>
  {#if feed?.url}
    <div class="feed">
      <input readonly value={feed.url} aria-label={t('schedule.feedAddress')} onfocus={(e) => e.currentTarget.select()} />
      <button aria-live="polite" onclick={copy}>{copied ? t('schedule.copied') : t('schedule.copy')}</button>
      <a class="button" href={feed.webcal}>{t('schedule.openInCalendar')}</a>
    </div>
    <p class="small muted">{t('schedule.feedPrivate')}</p>
  {:else if feed?.active}
    <p class="small">{t('schedule.feedOn')}</p>
  {/if}
  <div class="row">
    <button onclick={newFeed}>{feed?.active ? t('schedule.newFeed') : t('schedule.getFeed')}</button>
    {#if feed?.active}<button class="link danger" onclick={stopFeed}>{t('schedule.stopFeed')}</button>{/if}
  </div>
</section>

<style>
  .tabs { display: flex; gap: 4px; border-bottom: 1px solid var(--border); margin: 12px 0 16px; }
  .tabs button { border: 0; border-bottom: 2px solid transparent; border-radius: 0; background: none; padding: 8px 14px; color: var(--text-secondary); font-weight: 500; }
  .tabs button.active { color: var(--text-primary); border-bottom-color: var(--accent-text); }
  .card { margin-bottom: 12px; }
  .card h2 { margin: 0 0 8px; font-size: 1.1rem; }
  h3 { font-size: 0.85rem; margin: 14px 0 6px; color: var(--text-secondary); text-transform: uppercase; letter-spacing: 0.04em; }
  .list { list-style: none; margin: 0; padding: 0; display: grid; }
  .list li { display: flex; gap: 12px; justify-content: space-between; align-items: center; padding: 10px 0; border-top: 1px solid var(--border); flex-wrap: wrap; }
  .list li:first-child { border-top: 0; }
  .list li.cancelled .what strong { text-decoration: line-through; color: var(--text-secondary); }
  .what { display: grid; gap: 2px; min-width: 0; flex: 1 1 260px; }
  .desc { color: var(--text-secondary); white-space: pre-wrap; }
  .acts { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  .badge { justify-self: start; padding: 1px 8px; border-radius: 999px; background: var(--surface-2); }
  .badge.danger { color: var(--danger, #c0392b); }
  .people { display: flex; gap: 6px; flex-wrap: wrap; margin-top: 4px; }
  .person { display: inline-flex; align-items: center; gap: 4px; padding: 2px 4px 2px 10px; border-radius: 999px; background: var(--surface-2); }
  .x { border: 0; background: none; padding: 0 4px; cursor: pointer; color: var(--text-secondary); font-size: 0.75rem; }
  .publish, .edit { display: grid; gap: 10px; }
  .publish h2, .publish p { margin: 0; }
  .edit { flex: 1 1 100%; }
  .fields { display: grid; gap: 10px; grid-template-columns: repeat(auto-fill, minmax(min(100%, 170px), 1fr)); }
  label { display: grid; gap: 4px; }
  label.check, label.inline { display: flex; gap: 8px; align-items: center; }
  .end { justify-content: flex-end; align-items: center; gap: 12px; }
  .feed { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin: 8px 0; }
  .feed input { flex: 1 1 320px; font-family: monospace; font-size: 0.8rem; }
  .button { display: inline-block; padding: 8px 12px; border: 1px solid var(--border); border-radius: 8px; text-decoration: none; color: var(--text-primary); }
  .small-btn { padding: 4px 10px; font-size: 0.85rem; }
  .link { border: 0; background: none; padding: 0; cursor: pointer; color: var(--accent-text); font: inherit; }
  .link.danger { color: var(--danger, #c0392b); }
  .ok { color: var(--good-text); }
</style>
