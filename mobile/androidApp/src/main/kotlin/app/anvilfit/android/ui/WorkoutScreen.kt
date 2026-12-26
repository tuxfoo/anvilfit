// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.net.MapSettingsRow
import app.anvilfit.core.hr.SeriesPoint
import app.anvilfit.core.hr.WorkoutDetail
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.routes.MapTiles
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.SyncRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val M_PER_MI = 1609.344
private val PACE_TYPES = setOf("RUNNING", "WALKING", "HIKING")

/** "5:12": minutes and seconds (a pace per km or mile, or a split's time). */
private fun clockOf(seconds: Double): String {
    if (!seconds.isFinite() || seconds <= 0) return "—"
    val total = seconds.roundToInt()
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}

/**
 * One workout, as on the website's workout dialog: the summary from the phone's own copy (so it opens
 * offline), the route on the instance's map tiles, and, from the server, heart-rate zones, charts over
 * the workout and splits. Its type and title can be changed, whichever app made it.
 */
@Composable
fun WorkoutScreen(vm: AppViewModel, id: String, recordId: String, onBack: () -> Unit) {
    val zone = vm.zoneOf(id)
    val units = vm.unitsOf(id)
    val changes by vm.localChanges.collectAsState()
    val accounts by vm.accounts.collectAsState()
    val lastSync = accounts.firstOrNull { it.id == id }?.lastSyncAt
    // null while looking; then the record, or null inside when it was deleted. Read again after each sync
    // too: that's when the server's version of a change made here, or one made elsewhere, arrives.
    val lookup by produceState<Result<SyncRecord?>?>(null, id, recordId, changes, lastSync) { value = Result.success(vm.workoutRecord(id, recordId)) }
    // Asked again after each sync: a workout still waiting to be sent has none until then.
    val detail by produceState<Result<WorkoutDetail>?>(null, id, recordId, lastSync) { value = vm.workoutDetail(id, recordId) }
    val map by produceState<MapSettingsRow?>(null, id) { value = vm.mapSettings(id) }
    WorkoutPage(lookup, detail, map, units, zone, onBack,
        menu = { r, s -> WorkoutMenu(vm, id, r, s, onBack) },
        comments = {
            val live = rememberLiveThread(vm, id, recordId, lastSync) { vm.recordThread(id, recordId) }
            LiveThreadCard(vm, id, live, R.string.wd_comments, R.string.wd_comments_empty)
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkoutPage(
    lookup: Result<SyncRecord?>?, detail: Result<WorkoutDetail>?, map: MapSettingsRow?,
    units: UnitSystem, zone: java.time.ZoneId, onBack: () -> Unit,
    menu: @Composable (SyncRecord, Payloads.Session) -> Unit = { _, _ -> },
    comments: @Composable () -> Unit = {},
) {
    val res = LocalResources.current
    val r = lookup?.getOrNull()
    val s = remember(r) { r?.let { runCatching { Payloads.decode(Payloads.Session.serializer(), it) }.getOrNull() } }
    val typeName = s?.let { res.exerciseName(it.type.name) } ?: stringResource(R.string.wd_title)

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(typeName) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { if (r != null && s != null) menu(r, s) },
        )
    }) { pad ->
        val d = detail?.getOrNull()
        val charts = remember(d, s, units, res) { if (d != null && s != null) chartsOf(d, s.type.name, units, res) else emptyList() }
        val zones = (d?.zones?.sumOf { it.seconds } ?: 0) > 0
        // Two columns when something was recorded for the second one.
        val wide = twoPanes() && (zones || charts.isNotEmpty())
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = cardsWidth(wide)).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (r == null || s == null) {
                    // Missing once looked up: deleted (here or on another device), or not a workout.
                    if (lookup != null) Text(stringResource(R.string.wd_gone), style = MaterialTheme.typography.bodyLarge)
                    return@Column
                }
                CardColumns(wide, first = {
                    Summary(r, s, d, units, zone)
                    if (s.route.size > 1) RouteCard(s.route, map, typeName)
                }) {
                    when {
                        detail == null -> {}
                        d == null -> {
                            val e = detail?.exceptionOrNull()
                            val why = when {
                                e is app.anvilfit.android.net.ApiException && e.status == 404 -> stringResource(R.string.wd_not_sent)
                                e is app.anvilfit.android.net.ApiException -> stringResource(R.string.wd_detail_failed, e.message ?: "")
                                else -> stringResource(R.string.wd_needs_connection)
                            }
                            Text(why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        else -> {
                            if (zones) ZonesCard(d)
                            if (charts.isNotEmpty()) ChartsCard(charts, d.durationS)
                            else Text(stringResource(R.string.wd_nothing_recorded), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            SplitsCard(d, units, s.type.name)
                        }
                    }
                    // Once the server has the workout: before that there's nothing to comment on.
                    if (d != null) comments()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Summary(r: SyncRecord, s: Payloads.Session, d: WorkoutDetail?, units: UnitSystem, zone: java.time.ZoneId) {
    val res = LocalResources.current
    val end = r.endTime ?: r.startTime
    val minutes = (end - r.startTime).inWholeSeconds / 60.0
    // Health Connect workouts carry no distance or climb of their own: the server works them out.
    // Offline, the route's length (the server's own fallback) keeps distance and pace showing.
    val distanceM = s.distanceM ?: d?.distanceM ?: app.anvilfit.core.hr.WorkoutAnalysis.routeLength(Payloads.session(r).route)
    val climbM = s.elevationGainM ?: d?.climbM
    val imperial = units == UnitSystem.IMPERIAL
    val pace = if (distanceM != null && distanceM > 0 && minutes > 0 && s.type.name in PACE_TYPES)
        res.getString(if (imperial) R.string.wd_pace_mi else R.string.wd_pace_km, clockOf(minutes * 60 / (distanceM / if (imperial) M_PER_MI else 1000.0))) else null
    val speed = if (distanceM != null && distanceM > 0 && minutes > 0 && s.type.name == "BIKING")
        res.getString(if (imperial) R.string.wd_speed_mph else R.string.wd_speed_kmh, res.dec(distanceM / (if (imperial) M_PER_MI else 1000.0) / (minutes / 60))) else null

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            app.anvilfit.core.activity.WorkoutTitle.shown(s.title, res.exerciseName(s.type.name))?.let {
                Text(it, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            }
            Text("${res.clock(zone, r.startTime, withDay = true)}–${res.clock(zone, end)} · ${res.originLabel(r.provenance.origin)}" + if (r.userEdited) " · " + stringResource(R.string.wd_edited) else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat(stringResource(R.string.wd_duration), res.hm(minutes.roundToInt().toLong()))
                distanceM?.takeIf { it > 0 }?.let { Stat(stringResource(R.string.wd_distance), res.distance(it, units, 2)) }
                pace?.let { Stat(stringResource(R.string.wd_pace), it) }
                speed?.let { Stat(stringResource(R.string.wd_speed), it) }
                climbM?.let { Stat(stringResource(R.string.wd_climb), if (imperial) "${res.num((it * 3.28084).roundToInt().toLong())} ft" else "${res.num(it.roundToInt().toLong())} m") }
                s.activeKcal?.let { Stat(stringResource(R.string.wd_active), res.getString(R.string.unit_kcal, res.num(it.roundToInt().toLong()))) }
                if (d?.avgHr != null) Stat(stringResource(R.string.wd_heart_rate), res.getString(R.string.wd_avg_max, d.avgHr.toString(), (d.maxHr ?: d.avgHr).toString()) + " bpm")
                d?.steps?.takeIf { it > 0 }?.let { Stat(stringResource(R.string.wd_steps), res.num(it)) }
                if (d?.avgPowerW != null) Stat(stringResource(R.string.wd_power), res.getString(R.string.wd_avg_max, d.avgPowerW.toString(), (d.maxPowerW ?: d.avgPowerW).toString()) + " W")
                if (d?.avgCadence != null) Stat(stringResource(R.string.wd_cadence), "${d.avgCadence} ${if (d.cadenceUnit == "rpm") "rpm" else "spm"}")
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

/** Map tiles, kept while the app runs so going back and forth doesn't fetch them again. */
private object TileCache {
    private val cache = LruCache<String, ImageBitmap>(96)
    fun cached(url: String): ImageBitmap? = cache.get(url)
    /** The tile, or null if it couldn't be fetched (offline, or the tile server refused). */
    suspend fun load(url: String, agent: String): ImageBitmap? = cache.get(url) ?: withContext(Dispatchers.IO) {
        runCatching {
            val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            // Tile servers ask apps to say who they are (no personal details); the HTTP cache is used where installed.
            c.setRequestProperty("User-Agent", agent)
            c.connectTimeout = 10_000; c.readTimeout = 15_000; c.useCaches = true
            try {
                if (c.responseCode != 200) null
                else c.inputStream.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
            } finally { c.disconnect() }
        }.getOrNull()?.also { cache.put(url, it) }
    }
}

@Composable
private fun RouteCard(route: List<Payloads.Point>, map: MapSettingsRow?, typeName: String) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val line = MaterialTheme.colorScheme.primary
    val halo = MaterialTheme.colorScheme.surface
    val start = Color(0xFF2E7D32)
    val finish = MaterialTheme.colorScheme.error
    val agent = remember {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"
        "AnvilFit-Android/$v"
    }
    val tiles = map?.takeIf { it.enabled && it.tileUrl.isNotBlank() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wd_route), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            BoxWithConstraints(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                val density = LocalDensity.current
                val w = with(density) { maxWidth.toPx() }.toDouble()
                val h = with(density) { maxHeight.toPx() }.toDouble()
                val pts = remember(route) { route.map { it.lat to it.lon } }
                // Tiles are drawn at their natural 256 px, scaled by the screen density so they stay legible.
                val scale = density.density.toDouble()
                val z = remember(pts, w, h, tiles) { MapTiles.fitZoom(pts, w / scale, h / scale, tiles?.maxZoom ?: 18) }
                val xy = remember(pts, z) { pts.map { MapTiles.project(it.first, it.second, z) } }
                val cx = (xy.minOf { it.first } + xy.maxOf { it.first }) / 2
                val cy = (xy.minOf { it.second } + xy.maxOf { it.second }) / 2
                val ox = cx - w / scale / 2
                val oy = cy - h / scale / 2
                val cover = remember(tiles, z, ox, oy, w, h) { tiles?.let { MapTiles.cover(it.tileUrl, z, ox, oy, w / scale, h / scale) }.orEmpty() }
                val images = remember(cover) { mutableStateMapOf<String, ImageBitmap>().apply { cover.forEach { t -> TileCache.cached(t.url)?.let { put(t.url, it) } } } }
                for (t in cover) if (t.url !in images) androidx.compose.runtime.LaunchedEffect(t.url) { TileCache.load(t.url, agent)?.let { images[t.url] = it } }
                val described = stringResource(R.string.wd_route_desc, typeName)
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = described }) {
                    val px = { x: Double -> ((x - ox) * scale).toFloat() }
                    val py = { y: Double -> ((y - oy) * scale).toFloat() }
                    val tilePx = (MapTiles.TILE * scale).roundToInt()
                    for (t in cover) images[t.url]?.let { img ->
                        drawImage(img, dstOffset = IntOffset((t.left * scale).roundToInt(), (t.top * scale).roundToInt()), dstSize = IntSize(tilePx, tilePx))
                    }
                    val path = Path()
                    xy.forEachIndexed { i, p -> if (i == 0) path.moveTo(px(p.first), py(p.second)) else path.lineTo(px(p.first), py(p.second)) }
                    drawPath(path, halo, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(path, line, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    // Start: a filled dot; finish: a ring round it, so on a loop that ends where it began both show.
                    val a = Offset(px(xy.first().first), py(xy.first().second))
                    val b = Offset(px(xy.last().first), py(xy.last().second))
                    drawCircle(halo, 7.dp.toPx(), a); drawCircle(start, 5.dp.toPx(), a)
                    drawCircle(halo, 10.dp.toPx(), b, style = Stroke(5.dp.toPx()))
                    drawCircle(finish, 10.dp.toPx(), b, style = Stroke(2.5.dp.toPx()))
                }
                tiles?.let {
                    Text(it.attribution, Modifier.align(Alignment.BottomEnd).background(halo.copy(alpha = 0.8f)).padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Legend(start, stringResource(R.string.wd_start), ring = false); Legend(finish, stringResource(R.string.wd_finish), ring = true)
            }
            if (tiles == null) Text(stringResource(R.string.wd_no_map), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Legend(color: Color, label: String, ring: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.width(12.dp).height(12.dp)) { if (ring) drawCircle(color, size.minDimension / 2 - 1.5.dp.toPx(), style = Stroke(2.5.dp.toPx())) else drawCircle(color) }
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

/** The website's zone colours (light and dark). */
private val ZONES_LIGHT = listOf(0xFF84B9F3, 0xFF519CED, 0xFF257DE0, 0xFF1B64BE, 0xFF0F4A96).map { Color(it) }
private val ZONES_DARK = listOf(0xFF1757AC, 0xFF2370CD, 0xFF338CED, 0xFF6AABF1, 0xFF9DC8F7).map { Color(it) }

@Composable
private fun ZonesCard(d: WorkoutDetail) {
    val res = LocalResources.current
    val total = d.zones.sumOf { it.seconds }.coerceAtLeast(1)
    val palette = if (isSystemInDarkTheme()) ZONES_DARK else ZONES_LIGHT
    val track = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val below = MaterialTheme.colorScheme.outline
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wd_zones), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            for (z in d.zones.sortedByDescending { it.zone }) {
                val pct = z.seconds * 100.0 / total
                val name = if (z.zone == 0) stringResource(R.string.wd_zone_below) else stringResource(R.string.wd_zone, z.zone)
                val range = when (z.zone) { 0 -> "< ${z.maxBpm + 1}"; 5 -> "${z.minBpm}+"; else -> "${z.minBpm}–${z.maxBpm}" }
                val text = "${if (z.seconds == 0) "0:00" else clockOf(z.seconds.toDouble())} · ${pct.roundToInt()}%"
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "$name, $range bpm: $text" },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.width(96.dp)) {
                        Text(name, style = MaterialTheme.typography.bodyMedium)
                        Text("$range bpm", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Canvas(Modifier.weight(1f).height(12.dp)) {
                        drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                        val fill = (size.width * pct / 100).toFloat()
                        if (fill > 0) drawRoundRect(if (z.zone == 0) below else palette[z.zone - 1], size = size.copy(width = fill.coerceAtLeast(2f)),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                    }
                    Text(text, Modifier.width(88.dp), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                }
            }
            Text(stringResource(R.string.wd_zones_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * One chart over the workout: points are (seconds from start, value); [fmt] reads a value out.
 * [inverted]: a bigger value reads as a smaller number (speed shown as pace), so ranges go high to low.
 */
private class Chart(val label: String, val unit: String, val points: List<SeriesPoint>, val inverted: Boolean = false, val fmt: (Double) -> String)

private fun chartsOf(d: WorkoutDetail, type: String, units: UnitSystem, res: Resources): List<Chart> {
    val imperial = units == UnitSystem.IMPERIAL
    val out = ArrayList<Chart>()
    if (d.heartRate.size > 1) out += Chart(res.getString(R.string.wd_heart_rate), "bpm", d.heartRate) { "${it.roundToInt()}" }
    // Pace is drawn as speed (up = faster) and read out as pace for runs, walks and hikes.
    val sp = d.speed.filter { it.v > 0.3 }
    if (sp.size > 1) out += if (type in PACE_TYPES) {
        val unitM = if (imperial) M_PER_MI else 1000.0
        Chart(res.getString(R.string.wd_pace), if (imperial) "min/mi" else "min/km", sp, inverted = true) { clockOf(unitM / it) }
    } else Chart(res.getString(R.string.wd_speed), if (imperial) "mph" else "km/h", sp) { res.dec(it * if (imperial) 2.236936 else 3.6) }
    if (d.elevation.size > 1) out += Chart(res.getString(R.string.wd_elevation), if (imperial) "ft" else "m", d.elevation) { "${(it * if (imperial) 3.28084 else 1.0).roundToInt()}" }
    if (d.power.size > 1) out += Chart(res.getString(R.string.wd_power), "W", d.power) { "${it.roundToInt()}" }
    if (d.cadence.size > 1) out += Chart(res.getString(R.string.wd_cadence), if (d.cadenceUnit == "rpm") "rpm" else "spm", d.cadence) { "${it.roundToInt()}" }
    return out
}

@Composable
private fun ChartsCard(charts: List<Chart>, durationS: Int) {
    // One moment picked across every chart, as on the website.
    var at by remember { mutableStateOf<Int?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wd_over), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(at?.let { stringResource(R.string.wd_at, clockOf(it.toDouble())) } ?: stringResource(R.string.wd_tap_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (c in charts) {
                HorizontalDivider()
                ChartRow(c, durationS, at) { s -> at = if (at != null && kotlin.math.abs(at!! - s) < durationS / 100 + 1) null else s }
            }
        }
    }
}

@Composable
private fun ChartRow(c: Chart, durationS: Int, at: Int?, onPick: (Int) -> Unit) {
    val line = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surface
    val values = c.points.map { it.v }
    val lo = values.min(); val hi = values.max()
    val avg = c.points.zipWithNext { a, b -> (a.v + b.v) / 2 * (b.s - a.s) }.sum() / (c.points.last().s - c.points.first().s).coerceAtLeast(1)
    // The value nearest the picked moment, if the series has one within a minute.
    val near = at?.let { s -> c.points.minByOrNull { kotlin.math.abs(it.s - s) }?.takeIf { kotlin.math.abs(it.s - s) <= 60 } }
    val (from, to) = if (c.inverted) c.fmt(hi) to c.fmt(lo) else c.fmt(lo) to c.fmt(hi)
    val described = stringResource(R.string.wd_chart_desc, c.label, from, to, c.fmt(avg), c.unit) +
        (near?.let { " " + stringResource(R.string.wd_chart_at_value, clockOf(it.s.toDouble()), c.fmt(it.v), c.unit) } ?: "")
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = described }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(c.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text((near?.let { c.fmt(it.v) } ?: c.fmt(avg)) + " " + c.unit, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            if (near == null) Text(" " + stringResource(R.string.wd_avg), style = MaterialTheme.typography.labelSmall, color = dim)
        }
        Canvas(Modifier.fillMaxWidth().height(72.dp).pointerInput(durationS) {
            detectTapGestures { o -> onPick((o.x / size.width * durationS).roundToInt().coerceIn(0, durationS)) }
        }) {
            val pad = 4.dp.toPx()
            val span = (hi - lo).takeIf { it > 0 } ?: 1.0
            fun x(s: Int) = pad + s.toFloat() / durationS.coerceAtLeast(1) * (size.width - 2 * pad)
            fun y(v: Double) = (size.height - pad - (v - lo) / span * (size.height - 2 * pad)).toFloat()
            val path = Path()
            c.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.s), y(p.v)) else path.lineTo(x(p.s), y(p.v)) }
            drawPath(path, line, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
            at?.let { s -> drawLine(dim, Offset(x(s), 0f), Offset(x(s), size.height), 1.dp.toPx()) }
            near?.let { p ->
                drawCircle(surface, 6.dp.toPx(), Offset(x(p.s), y(p.v)))
                drawCircle(line, 4.dp.toPx(), Offset(x(p.s), y(p.v)))
            }
        }
        Row {
            Text("$from–$to ${c.unit}", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = dim)
            Text(clockOf(durationS.toDouble()), style = MaterialTheme.typography.labelSmall, color = dim)
        }
    }
}

@Composable
private fun SplitsCard(d: WorkoutDetail, units: UnitSystem, type: String) {
    val res = LocalResources.current
    val imperial = units == UnitSystem.IMPERIAL
    val splits = if (imperial) d.splitsMi else d.splitsKm
    if (splits.size < 2) return
    val unitM = if (imperial) M_PER_MI else 1000.0
    val full = splits.filter { it.distanceM >= unitM * 0.99 }
    val fastest = full.minOfOrNull { it.seconds }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.wd_splits), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            @Composable
            fun cells(a: String, b: String, c: String, e: String, f: String, bold: Boolean, header: Boolean, modifier: Modifier = Modifier) {
                val style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium
                val weight = if (bold) FontWeight.Bold else null
                val color = if (header) dim else MaterialTheme.colorScheme.onSurface
                Row(modifier.fillMaxWidth()) {
                    Text(a, Modifier.weight(0.8f), style = style, fontWeight = weight, color = color)
                    for (v in listOf(b, c, e, f)) Text(v, Modifier.weight(1f), style = style, fontWeight = weight, color = color, textAlign = TextAlign.End)
                }
            }
            // Rides read as speed; everything else as pace (per km or mile).
            val ride = type == "BIKING"
            cells(stringResource(if (imperial) R.string.wd_mile else R.string.wd_km), stringResource(R.string.wd_time),
                stringResource(if (ride) R.string.wd_speed else R.string.wd_pace), stringResource(R.string.wd_climb), stringResource(R.string.wd_avg_hr), bold = false, header = true)
            HorizontalDivider()
            for (sp in splits) {
                val isFull = sp.distanceM >= unitM * 0.99
                val label = if (isFull) "${sp.index}" else res.dec(sp.distanceM / unitM, 2)
                val per = sp.seconds / (sp.distanceM / unitM)
                val paceText = if (ride) res.dec(3600 / per) else clockOf(per)
                val climb = sp.climbM?.let { if (imperial) "${(it * 3.28084).roundToInt()} ft" else "${it.roundToInt()} m" } ?: "—"
                val best = isFull && sp.seconds == fastest
                cells(label, clockOf(sp.seconds.toDouble()), paceText, climb, sp.avgHr?.toString() ?: "—", bold = best, header = false)
            }
            if (fastest != null) Text(stringResource(if (imperial) R.string.wd_fastest_mi else R.string.wd_fastest_km), style = MaterialTheme.typography.bodySmall, color = dim)
        }
    }
}
