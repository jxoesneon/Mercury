package dev.mercury.launcher.core.search

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.stringPattern
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class UniversalSearchEngineTest {

    @Test
    fun `toT9Digits maps all keypad groups, digits, and ignores punctuation`() {
        UniversalSearchEngine.toT9Digits("abcdefghijklmnopqrstuvwxyz0123456789!") shouldBe "222333444555666777788899990123456789"
        UniversalSearchEngine.toT9Digits("Café") shouldBe "2233"
    }

    @Test
    fun `scores exact, prefix, acronym, T9, fuzzy, subtitle, and rejects empty or non-matches`() {
        UniversalSearchEngine.scoreText("", "Maps") shouldBe 0
        UniversalSearchEngine.scoreText("maps", "") shouldBe 0
        UniversalSearchEngine.scoreText("maps", "Maps") shouldBe 1000
        UniversalSearchEngine.scoreText("map", "Maps") shouldBeGreaterThan 800
        UniversalSearchEngine.scoreText("gm", "Google Maps") shouldBe 700
        UniversalSearchEngine.scoreText("ap", "Google Maps") shouldBe 650
        UniversalSearchEngine.scoreText("6277", "Maps") shouldBe 620
        UniversalSearchEngine.scoreText("mps", "Maps") shouldBeGreaterThan 100
        UniversalSearchEngine.scoreText("xyz", "Maps") shouldBe 0
    }

    @Test
    fun `invariant 5 - exact score ge prefix score ge fuzzy score gt non-match`() = runTest {
        checkAll(Arb.stringPattern("[a-z]{5,10}")) { word ->
            val exact = UniversalSearchEngine.scoreText(word, word)
            val prefix = UniversalSearchEngine.scoreText(word.substring(0, 3), word)
            val fuzzy = UniversalSearchEngine.scoreText("${word[0]}${word[2]}${word[4]}", word)
            val none = UniversalSearchEngine.scoreText("999999", word)

            exact shouldBeGreaterThanOrEqual prefix
            prefix shouldBeGreaterThanOrEqual fuzzy
            fuzzy shouldBeGreaterThan none
            none shouldBe 0
        }
    }

    @Test
    fun `ranking tiers keep exact prefix acronym substring T9 fuzzy ordering`() {
        val exact = UniversalSearchEngine.scoreText("alpha", "Alpha")
        val prefix = UniversalSearchEngine.scoreText("alp", "Alpha")
        val acronym = UniversalSearchEngine.scoreText("gm", "Google Maps")
        val substring = UniversalSearchEngine.scoreText("ap", "Google Maps")
        val t9 = UniversalSearchEngine.scoreText("6277", "Maps")
        val fuzzy = UniversalSearchEngine.scoreText("gms", "Google Maps")

        exact shouldBeGreaterThan prefix
        prefix shouldBeGreaterThan acronym
        acronym shouldBeGreaterThan substring
        substring shouldBeGreaterThan t9
        t9 shouldBeGreaterThan fuzzy
    }

    @Test
    fun `search ranks contiguous substring ahead of scattered fuzzy matches`() {
        val contiguous = SearchDocument("substring", "Google Maps", kind = SearchDocumentKind.APP)
        val scattered = SearchDocument("fuzzy", "Mellow Aardvark Flip", kind = SearchDocumentKind.APP)
        val hits = UniversalSearchEngine.search("map", listOf(scattered, contiguous))
        hits.map { it.document.id }.first() shouldBe "substring"
        hits.map { it.document.id } shouldContainExactly listOf("substring", "fuzzy")
    }

    @Test
    fun `search ranks across apps, contacts, files, and applies usage weight and limits`() {
        val docs = listOf(
            SearchDocument("1", "Maps", "Navigation", SearchDocumentKind.APP, usageWeight = 10),
            SearchDocument("2", "Mail", "Google Mail", SearchDocumentKind.APP, usageWeight = 5),
            SearchDocument("3", "Alice", "Maps Engineer", SearchDocumentKind.CONTACT, usageWeight = 0),
            SearchDocument("4", "Map_2026.pdf", "", SearchDocumentKind.LOCAL_FILE, usageWeight = 0),
        )
        UniversalSearchEngine.search("   ", docs) shouldBe emptyList()
        val hits = UniversalSearchEngine.search("maps", docs, limit = 3)
        hits.map { it.document.id } shouldContainExactly listOf("1", "3")

        val limitOne = UniversalSearchEngine.search("ma", docs, limit = 1)
        limitOne.size shouldBe 1

        SearchDocumentKind.entries.size shouldBe 6
        shouldThrow<IllegalArgumentException> { SearchDocument("", "t", kind = SearchDocumentKind.APP) }
        shouldThrow<IllegalArgumentException> { SearchDocument("1", " ", kind = SearchDocumentKind.APP) }
        shouldThrow<IllegalArgumentException> { SearchDocument("1", "t", kind = SearchDocumentKind.APP, usageWeight = -1) }
        shouldThrow<IllegalArgumentException> { UniversalSearchEngine.search("a", docs, limit = 0) }
    }
}
