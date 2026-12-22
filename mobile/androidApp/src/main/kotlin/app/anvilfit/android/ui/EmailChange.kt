// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.net.mergeInto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** /settings/changes can merge email fields, but add/remove only work on top-level sets.
 * Read off at save time under the account's settings lock, including kinds this screen doesn't list.
 * Another device writing off between that read and the PUT is still last-writer-wins. */
internal sealed interface EmailChange {
    data class Mode(val mode: String) : EmailChange
    data class Kind(val key: String, val on: Boolean) : EmailChange

    suspend fun body(readOff: suspend () -> Set<String>) = when (this) {
        is Mode -> mergeInto("email", mapOf("mode" to JsonPrimitive(mode)))
        is Kind -> {
            val off = if (on) readOff() - key else readOff() + key
            mergeInto("email", mapOf("off" to JsonArray(off.sorted().map(::JsonPrimitive))))
        }
    }
}
