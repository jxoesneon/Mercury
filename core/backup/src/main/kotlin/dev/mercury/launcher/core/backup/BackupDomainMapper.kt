package dev.mercury.launcher.core.backup

import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.HomeConfiguration
import dev.mercury.launcher.domain.model.LauncherPreferences
import dev.mercury.launcher.domain.model.NotificationRulesPreference
import dev.mercury.launcher.domain.model.PopupFolder
import dev.mercury.launcher.domain.model.SearchBangPreference
import dev.mercury.launcher.domain.model.WellbeingPreference

/**
 * Bridges the backup v1 schema model ([MercuryBackupV1]) and the domain
 * preference models. Lossy by design in two places, matching schema limits:
 * [PopupFolder.widgetIds] are not part of backup v1, and full context-profile
 * layouts live outside the preference snapshot (pass [BackupProfile]s back in
 * on export to preserve them).
 */
object BackupDomainMapper {

    fun toDomainFolder(folder: BackupFolder): PopupFolder = PopupFolder(
        id = folder.id,
        name = folder.name,
        appKeys = folder.appKeys,
        hideMembersFromAllApps = folder.hideMembersFromAllApps,
    )

    fun toBackupFolder(folder: PopupFolder): BackupFolder = BackupFolder(
        id = folder.id,
        name = folder.name,
        appKeys = folder.appKeys,
        hideMembersFromAllApps = folder.hideMembersFromAllApps,
    )

    fun toPreferences(backup: MercuryBackupV1): LauncherPreferences {
        val firstProfile = backup.profiles.firstOrNull()
        return LauncherPreferences(
        handedness = backup.handedness,
        home = HomeConfiguration(
            favoriteKeys = backup.favorites,
            folders = backup.folders.map(::toDomainFolder),
            hiddenAppKeys = backup.hiddenApps.toSet(),
            renamedApps = backup.renamedApps,
        ),
        notificationRules = NotificationRulesPreference(
            digestIntervalMinutes = backup.notificationRules.digestIntervalMinutes,
            whitelistMode = backup.notificationRules.whitelistMode,
            whitelistedPackages = backup.notificationRules.whitelistedPackages.toSet(),
            mutedPackages = backup.notificationRules.mutedPackages.toSet(),
        ),
        wellbeing = WellbeingPreference(
            enabled = backup.wellbeingConfig.enabled,
            gentleNudgeMinutes = backup.wellbeingConfig.gentleNudgeMinutes,
            strictLaunchDelaySeconds = backup.wellbeingConfig.strictLaunchDelaySeconds,
            strictPackages = backup.wellbeingConfig.strictPackages.toSet(),
        ),
        searchBangs = backup.searchBangs.map {
            SearchBangPreference(trigger = it.trigger, name = it.name, urlTemplate = it.urlTemplate)
        },
        activeProfileId = if (firstProfile != null) firstProfile.id else "default",
        activePosture = if (firstProfile != null) firstProfile.posture else DisplayPosture.PHONE_PORTRAIT,
    )
    }

    /**
     * Exports [preferences] back to the v1 schema. Pass the stored
     * [profiles] (context profile/posture layouts) to keep them in the
     * archive; they are not part of [LauncherPreferences].
     */
    fun fromPreferences(
        preferences: LauncherPreferences,
        createdAtEpochMs: Long,
        profiles: List<BackupProfile> = emptyList(),
    ): MercuryBackupV1 = MercuryBackupV1(
        createdAtEpochMs = createdAtEpochMs,
        handedness = preferences.handedness,
        favorites = preferences.home.favoriteKeys,
        folders = preferences.home.folders.map(::toBackupFolder),
        hiddenApps = preferences.home.hiddenAppKeys.toList(),
        renamedApps = preferences.home.renamedApps,
        profiles = profiles,
        notificationRules = BackupNotificationRules(
            digestIntervalMinutes = preferences.notificationRules.digestIntervalMinutes,
            whitelistMode = preferences.notificationRules.whitelistMode,
            whitelistedPackages = preferences.notificationRules.whitelistedPackages.toList(),
            mutedPackages = preferences.notificationRules.mutedPackages.toList(),
        ),
        wellbeingConfig = BackupWellbeingConfig(
            enabled = preferences.wellbeing.enabled,
            gentleNudgeMinutes = preferences.wellbeing.gentleNudgeMinutes,
            strictLaunchDelaySeconds = preferences.wellbeing.strictLaunchDelaySeconds,
            strictPackages = preferences.wellbeing.strictPackages.toList(),
        ),
        searchBangs = preferences.searchBangs.map {
            BackupSearchBang(trigger = it.trigger, name = it.name, urlTemplate = it.urlTemplate)
        },
    )
}
