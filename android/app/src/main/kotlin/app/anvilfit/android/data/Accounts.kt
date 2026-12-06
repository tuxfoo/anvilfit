// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import app.anvilfit.core.model.SHARE_CATEGORIES
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import kotlin.time.Instant

/**
 * What one account receives from this phone. Categories are the same as the server's
 * coach-sharing ones (core SHARE_CATEGORIES); GPS routes are separate and off by default
 * for every account, because a gym rarely needs to know where you run.
 */
@Serializable
data class SharePolicy(
    val categories: Set<String> = DEFAULT_CATEGORIES,
    val routes: Boolean = false,
) {
    /** [c] as this account may receive it (routes stripped unless shared), or null if it doesn't get that kind. */
    fun apply(c: SyncChange): SyncChange? {
        val category = SHARE_CATEGORIES.entries.firstOrNull { c.kind in it.value }?.key ?: return null
        if (category !in categories) return null
        if (c.kind == RecordKinds.EXERCISE_SESSION && !routes && !c.deleted) {
            val route = c.payload["route"] as? JsonArray
            if (route != null && route.isNotEmpty()) return c.copy(payload = JsonObject(c.payload - "route"))
        }
        return c
    }

    companion object {
        val DEFAULT_CATEGORIES = setOf("workouts", "food", "body", "sleep", "heart", "activity")
    }
}

/** One portal account, like an account in an email app. The token is stored encrypted. */
@Serializable
data class Account(
    val id: String = UUID.randomUUID().toString(),
    val serverUrl: String,
    val email: String,
    val label: String,
    val encryptedToken: String,
    val share: SharePolicy = SharePolicy(),
    /** How far back Health Connect history was sent when the account was added (null = none). */
    val historyDays: Int? = 30,
    val historyDone: Boolean = false,
    val paused: Boolean = false,
    /** Server change-feed position (records pulled up to here). */
    val cursor: Long = 0,
    val lastSyncAt: Instant? = null,
    val lastError: String? = null,
    val sent: Long = 0,
    val received: Long = 0,
    /** Notifications through UnifiedPush are on, and the endpoint the server has for this phone. */
    val push: Boolean = false,
    val pushEndpoint: String? = null,
    val pushError: String? = null,
) {
    val token: String? get() = Secrets.decrypt(encryptedToken)
}

/** The account list, in a small JSON file in the app's private storage. */
class AccountStore(context: Context) {
    private val file = File(context.filesDir, "accounts.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val state = MutableStateFlow(load())
    val accounts: StateFlow<List<Account>> = state

    private fun load(): List<Account> =
        runCatching { json.decodeFromString<List<Account>>(file.readText()) }.getOrDefault(emptyList())

    @Synchronized
    fun update(id: String, change: (Account) -> Account) {
        save(state.value.map { if (it.id == id) change(it) else it })
    }

    @Synchronized
    fun add(a: Account) = save(state.value + a)

    @Synchronized
    fun remove(id: String) = save(state.value.filterNot { it.id == id })

    fun get(id: String): Account? = state.value.firstOrNull { it.id == id }

    private fun save(list: List<Account>) {
        val tmp = File(file.parentFile, "accounts.json.tmp")
        tmp.writeText(json.encodeToString(list))
        tmp.renameTo(file)
        state.value = list
    }
}
