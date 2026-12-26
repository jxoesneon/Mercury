package dev.mercury.launcher.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.mercury.launcher.MercuryApplication

/**
 * Receives the exempted system broadcasts that should invalidate launcher state:
 * package changes (install/uninstall/update/disable), work/private profile availability
 * and locale changes. All are protected broadcasts only the system can send, so the
 * receiver is non-exported.
 */
class SystemStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val runtime = (context.applicationContext as? MercuryApplication)?.runtime ?: return
        // No heavy work runs synchronously here: catalog refreshes are handed to
        // the runtime's debounced off-main pipeline (requestCatalogRefresh), and
        // everything else is a cheap state poke. No goAsync needed — no blocking.
        when (intent.action) {
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_REPLACED,
            Intent.ACTION_PACKAGE_CHANGED,
            -> {
                // Package-scoped events invalidate the icon cache for that
                // package (evictPackage contract, platform lane) in addition
                // to the debounced catalog refresh.
                val pkg = intent.data?.schemeSpecificPart.orEmpty()
                if (pkg.isNotEmpty()) {
                    runtime.evictIconCacheForPackage(pkg)
                } else {
                    runtime.requestCatalogRefresh()
                }
            }

            Intent.ACTION_LOCALE_CHANGED,
            -> runtime.requestCatalogRefresh()

            ACTION_PROFILE_AVAILABLE,
            ACTION_PROFILE_UNAVAILABLE,
            Intent.ACTION_MANAGED_PROFILE_AVAILABLE,
            Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE,
            -> {
                runtime.profileController.refreshProfileStates()
                runtime.requestCatalogRefresh()
            }

            // Inexact digest-flush alarm armed by MercuryRuntime's snapshot
            // collector; fires whether or not a new notification arrived.
            ACTION_DIGEST_FLUSH -> runtime.notificationBridge.flushDigestIfDue()
        }
    }

    companion object {
        /** `Intent.ACTION_PROFILE_AVAILABLE` (API 35) — literal keeps minSdk 29 safe. */
        private const val ACTION_PROFILE_AVAILABLE = "android.intent.action.PROFILE_AVAILABLE"
        private const val ACTION_PROFILE_UNAVAILABLE = "android.intent.action.PROFILE_UNAVAILABLE"

        /** Internal alarm action that flushes the due notification digest. */
        const val ACTION_DIGEST_FLUSH = "dev.mercury.launcher.action.DIGEST_FLUSH"
    }
}
