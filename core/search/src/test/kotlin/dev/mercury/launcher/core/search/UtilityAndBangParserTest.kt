package dev.mercury.launcher.core.search

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

class UtilityAndBangParserTest {

    private val bangs = listOf(
        SearchBang("!gh", "GitHub", "https://github.com/search?q={q}"),
        SearchBang("!w", "Wikipedia", "https://en.wikipedia.org/wiki/Special:Search?search={q}"),
    )

    private val rates = mapOf("usd" to 1.0, "eur" to 0.92, "crc" to 510.0)

    @Test
    fun `evaluates arithmetic expressions including precedence, parentheses, unary minus, and rejects bad syntax`() {
        val r1 = UtilityAndBangParser.evaluate("2 + 3 * (4 - 1.5)")
            .shouldBeInstanceOf<UtilityResult.Calculation>()
        r1.value shouldBe (9.5 plusOrMinus 1e-9)

        val r2 = UtilityAndBangParser.evaluate("-10 / 4")
            .shouldBeInstanceOf<UtilityResult.Calculation>()
        r2.value shouldBe (-2.5 plusOrMinus 1e-9)

        UtilityAndBangParser.evaluate("10 / 0").shouldBeNull()
        val tinyDivisor = UtilityAndBangParser.evaluate("1 / 0.000000000000001")
            .shouldBeInstanceOf<UtilityResult.Calculation>()
        tinyDivisor.value shouldBe (1e15 plusOrMinus 1e6)
        UtilityAndBangParser.evaluate("10 + ").shouldBeNull()
        UtilityAndBangParser.evaluate("(10 + 2").shouldBeNull()
        UtilityAndBangParser.evaluate("10 + 2)").shouldBeNull()
        UtilityAndBangParser.evaluate("10 + abc").shouldBeNull()
        UtilityAndBangParser.evaluate("42").shouldBeNull()
        UtilityAndBangParser.evaluate("   ").shouldBeNull()
        UtilityAndBangParser.evaluate("1..2 + 1").shouldBeNull()
        UtilityAndBangParser.evaluate("-").shouldBeNull()
        UtilityAndBangParser.evaluate("10 / (2 * 2)").shouldBeInstanceOf<UtilityResult.Calculation>()
        UtilityAndBangParser.evaluate("999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999999 * 10").shouldBeNull()
        UtilityAndBangParser.evaluate("2 * (").shouldBeNull()
        UtilityAndBangParser.evaluate("2 * )").shouldBeNull()
        UtilityAndBangParser.evaluate("10 c to k").shouldBeNull()
    }

    @Test
    fun `evaluates length, mass, temperature, and currency conversions`() {
        val len = UtilityAndBangParser.evaluate("5 km to mi")
            .shouldBeInstanceOf<UtilityResult.Conversion>()
        len.value shouldBe (3.1068559 plusOrMinus 1e-4)
        len.targetUnit shouldBe "mi"

        val mass = UtilityAndBangParser.evaluate("10 kg in lb")
            .shouldBeInstanceOf<UtilityResult.Conversion>()
        mass.value shouldBe (22.0462 plusOrMinus 1e-3)

        val cToF = UtilityAndBangParser.evaluate("100 c to f")
            .shouldBeInstanceOf<UtilityResult.Conversion>()
        cToF.value shouldBe (212.0 plusOrMinus 1e-6)

        val fToC = UtilityAndBangParser.evaluate("32 f to c")
            .shouldBeInstanceOf<UtilityResult.Conversion>()
        fToC.value shouldBe (0.0 plusOrMinus 1e-6)

        val fx = UtilityAndBangParser.evaluate("10 usd to crc", currencyRatesPerUsd = rates)
            .shouldBeInstanceOf<UtilityResult.Conversion>()
        fx.value shouldBe (5100.0 plusOrMinus 1e-6)

        UtilityAndBangParser.evaluate("10 km to kg").shouldBeNull()
        UtilityAndBangParser.evaluate("10 usd to btc", currencyRatesPerUsd = rates).shouldBeNull()
    }

    @Test
    fun `resolves custom !bangs and validates SearchBang invariants`() {
        val res = UtilityAndBangParser.evaluate("!gh mercury launcher", bangs = bangs)
            .shouldBeInstanceOf<UtilityResult.BangRedirect>()
        res.bang.name shouldBe "GitHub"
        res.resolvedUrl shouldBe "https://github.com/search?q=mercury+launcher"

        val tabSeparated = UtilityAndBangParser.evaluate("!gh\tmercury launcher", bangs = bangs)
            .shouldBeInstanceOf<UtilityResult.BangRedirect>()
        tabSeparated.query shouldBe "mercury launcher"
        tabSeparated.resolvedUrl shouldBe "https://github.com/search?q=mercury+launcher"
        tabSeparated.hasQuery shouldBe true

        val bare = UtilityAndBangParser.evaluate("!gh", bangs = bangs)
            .shouldBeInstanceOf<UtilityResult.BangRedirect>()
        bare.bang.name shouldBe "GitHub"
        bare.query shouldBe ""
        bare.hasQuery shouldBe false
        bare.resolvedUrl shouldBe "https://github.com/search?q="

        val bareWithTrailingWhitespace = UtilityAndBangParser.evaluate("!gh   ", bangs = bangs)
            .shouldBeInstanceOf<UtilityResult.BangRedirect>()
        bareWithTrailingWhitespace.query shouldBe ""

        UtilityAndBangParser.evaluate("!unknown query", bangs = bangs).shouldBeNull()
        UtilityAndBangParser.evaluate("! query", bangs = bangs).shouldBeNull()

        shouldThrow<IllegalArgumentException> { SearchBang("gh", "GitHub", "https://x/?q={q}") }
        shouldThrow<IllegalArgumentException> { SearchBang("!", "GitHub", "https://x/?q={q}") }
        shouldThrow<IllegalArgumentException> { SearchBang("!gh", " ", "https://x/?q={q}") }
        shouldThrow<IllegalArgumentException> { SearchBang("!gh", "GitHub", "") }
        shouldThrow<IllegalArgumentException> { SearchBang("!gh", "GitHub", " ") }
    }

    @Test
    fun `placeholder-free bang is a static bookmark whose url is the template itself`() {
        val bookmark = SearchBang("!gh", "GitHub", "https://github.com")
        val res = UtilityAndBangParser.evaluate("!gh", bangs = listOf(bookmark))
            .shouldBeInstanceOf<UtilityResult.BangRedirect>()
        res.resolvedUrl shouldBe "https://github.com"
        res.query shouldBe ""
        res.hasQuery shouldBe false

        val withQuery = UtilityAndBangParser.evaluate("!gh anything", bangs = listOf(bookmark))
            .shouldBeInstanceOf<UtilityResult.BangRedirect>()
        withQuery.resolvedUrl shouldBe "https://github.com"
    }
}
