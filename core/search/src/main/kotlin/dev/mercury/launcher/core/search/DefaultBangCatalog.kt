package dev.mercury.launcher.core.search

/**
 * Offline catalog of built-in "!bang" web providers. Resolution is purely
 * local string substitution — no network access happens here.
 */
object DefaultBangCatalog {

    val defaults: List<SearchBang> = listOf(
        SearchBang("!g", "Google", "https://www.google.com/search?q={q}"),
        SearchBang("!ddg", "DuckDuckGo", "https://duckduckgo.com/?q={q}"),
        SearchBang("!w", "Wikipedia", "https://en.wikipedia.org/wiki/Special:Search?search={q}"),
        SearchBang("!yt", "YouTube", "https://www.youtube.com/results?search_query={q}"),
        SearchBang("!maps", "Google Maps", "https://www.google.com/maps/search/{q}"),
        SearchBang("!gh", "GitHub", "https://github.com/search?q={q}"),
        SearchBang("!so", "Stack Overflow", "https://stackoverflow.com/search?q={q}"),
        SearchBang("!r", "Reddit", "https://www.reddit.com/search/?q={q}"),
        SearchBang("!a", "Amazon", "https://www.amazon.com/s?k={q}"),
        SearchBang("!tr", "Google Translate", "https://translate.google.com/?sl=auto&tl=en&text={q}"),
    )

    fun findByTrigger(trigger: String): SearchBang? =
        defaults.firstOrNull { it.trigger.equals(trigger, ignoreCase = true) }

    /**
     * Defaults overlaid with user bangs: a custom bang whose trigger matches a
     * default replaces it in place; new triggers are appended in user order.
     */
    fun mergedWith(custom: List<SearchBang>): List<SearchBang> {
        if (custom.isEmpty()) return defaults
        val customByTrigger = custom.associateBy { it.trigger.lowercase() }
        val defaultTriggers = defaults.mapTo(mutableSetOf()) { it.trigger.lowercase() }
        val merged = defaults.map { customByTrigger[it.trigger.lowercase()] ?: it }
        val customOnly = custom.filter { it.trigger.lowercase() !in defaultTriggers }
        return merged + customOnly
    }
}
