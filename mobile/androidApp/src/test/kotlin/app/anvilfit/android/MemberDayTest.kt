// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.ApiException
import app.anvilfit.android.net.PortalApi
import app.anvilfit.android.ui.MemberNight
import app.anvilfit.android.ui.memberCheckIns
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

class MemberDayTest {
    private fun reading(at: Instant, type: MeasurementType) = SyncRecord(
        "$type-$at", RecordKinds.BODY_MEASUREMENT, Provenance.anvilfit(), at,
        payload = Payloads.encode(Payloads.Measurement.serializer(), Payloads.Measurement(type, 42.0)),
        version = 1, seq = 1, updatedAt = at, updatedBy = "test",
    )

    @Test
    fun checkInsUseMemberDayAndKeepTheWholeLatestWeighIn() {
        val date = LocalDate.parse("2026-01-02")
        val zone = ZoneId.of("Pacific/Auckland")
        val today = Instant.parse("2026-01-01T11:00:00Z")
        val previous = Instant.parse("2026-01-01T10:00:00Z")
        val records = listOf(
            reading(today, MeasurementType.BODY_FAT_PCT),
            reading(previous, MeasurementType.WEIGHT), reading(previous, MeasurementType.BODY_FAT_PCT),
            reading(Instant.parse("2026-01-01T09:00:00Z"), MeasurementType.WEIGHT),
        )
        val groups = memberCheckIns(records, date, zone)
        assertEquals(listOf(today, previous), groups.keys.toList())
        assertEquals(2, groups.getValue(previous).size)
        assertEquals(listOf(today), memberCheckIns(listOf(reading(today, MeasurementType.WEIGHT)) + records, date, zone).keys.toList())
    }

    @Test
    fun memberSleepKeepsTheSelectedPiecesAndPriorNightsButSkipsNaps() {
        fun sleep(start: String, end: String): SyncRecord {
            val at = Instant.parse(start)
            return SyncRecord(start, RecordKinds.SLEEP_SESSION, Provenance.anvilfit(), at, Instant.parse(end),
                Payloads.encode(Payloads.Sleep.serializer(), Payloads.Sleep()), version = 1, seq = 1, updatedAt = at, updatedBy = "test")
        }
        val prior = sleep("2026-01-01T01:00:00Z", "2026-01-01T08:00:00Z")
        val first = sleep("2026-01-01T10:00:00Z", "2026-01-01T13:00:00Z")
        val second = sleep("2026-01-01T13:15:00Z", "2026-01-01T18:00:00Z")
        val nap = sleep("2026-01-02T00:00:00Z", "2026-01-02T01:00:00Z")
        val night = MemberNight("member", ZoneId.of("Pacific/Auckland"), first.startTime, second.endTime!!)
        assertEquals(LocalDate.parse("2026-01-02"), night.wakeDay)
        assertEquals(listOf(prior, first, second), listOf(prior, first, second, nap).filter(night::includes))
    }

    @Test
    fun detailReadsKeepTheMemberAndNeverRetryAsTheCoach() = runBlocking {
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests.add("${exchange.requestMethod} ${exchange.requestURI}")
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        try {
            val api = PortalApi("http://127.0.0.1:${server.address.port}")
            val at = Instant.parse("2026-01-01T00:00:00Z")
            assertFailsWith<ApiException> { api.memberRecord("member", "session") }
            assertFailsWith<ApiException> { api.workoutDetail("session", "member") }
            for (kind in listOf(RecordKinds.SLEEP_SESSION, RecordKinds.BODY_MEASUREMENT)) {
                assertFailsWith<ApiException> { api.records(listOf(kind), at, at, "member") }
            }
            assertEquals(4, requests.size)
            assertEquals("GET /api/v1/records/session?member=member", requests[0])
            assertEquals("GET /api/v1/dashboard/workout?id=session&member=member", requests[1])
            for (request in requests.drop(2)) {
                assertTrue(request.startsWith("GET /api/v1/records?") && request.endsWith("&member=member"))
            }
        } finally {
            server.stop(0)
        }
    }
}
