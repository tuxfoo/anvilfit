// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import app.anvilfit.android.AnvilFitApp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.NewSubscription
import app.anvilfit.android.net.PortalApi
import app.anvilfit.android.net.PushPayload
import app.anvilfit.android.net.SubscriptionKeys
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/**
 * Receives pushes through UnifiedPush: whichever distributor the user installed (ntfy, NextPush, …)
 * delivers them, so no Google services are involved. One registration ("instance") per account, named
 * by the account id. The server encrypts each push for this phone (Web Push), and the connector decrypts it.
 */
class AppPushService : PushService() {
    private val app get() = application as AnvilFitApp

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        val keys = endpoint.pubKeySet ?: run { Log.w(TAG, "endpoint without keys, ignored"); return }
        val acc = app.accounts.get(instance) ?: run { UnifiedPush.unregister(this, instance); return }
        val token = acc.token ?: return
        app.scope.launch {
            runCatching {
                val api = PortalApi(acc.serverUrl, token)
                // A distributor may hand out a new endpoint; the server forgets the old one.
                acc.pushEndpoint?.takeIf { it != endpoint.url }?.let { old -> runCatching { api.unsubscribe(old) } }
                api.subscribe(NewSubscription(endpoint.url, SubscriptionKeys(keys.pubKey, keys.auth), "AnvilFit app (${Build.MODEL})"))
            }.onSuccess {
                app.accounts.update(instance) { it.copy(push = true, pushEndpoint = endpoint.url, pushError = null) }
            }.onFailure { e ->
                Log.w(TAG, "subscribe failed", e)
                app.accounts.update(instance) { it.copy(pushError = errorText(e, R.string.push_could_not_turn_on)) }
            }
        }
    }

    override fun onMessage(message: PushMessage, instance: String) {
        if (!message.decrypted) { Log.w(TAG, "push that couldn't be decrypted, dropped"); return }
        val acc = app.accounts.get(instance) ?: return
        val push = runCatching { JSON.decodeFromString(PushPayload.serializer(), message.content.decodeToString()) }.getOrNull() ?: return
        show(this, acc.id, acc.serverUrl, push)
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        val why = when (reason) {
            FailedReason.VAPID_REQUIRED -> getString(R.string.push_needs_key)
            FailedReason.NETWORK -> getString(R.string.push_distributor_offline)
            FailedReason.ACTION_REQUIRED -> getString(R.string.push_finish_setup)
            else -> getString(R.string.push_refused_reason, reason.toString())
        }
        app.accounts.update(instance) { it.copy(push = false, pushError = why) }
    }

    override fun onUnregistered(instance: String) {
        val acc = app.accounts.get(instance) ?: return
        val endpoint = acc.pushEndpoint
        app.accounts.update(instance) { it.copy(push = false, pushEndpoint = null) }
        val token = acc.token ?: return
        if (endpoint != null) app.scope.launch { runCatching { PortalApi(acc.serverUrl, token).unsubscribe(endpoint) } }
    }

    companion object {
        private const val TAG = "AnvilFitPush"
        private const val CHANNEL = "activity"
        private val JSON = Json { ignoreUnknownKeys = true }

        fun show(context: Context, accountId: String, serverUrl: String, push: PushPayload) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.push_channel), NotificationManager.IMPORTANCE_DEFAULT))
            // What the app has a screen for opens there (on this account); anything else on the account's website.
            val screen = appScreen(push.url, push.n?.type)
            val open = if (screen != null) Intent(context, app.anvilfit.android.MainActivity::class.java)
                .putExtra(app.anvilfit.android.MainActivity.EXTRA_OPEN, "$screen:$accountId").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                else Intent(Intent.ACTION_VIEW, (serverUrl.trimEnd('/') + "/" + push.url.trimStart('/')).toUri())
            val tag = "$accountId:${push.tag ?: push.body}"
            val pi = PendingIntent.getActivity(context, tag.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(push.title)
                .setContentText(push.n?.let { pushText(context, it) } ?: app.anvilfit.core.text.CoachText.plainText(push.body))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            // Same tag = same bell item: replace rather than stack.
            runCatching { nm.notify(tag, 0, n) }
        }
    }
}

