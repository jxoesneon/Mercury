package dev.mercury.launcher

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mercury.launcher.core.backup.BackupProfile
import dev.mercury.launcher.core.notifications.NotificationTriageRules
import dev.mercury.launcher.core.search.SearchBang
import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.platform.android.font.FontCatalog
import dev.mercury.launcher.platform.android.font.FontDownloadState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import dev.mercury.launcher.domain.model.IconShape
import dev.mercury.launcher.domain.model.ClockStyle
import dev.mercury.launcher.domain.model.ColorMode
import dev.mercury.launcher.domain.model.Handedness
import dev.mercury.launcher.platform.android.DiscoveredPlugin
import dev.mercury.launcher.platform.android.PluginDiscoveryEntry
import dev.mercury.launcher.pluginsdk.PluginEnablementPolicy
import dev.mercury.launcher.runtime.MercuryRuntime
import dev.mercury.launcher.runtime.SystemPermissionGate

/**
 * Mercury settings (@MER-SET): permission gateways, home preferences, icon-pack
 * selection, backup transfer and the Usage Breaker wellbeing policy.
 *
 * All permission statuses are re-read on `ON_RESUME` so returning from a system
 * settings screen immediately reflects the new grant state.
 */
class MercurySettingsActivity : ComponentActivity() {

    private lateinit var runtime: MercuryRuntime
    private val statusTick = mutableIntStateOf(0)

    private val homeRoleRequest = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { /* The role result is read back from RoleManager on the next resume. */ }

    private val searchPermissionsRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { statusTick.intValue++ }

