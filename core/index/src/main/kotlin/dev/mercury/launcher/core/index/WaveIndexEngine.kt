package dev.mercury.launcher.core.index

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.PopupFolder

enum class WaveBucketKind {
    FAVORITES,
    NON_ALPHA,
    LETTER,
}

/** One flattened row of the wave-scrolled Niagara-style surface. */
sealed interface WaveRow {
    data class AppRow(val app: AppEntry) : WaveRow
    data class FolderRow(val folder: PopupFolder) : WaveRow
}

/**
 * Ordered scrollbar bucket. The surface order is always: favorites ('★')
 * first, '#' non-alpha second, then 'A'..'Z'. [anchorRowIndex] is the row
 * index inside [WaveIndexSurface.rows] where this bucket starts and is the
 * scroll target used by the wave scrollbar.
 */
data class WaveBucket(
    val key: Char,
    val kind: WaveBucketKind,
    val anchorRowIndex: Int,
    val rowCount: Int,
) {
    init {
        require(anchorRowIndex >= 0) { "anchorRowIndex must be non-negative" }
        require(rowCount > 0) { "rowCount must be positive" }
    }

    val endRowIndexExclusive: Int
        get() = anchorRowIndex + rowCount
}

/**
 * Flattened list rows plus per-bucket anchor indexes so the UI can bind a
 * LazyColumn and jump the scrollbar to any bucket key.
 */
data class WaveIndexSurface(
    val buckets: List<WaveBucket>,
    val rows: List<WaveRow>,
) {
    val scrollbarKeys: List<Char>
        get() = buckets.map { it.key }

    val anchorRowIndexes: List<Int>
        get() = buckets.map { it.anchorRowIndex }

    /** Scroll target row for a scrollbar key, or null when the bucket is absent. */
    fun anchorRowIndexForKey(key: Char): Int? =
        buckets.firstOrNull { it.key == key }?.anchorRowIndex

    /**
     * Bucket index owning [rowIndex]; clamps so rows before the first anchor
     * map to bucket 0 and trailing rows map to the last bucket. Returns -1
     * for an empty surface.
     */
    fun bucketIndexForRow(rowIndex: Int): Int {
        if (buckets.isEmpty()) return -1
        var index = 0
        for (i in buckets.indices) {
            if (buckets[i].anchorRowIndex <= rowIndex) index = i else break
        }
        return index
    }
}

object WaveIndexEngine {
    const val FAVORITES_BUCKET_KEY: Char = '★'
    const val NON_ALPHA_BUCKET_KEY: Char = '#'

    /**
     * Builds the Niagara-ordered surface: favorites star bucket first
     * (favorites in user order, then popup folders), '#' non-alpha bucket
     * next, then A-Z letter buckets.
     */
    fun build(projection: HomeProjection): WaveIndexSurface {
        val orderedSections = projection.allAppsSections.sortedWith(
            compareBy<AppSection> { if (it.key == NON_ALPHA_BUCKET_KEY) 0 else 1 }
                .thenBy { it.key },
        )

        val rows = ArrayList<WaveRow>()
        val buckets = ArrayList<WaveBucket>()

        val starRowCount = projection.favorites.size + projection.popupFolders.size
        if (starRowCount > 0) {
            buckets += WaveBucket(FAVORITES_BUCKET_KEY, WaveBucketKind.FAVORITES, rows.size, starRowCount)
            projection.favorites.forEach { rows += WaveRow.AppRow(it) }
            projection.popupFolders.forEach { rows += WaveRow.FolderRow(it) }
        }

        for (section in orderedSections) {
            // A hand-built projection can contain an empty section even though
            // HomeProjectionEngine never emits one. Dropping it keeps bucket
            // invariants intact instead of crashing the home surface.
            if (section.apps.isEmpty()) continue
            val kind =
                if (section.key == NON_ALPHA_BUCKET_KEY) WaveBucketKind.NON_ALPHA else WaveBucketKind.LETTER
            buckets += WaveBucket(section.key, kind, rows.size, section.apps.size)
            section.apps.forEach { rows += WaveRow.AppRow(it) }
        }

        return WaveIndexSurface(buckets = buckets, rows = rows)
    }

    fun build(
        apps: List<AppEntry>,
        favoriteKeys: List<String>,
        folders: List<PopupFolder>,
    ): WaveIndexSurface = build(HomeProjectionEngine.project(apps, favoriteKeys, folders))
}
