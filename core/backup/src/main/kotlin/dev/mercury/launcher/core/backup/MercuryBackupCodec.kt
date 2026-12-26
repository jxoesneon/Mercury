package dev.mercury.launcher.core.backup

import dev.mercury.launcher.domain.model.ClockStyle
import dev.mercury.launcher.domain.model.ColorMode
import dev.mercury.launcher.domain.model.ContextMode
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import dev.mercury.launcher.domain.model.IconShape
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

const val MERCURY_BACKUP_V2_FORMAT: String = "mercury-backup-v2"

/** Common supertype for versioned backup payloads returned by the tolerant decoder. */
sealed interface MercuryBackup {
    val schemaVersion: Int
    val createdAtEpochMs: Long
}

data class BackupFolder(
    val id: String,
    val name: String,
    val appKeys: List<String>,
    val hideMembersFromAllApps: Boolean,
)

/** Legacy v1 flattened profile row. Use [BackupProfileV2] for complete context profiles. */
data class BackupProfile(
    val id: String,
    val name: String,
    val posture: DisplayPosture,
    val favoriteKeys: List<String>,
)

data class BackupNotificationRules(
    val digestIntervalMinutes: Int,
    val whitelistMode: Boolean,
    val whitelistedPackages: List<String>,
    val mutedPackages: List<String>,
    val showMinimalBadgesOnly: Boolean = false,
)

data class BackupWellbeingConfig(
    val enabled: Boolean,
    val gentleNudgeMinutes: Int,
    val strictLaunchDelaySeconds: Int,
    val strictPackages: List<String>,
    val quietStartHour: Int = 22,
    val quietEndHour: Int = 7,
)

data class BackupSearchBang(
    val trigger: String,
    val name: String,
    val urlTemplate: String,
)

/** Legacy schema model retained for migration import and compatibility. */
data class MercuryBackupV1(
    override val schemaVersion: Int = 1,
    override val createdAtEpochMs: Long,
    val handedness: Handedness = Handedness.RIGHT,
    val favorites: List<String>,
    val folders: List<BackupFolder>,
    val hiddenApps: List<String>,
    val renamedApps: Map<String, String>,
    val profiles: List<BackupProfile>,
    val notificationRules: BackupNotificationRules,
    val wellbeingConfig: BackupWellbeingConfig,
    val searchBangs: List<BackupSearchBang>,
) : MercuryBackup {
    init {
        require(schemaVersion == 1) { "Unsupported backup schemaVersion: $schemaVersion" }
        require(createdAtEpochMs >= 0L) { "createdAtEpochMs must be non-negative" }
        require(notificationRules.digestIntervalMinutes in 15..1440) { "digestIntervalMinutes must be 15..1440" }
        require(wellbeingConfig.gentleNudgeMinutes in 1..480) { "gentleNudgeMinutes must be 1..480" }
        require(wellbeingConfig.strictLaunchDelaySeconds in 0..120) { "strictLaunchDelaySeconds must be 0..120" }
    }
}

/**
 * Widget structure that can be restored by asking the user/system to re-add the
 * provider. [sourceAppWidgetId] is archival metadata only: Android app-widget
 * host ids are host-local and are not portable bindings after restore.
 */
data class BackupWidgetSlotStructure(
    val providerPackageName: String,
    val providerClassName: String,
    val minWidthDp: Int,
    val minHeightDp: Int,
    val columnSpan: Int = 1,
    val rowSpan: Int = 1,
    val pageIndex: Int = 0,
    val sourceAppWidgetId: Int? = null,
) {
    init {
        require(providerPackageName.isNotBlank()) { "providerPackageName must not be blank" }
        require(minWidthDp > 0 && minHeightDp > 0) { "widget dimensions must be positive" }
        require(columnSpan > 0 && rowSpan > 0) { "widget spans must be positive" }
        require(pageIndex >= 0) { "pageIndex must be non-negative" }
        require(sourceAppWidgetId == null || sourceAppWidgetId >= 0) { "sourceAppWidgetId must be non-negative" }
    }
}

/** v2 folder; host-local widget ids are archival source metadata, not rebindable ids. */
data class BackupFolderV2(
    val id: String,
    val name: String,
    val appKeys: List<String> = emptyList(),
    val hideMembersFromAllApps: Boolean = false,
    val hostLocalWidgetIds: List<Int> = emptyList(),
) {
    init {
        require(id.isNotBlank()) { "folder id must not be blank" }
        require(name.isNotBlank()) { "folder name must not be blank" }
        require(hostLocalWidgetIds.all { it >= 0 }) { "hostLocalWidgetIds must be non-negative" }
    }
}

