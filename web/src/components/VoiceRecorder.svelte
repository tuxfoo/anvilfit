<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Records a short voice note for a message and uploads it (the server checks it and rebuilds the file,
     keeping only the audio). Hidden in browsers that can't record Opus. -->
<script lang="ts">
  import { elapsed } from '../lib/format';
  import { onDestroy } from 'svelte';
  import { t } from '../lib/i18n.svelte';
  import { MAX_VOICE_SECONDS, uploadVoice, voiceRecordingType } from '../lib/media';
  import VoiceNote from './VoiceNote.svelte';

  let { voice = $bindable(null), disabled = false, memberId, asMember = false }: {
    voice?: string | null; disabled?: boolean;
    /** Whose account it's stored in (as for photos): an explicit member, or the member being viewed. */
    memberId?: string; asMember?: boolean;
  } = $props();

  const type = voiceRecordingType();
  let phase = $state<'idle' | 'asking' | 'recording' | 'uploading'>('idle');
  let seconds = $state(0);
  let error = $state('');
  let recorder: MediaRecorder | null = null;
  let stream: MediaStream | null = null;
  let chunks: Blob[] = [];
  let timer: ReturnType<typeof setInterval> | undefined;
  let cancelled = false;

  const clock = (s: number) => elapsed(s, false);

  async function start() {
    if (!type || phase !== 'idle') return;
    cancelled = false;
    error = ''; phase = 'asking';
    try { stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true } }); }
    catch { error = t('voice.noMicrophone'); phase = 'idle'; return; }
    if (cancelled) { release(); return; }
    chunks = [];
    try {
      recorder = new MediaRecorder(stream, { mimeType: type, audioBitsPerSecond: 32_000 });
      recorder.ondataavailable = (e) => { if (e.data.size) chunks.push(e.data); };
      recorder.onstop = finish;
      recorder.start(1000);
    } catch { release(); error = t('voice.noMicrophone'); phase = 'idle'; return; }
    const began = performance.now();
    seconds = 0; phase = 'recording';
    timer = setInterval(() => {
      seconds = Math.floor((performance.now() - began) / 1000);
      if (seconds >= MAX_VOICE_SECONDS) stop();
    }, 250);
  }

  function stop() {
    clearInterval(timer);
    if (recorder?.state === 'recording') recorder.stop();
  }
  function cancel() { cancelled = true; stop(); }
  function release() { stream?.getTracks().forEach((tr) => tr.stop()); stream = null; }

  async function finish() {
    clearInterval(timer);
    release();
    const parts = chunks; chunks = [];
    if (cancelled || !parts.length) { phase = 'idle'; return; }
    phase = 'uploading';
    try { voice = (await uploadVoice(new Blob(parts, { type: type ?? '' }), { memberId, asMember })).id; }
    catch (e) { error = e instanceof Error ? e.message : t('voice.couldNotUpload'); }
    finally { phase = 'idle'; }
  }

  onDestroy(() => { cancelled = true; stop(); release(); });
</script>

{#if type}
  <span class="voice">
    {#if voice}
      <span class="pending"><VoiceNote id={voice} {memberId} label={t('voice.toSend')} /><button type="button" class="x" aria-label={t('voice.remove')} onclick={() => (voice = null)}>✕</button></span>
    {:else if phase === 'recording'}
      <span class="rec small" role="timer"><span class="dot" aria-hidden="true"></span>{t('voice.recording', { time: clock(seconds), max: clock(MAX_VOICE_SECONDS) })}</span>
      <button type="button" class="small-btn primary" onclick={stop}>{t('voice.stop')}</button>
      <button type="button" class="small-btn" onclick={cancel}>{t('common.cancel')}</button>
    {:else}
      <button type="button" class="pick small" disabled={disabled || phase !== 'idle'} onclick={start}>
        {phase === 'uploading' ? t('voice.uploading') : phase === 'asking' ? t('voice.asking') : t('voice.record')}
      </button>
    {/if}
  </span>
  {#if error}<p class="error small" role="alert">{error}</p>{/if}
{/if}

<style>
  .voice { display: inline-flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  .pending { position: relative; display: inline-flex; align-items: center; gap: 6px; }
  .x { width: 22px; height: 22px; padding: 0; border-radius: 50%; font-size: 0.7rem; line-height: 1; }
  .pick { border: 1px dashed var(--border); border-radius: 8px; padding: 6px 10px; cursor: pointer; color: var(--text-secondary); background: none; font-family: inherit; }
  .small-btn { padding: 4px 10px; font-size: 0.85rem; }
  .pick:disabled { opacity: 0.5; cursor: default; }
  .rec { display: inline-flex; align-items: center; gap: 6px; font-variant-numeric: tabular-nums; }
  .dot { width: 10px; height: 10px; border-radius: 50%; background: var(--danger, #c0392b); animation: pulse 1s ease-in-out infinite; }
  @keyframes pulse { 50% { opacity: 0.3; } }
  @media (prefers-reduced-motion: reduce) { .dot { animation: none; } }
</style>
