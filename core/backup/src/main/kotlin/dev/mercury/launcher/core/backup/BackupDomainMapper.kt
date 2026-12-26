package dev.mercury.launcher.core.backup

import dev.mercury.launcher.domain.model.ContextProfileConfig
import dev.mercury.launcher.domain.model.ContextMode
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.HomeConfiguration
import dev.mercury.launcher.domain.model.IconOverridePreference
import dev.mercury.launcher.domain.model.IconPackPreference
import dev.mercury.launcher.domain.model.LauncherPreferences
import dev.mercury.launcher.domain.model.NotificationRulesPreference
import dev.mercury.launcher.domain.model.PopupFolder
import dev.mercury.launcher.domain.model.PostureLayoutConfig
import dev.mercury.launcher.domain.model.PrivateSpacePreference
import dev.mercury.launcher.domain.model.SearchBangPreference
import dev.mercury.launcher.domain.model.ThemePreference
import dev.mercury.launcher.domain.model.WellbeingPreference
import dev.mercury.launcher.domain.model.WidgetSlot

/**
 * Bridges backup schema models and domain preference models. The v1 functions
 * are retained for migration compatibility; v1 cannot represent icon-pack,
 * Private Space, quiet-hour, widget-structure, or active-profile markers.
 * Use [toPreferences] with [MercuryBackupV2] and [fromPreferencesV2] for the
 * lossless schema-v2 lane.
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

    fun toDomainFolder(folder: BackupFolderV2): PopupFolder = PopupFolder(
        id = folder.id,
        name = folder.name,
        appKeys = folder.appKeys,
        hideMembersFromAllApps = folder.hideMembersFromAllApps,
        widgetIds = folder.hostLocalWidgetIds,
    )

    fun toBackupFolderV2(folder: PopupFolder): BackupFolderV2 = BackupFolderV2(
        id = folder.id,
        name = folder.name,
        appKeys = folder.appKeys,
        hideMembersFromAllApps = folder.hideMembersFromAllApps,
        hostLocalWidgetIds = folder.widgetIds,
    )

    /**
     * Converts a host-bound domain widget into portable provider/span structure.
     * The source id is retained only as archival metadata and is never a
     * portable binding promise.
     */
    fun toBackupWidgetSlot(slot: WidgetSlot): BackupWidgetSlotStructure {
        val providerPackage = slot.providerComponent.substringBefore('/')
        val providerClass = slot.providerComponent.substringAfter('/', missingDelimiterValue = "")
        return BackupWidgetSlotStructure(
            providerPackageName = providerPackage,
            providerClassName = providerClass,
            minWidthDp = slot.minWidthDp,
            minHeightDp = slot.minHeightDp,
            columnSpan = slot.columnSpan,
            rowSpan = slot.rowSpan,
            pageIndex = slot.pageIndex,
            sourceAppWidgetId = slot.appWidgetId,
        )
    }

    /**
     * Reconstructs a domain slot after the app lane allocates a host id. The
     * default uses the source id only for same-device archival restores; app
     * code restoring onto another host must pass a freshly allocated id.
     */
    fun toDomainWidgetSlot(
        slot: BackupWidgetSlotStructure,
        hostWidgetId: Int = slot.sourceAppWidgetId ?: 0,
    ): WidgetSlot = WidgetSlot(
        appWidgetId = hostWidgetId,
        providerComponent = if (slot.providerClassName.isBlank()) {
            slot.providerPackageName
        } else {
            "${slot.providerPackageName}/${slot.providerClassName}"
        },
        minWidthDp = slot.minWidthDp,
        minHeightDp = slot.minHeightDp,
        pageIndex = slot.pageIndex,
        columnSpan = slot.columnSpan,
        rowSpan = slot.rowSpan,
    )

    fun toDomainProfile(profile: BackupProfileV2): ContextProfileConfig = ContextProfileConfig(
        id = profile.id,
        name = profile.name,
        mode = profile.mode,
        triggerTag = profile.triggerTag,
        postureLayouts = profile.postureLayouts.associate { layout ->
            layout.posture to PostureLayoutConfig(
                posture = layout.posture,
                favoriteKeys = layout.favoriteKeys,
                columnCount = layout.columnCount,
                handedness = layout.handedness,
                widgetSlots = layout.widgetSlots.map(::toDomainWidgetSlot),
            )
        },
    )

    fun toBackupProfile(profile: ContextProfileConfig): BackupProfileV2 = BackupProfileV2(
        id = profile.id,
        name = profile.name,
        mode = profile.mode,
        triggerTag = profile.triggerTag,
        postureLayouts = profile.postureLayouts.values
            .sortedBy { it.posture.name }
            .map { layout ->
                BackupPostureLayoutV2(
                    posture = layout.posture,
                    favoriteKeys = layout.favoriteKeys,
                    columnCount = layout.columnCount,
                    handedness = layout.handedness,
                    widgetSlots = layout.widgetSlots.map(::toBackupWidgetSlot),
                )
            },
    )

    /** Legacy v1 import mapping. v1 has no active marker, so the first profile remains the legacy heuristic. */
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
                showMinimalBadgesOnly = backup.notificationRules.showMinimalBadgesOnly,
            ),
            wellbeing = WellbeingPreference(
                enabled = backup.wellbeingConfig.enabled,
                gentleNudgeMinutes = backup.wellbeingConfig.gentleNudgeMinutes,
                strictLaunchDelaySeconds = backup.wellbeingConfig.strictLaunchDelaySeconds,
                strictPackages = backup.wellbeingConfig.strictPackages.toSet(),
                quietStartHour = backup.wellbeingConfig.quietStartHour,
                quietEndHour = backup.wellbeingConfig.quietEndHour,
            ),
            searchBangs = backup.searchBangs.map {
                SearchBangPreference(trigger = it.trigger, name = it.name, urlTemplate = it.urlTemplate)
            },
            activeProfileId = if (firstProfile == null) "default" else firstProfile.id,
            activePosture = if (firstProfile == null) DisplayPosture.PHONE_PORTRAIT else firstProfile.posture,
            // v1 rows carry a single flat posture each; expanding them uniformly
            // across postures preserves every favorite the row holds and matches
            // how the runtime itself consumes stored profiles. Without this the
            // store's apply path would treat a v1 import as having NO profiles
            // and wipe the user's existing ones.
            profiles = backup.profiles.map { row ->
                ContextProfileConfig(
                    id = row.id,
                    name = row.name,
                    mode = ContextMode.DEFAULT,
                    postureLayouts = DisplayPosture.entries.associateWith { posture ->
                        PostureLayoutConfig(
                            posture = posture,
                            favoriteKeys = row.favoriteKeys,
                            columnCount = 1,
                            handedness = backup.handedness,
                        )
                    },
                )
            },
        )
    }

    /** Complete v2-to-domain mapping, including the actual active profile/posture markers. */
    fun toPreferences(backup: MercuryBackupV2): LauncherPreferences = LauncherPreferences(
        handedness = backup.handedness,
        home = HomeConfiguration(
            favoriteKeys = backup.favorites,
            folders = backup.folders.map(::toDomainFolder),
            hiddenAppKeys = backup.hiddenApps.toSet(),
            renamedApps = backup.renamedApps,
            widgetSlots = backup.widgetSlots.map(::toDomainWidgetSlot),
        ),
        notificationRules = NotificationRulesPreference(
            digestIntervalMinutes = backup.notificationRules.digestIntervalMinutes,
            whitelistMode = backup.notificationRules.whitelistMode,
            whitelistedPackages = backup.notificationRules.whitelistedPackages.toSet(),
            mutedPackages = backup.notificationRules.mutedPackages.toSet(),
            showMinimalBadgesOnly = backup.notificationRules.showMinimalBadgesOnly,
        ),
        wellbeing = WellbeingPreference(
            enabled = backup.wellbeingConfig.enabled,
            gentleNudgeMinutes = backup.wellbeingConfig.gentleNudgeMinutes,
            strictLaunchDelaySeconds = backup.wellbeingConfig.strictLaunchDelaySeconds,
            strictPackages = backup.wellbeingConfig.strictPackages.toSet(),
            quietStartHour = backup.wellbeingConfig.quietStartHour,
            quietEndHour = backup.wellbeingConfig.quietEndHour,
        ),
        searchBangs = backup.searchBangs
            .distinctBy { it.trigger.lowercase() }
            .map { SearchBangPreference(trigger = it.trigger, name = it.name, urlTemplate = it.urlTemplate) },
        iconPack = IconPackPreference(
            activePackPackage = backup.iconPack.activePackPackage,
            perAppOverrides = backup.iconPack.perAppOverrides.mapValues { (_, override) ->
                IconOverridePreference(override.packPackage, override.drawableName)
            },
            monochromeEnabled = backup.iconPack.monochromeEnabled,
            monochromeOptOutPackages = backup.iconPack.monochromeOptOutPackages.toSet(),
        ),
        activeProfileId = backup.activeProfileId,
        activePosture = backup.activePosture,
        privateSpace = PrivateSpacePreference(
            hasPrivateProfile = backup.privateSpace.hasPrivateProfile,
            isLocked = backup.privateSpace.isLocked,
            entryPointHiddenWhenLocked = backup.privateSpace.entryPointHiddenWhenLocked,
        ),
        profiles = backup.profiles.map(::toDomainProfile),
        theme = backup.theme?.let { t ->
            ThemePreference(
                iconShape = t.iconShape,
                iconSizePercent = t.iconSizePercent,
                normalizeUnthemed = t.normalizeUnthemed,
                colorMode = t.colorMode,
                themeColorOverride = t.themeColorOverride,
                fontId = t.fontId,
                clockStyle = t.clockStyle,
            )
        },
    )

    /**
     * Exports [preferences] to the legacy in-memory v1 shape. New archive bytes
     * produced from this shape are still schema v2 because [MercuryBackupCodec]
     * upgrades compatibility exports.
     */
    fun fromPreferences(
        preferences: LauncherPreferences,
        createdAtEpochMs: Long,
        profiles: List<BackupProfile> = emptyList(),
    ): MercuryBackupV1 {
        // Legacy decode uses the first profile as its only active-profile hint;
        // put the actual active profile first when it exists in the supplied rows.
        val orderedProfiles = profiles.sortedByDescending { it.id == preferences.activeProfileId }
        return MercuryBackupV1(
            createdAtEpochMs = createdAtEpochMs,
            handedness = preferences.handedness,
            favorites = preferences.home.favoriteKeys,
            folders = preferences.home.folders.map(::toBackupFolder),
            hiddenApps = preferences.home.hiddenAppKeys.sorted(),
            renamedApps = preferences.home.renamedApps,
            profiles = orderedProfiles,
            notificationRules = BackupNotificationRules(
                digestIntervalMinutes = preferences.notificationRules.digestIntervalMinutes,
                whitelistMode = preferences.notificationRules.whitelistMode,
                whitelistedPackages = preferences.notificationRules.whitelistedPackages.sorted(),
                mutedPackages = preferences.notificationRules.mutedPackages.sorted(),
                showMinimalBadgesOnly = preferences.notificationRules.showMinimalBadgesOnly,
            ),
            wellbeingConfig = BackupWellbeingConfig(
                enabled = preferences.wellbeing.enabled,
                gentleNudgeMinutes = preferences.wellbeing.gentleNudgeMinutes,
                strictLaunchDelaySeconds = preferences.wellbeing.strictLaunchDelaySeconds,
                strictPackages = preferences.wellbeing.strictPackages.sorted(),
                quietStartHour = preferences.wellbeing.quietStartHour,
                quietEndHour = preferences.wellbeing.quietEndHour,
            ),
            searchBangs = preferences.searchBangs.map {
                BackupSearchBang(trigger = it.trigger, name = it.name, urlTemplate = it.urlTemplate)
            },
        )
    }

    /** Exports every field of [LauncherPreferences] to schema v2, including actual active markers. */
    fun fromPreferencesV2(
        preferences: LauncherPreferences,
        createdAtEpochMs: Long,
    ): MercuryBackupV2 = MercuryBackupV2(
        createdAtEpochMs = createdAtEpochMs,
        handedness = preferences.handedness,
        activeProfileId = preferences.activeProfileId,
        activePosture = preferences.activePosture,
        favorites = preferences.home.favoriteKeys,
        folders = preferences.home.folders.map(::toBackupFolderV2),
        hiddenApps = preferences.home.hiddenAppKeys.sorted(),
        renamedApps = preferences.home.renamedApps,
        widgetSlots = preferences.home.widgetSlots.map(::toBackupWidgetSlot),
        profiles = preferences.profiles.map(::toBackupProfile),
        notificationRules = BackupNotificationRules(
            digestIntervalMinutes = preferences.notificationRules.digestIntervalMinutes,
            whitelistMode = preferences.notificationRules.whitelistMode,
            whitelistedPackages = preferences.notificationRules.whitelistedPackages.sorted(),
            mutedPackages = preferences.notificationRules.mutedPackages.sorted(),
            showMinimalBadgesOnly = preferences.notificationRules.showMinimalBadgesOnly,
        ),
        wellbeingConfig = BackupWellbeingConfig(
            enabled = preferences.wellbeing.enabled,
            gentleNudgeMinutes = preferences.wellbeing.gentleNudgeMinutes,
            strictLaunchDelaySeconds = preferences.wellbeing.strictLaunchDelaySeconds,
            strictPackages = preferences.wellbeing.strictPackages.sorted(),
            quietStartHour = preferences.wellbeing.quietStartHour,
            quietEndHour = preferences.wellbeing.quietEndHour,
        ),
        searchBangs = preferences.searchBangs.map {
            BackupSearchBang(trigger = it.trigger, name = it.name, urlTemplate = it.urlTemplate)
        },
        iconPack = BackupIconPackConfig(
            activePackPackage = preferences.iconPack.activePackPackage,
            perAppOverrides = preferences.iconPack.perAppOverrides.mapValues { (_, override) ->
                BackupIconOverride(override.packPackage, override.drawableName)
            },
            monochromeEnabled = preferences.iconPack.monochromeEnabled,
            monochromeOptOutPackages = preferences.iconPack.monochromeOptOutPackages.sorted(),
        ),
        privateSpace = BackupPrivateSpaceConfig(
            hasPrivateProfile = preferences.privateSpace.hasPrivateProfile,
            isLocked = preferences.privateSpace.isLocked,
            entryPointHiddenWhenLocked = preferences.privateSpace.entryPointHiddenWhenLocked,
        ),
        theme = preferences.theme?.let { t ->
            BackupThemeConfig(
                iconShape = t.iconShape,
                iconSizePercent = t.iconSizePercent,
                normalizeUnthemed = t.normalizeUnthemed,
                colorMode = t.colorMode,
                themeColorOverride = t.themeColorOverride,
                fontId = t.fontId,
                clockStyle = t.clockStyle,
            )
        },
    )
}
