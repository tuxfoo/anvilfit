// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import app.anvilfit.core.sync.SharePolicy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import kotlin.time.Instant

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
    /** Which feed [cursor] belongs to (the server's id for the account); a different one means start over. */
    val feed: String? = null,
    val lastSyncAt: Instant? = null,
    val lastError: String? = null,
    /** The server refused the token (401): the account screen asks for the password again. */
    val signedOut: Boolean = false,
    val sent: Long = 0,
    val received: Long = 0,
    /** Notifications through UnifiedPush are on, and the endpoint the server has for this phone. */
    val push: Boolean = false,
    val pushEndpoint: String? = null,
    val pushError: String? = null,
    /** The account's time zone from its settings (null until the first sync): its days follow it. */
    val timeZone: String? = null,
    /** The account's water goal from its settings (null until the first sync), for "1,250 / 2,000 ml". */
    val waterGoal: app.anvilfit.core.energy.WaterGoal? = null,
    /** The server's water target for [waterGoalDate] (null: none, the goal is off), used offline too. */
    val waterGoalMl: Int? = null,
    val waterGoalDate: String? = null,
    /** Kilograms or pounds, as the account's settings say (metric until the first sync). */
    val units: app.anvilfit.core.model.UnitSystem = app.anvilfit.core.model.UnitSystem.METRIC,
    /** The fasting tracker's setting (on Home when it's on, or while a fast is running). */
    val fasting: app.anvilfit.core.model.FastingGoal? = null,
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
