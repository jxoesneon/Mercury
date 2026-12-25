package dev.mercury.launcher.runtime

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.Context
import android.view.View
import dev.mercury.launcher.domain.model.WidgetSlot
import dev.mercury.launcher.platform.android.CrashGuardedWidgetHostAdapter
import kotlinx.coroutines.flow.StateFlow

/**
 * App-local widget host coordinator (@MER-OS-01). Wraps a crash-guarded
 * [AppWidgetHost] and persists the bound widget list into [LauncherStateStore].
 * The pick/bind/configure Intent flow lives in `WidgetPickActivity`.
 */
class AppWidgetCoordinator(
    private val context: Context,
    private val store: LauncherStateStore,
    hostId: Int = DEFAULT_HOST_ID,
) {

    val host: AppWidgetHost = AppWidgetHost(context.applicationContext, hostId)
    val hostAdapter = CrashGuardedWidgetHostAdapter(host)

    val slots: StateFlow<List<WidgetSlot>> = store.widgetSlots

    fun startListening() {
        hostAdapter.startListening()
    }

    fun stopListening() {
        hostAdapter.stopListening()
    }

    fun allocateWidgetId(): Int = hostAdapter.allocateWidgetId()

    fun discardWidgetId(appWidgetId: Int) {
        hostAdapter.deleteWidgetId(appWidgetId)
    }

    fun registerSlot(appWidgetId: Int, providerComponent: String, minWidthDp: Int, minHeightDp: Int) {
        if (appWidgetId < 0 || providerComponent.isBlank()) return
        store.addWidgetSlot(
            WidgetSlot(
                appWidgetId = appWidgetId,
                providerComponent = providerComponent,
                minWidthDp = minWidthDp.coerceAtLeast(1),
                minHeightDp = minHeightDp.coerceAtLeast(1),
            ),
        )
    }

    /**
     * Binds [appWidgetId] into [folderId]'s `widgetIds` instead of the home
     * widget slots, so folder widgets render only inside the expanded folder.
     * Returns false when the folder no longer exists.
     */
    fun registerFolderWidget(folderId: String, appWidgetId: Int): Boolean {
        if (appWidgetId < 0) return false
        val folder = store.folders.value.firstOrNull { it.id == folderId }
            ?: return false
        if (appWidgetId in folder.widgetIds) return true
        store.upsertFolder(folder.copy(widgetIds = folder.widgetIds + appWidgetId))
        return true
    }

    /** Frees ids left behind by abandoned setups or restored-over state. */
    fun releaseUnusedWidgetIds() {
        val used = store.widgetSlots.value.mapTo(HashSet()) { it.appWidgetId }
        store.folders.value.forEach { used += it.widgetIds }
        runCatching { host.appWidgetIds.filterNot { it in used }.forEach(::discardWidgetId) }
    }

    /** Host view for a bound slot; null when the provider info is unavailable. */
    fun createHostView(appWidgetId: Int): View? = runCatching {
        val info = AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId) ?: return null
        host.createView(context.applicationContext, appWidgetId, info)
    }.getOrNull()

    fun removeSlot(appWidgetId: Int) {
        store.removeWidgetSlot(appWidgetId)
        store.folders.value.filter { appWidgetId in it.widgetIds }.forEach {
            store.upsertFolder(it.copy(widgetIds = it.widgetIds - appWidgetId))
        }
        hostAdapter.deleteWidgetId(appWidgetId)
    }

    companion object {
        const val DEFAULT_HOST_ID = 0x4D57 // "MW"
    }
}
