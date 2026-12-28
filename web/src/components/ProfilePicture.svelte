<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<script lang="ts">
  import Avatar from './Avatar.svelte';
  import { api } from '../lib/api';
  import { t } from '../lib/i18n.svelte';

  let { id, name, picture = $bindable(), admin = false }: { id: string; name: string; picture?: string | null; admin?: boolean } = $props();
  let selected = $state<File>();
  let busy = $state(false);
  const errorId = $props.id();
  let error = $state('');

  async function change(file?: File) {
    if (!file && !confirm(t('picture.confirm', { name }))) return;
    busy = true;
    error = '';
    try {
      if (file) picture = (await api.putFile<{ id: string }>('/me/picture', file)).id;
      else {
        await api.del(admin ? '/admin/users/' + encodeURIComponent(id) + '/picture' : '/me/picture');
        picture = null;
      }
      selected = undefined;
    } catch (e) { error = e instanceof Error ? e.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }
</script>

<div class="row">
  <Avatar {id} {name} {picture} size={admin ? 36 : 72} preview={selected} />
  {#if !admin}
    <label>{t('picture.choose')}
      <input aria-describedby={error ? errorId : undefined} type="file" accept="image/png,image/jpeg" disabled={busy} onchange={e => {
        selected = e.currentTarget.files?.[0];
        e.currentTarget.value = '';
        error = '';
      }} />
    </label>
  {/if}
  {#if selected}
    <button class="primary" disabled={busy} onclick={() => change(selected)}>{t('common.save')}</button>
    <button disabled={busy} onclick={() => { selected = undefined; error = ''; }}>{t('common.cancel')}</button>
  {:else if picture}
    <button class="danger" disabled={busy} onclick={() => change()}>{t('picture.remove')}</button>
  {/if}
</div>
{#if error}<p class="error" id={errorId} role="alert">{error}</p>{/if}

<style>
  .row { display: flex; align-items: center; flex-wrap: wrap; gap: 0.5rem; }
  label, input { max-width: 100%; }
</style>