    private val openBackupDocument = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            // Delegate the actual decode/apply to BackupTransferActivity's VIEW contract.
            // FLAG_GRANT_READ_URI_PERMISSION rides along so the read grant survives
            // the hand-off explicitly (the OpenDocument grant is app-wide already,
            // but the flag keeps the forward correct if the flow ever crosses
            // a process/task boundary).
            runCatching {
                startActivity(
                    Intent(Intent.ACTION_VIEW, uri, this, BackupTransferActivity::class.java)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val darkBars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = darkBars, navigationBarStyle = darkBars)
        runtime = (application as MercuryApplication).runtime
        setContent {
            val settingsThemePref by runtime.store.themePreference.collectAsState()
            val settingsSystemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val settingsScheme = run {
                val r = dev.mercury.launcher.domain.theme.ThemeEngine.resolve(
                    settingsThemePref,
                    runtime.wallpaperManager.palette.collectAsState(initial = null).value,
                    settingsSystemDark,
                )
                val base = if (r.isDark) darkColorScheme() else lightColorScheme()
                base.copy(
                    primary = androidx.compose.ui.graphics.Color(r.accent),
                    onPrimary = androidx.compose.ui.graphics.Color(r.onAccent),
                    primaryContainer = androidx.compose.ui.graphics.Color(r.accentContainer),
                    onPrimaryContainer = androidx.compose.ui.graphics.Color(r.onAccentContainer),
                    background = androidx.compose.ui.graphics.Color(r.background),
                    surface = androidx.compose.ui.graphics.Color(r.surface),
                    surfaceVariant = androidx.compose.ui.graphics.Color(r.surfaceVariant),
                    onSurface = androidx.compose.ui.graphics.Color(r.textPrimary),
                    onSurfaceVariant = androidx.compose.ui.graphics.Color(r.textSecondary),
                    error = androidx.compose.ui.graphics.Color(r.error),
                    surfaceContainer = androidx.compose.ui.graphics.Color(r.surface),
                    surfaceContainerHigh = androidx.compose.ui.graphics.Color(r.surface),
                    surfaceContainerHighest = androidx.compose.ui.graphics.Color(r.surfaceVariant),
                    outline = androidx.compose.ui.graphics.Color(r.surfaceVariant),
                    outlineVariant = androidx.compose.ui.graphics.Color(r.surfaceVariant),
                    scrim = androidx.compose.ui.graphics.Color(0xFF000000.toInt()),
                )
            }
            MaterialTheme(colorScheme = settingsScheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    SettingsScreen(statusTick.intValue)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Re-check every status row when returning from a system settings screen.
        statusTick.intValue++
    }

    @Composable
    private fun SettingsScreen(tick: Int) {
        val store = runtime.store
        var expandedList by rememberSaveable { mutableStateOf<String?>(null) }
        val handedness by store.handedness.collectAsState()
        val activePack by store.activeIconPack.collectAsState()
        val monochrome by store.monochromeIcons.collectAsState()
        val policy by store.wellbeingPolicy.collectAsState()
        val showLaunchMetadata by store.showLaunchMetadata.collectAsState()
        val iconOverrides by store.iconOverrides.collectAsState()
        val hiddenIds by store.hiddenIds.collectAsState()
        val searchBangs by store.searchBangs.collectAsState()
        val triageRules by store.triageRules.collectAsState()
        val profiles by store.profiles.collectAsState()
        val activeProfileId by store.activeProfileId.collectAsState()
        val pluginEntries by runtime.pluginController.entries.collectAsState()
        val pluginPins by store.enabledPluginPins.collectAsState()
        var pluginToEnable by remember { mutableStateOf<DiscoveredPlugin?>(null) }
        var showAddBangDialog by remember { mutableStateOf(false) }
        var showNewProfileDialog by remember { mutableStateOf(false) }
        var editingProfile by remember { mutableStateOf<BackupProfile?>(null) }
        val catalogApps by runtime.catalogAdapter.apps.collectAsState(initial = emptyList())
        val privateSpace by runtime.profileController.privateSpace.collectAsState()
        val usageEntries by runtime.usageDashboard.collectAsState()
        val coroutineScope = rememberCoroutineScope()
        val themePref by store.themePreference.collectAsState()

        // Refresh the usage dashboard on entry and after returning from system
        // settings (tick increments in onResume); the refresh itself runs off-main.
        androidx.compose.runtime.LaunchedEffect(tick) {
            runtime.refreshUsageDashboard()
        }

        val hiddenRows = remember(hiddenIds, catalogApps) {
            hiddenIds.sortedBy { id -> resolveAppLabel(catalogApps, id).lowercase() }
        }
        val strictCandidates = remember(catalogApps) {
            catalogApps
                .distinctBy { it.key.packageName }
                .sortedBy { it.effectiveLabel.lowercase() }
        }

        val notifListenerGranted = remember(tick) {
            SystemPermissionGate.isNotificationListenerEnabled(this)
        }
        val usageGranted = remember(tick) { SystemPermissionGate.hasUsageAccess(this) }
        val accessibilityGranted = remember(tick) { isLockScreenServiceEnabled() }
        val searchPermsGranted = remember(tick) { hasSearchPermissions() }
        val homeRoleIntent = remember(tick) { SystemPermissionGate.requestHomeRoleIntent(this) }
        val iconPacks = remember(tick) { queryIconPacks() }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { finish() }) {
                        Text("←", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        text = getString(R.string.settings_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // region Permissions
            item { SectionHeader(getString(R.string.settings_section_permissions)) }
            item {
                PermissionRow(
                    title = getString(R.string.settings_perm_notifications),
                    subtitle = getString(R.string.settings_perm_notifications_desc),
                    granted = notifListenerGranted,
                    onOpen = {
                        runCatching {
                            startActivity(SystemPermissionGate.notificationListenerSettingsIntent())
                        }
                    },
                )
            }
            item {
                PermissionRow(
                    title = getString(R.string.settings_perm_usage),
                    subtitle = getString(R.string.settings_perm_usage_desc),
                    granted = usageGranted,
                    onOpen = {
                        runCatching {
                            startActivity(SystemPermissionGate.usageAccessSettingsIntent())
                        }
                    },
                )
            }
            item {
                PermissionRow(
                    title = getString(R.string.settings_perm_accessibility),
                    subtitle = getString(R.string.settings_perm_accessibility_desc),
                    granted = accessibilityGranted,
                    onOpen = {
                        runCatching {
                            startActivity(SystemPermissionGate.accessibilitySettingsIntent())
                        }
                    },
                )
            }
            item {
                PermissionRow(
                    title = getString(R.string.settings_perm_local_search),
                    subtitle = getString(R.string.settings_perm_local_search_desc),
                    granted = searchPermsGranted,
                    onOpen = { searchPermissionsRequest.launch(searchPermissions()) },
                )
            }
            if (homeRoleIntent != null) {
                item {
                    ActionRow(
                        title = getString(R.string.settings_perm_home),
                        subtitle = getString(R.string.settings_perm_home_desc),
                        actionLabel = getString(R.string.settings_open),
                        onAction = { homeRoleRequest.launch(homeRoleIntent) },
                    )
                }
            }
            item { SectionDivider() }
            // endregion

            // region Notification triage
            item { SectionHeader(getString(R.string.settings_section_notifications)) }
            item {
                SliderRow(
                    title = getString(
                        R.string.settings_triage_digest_format,
                        triageRules.digestIntervalMinutes,
                    ),
                    value = triageRules.digestIntervalMinutes.toFloat(),
                    range = 15f..1440f,
                    enabled = true,
                    onValueChange = { value ->
                        updateTriageRules {
                            it.copy(digestIntervalMinutes = value.toInt().coerceIn(15, 1440))
                        }
                    },
                )
            }
            item {
                SwitchRow(
                    title = getString(R.string.settings_triage_whitelist),
                    subtitle = getString(R.string.settings_triage_whitelist_desc),
                    checked = triageRules.whitelistMode,
                    onCheckedChange = { checked ->
                        updateTriageRules { rules -> rules.copy(whitelistMode = checked) }
                    },
                )
            }
            item {
                SwitchRow(
                    title = getString(R.string.settings_triage_minimal_badges),
                    subtitle = getString(R.string.settings_triage_minimal_badges_desc),
                    checked = triageRules.showMinimalBadgesOnly,
                    onCheckedChange = {
                        updateTriageRules { rules -> rules.copy(showMinimalBadgesOnly = it) }
                    },
                )
            }
            item {
                ExpandableRow(getString(R.string.settings_triage_muted_apps), triageRules.mutedPackages.size, expandedList == "muted") {
                    expandedList = if (expandedList == "muted") null else "muted"
                }
            }
            items(if (expandedList == "muted") strictCandidates.size else 0) { i ->
                val app = strictCandidates[i]
                val pkg = app.key.packageName
                CheckRow(
                    title = app.effectiveLabel,
                    subtitle = pkg,
                    checked = pkg in triageRules.mutedPackages,
                    onCheckedChange = { checked ->
                        val next = if (checked) {
                            triageRules.mutedPackages + pkg
                        } else {
                            triageRules.mutedPackages - pkg
                        }
                        updateTriageRules { it.copy(mutedPackages = next) }
                    },
                )
            }
            item {
                ExpandableRow(getString(R.string.settings_triage_whitelisted_apps), triageRules.whitelistedPackages.size, expandedList == "whitelisted") {
                    expandedList = if (expandedList == "whitelisted") null else "whitelisted"
                }
            }
            items(if (expandedList == "whitelisted") strictCandidates.size else 0) { i ->
                val app = strictCandidates[i]
                val pkg = app.key.packageName
                CheckRow(
                    title = app.effectiveLabel,
                    subtitle = pkg,
                    checked = pkg in triageRules.whitelistedPackages,
                    onCheckedChange = { checked ->
                        val next = if (checked) {
                            triageRules.whitelistedPackages + pkg
                        } else {
                            triageRules.whitelistedPackages - pkg
                        }
                        updateTriageRules { it.copy(whitelistedPackages = next) }
                    },
                )
            }
            item { SectionDivider() }
            // endregion

            // region Home
            item { SectionHeader(getString(R.string.settings_section_home)) }
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        text = getString(R.string.settings_handedness),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = getString(R.string.settings_handedness_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val left = handedness == Handedness.LEFT
                        if (left) {
                            Button(onClick = { store.setHandedness(Handedness.LEFT) }) {
                                Text(getString(R.string.settings_handedness_left))
                            }
                        } else {
                            OutlinedButton(onClick = { store.setHandedness(Handedness.LEFT) }) {
                                Text(getString(R.string.settings_handedness_left))
                            }
                        }
                        if (!left) {
                            Button(onClick = { store.setHandedness(Handedness.RIGHT) }) {
                                Text(getString(R.string.settings_handedness_right))
                            }
                        } else {
                            OutlinedButton(onClick = { store.setHandedness(Handedness.RIGHT) }) {
                                Text(getString(R.string.settings_handedness_right))
                            }
                        }
                    }
                }
            }
            item {
                SwitchRow(
                    title = getString(R.string.settings_show_launch_metadata),
                    subtitle = getString(R.string.settings_show_launch_metadata_desc),
                    checked = showLaunchMetadata,
                    onCheckedChange = { store.setShowLaunchMetadata(it) },
                )
            }
            item {
                ActionRow(
                    title = getString(R.string.settings_add_widget),
                    subtitle = getString(R.string.settings_add_widget_desc),
                    actionLabel = getString(R.string.settings_add_widget_action),
                    onAction = {
                        runCatching {
                            startActivity(Intent(this@MercurySettingsActivity, WidgetPickActivity::class.java))
                        }
                    },
                )
            }
            if (privateSpace.hasPrivateProfile) {
                item {
                    ActionRow(
                        title = getString(R.string.settings_private_space),
                        subtitle = getString(
                            if (privateSpace.isLocked) {
                                R.string.settings_private_space_locked
                            } else {
                                R.string.settings_private_space_unlocked
                            },
                        ),
                        actionLabel = getString(R.string.settings_private_space_action),
                        onAction = {
                            runCatching {
                                startActivity(
                                    dev.mercury.launcher.platform.android.SystemSettingsIntents
                                        .privateSpaceSettings(),
                                )
                            }
                        },
                    )
                }
            }
            item { SectionDivider() }
            // endregion

            // region Context profiles
            item { SectionHeader(getString(R.string.settings_section_profiles)) }
            item {
                Text(
                    text = getString(R.string.settings_profiles_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            if (profiles.isEmpty()) {
                item {
                    Text(
                        text = getString(R.string.settings_profiles_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            } else {
                items(profiles.size) { i ->
                    val profile = profiles[i]
                    ProfileRow(
                        profile = profile,
                        isActive = profile.id == activeProfileId,
                        onSelect = { switchToProfile(profile) },
                        onEdit = { editingProfile = profile },
                        onDelete = { deleteProfile(profile) },
                    )
                }
            }
            item {
                ActionRow(
                    title = getString(R.string.settings_profiles_new),
                    subtitle = getString(R.string.settings_profiles_desc),
                    actionLabel = getString(R.string.settings_profiles_new),
                    onAction = { showNewProfileDialog = true },
                )
            }
            item { SectionDivider() }
            // endregion

            // region Search bangs
            item { SectionHeader(getString(R.string.settings_section_bangs)) }
            item {
                Text(
                    text = getString(R.string.settings_bangs_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            if (searchBangs.isEmpty()) {
                item {
                    Text(
                        text = getString(R.string.settings_bangs_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            } else {
                items(searchBangs.size) { i ->
                    val bang = searchBangs[i]
                    ActionRow(
                        title = "${bang.trigger} — ${bang.name}",
                        subtitle = bang.urlTemplate,
                        actionLabel = getString(R.string.settings_bang_delete),
                        onAction = {
                            store.setSearchBangs(
                                searchBangs.filterNot {
                                    it.trigger.equals(bang.trigger, ignoreCase = true)
                                },
                            )
                        },
                    )
                }
            }
            item {
                ActionRow(
                    title = getString(R.string.settings_bang_add),
                    subtitle = getString(R.string.settings_bang_add_desc),
                    actionLabel = getString(R.string.settings_bang_add_action),
                    onAction = { showAddBangDialog = true },
                )
            }
            item { SectionDivider() }
            // endregion

            // region Hidden apps
            item { SectionHeader(getString(R.string.settings_section_hidden_apps)) }
            if (hiddenRows.isEmpty()) {
                item {
                    Text(
                        text = getString(R.string.settings_hidden_apps_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            } else {
                items(hiddenRows.size) { i ->
                    val id = hiddenRows[i]
                    ActionRow(
                        title = resolveAppLabel(catalogApps, id),
                        subtitle = id,
                        actionLabel = getString(R.string.settings_unhide),
                        onAction = { store.setHidden(id, false) },
                    )
                }
            }
            item { SectionDivider() }
            // endregion

            // region Appearance
            item { SectionHeader(getString(R.string.settings_section_appearance)) }
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(getString(R.string.settings_icon_shape), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        getString(R.string.settings_icon_shape_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(IconShape.entries.size) { i ->
                val shape = IconShape.entries[i]
                val labelRes = when (shape) {
                    IconShape.SQUIRCLE -> R.string.settings_shape_squircle
                    IconShape.CIRCLE -> R.string.settings_shape_circle
                    IconShape.ROUNDED_SQUARE -> R.string.settings_shape_rounded_square
                    IconShape.TEARDROP -> R.string.settings_shape_teardrop
                    IconShape.HEXAGON -> R.string.settings_shape_hexagon
                }
                SelectableRow(
                    title = getString(labelRes),
                    subtitle = null,
                    selected = themePref.iconShape == shape,
                    onSelect = { store.setThemePreference(themePref.copy(iconShape = shape)) },
                )
            }
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        text = getString(R.string.settings_icon_size) + " — " + getString(R.string.settings_icon_size_format, themePref.iconSizePercent),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Slider(
                        value = themePref.iconSizePercent.toFloat(),
                        onValueChange = { store.setThemePreference(themePref.copy(iconSizePercent = it.toInt())) },
                        valueRange = 50f..150f,
                        steps = 19,
                    )
                }
            }
            item {
                SwitchRow(
                    title = getString(R.string.settings_normalize_unthemed),
                    subtitle = getString(R.string.settings_normalize_unthemed_desc),
                    checked = themePref.normalizeUnthemed,
                    onCheckedChange = { store.setThemePreference(themePref.copy(normalizeUnthemed = it)) },
                )
            }
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(getString(R.string.settings_color_mode), style = MaterialTheme.typography.bodyLarge)
                }
            }
            items(ColorMode.entries.size) { i ->
                val mode = ColorMode.entries[i]
                val labelRes = when (mode) {
                    ColorMode.WALLPAPER -> R.string.settings_color_wallpaper
                    ColorMode.DARK -> R.string.settings_color_dark
                    ColorMode.LIGHT -> R.string.settings_color_light
                }
                SelectableRow(
                    title = getString(labelRes),
                    subtitle = null,
                    selected = themePref.colorMode == mode,
                    onSelect = { store.setThemePreference(themePref.copy(colorMode = mode)) },
                )
            }
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(getString(R.string.settings_clock_style), style = MaterialTheme.typography.bodyLarge)
                }
            }
            items(ClockStyle.entries.size) { i ->
                val style = ClockStyle.entries[i]
                val labelRes = when (style) {
                    ClockStyle.OUTLINE -> R.string.settings_clock_outline
                    ClockStyle.BOLD_CONDENSED -> R.string.settings_clock_bold
                    ClockStyle.CLASSIC -> R.string.settings_clock_classic
                    ClockStyle.MINIMAL -> R.string.settings_clock_minimal
                }
                SelectableRow(
                    title = getString(labelRes),
                    subtitle = null,
                    selected = themePref.clockStyle == style,
                    onSelect = { store.setThemePreference(themePref.copy(clockStyle = style)) },
                )
            }
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(getString(R.string.settings_font), style = MaterialTheme.typography.bodyLarge)
                }
            }
            item {
                SelectableRow(
                    title = getString(R.string.settings_font_system),
                    subtitle = null,
                    selected = themePref.fontId == "system",
                    onSelect = { store.setThemePreference(themePref.copy(fontId = "system")) },
                )
            }
            items(FontCatalog.bundledFonts.size) { i ->
                val font = FontCatalog.bundledFonts[i]
                SelectableRow(
                    title = font.displayName,
                    subtitle = font.designNotes,
                    selected = themePref.fontId == font.fontId,
                    onSelect = { store.setThemePreference(themePref.copy(fontId = font.fontId)) },
                )
            }
            items(FontCatalog.downloadableFonts.size) { i ->
                val font = FontCatalog.downloadableFonts[i]
                DownloadableFontRow(
                    font = font,
                    selected = themePref.fontId == font.fontId,
                    onSelect = { store.setThemePreference(themePref.copy(fontId = font.fontId)) },
                    downloadStateFlow = runtime.fontManager.downloadState(font.fontId),
                    onDownload = {
                        coroutineScope.launch {
                            runtime.fontManager.download(this@MercurySettingsActivity, font.fontId)
                        }
                    },
                )
            }
            item { SectionDivider() }
            // endregion

            // region Icon pack
            item { SectionHeader(getString(R.string.settings_section_iconpack)) }
            item {
                SelectableRow(
                    title = getString(R.string.settings_iconpack_default),
                    subtitle = null,
                    selected = activePack == null,
                    onSelect = { store.setActiveIconPack(null) },
                )
            }
            if (iconPacks.isEmpty()) {
                item {
                    Text(
                        text = getString(R.string.settings_iconpack_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            } else {
                items(iconPacks.size) { i ->
                    val pack = iconPacks[i]
                    SelectableRow(
                        title = pack.label,
                        subtitle = pack.packageName,
                        selected = activePack == pack.packageName,
                        onSelect = { store.setActiveIconPack(pack.packageName) },
                    )
                }
            }
            item {
                SwitchRow(
                    title = getString(R.string.settings_monochrome),
                    subtitle = getString(R.string.settings_monochrome_desc),
                    checked = monochrome,
                    onCheckedChange = { store.setMonochromeIcons(it) },
                )
            }
            item {
                ActionRow(
                    title = getString(R.string.settings_iconpack_reset_overrides),
                    subtitle = getString(
                        R.string.settings_iconpack_overrides_count_format,
                        iconOverrides.size,
                    ),
                    actionLabel = getString(R.string.settings_reset),
                    onAction = { store.setIconOverrides(emptyMap()) },
                )
            }
            item { SectionDivider() }
            // endregion

            // region Backup
            item { SectionHeader(getString(R.string.settings_section_backup)) }
            item {
                ActionRow(
                    title = getString(R.string.settings_export_backup),
                    subtitle = getString(R.string.settings_export_backup_desc),
                    actionLabel = getString(R.string.settings_export),
                    onAction = {
                        runCatching {
                            startActivity(
                                Intent(this@MercurySettingsActivity, BackupTransferActivity::class.java)
                                    .setAction(BackupTransferActivity.ACTION_EXPORT_BACKUP),
                            )
                        }
                    },
                )
            }
            item {
                ActionRow(
                    title = getString(R.string.settings_import_backup),
                    subtitle = getString(R.string.settings_import_backup_desc),
                    actionLabel = getString(R.string.settings_import),
                    onAction = { openBackupDocument.launch(arrayOf("*/*")) },
                )
            }
            item { SectionDivider() }
            // endregion

            // region Wellbeing
            item { SectionHeader(getString(R.string.settings_section_wellbeing)) }
            item {
                SwitchRow(
                    title = getString(R.string.settings_wellbeing_enabled),
                    subtitle = getString(R.string.settings_wellbeing_enabled_desc),
                    checked = policy.enabled,
                    onCheckedChange = { store.setWellbeingPolicy(policy.copy(enabled = it)) },
                )
            }
            item {
                SliderRow(
                    title = getString(R.string.settings_wellbeing_nudge_format, policy.gentleNudgeMinutes),
                    value = policy.gentleNudgeMinutes.toFloat(),
                    range = 5f..120f,
                    enabled = policy.enabled,
                    onValueChange = {
                        store.setWellbeingPolicy(
                            policy.copy(gentleNudgeMinutes = it.toInt().coerceIn(5, 120)),
                        )
                    },
                )
            }
            item {
                SliderRow(
                    title = getString(R.string.settings_wellbeing_delay_format, policy.strictLaunchDelaySeconds),
                    value = policy.strictLaunchDelaySeconds.toFloat(),
                    range = 0f..60f,
                    enabled = policy.enabled,
                    onValueChange = {
                        store.setWellbeingPolicy(
                            policy.copy(strictLaunchDelaySeconds = it.toInt().coerceIn(0, 60)),
                        )
                    },
                )
            }
            item {
                SliderRow(
                    title = getString(R.string.settings_wellbeing_quiet_start_format, policy.quietStartHour),
                    value = policy.quietStartHour.toFloat(),
                    range = 0f..23f,
                    enabled = policy.enabled,
                    onValueChange = {
                        store.setWellbeingPolicy(
                            policy.copy(quietStartHour = it.toInt().coerceIn(0, 23)),
                        )
                    },
                )
            }
            item {
                SliderRow(
                    title = getString(R.string.settings_wellbeing_quiet_end_format, policy.quietEndHour),
                    value = policy.quietEndHour.toFloat(),
                    range = 0f..23f,
                    enabled = policy.enabled,
                    onValueChange = {
                        store.setWellbeingPolicy(
                            policy.copy(quietEndHour = it.toInt().coerceIn(0, 23)),
                        )
                    },
                )
            }
            item { SectionDivider() }
            // endregion

            // region Plugins (@MER-PLG-01)
            item { SectionHeader(getString(R.string.settings_section_plugins)) }
            item {
                Text(
                    text = getString(R.string.settings_plugins_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            if (pluginEntries.isEmpty()) {
                item {
                    Text(
                        text = getString(R.string.settings_plugins_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }
            pluginEntries.forEachIndexed { index, entry ->
                item(key = "plugin-$index") {
                    when (entry) {
                        is PluginDiscoveryEntry.Valid -> {
                            val plugin = entry.plugin
                            val enabled = PluginEnablementPolicy.isActive(
                                pluginPins[plugin.pluginId],
                                plugin.certSha256,
                            )
                            PluginEntryRow(
                                title = plugin.displayName,
                                subtitle = buildString {
                                    append(plugin.pluginId)
                                    append(" • v").append(plugin.versionName)
                                    if (plugin.capabilities.isNotEmpty()) {
                                        append(" • ")
                                        append(
                                            plugin.capabilities
                                                .joinToString(", ") { it.name.lowercase() },
                                        )
                                    }
                                },
                                badge = if (plugin.requiresNetwork) {
                                    getString(R.string.settings_plugins_network)
                                } else {
                                    null
                                },
                                enabled = enabled,
                                onToggle = {
                                    if (enabled) {
                                        runtime.pluginController.setEnabled(plugin, false)
                                    } else {
                                        pluginToEnable = plugin
                                    }
                                },
                            )
                        }
                        is PluginDiscoveryEntry.Rejected -> PluginEntryRow(
                            title = entry.packageName,
                            subtitle = entry.errors.joinToString("; "),
                            badge = getString(R.string.settings_plugins_invalid),
                            enabled = false,
                            onToggle = null,
                        )
                    }
                }
            }
            item {
                Text(
                    text = getString(R.string.settings_plugins_no_weather),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            item { SectionDivider() }
            // endregion

            // region Usage dashboard
            item { SectionHeader(getString(R.string.settings_section_usage)) }
            item {
                Text(
                    text = getString(R.string.settings_usage_dashboard_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            if (!usageGranted) {
                item {
                    ActionRow(
                        title = getString(R.string.settings_usage_grant),
                        subtitle = getString(R.string.settings_usage_grant_desc),
                        actionLabel = getString(R.string.settings_open),
                        onAction = {
                            runCatching {
                                startActivity(SystemPermissionGate.usageAccessSettingsIntent())
                            }
                        },
                    )
                }
            } else {
                if (usageEntries.isEmpty()) {
                    item {
                        Text(
                            text = getString(R.string.settings_usage_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                    }
                } else {
                    items(usageEntries.take(USAGE_DASHBOARD_ROW_COUNT).size) { i ->
                        val entry = usageEntries[i]
                        UsageStatRow(
                            title = resolveAppLabel(catalogApps, entry.packageName),
                            minutesToday = entry.minutesToday,
                            minutesWeek = entry.minutesWeek,
                            launchCount = entry.launchCount,
                        )
                    }
                }
            }
            item { SectionDivider() }
            // endregion

            // region Usage limits
            item { SectionHeader(getString(R.string.settings_section_usage_limits)) }
            item {
                Text(
                    text = getString(R.string.settings_usage_limits_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            item {
                ExpandableRow(getString(R.string.settings_strict_apps), policy.strictPackages.size, expandedList == "strict") {
                    expandedList = if (expandedList == "strict") null else "strict"
                }
            }
            items(if (expandedList == "strict") strictCandidates.size else 0) { i ->
                val app = strictCandidates[i]
                val pkg = app.key.packageName
                CheckRow(
                    title = app.effectiveLabel,
                    subtitle = pkg,
                    checked = pkg in policy.strictPackages,
                    onCheckedChange = { checked ->
                        val next = if (checked) {
                            policy.strictPackages + pkg
                        } else {
                            policy.strictPackages - pkg
                        }
                        store.setWellbeingPolicy(policy.copy(strictPackages = next))
                    },
                )
            }
            item { Spacer(modifier = Modifier.height(32.dp)) }
            // endregion
        }

        if (showAddBangDialog) {
            AddBangDialog(
                onDismiss = { showAddBangDialog = false },
                onAdd = { bang ->
                    // Replace an existing custom bang sharing the trigger; else append.
                    store.setSearchBangs(
                        searchBangs.filterNot {
                            it.trigger.equals(bang.trigger, ignoreCase = true)
                        } + bang,
                    )
                    showAddBangDialog = false
                },
            )
        }

        if (showNewProfileDialog) {
            ProfileEditDialog(
                initialName = "",
                initialPosture = DisplayPosture.PHONE_PORTRAIT,
                onDismiss = { showNewProfileDialog = false },
                onSave = { name, posture ->
                    createProfile(name, posture)
                    showNewProfileDialog = false
                },
            )
        }
        editingProfile?.let { profile ->
            ProfileEditDialog(
                initialName = profile.name,
                initialPosture = profile.posture,
                onDismiss = { editingProfile = null },
                onSave = { name, posture ->
                    updateProfile(profile, name, posture)
                    editingProfile = null
                },
            )
        }

        pluginToEnable?.let { plugin ->
            PluginEnableDialog(
                plugin = plugin,
                onDismiss = { pluginToEnable = null },
                onConfirm = {
                    runtime.pluginController.setEnabled(plugin, true)
                    pluginToEnable = null
                },
            )
        }
    }

    /** Favorites the new profile inherits: the live layout's set, else global. */
    private fun currentFavoritesForNewProfile(): List<String> =
        runtime.profileController.layout.value?.favoriteKeys
            ?: runtime.store.favorites.value

    private fun createProfile(name: String, posture: DisplayPosture) {
        val profile = BackupProfile(
            id = "profile-${System.currentTimeMillis()}",
            name = name,
            posture = posture,
            favoriteKeys = currentFavoritesForNewProfile(),
        )
        runtime.store.setProfiles(runtime.store.profiles.value + profile)
        runtime.store.setActiveProfileId(profile.id)
        runtime.profileController.refresh()
    }

    private fun updateProfile(profile: BackupProfile, name: String, posture: DisplayPosture) {
        runtime.store.setProfiles(
            runtime.store.profiles.value.map {
                if (it.id == profile.id) it.copy(name = name, posture = posture) else it
            },
        )
        runtime.profileController.refresh()
    }

    private fun deleteProfile(profile: BackupProfile) {
        val store = runtime.store
        val remaining = store.profiles.value.filterNot { it.id == profile.id }
        store.setProfiles(remaining)
        if (store.activeProfileId.value == profile.id) {
            // Deleting the last profile leaves activeProfileId null; the
            // controller rebuild then yields no layout and home falls back to
            // the global favorites.
            store.setActiveProfileId(remaining.firstOrNull()?.id)
        }
        runtime.profileController.refresh()
    }

    private fun switchToProfile(profile: BackupProfile) {
        if (!runtime.profileController.switchProfile(profile.id)) {
            Toast.makeText(
                this,
                getString(R.string.settings_profiles_switch_failed),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    /**
     * Persists new triage rules and pushes them to the live bridge so inline
     * previews, badges and the digest alarm update immediately (the bridge's
     * snapshot republish also re-arms the digest flush alarm).
     */
    private fun updateTriageRules(transform: (NotificationTriageRules) -> NotificationTriageRules) {
        val next = transform(runtime.store.triageRules.value)
        runtime.store.setTriageRules(next)
        runtime.notificationBridge.updateRules(next)
    }

    // region rows
    @Composable
    private fun SectionHeader(title: String) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
        )
    }

    /**
     * "Add bang" dialog: trigger is normalized to start with `!`; the template may
     * carry `{q}` for query substitution or omit it for a static quick link. The
     * scheme check matches the store boundary exactly — otherwise a `javascript:`
     * template would pass the dialog and then silently vanish in `setSearchBangs`.
     */
    @Composable
    private fun AddBangDialog(onDismiss: () -> Unit, onAdd: (SearchBang) -> Unit) {
        var trigger by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        var urlTemplate by remember { mutableStateOf("") }
        var attempted by remember { mutableStateOf(false) }

        val normalizedTrigger = trigger.trim().let { t ->
            if (t.startsWith("!")) t else "!$t"
        }
        val bang = runCatching {
            SearchBang(
                trigger = normalizedTrigger,
                name = name.trim(),
                urlTemplate = urlTemplate.trim(),
            )
        }.getOrNull()?.takeIf {
            dev.mercury.launcher.runtime.LauncherStateStore.isAllowedBangTemplate(it.urlTemplate)
        }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(getString(R.string.settings_bang_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = trigger,
                        onValueChange = { trigger = it },
                        label = { Text(getString(R.string.settings_bang_trigger)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(getString(R.string.settings_bang_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = urlTemplate,
                        onValueChange = { urlTemplate = it },
                        label = { Text(getString(R.string.settings_bang_url)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (attempted && bang == null) {
                        Text(
                            text = getString(R.string.settings_bang_invalid),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val valid = bang
                        if (valid != null) {
                            onAdd(valid)
                        } else {
                            attempted = true
                        }
                    },
                ) {
                    Text(getString(R.string.settings_bang_save))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(getString(R.string.settings_bang_cancel))
                }
            },
        )
    }

    @Composable
    private fun postureLabel(posture: DisplayPosture): String = when (posture) {
        DisplayPosture.PHONE_PORTRAIT -> getString(R.string.settings_posture_phone)
        DisplayPosture.FOLDABLE_COVER -> getString(R.string.settings_posture_cover)
        DisplayPosture.FOLDABLE_INNER -> getString(R.string.settings_posture_inner)
        DisplayPosture.DESKTOP_CONNECTED -> getString(R.string.settings_posture_desktop)
    }

    /** One context profile: tap the row to activate, buttons to edit/delete. */
    @Composable
    private fun ProfileRow(
        profile: BackupProfile,
        isActive: Boolean,
        onSelect: () -> Unit,
        onEdit: () -> Unit,
        onDelete: () -> Unit,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = isActive, onClick = onSelect)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onSelect),
            ) {
                Text(text = profile.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "${postureLabel(profile.posture)} · " +
                        getString(
                            R.string.settings_profiles_favorites_format,
                            profile.favoriteKeys.size,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isActive) {
                    Text(
                        text = getString(R.string.settings_profiles_active),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            TextButton(onClick = onEdit) {
                Text(getString(R.string.settings_profiles_edit))
            }
            TextButton(onClick = onDelete) {
                Text(
                    text = getString(R.string.settings_profiles_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    /** Name + posture editor shared by profile creation and rename. */
    @Composable
    private fun ProfileEditDialog(
        initialName: String,
        initialPosture: DisplayPosture,
        onDismiss: () -> Unit,
        onSave: (String, DisplayPosture) -> Unit,
    ) {
        var name by remember { mutableStateOf(initialName) }
        var posture by remember { mutableStateOf(initialPosture) }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(getString(R.string.settings_profiles_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(getString(R.string.settings_profiles_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = getString(R.string.settings_profiles_posture),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    DisplayPosture.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { posture = option }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = posture == option,
                                onClick = { posture = option },
                            )
                            Text(text = postureLabel(option))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { onSave(name.trim(), posture) },
                    enabled = name.isNotBlank(),
                ) {
                    Text(getString(R.string.settings_bang_save))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(getString(R.string.settings_bang_cancel))
                }
            },
        )
    }

    /** Plugin list row: name/id/capabilities plus an enable-disable toggle. */
    @Composable
    private fun PluginEntryRow(
        title: String,
        subtitle: String,
        badge: String?,
        enabled: Boolean,
        onToggle: (() -> Unit)?,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                badge?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (onToggle != null) {
                TextButton(onClick = onToggle) {
                    Text(
                        text = getString(
                            if (enabled) {
                                R.string.settings_plugins_disable
                            } else {
                                R.string.settings_plugins_enable
                            },
                        ),
                    )
                }
            }
        }
    }

    /**
     * Enable confirmation: states that typed search text is sent to the plugin
     * and whether the plugin declares network use, per the bridge contract.
     */
    @Composable
    private fun PluginEnableDialog(
        plugin: DiscoveredPlugin,
        onDismiss: () -> Unit,
        onConfirm: () -> Unit,
    ) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(getString(R.string.settings_plugins_enable_title, plugin.displayName))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(getString(R.string.settings_plugins_enable_disclosure, plugin.displayName))
                    if (plugin.requiresNetwork) {
                        Text(
                            text = getString(R.string.settings_plugins_enable_network),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onConfirm) {
                    Text(getString(R.string.settings_plugins_enable))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(getString(R.string.settings_bang_cancel))
                }
            },
        )
    }

    @Composable
    private fun SectionDivider() {
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }

    @Composable
    private fun PermissionRow(
        title: String,
        subtitle: String,
        granted: Boolean,
        onOpen: () -> Unit,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = getString(
                        if (granted) R.string.status_granted else R.string.status_not_granted,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (granted) {
                        Color(0xFF8FDBA8)
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
            OutlinedButton(onClick = onOpen) {
                Text(getString(R.string.settings_open))
            }
        }
    }

    @Composable
    private fun ActionRow(
        title: String,
        subtitle: String,
        actionLabel: String,
        onAction: () -> Unit,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }

    /**
     * Downloadable-font row: shows a download/retry affordance until the font is
     * locally Ready, then behaves as a plain selectable row. Download progress and
     * errors come from FontManager's per-font state flow.
     */
    @Composable
    private fun DownloadableFontRow(
        font: FontCatalog.DownloadableFont,
        selected: Boolean,
        onSelect: () -> Unit,
        downloadStateFlow: kotlinx.coroutines.flow.StateFlow<FontDownloadState>,
        onDownload: () -> Unit,
    ) {
        val state by downloadStateFlow.collectAsState()
        when (val s = state) {
            is FontDownloadState.Ready -> SelectableRow(
                title = font.displayName,
                subtitle = font.designNotes,
                selected = selected,
                onSelect = onSelect,
            )
            is FontDownloadState.Downloading -> ActionRow(
                title = font.displayName,
                subtitle = if (s.totalBytes > 0) {
                    getString(R.string.settings_font_downloading) + " " + (s.bytesReceived * 100 / s.totalBytes) + "%"
                } else {
                    getString(R.string.settings_font_downloading)
                },
                actionLabel = "…",
                onAction = {},
            )
            is FontDownloadState.Error -> ActionRow(
                title = font.displayName,
                subtitle = getString(R.string.settings_font_error_format),
                actionLabel = getString(R.string.settings_font_download),
                onAction = onDownload,
            )
            else -> ActionRow(
                title = font.displayName,
                subtitle = font.designNotes,
                actionLabel = getString(R.string.settings_font_download),
                onAction = onDownload,
            )
        }
    }

    /** Per-app usage row for the Usage dashboard section, same styling as other settings rows. */
    @Composable
    private fun UsageStatRow(
        title: String,
        minutesToday: Int,
        minutesWeek: Int,
        launchCount: Int,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = getString(R.string.settings_usage_row_format, minutesToday, minutesWeek),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = getString(R.string.settings_usage_launches_format, launchCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    @Composable
    private fun SelectableRow(
        title: String,
        subtitle: String?,
        selected: Boolean,
        onSelect: () -> Unit,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onSelect)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.bodyLarge)
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            RadioButton(selected = selected, onClick = onSelect)
        }
    }

    @Composable
    private fun ExpandableRow(title: String, selected: Int, expanded: Boolean, onToggle: () -> Unit) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = getString(R.string.settings_selected_count, selected),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(getString(if (expanded) R.string.settings_collapse else R.string.settings_choose))
        }
    }

    @Composable
    private fun CheckRow(
        title: String,
        subtitle: String?,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCheckedChange(!checked) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.bodyLarge)
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        }
    }

    @Composable
    private fun SwitchRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }

    @Composable
    private fun SliderRow(
        title: String,
        value: Float,
        range: ClosedFloatingPointRange<Float>,
        enabled: Boolean,
        onValueChange: (Float) -> Unit,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onValueChange,
                valueRange = range,
                enabled = enabled,
            )
        }
    }
    // endregion

    // region platform queries
    private data class IconPackApp(val packageName: String, val label: String)

    /**
     * Hidden ids can be canonical ids (`pkg/activity#PROFILE`) or bare package names;
     * fall back to the raw id when the app is no longer installed.
     */
    private fun resolveAppLabel(apps: List<AppEntry>, id: String): String =
        apps.firstOrNull { it.key.toCanonicalId() == id || it.key.packageName == id }
            ?.effectiveLabel ?: id

    /**
     * Installed icon packs advertise theme intent filters on their activities.
     * No dedicated helper exists in `platform.android`, so we probe the classic
     * launcher theme actions directly.
     */
    private fun queryIconPacks(): List<IconPackApp> {
        val pm = packageManager
        val packs = LinkedHashMap<String, String>()
        for (action in ICON_PACK_ACTIONS) {
            val infos = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(Intent(action), PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(Intent(action), 0)
                }
            }.getOrDefault(emptyList())
            infos.forEach { info ->
                val pkg = info.activityInfo?.packageName ?: return@forEach
                if (pkg != packageName) {
                    packs.putIfAbsent(pkg, runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg))
                }
            }
        }
        return packs.map { (pkg, label) -> IconPackApp(pkg, label) }
            .sortedBy { it.label.lowercase() }
    }

    /** Whether [MercuryLockScreenAccessibilityService] is currently enabled by the user. */
    private fun isLockScreenServiceEnabled(): Boolean {
        val enabled = runCatching {
            Settings.Secure.getString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        }.getOrNull() ?: return false
        return SystemPermissionGate.flattenedListContainsComponent(
            enabled,
            ComponentName(this, MercuryLockScreenAccessibilityService::class.java),
        )
    }

    private fun searchPermissions(): Array<String> =
        mutableListOf(
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.READ_CALENDAR,
        ).apply {
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                add(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.toTypedArray()

    private fun hasSearchPermissions(): Boolean =
        searchPermissions().all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    // endregion

    companion object {
        /** Cap on rendered usage rows so the settings list stays scannable. */
        private const val USAGE_DASHBOARD_ROW_COUNT = 15

        private val ICON_PACK_ACTIONS = listOf(
            "org.adw.launcher.THEMES",
            "com.gau.go.launcherex.theme",
            "com.anddoes.launcher.THEME",
            "app.lawnchair.icons.THEMED_ICON",
            "com.novalauncher.THEME",
        )
    }
}
