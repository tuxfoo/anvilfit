// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.net

import java.net.Inet6Address
import java.net.InetAddress

/**
 * Plain http:// is only for a server on the person's own network: passwords, tokens and health
 * data would otherwise cross the internet readable by anyone on the way. Checked on the address the
 * name resolves to, so "tuxserver", "fit.home.arpa" or a domain pointing at a home or VPN address all work.
 */
object LocalNetwork {
    /** Home and private networks, this device, link-local, and carrier-grade NAT (Tailscale and similar). */
    fun isLocal(a: InetAddress): Boolean {
        if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.isAnyLocalAddress) return true
        val b = a.address
        if (a is Inet6Address) return (b[0].toInt() and 0xFE) == 0xFC // fc00::/7, unique local
        return b[0].toInt() == 100 && (b[1].toInt() and 0xC0) == 64 // 100.64.0.0/10
    }

    /** Throws [CleartextException] when [url] is http:// to anything but the person's own network. */
    fun check(url: java.net.URL) {
        if (url.protocol != "http") return
        val all = runCatching { InetAddress.getAllByName(url.host) }.getOrElse { return } // the connection reports it can't find it
        if (all.isEmpty() || !all.all(::isLocal)) throw CleartextException()
    }
}

class CleartextException : java.io.IOException("http:// only for a server on your own network")
