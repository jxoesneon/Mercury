package dev.mercury.launcher.core.search

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class DefaultBangCatalogTest {

    @Test
    fun `catalog ships valid offline bangs that resolve through the utility parser`() {
        DefaultBangCatalog.defaults shouldHaveSize 10
        DefaultBangCatalog.findByTrigger("!GH")?.name shouldBe "GitHub"
        DefaultBangCatalog.findByTrigger("!nope") shouldBe null

        val result = UtilityAndBangParser.evaluate("!w mercury launcher", DefaultBangCatalog.defaults)
        val redirect = result as UtilityResult.BangRedirect
        redirect.bang.trigger shouldBe "!w"
        redirect.resolvedUrl shouldContain "mercury%20launcher".replace("%20", "+")
    }

    @Test
    fun `mergedWith overrides matching triggers in place and appends new ones`() {
        val custom = listOf(
            SearchBang("!g", "Startpage", "https://www.startpage.com/sp/search?query={q}"),
            SearchBang("!npm", "npm", "https://www.npmjs.com/search?q={q}"),
        )
        val merged = DefaultBangCatalog.mergedWith(custom)

        merged.map { it.trigger }.shouldContainExactly(
            DefaultBangCatalog.defaults.map { it.trigger } + listOf("!npm"),
        )
        merged.first().name shouldBe "Startpage"
        merged.last().name shouldBe "npm"

        DefaultBangCatalog.mergedWith(emptyList()) shouldBe DefaultBangCatalog.defaults
    }
}
