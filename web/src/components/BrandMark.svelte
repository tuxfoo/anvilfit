<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- The portal's logo and name; "Powered by AnvilFit" when a gym has branded it. -->
<script lang="ts">
  import { t } from '../lib/i18n.svelte';
  import { branding, brandName } from '../lib/branding.svelte';

  let { size = 'nav', preview }: { size?: 'nav' | 'login'; preview?: { name: string | null; logoUrl: string | null } } = $props();
  const b = $derived(preview ?? branding);
  const branded = $derived(!!(b.name || b.logoUrl));
  const name = $derived(preview ? (preview.name ?? 'AnvilFit') : brandName());
</script>

<div class="mark {size}">
  {#if b.logoUrl}<img src={b.logoUrl} alt={b.name ? t('brand.logoOf', { name: b.name }) : t('brand.logo')} />{/if}
  <div class="text">
    {#if size === 'login' && !preview}<h1>{name}</h1>{:else}<span class="name">{name}</span>{/if}
    {#if branded}<span class="powered">{t('brand.poweredAnvilfit')}</span>{/if}
  </div>
</div>

<style>
  .mark { display: flex; align-items: center; gap: 10px; min-width: 0; }
  .text { display: grid; min-width: 0; }
  .name { font-weight: 700; font-size: 1.15rem; overflow-wrap: anywhere; }
  .powered { font-size: 0.75rem; color: var(--text-secondary); }
  img { object-fit: contain; flex-shrink: 0; }
  .nav img { max-height: 44px; max-width: 88px; }
  .login { flex-direction: column; text-align: center; gap: 8px; }
  .login img { max-height: 110px; max-width: min(240px, 100%); }
  .login .name { font-size: 1.5rem; }
  .login h1 { margin: 0; }
</style>
