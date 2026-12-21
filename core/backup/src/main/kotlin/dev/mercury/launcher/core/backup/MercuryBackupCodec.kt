package dev.mercury.launcher.core.backup

import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupFolder(
    val id: String,
    val name: String,
    val appKeys: List<String>,
    val hideMembersFromAllApps: Boolean,
)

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
)

data class BackupWellbeingConfig(
    val enabled: Boolean,
    val gentleNudgeMinutes: Int,
    val strictLaunchDelaySeconds: Int,
    val strictPackages: List<String>,
)

data class BackupSearchBang(
    val trigger: String,
    val name: String,
    val urlTemplate: String,
)

data class MercuryBackupV1(
    val schemaVersion: Int = 1,
    val createdAtEpochMs: Long,
    val handedness: Handedness = Handedness.RIGHT,
    val favorites: List<String>,
    val folders: List<BackupFolder>,
    val hiddenApps: List<String>,
    val renamedApps: Map<String, String>,
    val profiles: List<BackupProfile>,
    val notificationRules: BackupNotificationRules,
    val wellbeingConfig: BackupWellbeingConfig,
    val searchBangs: List<BackupSearchBang>,
) {
    init {
        require(schemaVersion == 1) { "Unsupported backup schemaVersion: $schemaVersion" }
        require(createdAtEpochMs >= 0L) { "createdAtEpochMs must be non-negative" }
        require(notificationRules.digestIntervalMinutes in 15..1440) { "digestIntervalMinutes must be 15..1440" }
        require(wellbeingConfig.gentleNudgeMinutes in 1..480) { "gentleNudgeMinutes must be 1..480" }
        require(wellbeingConfig.strictLaunchDelaySeconds in 0..120) { "strictLaunchDelaySeconds must be 0..120" }
    }
}

object MercuryBackupCodec {
    private const val BACKUP_ENTRY_NAME = "mercury-backup-v1.json"
    private val json = Json { prettyPrint = false }

