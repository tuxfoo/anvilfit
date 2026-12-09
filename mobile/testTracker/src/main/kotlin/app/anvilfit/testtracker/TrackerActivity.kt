// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.testtracker

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Length
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

/**
 * Writes `files/workouts.json` into Health Connect. The file is a JSON array of workouts:
 * `{"id": "...", "start": ms, "end": ms, "type": <HC exercise type>, "title": "...",
 *   "route": [[ms, lat, lon, alt|null], ...], "climb": m|null, "distance": m|null, "hr": [[ms, bpm], ...]}`.
 * Each record gets a client id from the workout's id, so writing again updates instead of duplicating.
 */
class TrackerActivity : Activity() {
    private val tag = "TestTracker"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this).apply { setPadding(48, 48, 48, 48); textSize = 18f; text = "Writing…" }
        setContentView(text)
        val clear = intent.getBooleanExtra("clear", false)
        CoroutineScope(Dispatchers.Main).launch {
            val msg = runCatching { withContext(Dispatchers.IO) { if (clear) clearAll() else writeAll() } }.getOrElse { "Failed: $it" }
            Log.i(tag, msg)
            text.text = msg
        }
    }

    private val client by lazy { HealthConnectClient.getOrCreate(this) }

    private suspend fun clearAll(): String {
        val all = TimeRangeFilter.between(Instant.EPOCH, Instant.now().plusSeconds(86400))
        for (t in listOf(ExerciseSessionRecord::class, DistanceRecord::class, ElevationGainedRecord::class, HeartRateRecord::class))
            client.deleteRecords(t, all)
        return "Deleted everything this app wrote"
    }

    private suspend fun writeAll(): String {
        val file = File(filesDir, "workouts.json")
        if (!file.exists()) return "No ${file.path}: push one first (see README)"
        val list = JSONArray(file.readText())
        var sessions = 0; var routes = 0
        val batch = ArrayList<Record>()
        suspend fun flush() { if (batch.isNotEmpty()) { client.insertRecords(batch.toList()); batch.clear() } }
        for (i in 0 until list.length()) {
            val w = list.getJSONObject(i)
            val id = w.getString("id")
            val start = Instant.ofEpochMilli(w.getLong("start"))
            val end = Instant.ofEpochMilli(w.getLong("end"))
            val off = ZoneOffset.ofHours(13)
            val pts = w.optJSONArray("route")?.let { r ->
                (0 until r.length()).map { j ->
                    val p = r.getJSONArray(j)
                    ExerciseRoute.Location(
                        time = Instant.ofEpochMilli(p.getLong(0)), latitude = p.getDouble(1), longitude = p.getDouble(2),
                        altitude = if (p.isNull(3)) null else Length.meters(p.getDouble(3)),
                    )
                }.filter { it.time >= start && it.time < end }
            }.orEmpty()
            batch += ExerciseSessionRecord(
                startTime = start, startZoneOffset = off, endTime = end, endZoneOffset = off,
                exerciseType = w.optInt("type", ExerciseSessionRecord.EXERCISE_TYPE_RUNNING),
                title = w.optString("title").takeIf { it.isNotEmpty() },
                metadata = Metadata.manualEntry(clientRecordId = "s-$id"),
                exerciseRoute = pts.takeIf { it.isNotEmpty() }?.let { ExerciseRoute(it) },
            )
            sessions++; if (pts.isNotEmpty()) routes++
            if (!w.isNull("climb")) batch += ElevationGainedRecord(start, off, end, off, Length.meters(w.getDouble("climb")), Metadata.manualEntry(clientRecordId = "e-$id"))
            if (!w.isNull("distance")) batch += DistanceRecord(start, off, end, off, Length.meters(w.getDouble("distance")), Metadata.manualEntry(clientRecordId = "d-$id"))
            w.optJSONArray("hr")?.takeIf { it.length() > 0 }?.let { h ->
                val samples = (0 until h.length()).map { j -> h.getJSONArray(j).let { HeartRateRecord.Sample(Instant.ofEpochMilli(it.getLong(0)), it.getLong(1)) } }
                    .filter { it.time >= start && it.time < end }
                if (samples.isNotEmpty()) batch += HeartRateRecord(start, off, end, off, samples, Metadata.manualEntry(clientRecordId = "h-$id"))
            }
            if (batch.size >= 50) flush()
        }
        flush()
        return "Wrote $sessions workouts ($routes with routes)"
    }
}
