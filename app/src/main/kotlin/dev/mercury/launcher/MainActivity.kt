package dev.mercury.launcher

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import dev.mercury.launcher.core.index.HomeProjectionEngine
import dev.mercury.launcher.core.physics.HapticCadenceEngine
import dev.mercury.launcher.core.physics.HapticPulse
import dev.mercury.launcher.core.search.SearchDocument
import dev.mercury.launcher.core.search.SearchDocumentKind
import dev.mercury.launcher.core.search.UniversalSearchEngine
import dev.mercury.launcher.core.search.UtilityAndBangParser
import dev.mercury.launcher.core.wellbeing.LaunchGateDecision
import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.PopupFolder
import dev.mercury.launcher.core.profiles.PrivateSpacePolicy
import dev.mercury.launcher.core.search.DefaultBangCatalog
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.platform.android.InstalledIconPack
import dev.mercury.launcher.platform.android.LauncherAppsCatalogAdapter
import dev.mercury.launcher.platform.android.LocalSearchDocument
import dev.mercury.launcher.platform.android.LocalSearchKind
import dev.mercury.launcher.platform.android.hasRuntimePermissions
import dev.mercury.launcher.platform.android.queryInstalledIconPacks
import dev.mercury.launcher.runtime.HomeListOps
import dev.mercury.launcher.runtime.MercuryRuntime
import dev.mercury.launcher.runtime.ProfileStateController
import dev.mercury.launcher.runtime.SystemPermissionGate
import dev.mercury.launcher.core.search.UtilityResult
import dev.mercury.launcher.ui.AppAction
import dev.mercury.launcher.ui.FolderAction
import dev.mercury.launcher.ui.FolderMemberAction
import dev.mercury.launcher.domain.theme.ThemeEngine
import dev.mercury.launcher.ui.MercuryHomeScreen
import dev.mercury.launcher.ui.UiTheme
import dev.mercury.launcher.ui.MercuryHomeUiState
import dev.mercury.launcher.ui.MercurySearchProvider
import dev.mercury.launcher.ui.MercurySearchResult
import dev.mercury.launcher.ui.MercurySearchResultKind
import dev.mercury.launcher.pluginsdk.PluginBridgeContract
import dev.mercury.launcher.ui.MercurySearchRow
import dev.mercury.launcher.ui.ProfileRowLabels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var runtime: MercuryRuntime
    private lateinit var catalogAdapter: LauncherAppsCatalogAdapter

    /** UI-facing snapshot of secondary (work) profile quiet state. */
    private data class SecondaryProfileUiState(
        val hasWorkProfile: Boolean = false,
        val workPaused: Boolean = false,
    )
    private val secondaryProfileUiState = mutableStateOf(SecondaryProfileUiState())

    /** Bumped on resume so permission-gated UI re-evaluates after settings trips. */
    private val resumeTick = mutableIntStateOf(0)

    /** Re-reads profile descriptors; quiet-mode flips update the home rows. */
    private fun refreshSecondaryProfileState() {
        val descriptors = runCatching { catalogAdapter.profileDescriptors() }
            .getOrDefault(emptyList())
        val work = descriptors.filter { it.type == ProfileType.WORK }
        secondaryProfileUiState.value = SecondaryProfileUiState(
            hasWorkProfile = work.isNotEmpty(),
            workPaused = work.any { it.isQuietMode },
        )
    }

    private fun requestProfileQuietMode(profileType: ProfileType, quiet: Boolean) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { catalogAdapter.setQuietMode(profileType, quiet) }
            }
            // Quiet mode changes which profiles the catalog exposes; refresh
            // both the app list and the private-space state before recomputing
            // the row labels.
            runtime.refreshSystemState()
            refreshSecondaryProfileState()
        }
    }

    /** Private-space row: locked == quiet mode on, so unlock requests quiet=false. */
    private fun togglePrivateSpace() {
        val locked = runtime.profileController.privateSpace.value.isLocked
        requestProfileQuietMode(ProfileType.PRIVATE, !locked)
    }

    /** Work-profile row: paused == quiet mode on, so resume requests quiet=false. */
    private fun toggleWorkProfile() {
        requestProfileQuietMode(
            ProfileType.WORK,
            !secondaryProfileUiState.value.workPaused,
        )
    }

    /**
     * Long-press on the search glyph: prefer ACTION_VOICE_COMMAND (API 31+),
     * fall back to ACTION_ASSIST, and toast when nothing can handle either.
     */
    private fun launchAssistant() {
        val actions = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Intent.ACTION_VOICE_COMMAND)
            }
            add(Intent.ACTION_ASSIST)
        }
        val launched = actions.any { action ->
            runCatching {
                val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (packageManager.resolveActivity(intent, 0) != null) {
                    startActivity(intent)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        }
        if (!launched) {
            toast(getString(R.string.home_assistant_unavailable))
        }
    }

    /**
     * Archived app tapped: hands the request to the package installer
     * (API 35+) with progress toasts; the actual reinstall lands via
     * PACKAGE_ADDED, after which the next catalog refresh clears the marker.
     */
    private fun requestUnarchive(app: AppEntry) {
        toast(getString(R.string.home_unarchive_started))
        lifecycleScope.launch {
            val accepted = runCatching { catalogAdapter.requestUnarchive(app.key) }
                .getOrDefault(false)
            runtime.refreshCatalogAsync()
            toast(
                getString(
                    if (accepted) {
                        R.string.home_unarchive_accepted
                    } else {
                        R.string.home_unarchive_failed
                    },
                ),
            )
        }
    }
    private val hapticCadence = HapticCadenceEngine()

    // Transient home UI state is held at activity level (as MutableState) so
    // onNewIntent and the back handler can reset it; the composition delegates
    // to these same states.
    private val homeQueryState = mutableStateOf("")
    private val homeFolderState = mutableStateOf<String?>(null)
    private var homeListState: LazyListState? = null
    private val homeResetTick = mutableIntStateOf(0)

    /** Pending strict-delay countdown; the dialog owns the launch on completion. */
    private val strictCountdown = mutableStateOf<StrictCountdown?>(null)

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Digest posting degrades gracefully when denied. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        runtime = (application as MercuryApplication).runtime
        catalogAdapter = runtime.catalogAdapter
        runtime.requestCatalogRefresh()
        refreshSecondaryProfileState()

        requestNotificationPermissionIfNeeded()
        runtime.digestNotifier.ensureChannel()
        runtime.widgetCoordinator.releaseUnusedWidgetIds()

        setContent {
            val themePref by runtime.store.themePreference.collectAsState()
            val themeWallpaperPalette by runtime.wallpaperManager.palette.collectAsState(initial = null)
            val systemDark = isSystemInDarkTheme()
            val uiTheme = remember(themePref, themeWallpaperPalette, systemDark) {
                val r = ThemeEngine.resolve(themePref, themeWallpaperPalette, systemDark)
                UiTheme(
                    background = r.background,
                    surface = r.surface,
                    surfaceVariant = r.surfaceVariant,
                    accent = r.accent,
                    onAccent = r.onAccent,
                    accentContainer = r.accentContainer,
                    onAccentContainer = r.onAccentContainer,
                    textPrimary = r.textPrimary,
                    textSecondary = r.textSecondary,
                    scrim = r.scrim,
                    error = r.error,
                    warn = r.warning,
                    ok = r.success,
                    isDark = r.isDark,
                )
            }
            val baseScheme = if (uiTheme.isDark) darkColorScheme() else lightColorScheme()
            val themedScheme = remember(baseScheme, uiTheme) {
                baseScheme.copy(
                    primary = androidx.compose.ui.graphics.Color(uiTheme.accent),
                    onPrimary = androidx.compose.ui.graphics.Color(uiTheme.onAccent),
                    primaryContainer = androidx.compose.ui.graphics.Color(uiTheme.accentContainer),
                    onPrimaryContainer = androidx.compose.ui.graphics.Color(uiTheme.onAccentContainer),
                    background = androidx.compose.ui.graphics.Color(uiTheme.background),
                    surface = androidx.compose.ui.graphics.Color(uiTheme.surface),
                    surfaceVariant = androidx.compose.ui.graphics.Color(uiTheme.surfaceVariant),
                    onSurface = androidx.compose.ui.graphics.Color(uiTheme.textPrimary),
                    onSurfaceVariant = androidx.compose.ui.graphics.Color(uiTheme.textSecondary),
                    error = androidx.compose.ui.graphics.Color(uiTheme.error),
                    surfaceContainer = androidx.compose.ui.graphics.Color(uiTheme.surface),
                    surfaceContainerHigh = androidx.compose.ui.graphics.Color(uiTheme.surface),
                    surfaceContainerHighest = androidx.compose.ui.graphics.Color(uiTheme.surfaceVariant),
                    outline = androidx.compose.ui.graphics.Color(uiTheme.surfaceVariant),
                    outlineVariant = androidx.compose.ui.graphics.Color(uiTheme.surfaceVariant),
                )
            }
            MaterialTheme(colorScheme = themedScheme) {
                val apps by catalogAdapter.apps.collectAsState(initial = emptyList())
                val catalogTick by catalogAdapter.catalogRevision.collectAsState(initial = 0L)
                LaunchedEffect(catalogTick) {
                    if (catalogTick > 0) refreshSecondaryProfileState()
                }
                // Backups export the posture the device was actually in.
                val activePosture by runtime.profileController.posture.collectAsState()
                LaunchedEffect(activePosture) {
                    runtime.store.setCurrentPosture(activePosture)
                }
                val storedFavorites by runtime.store.favorites.collectAsState()
                val hiddenIds by runtime.store.hiddenIds.collectAsState()
                val renames by runtime.store.renames.collectAsState()
                val folders by runtime.store.folders.collectAsState()
                val handedness by runtime.store.handedness.collectAsState()
                val launchStats by runtime.store.launchStats.collectAsState()
                val customBangs by runtime.store.searchBangs.collectAsState()
                val widgetSlots by runtime.widgetCoordinator.slots.collectAsState()
                val triage by runtime.notificationBridge.snapshot.collectAsState()
                val previewsByProfileKey by runtime.notificationBridge.previewsByProfileKey.collectAsState()
                val badgesByProfileKey by runtime.notificationBridge.badgesByProfileKey.collectAsState()
                val triageRules by runtime.store.triageRules.collectAsState()
                val profileLayout by runtime.profileController.layout.collectAsState()
                val privateSpace by runtime.profileController.privateSpace.collectAsState()
                val secondaryProfiles by secondaryProfileUiState
                val wallpaperPalette by runtime.wallpaperManager.palette
                    .collectAsState(initial = null)
                val appIcons by runtime.iconBitmaps.collectAsState()
                val currencyRates by runtime.store.currencyRates.collectAsState()
                val glanceAccessories by runtime.glanceAccessories.collectAsState()
                val showLaunchMetadata by runtime.store.showLaunchMetadata.collectAsState()
                val pluginWeather by runtime.pluginController.weather.collectAsState()
                val mediaControl by runtime.mediaControls.collectAsState()
                val pinnedShortcuts by runtime.store.pinnedShortcuts.collectAsState()
                val fontDownloadState by runtime.fontManager.downloadState(themePref.fontId)
                    .collectAsState()
                val clockTypeface by produceState<android.graphics.Typeface?>(
                    null, themePref.fontId, fontDownloadState,
                ) {
                    value = runtime.fontManager.resolve(this@MainActivity, themePref.fontId)
                }


                var query by homeQueryState
                var extraDocs by remember { mutableStateOf<Map<String, LocalSearchDocument>>(emptyMap()) }
                var pluginResults by remember {
                    mutableStateOf<List<MercurySearchResult>>(emptyList())
                }
                var iconPickerApp by remember { mutableStateOf<AppEntry?>(null) }
                var popupApp by remember { mutableStateOf<AppEntry?>(null) }
                var popupShortcuts by remember {
                    mutableStateOf<List<LocalSearchDocument>>(emptyList())
                }
                var popupShortcutsLoading by remember { mutableStateOf(false) }
                var popupDefaultLauncher by remember { mutableStateOf(true) }
                val listState = rememberLazyListState().also { homeListState = it }
                val searchFocusRequester = remember { FocusRequester() }
                val keyboardController = LocalSoftwareKeyboardController.current
                val widgetViews = remember(widgetSlots, resumeTick.intValue, catalogTick) {
                    widgetSlots.mapNotNull { slot ->
                        runtime.widgetCoordinator.createHostView(slot.appWidgetId)
                            ?.let { slot.appWidgetId to it }
                    }.toMap()
                }
                // Widgets bound inside folders render only in the expanded
                // folder view; they are deliberately absent from widgetViews.
                val folderWidgetViews = remember(folders, resumeTick.intValue, catalogTick) {
                    folders.flatMap { it.widgetIds }.distinct().mapNotNull { id ->
                        runtime.widgetCoordinator.createHostView(id)
                            ?.let { id to it }
                    }.toMap()
                }
                var activeFolderId by homeFolderState
                var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
                val haptic = LocalHapticFeedback.current

                LaunchedEffect(Unit) {
                    while (isActive) {
                        delay(CLOCK_REFRESH_MS)
                        nowMs = System.currentTimeMillis()
                    }
                }

                // Foldable posture tracking (best-effort; absent on plain phones).
                LaunchedEffect(Unit) {
                    runCatching {
                        WindowInfoTracker.getOrCreate(this@MainActivity)
                            .windowLayoutInfo(this@MainActivity)
                            .collect { info ->
                                val fold = info.displayFeatures
                                    .filterIsInstance<FoldingFeature>()
                                    .firstOrNull()
                                val deskMode = resources.configuration.uiMode and
                                    Configuration.UI_MODE_TYPE_MASK ==
                                    Configuration.UI_MODE_TYPE_DESK
                                val nonDefaultDisplay = runCatching {
                                    display?.displayId != Display.DEFAULT_DISPLAY
                                }.getOrDefault(false)
                                // A hinge on a sub-600dp window means the cover
                                // display; that case wins over the generic
                                // non-default-display desktop mapping.
                                val onCoverDisplay =
                                    fold != null &&
                                        resources.configuration.screenWidthDp < 600
                                val base = ProfileStateController.resolveDevicePosture(
                                    hasHinge = fold != null,
                                    deskMode = deskMode,
                                    nonDefaultDisplay = nonDefaultDisplay,
                                    onCoverDisplay = onCoverDisplay,
                                )
                                runtime.profileController.updatePosture(base, onCoverDisplay)
                            }
                    }
                }

                // Decorate the raw catalog with user state (hidden / renamed / launch stats).
                val decorated = remember(apps, hiddenIds, renames, launchStats) {
                    apps.map { entry ->
                        val canonicalId = entry.key.toCanonicalId()
                        val stat = launchStats[canonicalId]
                        entry.copy(
                            isHidden = entry.isHidden ||
                                canonicalId in hiddenIds ||
                                entry.key.packageName in hiddenIds,
                            customLabel = renames[canonicalId] ?: renames[entry.key.packageName] ?: entry.customLabel,
                            launchCount = stat?.count ?: entry.launchCount,
                            lastLaunchedEpochMs = stat?.lastLaunchedEpochMs ?: entry.lastLaunchedEpochMs,
                        )
                    }
                }

                // PrivateSpacePolicy: while locked, private-profile apps are
                // removed from BOTH the home sections and universal search;
                // unlocked they render in their own trailing section instead
                // of mixing into A-Z.
                val visibleDecorated = remember(decorated, privateSpace) {
                    PrivateSpacePolicy.filterApps(decorated, privateSpace).visibleApps
                }
                val privateApps = remember(visibleDecorated) {
                    visibleDecorated
                        .filter { it.key.profileType == ProfileType.PRIVATE }
                        .sortedBy { it.effectiveLabel.lowercase() }
                }

                val appsById = remember(decorated) { decorated.associateBy { it.key.toCanonicalId() } }
                val appsByPackage = remember(decorated) { decorated.groupBy { it.key.packageName } }

                // Stored ids may be canonical ids, component keys or bare
                // package names (imported backups); resolve each to the
                // canonical id it currently maps to for dedupe/removal.
                val canonicalOfStoredId: (String) -> String? = { id ->
                    appsById[id]?.key?.toCanonicalId()
                        ?: appsByPackage[id]?.firstOrNull()?.key?.toCanonicalId()
                        ?: id
                }

                // Favorites may be stored as canonical ids or bare package names (imports).
                val favoriteIds = profileLayout?.favoriteKeys ?: storedFavorites
                val effectiveHandedness = profileLayout?.handedness ?: handedness
                val normalizedFolders = remember(folders, appsById, appsByPackage) {
                    folders.map { folder ->
                        folder.copy(
                            appKeys = folder.appKeys.mapNotNull { key ->
                                (appsById[key] ?: appsByPackage[key]?.firstOrNull())?.key?.toCanonicalId()
                            },
                        )
                    }
                }
                val projection = remember(decorated, favoriteIds, normalizedFolders, visibleDecorated) {
                    val resolvedFavorites = favoriteIds.mapNotNull { id ->
                        (appsById[id] ?: appsByPackage[id]?.firstOrNull())?.key?.toCanonicalId()
                    }
                    HomeProjectionEngine.project(visibleDecorated, resolvedFavorites, normalizedFolders)
                }
                // Private apps never join the A-Z letter sections; they render
                // under their own "Private" header via state.privateApps.
                val letterSections = remember(projection) {
                    projection.allAppsSections.mapNotNull { section ->
                        val apps = section.apps.filterNot {
                            it.key.profileType == ProfileType.PRIVATE
                        }
                        if (apps.isEmpty()) null else section.copy(apps = apps)
                    }
                }

                val searchDocs = remember(visibleDecorated) {
                    visibleDecorated.filterNot { it.isHidden }.map { app ->
                        SearchDocument(
                            id = app.key.toCanonicalId(),
                            title = app.effectiveLabel,
                            subtitle = app.key.packageName,
                            kind = SearchDocumentKind.APP,
                            usageWeight = app.launchCount,
                        )
                    }
                }
                val appHits = remember(searchDocs, query) {
                    if (query.isBlank()) {
                        emptyList()
                    } else {
                        UniversalSearchEngine.search(query, searchDocs)
                    }
                }
                val bangs = remember(customBangs) { DefaultBangCatalog.mergedWith(customBangs) }
                val utilityResult = remember(query, bangs, currencyRates) {
                    UtilityAndBangParser.evaluate(query, bangs, currencyRates)
                }
                val searchProviders = remember(bangs) {
                    bangs.map { MercurySearchProvider(id = it.trigger, label = it.name, trigger = it.trigger) }
                }

                // Offline non-app sources (contacts / calendar / files /
                // shortcuts). Fail-closed per source; results clear while a
                // ~120 ms debounce keeps the providers quiet while typing.
                LaunchedEffect(query) {
                    extraDocs = emptyMap()
                    pluginResults = emptyList()
                    if (query.isBlank()) return@LaunchedEffect
                    delay(SEARCH_QUERY_DEBOUNCE_MS)
                    val (docs, pluginHits) = withContext(Dispatchers.IO) {
                        val local = runtime.localSearch.query(
                            this@MainActivity,
                            query,
                            limitPerSource = 5,
                        )
                        val plugin = runtime.pluginController.search(query)
                        local to plugin
                    }
                    extraDocs = docs.associateBy { it.id }
                    // Plugin hits merge into the same ranked list; deep links
                    // are re-validated against the bridge contract so a
                    // malicious provider cannot smuggle intent:/file:/js: URIs.
                    pluginResults = pluginHits.map { outcome ->
                        MercurySearchResult(
                            id = "plugin:${outcome.plugin.pluginId}:${outcome.hit.id}",
                            title = outcome.hit.title.ifBlank { outcome.hit.id },
                            subtitle = outcome.hit.subtitle,
                            kind = MercurySearchResultKind.PLUGIN,
                            deepLink = outcome.hit.deepLinkUri.takeIf {
                                PluginBridgeContract.isAllowedDeepLink(
                                    it,
                                    outcome.plugin.packageName,
                                )
                            },
                        )
                    }
                }

                // Merge app hits, offline-source hits and plugin hits into one
                // ranked list: score desc via the engine's own scorer, apps
                // first on ties, stable order inside equal scores.
                val searchRows = remember(appHits, appsById, extraDocs, pluginResults, query) {
                    if (query.isBlank()) {
                        emptyList()
                    } else {
                        val candidates = ArrayList<SearchRowCandidate>(
                            appHits.size + extraDocs.size + pluginResults.size,
                        )
                        appHits.forEach { hit ->
                            appsById[hit.document.id]?.let { app ->
                                candidates += SearchRowCandidate(
                                    score = hit.score,
                                    kindRank = 0,
                                    app = app,
                                    extra = null,
                                )
                            }
                        }
                        extraDocs.values.forEach { doc ->
                            candidates += SearchRowCandidate(
                                score = UniversalSearchEngine.scoreText(query, doc.title),
                                kindRank = 1,
                                app = null,
                                extra = doc.toMercurySearchResult(),
                            )
                        }
                        pluginResults.forEach { result ->
                            candidates += SearchRowCandidate(
                                score = UniversalSearchEngine.scoreText(query, result.title),
                                kindRank = 1,
                                app = null,
                                extra = result,
                            )
                        }
                        candidates
                            .sortedWith(
                                compareByDescending<SearchRowCandidate> { it.score }
                                    .thenBy { it.kindRank },
                            )
                            .map { candidate ->
                                candidate.app?.let { MercurySearchRow.App(it) }
                                    ?: MercurySearchRow.Extra(candidate.extra!!)
                            }
                    }
                }

                // Contacts/calendar sources are fail-closed; while either
                // permission is missing a hint row explains the gap and opens
                // app settings. Re-evaluated per query and on resume.
                val searchPermsMissing = remember(query, resumeTick.intValue) {
                    query.isNotBlank() &&
                        (
                            !this@MainActivity.hasRuntimePermissions(
                                listOf(Manifest.permission.READ_CONTACTS),
                            ) ||
                                !this@MainActivity.hasRuntimePermissions(
                                    listOf(Manifest.permission.READ_CALENDAR),
                                )
                            )
                }

                // App pop-up sheet: shortcuts belong to the app's owning
                // profile, so resolve its UserHandle first. When Mercury is
                // not the default launcher the sheet explains instead of
                // showing an empty shortcuts area.
                LaunchedEffect(popupApp) {
                    val app = popupApp
                    popupShortcuts = emptyList()
                    popupShortcutsLoading = false
                    popupDefaultLauncher = true
                    if (app == null) return@LaunchedEffect
                    popupDefaultLauncher =
                        runtime.localSearch.isDefaultLauncher(this@MainActivity)
                    if (!popupDefaultLauncher) return@LaunchedEffect
                    popupShortcutsLoading = true
                    val handle = runtime.catalogAdapter
                        .userHandleForProfileType(app.key.profileType)
                    popupShortcuts = withContext(Dispatchers.IO) {
                        runtime.localSearch.shortcutsForPackage(
                            this@MainActivity,
                            app.key.packageName,
                            handles = listOfNotNull(handle),
                        )
                    }
                    popupShortcutsLoading = false
                }

                val inlineNotifications = remember(previewsByProfileKey) {
                    previewsByProfileKey.mapValues { (_, items) ->
                        items.filterNot { it.isSensitiveRedacted }
                    }
                }

                // Triage badges are keyed by package; the UI indexes canonical
                // ids, so fan the count out to every activity of the package.
                val badgeCounts = remember(badgesByProfileKey, decorated) {
                    HomeListOps.badgeCountsByCanonicalIdPerProfile(
                        badgesByProfileKey,
                        decorated,
                    )
                }

                /** Single URI-opening path for search/provider/utility results.
                 * Scheme validation lives at the trust boundaries: bang templates
                 * are http(s)-only at the store, plugin deep links pass
                 * isAllowedDeepLink at ingestion (which also allows geo: and
                 * plugin-own schemes). */
                fun openUri(uri: String) {
                    val launched = runCatching {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.isSuccess
                    if (!launched) toast(getString(R.string.shortcut_open_failed))
                }

                /** Launches a mixed-type search result (app / shortcut / deep link). */
                fun openSearchResult(result: MercurySearchResult) {
                    when {
                        result.kind == MercurySearchResultKind.APP ->
                            (appsById[result.id] ?: appsByPackage[result.id]?.firstOrNull())
                                ?.let { launchGated(it.key) }
                        result.kind == MercurySearchResultKind.SHORTCUT -> {
                            val doc = extraDocs[result.id]
                            val launched = doc != null &&
                                runtime.localSearch.launchShortcut(this@MainActivity, doc)
                            if (!launched) toast(getString(R.string.shortcut_open_failed))
                        }
                        else -> result.deepLink?.let { openUri(it) }
                    }
                }

                val clockLabel = remember(nowMs) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs)) }
                val dateLabel = remember(nowMs) { SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(nowMs)) }
                // Weather only ever comes from an enabled plugin — core has
                // no network, so without one the header stays date-only.
                val dateAndWeatherLabel = remember(dateLabel, pluginWeather) {
                    val weather = pluginWeather ?: return@remember dateLabel
                    val condition = weather.conditionSummary
                        .takeIf { it.isNotBlank() }
                        ?.let { " $it" }
                        .orEmpty()
                    "%s · %.1f°%s".format(dateLabel, weather.temperatureCelsius, condition)
                }

                MercuryHomeScreen(
                    state = MercuryHomeUiState(
                        clockLabel = clockLabel,
                        dateAndWeatherLabel = dateAndWeatherLabel,
                        handedness = effectiveHandedness,
                        widgetSlots = widgetSlots,
                        favorites = projection.favorites,
                        folders = projection.popupFolders,
                        sections = letterSections,
                        inlineNotifications = inlineNotifications,
                        searchQuery = query,
                        searchRows = searchRows,
                        utilityResult = utilityResult,
                        activeFolderId = activeFolderId,
                        // Private space / work profile rows (@MER-PROF-02)
                        privateApps = privateApps,
                        privateSectionLabel = getString(R.string.home_private_section),
                        privateSpaceRowLabels = if (privateSpace.hasPrivateProfile) {
                            ProfileRowLabels(
                                title = getString(R.string.home_private_space_title),
                                status = getString(
                                    if (privateSpace.isLocked) {
                                        R.string.home_private_space_locked
                                    } else {
                                        R.string.home_private_space_unlocked
                                    },
                                ),
                                action = getString(
                                    if (privateSpace.isLocked) {
                                        R.string.home_private_unlock
                                    } else {
                                        R.string.home_private_lock
                                    },
                                ),
                            )
                        } else {
                            null
                        },
                        workProfileRowLabels = if (secondaryProfiles.hasWorkProfile) {
                            ProfileRowLabels(
                                title = getString(R.string.home_work_profile_title),
                                status = getString(
                                    if (secondaryProfiles.workPaused) {
                                        R.string.home_work_paused
                                    } else {
                                        R.string.home_work_running
                                    },
                                ),
                                action = getString(
                                    if (secondaryProfiles.workPaused) {
                                        R.string.home_work_resume
                                    } else {
                                        R.string.home_work_pause
                                    },
                                ),
                            )
                        } else {
                            null
                        },
                        // Additive UI-lane fields (all defaulted upstream; safe to drop if renamed)
                        wallpaperPalette = wallpaperPalette,
                        badgeCounts = badgeCounts,
                        appsByCanonicalId = appsById,
                        appIcons = appIcons,
                        searchProviders = searchProviders,
                        showSearchPermissionHint = searchPermsMissing,
                        glanceAccessoryLabels = glanceAccessories,
                        showLaunchMetadata = showLaunchMetadata,
                        archivedLabel = getString(R.string.home_archived_marker),
                        columnCount = profileLayout?.columnCount ?: 1,
                    ),
                    widgetViews = widgetViews,
                    listState = listState,
                    theme = uiTheme,
                    clockStyle = themePref.clockStyle,
                    clockTypeface = clockTypeface,
                    iconSizeScale = themePref.iconSizePercent / 100f,
                    iconShape = themePref.iconShape,
                    // The system draws the wallpaper (windowShowWallpaper); the
                    // surface only paints the translucent scrim over it.
                    showsSystemWallpaper = true,
                    searchFocusRequester = searchFocusRequester,
                    minimalBadgesOnly = triageRules.showMinimalBadgesOnly,
                    onClockTap = {
                        runCatching {
                            startActivity(
                                Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { toast(getString(R.string.launch_failed)) }
                    },
                    onDateTap = {
                        runCatching {
                            startActivity(
                                Intent(Intent.ACTION_VIEW)
                                    .setData(
                                        android.provider.CalendarContract.CONTENT_URI.buildUpon()
                                            .appendPath("time")
                                            .appendPath(System.currentTimeMillis().toString())
                                            .build(),
                                    )
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { toast(getString(R.string.launch_failed)) }
                    },
                    onLaunchApp = { key -> launchGated(key) },
                    onLaunchCanonicalId = { id ->
                        (appsById[id] ?: appsByPackage[id]?.firstOrNull())?.let { launchGated(it.key) }
                    },
                    onSearchQueryChange = { query = it },
                    onSelectBucket = { bucket, isSnapTarget ->
                        when (
                            hapticCadence.onScrubSection(
                                sectionKey = bucket,
                                nowEpochMs = SystemClock.uptimeMillis(),
                                isSnapTarget = isSnapTarget,
                            )
                        ) {
                            HapticPulse.SCRUB_TICK ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            HapticPulse.SECTION_SNAP, HapticPulse.POPUP_CLICK ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            HapticPulse.NONE -> Unit
                        }
                    },
                    onScrubEnd = { hapticCadence.reset() },
                    onToggleFolder = { activeFolderId = it },
                    onLaunchSearchResult = { result -> openSearchResult(result) },
                    onOpenSearchProvider = { provider ->
                        val bang = bangs.firstOrNull {
                            it.trigger.equals(provider.trigger ?: provider.id, ignoreCase = true)
                        }
                        if (query.isBlank() || bang == null) {
                            query = (provider.trigger ?: provider.id) + " "
                        } else {
                            val term = query.trimStart().let { raw ->
                                val trigger = bang.trigger
                                if (raw.startsWith(trigger, ignoreCase = true)) {
                                    raw.drop(trigger.length).trim()
                                } else {
                                    raw
                                }
                            }
                            if (term.isEmpty()) {
                                query = bang.trigger + " "
                            } else {
                                openUri(bang.urlTemplate.replace("{q}", Uri.encode(term)))
                            }
                        }
                    },
                    onSearchSubmit = {
                        val redirect = utilityResult as? UtilityResult.BangRedirect
                        if (redirect != null) {
                            openUri(redirect.resolvedUrl)
                        } else {
                            // searchRows is the merged, re-ranked list the user
                            // actually sees: its first row is the submit target,
                            // whether that is an app or a contact/calendar/plugin hit.
                            when (val top = searchRows.firstOrNull()) {
                                is MercurySearchRow.App -> launchGated(top.app.key)
                                is MercurySearchRow.Extra -> openSearchResult(top.result)
                                null -> Unit
                            }
                        }
                    },
                    onOpenSettings = {
                        startActivity(Intent(this, MercurySettingsActivity::class.java))
                    },
                    onAppAction = { app, action ->
                        val canonicalId = app.key.toCanonicalId()
                        when (action) {
                            // While a context-profile layout is active these
                            // edits must land on that profile's favoriteKeys —
                            // updateFavorites routes to the right store.
                            AppAction.FAVORITE ->
                                runtime.profileController.updateFavorites {
                                    HomeListOps.addFavoriteInStoredOrder(
                                        it, canonicalId, canonicalOfStoredId,
                                    )
                                }
                            AppAction.UNFAVORITE ->
                                runtime.profileController.updateFavorites {
                                    HomeListOps.removeFavoriteInStoredOrder(
                                        it, canonicalId, canonicalOfStoredId,
                                    )
                                }
                            AppAction.HIDE -> runtime.store.setHiddenIds(
                                HomeListOps.setHiddenId(
                                    hiddenIds, canonicalId, true, canonicalOfStoredId,
                                ),
                            )
                            AppAction.APP_INFO -> runCatching {
                                startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${app.key.packageName}"),
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                            AppAction.CHANGE_ICON -> iconPickerApp = app
                            AppAction.POPUP -> popupApp = app
                            AppAction.UNINSTALL -> {
                                // Never offer to delete the running launcher itself.
                                if (app.key.packageName != packageName) {
                                    runCatching {
                                        startActivity(
                                            Intent(
                                                Intent.ACTION_DELETE,
                                                Uri.parse("package:${app.key.packageName}"),
                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }.onFailure { toast(getString(R.string.launch_failed)) }
                                }
                            }
                            AppAction.RENAME -> Unit // handled via onRenameApp
                        }
                    },
                    onReorderFavorite = { fromIndex, toIndex ->
                        // Indices address the projected favorites; resolve the
                        // move against the stored id list so favorites that are
                        // currently hidden keep their slots.
                        val projectedIds = projection.favorites
                            .map { it.key.toCanonicalId() }
                        runtime.profileController.updateFavorites { stored ->
                            HomeListOps.moveFavoriteInStoredOrder(
                                storedIds = stored,
                                projectedCanonicalIds = projectedIds,
                                fromIndex = fromIndex,
                                toIndex = toIndex,
                                canonicalOf = canonicalOfStoredId,
                            )
                        }
                    },
                    onRemoveWidget = { appWidgetId ->
                        runtime.widgetCoordinator.removeSlot(appWidgetId)
                    },
                    onResizeWidget = { appWidgetId, minHeightDp ->
                        runtime.store.updateWidgetSlot(appWidgetId) {
                            it.copy(minHeightDp = minHeightDp)
                        }
                    },
                    // No EXTRA_FOLDER_ID: the picker lands the widget in the
                    // home pager rather than inside a folder.
                    onPickWidget = {
                        startActivity(Intent(this@MainActivity, WidgetPickActivity::class.java))
                    },
                    mediaControl = mediaControl?.let { mc ->
                        dev.mercury.launcher.ui.MediaControlUiState(
                            title = mc.trackTitle,
                            artist = mc.artist,
                            packageName = mc.appPackageName,
                            isPlaying = mc.isPlaying,
                        )
                    },
                    onMediaPlayPause = { runtime.mediaPlayPause() },
                    onMediaNext = { runtime.mediaNext() },
                    onMediaPrevious = { runtime.mediaPrevious() },
                    pinnedShortcuts = pinnedShortcuts.map { entry ->
                        dev.mercury.launcher.ui.PinnedShortcutUi(
                            id = "${entry.packageName}/${entry.shortcutId}/${entry.profileType.name}",
                            label = entry.label.ifBlank { entry.packageName },
                            packageName = entry.packageName,
                            icon = null,
                        )
                    },
                    onLaunchPinnedShortcut = { compositeId ->
                        pinnedShortcuts.firstOrNull { entry ->
                            "${entry.packageName}/${entry.shortcutId}/${entry.profileType.name}" == compositeId
                        }?.let { entry ->
                            if (!runtime.launchPinnedShortcut(entry)) {
                                toast(getString(R.string.shortcut_open_failed))
                            }
                        }
                    },
                    onUnpinShortcut = { compositeId ->
                        pinnedShortcuts.firstOrNull { entry ->
                            "${entry.packageName}/${entry.shortcutId}/${entry.profileType.name}" == compositeId
                        }?.let { entry -> runtime.unpinShortcut(entry) }
                    },
                    folderWidgetViews = folderWidgetViews,
                    onSwipeUp = {
                        searchFocusRequester.requestFocus()
                        keyboardController?.show()
                    },
                    onSwipeDown = { expandStatusBar() },
                    onOpenNotification = { item -> runtime.openNotification(item.id) },
                    onDismissNotification = { item ->
                        lifecycleScope.launch { runtime.dismissNotification(item.id) }
                    },
                    onReplyNotification = { item, text ->
                        lifecycleScope.launch {
                            if (!runtime.replyToNotification(item.id, text)) {
                                toast(getString(R.string.notification_reply_failed))
                            }
                        }
                    },
                    onTogglePrivateSpace = { togglePrivateSpace() },
                    onToggleWorkProfile = { toggleWorkProfile() },
                    onUnarchiveApp = { app -> requestUnarchive(app) },
                    onAssistant = { launchAssistant() },
                    onOpenSearchSettings = {
                        runCatching {
                            startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(
                                        Uri.fromParts("package", packageName, null),
                                    )
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                    onRenameApp = { app, label ->
                        val canonicalId = app.key.toCanonicalId()
                        runtime.store.setRenames(
                            HomeListOps.applyRename(
                                renames, canonicalId, label, canonicalOfStoredId,
                            ),
                        )
                    },
                    onFolderAction = { folder, action ->
                        when (action) {
                            FolderAction.REMOVE -> {
                                // Widgets bound to the folder die with it;
                                // the member apps themselves stay in All Apps.
                                folder.widgetIds.forEach {
                                    runtime.widgetCoordinator.discardWidgetId(it)
                                }
                                runtime.store.removeFolder(folder.id)
                            }
                            FolderAction.TOGGLE_HIDE_MEMBERS ->
                                runtime.store.updateFolder(folder.id) { stored ->
                                    stored.copy(
                                        hideMembersFromAllApps =
                                            !stored.hideMembersFromAllApps,
                                    )
                                }
                            FolderAction.ADD_WIDGET -> startActivity(
                                Intent(this@MainActivity, WidgetPickActivity::class.java)
                                    .putExtra(
                                        WidgetPickActivity.EXTRA_FOLDER_ID,
                                        folder.id,
                                    ),
                            )
                            FolderAction.RENAME -> Unit // handled via onRenameFolder
                        }
                    },
                    onFolderMemberAction = { folder, canonicalId, memberAction ->
                        runtime.store.updateFolder(folder.id) { stored ->
                            val keys = HomeListOps.folderMemberKeysAfter(
                                stored.appKeys,
                                canonicalId,
                                memberAction,
                            )
                            stored.copy(appKeys = keys)
                        }
                    },
                    onRenameFolder = { folder, name ->
                        if (name != null) {
                            runtime.store.updateFolder(folder.id) { stored ->
                                stored.copy(name = name)
                            }
                        }
                    },
                    onCreateFolder = { app, name ->
                        runtime.store.upsertFolder(
                            PopupFolder(
                                id = "folder-${System.currentTimeMillis()}",
                                name = name?.takeIf { it.isNotBlank() } ?: "New folder",
                                appKeys = listOf(app.key.toCanonicalId()),
                            ),
                        )
                    },
                    onAddToFolder = { app, folderId ->
                        val canonicalId = app.key.toCanonicalId()
                        runtime.store.updateFolder(folderId) { stored ->
                            stored.copy(appKeys = (stored.appKeys + canonicalId).distinct())
                        }
                    },
                    onUtilityResultClick = { result ->
                        if (result is UtilityResult.BangRedirect) {
                            openUri(result.resolvedUrl)
                        }
                    },
                    onClockDoubleTap = {
                        if (!MercuryLockScreenAccessibilityService.tryLockScreen()) {
                            toast(getString(R.string.lockscreen_service_hint))
                        }
                    },
                    onOpenNotificationAccess = {
                        runCatching {
                            startActivity(SystemPermissionGate.notificationListenerSettingsIntent())
                        }
                    },
                )

                // Home consumes back: clear search, then close the open folder;
                // with neither active the press is swallowed (never finish).
                val darkBarIcons = !uiTheme.isDark
                LaunchedEffect(darkBarIcons) {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = darkBarIcons
                        isAppearanceLightNavigationBars = darkBarIcons
                    }
                }

                val focusManager = LocalFocusManager.current
                LaunchedEffect(homeResetTick.intValue) {
                    if (homeResetTick.intValue == 0) return@LaunchedEffect
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    popupApp = null
                    iconPickerApp = null
                    strictCountdown.value = null
                }

                BackHandler {
                    when {
                        query.isNotBlank() -> query = ""
                        activeFolderId != null -> activeFolderId = null
                    }
                }

                iconPickerApp?.let { app ->
                    IconOverridePickerDialog(
                        appLabel = app.effectiveLabel,
                        packs = produceState<List<dev.mercury.launcher.platform.android.InstalledIconPack>?>(initialValue = null, app) {
                            value = withContext(Dispatchers.IO) { this@MainActivity.queryInstalledIconPacks() }
                        }.value.orEmpty(),
                        loadDrawables = { packPackage ->
                            withContext(Dispatchers.IO) {
                                runtime.iconLoader.listPackDrawables(packPackage)
                                    .mapNotNull { (name, drawable) ->
                                        // Picker tiles are small; cap harder
                                        // than app icons to bound memory.
                                        runtime.drawableToBitmap(
                                            drawable, maxSizePx = 96,
                                        )?.let { name to it }
                                    }
                            }
                        },
                        onPick = { packPackage, drawableName ->
                            runtime.store.setIconOverride(
                                app.key.toCanonicalId(),
                                "$packPackage:$drawableName",
                            )
                            iconPickerApp = null
                        },
                        onReset = {
                            runtime.store.setIconOverride(app.key.toCanonicalId(), null)
                            iconPickerApp = null
                        },
                        onDismiss = { iconPickerApp = null },
                    )
                }

                popupApp?.let { app ->
                    AppPopupSheet(
                        app = app,
                        icon = appIcons[app.key.toCanonicalId()],
                        iconSizeScale = themePref.iconSizePercent / 100f,
                        notifications = inlineNotifications[
                            app.key.packageName + "#" + app.key.profileType.name,
                        ].orEmpty(),
                        shortcuts = popupShortcuts,
                        shortcutsLoading = popupShortcutsLoading,
                        defaultLauncher = popupDefaultLauncher,
                        onOpenNotification = { item -> runtime.openNotification(item.id) },
                        onOpenShortcut = { doc ->
                            lifecycleScope.launch {
                                val launched = withContext(Dispatchers.IO) {
                                    runtime.localSearch.launchShortcut(
                                        this@MainActivity, doc,
                                    )
                                }
                                if (!launched) {
                                    toast(getString(R.string.shortcut_open_failed))
                                }
                            }
                        },
                        onAppInfo = {
                            runCatching {
                                startActivity(
                                    Intent(
                                        android.provider.Settings
                                            .ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${app.key.packageName}"),
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                        // Mercury must never offer to uninstall itself (and the
                        // system dialog for it would be nonsense mid-launch).
                        onUninstallEnabled = app.key.packageName != packageName,
                        onUninstall = {
                            popupApp = null
                            runCatching {
                                startActivity(
                                    Intent(
                                        Intent.ACTION_DELETE,
                                        Uri.parse("package:${app.key.packageName}"),
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }.onFailure { toast(getString(R.string.launch_failed)) }
                        },
                        onDismiss = { popupApp = null },
                    )
                }

                strictCountdown.value?.let { countdown ->
                    StrictDelayDialog(
                        reason = countdown.reason,
                        totalSeconds = countdown.totalSeconds,
                        onCancel = { strictCountdown.value = null },
                        onFinished = {
                            strictCountdown.value = null
                            lifecycleScope.launch { performLaunch(countdown.key) }
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // HOME pressed while already home: clear search, close any open
        // folder and scroll the list back to the top.
        homeQueryState.value = ""
        homeFolderState.value = null
        homeResetTick.intValue++
        lifecycleScope.launch { homeListState?.scrollToItem(0) }
    }

    override fun onStart() {
        super.onStart()
        runtime.widgetCoordinator.startListening()
    }

    override fun onResume() {
        super.onResume()
        runtime.refreshSystemState()
        runtime.refreshWallpaper()
        refreshSecondaryProfileState()
        runtime.setMediaMonitoringActive(true)
        resumeTick.intValue++
    }

    override fun onPause() {
        super.onPause()
        runtime.setMediaMonitoringActive(false)
    }

    override fun onStop() {
        // Backgrounding must cancel a pending strict-delay launch: the dialog
        // only lives while the activity is visible, so the countdown is
        // cleared here rather than waiting for composition disposal.
        strictCountdown.value = null
        runtime.widgetCoordinator.stopListening()
        super.onStop()
    }

    private fun requestNotificationPermissionIfNeeded() {
        // The prompt is only useful when digests can actually fire (an interval
        // of 1440 min means "never"), and the system remembers a denial — but
        // re-launching the prompt on every cold start is nagging, so Mercury
        // asks at most once per install. The user can still grant it later
        // from system settings.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !SystemPermissionGate.canPostNotifications(this) &&
            SystemPermissionGate.isNotificationListenerEnabled(this) &&
            runtime.store.triageRules.value.digestIntervalMinutes < 1440 &&
            !runtime.store.wasPostNotificationsPrompted
        ) {
            runtime.store.wasPostNotificationsPrompted = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Usage Breaker gate (@MER-WELL-01) before handing off to the platform launcher. */
    private val launchGateActive = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun launchGated(key: AppKey) {
        // One in-flight gate at a time — strict delays must not queue duplicates.
        if (!launchGateActive.compareAndSet(false, true)) return
        lifecycleScope.launch {
            try {
                val decision = runCatching { runtime.usageGate.evaluate(key.packageName) }
                    .getOrDefault(LaunchGateDecision.Allow)
                when (decision) {
                    LaunchGateDecision.Allow -> performLaunch(key)
                    is LaunchGateDecision.GentleBreakNudge -> {
                        toast(getString(R.string.usage_nudge_format, decision.minutesUsedToday))
                        performLaunch(key)
                    }
                    is LaunchGateDecision.StrictDelayCountdown -> {
                        // Visible, cancellable countdown; the dialog performs
                        // the launch on completion (or never, if cancelled).
                        strictCountdown.value = StrictCountdown(
                            key = key,
                            reason = decision.reason,
                            totalSeconds = decision.delaySeconds.coerceIn(0, 120),
                        )
                    }
                }
            } finally {
                launchGateActive.set(false)
            }
        }
    }

    private suspend fun performLaunch(key: AppKey) {
        val launched = runCatching { catalogAdapter.launchApp(key) }.getOrDefault(false)
        if (launched) {
            runtime.store.recordLaunch(key.toCanonicalId())
        }
    }

    /**
     * Expands the notification shade for the downward home fling. The
     * `expandNotificationsPanel` entry point is a hidden system API on every
     * supported release, so it is invoked reflectively on the `statusbar`
     * binder service; every failure is swallowed (fail-safe gesture). Requires
     * the EXPAND_STATUS_BAR permission declared in the manifest.
     */
    private fun expandStatusBar() {
        runCatching {
            val statusBar = getSystemService("statusbar") ?: return@runCatching
            statusBar.javaClass
                .getMethod("expandNotificationsPanel")
                .invoke(statusBar)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private data class StrictCountdown(
        val key: AppKey,
        val reason: String,
        val totalSeconds: Int,
    )

    companion object {
        private const val CLOCK_REFRESH_MS = 30_000L
        /** Debounce for the offline (contacts/calendar/files) search query. */
        private const val SEARCH_QUERY_DEBOUNCE_MS = 120L
    }
}

/** Scored candidate for the merged app + offline-source + plugin search list. */
private data class SearchRowCandidate(
    val score: Int,
    /** 0 = launcher app, 1 = offline/plugin source; apps win score ties. */
    val kindRank: Int,
    val app: AppEntry?,
    val extra: MercurySearchResult?,
)

private fun LocalSearchDocument.toMercurySearchResult(): MercurySearchResult =
    MercurySearchResult(
        id = id,
        title = title,
        subtitle = subtitle,
        kind = when (kind) {
            LocalSearchKind.CONTACT -> MercurySearchResultKind.CONTACT
            LocalSearchKind.CALENDAR_EVENT -> MercurySearchResultKind.EVENT
            LocalSearchKind.FILE -> MercurySearchResultKind.FILE
            LocalSearchKind.SHORTCUT -> MercurySearchResultKind.SHORTCUT
        },
        deepLink = contentUri,
    )

/**
 * Countdown dialog shown while a strict-delay wellbeing gate is pending.
 * [onFinished] fires exactly once when the countdown reaches zero; leaving the
 * composition (activity destroyed) cancels the effect, so the launch never
 * happens after the user walked away.
 */
@Composable
private fun StrictDelayDialog(
    reason: String,
    totalSeconds: Int,
    onCancel: () -> Unit,
    onFinished: () -> Unit,
) {
    var remaining by remember { mutableIntStateOf(totalSeconds) }
    LaunchedEffect(totalSeconds) {
        while (remaining > 0) {
            delay(1_000L)
            remaining--
        }
        onFinished()
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.strict_delay_title)) },
        text = {
            Text(stringResource(R.string.strict_delay_format, reason, remaining))
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.strict_delay_cancel))
            }
        },
    )
}

/**
 * Per-app icon override picker: choose an installed icon pack, then a drawable
 * from it (loaded off the main thread), or reset to the platform icon.
 */
@Composable
private fun IconOverridePickerDialog(
    appLabel: String,
    packs: List<InstalledIconPack>,
    loadDrawables: suspend (String) -> List<Pair<String, ImageBitmap>>,
    onPick: (packPackage: String, drawableName: String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedPack by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change icon — $appLabel") },
        text = {
            val pack = selectedPack
            if (pack == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (packs.isEmpty()) {
                        Text("No icon packs installed", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    packs.forEach { candidate ->
                        Text(
                            text = candidate.label,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedPack = candidate.packageName }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            } else {
                val drawables by produceState<List<Pair<String, ImageBitmap>>?>(
                    initialValue = null,
                    pack,
                ) {
                    value = loadDrawables(pack)
                }
                Box(modifier = Modifier.fillMaxWidth().height(280.dp)) {
                    val loaded = drawables
                    if (loaded == null) {
                        Text(
                            "Loading…",
                            modifier = Modifier.align(Alignment.Center),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (loaded.isEmpty()) {
                        Text(
                            "No usable icons in this pack",
                            modifier = Modifier.align(Alignment.Center),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(loaded.orEmpty(), key = { it.first }) { (name, bitmap) ->
                            Image(
                                bitmap = bitmap,
                                contentDescription = name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .padding(6.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onPick(pack, name) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onReset) { Text("Reset to default") }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (selectedPack == null) onDismiss() else selectedPack = null
                },
            ) {
                Text(if (selectedPack == null) "Cancel" else "Back")
            }
        },
    )
}

/**
 * App pop-up sheet (swipe toward the rail or long-press "Pop-up"): the app's
 * inline notifications, its launcher shortcuts under the owning profile —
 * or a hint when Mercury is not the default home app — and an app-info link.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPopupSheet(
    app: AppEntry,
    icon: ImageBitmap?,
    notifications: List<NotificationItem>,
    shortcuts: List<LocalSearchDocument>,
    shortcutsLoading: Boolean,
    defaultLauncher: Boolean,
    onOpenNotification: (NotificationItem) -> Unit,
    onOpenShortcut: (LocalSearchDocument) -> Unit,
    onAppInfo: () -> Unit,
    onUninstall: () -> Unit = {},
    onUninstallEnabled: Boolean = true,
    iconSizeScale: Float = 1f,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Image(
                        bitmap = icon,
                        contentDescription = null,
                        modifier = Modifier
                            .size((40 * iconSizeScale).dp)
                            .clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = app.effectiveLabel.take(1).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = app.effectiveLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        text = app.key.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.popup_notifications),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (notifications.isEmpty()) {
                Text(
                    text = stringResource(R.string.popup_no_notifications),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                notifications.forEach { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpenNotification(item) }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.popup_shortcuts),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            when {
                !defaultLauncher -> Text(
                    text = stringResource(R.string.popup_shortcuts_need_home),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                shortcutsLoading -> Text(
                    text = stringResource(R.string.popup_shortcuts_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                shortcuts.isEmpty() -> Text(
                    text = stringResource(R.string.popup_no_shortcuts),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                else -> shortcuts.forEach { doc ->
                    Text(
                        text = doc.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpenShortcut(doc) }
                            .padding(vertical = 10.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row {
                TextButton(onClick = onAppInfo) {
                    Text(stringResource(R.string.popup_app_info))
                }
                if (onUninstallEnabled) {
                    TextButton(onClick = onUninstall) {
                        Text(
                            stringResource(R.string.popup_uninstall),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
