// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import app.anvilfit.core.model.ExerciseType
import kotlin.time.Instant

/**
 * Reads the parts of a FIT activity file AnvilFit uses: "record" messages (position, altitude,
 * heart rate, time) and the "session" message (sport, start, duration, distance, calories).
 * Written from the published FIT protocol description; other messages and developer fields are skipped.
 */
internal object FitReader {
    private const val FIT_EPOCH_S = 631_065_600L // 1989-12-31T00:00:00Z
    private const val SEMICIRCLE = 180.0 / 2147483648.0
    private const val MSG_SESSION = 18
    private const val MSG_RECORD = 20

    private class Field(val num: Int, val size: Int, val baseType: Int)
    private class Def(val global: Int, val bigEndian: Boolean, val fields: List<Field>, val devBytes: Int)

    /** What one file adds up to while it's read. */
    private class Acc {
        val pts = ArrayList<RawPoint>()
        val hr = ArrayList<RawHr>()
        val cad = ArrayList<RawCadence>()
        var sport: ExerciseType? = null
        var start: Instant? = null
        var duration: Double? = null
        var distance: Double? = null
        var kcal: Double? = null

        fun handle(global: Int, v: Map<Int, Long>, ts: Long?) {
            when (global) {
                MSG_RECORD -> {
                    val t = ts?.let(::instant) ?: return
                    val lat = v[0]; val lon = v[1]
                    val alt = v[78]?.let { it / 5.0 - 500 } ?: v[2]?.let { it / 5.0 - 500 }
                    if (lat != null && lon != null) pts += RawPoint(t, lat * SEMICIRCLE, lon * SEMICIRCLE, alt)
                    v[3]?.toInt()?.takeIf { it in 20..250 }?.let { hr += RawHr(t, it) }
                    // cadence (rpm; strides a minute for foot sports) plus fractional_cadence (1/128).
                    v[4]?.takeIf { it in 1..249 }?.let { cad += RawCadence(t, it + (v[53]?.takeIf { f -> f < 128 } ?: 0L) / 128.0) }
                }
                MSG_SESSION -> {
                    v[5]?.let { sport = sport(it) }
                    v[2]?.let { start = instant(it) }
                    v[7]?.let { duration = it / 1000.0 }
                    v[9]?.let { distance = it / 100.0 }
                    v[11]?.let { kcal = it.toDouble() }
                }
            }
        }
    }

