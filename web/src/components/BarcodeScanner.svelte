<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Scan a product barcode: with the camera (HTTPS or localhost only), from a photo of the barcode,
  or by typing the number. Calls onresult with the digits.
-->
<script lang="ts">
  import { showDialog } from '../lib/dialog';
  import { t } from '../lib/i18n.svelte';
  import { onDestroy, tick } from 'svelte';
  import { barcodeReader, cameraAvailable, looksLikeBarcode } from '../lib/barcode';

  let { onresult }: { onresult: (code: string) => void } = $props();

  let dialog: HTMLDialogElement;
  let video = $state<HTMLVideoElement | null>(null);
  let stream: MediaStream | null = null;
  let timer: ReturnType<typeof setTimeout> | null = null;
  let status = $state('');
  let error = $state('');
  let typed = $state('');
  let busy = $state(false);
  let live = $state(false);

  let generation = 0;
  onDestroy(stop);
  export async function open() {
    const run = ++generation;
    error = ''; status = ''; typed = ''; live = false;
    showDialog(dialog);
    if (!cameraAvailable()) {
      status = window.isSecureContext ? '' : t('barcode.needsHttps');
      return;
    }
    try {
      const camera = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: 'environment' }, width: { ideal: 1280 } }, audio: false });
      if (run !== generation || !dialog.open) { camera.getTracks().forEach((track) => track.stop()); return; }
      stream = camera;
      live = true;
      // The video element appears once `live` is set.
      await tick();
      if (video) { video.srcObject = stream; await video.play(); }
      status = t('barcode.point');
      const read = await barcodeReader();
      const scan = async () => {
        if (!stream || run !== generation) return;
        if (!video || video.readyState < 2) { timer = setTimeout(scan, 300); return; }
        const code = await read(video).catch(() => null);
        if (run !== generation) return;
        if (code && looksLikeBarcode(code)) { done(code); return; }
        if (stream) timer = setTimeout(scan, 250);
      };
      scan();
    } catch (e) {
      if (run !== generation) return;
      stop();
      error = e instanceof DOMException && e.name === 'NotAllowedError'
        ? t('barcode.refused')
        : t('barcode.noCamera');
    }
  }

  function stop() {
    ++generation;
    if (timer) clearTimeout(timer);
    timer = null;
    stream?.getTracks().forEach((t) => t.stop());
    stream = null;
    live = false;
  }

  function done(code: string) {
    stop();
    dialog.close();
    onresult(code.replace(/[\s-]/g, ''));
  }

  async function fromPhoto(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    const run = generation;
    if (!file) return;
    if (busy) return;
    busy = true; error = '';
    try {
      const code = await (await barcodeReader())(file);
      if (run !== generation) return;
      if (code && looksLikeBarcode(code)) done(code);
      else error = t('barcode.notFound');
    } catch { error = t('barcode.unreadable'); }
    finally { busy = false; }
  }

  function submitTyped(e: SubmitEvent) {
    e.preventDefault();
    if (!looksLikeBarcode(typed)) { error = t('barcode.digits'); return; }
    done(typed);
  }
</script>

<dialog bind:this={dialog} aria-labelledby="scan-title" onclose={stop}>
  <div class="spread">
    <h2 tabindex="-1" id="scan-title">{t('barcode.scanBarcode')}</h2>
    <button type="button" class="icon" aria-label={t('common.close')} onclick={() => dialog.close()}>✕</button>
  </div>
  {#if live}
    <div class="viewfinder">
      <!-- svelte-ignore a11y_media_has_caption (a live camera view has no speech) -->
      <video bind:this={video} playsinline muted></video>
      <div class="guide" aria-hidden="true"></div>
    </div>
  {/if}
  <p class="small muted" role="status" class:sr-only={!status}>{status}</p>
  {#if error}<p class="error small" id="barcodescanner-error" role="alert">{error}</p>{/if}
  <div class="ways">
    <label class="button-like">
      {busy ? t('barcode.reading') : t('barcode.takePhoto')}
      <input type="file" accept="image/*" capture="environment" onchange={fromPhoto} disabled={busy} />
    </label>
    <form class="typed" onsubmit={submitTyped}>
      <label>{t('barcode.typeNumber')}
        <input bind:value={typed} required aria-invalid={error === t('barcode.digits')} aria-describedby={error ? 'barcodescanner-error' : undefined} inputmode="numeric" autocomplete="off" maxlength="20" placeholder={t('food.barcodeExample')} />
      </label>
      <button class="primary" type="submit">{t('barcode.lookUp')}</button>
    </form>
  </div>
</dialog>

<style>
  dialog {
    border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(520px, calc(100vw - 24px));
    background: var(--surface-1); color: var(--text-primary);
  }
  dialog::backdrop { background: rgba(0, 0, 0, 0.55); }
  h2 { margin: 0; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .viewfinder { position: relative; margin-top: 12px; border-radius: 10px; overflow: hidden; background: #000; aspect-ratio: 4 / 3; }
  video { width: 100%; height: 100%; object-fit: cover; display: block; }
  .guide { position: absolute; inset: 30% 10%; border: 2px solid rgba(255, 255, 255, 0.85); border-radius: 8px; box-shadow: 0 0 0 999px rgba(0, 0, 0, 0.25); }
  .ways { display: grid; gap: 12px; margin-top: 12px; }
  .button-like {
    display: inline-flex; justify-content: center; padding: 8px 14px; border: 1px solid var(--border); border-radius: 8px;
    cursor: pointer; background: var(--surface-2);
  }
  .button-like:focus-within { outline: 2px solid var(--focus); outline-offset: 2px; }
  .button-like input { position: absolute; width: 1px; height: 1px; opacity: 0; }
  .typed { display: flex; gap: 8px; align-items: end; flex-wrap: wrap; }
  .typed label { display: grid; gap: 4px; flex: 1; min-width: 200px; }
</style>
