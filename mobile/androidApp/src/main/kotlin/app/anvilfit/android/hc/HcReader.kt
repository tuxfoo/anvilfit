// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.hc

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import kotlin.reflect.KClass

/** What a Health Connect change read gives: records added or changed, and ids of deleted ones. */
data class HcChanges(val upserts: List<Record>, val deletedIds: List<String>, val token: String, val expired: Boolean = false)

/**
 * Reads Health Connect. Only types the user granted are read; everything else is skipped quietly,
 * so granting fewer types still works.
 */
class HcReader(private val context: Context) {
    val available: Boolean get() = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    /** Read permissions for every type we import, plus history (older than 30 days) and background reads. */
    val wanted: Set<String> get() = supportedTypes.map { HealthPermission.getReadPermission(it) }.toSet() +
        HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY + HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND +
        // Routes recorded by other apps (Android 15+; on 14, Health Connect asks per workout instead).
        (if (android.os.Build.VERSION.SDK_INT >= 35) setOf(READ_ROUTES) else emptySet())

    /** True when Health Connect gives us other apps' workout routes without asking each time. */
    suspend fun canReadRoutes(): Boolean = READ_ROUTES in granted()

    companion object {
        const val READ_ROUTES = "android.permission.health.READ_EXERCISE_ROUTES"
    }

    /** The types this phone's Health Connect has (some, like skin temperature, aren't on every version). */
    private val supportedTypes: List<KClass<out Record>> by lazy {
        HcMapper.TYPES.keys.filter { t ->
            val feature = HcMapper.FEATURE_GATED[t] ?: return@filter true
            available && runCatching { client.features.getFeatureStatus(feature) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE }.getOrDefault(false)
        }
    }

    val supportedCount: Int get() = supportedTypes.size

    suspend fun granted(): Set<String> = if (!available) emptySet() else client.permissionController.getGrantedPermissions()

    suspend fun readableTypes(): List<KClass<out Record>> {
        val g = granted()
        return supportedTypes.filter { HealthPermission.getReadPermission(it) in g }
    }

    suspend fun canReadHistory(): Boolean = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in granted() &&
        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    suspend fun canReadInBackground(): Boolean = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted() &&
        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    /** One workout by its Health Connect id, or null if it's gone. */
    suspend fun session(id: String): androidx.health.connect.client.records.ExerciseSessionRecord? =
        runCatching { client.readRecord(androidx.health.connect.client.records.ExerciseSessionRecord::class, id).record }.getOrNull()

    /** Every record of [type] in [from, to), a page at a time. */
    suspend fun readRange(type: KClass<out Record>, from: Instant, to: Instant, page: suspend (List<Record>) -> Unit) {
        var token: String? = null
        do {
            val res = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(from, to), pageSize = 1000, pageToken = token))
            if (res.records.isNotEmpty()) page(res.records)
            token = res.pageToken
        } while (token != null)
    }

    suspend fun changesToken(types: Collection<KClass<out Record>>): String = client.getChangesToken(ChangesTokenRequest(types.toSet()))

    /** Changes since [token] (all pages). If HC says the token expired, [HcChanges.expired] is set. */
    suspend fun changes(token: String): HcChanges {
        val up = ArrayList<Record>(); val del = ArrayList<String>()
        var t = token
        while (true) {
            val res = client.getChanges(t)
            if (res.changesTokenExpired) return HcChanges(emptyList(), emptyList(), t, expired = true)
            for (c in res.changes) when (c) {
                is UpsertionChange -> up += c.record
                is DeletionChange -> del += c.recordId
            }
            t = res.nextChangesToken
            if (!res.hasMore) break
        }
        return HcChanges(up, del, t)
    }
}