data class BackupPostureLayoutV2(
    val posture: DisplayPosture,
    val favoriteKeys: List<String> = emptyList(),
    val columnCount: Int = 1,
    val handedness: Handedness = Handedness.RIGHT,
    val widgetSlots: List<BackupWidgetSlotStructure> = emptyList(),
) {
    init {
        require(columnCount in 1..4) { "columnCount must be in 1..4" }
    }
}

data class BackupProfileV2(
    val id: String,
    val name: String,
    val mode: ContextMode = ContextMode.DEFAULT,
    val triggerTag: String? = null,
    val postureLayouts: List<BackupPostureLayoutV2>,
) {
    init {
        require(id.isNotBlank()) { "profile id must not be blank" }
        require(name.isNotBlank()) { "profile name must not be blank" }
        require(postureLayouts.isNotEmpty()) { "postureLayouts must not be empty" }
    }
}

data class BackupIconOverride(
    val packPackage: String,
    val drawableName: String,
) {
    init {
        require(packPackage.isNotBlank()) { "packPackage must not be blank" }
        require(drawableName.isNotBlank()) { "drawableName must not be blank" }
    }
}

data class BackupIconPackConfig(
    val activePackPackage: String? = null,
    val perAppOverrides: Map<String, BackupIconOverride> = emptyMap(),
    val monochromeEnabled: Boolean = false,
    val monochromeOptOutPackages: List<String> = emptyList(),
)

data class BackupPrivateSpaceConfig(
    val hasPrivateProfile: Boolean = false,
    val isLocked: Boolean = false,
    val entryPointHiddenWhenLocked: Boolean = true,
)

/**
 * Theme/icon-appearance section of the v2 schema. Every field is optional on
 * decode so v2 payloads written before this section existed still import with
 * the [dev.mercury.launcher.domain.model.ThemePreference] companion defaults.
 */
data class BackupThemeConfig(
    val iconShape: IconShape = IconShape.SQUIRCLE,
    val iconSizePercent: Int = 100,
    val normalizeUnthemed: Boolean = true,
    val colorMode: ColorMode = ColorMode.WALLPAPER,
    val themeColorOverride: Int? = null,
    val fontId: String = "system",
    val clockStyle: ClockStyle = ClockStyle.OUTLINE,
) {
    init {
        require(iconSizePercent in 50..150) { "iconSizePercent must be in 50..150" }
        require(fontId.isNotBlank()) { "fontId must not be blank" }
    }
}

/** Complete lossless launcher snapshot schema, version 2. */
data class MercuryBackupV2(
    val format: String = MERCURY_BACKUP_V2_FORMAT,
    override val schemaVersion: Int = 2,
    override val createdAtEpochMs: Long,
    val handedness: Handedness = Handedness.RIGHT,
    val activeProfileId: String = "default",
    val activePosture: DisplayPosture = DisplayPosture.PHONE_PORTRAIT,
    val favorites: List<String> = emptyList(),
    val folders: List<BackupFolderV2> = emptyList(),
    val hiddenApps: List<String> = emptyList(),
    val renamedApps: Map<String, String> = emptyMap(),
    val widgetSlots: List<BackupWidgetSlotStructure> = emptyList(),
    val profiles: List<BackupProfileV2> = emptyList(),
    val notificationRules: BackupNotificationRules = BackupNotificationRules(360, false, emptyList(), emptyList()),
    val wellbeingConfig: BackupWellbeingConfig = BackupWellbeingConfig(false, 15, 0, emptyList()),
    val searchBangs: List<BackupSearchBang> = emptyList(),
    val iconPack: BackupIconPackConfig = BackupIconPackConfig(),
    val privateSpace: BackupPrivateSpaceConfig = BackupPrivateSpaceConfig(),
    val theme: BackupThemeConfig? = null,
) : MercuryBackup {
    init {
        require(format == MERCURY_BACKUP_V2_FORMAT) { "Unsupported backup format: $format" }
        require(schemaVersion == 2) { "Unsupported backup schemaVersion: $schemaVersion" }
        require(createdAtEpochMs >= 0L) { "createdAtEpochMs must be non-negative" }
        require(activeProfileId.isNotBlank()) { "activeProfileId must not be blank" }
        require(notificationRules.digestIntervalMinutes in 15..1440) { "digestIntervalMinutes must be 15..1440" }
        require(wellbeingConfig.gentleNudgeMinutes in 1..480) { "gentleNudgeMinutes must be 1..480" }
        require(wellbeingConfig.strictLaunchDelaySeconds in 0..120) { "strictLaunchDelaySeconds must be 0..120" }
        require(wellbeingConfig.quietStartHour in 0..23 && wellbeingConfig.quietEndHour in 0..23) {
            "quiet hours must be in 0..23"
        }
    }
}

