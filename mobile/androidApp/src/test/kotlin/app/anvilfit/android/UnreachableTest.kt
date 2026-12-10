// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.ApiException
import app.anvilfit.android.net.CleartextException
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class UnreachableTest {
    @Test
    fun `no answer or a proxy's 502-504 means the server can't be reached`() {
        assertTrue(java.net.ConnectException("refused").isServerUnreachable())
        assertTrue(ApiException(502, "HTTP 502").isServerUnreachable())
        assertTrue(ApiException(504, "HTTP 504").isServerUnreachable())
    }

    @Test
    fun `answers from the server itself and the http-only refusal are not`() {
        assertFalse(ApiException(503, "food database down", "food_db_unavailable").isServerUnreachable())
        assertFalse(ApiException(500, "HTTP 500").isServerUnreachable())
        assertFalse(ApiException(401, "signed out").isServerUnreachable())
        assertFalse(CleartextException().isServerUnreachable())
        assertFalse(IllegalStateException("bug").isServerUnreachable())
    }
}
