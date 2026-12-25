package dev.mercury.launcher.core.search

import dev.mercury.launcher.domain.model.AppEntry

/**
 * Android-free converters that turn catalog entries, plugin hits, and generic
 * content documents into [SearchDocument]s for [UniversalSearchEngine].
 *
 * core:search cannot depend on :plugin-sdk (dependency direction is
 * plugin-sdk -> domain), so plugin hits arrive as plain fields; the app lane
 * maps `PluginSearchHit`/`PluginContentDocument` onto these helpers.
 */
object SearchDocumentAdapters {

    fun appDocument(entry: AppEntry): SearchDocument = SearchDocument(
        id = entry.key.toCanonicalId(),
        title = entry.effectiveLabel,
        subtitle = entry.key.packageName,
        kind = SearchDocumentKind.APP,
        usageWeight = entry.launchCount,
    )

    /** Converts a plugin-supplied hit; [pluginId] namespaces the document id. */
    fun pluginHit(
        pluginId: String,
        hitId: String,
        title: String,
        subtitle: String = "",
        deepLinkUri: String = "",
    ): SearchDocument = SearchDocument(
        id = "plugin:$pluginId:$hitId",
        title = title.ifBlank { hitId },
        subtitle = subtitle,
        kind = SearchDocumentKind.PLUGIN_ITEM,
        targetUri = deepLinkUri,
    )

    /** Generic content document (shortcut, contact, calendar event, file, ...). */
    fun contentDocument(
        id: String,
        title: String,
        subtitle: String = "",
        kind: SearchDocumentKind = SearchDocumentKind.PLUGIN_ITEM,
        targetUri: String = "",
        usageWeight: Int = 0,
    ): SearchDocument = SearchDocument(
        id = id,
        title = title,
        subtitle = subtitle,
        kind = kind,
        usageWeight = usageWeight,
        targetUri = targetUri,
    )
}
