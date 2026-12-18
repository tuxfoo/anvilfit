<!-- SPDX-License-Identifier: AGPL-3.0-or-later -->
<!--
  A route on a map: tiles from the server's configured tile server, the route as an SVG line,
  start and finish markers, and shaded privacy zones (where a shared route's start and end are hidden).
  Drag to move, +/− to zoom. With maps turned off, just the route's shape.
-->
<script lang="ts">
  import Resource from './Resource.svelte';
  import { t } from '../lib/i18n.svelte';
  import { TILE, fitZoom, mapSettings, project, tileSrc, type MapSettings } from '../lib/map';

  type Zone = { lat: number; lon: number; radiusM: number };
  let { points, height = 320, label, zones = [] }: { points: { lat: number; lon: number; gap?: boolean }[]; height?: number; label: string; zones?: Zone[] } = $props();

  let width = $state(600);
  let cfg = $state<MapSettings | null>(null);

  // gap: a hidden part of a shared route came before this point, so no line leads to it.
  // Fewer points to draw than are stored; the shape is the same at screen resolution.
  const drawn = $derived(points.length > 2000 ? points.filter((_, i) => i % Math.ceil(points.length / 2000) === 0 || i === points.length - 1 || points[i].gap) : points);

  let zoom = $state(0);
  let center = $state<[number, number]>([0, 0]); // lat, lon
  let fitted = $state(false);
  $effect(() => {
    if (fitted || !points.length || !cfg || width < 50) return;
    // The zones in view too: their north, south, east and west edges.
    const edges = zones.flatMap((z) => { const dLat = z.radiusM / 111_320, dLon = dLat / Math.max(0.01, Math.cos((z.lat * Math.PI) / 180));
      return [{ lat: z.lat + dLat, lon: z.lon }, { lat: z.lat - dLat, lon: z.lon }, { lat: z.lat, lon: z.lon + dLon }, { lat: z.lat, lon: z.lon - dLon }]; });
    const all = [...points, ...edges];
    const lats = all.map((p) => p.lat);
    const lons = all.map((p) => p.lon);
    zoom = fitZoom(all, width, height, cfg.maxZoom);
    center = [(Math.min(...lats) + Math.max(...lats)) / 2, (Math.min(...lons) + Math.max(...lons)) / 2];
    fitted = true;
  });

  const c = $derived(project(center[0], center[1], zoom));
  const origin = $derived<[number, number]>([c[0] - width / 2, c[1] - height / 2]);
  const xy = (p: { lat: number; lon: number }) => { const w = project(p.lat, p.lon, zoom); return [w[0] - origin[0], w[1] - origin[1]]; };
  const path = $derived(drawn.map((p, i) => { const [x, y] = xy(p); return `${i && !p.gap ? 'L' : 'M'}${x.toFixed(1)},${y.toFixed(1)}`; }).join(''));

  const tiles = $derived.by(() => {
    if (!cfg?.enabled || !fitted) return [];
    const n = 2 ** zoom;
    const out: { key: string; src: string; left: number; top: number }[] = [];
    for (let ty = Math.floor(origin[1] / TILE); ty <= Math.floor((origin[1] + height) / TILE); ty++) {
      if (ty < 0 || ty >= n) continue;
      for (let tx = Math.floor(origin[0] / TILE); tx <= Math.floor((origin[0] + width) / TILE); tx++) {
        const wx = ((tx % n) + n) % n;
        out.push({ key: `${zoom}/${tx}/${ty}`, src: tileSrc(cfg.tileUrl, zoom, wx, ty), left: tx * TILE - origin[0], top: ty * TILE - origin[1] });
      }
    }
    return out;
  });

  function setZoom(z: number) { zoom = Math.max(1, Math.min(cfg?.maxZoom ?? 18, z)); }

  // Drag to move.
  let drag: { x: number; y: number; c: [number, number] } | null = null;
  function down(e: PointerEvent) { drag = { x: e.clientX, y: e.clientY, c: project(center[0], center[1], zoom) }; (e.currentTarget as Element).setPointerCapture(e.pointerId); }
  function move(e: PointerEvent) {
    if (!drag) return;
    const wx = drag.c[0] - (e.clientX - drag.x);
    const wy = drag.c[1] - (e.clientY - drag.y);
    moveTo(wx, wy);
  }
  function moveTo(wx: number, wy: number) {
    const size = TILE * 2 ** zoom;
    const lon = (wx / size) * 360 - 180;
    const lat = (Math.atan(Math.sinh(Math.PI * (1 - (2 * wy) / size))) * 180) / Math.PI;
    center = [lat, lon];
  }
  const up = () => (drag = null);
  /** A zone on screen: centre and radius in pixels (metres per pixel shrink with latitude). */
  const circles = $derived(zones.map((z) => {
    const [x, y] = xy(z);
    const mpp = (40_075_016.686 * Math.cos((z.lat * Math.PI) / 180)) / (TILE * 2 ** zoom);
    return { x, y, r: z.radiusM / mpp };
  }));
  const start = $derived(points.length ? xy(points[0]) : null);
  const finish = $derived(points.length ? xy(points[points.length - 1]) : null);
</script>

<Resource read={mapSettings} apply={(s) => { cfg = s; }} />

<div class="map" style:height={`${height}px`} bind:clientWidth={width}>
  <div class="pane" role="img" aria-label={label} onpointerdown={down} onpointermove={move} onpointerup={up} onpointercancel={up}>
    {#each tiles as t (t.key)}
      <img src={t.src} alt="" draggable="false" style:left={`${t.left}px`} style:top={`${t.top}px`} referrerpolicy="strict-origin-when-cross-origin" />
    {/each}
    <svg {width} {height}>
      {#each circles as c, i (i)}
        <circle cx={c.x} cy={c.y} r={c.r} fill="var(--text-secondary)" fill-opacity="0.18" stroke="var(--text-secondary)" stroke-width="1.5" stroke-dasharray="5 4" />
      {/each}
      <path d={path} fill="none" stroke="var(--surface-1)" stroke-width="6" stroke-linejoin="round" stroke-linecap="round" />
      <path d={path} fill="none" stroke="var(--series-1)" stroke-width="3" stroke-linejoin="round" stroke-linecap="round" />
      {#if start}<circle cx={start[0]} cy={start[1]} r="6" fill="var(--good-text)" stroke="var(--surface-1)" stroke-width="2" />{/if}
      {#if finish}<rect x={finish[0] - 6} y={finish[1] - 6} width="12" height="12" fill="var(--text-primary)" stroke="var(--surface-1)" stroke-width="2" />{/if}
    </svg>
  </div>
  <div class="zoom">
    <button type="button" aria-label={t('map.zoom')} onclick={() => setZoom(zoom + 1)}>+</button>
    <button type="button" aria-label={t('map.zoomOut')} onclick={() => setZoom(zoom - 1)}>−</button>
    <button type="button" aria-label={t('map.north')} onclick={() => moveTo(c[0], c[1] - height / 3)}>↑</button>
    <button type="button" aria-label={t('map.south')} onclick={() => moveTo(c[0], c[1] + height / 3)}>↓</button>
    <button type="button" aria-label={t('map.west')} onclick={() => moveTo(c[0] - width / 3, c[1])}>←</button>
    <button type="button" aria-label={t('map.east')} onclick={() => moveTo(c[0] + width / 3, c[1])}>→</button>
  </div>
  <div class="legend small"><span class="dot start"></span>{t('map.start')} <span class="dot end"></span>{t('map.finish')}{#if zones.length}<span class="dot zone"></span>{t('map.privacyZone')}{/if}</div>
  {#if cfg?.enabled}<div class="attr">{cfg.attribution}</div>
  {:else if cfg}<div class="attr">{t('map.mapTilesAreOff')}</div>{/if}
</div>

<style>
  .map { min-width: 0; position: relative; overflow: hidden; border-radius: var(--radius); border: 1px solid var(--border); background: var(--surface-2); }
  .pane { position: absolute; inset: 0; cursor: grab; touch-action: none; }
  .pane:active { cursor: grabbing; }
  img { position: absolute; width: 256px; height: 256px; user-select: none; pointer-events: none; }
  svg { position: absolute; inset: 0; pointer-events: none; }
  .zoom { position: absolute; top: 8px; right: 8px; display: grid; gap: 4px; max-height: calc(100% - 16px); overflow: auto; padding: 4px; }
  .zoom button { width: 32px; height: 32px; padding: 0; font-size: 1.1rem; background: var(--surface-1); }
  .legend { position: absolute; top: 8px; left: 8px; max-width: calc(100% - 64px); flex-wrap: wrap; background: var(--surface-1); border-radius: 6px; padding: 2px 8px; display: flex; gap: 6px; align-items: center; }
  .dot { width: 10px; height: 10px; border-radius: 999px; display: inline-block; }
  .dot.start { background: var(--good-text); }
  .dot.end { border-radius: 0; background: var(--text-primary); margin-left: 6px; }
  .dot.zone { background: color-mix(in srgb, var(--text-secondary) 30%, transparent); border: 1.5px dashed var(--text-secondary); margin-left: 6px; }
  .attr { position: absolute; right: 0; bottom: 0; font-size: 0.7rem; background: var(--surface-1); color: var(--text-secondary); padding: 1px 6px; opacity: 0.9; }
</style>
