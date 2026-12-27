<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script module lang="ts">
  import { api, auth } from '../lib/api';

  // Share one request across messages by the same author, only while displayed.
  const active = new Map<string, { blob: Promise<Blob>; users: number }>();
</script>

<script lang="ts">
  let { id, name, size = 30, preview, revision = 0, onload }: {
    id: string; name: string; size?: number; preview?: File; revision?: number; onload?: (hasPicture: boolean) => void;
  } = $props();
  let url = $state('');
  const initials = $derived(name.trim().split(/\s+/).slice(0, 2).map(word => Array.from(word)[0]).join('').toUpperCase() || '?');

  $effect(() => {
    url = '';
    if (preview) {
      const local = URL.createObjectURL(preview);
      url = local;
      return () => URL.revokeObjectURL(local);
    }
    if (!id) return;
    const key = JSON.stringify([auth.token, id, revision]);
    const entry = active.get(key) ?? { blob: api.blob('/profile-pictures/' + encodeURIComponent(id)), users: 0 };
    active.set(key, entry);
    entry.users++;
    let disposed = false;
    let src = '';
    entry.blob.then(blob => {
      if (disposed) return;
      src = URL.createObjectURL(blob);
      url = src;
      onload?.(true);
    }, () => { if (!disposed) onload?.(false); });
    return () => {
      disposed = true;
      if (src) URL.revokeObjectURL(src);
      if (!--entry.users) active.delete(key);
    };
  });
</script>

<span class="avatar" aria-hidden="true" style:width="{size}px" style:height="{size}px" style:font-size="{size * 0.4}px">
  {#if url}<img src={url} alt="" onerror={() => url = ''} />{:else}{initials}{/if}
</span>

<style>
  .avatar { display: inline-grid; place-items: center; border-radius: 50%; overflow: hidden; vertical-align: middle;
    margin-inline-end: 0.45rem; background: var(--surface-2); color: var(--text-primary); flex: none; font-weight: 600; }
  img { width: 100%; height: 100%; object-fit: cover; min-height: 0; min-width: 0; }
</style>
