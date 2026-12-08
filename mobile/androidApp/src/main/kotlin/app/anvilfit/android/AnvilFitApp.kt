// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import android.app.Application
import app.anvilfit.android.data.AccountStore
import app.anvilfit.android.data.LocalDb
import app.anvilfit.android.hc.HcReader
import app.anvilfit.android.sync.SyncEngine
import app.anvilfit.android.sync.SyncWorker

class AnvilFitApp : Application() {
    lateinit var accounts: AccountStore; private set
    lateinit var db: LocalDb; private set
    lateinit var hc: HcReader; private set
    lateinit var engine: SyncEngine; private set
    lateinit var writer: app.anvilfit.android.hc.HcWriter; private set
    /** For work that outlives a screen or a push callback (subscribing, unsubscribing). */
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        accounts = AccountStore(this)
        db = LocalDb(this)
        hc = HcReader(this)
        writer = app.anvilfit.android.hc.HcWriter(this, db, accounts)
        engine = SyncEngine(this, accounts, db, hc, writer)
        SyncWorker.schedule(this)
    }
}
