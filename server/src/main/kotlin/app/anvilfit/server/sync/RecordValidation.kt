// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.sync

import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.time.Instant

// Leave room for the envelope and JSON escaping in an export line. Routes can be several MiB.
private const val MAX_PAYLOAD_BYTES = 8 shl 20

internal fun String.safeText(multiline: Boolean = false): Boolean = none {
    (it.isISOControl() && !(multiline && it in "\t\r\n")) ||
        it == '\u00ad' || it == '\u061c' || it == '\u200b' || it in '\u200e'..'\u200f' ||
        it in '\u202a'..'\u202e' || it in '\u2060'..'\u206f' || it == '\ufeff'
}

private val number = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]{1,3})?""")

// Unknown fields are also persisted as jsonb. Check keys and literals before handing them to SQL.
internal fun JsonElement.safeJson(): Boolean = when (this) {
    is JsonObject -> all { (key, value) -> key.safeText() && value.safeJson() }
    is JsonArray -> all { it.safeJson() }
    is JsonPrimitive -> when {
        isString -> content.safeText(multiline = true)
        content == "true" || content == "false" || content == "null" -> true
        // jsonb expands exponents to decimal notation. Bound the stored representation too.
        else -> content.length <= 64 && number.matches(content) && doubleOrNull?.isFinite() == true &&
            (!content.contains('e', ignoreCase = true) || content.toBigDecimal().toPlainString().length <= 64)
    }
}

internal fun JsonObject.payloadProblem(): String? = when {
    !safeJson() -> "invalid text or number in payload"
    toString().toByteArray().size > MAX_PAYLOAD_BYTES -> "payload too large"
    else -> null
}

internal fun SyncChange.recordProblem(now: Instant): String? {
    val latest = now + SyncRepository.MAX_AHEAD * 2
    if (startTime < SyncRepository.EARLIEST || startTime > now + SyncRepository.MAX_AHEAD ||
        (endTime ?: startTime) > latest) return "time out of range"
    if ((endTime ?: startTime) < startTime) return "endTime before startTime"
    if (listOfNotNull(provenance.origin, provenance.hcRecordId, provenance.clientRecordId).any {
            it.length > 512 || it.isBlank() || !it.safeText() || it.toByteArray().size > 1024
        }) return "invalid record provenance"
    payload.payloadProblem()?.let { return it }
    if (deleted) return null
    Payloads.validate(kind, payload)?.let { return it }
    if (kind == RecordKinds.SLEEP_SESSION && (endTime == null || endTime == startTime)) return "sleep needs an end time"

    // The shared decoder has checked the shape. Apply server storage bounds to physical quantities
    // and nested timestamps too. Altitude and custom measurements may legitimately be negative.
    fun value(key: String) = (payload[key] as? JsonPrimitive)?.doubleOrNull ?: 0.0
    fun outside(t: Instant) = t < SyncRepository.EARLIEST || t > latest
    val invalid = when (kind) {
        RecordKinds.HYDRATION -> value("volumeMl") < 0
        RecordKinds.ACTIVE_CALORIES, RecordKinds.TOTAL_CALORIES -> value("kcal") < 0
        RecordKinds.DISTANCE, RecordKinds.ELEVATION_GAINED -> value("meters") < 0
        RecordKinds.BODY_MEASUREMENT -> when ((payload["type"] as? JsonPrimitive)?.content) {
            "CUSTOM" -> false
            "BODY_FAT_PCT" -> value("value") !in 0.0..100.0
            else -> value("value") < 0
        }
        RecordKinds.RESTING_HEART_RATE -> value("bpm") <= 0
        RecordKinds.HEART_RATE_SERIES -> Payloads.json.decodeFromJsonElement(Payloads.HeartRateSeries.serializer(), payload)
            .samples.any { it.bpm <= 0 || outside(it.t) }
        RecordKinds.SPEED_SERIES, RecordKinds.POWER_SERIES, RecordKinds.STEPS_CADENCE_SERIES,
        RecordKinds.CYCLING_CADENCE_SERIES -> Payloads.json.decodeFromJsonElement(Payloads.CadenceSeries.serializer(), payload)
            .samples.any { outside(it.t) }
        RecordKinds.SLEEP_SESSION -> Payloads.json.decodeFromJsonElement(Payloads.Sleep.serializer(), payload).stages.any { outside(it.start) || outside(it.end) }
        RecordKinds.EXERCISE_SESSION -> listOf("activeKcal", "totalKcal", "distanceM", "elevationGainM").any { value(it) < 0 } ||
            Payloads.json.decodeFromJsonElement(Payloads.Session.serializer(), payload).route.any {
                outside(it.t) || it.lat !in -90.0..90.0 || it.lon !in -180.0..180.0
            }
        else -> false
    }
    return if (invalid) "record value or time out of range" else null
}