    fun read(b: ByteArray): ParsedRoute {
        if (b.size < 12) throw RouteParseException("not a FIT file")
        val headerSize = b[0].toInt() and 0xFF
        if (String(b, 8, 4, Charsets.US_ASCII) != ".FIT" || headerSize < 12) throw RouteParseException("not a FIT file")
        val bodyLength = le32(b, 4)
        if (bodyLength > b.size - headerSize) throw RouteParseException("incomplete FIT file")
        val end = headerSize + bodyLength.toInt()
        val defs = HashMap<Int, Def>()
        val acc = Acc()
        var p = headerSize
        var lastTs = 0L

        fun need(n: Int) {
            if (n > end - p) throw RouteParseException("incomplete FIT message")
        }
        var messages = 0
        var records = 0
        fun values(def: Def): Map<Int, Long> {
            val width = def.fields.sumOf { it.size } + def.devBytes
            need(width)
            if (def.global == MSG_RECORD) RouteFiles.checkSamples(++records)
            return readValues(b, p, def).also { p += width }
        }
        while (p < end) {
            if (++messages > 1_000_000) throw RouteParseException("too many FIT messages")
            val h = b[p++].toInt() and 0xFF
            if (h and 0x80 != 0) {
                // Compressed timestamp header: a 5-bit offset from the last full timestamp.
                val offset = (h and 0x1F).toLong()
                var ts = (lastTs and 0x1FL.inv()) + offset
                if (offset < (lastTs and 0x1F)) ts += 0x20
                lastTs = ts
                val def = defs[(h shr 5) and 0x3] ?: throw RouteParseException("broken FIT file")
                acc.handle(def.global, values(def), ts)
            } else if (h and 0x40 != 0) {
                need(5)
                val hasDev = h and 0x20 != 0
                val big = b[p + 1].toInt() == 1
                val global = if (big) ((b[p + 2].toInt() and 0xFF) shl 8) or (b[p + 3].toInt() and 0xFF) else le16(b, p + 2)
                val n = b[p + 4].toInt() and 0xFF
                p += 5
                need(n * 3)
                val fields = (0 until n).map { i -> Field(b[p + i * 3].toInt() and 0xFF, b[p + i * 3 + 1].toInt() and 0xFF, b[p + i * 3 + 2].toInt() and 0xFF) }
                p += n * 3
                var dev = 0
                if (hasDev) {
                    need(1)
                    val dn = b[p].toInt() and 0xFF
                    p++
                    need(dn * 3)
                    for (i in 0 until dn) dev += b[p + i * 3 + 1].toInt() and 0xFF
                    p += dn * 3
                }
                defs[h and 0x0F] = Def(global, big, fields, dev)
            } else {
                val def = defs[h and 0x0F] ?: throw RouteParseException("broken FIT file")
                val values = values(def)
                values[253]?.let { lastTs = it }
                acc.handle(def.global, values, values[253])
            }
        }
        return ParsedRoute(
            RouteFormat.FIT, type = acc.sport, points = acc.pts, heartRate = acc.hr, cadence = acc.cad, cadenceIsStrides = true,
            kcal = acc.kcal, distanceM = acc.distance, start = acc.start, durationS = acc.duration,
        )
    }

    /** Field values as unsigned/signed longs; null-valued ("invalid") fields are left out. */
    private fun readValues(b: ByteArray, at: Int, d: Def): Map<Int, Long> {
        val out = HashMap<Int, Long>()
        var p = at
        for (f in d.fields) {
            if (p + f.size > b.size) throw RouteParseException("broken FIT file")
            val base = f.baseType and 0x1F
            val width = when (base) { 0, 1, 2, 7, 10, 13 -> 1; 3, 4, 11 -> 2; 5, 6, 8, 12 -> 4; else -> 0 }
            if (width > 0 && f.size == width) {
                var v = 0L
                for (i in 0 until width) {
                    val byte = (b[p + if (d.bigEndian) i else width - 1 - i].toLong() and 0xFF)
                    v = (v shl 8) or byte
                }
                val signed = base == 1 || base == 3 || base == 5
                val invalid = when (base) {
                    0, 2, 10 -> v == 0xFFL || (base == 10 && v == 0L)
                    1 -> v == 0x7FL
                    3 -> v == 0x7FFFL
                    4 -> v == 0xFFFFL
                    11 -> v == 0L
                    5 -> v == 0x7FFFFFFFL
                    6, 12 -> v == 0xFFFFFFFFL || (base == 12 && v == 0L)
                    else -> false
                }
                if (!invalid) out[f.num] = if (signed) v.signExtend(width) else v
            }
            p += f.size
        }
        return out
    }

    private fun Long.signExtend(width: Int): Long { val shift = 64 - width * 8; return (this shl shift) shr shift }
    private fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun le32(b: ByteArray, i: Int) = le16(b, i).toLong() or (le16(b, i + 2).toLong() shl 16)

    fun instant(fitSeconds: Long): Instant = Instant.fromEpochSeconds(FIT_EPOCH_S + fitSeconds)

    fun sport(code: Long): ExerciseType = when (code.toInt()) {
        1 -> ExerciseType.RUNNING
        2 -> ExerciseType.BIKING
        5 -> ExerciseType.SWIMMING
        10 -> ExerciseType.STRENGTH_TRAINING
        11 -> ExerciseType.WALKING
        15 -> ExerciseType.ROWING
        17 -> ExerciseType.HIKING
        else -> ExerciseType.OTHER
    }
}
