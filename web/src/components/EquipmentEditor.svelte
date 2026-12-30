<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!-- What a member can train with (kept in their settings): tick the kinds, then give weighted
     things their weights, as separate weights or a range. Weights in the member's units. -->
<script lang="ts">
  import { keepDraft } from '../lib/recovery.svelte';
  import { intlLocale, t } from '../lib/i18n.svelte';
  import { inputNumber, normalizeNumber, fromKg, toKg, weightUnit } from '../lib/format';
  import { saveSettings, session } from '../lib/session.svelte';
  import type { OwnedEquipment } from '../lib/types';
  import { EQUIPMENT, WEIGHTED, equipmentLabel } from '../lib/exercises';

  let { onsaved }: { onsaved?: () => void } = $props();

  type Mode = 'none' | 'list' | 'range';
  interface Row { kind: string; name: string; mode: Mode; list: string; min: number | null; max: number | null; step: number | null }

  const units = $derived(session.settings?.units ?? 'METRIC');
  const unit = $derived(weightUnit(units));
  const show = (kg: number) => Math.round(fromKg(kg, units) * 100) / 100;
  const store = (v: number) => Math.round(toKg(v, units) * 1000) / 1000;

  function toRow(e: OwnedEquipment): Row {
    const list = e.weightsKg ?? [];
    const range = e.minKg != null || e.maxKg != null;
    return {
      kind: e.kind, name: e.name ?? '', mode: list.length ? 'list' : range ? 'range' : 'none',
      list: list.map((w) => inputNumber(show(w), 2)).join(', '),
      min: e.minKg != null ? show(e.minKg) : null, max: e.maxKg != null ? show(e.maxKg) : null, step: e.stepKg != null ? show(e.stepKg) : null,
    };
  }
  let rows = $state<Row[]>((session.settings?.equipment ?? []).map(toRow));
  let error = $state('');
  let notice = $state('');
  let busy = $state(false);
  let dirty = $state(false);

  const has = (kind: string) => rows.some((r) => r.kind === kind);
  function toggle(kind: string) {
    if (has(kind)) {
      if (rows.some((r) => r.kind === kind && (r.name || r.list || r.min != null)) && !confirm(t('equipment.confirmRemove', { name: equipmentLabel(kind) }))) return;
      rows = rows.filter((r) => r.kind !== kind);
    } else {
      rows.push({ kind, name: '', mode: 'none', list: '', min: null, max: null, step: null });
    }
    dirty = true; notice = '';
  }
  function another(kind: string) {
    const at = rows.map((r) => r.kind).lastIndexOf(kind);
    rows.splice(at + 1, 0, { kind, name: '', mode: 'list', list: '', min: null, max: null, step: null });
    dirty = true;
  }

  /** "5, 10 12.5" → numbers; null if something isn't one. */
  function parseList(s: string): number[] | null {
    // A comma before a space separates weights even in decimal-comma languages.
    const parts = normalizeNumber(s.replace(/,(?=\s)/g, ' ')).split(/[;,،\s]+/).filter(Boolean);
    const out = parts.map(Number);
    return out.every((n) => Number.isFinite(n) && n > 0) ? out : null;
  }
  function rowError(r: Row): string {
    if (r.mode === 'list') {
      const l = parseList(r.list);
      if (!l || !l.length) return t('equipment.badList');
    }
    if (r.mode === 'range') {
      if (r.min == null || r.max == null || !(r.min > 0) || !(r.max > r.min)) return t('equipment.badRange');
      if (r.step != null && !(r.step > 0 && r.step <= r.max - r.min)) return t('equipment.badStep');
    }
    return '';
  }
  const problems = $derived(rows.map(rowError));

  function toEquipment(r: Row): OwnedEquipment {
    const e: OwnedEquipment = { kind: r.kind, name: r.name.trim() || null };
    if (WEIGHTED.has(r.kind) && r.mode === 'list') e.weightsKg = (parseList(r.list) ?? []).map(store);
    if (WEIGHTED.has(r.kind) && r.mode === 'range') {
      e.minKg = store(r.min!); e.maxKg = store(r.max!); e.stepKg = r.step ? store(r.step) : null;
    }
    return e;
  }

  async function save(ev: SubmitEvent) {
    ev.preventDefault();
    if (!session.settings || problems.some(Boolean)) return;
    if (busy) return;
    busy = true; error = ''; notice = '';
    try {
      // Kinds in the list's order, several of a kind together.
      const ordered = [...rows].sort((a, b) => EQUIPMENT.indexOf(a.kind as never) - EQUIPMENT.indexOf(b.kind as never));
      await saveSettings({ set: { equipment: ordered.map(toEquipment) } });
      rows = (session.settings.equipment ?? []).map(toRow);
      dirty = false;
      notice = t('equipment.saved');
      onsaved?.();
    } catch (e) {
      error = e instanceof Error ? e.message : t('common.somethingWrong');
    } finally { busy = false; }
  }

  /** 5, 12.5: no trailing zeros. */
  const num = (v: number) => v.toLocaleString(intlLocale(), { maximumFractionDigits: 2 });
  const summary = (r: Row) => {
    if (r.mode === 'list') { const l = parseList(r.list); return l?.length ? t('units.value', { value: l.map((w) => num(w)).join(', '), unit }) : ''; }
    if (r.mode === 'range' && r.min != null && r.max != null) {
      const range = t('equipment.rangeSummary', { min: num(r.min), max: num(r.max), unit });
      return r.step ? `${range} · ${t('equipment.stepSummary', { step: num(r.step), unit })}` : range;
    }
    return '';
  };

  keepDraft('EquipmentEditor', () => dirty ? { rows, dirty } : undefined, (draft) => {
    ({ rows, dirty } = draft);
  });
