// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

// The SAX and ZIP readers are JVM-only. FIT and GeoJSON use the common readers.
internal actual fun parseXmlRoute(format: RouteFormat, bytes: ByteArray): ParsedRoute =
    throw RouteParseException("${format.ext.uppercase()} import is not supported on iOS")
