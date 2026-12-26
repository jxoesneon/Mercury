package dev.mercury.launcher.platform.android

import android.content.Context
import android.content.pm.LauncherApps

/**
 * Platform support for the ConfirmPinShortcut flow.
 *
 * NOTE: the framework class carried by `LauncherApps.EXTRA_PIN_ITEM_REQUEST`
 * is [LauncherApps.PinItemRequest] — there is no `PinShortcutRequest` type in
 * the SDK. PinItemRequest covers both shortcuts and app widgets; this helper
 * only extracts the shortcut payload.
 *
 * Everything is defensive: binder/framework quirks degrade to "unsupported"
 * or null extraction instead of crashing the launcher.
 */
class PinShortcutSupport(
    private val context: Context,
    private val launcherApps: LauncherApps? = context.getSystemService(LauncherApps::class.java),
) {
    /**
     * Extracted display data for one pin request. [label] falls back to the
     * short label, then the package name, so it is never blank when extraction
     * succeeds.
     */
    data class PinShortcutInfo(
        val packageName: String,
        val shortcutId: String,
        val label: String,
    )

    /**
     * True when the launcher may pin shortcuts on the home surface. This maps
     * to [LauncherApps.hasShortcutHostPermission], which the platform grants
     * only to the default home app — so the role check is implicit. False on
     * any failure (service missing, binder error).
     */
    fun supportsPinShortcuts(): Boolean = runCatching {
        launcherApps?.hasShortcutHostPermission()
    }.getOrNull() ?: false

    /**
     * Extracts [PinShortcutInfo] from a pin request. Returns null when the
     * request is null, carries no shortcut payload (widget requests return
     * null from [LauncherApps.PinItemRequest.getShortcutInfo]), is already
     * consumed, or the parcel/binder is malformed.
     */
    fun describe(request: LauncherApps.PinItemRequest?): PinShortcutInfo? {
        if (request == null) return null
        val info = runCatching { request.shortcutInfo }.getOrNull() ?: return null
        val packageName = runCatching { info.`package` }.getOrNull()
            ?: return null
        val id = runCatching { info.id }.getOrNull() ?: return null
        if (packageName.isBlank() || id.isBlank()) return null
        val label = runCatching {
            (info.longLabel ?: info.shortLabel)?.toString()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: packageName
        return PinShortcutInfo(
            packageName = packageName,
            shortcutId = id,
            label = label,
        )
    }

    /**
     * Accepts the pin request, completing the ConfirmPinShortcut flow.
     * Returns false when the request is invalid/already consumed or the
     * platform refuses (e.g. the launcher lost the home role mid-flow).
     */
    fun acceptPinRequest(request: LauncherApps.PinItemRequest?): Boolean {
        if (request == null) return false
        if (!runCatching { request.isValid }.getOrDefault(false)) return false
        return runCatching {
            request.accept()
            true
        }.getOrDefault(false)
    }
}
