// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.hc

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MealType as HcMeal
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Volume
import app.anvilfit.android.data.AccountStore
import app.anvilfit.android.data.LocalDb
import app.anvilfit.core.model.MealType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import java.time.Duration
import java.time.Instant
import kotlin.reflect.KClass
import kotlin.time.toJavaInstant

/**
 * Opt-in write-back: water, food and mindfulness entered in AnvilFit (on the website or in the
 * app, for any account) go to Health Connect, each kind with its own switch (off by default) and
 * its own write permission. Each record carries `clientRecordId = anvilfit:<our id>` and our
 * version, so edits update it and deletions remove it; [SyncEngine] doesn't read our own records
 * back. Only entries from the last [DAYS] days are written. Weight and workouts stay read-only.
 */
class HcWriter(private val context: Context, private val db: LocalDb, private val accounts: AccountStore) {
    enum class Kind(val type: KClass<out Record>, val kind: String) {
        WATER(HydrationRecord::class, RecordKinds.HYDRATION),
        FOOD(NutritionRecord::class, RecordKinds.NUTRITION),
        MINDFULNESS(MindfulnessSessionRecord::class, RecordKinds.MINDFULNESS),
    }

    data class KindState(val kind: Kind, val supported: Boolean, val on: Boolean, val granted: Boolean)

    private val available get() = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    fun permission(k: Kind): String = HealthPermission.getWritePermission(k.type)
    fun isOn(k: Kind): Boolean = db.meta(KEY + k.kind) == "1"
    fun setOn(k: Kind, on: Boolean) = db.setMeta(KEY + k.kind, if (on) "1" else null)

    private fun supported(k: Kind): Boolean = available && (k != Kind.MINDFULNESS || runCatching {
        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    }.getOrDefault(false))

    suspend fun states(): List<KindState> {
        val granted = if (available) client.permissionController.getGrantedPermissions() else emptySet()
        return Kind.entries.map { KindState(it, supported(it), isOn(it), permission(it) in granted) }
    }

    /** Writes what's new or changed and deletes what was deleted; returns how many records changed in Health Connect. */
    suspend fun write(): Int {
        if (!available) return 0
        var n = 0
        for (s in states()) if (s.supported && s.on && s.granted) {
            n += runCatching { write(s.kind) }.onFailure { Log.w(TAG, "writing ${s.kind} to Health Connect failed", it) }.getOrDefault(0)
        }
        return n
    }

    private suspend fun write(k: Kind): Int {
        val since = Instant.now().minus(Duration.ofDays(DAYS)).toString()
        val ours = accounts.accounts.value.filter { !it.paused }
            .flatMap { db.recordsSince(it.id, k.kind, since) }
            .filter { it.provenance.origin == Provenance.ORIGIN_ANVILFIT }
        val written = db.written(k.kind)
        val upserts = ArrayList<Record>(); val versions = HashMap<String, Long>(); val deletes = ArrayList<String>()
        for (r in ours) {
            val cid = CLIENT_PREFIX + r.id
            if (r.deleted) { if (cid in written) deletes += cid; continue }
            if ((written[cid] ?: -1) >= r.version) continue
            // A record HC won't take (out of its ranges) is skipped rather than holding up the rest.
            val rec = runCatching { toHc(k, r, cid) }.onFailure { Log.w(TAG, "skipping ${r.id}: ${it.message}") }.getOrNull() ?: continue
            upserts += rec; versions[cid] = r.version
        }
        // Same client id: Health Connect updates the record (a higher version wins).
        for (batch in upserts.chunked(BATCH)) client.insertRecords(batch)
        for (batch in deletes.chunked(BATCH)) client.deleteRecords(k.type, recordIdsList = emptyList(), clientRecordIdsList = batch)
        db.markWritten(k.kind, versions, deletes)
        return upserts.size + deletes.size
    }

    companion object {
        private const val TAG = "AnvilFitHcWrite"
        private const val KEY = "hc_write:"
        const val CLIENT_PREFIX = "anvilfit:"
        const val DAYS = 30L
        private const val BATCH = 100

        /** Our record as a Health Connect one (null: nothing to write), carrying [cid] and our version. */
        internal fun toHc(k: Kind, r: SyncRecord, cid: String): Record? {
            val meta = Metadata.manualEntry(clientRecordId = cid, clientRecordVersion = r.version)
            val start = r.startTime.toJavaInstant()
            // Water and food logged at a moment get a minute: Health Connect needs an end after the start.
            val end = r.endTime?.toJavaInstant()?.takeIf { it.isAfter(start) } ?: start.plusSeconds(60)
            return when (k) {
                Kind.WATER -> {
                    val ml = Payloads.decode(Payloads.Hydration.serializer(), r).volumeMl
                    if (ml <= 0) null else HydrationRecord(start, null, end, null, Volume.milliliters(ml), meta)
                }
                Kind.FOOD -> {
                    val f = Payloads.decode(Payloads.Nutrition.serializer(), r)
                    fun g(v: Double?) = v?.takeIf { it >= 0 }?.let(Mass::grams)
                    fun mg(v: Double?) = v?.takeIf { it >= 0 }?.let(Mass::milligrams)
                    NutritionRecord(
                        startTime = start, startZoneOffset = null, endTime = end, endZoneOffset = null, metadata = meta,
                        name = f.name?.take(100), mealType = when (f.mealType) {
                            MealType.BREAKFAST -> HcMeal.MEAL_TYPE_BREAKFAST; MealType.LUNCH -> HcMeal.MEAL_TYPE_LUNCH
                            MealType.DINNER -> HcMeal.MEAL_TYPE_DINNER; MealType.SNACK -> HcMeal.MEAL_TYPE_SNACK
                            else -> HcMeal.MEAL_TYPE_UNKNOWN
                        },
                        energy = f.kcal.takeIf { it >= 0 }?.let(Energy::kilocalories),
                        protein = g(f.proteinG), totalCarbohydrate = g(f.carbsG), totalFat = g(f.fatG),
                        dietaryFiber = g(f.fiberG), sugar = g(f.sugarG), saturatedFat = g(f.saturatedFatG), transFat = g(f.transFatG),
                        monounsaturatedFat = g(f.monounsaturatedFatG), polyunsaturatedFat = g(f.polyunsaturatedFatG), unsaturatedFat = g(f.unsaturatedFatG),
                        cholesterol = mg(f.cholesterolMg), sodium = mg(f.sodiumMg), potassium = mg(f.potassiumMg), calcium = mg(f.calciumMg),
                        iron = mg(f.ironMg), magnesium = mg(f.magnesiumMg), caffeine = mg(f.caffeineMg), vitaminC = mg(f.vitaminCMg),
                    )
                }
                Kind.MINDFULNESS -> {
                    if (r.endTime == null) return null
                    val m = Payloads.decode(Payloads.Mindfulness.serializer(), r)
                    val type = HcMapper.MINDFULNESS_TYPE.entries.firstOrNull { it.value == m.type }?.key
                        ?: MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_UNKNOWN
                    MindfulnessSessionRecord(start, null, end, null, meta, type, m.title?.take(200), m.note?.take(2000))
                }
            }
        }
    }
}
