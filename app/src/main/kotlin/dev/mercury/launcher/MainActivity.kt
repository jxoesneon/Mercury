package dev.mercury.launcher

import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.mercury.launcher.core.index.AlphabeticalIndexEngine
import dev.mercury.launcher.core.search.SearchDocument
import dev.mercury.launcher.core.search.SearchDocumentKind
import dev.mercury.launcher.core.search.UniversalSearchEngine
import dev.mercury.launcher.core.search.UtilityAndBangParser
import dev.mercury.launcher.platform.android.AndroidRoleAndCatalogAdapter
import dev.mercury.launcher.ui.MercuryHomeScreen
import dev.mercury.launcher.ui.MercuryHomeUiState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var catalogAdapter: AndroidRoleAndCatalogAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        catalogAdapter = AndroidRoleAndCatalogAdapter(applicationContext)
        catalogAdapter.refreshCatalog()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val apps by catalogAdapter.apps.collectAsState(initial = emptyList())
                var query by remember { mutableStateOf("") }
                var activeFolderId by remember { mutableStateOf<String?>(null) }

                val appsById = remember(apps) { apps.associateBy { it.key.toCanonicalId() } }
                val searchDocs = remember(apps) {
                    apps.map { app ->
                        SearchDocument(
                            id = app.key.toCanonicalId(),
                            title = app.label,
                            subtitle = app.key.packageName,
                            kind = SearchDocumentKind.APP,
                            usageWeight = app.launchCount,
                        )
                    }
                }
                val sections = remember(apps) { AlphabeticalIndexEngine.buildSections(apps) }
                val searchResults = remember(searchDocs, query) {
                    if (query.isBlank()) {
                        emptyList()
                    } else {
                        UniversalSearchEngine.search(query, searchDocs).mapNotNull { appsById[it.document.id] }
                    }
                }
                val utilityResult = remember(query) { UtilityAndBangParser.evaluate(query) }
                val now = remember { Date() }
                val clockLabel = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(now) }
                val dateLabel = remember(now) { SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(now) }

                MercuryHomeScreen(
                    state = MercuryHomeUiState(
                        clockLabel = clockLabel,
                        dateAndWeatherLabel = dateLabel,
                        favorites = apps.take(8),
                        sections = sections,
                        searchQuery = query,
                        searchResults = searchResults,
                        utilityResult = utilityResult,
                        activeFolderId = activeFolderId,
                    ),
                    onLaunchApp = { key ->
                        lifecycleScope.launch { catalogAdapter.launchApp(key) }
                    },
                    onLaunchCanonicalId = { id ->
                        appsById[id]?.let { app ->
                            lifecycleScope.launch { catalogAdapter.launchApp(app.key) }
                        }
                    },
                    onSearchQueryChange = { query = it },
                    onSelectBucket = { /* Smooth scroll anchor handled by host list state */ },
                    onToggleFolder = { activeFolderId = it },
                )
            }
        }
    }
}

class MercuryNotificationListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Bridged into AndroidNotificationAdapter in active session
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // Bridged into AndroidNotificationAdapter in active session
    }
}
