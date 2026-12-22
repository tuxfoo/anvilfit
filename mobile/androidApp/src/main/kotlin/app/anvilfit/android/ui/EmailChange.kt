// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.net.addTo
import app.anvilfit.android.net.mergeInto
import app.anvilfit.android.net.removeFrom
import kotlinx.serialization.json.JsonPrimitive

internal sealed interface EmailChange {
    data class Mode(val mode: String) : EmailChange
    data class Kind(val key: String, val on: Boolean) : EmailChange

    fun body() = when (this) {
        is Mode -> mergeInto("email", mapOf("mode" to JsonPrimitive(mode)))
        is Kind -> if (on) removeFrom("email.off", key) else addTo("email.off", key)
    }
}
