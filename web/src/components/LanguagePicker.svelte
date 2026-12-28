<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- Picks the website's language: one with a translation file, or the browser's. Applies at once; signed in,
     it's saved to the account (so it follows the person to other browsers). -->
<script lang="ts">
  import { onceWhileBusy } from '../lib/resilience';
  import { bestLanguage, i18n, languageName, LANGUAGES, setLanguage, t } from '../lib/i18n.svelte';
  import { saveSettings, session } from '../lib/session.svelte';

  let { compact = false }: { compact?: boolean } = $props();
  const errorId = $props.id();
  let error = $state('');
  const browser = bestLanguage(navigator.languages ?? [navigator.language]);

  const choose = onceWhileBusy(async (value: string) => {
    error = '';
    const tag = value || null;
    try { await setLanguage(tag); }
    catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); return; }
    if (session.me && session.settings && !session.viewing) {
      try { await saveSettings({ set: { language: tag } }); }
      catch (e) { error = e instanceof Error ? e.message : t('common.somethingWrong'); }
    }
  });
</script>

{#if compact}
  {#if LANGUAGES.length > 1}
    <label class="compact small">{t('language.title')}
      <select aria-describedby={error ? errorId : undefined} value={i18n.chosen ?? ''} onchange={(e) => choose(e.currentTarget.value)}>
        <option value="">{t('language.browser', { name: languageName(browser) })}</option>
        {#each LANGUAGES as l (l)}<option value={l} lang={l}>{languageName(l)}</option>{/each}
      </select>
    </label>
    {#if error}<p class="error small" id={errorId} role="alert">{error}</p>{/if}
  {/if}
{:else}
  <section class="card">
    <h2>{t('language.title')}</h2>
    <p class="small muted">{t('language.about')}</p>
    <select aria-describedby={error ? errorId : undefined} value={i18n.chosen ?? ''} onchange={(e) => choose(e.currentTarget.value)} aria-label={t('language.title')}>
      <option value="">{t('language.browser', { name: languageName(browser) })}</option>
      {#each LANGUAGES as l (l)}<option value={l} lang={l}>{languageName(l)}</option>{/each}
    </select>
    {#if error}<p class="error small" id={errorId} role="alert">{error}</p>{/if}
    <p class="small muted">{t('language.help')}</p>
  </section>
{/if}

<style>
  section { margin-bottom: 16px; max-width: 520px; }
  select { max-width: 320px; }
  .compact { display: flex; gap: 8px; align-items: center; justify-content: center; color: var(--text-secondary); }
  .compact select { width: auto; }
</style>