object MercuryBackupCodec {
    const val BACKUP_ENTRY_V1: String = "mercury-backup-v1.json"
    const val BACKUP_ENTRY_V2: String = "mercury-backup-v2.json"
    const val FORMAT_V2: String = MERCURY_BACKUP_V2_FORMAT
    const val MAX_DECOMPRESSED_BYTES: Int = 32 * 1024 * 1024

    private val json = Json { prettyPrint = false }

    /** Encodes a complete v2 backup. Output object keys and set-derived arrays are deterministic. */
    fun encodeJson(backup: MercuryBackupV2): String {
        val root = buildJsonObject {
            put("format", FORMAT_V2)
            put("schemaVersion", backup.schemaVersion)
            put("createdAtEpochMs", backup.createdAtEpochMs)
            put("handedness", backup.handedness.name)
            put("activeProfileId", backup.activeProfileId)
            put("activePosture", backup.activePosture.name)
            put("favorites", stringArray(backup.favorites))
            put("folders", buildJsonArray { backup.folders.forEach { add(folderJson(it)) } })
            put("hiddenApps", stringArray(backup.hiddenApps.sorted()))
            put("renamedApps", stringMapJson(backup.renamedApps))
            put("widgetSlots", buildJsonArray { backup.widgetSlots.forEach { add(widgetJson(it)) } })
            put("profiles", buildJsonArray { backup.profiles.forEach { add(profileJson(it)) } })
            put("notificationRules", notificationRulesJson(backup.notificationRules))
            put("wellbeingConfig", wellbeingJson(backup.wellbeingConfig))
            put("searchBangs", buildJsonArray { backup.searchBangs.forEach { add(searchBangJson(it)) } })
            put("iconPack", iconPackJson(backup.iconPack))
            put("privateSpace", privateSpaceJson(backup.privateSpace))
            backup.theme?.let { put("theme", themeJson(it)) }
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    /**
     * Compatibility export for callers still holding the legacy model. All new
     * archives are schema v2 even when the input came from a v1 in-memory model.
     */
    fun encodeJson(backup: MercuryBackupV1): String = encodeJson(backup.toV2())

    /**
     * Decodes either v1 or v2 JSON. Returns null for malformed JSON, unsupported
     * versions, invalid enum/version markers, or structurally unusable payloads.
     */
    fun decodeJson(raw: String): MercuryBackup? {
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        return runCatching {
            val version = obj.int("schemaVersion", 0)
            val format = obj.string("format")
            when {
                version == 1 -> decodeV1Object(obj)
                version == 2 && (format == null || format == FORMAT_V2) -> decodeV2Object(obj)
                version == 0 && format == FORMAT_V2 -> decodeV2Object(obj)
                else -> null
            }
        }.getOrNull()
    }

    fun encodeZip(backup: MercuryBackupV2): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry(BACKUP_ENTRY_V2))
            zos.write(encodeJson(backup).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    /** Compatibility export; writes a v2 archive as all new exports must. */
    fun encodeZip(backup: MercuryBackupV1): ByteArray = encodeZip(backup.toV2())

    /** Decodes a v1/v2 zip archive, or null on any corrupt, missing, oversized, or truncated payload. */
    fun decodeZip(zipBytes: ByteArray): MercuryBackup? = runCatching {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name == BACKUP_ENTRY_V1 || entry.name == BACKUP_ENTRY_V2) {
                    val bytes = readEntryBounded(zis) ?: return@use null
                    return@use decodeJson(bytes.toString(Charsets.UTF_8))
                }
            }
            null
        }
    }.getOrNull()

    private fun readEntryBounded(zis: ZipInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = zis.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_DECOMPRESSED_BYTES) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun decodeV1Object(obj: JsonObject): MercuryBackupV1 {
        return MercuryBackupV1(
            schemaVersion = 1,
            createdAtEpochMs = obj.long("createdAtEpochMs", 0L).coerceAtLeast(0L),
            handedness = enumOrDefault(obj.string("handedness"), Handedness.RIGHT),
            favorites = obj.stringList("favorites"),
            folders = decodeLegacyFolders(obj["folders"].asArray()),
            hiddenApps = obj.stringList("hiddenApps"),
            renamedApps = obj.stringMap("renamedApps"),
            profiles = decodeLegacyProfiles(obj["profiles"].asArray()),
            notificationRules = decodeNotificationRules(obj["notificationRules"].asObject()),
            wellbeingConfig = decodeWellbeing(obj["wellbeingConfig"].asObject()),
            searchBangs = decodeSearchBangs(obj["searchBangs"].asArray()),
        )
    }

    private fun decodeV2Object(obj: JsonObject): MercuryBackupV2 {
        return MercuryBackupV2(
            createdAtEpochMs = obj.long("createdAtEpochMs", 0L).coerceAtLeast(0L),
            handedness = enumOrDefault(obj.string("handedness"), Handedness.RIGHT),
            activeProfileId = obj.string("activeProfileId")?.takeIf { it.isNotBlank() } ?: "default",
            activePosture = enumOrDefault(obj.string("activePosture"), DisplayPosture.PHONE_PORTRAIT),
            favorites = obj.stringList("favorites"),
            folders = decodeFoldersV2(obj["folders"].asArray()),
            hiddenApps = obj.stringList("hiddenApps").sorted(),
            renamedApps = obj.stringMap("renamedApps"),
            widgetSlots = decodeWidgetSlots(obj["widgetSlots"].asArray()),
            profiles = decodeProfilesV2(obj["profiles"].asArray()),
            notificationRules = decodeNotificationRules(obj["notificationRules"].asObject()),
            wellbeingConfig = decodeWellbeing(obj["wellbeingConfig"].asObject()),
            searchBangs = decodeSearchBangs(obj["searchBangs"].asArray()).distinctBy { it.trigger.lowercase() },
            iconPack = decodeIconPack(obj["iconPack"].asObject()),
            privateSpace = decodePrivateSpace(obj["privateSpace"].asObject()),
            theme = obj["theme"].asObject()?.let(::decodeTheme),
        )
    }

    private fun decodeLegacyFolders(array: JsonArray?): List<BackupFolder> = array.orEmpty().mapNotNull { element ->
        val f = element.asObject() ?: return@mapNotNull null
        val id = f.string("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val name = f.string("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        BackupFolder(
            id = id,
            name = name,
            appKeys = f.stringList("appKeys"),
            hideMembersFromAllApps = f.boolean("hideMembersFromAllApps", false),
        )
    }

    private fun decodeLegacyProfiles(array: JsonArray?): List<BackupProfile> = array.orEmpty().mapNotNull { element ->
        val p = element.asObject() ?: return@mapNotNull null
        val id = p.string("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val name = p.string("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        BackupProfile(
            id = id,
            name = name,
            posture = enumOrDefault(p.string("posture"), DisplayPosture.PHONE_PORTRAIT),
            favoriteKeys = p.stringList("favoriteKeys"),
        )
    }

    private fun decodeFoldersV2(array: JsonArray?): List<BackupFolderV2> = array.orEmpty().mapNotNull { element ->
        val f = element.asObject() ?: return@mapNotNull null
        runCatching {
            BackupFolderV2(
                id = f.string("id")?.takeIf { it.isNotBlank() } ?: return@runCatching null,
                name = f.string("name")?.takeIf { it.isNotBlank() } ?: return@runCatching null,
                appKeys = f.stringList("appKeys"),
                hideMembersFromAllApps = f.boolean("hideMembersFromAllApps", false),
                hostLocalWidgetIds = f.intList("sourceHostWidgetIds"),
            )
        }.getOrNull()
    }

    private fun decodeWidgetSlots(array: JsonArray?): List<BackupWidgetSlotStructure> = array.orEmpty().mapNotNull { element ->
        val w = element.asObject() ?: return@mapNotNull null
        runCatching {
            BackupWidgetSlotStructure(
                providerPackageName = w.string("providerPackageName")?.takeIf { it.isNotBlank() } ?: return@runCatching null,
                providerClassName = w.string("providerClassName").orEmpty(),
                minWidthDp = w.int("minWidthDp", 1).coerceAtLeast(1),
                minHeightDp = w.int("minHeightDp", 1).coerceAtLeast(1),
                columnSpan = w.int("columnSpan", 1).coerceAtLeast(1),
                rowSpan = w.int("rowSpan", 1).coerceAtLeast(1),
                pageIndex = w.int("pageIndex", 0).coerceAtLeast(0),
                sourceAppWidgetId = w.intOrNull("sourceAppWidgetId")?.coerceAtLeast(0),
            )
        }.getOrNull()
    }

    private fun decodeProfilesV2(array: JsonArray?): List<BackupProfileV2> = array.orEmpty().mapNotNull { element ->
        val p = element.asObject() ?: return@mapNotNull null
        runCatching {
            val layouts = p["postureLayouts"].asArray().orEmpty().mapNotNull { layoutElement ->
                val l = layoutElement.asObject() ?: return@mapNotNull null
                runCatching {
                    BackupPostureLayoutV2(
                        posture = enumOrDefault(l.string("posture"), DisplayPosture.PHONE_PORTRAIT),
                        favoriteKeys = l.stringList("favoriteKeys"),
                        columnCount = l.int("columnCount", 1).coerceIn(1, 4),
                        handedness = enumOrDefault(l.string("handedness"), Handedness.RIGHT),
                        widgetSlots = decodeWidgetSlots(l["widgetSlots"].asArray()),
                    )
                }.getOrNull()
            }
            BackupProfileV2(
                id = p.string("id")?.takeIf { it.isNotBlank() } ?: return@runCatching null,
                name = p.string("name")?.takeIf { it.isNotBlank() } ?: return@runCatching null,
                mode = enumOrDefault(p.string("mode"), ContextMode.DEFAULT),
                triggerTag = p.string("triggerTag")?.takeIf { it.isNotBlank() },
                postureLayouts = layouts,
            )
        }.getOrNull()
    }

    private fun decodeNotificationRules(obj: JsonObject?): BackupNotificationRules {
        return BackupNotificationRules(
            digestIntervalMinutes = obj.intInRange("digestIntervalMinutes", 360, 15..1440),
            whitelistMode = obj.boolean("whitelistMode", false),
            whitelistedPackages = obj.stringList("whitelistedPackages").sorted(),
            mutedPackages = obj.stringList("mutedPackages").sorted(),
            showMinimalBadgesOnly = obj.boolean("showMinimalBadgesOnly", false),
        )
    }

    private fun decodeWellbeing(obj: JsonObject?): BackupWellbeingConfig {
        return BackupWellbeingConfig(
            enabled = obj.boolean("enabled", false),
            gentleNudgeMinutes = obj.intInRange("gentleNudgeMinutes", 15, 1..480),
            strictLaunchDelaySeconds = obj.intInRange("strictLaunchDelaySeconds", 0, 0..120),
            strictPackages = obj.stringList("strictPackages").sorted(),
            quietStartHour = obj.intInRange("quietStartHour", 22, 0..23),
            quietEndHour = obj.intInRange("quietEndHour", 7, 0..23),
        )
    }

    private fun decodeSearchBangs(array: JsonArray?): List<BackupSearchBang> = array.orEmpty().mapNotNull { element ->
        val b = element.asObject() ?: return@mapNotNull null
        val trigger = b.string("trigger")?.takeIf { it.startsWith("!") && it.length > 1 } ?: return@mapNotNull null
        val name = b.string("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        // Templates without {q} are legitimate static-bookmark bangs (bare-bang
        // feature): the query substitution is a no-op and the template itself is
        // the destination. Only blank templates are malformed.
        val template = b.string("urlTemplate")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        BackupSearchBang(trigger = trigger, name = name, urlTemplate = template)
    }

    private fun decodeIconPack(obj: JsonObject?): BackupIconPackConfig {
        val overrides = obj?.get("perAppOverrides").asObject()?.mapNotNull { (key, value) ->
            val o = value.asObject() ?: return@mapNotNull null
            val pack = o.string("packPackage")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val drawable = o.string("drawableName")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (key.isBlank()) null else key to BackupIconOverride(pack, drawable)
        }.orEmpty().toMap()
        return BackupIconPackConfig(
            activePackPackage = obj?.string("activePackPackage")?.takeIf { it.isNotBlank() },
            perAppOverrides = overrides,
            monochromeEnabled = obj.boolean("monochromeEnabled", false),
            monochromeOptOutPackages = obj.stringList("monochromeOptOutPackages").sorted(),
        )
    }

    private fun decodeTheme(obj: JsonObject): BackupThemeConfig = BackupThemeConfig(
        iconShape = enumOrDefault(obj.string("iconShape"), IconShape.SQUIRCLE),
        iconSizePercent = obj.intInRange("iconSizePercent", 100, 50..150),
        normalizeUnthemed = obj.boolean("normalizeUnthemed", true),
        colorMode = enumOrDefault(obj.string("colorMode"), ColorMode.WALLPAPER),
        themeColorOverride = obj.intOrNull("themeColorOverride"),
        fontId = obj.string("fontId")?.takeIf { it.isNotBlank() } ?: "system",
        clockStyle = enumOrDefault(obj.string("clockStyle"), ClockStyle.OUTLINE),
    )

    private fun decodePrivateSpace(obj: JsonObject?): BackupPrivateSpaceConfig = BackupPrivateSpaceConfig(
        hasPrivateProfile = obj.boolean("hasPrivateProfile", false),
        isLocked = obj.boolean("isLocked", false),
        entryPointHiddenWhenLocked = obj.boolean("entryPointHiddenWhenLocked", true),
    )

    private fun folderJson(folder: BackupFolderV2): JsonObject = buildJsonObject {
        put("id", folder.id)
        put("name", folder.name)
        put("appKeys", stringArray(folder.appKeys))
        put("hideMembersFromAllApps", folder.hideMembersFromAllApps)
        put("sourceHostWidgetIds", buildJsonArray { folder.hostLocalWidgetIds.forEach { add(JsonPrimitive(it)) } })
    }

    private fun widgetJson(slot: BackupWidgetSlotStructure): JsonObject = buildJsonObject {
        put("providerPackageName", slot.providerPackageName)
        put("providerClassName", slot.providerClassName)
        put("minWidthDp", slot.minWidthDp)
        put("minHeightDp", slot.minHeightDp)
        put("columnSpan", slot.columnSpan)
        put("rowSpan", slot.rowSpan)
        put("pageIndex", slot.pageIndex)
        slot.sourceAppWidgetId?.let { put("sourceAppWidgetId", it) }
    }

    private fun profileJson(profile: BackupProfileV2): JsonObject = buildJsonObject {
        put("id", profile.id)
        put("name", profile.name)
        put("mode", profile.mode.name)
        profile.triggerTag?.let { put("triggerTag", it) }
        put("postureLayouts", buildJsonArray {
            profile.postureLayouts.forEach { layout ->
                add(buildJsonObject {
                    put("posture", layout.posture.name)
                    put("favoriteKeys", stringArray(layout.favoriteKeys))
                    put("columnCount", layout.columnCount)
                    put("handedness", layout.handedness.name)
                    put("widgetSlots", buildJsonArray { layout.widgetSlots.forEach { add(widgetJson(it)) } })
                })
            }
        })
    }

    private fun notificationRulesJson(rules: BackupNotificationRules): JsonObject = buildJsonObject {
        put("digestIntervalMinutes", rules.digestIntervalMinutes)
        put("whitelistMode", rules.whitelistMode)
        put("whitelistedPackages", stringArray(rules.whitelistedPackages.sorted()))
        put("mutedPackages", stringArray(rules.mutedPackages.sorted()))
        put("showMinimalBadgesOnly", rules.showMinimalBadgesOnly)
    }

    private fun wellbeingJson(config: BackupWellbeingConfig): JsonObject = buildJsonObject {
        put("enabled", config.enabled)
        put("gentleNudgeMinutes", config.gentleNudgeMinutes)
        put("strictLaunchDelaySeconds", config.strictLaunchDelaySeconds)
        put("strictPackages", stringArray(config.strictPackages.sorted()))
        put("quietStartHour", config.quietStartHour)
        put("quietEndHour", config.quietEndHour)
    }

    private fun searchBangJson(bang: BackupSearchBang): JsonObject = buildJsonObject {
        put("trigger", bang.trigger)
        put("name", bang.name)
        put("urlTemplate", bang.urlTemplate)
    }

    private fun iconPackJson(iconPack: BackupIconPackConfig): JsonObject = buildJsonObject {
        if (iconPack.activePackPackage == null) {
            put("activePackPackage", JsonNull)
        } else {
            put("activePackPackage", iconPack.activePackPackage)
        }
        put("perAppOverrides", buildJsonObject {
            iconPack.perAppOverrides.toSortedMap().forEach { (key, override) ->
                put(key, buildJsonObject {
                    put("packPackage", override.packPackage)
                    put("drawableName", override.drawableName)
                })
            }
        })
        put("monochromeEnabled", iconPack.monochromeEnabled)
        put("monochromeOptOutPackages", stringArray(iconPack.monochromeOptOutPackages.sorted()))
    }

    private fun themeJson(theme: BackupThemeConfig): JsonObject = buildJsonObject {
        put("iconShape", theme.iconShape.name)
        put("iconSizePercent", theme.iconSizePercent)
        put("normalizeUnthemed", theme.normalizeUnthemed)
        put("colorMode", theme.colorMode.name)
        val override = theme.themeColorOverride
        if (override == null) {
            put("themeColorOverride", JsonNull)
        } else {
            put("themeColorOverride", override)
        }
        put("fontId", theme.fontId)
        put("clockStyle", theme.clockStyle.name)
    }

    private fun privateSpaceJson(privateSpace: BackupPrivateSpaceConfig): JsonObject = buildJsonObject {
        put("hasPrivateProfile", privateSpace.hasPrivateProfile)
        put("isLocked", privateSpace.isLocked)
        put("entryPointHiddenWhenLocked", privateSpace.entryPointHiddenWhenLocked)
    }

    private fun MercuryBackupV1.toV2(): MercuryBackupV2 {
        val firstProfile = profiles.firstOrNull()
        return MercuryBackupV2(
            createdAtEpochMs = createdAtEpochMs,
            handedness = handedness,
            activeProfileId = if (firstProfile == null) "default" else firstProfile.id,
            activePosture = if (firstProfile == null) DisplayPosture.PHONE_PORTRAIT else firstProfile.posture,
            favorites = favorites,
            folders = folders.map {
                BackupFolderV2(it.id, it.name, it.appKeys, it.hideMembersFromAllApps)
            },
            hiddenApps = hiddenApps.sorted(),
            renamedApps = renamedApps,
            profiles = profiles.map { profile ->
                BackupProfileV2(
                    id = profile.id,
                    name = profile.name,
                    postureLayouts = listOf(
                        BackupPostureLayoutV2(
                            posture = profile.posture,
                            favoriteKeys = profile.favoriteKeys,
                        ),
                    ),
                )
            },
            notificationRules = notificationRules,
            wellbeingConfig = wellbeingConfig,
            searchBangs = searchBangs,
        )
    }

    private fun stringArray(values: List<String>): JsonArray = buildJsonArray {
        values.forEach { add(JsonPrimitive(it)) }
    }

    private fun stringMapJson(values: Map<String, String>): JsonObject = buildJsonObject {
        values.toSortedMap().forEach { (key, value) -> put(key, value) }
    }

    private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject
    private fun JsonElement?.asArray(): JsonArray? = this as? JsonArray
    private fun JsonArray?.orEmpty(): List<JsonElement> = this?.toList() ?: emptyList()

    private fun JsonObject?.string(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.stringContentOrNull()

    private fun JsonObject?.boolean(key: String, default: Boolean): Boolean =
        (this?.get(key) as? JsonPrimitive)?.booleanOrNull ?: default

    private fun JsonObject?.int(key: String, default: Int): Int =
        (this?.get(key) as? JsonPrimitive)?.intOrNull ?: default

    private fun JsonObject?.intOrNull(key: String): Int? =
        (this?.get(key) as? JsonPrimitive)?.intOrNull

    private fun JsonObject?.long(key: String, default: Long): Long =
        (this?.get(key) as? JsonPrimitive)?.longOrNull ?: default

    private fun JsonObject?.intInRange(key: String, default: Int, range: IntRange): Int {
        val value = int(key, default)
        return if (value in range) value else default
    }

    private fun JsonObject?.stringList(key: String): List<String> =
        this?.get(key).asArray()?.mapNotNull { (it as? JsonPrimitive)?.stringContentOrNull() }
            ?.filter { it.isNotBlank() }
            .orEmpty()

    private fun JsonObject?.intList(key: String): List<Int> =
        this?.get(key).asArray()?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
            ?.filter { it >= 0 }
            .orEmpty()

    private fun JsonObject?.stringMap(key: String): Map<String, String> =
        this?.get(key).asObject()?.mapNotNull { (key, value) ->
            val string = (value as? JsonPrimitive)?.stringContentOrNull()
            if (key.isBlank() || string == null) null else key to string
        }.orEmpty().toMap()

    private fun JsonPrimitive.stringContentOrNull(): String? = if (isString) contentOrNull else null

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == raw } ?: default
}

object LauncherMigrationImporter {
    private val json = Json { ignoreUnknownKeys = true }

    fun importNovaJson(rawJson: String, nowEpochMs: Long): MercuryBackupV1 {
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return defaultBackup(nowEpochMs, emptyList(), emptyList())
        val favorites = obj["dockApps"].arrayOrNull()?.mapNotNull {
            it.stringPrimitiveContentOrNull()
        }?.map(::withPersonalProfile).orEmpty()
        val folders = obj["folders"].arrayOrNull()?.mapIndexedNotNull { idx, el ->
            runCatching {
                val f = el.jsonObject
                BackupFolder(
                    id = "nova_$idx",
                    name = f["title"].stringPrimitiveContentOrNull() ?: "Folder $idx",
                    appKeys = f["apps"].arrayOrNull()?.mapNotNull { app ->
                        app.stringPrimitiveContentOrNull()
                    }?.map(::withPersonalProfile).orEmpty(),
                    hideMembersFromAllApps = true,
                )
            }.getOrNull()
        }.orEmpty()
        return defaultBackup(nowEpochMs = nowEpochMs, favorites = favorites, folders = folders)
    }

    fun importNiagaraNlb(rawText: String, nowEpochMs: Long): MercuryBackupV1 {
        val favorites = mutableListOf<String>()
        val hidden = mutableListOf<String>()
        val renamed = LinkedHashMap<String, String>()
        for (line in rawText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("favorite=")) {
                favorites += withPersonalProfile(trimmed.removePrefix("favorite=").trim())
            } else if (trimmed.startsWith("hidden=")) {
                hidden += withPersonalProfile(trimmed.removePrefix("hidden=").trim())
            } else if (trimmed.startsWith("rename=")) {
                val payload = trimmed.removePrefix("rename=")
                val sep = payload.indexOf("->")
                if (sep > 0) {
                    renamed[withPersonalProfile(payload.substring(0, sep).trim())] = payload.substring(sep + 2).trim()
                }
            }
        }
        return defaultBackup(
            nowEpochMs = nowEpochMs,
            favorites = favorites,
            folders = emptyList(),
            hiddenApps = hidden,
            renamedApps = renamed,
        )
    }

    /**
     * Maps rows extracted from a real Niagara `launcher.db` (inside the
     * decrypted `.nlb` container) onto a Mercury backup.
     *
     * Reverse-engineered semantics (Niagara 1.16.x):
     *  - `Feed` rows are grouped by feed type (the `id` column); type 0 is the
     *    feed generation. Feed type 4 is the favorites feed, ordered by
     *    `item_index`; `item_type` 0 references `App.id`, 1 references a widget.
     *  - `App.flags` bit 0x200 marks hidden apps (single-bit empirical decode;
     *    bits 0x8 serve unrelated catalog purposes — favorite apps carry it too).
     *
     * Not imported (unknown or unreliable semantics): pop-up folder feeds,
     * custom renames (the App table carries no original-label reference),
     * widgets (host-bound ids are meaningless across launchers).
     */
    fun importNiagaraDb(
        apps: List<NlbAppRow>,
        feed: List<NlbFeedRow>,
        nowEpochMs: Long,
    ): MercuryBackupV1 {
        val appsById = apps.associateBy { it.id }
        fun canonical(row: NlbAppRow): String? {
            val cls = row.className?.takeIf { it.isNotBlank() } ?: return null
            if (row.packageName.isBlank()) return null
            return withPersonalProfile("${row.packageName}/$cls")
        }
        val favorites = feed
            .filter { it.feedType == NIAGARA_FAVORITES_FEED_TYPE && it.itemType == NIAGARA_ITEM_TYPE_APP }
            .sortedBy { it.itemIndex }
            .mapNotNull { appsById[it.itemId] }
            .mapNotNull(::canonical)
            .distinct()
        val hidden = apps
            .filter { it.flags and NIAGARA_FLAG_HIDDEN != 0 }
            .mapNotNull(::canonical)
            .distinct()
            .filter { it !in favorites }
        return defaultBackup(
            nowEpochMs = nowEpochMs,
            favorites = favorites,
            folders = emptyList(),
            hiddenApps = hidden,
        )
    }

    /** End-to-end binary `.nlb` import: decrypt container, unzip, read rows, map. */
    fun importNiagaraNlbBinary(
        bytes: ByteArray,
        dbReader: NlbLauncherDbReader,
        nowEpochMs: Long,
    ): MercuryBackupV1 {
        val zipBytes = NiagaraNlbContainer.decrypt(bytes)
        val entries = NiagaraNlbContainer.unzip(zipBytes)
        val dbBytes = entries["launcher.db"] ?: return defaultBackup(nowEpochMs, emptyList(), emptyList())
        return importNiagaraDb(dbReader.readApps(dbBytes), dbReader.readFeed(dbBytes), nowEpochMs)
    }

    private const val NIAGARA_FAVORITES_FEED_TYPE = 4
    private const val NIAGARA_ITEM_TYPE_APP = 0
    private const val NIAGARA_FLAG_HIDDEN = 0x200

    private fun JsonElement?.arrayOrNull(): JsonArray? = this as? JsonArray

    private fun JsonElement?.stringPrimitiveContentOrNull(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    /** Nova/Niagara component names are profile-less; canonical Mercury ids are not. */
    private fun withPersonalProfile(componentOrCanonicalId: String): String =
        if (componentOrCanonicalId.contains('#')) componentOrCanonicalId else "$componentOrCanonicalId#PERSONAL"

    private fun defaultBackup(
        nowEpochMs: Long,
        favorites: List<String>,
        folders: List<BackupFolder>,
        hiddenApps: List<String> = emptyList(),
        renamedApps: Map<String, String> = emptyMap(),
    ): MercuryBackupV1 = MercuryBackupV1(
        createdAtEpochMs = nowEpochMs,
        favorites = favorites,
        folders = folders,
        hiddenApps = hiddenApps,
        renamedApps = renamedApps,
        profiles = emptyList(),
        notificationRules = BackupNotificationRules(
            digestIntervalMinutes = 60,
            whitelistMode = false,
            whitelistedPackages = emptyList(),
            mutedPackages = emptyList(),
        ),
        wellbeingConfig = BackupWellbeingConfig(
            enabled = false,
            gentleNudgeMinutes = 15,
            strictLaunchDelaySeconds = 0,
            strictPackages = emptyList(),
        ),
        searchBangs = emptyList(),
    )
}
