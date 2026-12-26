package dev.mercury.launcher

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.BundleCompat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mercury.launcher.runtime.AppWidgetCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Internal host-side widget picker flow (@MER-OS-01):
 * in-app provider list → optional `APPWIDGET_BIND` → optional `APPWIDGET_CONFIGURE` →
 * persist a `WidgetSlot` via [AppWidgetCoordinator]. Cancelling any step discards the
 * allocated widget id. Not exported; launch with an explicit intent.
 */
class WidgetPickActivity : ComponentActivity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var provider: ComponentName? = null
    private var picked by mutableStateOf(false)
    private var registered = false

    /** When set, the picked widget binds into this folder instead of home. */
    private var folderId: String? = null

    private lateinit var coordinator: AppWidgetCoordinator
    private val appWidgetManager by lazy { AppWidgetManager.getInstance(this) }

    private val bindLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) configureOrFinish() else abort()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as? MercuryApplication
        if (app == null) {
            finish()
            return
        }
        coordinator = app.runtime.widgetCoordinator
        folderId = intent.getStringExtra(EXTRA_FOLDER_ID)
        if (savedInstanceState != null) {
            widgetId = savedInstanceState.getInt(STATE_WIDGET_ID, widgetId)
            picked = savedInstanceState.getBoolean(STATE_PICKED)
            provider = BundleCompat.getParcelable(
                savedInstanceState, STATE_PROVIDER, ComponentName::class.java,
            )
        } else {
            widgetId = runCatching { coordinator.allocateWidgetId() }
                .getOrDefault(AppWidgetManager.INVALID_APPWIDGET_ID)
        }
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            Toast.makeText(this, R.string.widget_pick_failed, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                var providers by remember { mutableStateOf<List<WidgetChoice>?>(null) }
                LaunchedEffect(Unit) { providers = withContext(Dispatchers.IO) { loadChoices() } }
                if (!picked) {
                    AlertDialog(
                        onDismissRequest = ::abort,
                        title = { Text(getString(R.string.widget_picker_label)) },
                        text = { WidgetChoiceList(providers) },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = ::abort) { Text(getString(android.R.string.cancel)) }
                        },
                    )
                }
            }
        }
    }

    @Composable
    private fun WidgetChoiceList(choices: List<WidgetChoice>?) {
        if (choices == null) {
            CircularProgressIndicator()
        } else if (choices.isEmpty()) {
            Text(getString(R.string.widget_picker_empty))
        } else {
            LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                items(choices, key = { it.provider.flattenToString() }) { choice ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                picked = true
                                provider = choice.provider
                                bindIfNeeded()
                            }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(choice.label, style = MaterialTheme.typography.bodyLarge)
                        Text(choice.appLabel, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    private fun loadChoices(): List<WidgetChoice> = runCatching {
        appWidgetManager.installedProviders
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .map { info ->
                val packageName = info.provider.packageName
                WidgetChoice(
                    provider = info.provider,
                    label = info.loadLabel(packageManager) ?: info.provider.shortClassName,
                    appLabel = runCatching {
                        packageManager.getApplicationLabel(
                            packageManager.getApplicationInfo(packageName, 0),
                        ).toString()
                    }.getOrDefault(packageName),
                )
            }
            .sortedWith(compareBy({ it.appLabel.lowercase() }, { it.label.lowercase() }))
    }.getOrDefault(emptyList())

    private data class WidgetChoice(
        val provider: ComponentName,
        val label: String,
        val appLabel: String,
    )

    private fun bindIfNeeded() {
        val target = provider ?: return abort()
        val allowed = runCatching {
            appWidgetManager.bindAppWidgetIdIfAllowed(widgetId, target)
        }.getOrDefault(false)
        if (allowed) {
            configureOrFinish()
        } else {
            // ACTION_APPWIDGET_BIND has no handler on some ROMs (no system
            // bind activity); an unguarded launch crashes with
            // ActivityNotFoundException, so fail the pick cleanly instead.
            val bindIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, target)
            val launched = runCatching { bindLauncher.launch(bindIntent) }.isSuccess
            if (!launched) {
                Toast.makeText(this, R.string.widget_pick_failed, Toast.LENGTH_LONG).show()
                abort()
            }
        }
    }

    private fun configureOrFinish() {
        val info = runCatching { appWidgetManager.getAppWidgetInfo(widgetId) }.getOrNull()
        if (info != null && needsConfiguration(info)) {
            // Goes through the host so non-exported configure screens open too.
            runCatching {
                coordinator.host.startAppWidgetConfigureActivityForResult(
                    this, widgetId, 0, REQUEST_CONFIGURE, null,
                )
            }.onFailure { abort() }
        } else {
            finalizeSlot(info)
        }
    }

    @Deprecated("AppWidgetHost only reports configuration through this callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CONFIGURE) return
        if (resultCode == RESULT_OK) {
            finalizeSlot(runCatching { appWidgetManager.getAppWidgetInfo(widgetId) }.getOrNull())
        } else {
            abort()
        }
    }

    /** Android 12+ widgets may mark setup optional; launchers then place them directly. */
    private fun needsConfiguration(info: AppWidgetProviderInfo): Boolean {
        val optional = AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE or
            AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL
        return info.configure != null && info.widgetFeatures and optional != optional
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_WIDGET_ID, widgetId)
        outState.putBoolean(STATE_PICKED, picked)
        outState.putParcelable(STATE_PROVIDER, provider)
    }

    override fun onDestroy() {
        if (isFinishing && !registered && widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            runCatching { coordinator.discardWidgetId(widgetId) }
        }
        super.onDestroy()
    }

    private fun finalizeSlot(info: AppWidgetProviderInfo?) {
        val component = info?.provider ?: provider
        if (info == null || component == null) {
            abort()
            return
        }
        val targetFolder = folderId
        registered = if (targetFolder != null) {
            // Folder widgets live in the folder's widgetIds, never in the
            // home widget slots; a deleted folder falls back to a home slot.
            coordinator.registerFolderWidget(targetFolder, widgetId) ||
                runCatching {
                    coordinator.registerSlot(
                        appWidgetId = widgetId,
                        providerComponent = component.flattenToShortString(),
                        minWidthDp = (info.minWidth / resources.displayMetrics.density).toInt(),
                        minHeightDp = (info.minHeight / resources.displayMetrics.density).toInt(),
                    )
                }.isSuccess
        } else {
            runCatching {
                val density = resources.displayMetrics.density
                coordinator.registerSlot(
                    appWidgetId = widgetId,
                    providerComponent = component.flattenToShortString(),
                    minWidthDp = (info.minWidth / density).toInt(),
                    minHeightDp = (info.minHeight / density).toInt(),
                )
            }.isSuccess
        }
        if (!registered) {
            abort()
            return
        }
        Toast.makeText(this, R.string.widget_added, Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    /** The allocated id is released in [onDestroy]. */
    private fun abort() {
        setResult(RESULT_CANCELED)
        finish()
    }

    companion object {
        private const val REQUEST_CONFIGURE = 0x57
        private const val STATE_WIDGET_ID = "widget_id"
        private const val STATE_PICKED = "picked"
        private const val STATE_PROVIDER = "provider"

        /** Optional folder id; the widget binds into that folder's widgetIds. */
        const val EXTRA_FOLDER_ID = "dev.mercury.launcher.extra.FOLDER_ID"
    }
}
