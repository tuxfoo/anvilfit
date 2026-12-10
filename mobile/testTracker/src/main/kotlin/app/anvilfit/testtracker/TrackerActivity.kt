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
                exerciseType = jetpackType(w.optInt("type", -1)),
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

/**
 * A Health Connect export stores the platform's exercise type numbers, which aren't Jetpack's (Running is
 * 33 there, 56 here): matched by name, unknown ones as "other workout".
 */
private val PLATFORM_TYPES: Map<Int, String> = mapOf(1 to "BADMINTON", 2 to "BASEBALL", 3 to "BASKETBALL", 4 to "BIKING", 5 to "BIKING_STATIONARY", 6 to "BOOT_CAMP", 7 to "BOXING", 8 to "CALISTHENICS", 9 to "CRICKET", 10 to "DANCING", 60 to "ELLIPTICAL", 11 to "EXERCISE_CLASS", 12 to "FENCING", 13 to "FOOTBALL_AMERICAN", 14 to "FOOTBALL_AUSTRALIAN", 15 to "FRISBEE_DISC", 16 to "GOLF", 17 to "GUIDED_BREATHING", 18 to "GYMNASTICS", 19 to "HANDBALL", 20 to "HIGH_INTENSITY_INTERVAL_TRAINING", 21 to "HIKING", 22 to "ICE_HOCKEY", 23 to "ICE_SKATING", 24 to "MARTIAL_ARTS", 58 to "OTHER_WORKOUT", 25 to "PADDLING", 26 to "PARAGLIDING", 27 to "PILATES", 28 to "RACQUETBALL", 29 to "ROCK_CLIMBING", 30 to "ROLLER_HOCKEY", 31 to "ROWING", 61 to "ROWING_MACHINE", 32 to "RUGBY", 33 to "RUNNING", 34 to "RUNNING_TREADMILL", 35 to "SAILING", 36 to "SCUBA_DIVING", 37 to "SKATING", 38 to "SKIING", 39 to "SNOWBOARDING", 40 to "SNOWSHOEING", 41 to "SOCCER", 42 to "SOFTBALL", 43 to "SQUASH", 44 to "STAIR_CLIMBING", 59 to "STAIR_CLIMBING_MACHINE", 45 to "STRENGTH_TRAINING", 46 to "STRETCHING", 47 to "SURFING", 48 to "SWIMMING_OPEN_WATER", 49 to "SWIMMING_POOL", 50 to "TABLE_TENNIS", 51 to "TENNIS", 0 to "UNKNOWN", 52 to "VOLLEYBALL", 53 to "WALKING", 54 to "WATER_POLO", 55 to "WEIGHTLIFTING", 56 to "WHEELCHAIR", 57 to "YOGA")

private fun jetpackType(platform: Int): Int {
    val name = PLATFORM_TYPES[platform] ?: return ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
    return runCatching { ExerciseSessionRecord::class.java.getField("EXERCISE_TYPE_$name").getInt(null) }
        .getOrDefault(ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT)
}
