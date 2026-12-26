package dev.mercury.launcher.core.search

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class SearchBang(
    val trigger: String,
    val name: String,
    val urlTemplate: String,
) {
    init {
        require(trigger.startsWith("!") && trigger.length > 1) { "trigger must start with !" }
        require(name.isNotBlank()) { "name must not be blank" }
        // Templates without {q} are legitimate static-bookmark bangs: query
        // substitution is a no-op and the template itself is the destination.
        require(urlTemplate.isNotBlank()) { "urlTemplate must not be blank" }
    }
}

sealed interface UtilityResult {
    data class Calculation(val expression: String, val value: Double) : UtilityResult

    /**
     * Unit/currency conversion. [isApproximateCurrency] is true when the
     * conversion ran through the offline per-USD rates table — those rates
     * are hardcoded approximations, so the UI labels them as such.
     */
    data class Conversion(
        val formatted: String,
        val value: Double,
        val targetUnit: String,
        val isApproximateCurrency: Boolean = false,
    ) : UtilityResult

    /**
     * Bang provider match. [query] is empty for a bare bang such as `!gh`;
     * the UI should use [hasQuery] to show the provider row ("Search GitHub")
     * instead of treating the empty-query URL as a completed search.
     */
    data class BangRedirect(
        val bang: SearchBang,
        val resolvedUrl: String,
        val query: String = "",
    ) : UtilityResult {
        val hasQuery: Boolean
            get() = query.isNotEmpty()
    }
}

object UtilityAndBangParser {

    private val conversionRegex = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*([a-zA-Z]+)\s+(?:to|in)\s+([a-zA-Z]+)\s*$""")

    private val lengthToMeters = mapOf(
        "m" to 1.0,
        "km" to 1000.0,
        "cm" to 0.01,
        "mi" to 1609.344,
        "ft" to 0.3048,
        "in" to 0.0254,
    )

    private val massToKg = mapOf(
        "kg" to 1.0,
        "g" to 0.001,
        "lb" to 0.45359237,
        "oz" to 0.028349523125,
    )

    fun evaluate(
        input: String,
        bangs: List<SearchBang> = emptyList(),
        currencyRatesPerUsd: Map<String, Double> = emptyMap(),
    ): UtilityResult? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        parseBang(trimmed, bangs)?.let { return it }
        parseConversion(trimmed, currencyRatesPerUsd)?.let { return it }
        parseMath(trimmed)?.let { return it }
        return null
    }

    private val bangRegex = Regex("""^(!\S+)(?:\s+([\s\S]*))?$""")

    private fun parseBang(trimmed: String, bangs: List<SearchBang>): UtilityResult.BangRedirect? {
        if (!trimmed.startsWith("!")) return null
        val match = bangRegex.matchEntire(trimmed) ?: return null
        val trigger = match.groupValues[1].lowercase()
        val query = match.groupValues.getOrNull(2)?.trim().orEmpty()
        val bang = bangs.firstOrNull { it.trigger.lowercase() == trigger } ?: return null
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        return UtilityResult.BangRedirect(
            bang = bang,
            resolvedUrl = bang.urlTemplate.replace("{q}", encoded),
            query = query,
        )
    }

    private fun parseConversion(
        trimmed: String,
        currencyRatesPerUsd: Map<String, Double>,
    ): UtilityResult.Conversion? {
        val match = conversionRegex.matchEntire(trimmed) ?: return null
        val amount = match.groupValues[1].toDouble()
        val from = match.groupValues[2].lowercase()
        val to = match.groupValues[3].lowercase()

        var isCurrency = false
        val result = when {
            from in lengthToMeters && to in lengthToMeters ->
                amount * lengthToMeters.getValue(from) / lengthToMeters.getValue(to)
            from in massToKg && to in massToKg ->
                amount * massToKg.getValue(from) / massToKg.getValue(to)
            from == "c" && to == "f" -> amount * 9.0 / 5.0 + 32.0
            from == "f" && to == "c" -> (amount - 32.0) * 5.0 / 9.0
            from in currencyRatesPerUsd && to in currencyRatesPerUsd -> {
                isCurrency = true
                amount / currencyRatesPerUsd.getValue(from) * currencyRatesPerUsd.getValue(to)
            }
            else -> return null
        }
        val formatted = String.format(java.util.Locale.US, "%.4f %s", result, to)
        return UtilityResult.Conversion(
            formatted = formatted,
            value = result,
            targetUnit = to,
            isApproximateCurrency = isCurrency,
        )
    }

    private fun parseMath(expr: String): UtilityResult.Calculation? {
        if (!expr.any { it in "+-*/()" }) return null
        val parser = MathParser(expr)
        val value = parser.parseOrNull() ?: return null
        if (!value.isFinite()) return null
        return UtilityResult.Calculation(expr, value)
    }

    private class MathParser(private val src: String) {
        private var pos = 0

        fun parseOrNull(): Double? {
            val result = parseExpression() ?: return null
            skipWhitespace()
            return if (pos == src.length) result else null
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun parseExpression(): Double? {
            var left = parseTerm() ?: return null
            while (true) {
                skipWhitespace()
                if (pos >= src.length) break
                val op = src[pos]
                if (op != '+' && op != '-') break
                pos++
                val right = parseTerm() ?: return null
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        private fun parseTerm(): Double? {
            var left = parseFactor() ?: return null
            while (true) {
                skipWhitespace()
                if (pos >= src.length) break
                val op = src[pos]
                if (op != '*' && op != '/') break
                pos++
                val right = parseFactor() ?: return null
                // Only an actual zero divisor is invalid; tiny non-zero
                // divisors are legitimate arithmetic and overflow is rejected
                // by the finite-result check in parseMath.
                if (op == '/' && right == 0.0) return null
                left = if (op == '*') left * right else left / right
            }
            return left
        }

        private fun parseFactor(): Double? {
            skipWhitespace()
            if (pos >= src.length) return null
            if (src[pos] == '-') {
                pos++
                val inner = parseFactor() ?: return null
                return -inner
            }
            if (src[pos] == '(') {
                pos++
                val inner = parseExpression() ?: return null
                skipWhitespace()
                if (pos >= src.length || src[pos] != ')') return null
                pos++
                return inner
            }
            val start = pos
            var seenDot = false
            while (pos < src.length) {
                val c = src[pos]
                if (c in '0'..'9') {
                    pos++
                } else if (c == '.' && !seenDot) {
                    seenDot = true
                    pos++
                } else {
                    break
                }
            }
            if (pos == start) return null
            return src.substring(start, pos).toDoubleOrNull()
        }
    }
}