    fun encodeJson(backup: MercuryBackupV1): String {
        val root = buildJsonObject {
            put("schemaVersion", backup.schemaVersion)
            put("createdAtEpochMs", backup.createdAtEpochMs)
            put("handedness", backup.handedness.name)
            put("favorites", stringArray(backup.favorites))
            put(
                "folders",
                buildJsonArray {
                    for (folder in backup.folders) {
                        add(
                            buildJsonObject {
                                put("id", folder.id)
                                put("name", folder.name)
                                put("appKeys", stringArray(folder.appKeys))
                                put("hideMembersFromAllApps", folder.hideMembersFromAllApps)
                            },
                        )
                    }
                },
            )
            put("hiddenApps", stringArray(backup.hiddenApps))
            put(
                "renamedApps",
                buildJsonObject {
                    for ((k, v) in backup.renamedApps) {
                        put(k, v)
                    }
                },
            )
            put(
                "profiles",
                buildJsonArray {
                    for (profile in backup.profiles) {
                        add(
                            buildJsonObject {
                                put("id", profile.id)
                                put("name", profile.name)
                                put("posture", profile.posture.name)
                                put("favoriteKeys", stringArray(profile.favoriteKeys))
                            },
                        )
                    }
                },
            )
            put(
                "notificationRules",
                buildJsonObject {
                    put("digestIntervalMinutes", backup.notificationRules.digestIntervalMinutes)
                    put("whitelistMode", backup.notificationRules.whitelistMode)
                    put("whitelistedPackages", stringArray(backup.notificationRules.whitelistedPackages))
                    put("mutedPackages", stringArray(backup.notificationRules.mutedPackages))
                },
            )
            put(
                "wellbeingConfig",
                buildJsonObject {
                    put("enabled", backup.wellbeingConfig.enabled)
                    put("gentleNudgeMinutes", backup.wellbeingConfig.gentleNudgeMinutes)
                    put("strictLaunchDelaySeconds", backup.wellbeingConfig.strictLaunchDelaySeconds)
                    put("strictPackages", stringArray(backup.wellbeingConfig.strictPackages))
                },
            )
            put(
                "searchBangs",
                buildJsonArray {
                    for (bang in backup.searchBangs) {
                        add(
                            buildJsonObject {
                                put("trigger", bang.trigger)
                                put("name", bang.name)
                                put("urlTemplate", bang.urlTemplate)
                            },
                        )
                    }
                },
            )
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    fun decodeJson(raw: String): MercuryBackupV1 {
        val obj = json.parseToJsonElement(raw).jsonObject
        val schemaVersion = obj.getValue("schemaVersion").jsonPrimitive.int
        val createdAt = obj.getValue("createdAtEpochMs").jsonPrimitive.long
        val handedness = obj["handedness"]?.let { Handedness.valueOf(it.jsonPrimitive.content) } ?: Handedness.RIGHT
        val favorites = readStrings(obj.getValue("favorites").jsonArray)
        val folders = obj.getValue("folders").jsonArray.map { el ->
            val f = el.jsonObject
            BackupFolder(
                id = f.getValue("id").jsonPrimitive.content,
                name = f.getValue("name").jsonPrimitive.content,
                appKeys = readStrings(f.getValue("appKeys").jsonArray),
                hideMembersFromAllApps = f.getValue("hideMembersFromAllApps").jsonPrimitive.boolean,
            )
        }
        val hiddenApps = readStrings(obj.getValue("hiddenApps").jsonArray)
        val renamedApps = obj.getValue("renamedApps").jsonObject.mapValues { (_, v) -> v.jsonPrimitive.content }
        val profiles = obj.getValue("profiles").jsonArray.map { el ->
            val p = el.jsonObject
            BackupProfile(
                id = p.getValue("id").jsonPrimitive.content,
                name = p.getValue("name").jsonPrimitive.content,
                posture = DisplayPosture.valueOf(p.getValue("posture").jsonPrimitive.content),
                favoriteKeys = readStrings(p.getValue("favoriteKeys").jsonArray),
            )
        }
        val nr = obj.getValue("notificationRules").jsonObject
        val notificationRules = BackupNotificationRules(
            digestIntervalMinutes = nr.getValue("digestIntervalMinutes").jsonPrimitive.int,
            whitelistMode = nr.getValue("whitelistMode").jsonPrimitive.boolean,
            whitelistedPackages = readStrings(nr.getValue("whitelistedPackages").jsonArray),
            mutedPackages = readStrings(nr.getValue("mutedPackages").jsonArray),
        )
        val wb = obj.getValue("wellbeingConfig").jsonObject
        val wellbeingConfig = BackupWellbeingConfig(
            enabled = wb.getValue("enabled").jsonPrimitive.boolean,
            gentleNudgeMinutes = wb.getValue("gentleNudgeMinutes").jsonPrimitive.int,
            strictLaunchDelaySeconds = wb.getValue("strictLaunchDelaySeconds").jsonPrimitive.int,
            strictPackages = readStrings(wb.getValue("strictPackages").jsonArray),
        )
        val bangs = obj.getValue("searchBangs").jsonArray.map { el ->
            val b = el.jsonObject
            BackupSearchBang(
                trigger = b.getValue("trigger").jsonPrimitive.content,
                name = b.getValue("name").jsonPrimitive.content,
                urlTemplate = b.getValue("urlTemplate").jsonPrimitive.content,
            )
        }
        return MercuryBackupV1(
            schemaVersion = schemaVersion,
            createdAtEpochMs = createdAt,
            handedness = handedness,
            favorites = favorites,
            folders = folders,
            hiddenApps = hiddenApps,
            renamedApps = renamedApps,
            profiles = profiles,
            notificationRules = notificationRules,
            wellbeingConfig = wellbeingConfig,
            searchBangs = bangs,
        )
    }

    fun encodeZip(backup: MercuryBackupV1): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry(BACKUP_ENTRY_NAME))
            zos.write(encodeJson(backup).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    fun decodeZip(zipBytes: ByteArray): MercuryBackupV1 {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == BACKUP_ENTRY_NAME) {
                    val text = zis.readBytes().toString(Charsets.UTF_8)
                    return decodeJson(text)
                }
                entry = zis.nextEntry
            }
        }
        throw IllegalArgumentException("Archive missing $BACKUP_ENTRY_NAME")
    }

    private fun stringArray(values: List<String>): JsonArray = buildJsonArray {
        for (value in values) {
            add(JsonPrimitive(value))
        }
    }

    private fun readStrings(array: JsonArray): List<String> = array.map { it.jsonPrimitive.content }
}

object LauncherMigrationImporter {
    private val json = Json { ignoreUnknownKeys = true }

    fun importNovaJson(rawJson: String, nowEpochMs: Long): MercuryBackupV1 {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        val favorites = obj["dockApps"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        val folders = obj["folders"]?.jsonArray?.mapIndexed { idx, el ->
            val f = el.jsonObject
            BackupFolder(
                id = "nova_$idx",
                name = f.getValue("title").jsonPrimitive.content,
                appKeys = f.getValue("apps").jsonArray.map { it.jsonPrimitive.content },
                hideMembersFromAllApps = true,
            )
        } ?: emptyList()
        return defaultBackup(nowEpochMs = nowEpochMs, favorites = favorites, folders = folders)
    }

    fun importNiagaraNlb(rawText: String, nowEpochMs: Long): MercuryBackupV1 {
        val favorites = mutableListOf<String>()
        val hidden = mutableListOf<String>()
        val renamed = LinkedHashMap<String, String>()
        for (line in rawText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("favorite=")) {
                favorites += trimmed.removePrefix("favorite=").trim()
            } else if (trimmed.startsWith("hidden=")) {
                hidden += trimmed.removePrefix("hidden=").trim()
            } else if (trimmed.startsWith("rename=")) {
                val payload = trimmed.removePrefix("rename=")
                val sep = payload.indexOf("->")
                if (sep > 0) {
                    renamed[payload.substring(0, sep).trim()] = payload.substring(sep + 2).trim()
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
