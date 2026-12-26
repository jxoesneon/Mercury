package dev.mercury.launcher.runtime

import android.content.Context
import dev.mercury.launcher.core.backup.BackupDomainMapper
import dev.mercury.launcher.core.backup.BackupProfile
import dev.mercury.launcher.core.backup.MercuryBackup
import dev.mercury.launcher.core.backup.MercuryBackupV1
import dev.mercury.launcher.core.backup.MercuryBackupV2
import dev.mercury.launcher.core.notifications.NotificationTriageRules
import dev.mercury.launcher.core.search.SearchBang
import dev.mercury.launcher.core.wellbeing.WellbeingPolicy
import dev.mercury.launcher.domain.model.ContextMode
import dev.mercury.launcher.domain.model.ContextProfileConfig
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import dev.mercury.launcher.domain.model.HomeConfiguration
import dev.mercury.launcher.domain.model.IconOverridePreference
import dev.mercury.launcher.domain.model.IconPackPreference
import dev.mercury.launcher.domain.model.ThemePreference
import dev.mercury.launcher.domain.model.IconShape
import dev.mercury.launcher.domain.model.ClockStyle
import dev.mercury.launcher.domain.model.ColorMode
import dev.mercury.launcher.domain.model.LauncherPreferences
import dev.mercury.launcher.domain.model.NotificationRulesPreference
import dev.mercury.launcher.domain.model.PinnedShortcutEntry
import dev.mercury.launcher.domain.model.PopupFolder
import dev.mercury.launcher.domain.model.PostureLayoutConfig
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.domain.model.SearchBangPreference
import dev.mercury.launcher.domain.model.WellbeingPreference
import dev.mercury.launcher.domain.model.WidgetSlot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Recorded local launch telemetry. Never leaves the device. */
data class LaunchStat(
    val count: Int,
    val lastLaunchedEpochMs: Long,
)

/**
 * On-device persistence for everything the stock [dev.mercury.launcher.platform.android]
 * adapters do not own: favorites order, hidden apps, renames, popup folders, widget slots,
 * handedness, notification triage rules, wellbeing policy, custom search bangs, context
 * profiles and local launch stats.
 *
 * Backed by SharedPreferences + org.json so it needs no extra dependencies and fails closed:
 * a corrupt value falls back to the safe default rather than crashing the HOME activity.
 */
class LauncherStateStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // region Favorites
    private val _favorites = MutableStateFlow(loadIdList(KEY_FAVORITES))
    val favorites: StateFlow<List<String>> = _favorites.asStateFlow()

    fun setFavorites(canonicalIds: List<String>) {
        _favorites.value = canonicalIds.filter { it.isNotBlank() }.distinct()
        persistIdList(KEY_FAVORITES, _favorites.value)
    }
    // endregion

    // region Hidden apps
    private val _hiddenIds = MutableStateFlow(loadIdList(KEY_HIDDEN).toSet())
    val hiddenIds: StateFlow<Set<String>> = _hiddenIds.asStateFlow()

    fun setHiddenIds(ids: Set<String>) {
        _hiddenIds.value = ids.filter { it.isNotBlank() }.toSet()
        persistIdList(KEY_HIDDEN, _hiddenIds.value.toList())
    }

    fun setHidden(canonicalIdOrPackage: String, hidden: Boolean) {
        val next = if (hidden) _hiddenIds.value + canonicalIdOrPackage else _hiddenIds.value - canonicalIdOrPackage
        setHiddenIds(next)
    }
    // endregion

    // region Renames
    private val _renames = MutableStateFlow(loadStringMap(KEY_RENAMES))
    val renames: StateFlow<Map<String, String>> = _renames.asStateFlow()

    fun setRenames(map: Map<String, String>) {
        _renames.value = map.filterKeys { it.isNotBlank() }
        persistStringMap(KEY_RENAMES, _renames.value)
    }

    fun rename(canonicalIdOrPackage: String, label: String?) {
        val next = _renames.value.toMutableMap()
        if (label.isNullOrBlank()) next.remove(canonicalIdOrPackage) else next[canonicalIdOrPackage] = label
        setRenames(next)
    }
    // endregion

    // region Folders
    private val _folders = MutableStateFlow(loadFolders())
    val folders: StateFlow<List<PopupFolder>> = _folders.asStateFlow()

    fun setFolders(folders: List<PopupFolder>) {
        _folders.value = folders
        val arr = JSONArray()
        folders.forEach { f ->
            arr.put(
                JSONObject()
                    .put("id", f.id)
                    .put("name", f.name)
                    .put("appKeys", JSONArray(f.appKeys))
                    .put("hideMembersFromAllApps", f.hideMembersFromAllApps)
                    .put("widgetIds", JSONArray(f.widgetIds)),
            )
        }
        prefs.edit().putString(KEY_FOLDERS, arr.toString()).apply()
    }

    /**
     * Inserts or updates [folder] in the RAW stored list, keyed by id:
     * an existing folder keeps its position (the old filterNot+append moved
     * every edited folder to the end, scrambling user-arranged order), and a
     * new folder appends. Member keys are deduped after canonicalization so
     * canonical/bare-package duplicates cannot double-count an app.
     *
     * Members are stored verbatim — never projected through the catalog — so
     * apps that are temporarily unresolvable (locked private space, mid-update,
     * uninstalled-then-reinstalled) survive edits to unrelated folder fields.
     */
    fun upsertFolder(folder: PopupFolder) {
        val normalized = folder.copy(appKeys = dedupeMemberKeys(folder.appKeys))
        val current = _folders.value
        val index = current.indexOfFirst { it.id == normalized.id }
        setFolders(
            if (index >= 0) {
                current.toMutableList().apply { set(index, normalized) }
            } else {
                current + normalized
            },
        )
    }

    /**
     * Member-key dedupe on insertion: keys may arrive as canonical ids
     * (`pkg/activity#PROFILE`) or bare package/component forms from imported
     * backups; exact duplicates collapse and blank keys drop. Canonicalization
     * beyond trim+dedupe deliberately does NOT rewrite bare forms — resolution
     * to canonical ids requires the live catalog, which the store must not
     * depend on (same reason members survive while unresolvable).
     */
    private fun dedupeMemberKeys(keys: List<String>): List<String> =
        keys.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /**
     * Mutates the raw stored folder with [folderId] in place, preserving
     * position and every member key the transform does not explicitly touch.
     * Prefer this over read-modify-write of a UI-projected folder: projected
     * folders drop unresolvable members, and writing them back would erase
     * those members permanently.
     */
    fun updateFolder(folderId: String, transform: (PopupFolder) -> PopupFolder) {
        val current = _folders.value
        val index = current.indexOfFirst { it.id == folderId }
        if (index < 0) return
        val transformed = transform(current[index])
        val updated = transformed.copy(
            id = folderId,
            appKeys = dedupeMemberKeys(transformed.appKeys),
        )
        setFolders(current.toMutableList().apply { set(index, updated) })
    }

    fun removeFolder(folderId: String) {
        setFolders(_folders.value.filterNot { it.id == folderId })
    }
    // endregion

    // region Widget slots
    private val _widgetSlots = MutableStateFlow(loadWidgetSlots())
    val widgetSlots: StateFlow<List<WidgetSlot>> = _widgetSlots.asStateFlow()

    fun setWidgetSlots(slots: List<WidgetSlot>) {
        _widgetSlots.value = slots
        val arr = JSONArray()
        slots.forEach { s ->
            arr.put(
                JSONObject()
                    .put("appWidgetId", s.appWidgetId)
                    .put("providerComponent", s.providerComponent)
                    .put("minWidthDp", s.minWidthDp)
                    .put("minHeightDp", s.minHeightDp)
                    .put("pageIndex", s.pageIndex)
                    .put("columnSpan", s.columnSpan)
                    .put("rowSpan", s.rowSpan),
            )
        }
        prefs.edit().putString(KEY_WIDGETS, arr.toString()).apply()
    }

    fun addWidgetSlot(slot: WidgetSlot) {
        setWidgetSlots(_widgetSlots.value.filterNot { it.appWidgetId == slot.appWidgetId } + slot)
    }

    fun removeWidgetSlot(appWidgetId: Int) {
        setWidgetSlots(_widgetSlots.value.filterNot { it.appWidgetId == appWidgetId })
    }

    /** Applies [transform] to the slot with [appWidgetId]; no-op when absent. */
    fun updateWidgetSlot(appWidgetId: Int, transform: (WidgetSlot) -> WidgetSlot) {
        setWidgetSlots(
            _widgetSlots.value.map {
                if (it.appWidgetId == appWidgetId) transform(it) else it
            },
        )
    }
    // endregion

    // region Handedness
    private val _handedness = MutableStateFlow(
        runCatching { Handedness.valueOf(prefs.getString(KEY_HANDEDNESS, null).orEmpty()) }
            .getOrDefault(Handedness.RIGHT),
    )
    val handedness: StateFlow<Handedness> = _handedness.asStateFlow()

    fun setHandedness(value: Handedness) {
        _handedness.value = value
        prefs.edit().putString(KEY_HANDEDNESS, value.name).apply()
    }
    // endregion

    // region Launch metadata
    private val _showLaunchMetadata = MutableStateFlow(prefs.getBoolean(KEY_LAUNCH_METADATA, false))
    val showLaunchMetadata: StateFlow<Boolean> = _showLaunchMetadata.asStateFlow()

    fun setShowLaunchMetadata(enabled: Boolean) {
        _showLaunchMetadata.value = enabled
        prefs.edit().putBoolean(KEY_LAUNCH_METADATA, enabled).apply()
    }
    // endregion

    // region Notification triage rules
    private val _triageRules = MutableStateFlow(loadTriageRules())
    val triageRules: StateFlow<NotificationTriageRules> = _triageRules.asStateFlow()

    fun setTriageRules(rules: NotificationTriageRules) {
        _triageRules.value = rules
        val obj = JSONObject()
            .put("digestIntervalMinutes", rules.digestIntervalMinutes)
            .put("whitelistMode", rules.whitelistMode)
            .put("whitelistedPackages", JSONArray(rules.whitelistedPackages.toList()))
            .put("mutedPackages", JSONArray(rules.mutedPackages.toList()))
            .put("showMinimalBadgesOnly", rules.showMinimalBadgesOnly)
        prefs.edit().putString(KEY_TRIAGE_RULES, obj.toString()).apply()
    }
    // endregion

    // region Wellbeing policy
    private val _wellbeingPolicy = MutableStateFlow(loadWellbeingPolicy())
    val wellbeingPolicy: StateFlow<WellbeingPolicy> = _wellbeingPolicy.asStateFlow()

    fun setWellbeingPolicy(policy: WellbeingPolicy) {
        _wellbeingPolicy.value = policy
        val obj = JSONObject()
            .put("enabled", policy.enabled)
            .put("gentleNudgeMinutes", policy.gentleNudgeMinutes)
            .put("strictLaunchDelaySeconds", policy.strictLaunchDelaySeconds)
            .put("strictPackages", JSONArray(policy.strictPackages.toList()))
            .put("quietStartHour", policy.quietStartHour)
            .put("quietEndHour", policy.quietEndHour)
        prefs.edit().putString(KEY_WELLBEING, obj.toString()).apply()
    }
    // endregion

    // region Custom search bangs (user-defined, on top of the built-in catalog)
    private val _searchBangs = MutableStateFlow(loadBangs())
    val searchBangs: StateFlow<List<SearchBang>> = _searchBangs.asStateFlow()

    /**
     * Store-boundary validation: bang templates launch through the browser, so
     * only http/https templates are accepted — imported or hand-edited bangs
     * carrying `file:`, `intent:`, `javascript:` or other schemes are dropped
     * cleanly instead of becoming an arbitrary-scheme launch vector.
     */
    fun setSearchBangs(bangs: List<SearchBang>) {
        val validated = bangs.filter { isAllowedBangTemplate(it.urlTemplate) }
        _searchBangs.value = validated
        val arr = JSONArray()
        validated.forEach { b ->
            arr.put(JSONObject().put("trigger", b.trigger).put("name", b.name).put("urlTemplate", b.urlTemplate))
        }
        prefs.edit().putString(KEY_BANGS, arr.toString()).apply()
    }
    // endregion

    // region Currency rates (units per 1 USD, for offline "100 eur to usd" utility conversions)
    private val _currencyRates = MutableStateFlow(loadCurrencyRates())
    val currencyRates: StateFlow<Map<String, Double>> = _currencyRates.asStateFlow()

    /**
     * Replace the per-USD rates table (currency code -> units per 1 USD, lowercase
     * keys). Seeded with offline approximations; call again to refresh from a
     * trusted source. Non-positive or non-finite rates are dropped.
     */
    fun setCurrencyRates(rates: Map<String, Double>) {
        val clean = rates.mapNotNull { (code, rate) ->
            val key = code.trim().lowercase()
            if (key.isEmpty() || !rate.isFinite() || rate <= 0.0) null else key to rate
        }.toMap()
        _currencyRates.value = clean
        val obj = JSONObject()
        clean.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_CURRENCY_RATES, obj.toString()).apply()
    }
    // endregion

    // region Context profiles
    private val _profiles = MutableStateFlow(loadProfiles())
    val profiles: StateFlow<List<BackupProfile>> = _profiles.asStateFlow()

    fun setProfiles(profiles: List<BackupProfile>) {
        _profiles.value = profiles
        val arr = JSONArray()
        profiles.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("posture", p.posture.name)
                    .put("favoriteKeys", JSONArray(p.favoriteKeys)),
            )
        }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    private val _activeProfileId = MutableStateFlow(prefs.getString(KEY_ACTIVE_PROFILE, null))
    val activeProfileId: StateFlow<String?> = _activeProfileId.asStateFlow()

    fun setActiveProfileId(id: String?) {
        _activeProfileId.value = id
        prefs.edit().putString(KEY_ACTIVE_PROFILE, id).apply()
    }
    // endregion

    // region Launch stats (local-only usage weighting)
    private val _launchStats = MutableStateFlow(loadLaunchStats())
    val launchStats: StateFlow<Map<String, LaunchStat>> = _launchStats.asStateFlow()

    fun recordLaunch(canonicalId: String, nowEpochMs: Long = System.currentTimeMillis()) {
        if (canonicalId.isBlank()) return
        val prev = _launchStats.value[canonicalId]
        val next = _launchStats.value + (canonicalId to LaunchStat((prev?.count ?: 0) + 1, nowEpochMs))
        _launchStats.value = next
        persistLaunchStats(next)
    }
    // endregion

    // region Icon pack
    private val _activeIconPack = MutableStateFlow(prefs.getString(KEY_ICON_PACK, null))
    val activeIconPack: StateFlow<String?> = _activeIconPack.asStateFlow()

    fun setActiveIconPack(packageName: String?) {
        _activeIconPack.value = packageName?.takeIf { it.isNotBlank() }
        prefs.edit().putString(KEY_ICON_PACK, _activeIconPack.value).apply()
    }

    /** canonical id or "pkg/activity" -> "packPackage:drawableName" or bare drawable name. */
    private val _iconOverrides = MutableStateFlow(loadStringMap(KEY_ICON_OVERRIDES))
    val iconOverrides: StateFlow<Map<String, String>> = _iconOverrides.asStateFlow()

    fun setIconOverrides(map: Map<String, String>) {
        _iconOverrides.value = map.filterKeys { it.isNotBlank() }
        persistStringMap(KEY_ICON_OVERRIDES, _iconOverrides.value)
    }

    fun setIconOverride(canonicalIdOrComponent: String, spec: String?) {
        val next = _iconOverrides.value.toMutableMap()
        if (spec.isNullOrBlank()) next.remove(canonicalIdOrComponent) else next[canonicalIdOrComponent] = spec
        setIconOverrides(next)
    }

    private val _monochromeIcons = MutableStateFlow(prefs.getBoolean(KEY_MONOCHROME_ICONS, false))
    val monochromeIcons: StateFlow<Boolean> = _monochromeIcons.asStateFlow()

    fun setMonochromeIcons(enabled: Boolean) {
        _monochromeIcons.value = enabled
        prefs.edit().putBoolean(KEY_MONOCHROME_ICONS, enabled).apply()
    }

    // region Theme
    private val _themePreference = MutableStateFlow(loadThemePreference())
    val themePreference: StateFlow<ThemePreference> = _themePreference.asStateFlow()

    fun setThemePreference(theme: ThemePreference) {
        _themePreference.value = theme
        val obj = JSONObject()
            .put("iconShape", theme.iconShape.name)
            .put("iconSizePercent", theme.iconSizePercent)
            .put("normalizeUnthemed", theme.normalizeUnthemed)
            .put("colorMode", theme.colorMode.name)
            .put("fontId", theme.fontId)
            .put("clockStyle", theme.clockStyle.name)
        theme.themeColorOverride?.let { obj.put("themeColorOverride", it) }
        prefs.edit().putString(KEY_THEME, obj.toString()).apply()
    }

    private fun loadThemePreference(): ThemePreference {
        val raw = prefs.getString(KEY_THEME, null) ?: return ThemePreference()
        return runCatching {
            val obj = JSONObject(raw)
            ThemePreference(
                iconShape = obj.optString("iconShape").let { n ->
                    IconShape.entries.firstOrNull { it.name == n } ?: IconShape.SQUIRCLE
                },
                iconSizePercent = obj.optInt("iconSizePercent", 100),
                normalizeUnthemed = obj.optBoolean("normalizeUnthemed", true),
                colorMode = obj.optString("colorMode").let { n ->
                    ColorMode.entries.firstOrNull { it.name == n } ?: ColorMode.WALLPAPER
                },
                themeColorOverride = if (obj.has("themeColorOverride")) obj.getInt("themeColorOverride") else null,
                fontId = obj.optString("fontId").ifBlank { "system" },
                clockStyle = obj.optString("clockStyle").let { n ->
                    ClockStyle.entries.firstOrNull { it.name == n } ?: ClockStyle.OUTLINE
                },
            )
        }.getOrDefault(ThemePreference())
    }
    // endregion

    // region Pinned shortcuts (system pin-shortcut confirmations)
    private val _pinnedShortcuts = MutableStateFlow(loadPinnedShortcuts())
    val pinnedShortcuts: StateFlow<List<PinnedShortcutEntry>> = _pinnedShortcuts.asStateFlow()

    /**
     * Replaces the pinned-shortcut list verbatim. Entries are validated by the
     * domain model already; blank-label entries are allowed (a pin's title can
     * still be resolving when the user accepts).
     */
    fun setPinnedShortcuts(entries: List<PinnedShortcutEntry>) {
        _pinnedShortcuts.value = entries
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject()
                    .put("shortcutId", e.shortcutId)
                    .put("packageName", e.packageName)
                    .put("label", e.label)
                    .put("profileType", e.profileType.name),
            )
        }
        prefs.edit().putString(KEY_PINNED_SHORTCUTS, arr.toString()).apply()
    }

    /**
     * Insert-or-replace keyed by (packageName, shortcutId, profileType): a
     * re-pin of the same shortcut updates the stored label in place instead of
     * duplicating the row.
     */
    fun addPinnedShortcut(entry: PinnedShortcutEntry) {
        val current = _pinnedShortcuts.value
        val index = current.indexOfFirst {
            it.packageName == entry.packageName &&
                it.shortcutId == entry.shortcutId &&
                it.profileType == entry.profileType
        }
        setPinnedShortcuts(
            if (index >= 0) {
                current.toMutableList().apply { set(index, entry) }
            } else {
                current + entry
            },
        )
    }

    /** Unpin: drops the stored pin for the exact (package, id, profile) triple. */
    fun removePinnedShortcut(packageName: String, shortcutId: String, profileType: ProfileType? = null) {
        setPinnedShortcuts(
            _pinnedShortcuts.value.filterNot {
                it.packageName == packageName && it.shortcutId == shortcutId &&
                    (profileType == null || it.profileType == profileType)
            },
        )
    }

    /** Prunes stored pins belonging to [packageName]; null profile prunes all profiles. */
    fun removePinnedShortcutsForPackage(packageName: String, profileType: ProfileType? = null) {
        if (_pinnedShortcuts.value.none {
            it.packageName == packageName && (profileType == null || it.profileType == profileType)
        }
        ) {
            return
        }
        setPinnedShortcuts(
            _pinnedShortcuts.value.filterNot {
                it.packageName == packageName && (profileType == null || it.profileType == profileType)
            },
        )
    }
    // endregion

    /** Packages exempted from monochrome restyling; no settings UI yet — backup round-trip only. */
    private val _monochromeOptOuts = MutableStateFlow(loadIdList(KEY_MONO_OPTOUTS).toSet())
    val monochromeOptOuts: StateFlow<Set<String>> = _monochromeOptOuts.asStateFlow()

    fun setMonochromeOptOuts(packages: Set<String>) {
        _monochromeOptOuts.value = packages.filter { it.isNotBlank() }.toSet()
        persistIdList(KEY_MONO_OPTOUTS, _monochromeOptOuts.value.toList())
    }

    /** Whether the POST_NOTIFICATIONS runtime prompt has already been shown once. */
    var wasPostNotificationsPrompted: Boolean
        get() = prefs.getBoolean(KEY_POST_NOTIFS_PROMPTED, false)
        set(value) = prefs.edit().putBoolean(KEY_POST_NOTIFS_PROMPTED, value).apply()

    /** pluginId -> pinned signing-certificate SHA-256 for enabled plugins. */
    private val _enabledPluginPins = MutableStateFlow(loadStringMap(KEY_PLUGIN_PINS))
    val enabledPluginPins: StateFlow<Map<String, String>> = _enabledPluginPins.asStateFlow()

    fun setEnabledPluginPins(pins: Map<String, String>) {
        _enabledPluginPins.value = pins.filterKeys { it.isNotBlank() }
        persistStringMap(KEY_PLUGIN_PINS, _enabledPluginPins.value)
    }
    // endregion

    // region Backup interop

    /**
     * Applies any supported backup schema. Both v1 and v2 are normalized to
     * [LauncherPreferences] through [BackupDomainMapper] so this store keeps a
     * single apply path; v2 additionally restores icon-pack, quiet-hour,
     * widget-structure, and minimal-badge state that v1 cannot represent.
     */
    fun applyBackup(backup: MercuryBackup) {
        val preferences = when (backup) {
            is MercuryBackupV1 -> BackupDomainMapper.toPreferences(backup)
            is MercuryBackupV2 -> BackupDomainMapper.toPreferences(backup)
        }
        applyPreferences(preferences)
    }

    private fun applyPreferences(preferences: LauncherPreferences) {
        setHandedness(preferences.handedness)
        setFavorites(preferences.home.favoriteKeys)
        setFolders(preferences.home.folders)
        setHiddenIds(preferences.home.hiddenAppKeys)
        setRenames(preferences.home.renamedApps)
        // Unconditional like favorites/folders/hidden/renames: a backup whose
        // widget list is empty legitimately clears the current slots. Slots whose
        // host id could not be resolved (foreign backups without sourceAppWidgetId
        // materialize as id 0, which is never a real AppWidgetHost binding) are
        // dropped rather than collapsing into one another on the id-0 key.
        setWidgetSlots(preferences.home.widgetSlots.filter { it.appWidgetId > 0 })
        setTriageRules(
            runCatching {
                NotificationTriageRules(
                    digestIntervalMinutes = preferences.notificationRules.digestIntervalMinutes,
                    whitelistMode = preferences.notificationRules.whitelistMode,
                    whitelistedPackages = preferences.notificationRules.whitelistedPackages,
                    mutedPackages = preferences.notificationRules.mutedPackages,
                    showMinimalBadgesOnly = preferences.notificationRules.showMinimalBadgesOnly,
                )
            }.getOrDefault(NotificationTriageRules()),
        )
        setWellbeingPolicy(
            runCatching {
                WellbeingPolicy(
                    enabled = preferences.wellbeing.enabled,
                    gentleNudgeMinutes = preferences.wellbeing.gentleNudgeMinutes,
                    strictLaunchDelaySeconds = preferences.wellbeing.strictLaunchDelaySeconds,
                    strictPackages = preferences.wellbeing.strictPackages,
                    quietStartHour = preferences.wellbeing.quietStartHour,
                    quietEndHour = preferences.wellbeing.quietEndHour,
                )
            }.getOrDefault(WellbeingPolicy()),
        )
        setSearchBangs(
            preferences.searchBangs.mapNotNull { b ->
                runCatching { SearchBang(trigger = b.trigger, name = b.name, urlTemplate = b.urlTemplate) }.getOrNull()
            },
        )
        applyIconPackPreferences(preferences.iconPack)
        preferences.theme?.let { setThemePreference(it) }
        applyImportedProfiles(preferences)
    }

    /**
     * The store's icon-override value format is "packPackage:drawableName" (or a
     * bare drawable name from hand-edited legacy state); the preference model
     * splits the two fields, so conversion happens at this boundary.
     */
    private fun applyIconPackPreferences(iconPack: IconPackPreference) {
        setActiveIconPack(iconPack.activePackPackage)
        setMonochromeIcons(iconPack.monochromeEnabled)
        setMonochromeOptOuts(iconPack.monochromeOptOutPackages)
        setIconOverrides(
            iconPack.perAppOverrides.mapValues { (_, override) ->
                "${override.packPackage}:${override.drawableName}"
            },
        )
    }

    /**
     * Mercury's runtime model is the flat per-posture row ([BackupProfile])
     * expanded uniformly across postures by ProfileStateController, so imported
     * profiles collapse to that representation: favorites come from the active
     * posture's layout (or the first layout) and the row posture is the layout
     * posture. Mercury-authored backups always carry uniform layouts, making
     * this collapse lossless for round-trips of Mercury's own state.
     */
    private fun applyImportedProfiles(preferences: LauncherPreferences) {
        if (preferences.profiles.isEmpty()) {
            setProfiles(emptyList())
            // The active id must not dangle onto a profile the import just wiped.
            setActiveProfileId(null)
            return
        }
        val rows = preferences.profiles.mapNotNull { config ->
            val layout = config.postureLayouts[preferences.activePosture]
                ?: config.postureLayouts.values.firstOrNull()
                ?: return@mapNotNull null
            BackupProfile(
                id = config.id,
                name = config.name,
                posture = layout.posture,
                favoriteKeys = layout.favoriteKeys,
            )
        }
        setProfiles(rows)
        val activeId = preferences.activeProfileId.takeIf { id -> rows.any { it.id == id } }
            ?: _activeProfileId.value?.takeIf { id -> rows.any { it.id == id } }
            ?: rows.firstOrNull()?.id
        setActiveProfileId(activeId)
    }

    /**
     * Live display posture, fed by the integrator (MainActivity observes
     * `ProfileStateController.posture` and calls [setCurrentPosture]). The
     * store does not own posture detection — this is an export-time input so
     * [snapshotPreferences] no longer hardcodes PHONE_PORTRAIT. Defaults to
     * PHONE_PORTRAIT when never set.
     */
    @Volatile
    private var currentPosture: DisplayPosture = DisplayPosture.PHONE_PORTRAIT

    fun setCurrentPosture(posture: DisplayPosture) {
        currentPosture = posture
    }

    /** Snapshots the full persisted state as domain preferences for export. */
    fun snapshotPreferences(): LauncherPreferences {
        val rules = _triageRules.value
        val policy = _wellbeingPolicy.value
        return LauncherPreferences(
            handedness = _handedness.value,
            home = HomeConfiguration(
                favoriteKeys = _favorites.value,
                folders = _folders.value,
                hiddenAppKeys = _hiddenIds.value,
                renamedApps = _renames.value,
                widgetSlots = _widgetSlots.value,
            ),
            notificationRules = NotificationRulesPreference(
                digestIntervalMinutes = rules.digestIntervalMinutes,
                whitelistMode = rules.whitelistMode,
                whitelistedPackages = rules.whitelistedPackages,
                mutedPackages = rules.mutedPackages,
                showMinimalBadgesOnly = rules.showMinimalBadgesOnly,
            ),
            wellbeing = WellbeingPreference(
                enabled = policy.enabled,
                gentleNudgeMinutes = policy.gentleNudgeMinutes,
                strictLaunchDelaySeconds = policy.strictLaunchDelaySeconds,
                strictPackages = policy.strictPackages,
                quietStartHour = policy.quietStartHour,
                quietEndHour = policy.quietEndHour,
            ),
            searchBangs = _searchBangs.value.map { SearchBangPreference(it.trigger, it.name, it.urlTemplate) },
            iconPack = IconPackPreference(
                activePackPackage = _activeIconPack.value,
                perAppOverrides = _iconOverrides.value.mapNotNull { (key, spec) ->
                    val parts = spec.split(':', limit = 2)
                    if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                        key to IconOverridePreference(parts[0], parts[1])
                    } else {
                        null
                    }
                }.toMap(),
                monochromeEnabled = _monochromeIcons.value,
                monochromeOptOutPackages = _monochromeOptOuts.value,
            ),
            theme = _themePreference.value,
            activeProfileId = _activeProfileId.value ?: _profiles.value.firstOrNull()?.id ?: "default",
            activePosture = currentPosture,
            profiles = _profiles.value.mapNotNull { it.toContextProfileConfig() },
        )
    }

    /**
     * Exports the full state as a schema-v2 backup. The flat stored rows are
     * expanded uniformly across postures — exactly how the runtime consumes
     * them — so the export is a faithful representation of runtime behavior.
     */
    fun toBackup(nowEpochMs: Long = System.currentTimeMillis()): MercuryBackupV2 =
        BackupDomainMapper.fromPreferencesV2(snapshotPreferences(), nowEpochMs)

    private fun BackupProfile.toContextProfileConfig(): ContextProfileConfig? =
        runCatching {
            ContextProfileConfig(
                id = id,
                name = name,
                mode = ContextMode.DEFAULT,
                postureLayouts = DisplayPosture.entries.associateWith { p ->
                    PostureLayoutConfig(
                        posture = p,
                        favoriteKeys = favoriteKeys,
                        columnCount = when (p) {
                            DisplayPosture.FOLDABLE_INNER, DisplayPosture.DESKTOP_CONNECTED -> 2
                            DisplayPosture.PHONE_PORTRAIT, DisplayPosture.FOLDABLE_COVER -> 1
                        },
                        handedness = _handedness.value,
                        widgetSlots = emptyList(),
                    )
                },
            )
        }.getOrNull()
    // endregion

    // region loaders
    private fun loadIdList(key: String): List<String> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun persistIdList(key: String, ids: List<String>) {
        prefs.edit().putString(key, ids.joinToString("\n")).apply()
    }

    private fun loadStringMap(key: String): Map<String, String> {
        val raw = prefs.getString(key, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            obj.keys().asSequence().associateWith { obj.getString(it) }
        }.getOrDefault(emptyMap())
    }

    private fun persistStringMap(key: String, map: Map<String, String>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(key, obj.toString()).apply()
    }

    private fun loadFolders(): List<PopupFolder> {
        val raw = prefs.getString(KEY_FOLDERS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                runCatching {
                    PopupFolder(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        appKeys = readJsonStrings(o.optJSONArray("appKeys")),
                        hideMembersFromAllApps = o.optBoolean("hideMembersFromAllApps", false),
                        widgetIds = readJsonInts(o.optJSONArray("widgetIds")),
                    )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun loadWidgetSlots(): List<WidgetSlot> {
        val raw = prefs.getString(KEY_WIDGETS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                runCatching {
                    WidgetSlot(
                        appWidgetId = o.getInt("appWidgetId"),
                        providerComponent = o.getString("providerComponent"),
                        minWidthDp = o.getInt("minWidthDp").coerceAtLeast(1),
                        minHeightDp = o.getInt("minHeightDp").coerceAtLeast(1),
                        pageIndex = o.optInt("pageIndex", 0).coerceAtLeast(0),
                        columnSpan = o.optInt("columnSpan", 1).coerceAtLeast(1),
                        rowSpan = o.optInt("rowSpan", 1).coerceAtLeast(1),
                    )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun loadTriageRules(): NotificationTriageRules {
        val raw = prefs.getString(KEY_TRIAGE_RULES, null) ?: return NotificationTriageRules()
        return runCatching {
            val o = JSONObject(raw)
            NotificationTriageRules(
                digestIntervalMinutes = o.optInt("digestIntervalMinutes", 360),
                whitelistMode = o.optBoolean("whitelistMode", false),
                whitelistedPackages = readJsonStrings(o.optJSONArray("whitelistedPackages")).toSet(),
                mutedPackages = readJsonStrings(o.optJSONArray("mutedPackages")).toSet(),
                showMinimalBadgesOnly = o.optBoolean("showMinimalBadgesOnly", false),
            )
        }.getOrDefault(NotificationTriageRules())
    }

    private fun loadWellbeingPolicy(): WellbeingPolicy {
        val raw = prefs.getString(KEY_WELLBEING, null) ?: return WellbeingPolicy()
        return runCatching {
            val o = JSONObject(raw)
            WellbeingPolicy(
                enabled = o.optBoolean("enabled", true),
                gentleNudgeMinutes = o.optInt("gentleNudgeMinutes", 30),
                strictLaunchDelaySeconds = o.optInt("strictLaunchDelaySeconds", 0),
                strictPackages = readJsonStrings(o.optJSONArray("strictPackages")).toSet(),
                quietStartHour = o.optInt("quietStartHour", 22).coerceIn(0, 23),
                quietEndHour = o.optInt("quietEndHour", 7).coerceIn(0, 23),
            )
        }.getOrDefault(WellbeingPolicy())
    }

    private fun loadBangs(): List<SearchBang> {
        val raw = prefs.getString(KEY_BANGS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                runCatching {
                    SearchBang(
                        trigger = o.getString("trigger"),
                        name = o.getString("name"),
                        urlTemplate = o.getString("urlTemplate"),
                    )
                }.getOrNull()
            }.filter { isAllowedBangTemplate(it.urlTemplate) }
        }.getOrDefault(emptyList())
    }

    private fun loadCurrencyRates(): Map<String, Double> {
        val raw = prefs.getString(KEY_CURRENCY_RATES, null) ?: return DEFAULT_CURRENCY_RATES_PER_USD
        val parsed = runCatching {
            val obj = JSONObject(raw)
            obj.keys().asSequence().mapNotNull { k ->
                val v = obj.optDouble(k, Double.NaN)
                if (v.isFinite() && v > 0.0) k.lowercase() to v else null
            }.toMap()
        }.getOrDefault(emptyMap())
        return parsed.ifEmpty { DEFAULT_CURRENCY_RATES_PER_USD }
    }

    private fun loadProfiles(): List<BackupProfile> {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                runCatching {
                    BackupProfile(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        posture = DisplayPosture.valueOf(o.getString("posture")),
                        favoriteKeys = readJsonStrings(o.optJSONArray("favoriteKeys")),
                    )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun loadLaunchStats(): Map<String, LaunchStat> {
        val raw = prefs.getString(KEY_LAUNCH_STATS, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            obj.keys().asSequence().mapNotNull { k ->
                val o = obj.optJSONObject(k) ?: return@mapNotNull null
                k to LaunchStat(
                    count = o.optInt("count", 0).coerceAtLeast(0),
                    lastLaunchedEpochMs = o.optLong("last", 0L).coerceAtLeast(0L),
                )
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun persistLaunchStats(stats: Map<String, LaunchStat>) {
        val obj = JSONObject()
        stats.forEach { (k, v) ->
            obj.put(k, JSONObject().put("count", v.count).put("last", v.lastLaunchedEpochMs))
        }
        prefs.edit().putString(KEY_LAUNCH_STATS, obj.toString()).apply()
    }

    private fun loadPinnedShortcuts(): List<PinnedShortcutEntry> {
        val raw = prefs.getString(KEY_PINNED_SHORTCUTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                runCatching {
                    PinnedShortcutEntry(
                        shortcutId = o.getString("shortcutId"),
                        packageName = o.getString("packageName"),
                        label = o.optString("label", ""),
                        profileType = ProfileType.entries
                            .firstOrNull { it.name == o.optString("profileType") }
                            ?: ProfileType.PERSONAL,
                    )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun readJsonStrings(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }

    private fun readJsonInts(arr: JSONArray?): List<Int> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { arr.optInt(it) }
    }
    // endregion

    companion object {
        const val PREFS_NAME = "mercury_launcher_state"

        /**
         * Bang urlTemplate scheme gate: only http/https templates may be stored.
         * Bangs launch as browser intents, so exotic schemes (`file:`,
         * `javascript:`, `intent:`, `content:`) are an injection vector when a
         * backup is imported from an untrusted source.
         */
        fun isAllowedBangTemplate(urlTemplate: String): Boolean {
            val trimmed = urlTemplate.trim().lowercase()
            return trimmed.startsWith("http://") || trimmed.startsWith("https://")
        }
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_HIDDEN = "hidden_apps"
        private const val KEY_RENAMES = "renamed_apps"
        private const val KEY_FOLDERS = "folders"
        private const val KEY_WIDGETS = "widget_slots"
        private const val KEY_HANDEDNESS = "handedness"
        private const val KEY_TRIAGE_RULES = "triage_rules"
        private const val KEY_WELLBEING = "wellbeing_policy"
        private const val KEY_BANGS = "search_bangs"
        private const val KEY_PROFILES = "context_profiles"
        private const val KEY_THEME = "theme_preference"
        private const val KEY_ACTIVE_PROFILE = "active_profile_id"
        private const val KEY_LAUNCH_STATS = "launch_stats"
        private const val KEY_ICON_PACK = "active_icon_pack"
        private const val KEY_ICON_OVERRIDES = "icon_overrides"
        private const val KEY_MONOCHROME_ICONS = "monochrome_icons"
        private const val KEY_POST_NOTIFS_PROMPTED = "post_notifs_prompted"
        private const val KEY_MONO_OPTOUTS = "monochrome_optouts"
        private const val KEY_PLUGIN_PINS = "enabled_plugin_pins"
        private const val KEY_LAUNCH_METADATA = "show_launch_metadata"
        private const val KEY_CURRENCY_RATES = "currency_rates_per_usd"
        private const val KEY_PINNED_SHORTCUTS = "pinned_shortcuts"

        /**
         * Offline fallback conversion table: units of currency per 1 USD.
         * Approximate by design — refresh through [setCurrencyRates] when a
         * trusted source becomes available.
         */
        private val DEFAULT_CURRENCY_RATES_PER_USD = mapOf(
            "usd" to 1.0,
            "eur" to 0.92,
            "gbp" to 0.79,
            "jpy" to 149.0,
            "chf" to 0.88,
            "cad" to 1.36,
            "aud" to 1.52,
            "cny" to 7.25,
            "inr" to 83.0,
        )
    }
}
