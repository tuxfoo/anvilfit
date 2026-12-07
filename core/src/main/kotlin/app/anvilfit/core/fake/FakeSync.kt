// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.fake

import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.datetime.toLocalDateTime
import java.util.UUID

/**
 * Turns a [FakeDataset] into the sync changes an Android client would push after a Health Connect
 * import. Used to seed demo/dev accounts so the web dashboard can be tried without a phone.
 */
object FakeSync {
    fun changes(data: FakeDataset, timeZone: TimeZone = TimeZone.UTC): List<SyncChange> {
        val out = ArrayList<SyncChange>()
        var n = 0
        fun hcId(prefix: String) = "$prefix-${n++}"
        fun id() = UUID.randomUUID().toString()

        // HC stores heart rate as series records; group the samples per origin per hour.
        data.heartRate
            .groupBy { it.provenance.origin to it.time.toLocalDateTime(timeZone).let { t -> t.date to t.hour } }
            .forEach { (key, samples) ->
                val sorted = samples.sortedBy { it.time }
                out += SyncChange(
                    id = id(), kind = RecordKinds.HEART_RATE_SERIES,
                    provenance = sorted.first().provenance.copy(hcRecordId = hcId("hr-${key.first}")),
                    startTime = sorted.first().time, endTime = sorted.last().time,
                    payload = Payloads.encode(
                        Payloads.HeartRateSeries.serializer(),
                        Payloads.HeartRateSeries(sorted.map { Payloads.HrPoint(it.time, it.bpm) }),
                    ),
                )
            }
        data.restingHeartRate.forEach {
            out += SyncChange(id(), RecordKinds.RESTING_HEART_RATE, it.provenance.copy(hcRecordId = hcId("rhr")), it.time,
                payload = Payloads.encode(Payloads.Bpm.serializer(), Payloads.Bpm(it.bpm)))
        }
        data.steps.forEach {
            out += SyncChange(id(), RecordKinds.STEPS, it.provenance.copy(hcRecordId = hcId("steps")), it.start, it.end,
                Payloads.encode(Payloads.Count.serializer(), Payloads.Count(it.count)))
        }
        data.sessions.forEach { s ->
            out += SyncChange(
                id(), RecordKinds.EXERCISE_SESSION, s.provenance.copy(hcRecordId = s.provenance.hcRecordId ?: hcId("ex")),
                s.start, s.end,
                Payloads.encode(
                    Payloads.Session.serializer(),
                    Payloads.Session(
                        s.type, s.title, s.activeKcal, s.totalKcal, s.distanceM, s.elevationGainM,
                        s.route.map { Payloads.Point(it.time, it.latitude, it.longitude, it.altitudeM) },
                    ),
                ),
            )
        }
        data.calories.forEach {
            val kind = if (it.kind.name == "TOTAL") RecordKinds.TOTAL_CALORIES else RecordKinds.ACTIVE_CALORIES
            out += SyncChange(id(), kind, it.provenance.copy(hcRecordId = hcId("cal")), it.start, it.end,
                Payloads.encode(Payloads.Kcal.serializer(), Payloads.Kcal(it.kcal)))
        }
        data.sleep.forEach {
            out += SyncChange(id(), RecordKinds.SLEEP_SESSION, it.provenance.copy(hcRecordId = hcId("sleep")), it.start, it.end,
                Payloads.encode(Payloads.Sleep.serializer(), Payloads.Sleep(stages = FakeSleepStages.of(it.start, it.end))))
        }
        data.measurements.forEach {
            out += SyncChange(id(), RecordKinds.BODY_MEASUREMENT, it.provenance.copy(hcRecordId = hcId("body")), it.time,
                payload = Payloads.encode(Payloads.Measurement.serializer(), Payloads.Measurement(it.type, it.value)))
        }
        data.nutrition.forEach {
            val core = Payloads.encode(Payloads.Nutrition.serializer(), Payloads.Nutrition(
                it.kcal, it.proteinG, it.carbsG, it.fatG, name = it.name, mealType = it.mealType,
                fiberG = it.fiberG, sugarG = it.sugarG,
            ))
            val payload = JsonObject(core + it.micros.mapValues { (_, v) -> JsonPrimitive(v) })
            out += SyncChange(id(), RecordKinds.NUTRITION, it.provenance.copy(hcRecordId = hcId("food")), it.time, payload = payload)
        }
        data.distance.forEach {
            out += SyncChange(id(), RecordKinds.DISTANCE, app.anvilfit.core.model.Provenance(it.origin, hcRecordId = hcId("dist")), it.start, it.end,
                Payloads.encode(Payloads.Meters.serializer(), Payloads.Meters(it.value)))
        }
        data.hydration.forEach {
            out += SyncChange(id(), RecordKinds.HYDRATION, it.provenance.copy(hcRecordId = hcId("water")), it.time,
                payload = Payloads.encode(Payloads.Hydration.serializer(), Payloads.Hydration(it.volumeMl)))
        }
        // Everything here stands in for the phone's Health Connect importer.
        return out.map { it.copy(fromSource = true) }
    }
}
