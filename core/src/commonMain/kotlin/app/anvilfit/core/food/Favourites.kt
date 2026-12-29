// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

/** Favourite foods: which entries count as the same food. */
object Favourites {
    /** Most favourites one account keeps. */
    const val MAX = 50

    /** One favourite per barcode, or per name (case and spaces ignored) for a food without one; null without either. */
    fun key(barcode: String?, name: String?): String? =
        barcode?.trim()?.takeIf { it.isNotEmpty() }?.let { "barcode:$it" }
            ?: name?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()?.replace(Regex("\\s+"), " ")?.let { "name:$it" }
}
