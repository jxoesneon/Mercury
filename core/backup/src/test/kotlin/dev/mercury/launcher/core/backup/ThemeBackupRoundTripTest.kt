package dev.mercury.launcher.core.backup

import dev.mercury.launcher.domain.model.ClockStyle
import dev.mercury.launcher.domain.model.ColorMode
import dev.mercury.launcher.domain.model.IconShape
import dev.mercury.launcher.domain.model.LauncherPreferences
import dev.mercury.launcher.domain.model.ThemePreference
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

class ThemeBackupRoundTripTest {

    private val theme = ThemePreference(
        iconShape = IconShape.HEXAGON,
        iconSizePercent = 125,
        normalizeUnthemed = false,
        colorMode = ColorMode.DARK,
        themeColorOverride = 0xFFFF5500.toInt(),
        fontId = "bundled:space_grotesk",
        clockStyle = ClockStyle.BOLD_CONDENSED,
    )

    @Test
    fun `theme fields survive export and import through the v2 codec`() {
        val backup = BackupDomainMapper.fromPreferencesV2(
            LauncherPreferences(theme = theme),
            createdAtEpochMs = 1234L,
        )
        val encoded = MercuryBackupCodec.encodeJson(backup)
        val decoded = MercuryBackupCodec.decodeJson(encoded).shouldBeInstanceOf<MercuryBackupV2>()
        decoded.theme!!.iconShape shouldBe IconShape.HEXAGON
        decoded.theme!!.iconSizePercent shouldBe 125
        decoded.theme!!.normalizeUnthemed shouldBe false
        decoded.theme!!.colorMode shouldBe ColorMode.DARK
        decoded.theme!!.themeColorOverride shouldBe 0xFFFF5500.toInt()
        decoded.theme!!.fontId shouldBe "bundled:space_grotesk"
        decoded.theme!!.clockStyle shouldBe ClockStyle.BOLD_CONDENSED
    }

    @Test
    fun `theme survives the full preferences export import cycle`() {
        val preferences = LauncherPreferences(theme = theme)
        val backup = BackupDomainMapper.fromPreferencesV2(preferences, createdAtEpochMs = 99L)
        val restored = BackupDomainMapper.toPreferences(
            MercuryBackupCodec.decodeJson(MercuryBackupCodec.encodeJson(backup)) as MercuryBackupV2,
        )
        restored.theme shouldBe theme
    }

    @Test
    fun `null theme color override round-trips as null`() {
        val preferences = LauncherPreferences(theme = theme.copy(themeColorOverride = null))
        val backup = BackupDomainMapper.fromPreferencesV2(preferences, createdAtEpochMs = 99L)
        val decoded = MercuryBackupCodec.decodeJson(MercuryBackupCodec.encodeJson(backup))
            .shouldBeInstanceOf<MercuryBackupV2>()
        decoded.theme!!.themeColorOverride shouldBe null
    }

    @Test
    fun `pre-theme v2 payload without the theme object decodes with absent theme`() {
        val legacyPayload = """
            {
              "format": "mercury-backup-v2",
              "schemaVersion": 2,
              "createdAtEpochMs": 7,
              "handedness": "RIGHT",
              "activeProfileId": "default",
              "activePosture": "PHONE_PORTRAIT",
              "favorites": [],
              "folders": [],
              "hiddenApps": [],
              "renamedApps": {},
              "widgetSlots": [],
              "profiles": []
            }
        """.trimIndent()
        val decoded = MercuryBackupCodec.decodeJson(legacyPayload).shouldBeInstanceOf<MercuryBackupV2>()
        decoded.theme shouldBe null
        val preferences = BackupDomainMapper.toPreferences(decoded)
        preferences.theme shouldBe null
    }

    @Test
    fun `out of range theme values fall back to defaults on decode`() {
        val payload = """
            {
              "format": "mercury-backup-v2",
              "schemaVersion": 2,
              "createdAtEpochMs": 7,
              "theme": {
                "iconShape": "NOT_A_SHAPE",
                "iconSizePercent": 999,
                "colorMode": "NEON",
                "fontId": "",
                "clockStyle": "FLIP"
              }
            }
        """.trimIndent()
        val decoded = MercuryBackupCodec.decodeJson(payload).shouldBeInstanceOf<MercuryBackupV2>()
        decoded.theme shouldBe BackupThemeConfig()
    }
}