</script>

<form class="card equipment" onsubmit={save}>
  <h2>{t('equipment.title')}</h2>
  <p class="small muted">{t('equipment.intro')}</p>
  {#if error}<p class="error" role="alert">{error}</p>{/if}

  <fieldset class="chips">
    <legend class="sr-only">{t('equipment.title')}</legend>
    {#each EQUIPMENT as k}
      <label class="chip" class:on={has(k)}><input type="checkbox" checked={has(k)} onchange={() => toggle(k)} />{equipmentLabel(k)}</label>
    {/each}
  </fieldset>

  {#if rows.some((r) => WEIGHTED.has(r.kind))}
    <h3>{t('equipment.weightsTitle')}</h3>
    <div class="rows">
      {#each rows as r, i}
        {#if WEIGHTED.has(r.kind)}
          <fieldset class="row-item">
            <legend>{equipmentLabel(r.kind)}{r.name ? ` · ${r.name}` : ''}</legend>
            <div class="fields">
              <label class="small">{t('equipment.name')}<input bind:value={r.name} maxlength="60" placeholder={r.kind === 'other' ? t('equipment.otherHint') : t('equipment.nameHint')} oninput={() => (dirty = true)} /></label>
              <label class="small mode">{t('equipment.weights')}
                <select bind:value={r.mode} onchange={() => (dirty = true)}>
                  <option value="none">{t('equipment.modeNone')}</option>
                  <option value="list">{t('equipment.modeList')}</option>
                  <option value="range">{t('equipment.modeRange')}</option>
                </select>
              </label>
              {#if r.mode === 'list'}
                <label class="small grow">{t('equipment.listLabel', { unit })}<input bind:value={r.list} inputmode="decimal" placeholder={t('equipment.listHint')} required aria-invalid={!!problems[i] && problems[i] !== t('equipment.badStep')} aria-describedby={problems[i] ? `equipment-error-${i}` : undefined} oninput={() => (dirty = true)} /></label>
              {:else if r.mode === 'range'}
                <label class="small">{t('equipment.min', { unit })}<input type="number" min="0" step="any" bind:value={r.min} required aria-invalid={!!problems[i] && problems[i] !== t('equipment.badStep')} aria-describedby={problems[i] ? `equipment-error-${i}` : undefined} oninput={() => (dirty = true)} /></label>
                <label class="small">{t('equipment.max', { unit })}<input type="number" min="0" step="any" bind:value={r.max} required aria-invalid={!!problems[i] && problems[i] !== t('equipment.badStep')} aria-describedby={problems[i] ? `equipment-error-${i}` : undefined} oninput={() => (dirty = true)} /></label>
                <label class="small">{t('equipment.step', { unit })}<input type="number" min="0" step="any" bind:value={r.step} aria-invalid={problems[i] === t('equipment.badStep')} aria-describedby={problems[i] ? `equipment-error-${i}` : undefined} placeholder={t('equipment.anyWeight')} oninput={() => (dirty = true)} /></label>
              {/if}
            </div>
            <div class="spread foot">
              <span class="small" id={`equipment-error-${i}`} aria-live="polite" class:error={!!problems[i]} class:muted={!problems[i]}>{problems[i] || summary(r)}</span>
              <span class="row">
                <button type="button" class="small-btn" onclick={() => another(r.kind)}>{t('equipment.another')}</button>
                {#if rows.filter((x) => x.kind === r.kind).length > 1}
                  <button type="button" class="small-btn danger" onclick={() => { rows.splice(i, 1); dirty = true; }}>{t('equipment.remove')}</button>
                {/if}
              </span>
            </div>
          </fieldset>
        {/if}
      {/each}
    </div>
  {/if}

  <div class="row end">
    <span class="ok small" role="status" class:sr-only={!notice}>{notice}</span>
    <button class="primary" disabled={busy || !dirty || problems.some(Boolean)}>{t('common.save')}</button>
  </div>
</form>

<style>
  .equipment { display: grid; gap: 10px; }
  .equipment h2 { margin: 0; }
  .equipment h3 { font-size: 1rem; margin: 6px 0 0; }
  .chips { border: 0; padding: 0; margin: 0; display: flex; flex-wrap: wrap; gap: 6px; }
  .chip { display: inline-flex; align-items: center; padding: 3px 10px; border-radius: 999px; border: 1px solid var(--border); cursor: pointer; font-size: 0.85rem; user-select: none; }
  .chip input { position: absolute; opacity: 0; pointer-events: none; }
  .chip.on { font-weight: 700; background: var(--accent); border-color: var(--accent-text); color: var(--accent-ink); }
  .chip:focus-within { outline: 2px solid var(--focus); outline-offset: 2px; }
  .rows { display: grid; gap: 8px; }
  .row-item { border: 1px solid var(--border); border-radius: 10px; padding: 8px 12px 10px; margin: 0; }
  .row-item legend { font-weight: 600; padding: 0 4px; }
  .fields { display: flex; flex-wrap: wrap; gap: 8px; align-items: end; }
  .fields label { display: grid; gap: 2px; flex: 0 1 130px; min-width: 0; }
  .fields label.grow { flex: 1 1 200px; }
  .fields label.mode { flex-basis: 170px; }
  .fields input, .fields select { width: 100%; min-width: 0; }
  .foot { margin-top: 6px; align-items: center; gap: 8px; flex-wrap: wrap; }
  .small-btn { padding: 3px 10px; font-size: 0.85rem; }
  .end { justify-content: flex-end; align-items: center; gap: 10px; }
  [aria-invalid='true'] { border-color: var(--danger); }
</style>
