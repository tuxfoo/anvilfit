// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import android.content.Context
import android.content.res.Resources
import androidx.annotation.StringRes
import app.anvilfit.android.net.ApiException

/**
 * Text for what went wrong, in the phone's language: the server's coded errors use the app's own
 * strings (server_*), other server messages are shown as sent, and anything else gets [fallback].
 */
fun Context.errorText(e: Throwable, @StringRes fallback: Int): String = resources.errorText(e, fallback)

fun Resources.errorText(e: Throwable, @StringRes fallback: Int): String {
    if (e is AppError) return getString(e.res)
    // A proxy in front with the server down (restarting, being updated) answers 502-504 without our JSON.
    if (e.isServerUnreachable()) return getString(R.string.error_offline)
    if (e is ApiException) {
        serverText(e)?.let { return it }
        if (!e.message.isNullOrBlank() && !e.message!!.startsWith("HTTP ")) return e.message!!
    }
    if (e is app.anvilfit.android.net.CleartextException) return getString(R.string.error_cleartext)
    if (e is java.io.IOException && e !is ApiException) return getString(R.string.error_offline)
    return getString(fallback)
}

private fun Resources.serverText(e: ApiException): String? {
    val p = e.params
    return when (e.code) {
        "invalid_credentials" -> getString(R.string.server_invalid_credentials)
        "two_factor_required" -> getString(R.string.server_two_factor_required)
        "account_disabled" -> getString(R.string.server_account_disabled)
        "too_many_attempts" -> p["minutes"]?.toIntOrNull()?.let { getQuantityString(R.plurals.server_too_many_attempts, it, it) }
        "too_many_posts" -> p["minutes"]?.toIntOrNull()?.let { getQuantityString(R.plurals.server_too_many_posts, it, it) }
        "server_error" -> getString(R.string.server_server_error)
        "file_too_large" -> getString(R.string.file_large, p["limit"] ?: "25")
        "file_type" -> getString(R.string.file_type)
        "storage_full" -> p["quota"]?.let { getString(R.string.server_storage_full, it) }
        "invite_invalid" -> getString(R.string.server_invite_invalid)
        "invalid_email" -> getString(R.string.server_invalid_email)
        "registration_closed" -> getString(R.string.server_registration_closed)
        "email_taken" -> getString(R.string.server_email_taken)
        "current_password_wrong" -> getString(R.string.server_current_password_wrong)
        "password_or_code_wrong" -> getString(R.string.server_password_or_code_wrong)
        "password_too_short" -> p["min"]?.toIntOrNull()?.let { getQuantityString(R.plurals.server_password_too_short, it, it) }
        "code_wrong" -> getString(R.string.server_code_wrong)
        "rules_not_accepted" -> getString(R.string.server_rules_not_accepted)
        else -> null
    }
}

/** A failure the app itself describes, with a string from its resources. */
class AppError(@StringRes val res: Int) : Exception()

/** No answer from the server itself: offline, or a proxy saying the server is down (502-504). */
fun Throwable.isServerUnreachable(): Boolean =
    (this is java.io.IOException && this !is ApiException && this !is app.anvilfit.android.net.CleartextException) ||
        (this is ApiException && code == null && status in 502..504)
