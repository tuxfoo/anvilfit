<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import { onDestroy } from 'svelte';
  import { uploadFile, type StoredFile } from '../lib/attachments';
  import { t } from '../lib/i18n.svelte';
  import FileChip from './FileChip.svelte';

  let { files = $bindable([]), uploading = $bindable(false), disabled = false, photos = 0 }: {
    files?: StoredFile[]; uploading?: boolean; disabled?: boolean; photos?: number;
  } = $props();
  let percent = $state(0);
  let error = $state('');
  const errorId = $props.id();
  const controller = new AbortController();
  onDestroy(() => { controller.abort(); uploading = false; });

  async function add(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const selected = [...(input.files ?? [])].slice(0, 4 - photos - files.length);
    input.value = '';
    if (uploading || disabled) return;
    uploading = true; error = '';
    try {
      for (const file of selected) {
        percent = 0;
        const stored = await uploadFile(file, p => percent = p, controller.signal);
        if (controller.signal.aborted) return;
        files = [...files, stored];
      }
    } catch (e) { error = e instanceof Error ? e.message : t('files.failed'); }
    finally { if (!controller.signal.aborted) uploading = false; }
  }
</script>

{#each files as file (file.id)}
  <FileChip {file} remove={() => files = files.filter(f => f.id !== file.id)} />
{/each}
{#if files.length + photos < 4}
  <label class="file-add small" class:disabled={disabled || uploading}>
    {t('files.add')}
    <input type="file" multiple onchange={add} disabled={disabled || uploading} aria-describedby={error ? errorId : undefined}
      accept=".pdf,.txt,.csv,.docx,.xlsx,.pptx,.odt,.ods,.odp,.mp3,.m4a,.aac,.ogg,.opus,.mp4,.webm" />
  </label>
{/if}
{#if uploading}<span role="status" class="small">{t('files.uploading', { percent })}</span>{/if}
{#if error}<span id={errorId} class="error small" role="alert">{error}</span>{/if}

<style>
  .file-add { display: inline-flex; align-items: center; border: 1px dashed var(--border); border-radius: 8px; padding: 6px 10px; min-height: var(--target); cursor: pointer; }
  .file-add:focus-within { outline: 2px solid var(--focus); }
  .disabled { opacity: 0.5; cursor: default; }
  input { position: absolute; width: 1px; height: 1px; opacity: 0; }
</style>
