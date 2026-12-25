package dev.mercury.launcher.core.search

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SearchDocumentAdaptersTest {

    @Test
    fun `appDocument maps effective label, package subtitle, and usage weight`() {
        val entry = AppEntry(
            key = AppKey("com.mail", "Main"),
            label = "Mail",
            customLabel = "Inbox",
            launchCount = 42,
        )
        val doc = SearchDocumentAdapters.appDocument(entry)
        doc.id shouldBe "com.mail/Main#PERSONAL"
        doc.title shouldBe "Inbox"
        doc.subtitle shouldBe "com.mail"
        doc.kind shouldBe SearchDocumentKind.APP
        doc.usageWeight shouldBe 42
        doc.targetUri shouldBe ""
    }

    @Test
    fun `pluginHit namespaces ids, carries deep links, and falls back to hitId for blank titles`() {
        val hit = SearchDocumentAdapters.pluginHit(
            pluginId = "dev.mercury.weather",
            hitId = "forecast-berlin",
            title = "",
            subtitle = "18 C cloudy",
            deepLinkUri = "mercury-plugin://weather/berlin",
        )
        hit.id shouldBe "plugin:dev.mercury.weather:forecast-berlin"
        hit.title shouldBe "forecast-berlin"
        hit.kind shouldBe SearchDocumentKind.PLUGIN_ITEM
        hit.targetUri shouldBe "mercury-plugin://weather/berlin"

        shouldThrow<IllegalArgumentException> {
            SearchDocumentAdapters.pluginHit("p", "", "")
        }
    }

    @Test
    fun `contentDocument builds arbitrary kinds and still feeds the engine`() {
        val contact = SearchDocumentAdapters.contentDocument(
            id = "contact:42",
            title = "Ada Lovelace",
            subtitle = "ada@example.dev",
            kind = SearchDocumentKind.CONTACT,
            usageWeight = 10,
        )
        contact.kind shouldBe SearchDocumentKind.CONTACT

        val hits = UniversalSearchEngine.search("ada", listOf(contact))
        hits.single().document shouldBe contact
    }
}
