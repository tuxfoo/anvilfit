// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.CleartextException
import app.anvilfit.android.net.LocalNetwork
import java.net.InetAddress
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalNetworkTest {
    private fun ip(s: String) = InetAddress.getByName(s) // literals only: no DNS

    @Test
    fun `home, VPN and this device are local`() {
        for (a in listOf("127.0.0.1", "10.0.2.2", "172.20.1.5", "192.168.1.31", "169.254.3.4", "100.101.102.103", "::1", "fd12:3456::1", "fe80::1"))
            assertTrue(LocalNetwork.isLocal(ip(a)), a)
    }

    @Test
    fun `the internet is not`() {
        for (a in listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "2001:db8::1", "93.184.216.34"))
            assertFalse(LocalNetwork.isLocal(ip(a)), a)
    }

    @Test
    fun `http to a public address is refused, https and local http are fine`() {
        assertFailsWith<CleartextException> { LocalNetwork.check(URI("http://8.8.8.8/api/v1/me").toURL()) }
        LocalNetwork.check(URI("http://192.168.1.31:8080/api/v1/me").toURL())
        LocalNetwork.check(URI("https://8.8.8.8/api/v1/me").toURL())
    }
}
