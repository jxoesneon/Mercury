package dev.mercury.launcher

import android.app.Application
import dev.mercury.launcher.runtime.MercuryRuntime

/**
 * Composition-root holder. Created before any activity/service/receiver, so
 * [MercuryNotificationListenerService], [receivers.SystemStateReceiver],
 * [BackupTransferActivity] and [WidgetPickActivity] can all reach the same runtime.
 */
class MercuryApplication : Application() {

    lateinit var runtime: MercuryRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = MercuryRuntime(this)
        runtime.refreshCatalogAsync()
    }
}
