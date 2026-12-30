<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  Add or edit a food entry. Entries from other apps (via Health Connect) can be edited too: the
  change is kept in AnvilFit, and later syncs from that app won't overwrite it.
  Every nutrient Health Connect knows is available, grouped; servings scale all amounts.
  Photos, a Markdown note, and an optional clock time (Clear = just the day and meal).
-->
<script lang="ts">
  import { keepDialog } from '../lib/recovery.svelte';
  import DraftNotice from './DraftNotice.svelte';
  import { latestOnly } from '../lib/latest';
  import { showDialog } from '../lib/dialog';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import RevertButton from './RevertButton.svelte';
  import BarcodeScanner from './BarcodeScanner.svelte';
  import { fetchProductPhoto, lookupBarcode, type FoodProduct } from '../lib/barcode';
  import { api, newId } from '../lib/api';
  import { isoToZoned, nowZoned, num, originLabel, zonedToIso } from '../lib/format';
  import { noFuture } from '../lib/noFuture';
  import { MAX_PHOTOS, uploadPhoto } from '../lib/media';
  import { renderMarkdown } from '../lib/markdown';
  import Photo from './Photo.svelte';
  import CommentThread from './CommentThread.svelte';
  import { nutrientUnit, MEAL_TIMES, MEALS, allNutrients, amount, mainNutrients, mealOf, moreByGroup, nutrientName, payloadOf, shortLabel, type Meal, type NutritionPayload } from '../lib/nutrition';
  import { tz } from '../lib/session.svelte';
  import { KINDS, ORIGIN_ANVILFIT, type SyncRecord } from '../lib/types';

  let { onsaved, oncomments }: { onsaved: () => void; oncomments?: () => void } = $props();

  let dialog: HTMLDialogElement;
  let record = $state<SyncRecord | null>(null);
  let busy = $state(false);
  let error = $state('');
  let showMore = $state(false);

  // Form state. Nutrient values are keyed by catalog key; null = not reported.
  let name = $state('');
  let meal = $state<Meal>('SNACK');
  let date = $state('');
  /** HH:MM, or '' when the entry has no clock time. */
  let clock = $state('');
  let photos = $state<string[]>([]);
  let uploading = $state(0);
  let viewing = $state<string | null>(null);
  let notePreview = $state(false);
  let kcal = $state<number | null>(null);
  /** Calories worked out from protein, carbs and fat (the default for typing an entry in); unlocked, typed. */
  let kcalLocked = $state(true);
  let values = $state<Record<string, number | null>>({});
  let servings = $state(1);
  let servingSize = $state('');
  let note = $state('');
  let other = $state<Record<string, number>>({});
  // Barcode: the scanned code (kept on the entry), what the database had, and credits for its photo.
  let scanner: BarcodeScanner;
  let barcode = $state<string | null>(null);
  let brand = $state('');
  let product = $state<FoodProduct | null>(null);
  let basis = $state<'serving' | '100'>('serving');
  let scanMsg = $state('');
  let looking = $state(false);
  let photoCredits = $state<Record<string, string>>({});
  let fetchingPhoto = $state(false);
  let fromMine = $state(false);
  // The member's recent distinct foods, for logging the same thing again with one tap.
  let recent = $state<SyncRecord[]>([]);
  let recentFrom = $state<string | null>(null);
  // Favourite foods (copies kept on the server, one per barcode or name), listed before the recent ones.
  let favourites = $state<SyncRecord[]>([]);
  let faveBusy = $state(false);
  /** Same rule as the server: the barcode, else the name with case and spaces ignored. */
  const foodKey = (p: { barcode?: string | null; name?: string | null }) =>
    p.barcode?.trim() ? `barcode:${p.barcode.trim()}` : p.name?.trim() ? `name:${p.name.trim().toLowerCase().replace(/\s+/g, ' ')}` : null;
  const favouriteOf = (p: { barcode?: string | null; name?: string | null }) => {
    const k = foodKey(p);
    return k ? favourites.find((f) => foodKey(payloadOf(f)) === k) ?? null : null;
  };
  // Recent foods that aren't favourites already (those are listed above them).
  const recentOnly = $derived(recent.filter((r) => !favouriteOf(payloadOf(r))));
  function loadFavourites() { api.get<SyncRecord[]>('/food/favourites').then((r) => { favourites = r; }).catch((e) => { error = e.message; }); }
  /** Keeps a logged entry's food as a favourite (the server copies it), or lets one go. */
  async function setFavourite(entryId: string | null, existing: SyncRecord | null) {
    if (faveBusy || (existing && !confirm(t('common.removeFavourite')))) return;
    faveBusy = true; error = '';
    try {
      if (existing) await api.del(`/food/favourites/${existing.id}`);
      else if (entryId) await api.post('/food/favourites', { entryId });
      favourites = await api.get<SyncRecord[]>('/food/favourites');
      // A chosen food stays chosen: as its new favourite, or (removed) as its recent entry.
      if (recentFrom) {
        const was = [...favourites, ...recent].find((r) => r.id === recentFrom) ?? existing;
        const k = was ? foodKey(payloadOf(was)) : null;
        recentFrom = (k && [...favourites, ...recent].find((r) => foodKey(payloadOf(r)) === k)?.id) || null;
      }
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { faveBusy = false; }
  }

  const external = $derived(record != null && record.provenance.origin !== ORIGIN_ANVILFIT);
  const round = (v: number) => Number(v.toFixed(Math.abs(v) >= 100 ? 0 : Math.abs(v) >= 1 ? 1 : 2));
  /** 4 kcal per gram of protein and carbs, 9 per gram of fat; null until one of them is filled in. */
  const fromMacros = $derived.by(() => {
    const p = values.proteinG, c = values.carbsG, f = values.fatG;
    if (p == null && c == null && f == null) return null;
    return Math.round((p ?? 0) * 4 + (c ?? 0) * 4 + (f ?? 0) * 9);
  });
  $effect(() => { if (kcalLocked) kcal = fromMacros; });
  /** A listed or stored calorie count is kept as it is unless it's what the macros come to anyway. */
  const lockIfMatches = (k: number | null) => { kcalLocked = k == null || (fromMacros != null && Math.abs(fromMacros - k) <= 1); };

  /** Opens the dialog for a new entry. */
  export function add(defaultMeal: Meal, defaultAt: string) {
    barcodeGate.start(); looking = false;
    record = null; error = '';
    name = ''; meal = defaultMeal; date = defaultAt.slice(0, 10); clock = defaultAt.slice(11, 16); kcal = null; note = ''; other = {};
    photos = []; viewing = null; notePreview = false;
    servings = 1; servingSize = '';
    values = Object.fromEntries(allNutrients().map((n) => [n.key, null]));
    kcalLocked = true;
    showMore = false;
    barcode = null; brand = ''; product = null; scanMsg = ''; photoCredits = {}; recentFrom = null;
    showDialog(dialog);
    loadRecent();
    loadFavourites();
  }

  function loadRecent() {
    api.get<SyncRecord[]>('/food/recent').then((r) => { recent = r; }).catch((e) => { error = e.message; });
  }

  /** Fill the form from a recent food (not its photos: those belong to that entry). */
  function useRecent(r: SyncRecord) {
    const p = payloadOf(r);
    fillFrom(p);
    barcode = p.barcode ?? null; product = null; scanMsg = ''; fromMine = false; recentFrom = r.id;
  }

  /** A scanned (or typed) barcode: the member's own last entry for it first, else the food database. */
  const barcodeGate = latestOnly();
  async function onBarcode(code: string) {
    const run = barcodeGate.start();
    looking = true; scanMsg = ''; error = ''; fromMine = false;
    try {
      const r = await lookupBarcode(code);
      if (barcodeGate.stale(run)) return;
      barcode = r.barcode; product = r.product ?? null;
      if (r.mine) {
        fillFrom(payloadOf(r.mine));
        scanMsg = t('food.filledFromEntry', { date: new Date(r.mine.startTime).toLocaleDateString(intlLocale(), { day: 'numeric', month: 'short', timeZone: tz() }) });
        fromMine = true;
      } else if (product) {
        basis = product.servingAmount ? 'serving' : '100';
        applyProduct(product);
        scanMsg = '';
      } else {
        scanMsg = r.lookup === 'found' ? '' : t(`food.lookup.${r.lookup}`);
      }
    } catch (err) { if (!barcodeGate.stale(run)) error = err instanceof Error ? err.message : t('food.couldNotLookUp'); }
    finally { if (!barcodeGate.stale(run)) looking = false; }
  }

  /** Values from an earlier entry of the same product. */
  function fillFrom(p: NutritionPayload) {
    name = p.name ?? name; brand = p.brand ?? ''; kcal = Math.round(p.kcal);
    servings = p.servings ?? 1; servingSize = p.servingSize ?? '';
    values = Object.fromEntries(allNutrients().map((n) => { const v = p[n.key] as number | undefined; return [n.key, v == null ? null : round(v)]; }));
    showMore = moreByGroup().some((g) => g.items.some((n) => values[n.key] != null));
    lockIfMatches(kcal);
  }

  /** The database's values for one serving or 100 g/ml (servings then scales them). */
  function applyProduct(p: FoodProduct) {
    const amount = basis === 'serving' && p.servingAmount ? p.servingAmount : 100;
    const f = amount / 100;
    name = p.name ?? name; brand = p.brand ?? '';
    kcal = p.per100.kcal != null ? Math.round(p.per100.kcal * f) : kcal;
    values = Object.fromEntries(allNutrients().map((n) => { const v = p.per100[n.key]; return [n.key, v == null ? null : round(v * f)]; }));
    servings = 1;
    servingSize = basis === 'serving' && p.servingAmount && p.servingSize != null
      ? p.servingSize : t('units.value', { value: amount, unit: nutrientUnit(p.unit) });
    showMore = moreByGroup().some((g) => g.items.some((n) => values[n.key] != null));
    lockIfMatches(p.per100.kcal != null ? kcal : null);
  }

  function per100Summary(p: FoodProduct): string {
    const parts = [p.per100.kcal != null ? t('food.kcalValue', { value: num(p.per100.kcal) }) : t('food.caloriesNotListed')];
    for (const n of mainNutrients().slice(0, 3)) {
      const v = p.per100[n.key];
      if (v != null) parts.push(t('food.nutrientAmount', { amount: amount(v), unit: nutrientUnit(n.unit), name: shortLabel(n).toLocaleLowerCase(intlLocale()) }));
    }
    return t('food.per100', { unit: nutrientUnit(p.unit), parts: parts.join(' · ') });
  }

  async function addPackagePhoto() {
    if (!barcode) return;
    fetchingPhoto = true; error = '';
    try {
      const ph = await fetchProductPhoto(barcode);
      photos = [...photos, ph.id];
      photoCredits = { ...photoCredits, [ph.id]: ph.credit };
    } catch (err) { error = err instanceof Error ? err.message : t('food.couldNotGetPhoto'); }
    finally { fetchingPhoto = false; }
  }

  /** Opens an existing entry for editing, whichever app made it. */
  export function open(r: SyncRecord) {
    barcodeGate.start(); looking = false;
    const p = payloadOf(r);
    record = r; error = '';
    const at = isoToZoned(r.startTime, tz());
    name = p.name ?? ''; meal = mealOf(r, tz()); date = at.slice(0, 10); clock = p.timeUnknown ? '' : at.slice(11, 16); kcal = Math.round(p.kcal);
    photos = [...(p.photos ?? [])]; viewing = null; notePreview = false;
    note = p.note ?? ''; other = p.other ?? {};
    servings = p.servings ?? 1; servingSize = p.servingSize ?? '';
    barcode = p.barcode ?? null; brand = p.brand ?? ''; product = null; scanMsg = ''; photoCredits = { ...(p.photoCredits ?? {}) };
    values = Object.fromEntries(allNutrients().map((n) => {
      const v = p[n.key] as number | undefined;
      return [n.key, v == null ? null : round(v)];
    }));
    showMore = moreByGroup().some((g) => g.items.some((n) => values[n.key] != null)) || Object.keys(other).length > 0;
    lockIfMatches(kcal);
    showDialog(dialog);
    loadFavourites();
  }

  /** Changing servings scales calories and every nutrient by the same factor. */
  function setServings(next: number) {
    if (!(next > 0) || !(servings > 0)) { servings = next; return; }
    const f = next / servings;
    if (kcal != null) kcal = Math.round(kcal * f);
    for (const k of Object.keys(values)) if (values[k] != null) values[k] = round(values[k]! * f);
    other = Object.fromEntries(Object.entries(other).map(([k, v]) => [k, v * f]));
    servings = next;
  }

  const perServing = $derived.by(() => {
    if (kcal == null || !(servings > 0)) return null;
    const parts = [t('food.kcalValue', { value: num(kcal / servings) })];
    for (const n of mainNutrients().slice(0, 3)) {
      const v = values[n.key];
      if (v != null) parts.push(t('food.nutrientAmount', { amount: amount(v / servings), unit: nutrientUnit(n.unit), name: shortLabel(n).toLocaleLowerCase(intlLocale()) }));
    }
    return parts.join(' · ');
  });

  function setNow() { const n = nowZoned(tz()); date = n.slice(0, 10); clock = n.slice(11, 16); }

  async function addPhotos(e: Event) {
    const input = e.currentTarget as HTMLInputElement;
    const files = [...(input.files ?? [])].slice(0, MAX_PHOTOS - photos.length);
    input.value = '';
    error = '';
    for (const f of files) {
      uploading++;
      try { photos = [...photos, (await uploadPhoto(f)).id]; }
      catch (err) { error = t('food.fileFailed', { file: f.name, error: err instanceof Error ? err.message : t('food.uploadFailed') }); }
      finally { uploading--; }
    }
  }

  function openFull(id: string) { viewing = id; }

  async function save(e: SubmitEvent) {
    e.preventDefault();
    if (kcal == null || uploading) return;
    if (busy) return;
    busy = true; error = '';
    // Start from the stored payload so fields this form doesn't show are kept.
    const payload: NutritionPayload = { ...(record ? payloadOf(record) : {}), kcal, mealType: meal, other };
    payload.name = name.trim() || undefined;
    payload.note = note.trim() || undefined;
    payload.servings = servings !== 1 ? servings : undefined;
    payload.servingSize = servingSize.trim() || undefined;
    payload.timeUnknown = clock ? undefined : true;
    payload.photos = photos.length ? photos : undefined;
    payload.barcode = barcode ?? undefined;
    payload.brand = brand.trim() || undefined;
    const credits = Object.fromEntries(Object.entries(photoCredits).filter(([id]) => photos.includes(id)));
    payload.photoCredits = Object.keys(credits).length ? credits : undefined;
    for (const [k, v] of Object.entries(values)) payload[k] = v != null && !Number.isNaN(v) ? v : undefined;
    try {
      await api.push([{
        id: record?.id ?? newId(), kind: KINDS.nutrition, provenance: record?.provenance ?? { origin: ORIGIN_ANVILFIT },
        // Round-trip through JSON to drop undefined fields.
        startTime: zonedToIso(`${date}T${clock || MEAL_TIMES[meal]}`, tz()), payload: JSON.parse(JSON.stringify(payload)), baseVersion: record?.version,
      }]);
      dialog.close();
      onsaved();
    } catch (err) { error = err instanceof Error ? err.message : t('common.couldNotSave'); }
    finally { busy = false; }
  }

  async function remove() {
    if (busy || !confirm(t('common.confirmDelete'))) return;
    if (!record) return;
    busy = true; error = '';
    try { await api.remove(record); dialog.close(); onsaved(); }
    catch (err) { error = err instanceof Error ? err.message : t('common.couldNotDelete'); }
    finally { busy = false; }
  }

  const otherEntries = $derived(Object.entries(other));

  keepDialog('foodDialog', () => dialog, () => ({ record, name, meal, date, clock, photos, kcal, kcalLocked, values, servings, servingSize, note,
    other, showMore, barcode, brand, product, basis, photoCredits, fromMine, recentFrom }), (fields) => {
    ({ record, name, meal, date, clock, photos, kcal, kcalLocked, values, servings, servingSize, note,
    other, showMore, barcode, brand, product, basis, photoCredits, fromMine, recentFrom } = fields);
    if (!record) loadRecent();
    loadFavourites();
  }, open);
  function discard() {
    const changed = note !== (record ? payloadOf(record).note ?? '' : '') || photos.some(id => !record || !payloadOf(record).photos?.includes(id));
    return !changed || confirm(t('common.discardDraft'));
  }
</script>

<dialog oncancel={(e) => { if (!discard()) e.preventDefault(); }} bind:this={dialog} aria-labelledby="food-dialog-title">
  <DraftNotice dialog="foodDialog" />
  <form onsubmit={save}>
    <div class="spread">
      <h2 tabindex="-1" id="food-dialog-title">{record ? t('food.editFood') : t('food.addFood')}</h2>
      <button type="button" class="icon" aria-label={t('common.close')} onclick={() => { if (discard()) dialog.close(); }}>✕</button>
    </div>
    {#if external && record}
      <p class="small muted">
        {t(record.userEdited ? 'food.fromAppEdited' : 'food.fromApp', { app: originLabel(record.provenance.origin) })}
        {t('food.keptHere', { app: originLabel(record.provenance.origin) })}
      </p>
      <RevertButton {record} onreverted={(r) => { open(r); onsaved(); }} />
    {/if}

    <fieldset disabled={busy}>
      {#if !record}
        <div class="scan-row">
          <button type="button" onclick={() => scanner.open()} disabled={looking}>{looking ? t('food.lookingUp') : barcode ? t('food.scanAnother') : t('food.scan')}</button>
          {#if barcode}<span class="small muted">{t('food.barcode', { code: barcode })}</span>{/if}
        </div>
      {:else if barcode}
        <p class="small muted base">{t('food.barcode', { code: barcode })}</p>
      {/if}
      {#if !record && favourites.length}
        <div class="recent" role="group" aria-label={t('food.favouriteFoods')}>
          <span class="small muted">★ {t('food.favourites')}</span>
          {#each favourites as f (f.id)}
            {@const p = payloadOf(f)}
            <button type="button" class="chip" aria-pressed={recentFrom === f.id} onclick={() => useRecent(f)}
              title={`${t('food.kcalValue', { value: num(p.kcal) })}${p.servingSize ? ` · ${p.servingSize}` : ''}`}>{p.name}{p.brand ? ` (${p.brand})` : ''}</button>
          {/each}
        </div>
      {/if}
      {#if !record && recentOnly.length}
        <div class="recent" role="group" aria-label={t('food.recentFoods')}>
          <span class="small muted">{t('food.recent')}</span>
          {#each recentOnly.slice(0, 8) as r (r.id)}
            {@const p = payloadOf(r)}
            <button type="button" class="chip" aria-pressed={recentFrom === r.id} onclick={() => useRecent(r)}
              title={`${t('food.kcalValue', { value: num(p.kcal) })}${p.servingSize ? ` · ${p.servingSize}` : ''}`}>{p.name}{p.brand ? ` (${p.brand})` : ''}</button>
          {/each}
        </div>
      {/if}
      {#if !record && recentFrom}
        {@const chosen = favourites.find((f) => f.id === recentFrom) ?? recent.find((r) => r.id === recentFrom)}
        {@const fave = chosen ? (favourites.includes(chosen) ? chosen : favouriteOf(payloadOf(chosen))) : null}
        {#if chosen}
          <div class="writes"><button type="button" class="link small" disabled={faveBusy} onclick={() => setFavourite(fave ? null : chosen.id, fave)}>
            {fave ? t('food.unfavourite') : t('food.favourite')}</button></div>
        {/if}
      {/if}
      <p class="small" role="status" class:sr-only={!scanMsg}>{scanMsg}</p>
      {#if product && !record}
        <div class="product" aria-label={t('food.fromOpenFoodFacts')}>
          <div class="spread">
            <strong>{product.brand ? t('food.withBrand', { name: product.name ?? t('food.unnamedProduct'), brand: product.brand }) : product.name ?? t('food.unnamedProduct')}</strong>
            <span class="small muted">{product.quantity ?? ''}</span>
          </div>
          <p class="small muted">
            {per100Summary(product)}
          </p>
          <div class="row small">
            {#if product.servingAmount}
              <span>{t('food.fill')}</span>
              <div class="segmented" role="group" aria-label={t('food.fill')}>
                <button type="button" aria-pressed={basis === 'serving'} onclick={() => { basis = 'serving'; applyProduct(product!); }}>{t('food.serving1', { size: product.servingSize ?? t('units.value', { value: product.servingAmount, unit: nutrientUnit(product.unit) }) })}</button>
                <button type="button" aria-pressed={basis === '100'} onclick={() => { basis = '100'; applyProduct(product!); }}>{t('units.value', { value: 100, unit: nutrientUnit(product.unit) })}</button>
              </div>
            {/if}
            {#if fromMine}
              <button type="button" onclick={() => { basis = product!.servingAmount ? 'serving' : '100'; applyProduct(product!); fromMine = false; scanMsg = ''; }}>{t('food.useTheseValues')}</button>
            {/if}
            {#if product.nutriScore}<span class="badge" title={t('food.nutriScore')}>{t('food.nutriScoreBadge', { grade: product.nutriScore.toUpperCase() })}</span>{/if}
            {#if product.novaGroup}<span class="badge" title={t('food.novaProcessingGroup1')}>{t('food.nova', { group: product.novaGroup })}</span>{/if}
          </div>
          {#if product.allergens.length}<p class="small">{t('food.allergens', { list: product.allergens.join(', ') })}</p>{/if}
          <div class="row small">
            {#if product.hasPhoto && !Object.keys(photoCredits).some((id) => photos.includes(id))}
              <button type="button" onclick={addPackagePhoto} disabled={fetchingPhoto || photos.length >= MAX_PHOTOS}>{fetchingPhoto ? t('food.gettingPhoto') : t('food.addPackagePhoto')}</button>
            {/if}
            <span class="muted">{t('food.fromOpenFoodFacts2')}</span>
          </div>
        </div>
      {/if}
      <label class="wide">{t('food.name')} <input bind:value={name} maxlength="200" placeholder={t('food.eGPorridgeMilk')} /></label>
      {#if brand || barcode}<label class="wide">{t('food.brand')} <input bind:value={brand} maxlength="200" /></label>{/if}
      <div class="photos" aria-label={t('food.photos')}>
        {#each photos as id, i (id)}
          <div class="thumb">
            <button type="button" class="open" onclick={() => openFull(id)} aria-label={t('food.showPhoto', { n: i + 1 })}>
              <Photo {id} thumb alt={t('food.photoOf', { n: i + 1, name: name || t('food.thisFood') })} size={72} />
            </button>
            <button type="button" class="remove" aria-label={t('food.removePhoto', { n: i + 1 })} onclick={() => (photos = photos.filter((p) => p !== id))}>✕</button>
          </div>
        {/each}
        {#if uploading}<div class="thumb pending small muted" role="status">{t('food.uploading')}</div>{/if}
        {#if photos.length + uploading < MAX_PHOTOS}
          <label class="add-photo">
            <span aria-hidden="true">＋</span><span class="small">{t('food.photo')}</span>
            <input type="file" accept="image/*" multiple onchange={addPhotos} />
          </label>
        {/if}
      </div>
      {#if Object.keys(photoCredits).some((id) => photos.includes(id))}
        <p class="small muted base">{[...new Set(Object.entries(photoCredits).filter(([id]) => photos.includes(id)).map(([, c]) => c))].join('; ')}</p>
      {/if}
      {#if viewing}
        <button type="button" class="viewer" onclick={() => (viewing = null)} aria-label={t('food.closePhoto')}>
          <Photo id={viewing} alt={t('food.photoOfFood', { name: name || t('food.thisFood') })} />
        </button>
      {/if}
      <div class="grid">
        <label>{t('food.servings')}
          <input type="number" min="0.01" step="any" value={servings} required
            onchange={(e) => setServings(Number(e.currentTarget.value))} />
        </label>
        <label>{t('food.servingSize')} <input bind:value={servingSize} maxlength="100" placeholder={t('food.eG1Cup')} /></label>
        <label>{t('food.meal')}
          <select bind:value={meal}>{#each MEALS as m}<option value={m.meal}>{m.label}</option>{/each}</select>
        </label>
        <label>{t('food.date')} <input type="date" bind:value={date} use:noFuture={tz()} required /></label>
        <div class="time">
          <label>{t('food.time')} <input type="time" bind:value={clock} /></label>
          <div class="row">
            <button type="button" class="link" onclick={setNow}>{t('food.now')}</button>
            <button type="button" class="link" onclick={() => (clock = '')} disabled={!clock}>{t('food.clear')}</button>
          </div>
        </div>
      </div>
      <div class="grid">
        <label>{t('food.caloriesKcal')} <input type="number" min="0" max="20000" step="any" bind:value={kcal} required readonly={kcalLocked} class:locked={kcalLocked}
          title={kcalLocked ? t('food.kcalWorkedOut') : undefined} /></label>
        {#each mainNutrients() as n}
          <label>{shortLabel(n)} ({nutrientUnit(n.unit)}) <input type="number" min="0" step="any" bind:value={values[n.key]} /></label>
        {/each}
      </div>
      <p class="small muted base">
        {#if kcalLocked}{fromMacros == null ? t('food.kcalEnterMacros') : t('food.kcalWorkedOut')}{' '}{/if}
        <button type="button" class="link" onclick={() => (kcalLocked = !kcalLocked)}>{kcalLocked ? t('food.kcalTypeIt') : t('food.kcalFromMacros')}</button>
      </p>
      {#if perServing && servings !== 1}
        <p class="small muted base">{servingSize ? t('food.perServingSize', { size: servingSize, values: perServing }) : t('food.perServing', { values: perServing })}</p>
      {/if}

      <button type="button" class="link" aria-expanded={showMore} onclick={() => (showMore = !showMore)}>
        {showMore ? t('food.hideMore') : t('food.showMore')}
      </button>
      {#if showMore}
        {#each moreByGroup() as g}
          <div>
            <h3>{g.label}</h3>
            <div class="grid">
              {#each g.items as n}
                <label>{nutrientName(n)} ({nutrientUnit(n.unit)}) <input type="number" min="0" step="any" bind:value={values[n.key]} /></label>
              {/each}
            </div>
          </div>
        {/each}
        {#if otherEntries.length}
          <div>
            <h3>{t('food.otherValuesFromSource')}</h3>
            <dl class="grid">
              {#each otherEntries as [k, v]}<div><dt>{k}</dt><dd>{amount(v)}</dd></div>{/each}
            </dl>
          </div>
        {/if}
      {/if}
      {#if !clock}<p class="small muted base">{t('food.noTime', { meal: MEALS.find((m) => m.meal === meal)?.label ?? '' })}</p>{/if}
      <div class="wide note">
        <div class="spread">
          <label for="food-note">{t('food.note')}</label>
          <div class="row small" role="group" aria-label={t('food.noteView')}>
            <button type="button" class="link" aria-pressed={!notePreview} onclick={() => (notePreview = false)}>{t('food.write')}</button>
            <button type="button" class="link" aria-pressed={notePreview} onclick={() => (notePreview = true)} disabled={!note.trim()}>{t('food.preview')}</button>
          </div>
        </div>
        {#if notePreview && note.trim()}
          <div class="md">{@html renderMarkdown(note)}</div>
        {:else}
          <textarea id="food-note" bind:value={note} maxlength="4000" rows="3" placeholder={t('food.optional')}></textarea>
          <span class="small muted">{t('food.markdownBoldItalicLists')}</span>
        {/if}
      </div>
    </fieldset>

    {#if error}<p class="error" role="alert">{error}</p>{/if}

    <div class="spread actions writes">
      <div class="row">
        {#if record}
          <button type="button" class="danger" disabled={busy} onclick={remove}>{t('common.delete')}</button>
          {@const fave = favouriteOf(payloadOf(record))}
          {#if fave || name.trim() || barcode}
            <button type="button" disabled={busy || faveBusy} onclick={() => setFavourite(record!.id, fave)} aria-pressed={fave != null}>{fave ? `★ ${t('food.inFavourites')}` : `☆ ${t('food.favourite')}`}</button>
          {/if}
        {/if}
      </div>
      <div class="row">
        <button type="button" onclick={() => { if (discard()) dialog.close(); }}>{t('common.cancel')}</button>
        <button class="primary" disabled={busy || uploading > 0}>{record ? t('food.saveChanges') : t('food.addFood')}</button>
      </div>
    </div>
  </form>
  {#if record}<CommentThread recordId={record.id} onchange={oncomments} />{/if}
</dialog>
<BarcodeScanner bind:this={scanner} onresult={onBarcode} />

<style>
  input.locked { background: var(--surface-2); color: var(--text-secondary); }
  dialog > :global(.thread) { margin-top: 14px; }
  .recent { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
  .chip { border: 1px solid var(--border); border-radius: 999px; padding: 3px 10px; font-size: 0.85rem; background: var(--surface-2); max-width: 220px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .chip[aria-pressed='true'] { font-weight: 700; border-color: var(--accent-text); }
  .scan-row { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
  .product { border: 1px solid var(--border); border-radius: 10px; padding: 10px 12px; display: grid; gap: 6px; background: var(--surface-2); }
  .product p { margin: 0; }
  .row { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
  dialog {
    border: 1px solid var(--border); border-radius: var(--radius); padding: 20px; width: min(680px, calc(100vw - 24px));
    background: var(--surface-1); color: var(--text-primary); max-height: calc(100vh - 32px);
  }
  dialog::backdrop { background: rgba(0, 0, 0, 0.45); }
  h2 { margin: 0; }
  h3 { font-size: 0.85rem; margin: 4px 0 8px; color: var(--text-secondary); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  fieldset { border: 0; padding: 0; margin: 12px 0 0; display: grid; gap: 12px; min-width: 0; }
  .grid { display: grid; gap: 12px; grid-template-columns: repeat(auto-fill, minmax(min(100%, 140px), 1fr)); margin: 0; }
  dl div { display: grid; gap: 2px; }
  dt { font-size: 0.8rem; color: var(--text-secondary); }
  dd { margin: 0; font-variant-numeric: tabular-nums; }
  .wide { grid-column: 1 / -1; }
  .base { margin: -4px 0 0; }
  textarea { font: inherit; resize: vertical; }
  .icon { border: 0; background: none; font-size: 1rem; }
  .link { justify-self: start; border: 0; background: none; color: var(--accent-text); padding: 0; }
  .actions { margin-top: 16px; }
  .link[aria-pressed='true'] { font-weight: 600; text-decoration: underline; }
  .link:disabled { color: var(--text-secondary); }
  .time { display: grid; gap: 4px; }
  .time .row { gap: 12px; }
  .note { display: grid; gap: 4px; }
  .note label { font-size: 0.85rem; color: var(--text-secondary); }
  .md { border: 1px solid var(--border); border-radius: 8px; padding: 8px 12px; min-height: 60px; }
  .md :global(p), .md :global(ul), .md :global(ol) { margin: 0 0 6px; }
  .photos { display: flex; flex-wrap: wrap; gap: 8px; }
  .thumb { position: relative; width: 72px; height: 72px; }
  .thumb .open { border: 0; padding: 0; background: none; cursor: zoom-in; border-radius: 8px; }
  .thumb .remove {
    position: absolute; top: -6px; right: -6px; width: 22px; height: 22px; padding: 0; border-radius: 999px;
    font-size: 0.7rem; line-height: 1; background: var(--surface-1); border: 1px solid var(--border);
  }
  .pending { display: grid; place-items: center; border: 1px dashed var(--border); border-radius: 8px; text-align: center; }
  .add-photo {
    width: 72px; height: 72px; border: 1px dashed var(--border); border-radius: 8px; display: grid; place-items: center;
    align-content: center; gap: 0; cursor: pointer; color: var(--text-secondary);
  }
  .add-photo:focus-within { outline: 2px solid var(--focus); outline-offset: 2px; }
  .add-photo input { position: absolute; width: 1px; height: 1px; opacity: 0; }
  .viewer { border: 0; padding: 0; background: none; cursor: zoom-out; justify-self: start; max-width: 100%; }
  .viewer :global(img) { max-height: 60vh; }
</style>
