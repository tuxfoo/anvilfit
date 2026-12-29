// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.PortalApi
import app.anvilfit.core.media.StoredFile
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.*

class FileApiTest {
    @Test fun authenticatedRoundTrip() = runBlocking<Unit> {
        val file = StoredFile("12345678-1234-1234-1234-123456789abc", "hi +é.txt", "text/plain", 3)
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/") { exchange ->
            val body = exchange.requestBody.use { it.readBytes().decodeToString() }
            requests.add("${exchange.requestHeaders.getFirst("Authorization")} ${exchange.requestMethod} ${exchange.requestURI} $body")
            val bytes = when {
                exchange.requestMethod == "GET" -> "abc"
                exchange.requestURI.path.endsWith("/files") -> Json.encodeToString(StoredFile.serializer(), file)
                else -> "{}"
            }.encodeToByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val api = PortalApi("http://127.0.0.1:${server.address.port}", "token")
            assertEquals(file, api.uploadFile(file.name, listOf("a".encodeToByteArray(), "bc".encodeToByteArray())))
            val out = ByteArrayOutputStream()
            api.downloadFile(file, "m+1", out)
            assertEquals("abc", out.toString("UTF-8"))
            assertEquals("Bearer token POST /api/v1/media/files?name=hi+%2B%C3%A9.txt abc", requests[0])
            assertEquals("Bearer token GET /api/v1/media/files/${file.id}?member=m%2B1 ", requests[1])
            api.comment("group", "post", "", listOf("photo"), listOf(file))
            assertTrue(requests.last().contains(Json.encodeToString(StoredFile.serializer(), file)))
            assertFailsWith<java.io.EOFException> { api.downloadFile(file.copy(size = 4), null, out) }
        } finally {
            server.stop(0)
        }
    }
}
