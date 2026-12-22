// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.readRouteChunks
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RouteUploadTest {
    @Test fun `binary content survives chunk boundaries and the exact size limit`() {
        val file = ByteArray(131_073) { it.toByte() }
        for (limit in listOf(file.size, file.size + 100)) {
            val chunks = assertNotNull(file.inputStream().readRouteChunks(limit))
            assertEquals(file.size, chunks.sumOf { it.size })
            val body = java.io.ByteArrayOutputStream()
            chunks.forEach { body.write(it) }
            assertContentEquals(file, body.toByteArray())
        }
    }

    @Test fun `oversize input stops at the first excess byte`() {
        val input = ByteArray(100).inputStream()
        assertNull(input.readRouteChunks(50))
        assertEquals(49, input.available())
    }
}