/** The app screen a push opens (a MainActivity route prefix), from the website link it carries; null: open the website. */
internal fun appScreen(url: String, type: String?): String? {
    val page = url.removePrefix("#/").substringBefore('?').substringBefore('/')
    return when {
        page in APP_SCREENS -> page
        page == "meal-plans" -> "plans"
        type == "task" -> "tasks"
        else -> null
    }
}

/** Screens a notification may open, as MainActivity routes "<screen>:<account id>". */
internal val APP_SCREENS = setOf("messages", "schedule", "records", "workouts", "tasks", "food", "plans", "groups")

/** A push in the phone's language, like the website's bell; null for a type the app doesn't know (the server's English is used). */
internal fun pushText(context: Context, n: app.anvilfit.android.net.PushFacts): String? {
    val r = context.resources
    val actor = n.actor ?: r.getString(R.string.notify_someone)
    val member = n.member ?: r.getString(R.string.notify_someone)
    val entry = r.getString(ENTRY_WORDS[n.kind] ?: R.string.notify_entry_other)
    val what = r.getString(THING_WORDS[n.kind] ?: R.string.notify_thing_other)
    return when (n.type) {
        "comment" -> if (n.kind == "message") r.getString(R.string.notify_message, actor)
            else r.getString(if (n.mine) R.string.notify_comment_yours else if (n.own) R.string.notify_comment_theirs else R.string.notify_comment_members, actor, entry, member)
        "reaction" -> r.getString(if (n.mine) R.string.notify_reaction_yours else if (n.own) R.string.notify_reaction_comment_theirs else R.string.notify_reaction_comment_members, actor, entry, member)
        "coach_entry" -> r.getString(if (n.kind == "body_measurement") R.string.notify_coach_check_in else R.string.notify_coach_added, actor, what)
        "member_entry" -> when (n.kind) {
            "body_measurement" -> r.getString(R.string.notify_member_check_in, member, what)
            "mood" -> r.getString(R.string.notify_member_mood, member)
            else -> r.getString(R.string.notify_member_logged, member, what)
        }
        "task" -> r.getString(R.string.notify_task, actor)
        "task_done" -> r.getString(R.string.notify_task_done, member)
        "announcement" -> r.getString(R.string.notify_announcement, actor)
        "group_chat" -> n.group?.let { r.getString(R.string.notify_chat_in, actor, it) } ?: r.getString(R.string.notify_chat, actor)
        "report" -> r.getString(R.string.notify_report)
        "record" -> if (n.mine) r.getString(R.string.notify_record_yours) else r.getString(R.string.notify_record_member, member)
        "booking" -> r.getString(when (n.kind) {
            "booked" -> R.string.notify_booking_booked; "unbooked" -> R.string.notify_booking_unbooked
            "session_cancelled" -> R.string.notify_booking_session_cancelled; "session_moved" -> R.string.notify_booking_session_moved
            "booking_removed" -> R.string.notify_booking_removed; else -> R.string.notify_booking_other
        }, actor)
        "test" -> r.getString(R.string.notify_push_test)
        else -> null
    }
}

/** What a notification is about, as a noun ("comment on your workout"). */
private val ENTRY_WORDS = mapOf(
    "exercise_session" to R.string.notify_entry_exercise_session, "nutrition" to R.string.notify_entry_nutrition,
    "sleep_session" to R.string.notify_entry_sleep_session, "task" to R.string.notify_entry_task, "day" to R.string.notify_entry_day,
    "mood" to R.string.notify_entry_mood, "fast" to R.string.notify_entry_fast,
)

/** What was added or logged ("added a meal plan for you"). */
private val THING_WORDS = mapOf(
    "exercise_session" to R.string.notify_thing_exercise_session, "nutrition" to R.string.notify_thing_nutrition,
    "body_measurement" to R.string.notify_thing_body_measurement, "mood" to R.string.notify_thing_mood,
    "progress_photo" to R.string.notify_thing_progress_photo, "meal_plan" to R.string.notify_thing_meal_plan,
    "workout_plan" to R.string.notify_thing_workout_plan, "program" to R.string.notify_thing_program,
)
