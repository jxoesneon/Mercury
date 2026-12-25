package dev.mercury.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * Minimal opt-in accessibility service used only to invoke
 * [AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN] (e.g. from a home-screen gesture).
 *
 * It observes no window content, reads no node trees and performs no gestures. The
 * service is inert unless the user explicitly enables it in Accessibility settings —
 * nothing here is an accessibility tool by default.
 */
class MercuryLockScreenAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: lock-screen only, no content inspection.
    }

    override fun onInterrupt() {
        // Intentionally empty.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: MercuryLockScreenAccessibilityService? = null

        /** True only while the user has explicitly enabled the service. */
        val isEnabled: Boolean get() = instance != null

        /** Lock the screen if the service is enabled and the action is supported. */
        fun tryLockScreen(): Boolean {
            val service = instance ?: return false
            return runCatching {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            }.getOrDefault(false)
        }
    }
}
