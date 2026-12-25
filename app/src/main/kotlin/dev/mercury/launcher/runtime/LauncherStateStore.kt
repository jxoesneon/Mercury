package dev.mercury.launcher.runtime

import android.content.Context
import dev.mercury.launcher.core.backup.BackupFolder
import dev.mercury.launcher.core.backup.BackupNotificationRules
import dev.mercury.launcher.core.backup.BackupProfile
import dev.mercury.launcher.core.backup.BackupSearchBang
import dev.mercury.launcher.core.backup.BackupWellbeingConfig
import dev.mercury.launcher.core.backup.MercuryBackupV1
import dev.mercury.launcher.core.notifications.NotificationTriageRules
import dev.mercury.launcher.core.search.SearchBang
import dev.mercury.launcher.core.wellbeing.WellbeingPolicy
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import dev.mercury.launcher.domain.model.PopupFolder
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

    fun upsertFolder(folder: PopupFolder) {
        setFolders(_folders.value.filterNot { it.id == folder.id } + folder)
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
                    .put("pageIndex", s.pageIndex),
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

    fun setSearchBangs(bangs: List<SearchBang>) {
        _searchBangs.value = bangs
        val arr = JSONArray()
        bangs.forEach { b ->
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

    /** pluginId -> pinned signing-certificate SHA-256 for enabled plugins. */
    private val _enabledPluginPins = MutableStateFlow(loadStringMap(KEY_PLUGIN_PINS))
    val enabledPluginPins: StateFlow<Map<String, String>> = _enabledPluginPins.asStateFlow()

    fun setEnabledPluginPins(pins: Map<String, String>) {
        _enabledPluginPins.value = pins.filterKeys { it.isNotBlank() }
        persistStringMap(KEY_PLUGIN_PINS, _enabledPluginPins.value)
    }
    // endregion

    // region Backup interop
    fun applyBackup(backup: MercuryBackupV1) {
        setHandedness(backup.handedness)
        setFavorites(backup.favorites)
        setFolders(
            backup.folders.map {
                PopupFolder(id = it.id, name = it.name, appKeys = it.appKeys, hideMembersFromAllApps = it.hideMembersFromAllApps)
            },
        )
        setHiddenIds(backup.hiddenApps.toSet())
        setRenames(backup.renamedApps)
        setProfiles(backup.profiles)
        setTriageRules(
            runCatching {
                NotificationTriageRules(
                    digestIntervalMinutes = backup.notificationRules.digestIntervalMinutes,
                    whitelistMode = backup.notificationRules.whitelistMode,
                    whitelistedPackages = backup.notificationRules.whitelistedPackages.toSet(),
                    mutedPackages = backup.notificationRules.mutedPackages.toSet(),
                )
            }.getOrDefault(NotificationTriageRules()),
        )
        setWellbeingPolicy(
            runCatching {
                WellbeingPolicy(
                    enabled = backup.wellbeingConfig.enabled,
                    gentleNudgeMinutes = backup.wellbeingConfig.gentleNudgeMinutes,
                    strictLaunchDelaySeconds = backup.wellbeingConfig.strictLaunchDelaySeconds,
                    strictPackages = backup.wellbeingConfig.strictPackages.toSet(),
                )
            }.getOrDefault(WellbeingPolicy()),
        )
        setSearchBangs(
            backup.searchBangs.mapNotNull { b ->
                runCatching { SearchBang(trigger = b.trigger, name = b.name, urlTemplate = b.urlTemplate) }.getOrNull()
            },
        )
        val firstProfile = backup.profiles.firstOrNull()?.id
        if (firstProfile != null) setActiveProfileId(firstProfile)
    }

    fun toBackup(nowEpochMs: Long = System.currentTimeMillis()): MercuryBackupV1 {
        val rules = _triageRules.value
        val policy = _wellbeingPolicy.value
        return MercuryBackupV1(
            createdAtEpochMs = nowEpochMs,
            handedness = _handedness.value,
            favorites = _favorites.value,
            folders = _folders.value.map {
                BackupFolder(id = it.id, name = it.name, appKeys = it.appKeys, hideMembersFromAllApps = it.hideMembersFromAllApps)
            },
            hiddenApps = _hiddenIds.value.toList(),
            renamedApps = _renames.value,
            profiles = _profiles.value,
            notificationRules = BackupNotificationRules(
                digestIntervalMinutes = rules.digestIntervalMinutes,
                whitelistMode = rules.whitelistMode,
                whitelistedPackages = rules.whitelistedPackages.toList(),
                mutedPackages = rules.mutedPackages.toList(),
            ),
            wellbeingConfig = BackupWellbeingConfig(
                enabled = policy.enabled,
                gentleNudgeMinutes = policy.gentleNudgeMinutes,
                strictLaunchDelaySeconds = policy.strictLaunchDelaySeconds,
                strictPackages = policy.strictPackages.toList(),
            ),
            searchBangs = _searchBangs.value.map { BackupSearchBang(it.trigger, it.name, it.urlTemplate) },
        )
    }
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
            }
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
        private const val KEY_ACTIVE_PROFILE = "active_profile_id"
        private const val KEY_LAUNCH_STATS = "launch_stats"
        private const val KEY_ICON_PACK = "active_icon_pack"
        private const val KEY_ICON_OVERRIDES = "icon_overrides"
        private const val KEY_MONOCHROME_ICONS = "monochrome_icons"
        private const val KEY_PLUGIN_PINS = "enabled_plugin_pins"
        private const val KEY_LAUNCH_METADATA = "show_launch_metadata"
        private const val KEY_CURRENCY_RATES = "currency_rates_per_usd"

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
