package dev.mercury.launcher.core.index

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class AlphabeticalIndexTest {

    @Test
    fun `normalizes accented Latin, Cyrillic, Greek, and symbols deterministically`() {
        TextNormalizer.sectionKey("Éclair") shouldBe 'E'
        TextNormalizer.sectionKey("  über") shouldBe 'U'
        TextNormalizer.sectionKey("Æther") shouldBe 'A'
        TextNormalizer.sectionKey("Œuvre") shouldBe 'O'
        TextNormalizer.sectionKey("œil") shouldBe 'O'
        TextNormalizer.sectionKey("Øresund") shouldBe 'O'
        TextNormalizer.sectionKey("Þrótur") shouldBe 'T'
        TextNormalizer.sectionKey("þing") shouldBe 'T'
        TextNormalizer.sectionKey("Ðrak") shouldBe 'D'
        TextNormalizer.sectionKey("ður") shouldBe 'D'
        TextNormalizer.sectionKey("ßeta") shouldBe 'S'
        TextNormalizer.sectionKey("Яндекс") shouldBe 'Y'
        TextNormalizer.sectionKey("Ωmega") shouldBe 'O'
        TextNormalizer.sectionKey("1Password") shouldBe '#'
        TextNormalizer.sectionKey("日本語") shouldBe '#'
        TextNormalizer.sectionKey("   ") shouldBe '#'
    }

    @Test
    fun `empty or all-hidden list yields empty sections`() {
        AlphabeticalIndexEngine.buildSections(emptyList()) shouldBe emptyList()
        val hidden = AppEntry(AppKey("p", "a"), "Alpha", isHidden = true)
        AlphabeticalIndexEngine.buildSections(listOf(hidden)) shouldBe emptyList()
    }

    @Test
    fun `orders A-Z before # and breaks ties by canonical AppKey`() {
        val a1 = AppEntry(AppKey("com.z", "A"), "Alpha")
        val a2 = AppEntry(AppKey("com.a", "A"), "ÁlpHa")
        val num = AppEntry(AppKey("com.num", "N"), "9GAG")
        val sections = AlphabeticalIndexEngine.buildSections(listOf(num, a1, a2))

        sections.map { it.key } shouldContainExactly listOf('A', '#')
        sections[0].apps.map { it.key } shouldContainExactly listOf(a2.key, a1.key)
        sections[1].apps.map { it.key } shouldContainExactly listOf(num.key)
    }

    @Test
    fun `invariant 1 - partition completeness holds for arbitrary Unicode app lists`() = runTest {
        checkAll(Arb.list(Arb.string(minSize = 1, maxSize = 20), 0..40)) { rawLabels ->
            val entries = rawLabels.mapIndexedNotNull { idx, raw ->
                val clean = raw.ifBlank { "App$idx" }
                AppEntry(
                    key = AppKey("pkg.$idx", "Act$idx"),
                    label = clean,
                    isHidden = idx % 7 == 0,
                )
            }
            val sections = AlphabeticalIndexEngine.buildSections(entries)
            val flattened = sections.flatMap { it.apps }
            val expectedVisible = entries.filterNot { it.isHidden }

            flattened.size shouldBe expectedVisible.size
            flattened.map { it.key }.toSet() shouldBe expectedVisible.map { it.key }.toSet()
        }
    }
}
