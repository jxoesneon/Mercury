package dev.mercury.launcher.pluginsdk

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

class PluginManifestValidatorTest {

    private fun validManifest(
        capabilities: Set<PluginCapability> = setOf(PluginCapability.WEATHER_PROVIDER),
    ) = PluginManifest(
        sdkVersion = 1,
        pluginId = "dev.mercury.plugin.openmeteo",
        displayName = "Open-Meteo Weather",
        versionName = "1.0.0",
        capabilities = capabilities,
        requiresNetwork = true,
        minMercuryVersion = "0.6.0",
    )

    @Test
    fun `validates plugin manifest schema rules and rejects malformed manifests`() {
        PluginManifestValidator.validate(validManifest()) shouldBe ManifestValidationResult.Valid
        PluginManifestValidator.validate(validManifest().copy(minMercuryVersion = null)) shouldBe ManifestValidationResult.Valid

        val invalid = PluginManifestValidator.validate(
            PluginManifest(
                sdkVersion = 2,
                pluginId = "InvalidId",
                displayName = " ",
                versionName = " ",
                capabilities = emptySet(),
                requiresNetwork = false,
                minMercuryVersion = "bad",
            ),
        ).shouldBeInstanceOf<ManifestValidationResult.Invalid>()
        invalid.errors.size shouldBe 6

        val tooLong = PluginManifestValidator.validate(
            validManifest().copy(displayName = "A".repeat(65)),
        ).shouldBeInstanceOf<ManifestValidationResult.Invalid>()
        tooLong.errors.size shouldBe 1
    }

    @Test
    fun `enforces minMercuryVersion against host semantic version`() {
        PluginManifestValidator.validate(
            validManifest().copy(minMercuryVersion = "1.0.0"),
            hostVersion = "1.0.0",
        ) shouldBe ManifestValidationResult.Valid
        PluginManifestValidator.validate(
            validManifest().copy(minMercuryVersion = "1.0.1"),
            hostVersion = "1.0.0",
        ).shouldBeInstanceOf<ManifestValidationResult.Invalid>()
        PluginManifestValidator.validate(
            validManifest().copy(minMercuryVersion = "0.9.9"),
            hostVersion = "1.0.0",
        ) shouldBe ManifestValidationResult.Valid
        // Numeric semver ordering, not lexicographic ordering.
        PluginManifestValidator.validate(
            validManifest().copy(minMercuryVersion = "1.10.0"),
            hostVersion = "1.2.0",
        ).shouldBeInstanceOf<ManifestValidationResult.Invalid>()
    }

    @Test
    fun `registers validated plugins and filters by declared capability`() {
        val weatherPlugin = object : WeatherProvider {
            override val manifest = validManifest(setOf(PluginCapability.WEATHER_PROVIDER))
            override fun currentWeather() = WeatherSnapshot(22.5, "Clear", "San Jose")
        }
        val searchPlugin = object : SearchProvider {
            override val manifest = validManifest(setOf(PluginCapability.SEARCH_PROVIDER)).copy(
                pluginId = "dev.mercury.plugin.docs",
                displayName = "Local Docs",
                requiresNetwork = false,
            )
            override fun query(input: String) = listOf(PluginSearchHit("1", input, "Doc", "mercury://doc/1"))
        }
        val calendarPlugin = object : CalendarProvider {
            override val manifest = validManifest(setOf(PluginCapability.CALENDAR_PROVIDER)).copy(
                pluginId = "dev.mercury.plugin.cal",
                displayName = "Agenda",
            )
            override fun upcomingEvents(nowEpochMs: Long, limit: Int) =
                listOf(PluginCalendarAgendaItem("Standup", nowEpochMs + 1000L, nowEpochMs + 3600_000L))
        }
        val invalidPlugin = object : MercuryPlugin {
            override val manifest = validManifest().copy(sdkVersion = 99)
        }

        val registry = PluginRegistry()
        registry.register(weatherPlugin) shouldBe ManifestValidationResult.Valid
        registry.register(searchPlugin) shouldBe ManifestValidationResult.Valid
        registry.register(calendarPlugin) shouldBe ManifestValidationResult.Valid
        registry.register(invalidPlugin).shouldBeInstanceOf<ManifestValidationResult.Invalid>()

        registry.pluginsWithCapability(PluginCapability.WEATHER_PROVIDER) shouldContainExactly listOf(weatherPlugin)
        registry.pluginsWithCapability(PluginCapability.SEARCH_PROVIDER) shouldContainExactly listOf(searchPlugin)
        registry.pluginsWithCapability(PluginCapability.CALENDAR_PROVIDER) shouldContainExactly listOf(calendarPlugin)
        registry.pluginsWithCapability(PluginCapability.CONTEXT_TRIGGER) shouldBe emptyList()

        weatherPlugin.currentWeather() shouldBe WeatherSnapshot(22.5, "Clear", "San Jose")
        searchPlugin.query("notes").single().title shouldBe "notes"
        calendarPlugin.upcomingEvents(1000L, 5).single().title shouldBe "Standup"

        registry.unregister(weatherPlugin.manifest.pluginId).shouldBeTrue()
        registry.unregister("missing.plugin").shouldBeFalse()
        PluginCapability.entries.size shouldBe 5
    }

    @Test
    fun `PluginContentDocument enforces non-blank id and title with kind defaults`() {
        val doc = PluginContentDocument(
            id = "doc-1",
            title = "Release notes",
            kind = PluginDocumentKind.LOCAL_FILE,
            deepLinkUri = "mercury-plugin://docs/1",
        )
        doc.kind shouldBe PluginDocumentKind.LOCAL_FILE
        doc.deepLinkUri shouldBe "mercury-plugin://docs/1"
        PluginContentDocument(id = "x", title = "T").kind shouldBe PluginDocumentKind.PLUGIN_ITEM

        io.kotest.assertions.throwables.shouldThrow<IllegalArgumentException> {
            PluginContentDocument(id = "", title = "T")
        }
        io.kotest.assertions.throwables.shouldThrow<IllegalArgumentException> {
            PluginContentDocument(id = "x", title = " ")
        }
    }
}
