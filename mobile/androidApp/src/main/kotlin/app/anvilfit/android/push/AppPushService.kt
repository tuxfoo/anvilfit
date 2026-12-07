// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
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
            // Opens the page on the account's website (the app has no screen for threads yet).
            val open = Intent(Intent.ACTION_VIEW, Uri.parse(serverUrl.trimEnd('/') + "/" + push.url.trimStart('/')))
            val tag = "$accountId:${push.tag ?: push.body}"
            val pi = PendingIntent.getActivity(context, tag.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(push.title)
                .setContentText(push.body)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            // Same tag = same bell item: replace rather than stack.
            runCatching { nm.notify(tag, 0, n) }
        }
    }
}
