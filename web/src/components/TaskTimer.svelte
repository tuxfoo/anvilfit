<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- An optional timer next to a task: a countdown when the coach set one (squats in 2 minutes), otherwise a
     stopwatch for timed results (a plank, a 1 km run) whose time can be used as the result. Nothing is saved
     until the member saves a result; it's only there for convenience. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { onDestroy } from 'svelte';

  let { seconds = null, onuse, label = null }: { seconds?: number | null; onuse?: (s: number) => void; /** Start button text (a rest timer: "Rest 1:30"). */ label?: string | null } = $props();

  let running = $state(false);
  let elapsedMs = $state(0);
  let startedAt = 0;
  let timer: ReturnType<typeof setInterval> | null = null;
  let finished = $state(false);
  const countdown = $derived(seconds != null);
  const shownS = $derived(countdown ? Math.max(0, seconds! - elapsedMs / 1000) : elapsedMs / 1000);

  function tick() {
    elapsedMs = Date.now() - startedAt;
    if (countdown && elapsedMs >= seconds! * 1000) { stop(); elapsedMs = seconds! * 1000; finished = true; alarm(); }
  }
  /** Keeps the screen on while it runs, where the browser allows it (mid-set, the phone shouldn't lock). */
  let lock: { release: () => Promise<void> } | null = null;
  async function awake(on: boolean) {
    try {
      if (on && !lock) lock = await (navigator as Navigator & { wakeLock?: { request: (t: 'screen') => Promise<{ release: () => Promise<void> }> } }).wakeLock?.request('screen') ?? null;
      else if (!on && lock) { await lock.release(); lock = null; }
    } catch { lock = null; }
  }
  function start() {
    finished = false;
    startedAt = Date.now() - elapsedMs;
    running = true;
    timer = setInterval(tick, 100);
    awake(true);
  }
  function stop() { running = false; if (timer) clearInterval(timer); timer = null; awake(false); }
  function reset() { stop(); elapsedMs = 0; finished = false; }
  onDestroy(stop);

  /** A short beep and a buzz when the countdown ends (no sound files, nothing loaded). */
  function alarm() {
    try {
      const ctx = new AudioContext();
      for (const at of [0, 0.35, 0.7]) {
        const o = ctx.createOscillator(), g = ctx.createGain();
        o.frequency.value = 880; o.connect(g); g.connect(ctx.destination);
        g.gain.setValueAtTime(0.2, ctx.currentTime + at); g.gain.setValueAtTime(0, ctx.currentTime + at + 0.2);
        o.start(ctx.currentTime + at); o.stop(ctx.currentTime + at + 0.25);
      }
      setTimeout(() => ctx.close(), 1500);
    } catch { /* no audio: the screen still says time's up */ }
    navigator.vibrate?.([200, 100, 200]);
  }
  const fmt = (s: number) => {
    const t = countdown ? Math.ceil(s) : Math.floor(s * 10) / 10;
    const m = Math.floor(t / 60), sec = t - m * 60;
    return `${m}:${(countdown ? String(Math.round(sec)) : sec.toFixed(1)).padStart(countdown ? 2 : 4, '0')}`;
  };
</script>

<div class="timer" class:finished>
  {#if !label || running || elapsedMs || finished}<span class="clock" role="timer" aria-live={finished ? 'assertive' : 'off'}>{finished ? t('timer.up') : fmt(shownS)}</span>{/if}
  {#if running}<button type="button" class="small-btn" onclick={stop}>{countdown ? t('timer.pause') : t('timer.stop')}</button>
  {:else}<button type="button" class="small-btn" onclick={start}>{elapsedMs && !finished ? (countdown ? t('timer.resumeCountdown') : t('timer.resumeStopwatch')) : (label ?? (countdown ? t('timer.startCountdown') : t('timer.startStopwatch')))}</button>{/if}
  {#if elapsedMs && !running}<button type="button" class="small-btn" onclick={reset}>{t('timer.reset')}</button>{/if}
  {#if !countdown && onuse && elapsedMs >= 1000 && !running}
    <button type="button" class="small-btn" onclick={() => onuse(Math.round(elapsedMs / 1000))}>{t('timer.use')}</button>
  {/if}
</div>

<style>
  .timer { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  .clock { font-variant-numeric: tabular-nums; font-weight: 600; min-width: 4.5ch; }
  .finished .clock { color: var(--accent-text); }
  .small-btn { padding: 3px 10px; font-size: 0.8rem; }
</style>
