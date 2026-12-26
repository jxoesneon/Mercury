package dev.mercury.launcher.ui

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.foundation.shape.GenericShape
import dev.mercury.launcher.domain.model.IconShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import dev.mercury.launcher.core.index.AppSection
import dev.mercury.launcher.core.physics.SpringState
import dev.mercury.launcher.core.physics.WaveConfig
import dev.mercury.launcher.core.physics.WavePhysicsEngine
import dev.mercury.launcher.core.search.UtilityResult
import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.ClockStyle
import dev.mercury.launcher.domain.model.Handedness
import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.NotificationPriority
import dev.mercury.launcher.domain.model.PopupFolder
import dev.mercury.launcher.domain.model.ProfileType
import dev.mercury.launcher.domain.model.WallpaperPalette
import dev.mercury.launcher.domain.model.WidgetSlot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Rail bucket that represents the favorites section at the top of the list. */
const val MERCURY_FAVORITES_BUCKET: Char = '★'

/** Tiles per row in an expanded popup folder's app grid. */
private const val FOLDER_GRID_COLUMNS: Int = 4

/** Vertical spacing between home LazyColumn rows; must match its arrangement. */
private val HOME_LIST_ITEM_SPACING = 6.dp

/** Vertical travel after a long-press that switches a favorite into reorder mode. */
private val FAVORITE_REORDER_ACTIVATION = 24.dp

/** Distance from the list viewport edge that auto-scrolls during favorite reorder. */
private val REORDER_EDGE_SCROLL_ZONE = 48.dp

/** Release velocity (px/s) that triggers the root swipe callbacks. */
private const val HOME_FLING_VELOCITY_PX_PER_SEC: Float = 1500f

/** Sampling window (ms) used to estimate the release velocity of a fling. */
private const val HOME_FLING_VELOCITY_WINDOW_MS: Long = 100L

/** Minimum vertical travel for a root-level swipe to count as a fling. */
private val HOME_SWIPE_MIN_TRAVEL = 24.dp

/** Horizontal travel that opens the app pop-up sheet on an app row. */
private val APP_POPUP_SWIPE_DISTANCE = 72.dp

/** The popup swipe only fires when horizontal travel clearly dominates. */
private const val APP_POPUP_HORIZONTAL_DOMINANCE = 1.5f

/**
 * Additive, UI-layer search result for non-app hits (contacts, shortcuts, files,
 * actions, deep links). [id] may be a canonical app id or an opaque deep-link id.
 */
enum class MercurySearchResultKind {
    APP,
    SHORTCUT,
    CONTACT,
    EVENT,
    FILE,
    ACTION,
    PLUGIN,
}

data class MercurySearchResult(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val kind: MercurySearchResultKind = MercurySearchResultKind.APP,
    val deepLink: String? = null,
    val icon: ImageBitmap? = null,
)

/** Lightweight provider affordance rendered as a chip under search results. */
data class MercurySearchProvider(
    val id: String,
    val label: String,
    val trigger: String? = null,
)

/**
 * UI mirror of the active media-session state. [title] and [artist] can be
 * null while metadata is still resolving; [packageName] is the player app and
 * doubles as the display fallback when no title is available.
 */
data class MediaControlUiState(
    val title: String?,
    val artist: String?,
    val packageName: String,
    val isPlaying: Boolean,
)

/**
 * UI model for one launcher-pinned shortcut chip on home. [id] is opaque to
 * the ui layer but must uniquely identify the pin for the host (a composite of
 * package/shortcut/profile is suitable when raw shortcut ids can collide).
 */
data class PinnedShortcutUi(
    val id: String,
    val label: String,
    val packageName: String,
    val icon: ImageBitmap? = null,
)

/**
 * One row in the merged search list: launcher apps and offline-source hits
 * (contacts, calendar, files, shortcuts) interleaved by score with apps
 * winning ties.
 */
sealed interface MercurySearchRow {
    val stableKey: String

    data class App(val app: AppEntry) : MercurySearchRow {
        override val stableKey get() = "app:" + app.key.toCanonicalId()
    }

    data class Extra(val result: MercurySearchResult) : MercurySearchRow {
        override val stableKey get() = "extra:" + result.id
    }
}

/** Long-press context-menu actions emitted for app rows. */
enum class AppAction {
    FAVORITE,
    UNFAVORITE,
    RENAME,
    HIDE,
    APP_INFO,
    /** Request an icon picker for this app (e.g. an icon-pack override). */
    CHANGE_ICON,
    /** Open the app pop-up sheet (notifications, shortcuts, app info). */
    POPUP,
    /** System uninstall flow for this app's package. */
    UNINSTALL,
}

/** Long-press context-menu actions emitted for folder rows. */
enum class FolderAction {
    RENAME,
    REMOVE,
    /** Toggle whether folder members also appear in All Apps. */
    TOGGLE_HIDE_MEMBERS,
    /** Launch the widget picker targeting this folder. */
    ADD_WIDGET,
}

/** Long-press context-menu actions emitted for folder member cells. */
enum class FolderMemberAction {
    /** Take the app out of the folder (it stays in All Apps). */
    REMOVE,
    /** Swap the member one slot earlier inside the folder. */
    MOVE_EARLIER,
    /** Swap the member one slot later inside the folder. */
    MOVE_LATER,
}

data class MercuryHomeUiState(
    val clockLabel: String,
    val dateAndWeatherLabel: String,
    val handedness: Handedness = Handedness.RIGHT,
    val widgetSlots: List<WidgetSlot> = emptyList(),
    val favorites: List<AppEntry> = emptyList(),
    val folders: List<PopupFolder> = emptyList(),
    val sections: List<AppSection> = emptyList(),
    val inlineNotifications: Map<String, List<NotificationItem>> = emptyMap(),
    val searchQuery: String = "",
    /** Merged, score-ranked search rows (apps and offline sources interleaved). */
    val searchRows: List<MercurySearchRow> = emptyList(),
    val utilityResult: UtilityResult? = null,
    val activeFolderId: String? = null,
    // ---- additive fields (defaults keep existing callers source-compatible) ----
    /** Wallpaper-derived palette; controls text/scrim contrast when set. */
    val wallpaperPalette: WallpaperPalette? = null,
    /** Canonical id -> app icon bitmap. Missing entries fall back to monograms. */
    val appIcons: Map<String, ImageBitmap> = emptyMap(),
    /** Canonical id -> unread badge count shown on the app icon. */
    val badgeCounts: Map<String, Int> = emptyMap(),
    /** Extra At-A-Glance slot labels (weather, agenda, etc.) under the date. */
    val glanceAccessoryLabels: List<String> = emptyList(),
    /** Show the contacts/calendar permission hint row while a query is active. */
    val showSearchPermissionHint: Boolean = false,
    /** Provider affordances (web/search hand-offs) rendered as chips. */
    val searchProviders: List<MercurySearchProvider> = emptyList(),
    /** Additional id -> app resolution map, e.g. for hidden folder members. */
    val appsByCanonicalId: Map<String, AppEntry> = emptyMap(),
    /** When true, rows show launch metadata when no notification is present. */
    val showLaunchMetadata: Boolean = false,
    // ---- private space / work profile rows ----
    /** Private-space apps for their own trailing section; empty while locked. */
    val privateApps: List<AppEntry> = emptyList(),
    /** Header label for the private section (pre-localized by the host). */
    val privateSectionLabel: String = "Private",
    /** Trailing private-space lock/unlock row labels; null hides the row. */
    val privateSpaceRowLabels: ProfileRowLabels? = null,
    /** Trailing work-profile pause/resume row labels; null hides the row. */
    val workProfileRowLabels: ProfileRowLabels? = null,
    /** Marker text shown on archived apps (pre-localized by the host). */
    val archivedLabel: String = "Archived",
    /**
     * Number of columns used by section app rows on home. Values <= 1 keep
     * the legacy one-row-per-app list; favorites, folders and widgets never
     * participate in the grid.
     */
    val columnCount: Int = 1,
)

/** Pre-localized texts for a trailing profile toggle row. */
data class ProfileRowLabels(
    val title: String,
    val status: String,
    val action: String,
)

internal class HomeColors(
    val textPrimary: Color,
    val textSecondary: Color,
    val textFaint: Color,
    val accent: Color,
    val scrim: Color,
    val cardBackground: Color,
    val outline: Color,
    /** Unread-badge fill; themed to the resolved accent when a theme applies. */
    val badge: Color = Color(0xFFC5424E),
    /** Content color on top of [badge]. */
    val onBadge: Color = Color.White,
)

@Composable
private fun rememberHomeColors(
    palette: WallpaperPalette?,
    hasWallpaper: Boolean,
): HomeColors {
    val darkText = palette?.supportsDarkText == true
    return remember(darkText, hasWallpaper) {
        if (darkText) {
            HomeColors(
                textPrimary = Color(0xFF10141B),
                textSecondary = Color(0xFF3C4552),
                textFaint = Color(0x8854606F),
                accent = Color(0xFF2563C4),
                scrim = if (hasWallpaper) Color(0x52FFFFFF) else Color(0xFFF6F7F9),
                cardBackground = Color(0xDFFFFFFF),
                outline = Color(0x663C4552),
            )
        } else {
            HomeColors(
                textPrimary = Color(0xFFF3F5F8),
                textSecondary = Color(0xFFAAB2BE),
                textFaint = Color(0x889EA7B4),
                accent = Color(0xFF9AC5FF),
                scrim = if (hasWallpaper) Color(0x660A0C10) else Color(0xFF0E1013),
                cardBackground = Color(0xE61D2430),
                outline = Color(0x66AAB2BE),
            )
        }
    }
}

/**
 * Layers a resolved [UiTheme] over the wallpaper-derived [HomeColors]. Every
 * hardcoded color the theme knows about is replaced; [HomeColors.textFaint]
 * and [HomeColors.outline] — which have no flat-theme counterpart — derive
 * from the theme's secondary text and variant surface so they stay consistent
 * with the override. Null [theme] returns [base] unchanged, keeping the
 * legacy wallpaper-palette behavior byte-identical.
 */
internal fun applyThemeOverride(base: HomeColors, theme: UiTheme?): HomeColors {
    if (theme == null) return base
    return HomeColors(
        textPrimary = Color(theme.textPrimary),
        textSecondary = Color(theme.textSecondary),
        textFaint = Color(theme.textSecondary).copy(alpha = 0.53f),
        accent = Color(theme.accent),
        scrim = Color(theme.scrim),
        cardBackground = Color(theme.surface),
        outline = Color(theme.surfaceVariant),
        badge = Color(theme.accent),
        onBadge = Color(theme.onAccent),
    )
}

/** Provides the selected launcher icon shape to deep fallback renderers. */
val LocalIconShape = compositionLocalOf<IconShape?> { null }

@Composable
fun MercuryHomeScreen(
    state: MercuryHomeUiState,
    onLaunchApp: (AppKey) -> Unit,
    onLaunchCanonicalId: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    /** Bucket selected; [isSnapTarget] is true when the pick lands on a populated section. */
    onSelectBucket: (Char, Boolean) -> Unit,
    /** Fires when a rail scrub gesture ends (finger lifted or cancelled). */
    onScrubEnd: () -> Unit = {},
    onToggleFolder: (String?) -> Unit,
    modifier: Modifier = Modifier,
    // ---- additive parameters (defaults keep existing callers compatible) ----
    /** Optional wallpaper; a dark fallback is used when null. */
    wallpaper: Painter? = null,
    /** Internal list state for anchor scrolling; host may hoist it. */
    listState: LazyListState = rememberLazyListState(),
    /**
     * Independent list state for search results. Kept separate from [listState]
     * so the home scroll position is preserved when the query clears.
     */
    searchListState: LazyListState = rememberLazyListState(),
    /** Mixed-type search hit launches; defaults to canonical launches for APPs. */
    onLaunchSearchResult: (MercurySearchResult) -> Unit = { result ->
        if (result.kind == MercurySearchResultKind.APP) onLaunchCanonicalId(result.id)
    },
    /** Provider chip taps (e.g. hand "!g" searches to a web provider). */
    onOpenSearchProvider: (MercurySearchProvider) -> Unit = {},
    /** Optional settings affordance rendered in the header when non-null. */
    onOpenSettings: (() -> Unit)? = null,
    /** Optional notification-access affordance rendered when non-null. */
    onOpenNotificationAccess: (() -> Unit)? = null,
    /** Double-tap on the clock (e.g. lock-screen gesture); null disables. */
    onClockDoubleTap: (() -> Unit)? = null,
    /** IME "search" key press; host typically launches the top result. */
    onSearchSubmit: () -> Unit = {},
    /** Long-press context-menu actions on app rows (favorites + A-Z sections). */
    onAppAction: (AppEntry, AppAction) -> Unit = { _, _ -> },
    /** App rename confirm; null (empty field) clears the custom label. */
    onRenameApp: (AppEntry, String?) -> Unit = { _, _ -> },
    /** Long-press context-menu actions on folder rows. */
    onFolderAction: (PopupFolder, FolderAction) -> Unit = { _, _ -> },
    /** Folder rename confirm; null (empty field) resets the folder name. */
    onRenameFolder: (PopupFolder, String?) -> Unit = { _, _ -> },
    /** Long-press member ops inside an expanded folder. */
    onFolderMemberAction: (PopupFolder, String, FolderMemberAction) -> Unit = { _, _, _ -> },
    /**
     * Creates a folder with the given (possibly null -> default) name holding
     * [AppEntry]; replaces the old implicit "New folder" creation.
     */
    onCreateFolder: (AppEntry, String?) -> Unit = { _, _ -> },
    /** appWidgetId -> host view for widgets embedded inside folders. */
    folderWidgetViews: Map<Int, View> = emptyMap(),
    /** Widget resize: (appWidgetId, new minHeightDp) persisted by the host. */
    onResizeWidget: (appWidgetId: Int, minHeightDp: Int) -> Unit = { _, _ -> },
    /** Utility card taps; wired for bang/web redirect results. */
    onUtilityResultClick: (UtilityResult) -> Unit = {},
    /** Add-to-folder picker confirm for an existing folder id. */
    onAddToFolder: (AppEntry, String) -> Unit = { _, _ -> },
    /** appWidgetId -> host view for widget slots rendered on the home surface. */
    widgetViews: Map<Int, View> = emptyMap(),
    /** Favorites reorder: emitted on drop as (fromIndex, toIndex). */
    onReorderFavorite: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    /** Fast downward fling a child did not consume (e.g. expand the shade). */
    onSwipeDown: () -> Unit = {},
    /** Fast upward fling a child did not consume (e.g. focus search). */
    onSwipeUp: () -> Unit = {},
    /** "Remove widget" from a widget slot's long-press menu; arg is appWidgetId. */
    onRemoveWidget: (appWidgetId: Int) -> Unit = {},
    /** Launches the system widget picker to add a new home widget. */
    onPickWidget: () -> Unit = {},
    /**
     * When true the system wallpaper is drawn behind this surface
     * (`windowShowWallpaper`); the scrim stays translucent instead of falling
     * back to the opaque placeholder background.
     */
    showsSystemWallpaper: Boolean = false,
    /** Focus requester for the search field; hoisted so swipe-up can focus it. */
    searchFocusRequester: FocusRequester = remember { FocusRequester() },
    /** Inline notification preview tapped — host opens the posted notification. */
    onOpenNotification: (NotificationItem) -> Unit = {},
    /** Inline notification preview swiped/menu-dismissed. */
    onDismissNotification: (NotificationItem) -> Unit = {},
    /** Inline reply field submitted for a reply-capable notification. */
    onReplyNotification: (NotificationItem, String) -> Unit = { _, _ -> },
    /** Private-space lock/unlock row tapped. */
    onTogglePrivateSpace: () -> Unit = {},
    /** Work-profile pause/resume row tapped. */
    onToggleWorkProfile: () -> Unit = {},
    /** Archived app tapped — host runs the unarchive request instead of launch. */
    onUnarchiveApp: (AppEntry) -> Unit = {},
    /** Long-press on the search glyph — host launches the assistant. */
    onAssistant: () -> Unit = {},
    /** Permission hint row tapped — host opens app settings. */
    onOpenSearchSettings: () -> Unit = {},
    /** Single tap on the clock (e.g. open the clock app); double-tap still wins. */
    onClockTap: () -> Unit = {},
    /** Single tap on the date/weather line (e.g. open the calendar). */
    onDateTap: () -> Unit = {},
    /** Active media session; null hides the compact transport card. */
    mediaControl: MediaControlUiState? = null,
    /** Transport callbacks for the media card. */
    onMediaPlayPause: () -> Unit = {},
    onMediaNext: () -> Unit = {},
    onMediaPrevious: () -> Unit = {},
    /** Bell tap hook; the digest sheet still opens when digest items exist. */
    onBellTap: () -> Unit = {},
    /** Pinned shortcut chips rendered above favorites when non-empty. */
    pinnedShortcuts: List<PinnedShortcutUi> = emptyList(),
    onLaunchPinnedShortcut: (String) -> Unit = {},
    onUnpinShortcut: (String) -> Unit = {},
    /**
     * Minimal badge mode: numeric unread badges stay, but inline notification
     * preview text rows are suppressed entirely.
     */
    minimalBadgesOnly: Boolean = false,
    /**
     * Resolved theme override. When non-null it replaces every hardcoded
     * color: scrims, text, search-bar surfaces, the alphabet rail accent,
     * popup/sheet surfaces and badge accents. Null keeps the legacy
     * wallpaper-palette behavior byte-identical. See [UiTheme] for the
     * domain `ResolvedTheme` mapping seam.
     */
    theme: UiTheme? = null,
    /** Home clock face; defaults to the original thin-outline rendering. */
    clockStyle: ClockStyle = ClockStyle.OUTLINE,
    /**
     * Typeface backing the clock faces (e.g. bebas-neue / manrope bold for
     * [ClockStyle.BOLD_CONDENSED]); null uses the system default typeface.
     */
    clockTypeface: Typeface? = null,
    /**
     * Icon size multiplier threaded to every icon render site (favorites,
     * app rows, folder members, pinned shortcuts, search extras). The
     * integrator passes `ThemePreference.iconSizePercent / 100f`.
     */
    iconSizeScale: Float = 1f,
    /** Shape applied to monogram fallbacks (bitmaps arrive pre-shaped). */
    iconShape: IconShape? = null,
) {
    val hasWallpaper = wallpaper != null || showsSystemWallpaper
    val baseColors = rememberHomeColors(state.wallpaperPalette, hasWallpaper)
    val colors = remember(baseColors, theme) { applyThemeOverride(baseColors, theme) }
    val iconScale = coerceIconSizeScale(iconSizeScale)
    val scope = rememberCoroutineScope()
    var scrubBucket by remember { mutableStateOf<Char?>(null) }
    var notificationDigestVisible by remember { mutableStateOf(false) }
    val digestNotifications = remember(state.inlineNotifications) {
        flattenNotificationDigest(state.inlineNotifications)
    }

    // Keyed on the actual inputs, not the whole state object: clock ticks and
    // other unrelated emissions must not rebuild this O(apps) map.
    val appsById = remember(
        state.sections, state.favorites, state.searchRows,
        state.privateApps, state.appsByCanonicalId,
    ) {
        buildMap {
            state.sections.forEach { section ->
                section.apps.forEach { put(it.key.toCanonicalId(), it) }
            }
            state.favorites.forEach { put(it.key.toCanonicalId(), it) }
            state.searchRows.forEach { row ->
                if (row is MercurySearchRow.App) put(row.app.key.toCanonicalId(), row.app)
            }
            state.privateApps.forEach { put(it.key.toCanonicalId(), it) }
            putAll(state.appsByCanonicalId)
        }
    }

    val favoriteIds = remember(state.favorites) {
        state.favorites.mapTo(mutableSetOf()) { it.key.toCanonicalId() }
    }

    // Flat row model so rail buckets map to stable LazyColumn anchor indices.
    // The '#' (non-alphabetic) section renders first so list order matches the
    // rail's star -> '#' -> A-Z order; AlphabeticalIndexEngine keeps emitting
    // '#' last and its pinned test is untouched.
    val flatHomeRows = remember(
        state.favorites, state.folders, state.sections,
        state.privateApps, state.privateSpaceRowLabels, state.workProfileRowLabels,
    ) {
        buildList<HomeRow> {
            state.favorites.forEach { add(HomeRow.FavoriteRow(it)) }
            state.folders.forEach { add(HomeRow.FolderRow(it)) }
            state.sections
                .sortedBy { if (it.key == '#') 0 else 1 }
                .forEach { section ->
                    add(HomeRow.SectionHeaderRow(section.key))
                    section.apps.forEach { add(HomeRow.SectionAppRow(it)) }
                }
            // Private apps get their own trailing section while unlocked —
            // never mixed into the A-Z sections above.
            if (state.privateApps.isNotEmpty()) {
                add(HomeRow.PrivateSectionHeaderRow)
                state.privateApps.forEach { add(HomeRow.SectionAppRow(it)) }
            }
            if (state.privateSpaceRowLabels != null) add(HomeRow.PrivateSpaceRow)
            if (state.workProfileRowLabels != null) add(HomeRow.WorkProfileRow)
        }
    }
    // Multi-column mode groups only contiguous SectionAppRows. Headers stay
    // standalone LazyColumn items, so computeRailAnchors can continue to use
    // plain item indices without a second coordinate system.
    val homeRows = remember(flatHomeRows, state.columnCount) {
        chunkHomeRowsForColumns(flatHomeRows, state.columnCount)
    }
    // Widgets, media controls and pinned shortcuts share ONE leading
    // LazyColumn row. Rail anchors therefore shift by at most one item no
    // matter how many of those optional surfaces are present.
    val sortedWidgetSlots = remember(state.widgetSlots) {
        state.widgetSlots
            .sortedWith(compareBy(WidgetSlot::pageIndex).thenBy(WidgetSlot::appWidgetId))
    }
    val leadingRowCount = if (
        sortedWidgetSlots.isNotEmpty() || mediaControl != null || pinnedShortcuts.isNotEmpty()
    ) 1 else 0
    val bucketAnchors = remember(homeRows, leadingRowCount) {
        computeRailAnchors(homeRows, leadingRowCount)
    }
    // Niagara rail order: favorites star, '#', then A-Z.
    val railBuckets = remember {
        buildList {
            add(MERCURY_FAVORITES_BUCKET)
            add('#')
            ('A'..'Z').forEach { add(it) }
        }
    }
    // Bucket of the first visible list row, for the rail's passive highlight.
    // derivedStateOf keeps recomposition scoped to actual bucket changes.
    val scrollActiveBucket by remember(bucketAnchors) {
        derivedStateOf {
            val index = listState.firstVisibleItemIndex
            bucketAnchors.entries
                .filter { it.value <= index }
                .maxByOrNull { it.value }?.key
                ?: MERCURY_FAVORITES_BUCKET
        }
    }
    // Taps settle with an animated scroll; active scrubs snap instantly so
    // the list tracks the finger instead of trailing it with a queue of
    // animateScrollToItem launches.
    val selectBucket: (Char, Boolean) -> Unit = { bucket, isSnapTarget ->
        bucketAnchors[bucket]?.let { anchor ->
            scope.launch { listState.animateScrollToItem(anchor) }
        }
        onSelectBucket(bucket, isSnapTarget)
    }
    val scrubSelectBucket: (Char, Boolean) -> Unit = { bucket, isSnapTarget ->
        bucketAnchors[bucket]?.let { anchor ->
            scope.launch { listState.scrollToItem(anchor) }
        }
        onSelectBucket(bucket, isSnapTarget)
    }

    // Every query change restarts the results list at the top; the home list
    // keeps its own state so clearing the query restores the home position.
    LaunchedEffect(state.searchQuery) {
        if (state.searchQuery.isNotBlank()) searchListState.scrollToItem(0)
    }

    // System bars, display cutout and the IME inset pad the content column and
    // the rail; the scrim/wallpaper layer underneath stays full-bleed.
    val contentInsets = WindowInsets.statusBars
        .union(WindowInsets.navigationBars)
        .union(WindowInsets.displayCutout)
        .union(WindowInsets.ime)

    val currentOnSwipeUp by rememberUpdatedState(onSwipeUp)
    val currentOnSwipeDown by rememberUpdatedState(onSwipeDown)

    CompositionLocalProvider(LocalIconShape provides iconShape) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.scrim)
            // Fast vertical flings that children leave unconsumed (e.g. over the
            // header or when the list cannot scroll) fire the swipe callbacks;
            // slow drags and real list scrolling stay with the LazyColumn.
            // rememberUpdatedState: keyed on Unit so new lambda instances never
            // restart the detector and abort in-flight gestures.
            .pointerInput(Unit) {
                detectHomeSwipeFlings(
                    onSwipeUp = { currentOnSwipeUp() },
                    onSwipeDown = { currentOnSwipeDown() },
                )
            },
    ) {
        if (wallpaper != null) {
            Image(
                painter = wallpaper,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            Box(modifier = Modifier.fillMaxSize().background(colors.scrim))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(contentInsets)
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .padding(
                    end = if (state.handedness == Handedness.RIGHT) 32.dp else 0.dp,
                    start = if (state.handedness == Handedness.LEFT) 32.dp else 0.dp,
                ),
        ) {
            AtAGlanceHeader(
                clockLabel = state.clockLabel,
                subtitle = state.dateAndWeatherLabel,
                accessoryLabels = state.glanceAccessoryLabels,
                colors = colors,
                onSearchClick = { searchFocusRequester.requestFocus() },
                onOpenSettings = onOpenSettings,
                onBellClick = when {
                    digestNotifications.isNotEmpty() -> {
                        {
                            onBellTap()
                            notificationDigestVisible = true
                        }
                    }
                    onOpenNotificationAccess != null -> {
                        {
                            onBellTap()
                            onOpenNotificationAccess()
                        }
                    }
                    else -> null
                },
                onClockDoubleTap = onClockDoubleTap,
                onClockTap = onClockTap,
                onDateTap = onDateTap,
                clockStyle = clockStyle,
                clockTypeface = clockTypeface,
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (state.searchQuery.isNotBlank()) {
                LazyColumn(
                    state = searchListState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.utilityResult?.let { result ->
                        item(key = "utility") {
                            UtilityResultCard(
                                result = result,
                                colors = colors,
                                onClick = { onUtilityResultClick(result) },
                            )
                        }
                    }
                    items(
                        state.searchRows,
                        key = { it.stableKey },
                    ) { row ->
                        when (row) {
                            is MercurySearchRow.App -> AppListRow(
                                app = row.app,
                                icon = state.appIcons[row.app.key.toCanonicalId()],
                                badgeCount = state.badgeCounts[row.app.key.toCanonicalId()] ?: 0,
                                notifications = state.inlineNotifications[
                                    notificationKeyFor(row.app.key.toCanonicalId()),
                                ].orEmpty(),
                                colors = colors,
                                showLaunchMetadata = state.showLaunchMetadata,
                                onClick = { onLaunchApp(row.app.key) },
                                // Same long-press context actions as the main
                                // list rows: favorite/hide/rename/folder and
                                // unarchive routing must not disappear just
                                // because the row surfaced through search.
                                isFavorite = row.app.key.toCanonicalId() in favoriteIds,
                                onAppAction = { action -> onAppAction(row.app, action) },
                                onRename = { label -> onRenameApp(row.app, label) },
                                folders = state.folders,
                                onAddToFolder = { folderId -> onAddToFolder(row.app, folderId) },
                                onCreateFolder = { name -> onCreateFolder(row.app, name) },
                                onOpenNotification = onOpenNotification,
                                onDismissNotification = onDismissNotification,
                                onReplyNotification = onReplyNotification,
                                onPopup = { onAppAction(row.app, AppAction.POPUP) },
                                popupSwipeRight = state.handedness == Handedness.RIGHT,
                                onUnarchive = { onUnarchiveApp(row.app) },
                                archivedLabel = state.archivedLabel,
                                minimalBadgesOnly = minimalBadgesOnly,
                                iconSizeScale = iconScale,
                            )
                            is MercurySearchRow.Extra -> ExtraSearchResultRow(
                                result = row.result,
                                colors = colors,
                                onClick = { onLaunchSearchResult(row.result) },
                                iconSizeScale = iconScale,
                            )
                        }
                    }
                    if (state.showSearchPermissionHint) {
                        item(key = "search-permission-hint") {
                            SearchPermissionHintRow(
                                colors = colors,
                                onClick = onOpenSearchSettings,
                            )
                        }
                    }
                    if (state.searchProviders.isNotEmpty()) {
                        item(key = "providers") {
                            SearchProviderRow(
                                providers = state.searchProviders,
                                colors = colors,
                                onOpenProvider = onOpenSearchProvider,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(HOME_LIST_ITEM_SPACING),
                ) {
                    if (leadingRowCount == 1) {
                        item(key = "media-widgets-pins", contentType = "leading-surfaces") {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                mediaControl?.let { media ->
                                    val mediaFallbackLabel = remember(appsById, media.packageName) {
                                        appsById.values
                                            .firstOrNull { it.key.packageName == media.packageName }
                                            ?.effectiveLabel
                                            ?: media.packageName
                                    }
                                    MediaControlCard(
                                        media = media,
                                        fallbackLabel = mediaFallbackLabel,
                                        colors = colors,
                                        onPlayPause = onMediaPlayPause,
                                        onNext = onMediaNext,
                                        onPrevious = onMediaPrevious,
                                    )
                                    if (sortedWidgetSlots.isNotEmpty() || pinnedShortcuts.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                    }
                                }
                                if (sortedWidgetSlots.isNotEmpty()) {
                                    WidgetPagerRow(
                                        slots = sortedWidgetSlots,
                                        widgetViews = widgetViews,
                                        colors = colors,
                                        onRemoveWidget = onRemoveWidget,
                                        onResizeWidget = onResizeWidget,
                                        onPickWidget = onPickWidget,
                                    )
                                    if (pinnedShortcuts.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                    }
                                }
                                if (pinnedShortcuts.isNotEmpty()) {
                                    PinnedShortcutRow(
                                        shortcuts = pinnedShortcuts,
                                        colors = colors,
                                        onLaunch = onLaunchPinnedShortcut,
                                        onUnpin = onUnpinShortcut,
                                        iconSizeScale = iconScale,
                                    )
                                }
                            }
                        }
                    }
                    itemsIndexed(
                        items = homeRows,
                        key = { _, row -> row.stableKey },
                        contentType = { _, row -> row.contentType },
                    ) { index, row ->
                        when (row) {
                            is HomeRow.SectionHeaderRow ->
                                SectionHeader(letter = row.letter, colors = colors)
                            HomeRow.PrivateSectionHeaderRow ->
                                LabeledSectionHeader(
                                    title = state.privateSectionLabel,
                                    colors = colors,
                                )
                            HomeRow.PrivateSpaceRow -> {
                                val labels = state.privateSpaceRowLabels
                                if (labels != null) {
                                    ProfileToggleRow(
                                        labels = labels,
                                        colors = colors,
                                        onClick = onTogglePrivateSpace,
                                    )
                                }
                            }
                            HomeRow.WorkProfileRow -> {
                                val labels = state.workProfileRowLabels
                                if (labels != null) {
                                    ProfileToggleRow(
                                        labels = labels,
                                        colors = colors,
                                        onClick = onToggleWorkProfile,
                                    )
                                }
                            }
                            is HomeRow.FavoriteRow -> AppListRow(
                                app = row.app,
                                icon = state.appIcons[row.app.key.toCanonicalId()],
                                badgeCount = state.badgeCounts[row.app.key.toCanonicalId()] ?: 0,
                                notifications = state.inlineNotifications[
                                    notificationKeyFor(row.app.key.toCanonicalId()),
                                ].orEmpty(),
                                colors = colors,
                                showLaunchMetadata = state.showLaunchMetadata,
                                onClick = { onLaunchApp(row.app.key) },
                                isFavorite = true,
                                onAppAction = { action -> onAppAction(row.app, action) },
                                onRename = { label -> onRenameApp(row.app, label) },
                                folders = state.folders,
                                onAddToFolder = { folderId -> onAddToFolder(row.app, folderId) },
                                onCreateFolder = { name -> onCreateFolder(row.app, name) },
                                // Favorites lead homeRows, so the flat index is
                                // also the favorite slot index.
                                reorderIndex = index,
                                reorderCount = state.favorites.size,
                                onReorder = onReorderFavorite,
                                reorderListState = listState,
                                reorderLazyBaseIndex = leadingRowCount,
                                onOpenNotification = onOpenNotification,
                                onDismissNotification = onDismissNotification,
                                onReplyNotification = onReplyNotification,
                                onPopup = { onAppAction(row.app, AppAction.POPUP) },
                                popupSwipeRight = state.handedness == Handedness.RIGHT,
                                onUnarchive = { onUnarchiveApp(row.app) },
                                archivedLabel = state.archivedLabel,
                                minimalBadgesOnly = minimalBadgesOnly,
                                iconSizeScale = iconScale,
                            )
                            is HomeRow.SectionAppChunkRow -> Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                row.apps.forEach { app ->
                                    Box(modifier = Modifier.weight(1f)) {
                                        AppListRow(
                                            app = app,
                                            icon = state.appIcons[app.key.toCanonicalId()],
                                            badgeCount = state.badgeCounts[app.key.toCanonicalId()] ?: 0,
                                            notifications = state.inlineNotifications[
                                                notificationKeyFor(app.key.toCanonicalId()),
                                            ].orEmpty(),
                                            colors = colors,
                                            showLaunchMetadata = state.showLaunchMetadata,
                                            onClick = { onLaunchApp(app.key) },
                                            isFavorite = app.key.toCanonicalId() in favoriteIds,
                                            onAppAction = { action -> onAppAction(app, action) },
                                            onRename = { label -> onRenameApp(app, label) },
                                            folders = state.folders,
                                            onAddToFolder = { folderId -> onAddToFolder(app, folderId) },
                                            onCreateFolder = { name -> onCreateFolder(app, name) },
                                            onOpenNotification = onOpenNotification,
                                            onDismissNotification = onDismissNotification,
                                            onReplyNotification = onReplyNotification,
                                            onPopup = { onAppAction(app, AppAction.POPUP) },
                                            popupSwipeRight = state.handedness == Handedness.RIGHT,
                                            onUnarchive = { onUnarchiveApp(app) },
                                            archivedLabel = state.archivedLabel,
                                            minimalBadgesOnly = minimalBadgesOnly,
                                            iconSizeScale = iconScale,
                                        )
                                    }
                                }
                                repeat((state.columnCount - row.apps.size).coerceAtLeast(0)) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                            is HomeRow.SectionAppRow -> AppListRow(
                                app = row.app,
                                icon = state.appIcons[row.app.key.toCanonicalId()],
                                badgeCount = state.badgeCounts[row.app.key.toCanonicalId()] ?: 0,
                                notifications = state.inlineNotifications[
                                    notificationKeyFor(row.app.key.toCanonicalId()),
                                ].orEmpty(),
                                colors = colors,
                                showLaunchMetadata = state.showLaunchMetadata,
                                onClick = { onLaunchApp(row.app.key) },
                                isFavorite = row.app.key.toCanonicalId() in favoriteIds,
                                onAppAction = { action -> onAppAction(row.app, action) },
                                onRename = { label -> onRenameApp(row.app, label) },
                                folders = state.folders,
                                onAddToFolder = { folderId -> onAddToFolder(row.app, folderId) },
                                onCreateFolder = { name -> onCreateFolder(row.app, name) },
                                onOpenNotification = onOpenNotification,
                                onDismissNotification = onDismissNotification,
                                onReplyNotification = onReplyNotification,
                                onPopup = { onAppAction(row.app, AppAction.POPUP) },
                                popupSwipeRight = state.handedness == Handedness.RIGHT,
                                onUnarchive = { onUnarchiveApp(row.app) },
                                archivedLabel = state.archivedLabel,
                                minimalBadgesOnly = minimalBadgesOnly,
                                iconSizeScale = iconScale,
                            )
                            is HomeRow.FolderRow -> PopupFolderRow(
                                folder = row.folder,
                                expanded = state.activeFolderId == row.folder.id,
                                appsById = appsById,
                                appIcons = state.appIcons,
                                colors = colors,
                                onToggle = {
                                    onToggleFolder(
                                        if (state.activeFolderId == row.folder.id) null else row.folder.id,
                                    )
                                },
                                onLaunchCanonicalId = onLaunchCanonicalId,
                                onFolderAction = { action -> onFolderAction(row.folder, action) },
                                onRenameFolder = { name -> onRenameFolder(row.folder, name) },
                                onFolderMemberAction = { id, memberAction ->
                                    onFolderMemberAction(row.folder, id, memberAction)
                                },
                                folderWidgetViews = folderWidgetViews,
                                onRemoveWidget = onRemoveWidget,
                                iconSizeScale = iconScale,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            HomeSearchPill(
                query = state.searchQuery,
                onQueryChange = onSearchQueryChange,
                providers = state.searchProviders,
                colors = colors,
                focusRequester = searchFocusRequester,
                onOpenProvider = onOpenSearchProvider,
                onSubmit = onSearchSubmit,
                onAssistant = onAssistant,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (homeRows.isNotEmpty() && state.searchQuery.isBlank()) {
            WaveAlphabetScrollbar(
                buckets = railBuckets,
                handedness = state.handedness,
                onSelectBucket = selectBucket,
                onScrubBucket = scrubSelectBucket,
                modifier = Modifier
                    .align(
                        if (state.handedness == Handedness.RIGHT) {
                            Alignment.CenterEnd
                        } else {
                            Alignment.CenterStart
                        },
                    )
                    .fillMaxHeight(0.75f)
                    .width(32.dp)
                    .windowInsetsPadding(contentInsets),
                activeBuckets = bucketAnchors.keys,
                accentColor = colors.accent,
                textColor = colors.textSecondary,
                // While scrubbing the pointer position drives the highlight;
                // otherwise mirror the first visible section.
                highlightedBucket = if (scrubBucket == null) scrollActiveBucket else null,
                onActiveBucketChange = { bucket ->
                    scrubBucket = bucket
                    if (bucket == null) onScrubEnd()
                },
            )

            scrubBucket?.let { bucket ->
                Box(
                    modifier = Modifier
                        .align(
                            if (state.handedness == Handedness.RIGHT) {
                                Alignment.CenterEnd
                            } else {
                                Alignment.CenterStart
                            },
                        )
                        .padding(
                            end = if (state.handedness == Handedness.RIGHT) 44.dp else 0.dp,
                            start = if (state.handedness == Handedness.LEFT) 44.dp else 0.dp,
                        )
                        .size(56.dp)
                        .background(colors.cardBackground, CircleShape)
                        .semantics {
                            contentDescription = "Jumping to section " +
                                if (bucket == MERCURY_FAVORITES_BUCKET) "favorites" else bucket.toString()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = bucket.toString(),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accent,
                    )
                }
            }
        }
    }
    }

    if (notificationDigestVisible) {
        NotificationDigestSheet(
            notifications = digestNotifications,
            onOpenNotification = onOpenNotification,
            onDismissNotification = onDismissNotification,
            onOpenNotificationAccess = onOpenNotificationAccess,
            onDismiss = { notificationDigestVisible = false },
            theme = theme,
        )
    }
}

// ---------------------------------------------------------------------------
// Root-level vertical flings (swipe up / swipe down)
// ---------------------------------------------------------------------------

/**
 * Fires [onSwipeUp]/[onSwipeDown] for fast vertical flings the children did not
 * consume. This runs on the root Box — the last node to see each event — so a
 * drag the LazyColumn actually scrolled marks its events consumed and wins;
 * only flings over non-scrolling surfaces (header, spacers, a fully-scrolled
 * list edge, or when content fits without scrolling) trigger the callbacks.
 * Tradeoff: a fling that scrolls the list, or one swallowed by an edge
 * overscroll effect, never reaches here — by design.
 */
private suspend fun PointerInputScope.detectHomeSwipeFlings(
    onSwipeUp: () -> Unit,
    onSwipeDown: () -> Unit,
) {
    val minTravelPx = HOME_SWIPE_MIN_TRAVEL.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // (uptimeMillis, y) samples for a sliding release-velocity estimate.
        val samples = ArrayDeque<Pair<Long, Float>>()
        fun record(change: PointerInputChange) {
            samples.addLast(change.uptimeMillis to change.position.y)
            while (
                samples.size > 1 &&
                change.uptimeMillis - samples.first().first > HOME_FLING_VELOCITY_WINDOW_MS
            ) {
                samples.removeFirst()
            }
        }
        record(down)
        // Consumption tracking covers POSITION CHANGES only. Clickable rows
        // consume the initial down for press tracking — and once that down is
        // consumed `isConsumed` keeps reporting true for the rest of the
        // stream, which used to disqualify every fling starting on a row even
        // when nothing ever scrolled. A child that actually drags or scrolls
        // consumes the move deltas, and only that marks the gesture claimed.
        var positionConsumedByChild = false
        val startX = down.position.x
        val startY = down.position.y
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
                // Net displacement, not the cumulative |delta| sum: jittery
                // fingers that wander back and forth must not accumulate
                // enough absolute travel to false-trigger a fling.
                val netDx = change.position.x - startX
                val netDy = change.position.y - startY
                if (
                    !positionConsumedByChild &&
                    abs(netDy) >= minTravelPx &&
                    abs(netDy) > abs(netDx) &&
                    samples.size >= 2
                ) {
                    val (startT, sampleStartY) = samples.first()
                    val dtMs = (change.uptimeMillis - startT).coerceAtLeast(1)
                    val velocityY = (change.position.y - sampleStartY) * 1000f / dtMs
                    when {
                        netDy > 0 && velocityY >= HOME_FLING_VELOCITY_PX_PER_SEC -> onSwipeDown()
                        netDy < 0 && velocityY <= -HOME_FLING_VELOCITY_PX_PER_SEC -> onSwipeUp()
                    }
                }
                break
            }
            // Any consumed portion of a move means a child is dragging or
            // scrolling this gesture; unconsumed moves keep the fling alive.
            if (change.positionChange() != change.positionChangeIgnoreConsumed()) {
                positionConsumedByChild = true
            }
            record(change)
        }
    }
}

/**
 * Horizontal swipe on an app row that opens the app pop-up sheet. Runs on the
 * Main pass so a child that consumed the drag — the inline notification
 * preview's dismiss swipe — reports zero unconsumed travel and cannot trigger
 * the popup. Vertical travel aborts the gesture so list scrolling is never
 * intercepted, and taps/long-presses are unaffected (they never reach the
 * distance threshold).
 */
private suspend fun PointerInputScope.detectPopupSwipe(
    swipeRight: Boolean,
    onPopup: () -> Unit,
) {
    val distancePx = with(density) { APP_POPUP_SWIPE_DISTANCE.toPx() }
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var accumX = 0f
        var accumY = 0f
        var fired = false
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            // Unconsumed deltas only: a child (notification swipe, reorder
            // drag) that claimed the movement must not open the popup.
            accumX += change.positionChange().x
            accumY += change.positionChangeIgnoreConsumed().y
            val wantedSign = if (swipeRight) 1f else -1f
            val horizontal = accumX * wantedSign
            if (
                !fired &&
                horizontal >= distancePx &&
                horizontal > abs(accumY) * APP_POPUP_HORIZONTAL_DOMINANCE
            ) {
                fired = true
                change.consume()
                onPopup()
                break
            }
            // Clearly vertical travel belongs to the LazyColumn.
            if (
                abs(accumY) >= distancePx &&
                abs(accumY) > abs(accumX) * APP_POPUP_HORIZONTAL_DOMINANCE
            ) {
                break
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Flat row model for the favorites + alphabetized all-apps list
// ---------------------------------------------------------------------------

internal sealed interface HomeRow {
    val stableKey: String
    val contentType: String

    data class FavoriteRow(val app: AppEntry) : HomeRow {
        override val stableKey get() = "fav:" + app.key.toCanonicalId()
        override val contentType get() = "app"
    }

    data class SectionAppRow(val app: AppEntry) : HomeRow {
        override val stableKey get() = "all:" + app.key.toCanonicalId()
        override val contentType get() = "app"
    }

    /** Multi-column row holding one chunked group of contiguous section apps. */
    data class SectionAppChunkRow(val apps: List<AppEntry>) : HomeRow {
        override val stableKey get() = "all-chunk:" + apps.joinToString(",") {
            it.key.toCanonicalId()
        }
        override val contentType get() = "app-chunk"
    }

    data class FolderRow(val folder: PopupFolder) : HomeRow {
        override val stableKey get() = "folder:" + folder.id
        override val contentType get() = "folder"
    }

    data class SectionHeaderRow(val letter: Char) : HomeRow {
        override val stableKey get() = "header:$letter"
        override val contentType get() = "header"
    }

    /** Trailing "Private" section header shown while private space is unlocked. */
    data object PrivateSectionHeaderRow : HomeRow {
        override val stableKey get() = "header:private"
        override val contentType get() = "header"
    }

    /** Trailing private-space lock/unlock toggle row. */
    data object PrivateSpaceRow : HomeRow {
        override val stableKey get() = "profile:private"
        override val contentType get() = "profile-toggle"
    }

    /** Trailing work-profile pause/resume toggle row. */
    data object WorkProfileRow : HomeRow {
        override val stableKey get() = "profile:work"
        override val contentType get() = "profile-toggle"
    }
}

/**
 * Rail bucket -> LazyColumn anchor index. The favorites bucket anchors just
 * after the optional leading media/widget/pinned-shortcut row
 * ([leadingRowCount] is 1 when that row renders, else 0); each letter anchors
 * to its section header's row index shifted by the same offset. In
 * multi-column mode [rows] must already be chunked. First occurrence wins so
 * a duplicated header cannot shadow an earlier anchor.
 */
internal fun computeRailAnchors(rows: List<HomeRow>, leadingRowCount: Int): Map<Char, Int> {
    val anchors = mutableMapOf(MERCURY_FAVORITES_BUCKET to leadingRowCount)
    rows.forEachIndexed { index, row ->
        if (row is HomeRow.SectionHeaderRow) {
            anchors.putIfAbsent(row.letter, index + leadingRowCount)
        }
    }
    return anchors
}

/**
 * Groups contiguous section-app rows into chunks of [columnCount] for the
 * multi-column home list. Favorites, folders, headers and profile rows are
 * never grouped. Because chunking happens before anchor computation, a letter
 * anchor remains the plain LazyColumn index of its standalone section-header
 * item; integrators must pass these chunked rows, not the unchunked model, to
 * [computeRailAnchors]. Values <= 1 return the input unchanged.
 */
internal fun chunkHomeRowsForColumns(rows: List<HomeRow>, columnCount: Int): List<HomeRow> {
    if (columnCount <= 1) return rows
    val out = mutableListOf<HomeRow>()
    var pendingApps = mutableListOf<AppEntry>()

    fun flushPendingApps() {
        if (pendingApps.isEmpty()) return
        pendingApps.chunked(columnCount).forEach { chunk ->
            out.add(HomeRow.SectionAppChunkRow(chunk))
        }
        pendingApps = mutableListOf()
    }

    rows.forEach { row ->
        if (row is HomeRow.SectionAppRow) {
            pendingApps.add(row.app)
        } else {
            flushPendingApps()
            out.add(row)
        }
    }
    flushPendingApps()
    return out
}

/**
 * Inline notification previews are keyed per profile as `packageName#PROFILE`
 * (e.g. `com.whatsapp#PERSONAL`). Derives that key from a canonical app id of
 * the form `packageName/activityName#PROFILE`; ids without a profile suffix
 * fall back to the bare package name.
 */
internal fun notificationKeyFor(canonicalId: String): String {
    val profile = canonicalId.substringAfter('#', missingDelimiterValue = "")
    val pkg = canonicalId.substringBefore('/').substringBefore('#')
    return if (profile.isEmpty()) pkg else "$pkg#$profile"
}

/** Measured position of a visible favorite row, in LazyColumn viewport pixels. */
internal data class ReorderItemOffset(
    val index: Int,
    val offset: Int,
    val size: Int,
)

/**
 * Drop-target computation for favorite reorder. Rows carrying inline
 * notification previews are taller than the fixed `rowHeight + spacing`
 * pitch, so when measured viewport offsets are available the target is the
 * slot whose center is nearest the dragged row's center; otherwise the fixed
 * pitch fallback reproduces the original rounding behavior.
 */
internal fun computeReorderTargetIndex(
    fromIndex: Int,
    dragOffsetYPx: Float,
    visibleItems: List<ReorderItemOffset>,
    reorderCount: Int,
    fallbackPitchPx: Float,
): Int {
    val maxIndex = (reorderCount - 1).coerceAtLeast(0)
    val pitch = fallbackPitchPx.coerceAtLeast(1f)
    val fallback = (fromIndex + (dragOffsetYPx / pitch).roundToInt()).coerceIn(0, maxIndex)
    val candidates = visibleItems.filter { it.index in 0..maxIndex }
    val from = candidates.firstOrNull { it.index == fromIndex } ?: return fallback
    if (candidates.size < 2) return fallback
    val draggedCenter = from.offset + from.size / 2f + dragOffsetYPx
    return candidates
        .minByOrNull { candidate ->
            abs((candidate.offset + candidate.size / 2f) - draggedCenter)
        }
        ?.index
        ?.coerceIn(0, maxIndex)
        ?: fallback
}

// ---------------------------------------------------------------------------
// Notification digest
// ---------------------------------------------------------------------------

/** Coarse urgency bucket used by the notification digest sheet. */
internal enum class NotificationUrgencyBucket {
    URGENT,
    STANDARD,
    LOW,
}

internal fun notificationUrgencyBucket(priority: NotificationPriority): NotificationUrgencyBucket =
    when (priority) {
        NotificationPriority.URGENT, NotificationPriority.HIGH -> NotificationUrgencyBucket.URGENT
        NotificationPriority.DEFAULT -> NotificationUrgencyBucket.STANDARD
        NotificationPriority.LOW -> NotificationUrgencyBucket.LOW
    }

/** Flattens inline notification groups, redaction-safe and newest first. */
internal fun flattenNotificationDigest(
    notifications: Map<String, List<NotificationItem>>,
): List<NotificationItem> =
    notifications.values
        .flatten()
        .filterNot { it.isSensitiveRedacted }
        .sortedByDescending { it.timestampEpochMs }

/** Buckets in display order; empty buckets are omitted. */
internal fun groupNotificationsByUrgency(
    notifications: List<NotificationItem>,
): List<Pair<NotificationUrgencyBucket, List<NotificationItem>>> =
    NotificationUrgencyBucket.entries.mapNotNull { bucket ->
        val items = notifications.filter { notificationUrgencyBucket(it.priority) == bucket }
        if (items.isEmpty()) null else bucket to items
    }

private fun notificationUrgencyLabel(bucket: NotificationUrgencyBucket): String =
    when (bucket) {
        NotificationUrgencyBucket.URGENT -> "Urgent"
        NotificationUrgencyBucket.STANDARD -> "Standard"
        NotificationUrgencyBucket.LOW -> "Low priority"
    }

/**
 * Modal notification digest opened from the header bell. Items preserve the
 * inline-notification interaction contract: tap opens, Dismiss dismisses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationDigestSheet(
    notifications: List<NotificationItem>,
    onOpenNotification: (NotificationItem) -> Unit,
    onDismissNotification: (NotificationItem) -> Unit,
    onDismiss: () -> Unit,
    onOpenNotificationAccess: (() -> Unit)? = null,
    /** Resolved theme override for the sheet surface and text colors. */
    theme: UiTheme? = null,
) {
    val sheetSurface = theme?.let { Color(it.surface) } ?: BottomSheetDefaults.ContainerColor
    val sheetOnSurface = theme?.let { Color(it.textPrimary) } ?: MaterialTheme.colorScheme.onSurface
    val sheetOnSurfaceVariant = theme?.let { Color(it.textSecondary) }
        ?: MaterialTheme.colorScheme.onSurfaceVariant
    val sheetAccent = theme?.let { Color(it.accent) } ?: MaterialTheme.colorScheme.primary
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = sheetSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
        ) {
            Text(
                text = "Notifications",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = sheetOnSurface,
            )
            Spacer(modifier = Modifier.height(12.dp))
            if (notifications.isEmpty()) {
                Text(
                    text = "No notifications",
                    style = MaterialTheme.typography.bodyMedium,
                    color = sheetOnSurfaceVariant,
                )
            } else {
                groupNotificationsByUrgency(notifications).forEach { (bucket, items) ->
                    Text(
                        text = notificationUrgencyLabel(bucket),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = sheetAccent,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                    )
                    items.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onOpenNotification(item) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title.ifBlank { item.packageName },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = sheetOnSurface,
                                    maxLines = 1,
                                )
                                if (item.text.isNotBlank()) {
                                    Text(
                                        text = item.text,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = sheetOnSurfaceVariant,
                                        maxLines = 2,
                                    )
                                }
                            }
                            TextButton(onClick = { onDismissNotification(item) }) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }
            if (onOpenNotificationAccess != null) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onOpenNotificationAccess) {
                    Text("Notification access")
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Reusable app popup sheet
// ---------------------------------------------------------------------------

/**
 * UI-module app popup sheet mirroring the host popup's structure. Shortcut
 * rows are generic so the host can pass its own document type without the ui
 * module depending on platform search types. The action list keeps Uninstall
 * immediately beside App info; hosts decide what the callback does (including
 * hiding system-app uninstall UI upstream when the platform does not offer it).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <Shortcut> AppPopupSheet(
    app: AppEntry,
    icon: ImageBitmap?,
    notifications: List<NotificationItem>,
    shortcuts: List<Shortcut>,
    shortcutsLoading: Boolean,
    defaultLauncher: Boolean,
    onOpenNotification: (NotificationItem) -> Unit,
    onOpenShortcut: (Shortcut) -> Unit,
    onAppInfo: () -> Unit,
    onDismiss: () -> Unit,
    shortcutLabel: (Shortcut) -> String = { it.toString() },
    onUninstall: () -> Unit = {},
    /** Resolved theme override for the sheet surface and text colors. */
    theme: UiTheme? = null,
    /** Icon size multiplier for the header app icon. */
    iconSizeScale: Float = 1f,
) {
    val sheetSurface = theme?.let { Color(it.surface) } ?: BottomSheetDefaults.ContainerColor
    val sheetOnSurface = theme?.let { Color(it.textPrimary) } ?: MaterialTheme.colorScheme.onSurface
    val sheetOnSurfaceVariant = theme?.let { Color(it.textSecondary) }
        ?: MaterialTheme.colorScheme.onSurfaceVariant
    val popupIconSize = 40.dp * coerceIconSizeScale(iconSizeScale)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = sheetSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Image(
                        bitmap = icon,
                        contentDescription = null,
                        modifier = Modifier
                            .size(popupIconSize)
                            .clip(RoundedCornerShape(popupIconSize / 4)),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Monogram(
                        label = app.effectiveLabel,
                        seed = app.key.toCanonicalId(),
                        modifier = Modifier.size(popupIconSize),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = app.effectiveLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = sheetOnSurface,
                        maxLines = 1,
                    )
                    Text(
                        text = app.key.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = sheetOnSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Notifications",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = sheetOnSurface,
            )
            if (notifications.isEmpty()) {
                Text(
                    text = "No notifications",
                    style = MaterialTheme.typography.bodySmall,
                    color = sheetOnSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                notifications.forEach { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpenNotification(item) }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = sheetOnSurface,
                            maxLines = 1,
                        )
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = sheetOnSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Shortcuts",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = sheetOnSurface,
            )
            when {
                !defaultLauncher -> Text(
                    text = "Set Mercury as the home app to use shortcuts",
                    style = MaterialTheme.typography.bodySmall,
                    color = sheetOnSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                shortcutsLoading -> Text(
                    text = "Loading shortcuts…",
                    style = MaterialTheme.typography.bodySmall,
                    color = sheetOnSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                shortcuts.isEmpty() -> Text(
                    text = "No shortcuts",
                    style = MaterialTheme.typography.bodySmall,
                    color = sheetOnSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                else -> shortcuts.forEach { shortcut ->
                    Text(
                        text = shortcutLabel(shortcut),
                        style = MaterialTheme.typography.bodyMedium,
                        color = sheetOnSurface,
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpenShortcut(shortcut) }
                            .padding(vertical = 10.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onAppInfo) {
                    Text("App info")
                }
                TextButton(onClick = onUninstall) {
                    Text("Uninstall")
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Media controls and pinned shortcuts
// ---------------------------------------------------------------------------

@Composable
private fun MediaControlCard(
    media: MediaControlUiState,
    fallbackLabel: String,
    colors: HomeColors,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.cardBackground),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = media.title?.takeIf { it.isNotBlank() } ?: fallbackLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                )
                media.artist?.takeIf { it.isNotBlank() }?.let { artist ->
                    Text(
                        text = artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textFaint,
                        maxLines = 1,
                    )
                }
            }
            MediaTransportButton(
                glyph = "⏮",
                description = "Previous track",
                colors = colors,
                onClick = onPrevious,
            )
            Spacer(modifier = Modifier.width(6.dp))
            MediaTransportButton(
                glyph = if (media.isPlaying) "⏸" else "▶",
                description = if (media.isPlaying) "Pause" else "Play",
                colors = colors,
                onClick = onPlayPause,
            )
            Spacer(modifier = Modifier.width(6.dp))
            MediaTransportButton(
                glyph = "⏭",
                description = "Next track",
                colors = colors,
                onClick = onNext,
            )
        }
    }
}

@Composable
private fun MediaTransportButton(
    glyph: String,
    description: String,
    colors: HomeColors,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .border(1.dp, colors.outline, CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            style = MaterialTheme.typography.labelLarge,
            color = colors.textPrimary,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinnedShortcutRow(
    shortcuts: List<PinnedShortcutUi>,
    colors: HomeColors,
    onLaunch: (String) -> Unit,
    onUnpin: (String) -> Unit,
    /** Icon size multiplier for the shortcut chip icons. */
    iconSizeScale: Float = 1f,
) {
    val chipIconSize = 20.dp * coerceIconSizeScale(iconSizeScale)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        shortcuts.forEach { shortcut ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.cardBackground)
                    .border(1.dp, colors.outline, RoundedCornerShape(12.dp))
                    .combinedClickable(
                        onClick = { onLaunch(shortcut.id) },
                        onLongClick = { onUnpin(shortcut.id) },
                    )
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = shortcut.label.ifBlank { shortcut.packageName }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (shortcut.icon != null) {
                    Image(
                        bitmap = shortcut.icon,
                        contentDescription = null,
                        modifier = Modifier
                            .size(chipIconSize)
                            .clip(RoundedCornerShape(chipIconSize / 4)),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Monogram(
                        label = shortcut.label.ifBlank { shortcut.packageName },
                        seed = shortcut.id,
                        modifier = Modifier.size(chipIconSize),
                    )
                }
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = shortcut.label.ifBlank { shortcut.packageName },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Header: Niagara-style outlined clock, date/weather, slots and affordances
// ---------------------------------------------------------------------------

@Composable
private fun AtAGlanceHeader(
    clockLabel: String,
    subtitle: String,
    accessoryLabels: List<String>,
    colors: HomeColors,
    onSearchClick: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onBellClick: (() -> Unit)?,
    onClockDoubleTap: (() -> Unit)?,
    onClockTap: () -> Unit = {},
    onDateTap: () -> Unit = {},
    /** Clock face variant; [ClockStyle.OUTLINE] is the original rendering. */
    clockStyle: ClockStyle = ClockStyle.OUTLINE,
    /** Injected typeface for the clock faces; null = system default. */
    clockTypeface: Typeface? = null,
) {
    val strokeWidth = with(LocalDensity.current) { 1.6.dp.toPx() }
    val clockFontFamily = remember(clockTypeface) {
        clockTypeface?.let { FontFamily(it) } ?: FontFamily.Default
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = clockLabelForStyle(clockLabel, clockStyle),
                modifier = Modifier.pointerInput(Unit) {
                    // Single taps fire the clock callback; a double tap still
                    // wins the lock gesture (detectTapGestures prefers the
                    // double-tap when it arrives inside the timeout).
                    detectTapGestures(
                        onTap = { onClockTap() },
                        // Null when no lock gesture is wired so single taps
                        // are not delayed by the double-tap timeout.
                        onDoubleTap = onClockDoubleTap?.let { lock ->
                            { _: Offset -> lock() }
                        },
                    )
                },
                style = when (clockStyle) {
                    // Thin geometric outline digits — Mercury's original face.
                    ClockStyle.OUTLINE -> MaterialTheme.typography.displayLarge.copy(
                        fontSize = 72.sp,
                        fontWeight = FontWeight.Light,
                        drawStyle = Stroke(width = strokeWidth, join = StrokeJoin.Round),
                    )
                    // Heavy condensed digits — Niagara's signature face. Solid
                    // fill at very large size with tight letter spacing; the
                    // injected typeface (bebas-neue / manrope bold) carries
                    // the condensed cut when the integrator supplies one.
                    ClockStyle.BOLD_CONDENSED -> MaterialTheme.typography.displayLarge.copy(
                        fontFamily = clockFontFamily,
                        fontSize = 88.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-1.5).sp,
                    )
                    // Regular-weight modern digits, solid fill.
                    ClockStyle.CLASSIC -> MaterialTheme.typography.displayLarge.copy(
                        fontFamily = clockFontFamily,
                        fontSize = 64.sp,
                        fontWeight = FontWeight.Normal,
                    )
                    // Small uppercase time text, minimal presence.
                    ClockStyle.MINIMAL -> MaterialTheme.typography.titleMedium.copy(
                        fontFamily = clockFontFamily,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 2.sp,
                    )
                },
                color = colors.textPrimary,
            )
            val subtitleStyle = when (clockStyle) {
                // Light tracked caps to match the small-caps clock presence.
                ClockStyle.MINIMAL -> MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.5.sp,
                )
                // Heavier date line so it holds up next to the heavy digits.
                ClockStyle.BOLD_CONDENSED -> MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = clockFontFamily,
                    fontWeight = FontWeight.SemiBold,
                )
                else -> MaterialTheme.typography.bodyMedium
            }
            Text(
                text = glanceLabelForStyle(subtitle, clockStyle),
                modifier = Modifier.pointerInput(Unit) {
                    detectTapGestures(onTap = { onDateTap() })
                },
                style = subtitleStyle,
                color = colors.textSecondary,
            )
            accessoryLabels.forEach { label ->
                Text(
                    text = glanceLabelForStyle(label, clockStyle),
                    style = if (clockStyle == ClockStyle.MINIMAL) {
                        MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.sp)
                    } else {
                        MaterialTheme.typography.labelMedium
                    },
                    color = colors.textSecondary,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            SearchPill(colors = colors, onClick = onSearchClick)
            if (onOpenSettings != null || onBellClick != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onBellClick != null) {
                        GlyphButton(
                            kind = HeaderGlyph.BELL,
                            description = "Notifications",
                            colors = colors,
                            onClick = onBellClick,
                        )
                    }
                    if (onOpenSettings != null) {
                        GlyphButton(
                            kind = HeaderGlyph.GEAR,
                            description = "Launcher settings",
                            colors = colors,
                            onClick = onOpenSettings,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchPill(colors: HomeColors, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.cardBackground)
            .border(1.dp, colors.outline, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics { contentDescription = "Search" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchGlyph(color = colors.textPrimary, glyphSize = 12.dp)
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = "Search", style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
    }
}

private enum class HeaderGlyph { GEAR, BELL }

@Composable
private fun GlyphButton(
    kind: HeaderGlyph,
    description: String,
    colors: HomeColors,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(colors.cardBackground)
            .border(1.dp, colors.outline, CircleShape)
            .clickable(onClick = onClick)
            .semantics { this.contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(15.dp)) {
            val c = colors.textPrimary
            val r = size.minDimension / 2f
            val cx = size.width / 2f
            val cy = size.height / 2f
            val stroke = Stroke(width = r * 0.22f)
            when (kind) {
                HeaderGlyph.GEAR -> {
                    for (i in 0 until 6) {
                        val a = i * PI / 3.0
                        drawLine(
                            color = c,
                            start = Offset(cx + cos(a).toFloat() * r * 0.62f, cy + sin(a).toFloat() * r * 0.62f),
                            end = Offset(cx + cos(a).toFloat() * r * 0.98f, cy + sin(a).toFloat() * r * 0.98f),
                            strokeWidth = stroke.width,
                        )
                    }
                    drawCircle(color = c, radius = r * 0.52f, style = stroke)
                }
                HeaderGlyph.BELL -> {
                    val p = Path().apply {
                        moveTo(cx - r * 0.7f, cy + r * 0.35f)
                        lineTo(cx + r * 0.7f, cy + r * 0.35f)
                        lineTo(cx + r * 0.5f, cy - r * 0.1f)
                        quadraticTo(cx + r * 0.5f, cy - r * 0.75f, cx, cy - r * 0.75f)
                        quadraticTo(cx - r * 0.5f, cy - r * 0.75f, cx - r * 0.5f, cy - r * 0.1f)
                        close()
                    }
                    drawPath(p, color = c)
                    drawCircle(color = c, radius = r * 0.18f, center = Offset(cx, cy + r * 0.62f))
                }
            }
        }
    }
}

@Composable
private fun SearchGlyph(color: Color, glyphSize: Dp) {
    Canvas(modifier = Modifier.size(glyphSize)) {
        val r = size.minDimension / 2f
        val strokeWidth = r * 0.28f
        drawCircle(
            color = color,
            radius = r * 0.62f,
            center = Offset(r * 0.78f, r * 0.78f),
            style = Stroke(width = strokeWidth),
        )
        drawLine(
            color = color,
            start = Offset(r * 1.24f, r * 1.24f),
            end = Offset(r * 1.86f, r * 1.86f),
            strokeWidth = strokeWidth,
        )
    }
}

// ---------------------------------------------------------------------------
// Sections / rows
// ---------------------------------------------------------------------------

@Composable
private fun SectionHeader(letter: Char, colors: HomeColors) {
    Text(
        text = letter.toString(),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = colors.accent,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, start = 4.dp)
            .semantics { contentDescription = "Section $letter" },
    )
}

/** Same look as [SectionHeader] but for a word label (e.g. "Private"). */
@Composable
private fun LabeledSectionHeader(title: String, colors: HomeColors) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = colors.accent,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, start = 4.dp)
            .semantics { contentDescription = "Section $title" },
    )
}

/** Trailing lock/unlock or pause/resume row for secondary profiles. */
@Composable
private fun ProfileToggleRow(
    labels: ProfileRowLabels,
    colors: HomeColors,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.cardBackground)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = labels.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
            )
            Text(
                text = labels.status,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Text(
            text = labels.action,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.accent,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppListRow(
    app: AppEntry,
    icon: ImageBitmap?,
    badgeCount: Int,
    notifications: List<NotificationItem>,
    colors: HomeColors,
    showLaunchMetadata: Boolean,
    onClick: () -> Unit,
    isFavorite: Boolean? = null,
    onAppAction: (AppAction) -> Unit = {},
    onRename: (String?) -> Unit = {},
    folders: List<PopupFolder> = emptyList(),
    onAddToFolder: (String) -> Unit = {},
    /** "New folder" name prompt confirm; null keeps the default name. */
    onCreateFolder: (String?) -> Unit = {},
    /** Favorite slot index; >= 0 enables long-press-drag reorder for this row. */
    reorderIndex: Int = -1,
    /** Number of favorites; bounds the drop target for reorder. */
    reorderCount: Int = 0,
    /** Emitted on drop after a reorder drag: (fromIndex, toIndex). */
    onReorder: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    /** Inline notification preview interactions. */
    onOpenNotification: (NotificationItem) -> Unit = {},
    onDismissNotification: (NotificationItem) -> Unit = {},
    onReplyNotification: (NotificationItem, String) -> Unit = { _, _ -> },
    /**
     * Horizontal swipe that opens the app pop-up sheet; null disables it.
     * [popupSwipeRight] picks the direction (true = swipe right, used when the
     * rail sits on the right edge).
     */
    onPopup: (() -> Unit)? = null,
    popupSwipeRight: Boolean = true,
    /** Unarchive request for archived apps; tap routes here instead of launch. */
    onUnarchive: (() -> Unit)? = null,
    /** Marker text for archived apps. */
    archivedLabel: String = "Archived",
    /**
     * Home list state for reorder: enables measured (variable-height) drop
     * targets and edge auto-scroll while dragging. Null keeps the fixed-pitch
     * fallback and disables edge scrolling.
     */
    reorderListState: LazyListState? = null,
    /** LazyColumn index of the first favorite row (widget pager offset). */
    reorderLazyBaseIndex: Int = 0,
    /** Suppress inline notification preview text rows; badges still show. */
    minimalBadgesOnly: Boolean = false,
    /** Icon size multiplier (ThemePreference.iconSizePercent / 100f). */
    iconSizeScale: Float = 1f,
) {
    // Sensitive-redacted payloads never reach the UI; filter again here so a
    // caller that forgets cannot leak them. Minimal-badge mode suppresses the
    // preview row entirely while the numeric badge count is unaffected.
    val notif = if (minimalBadgesOnly) {
        null
    } else {
        notifications.firstOrNull { !it.isSensitiveRedacted }
    }
    val haptics = LocalHapticFeedback.current
    val rowScope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }
    var renameDialogVisible by remember { mutableStateOf(false) }
    var folderDialogVisible by remember { mutableStateOf(false) }
    // Long-press handling for every menu-capable row lives in one detector
    // inside combinedClickable: it must sit innermost to win the Main-pass
    // race, consume the down/up so no other handler fires, open the menu on
    // release (a menu opened mid-hold is dismissed by the release itself),
    // and — for favorite-strip rows only — turn a drag past
    // FAVORITE_REORDER_ACTIVATION into a reorder instead of the menu.
    var reorderDragging by remember { mutableStateOf(false) }
    var reorderDragOffsetY by remember { mutableFloatStateOf(0f) }
    var rowHeightPx by remember { mutableFloatStateOf(0f) }
    Box(modifier = Modifier.zIndex(if (reorderDragging) 1f else 0f)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { rowHeightPx = it.height.toFloat() }
                .graphicsLayer {
                    translationY = if (reorderDragging) reorderDragOffsetY else 0f
                }
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (reorderDragging) colors.cardBackground else Color.Transparent,
                )
                .then(
                    if (reorderDragging) {
                        Modifier.border(1.dp, colors.accent, RoundedCornerShape(10.dp))
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (onPopup != null) {
                        Modifier.pointerInput(popupSwipeRight) {
                            detectPopupSwipe(popupSwipeRight) { onPopup() }
                        }
                    } else {
                        Modifier
                    },
                )
                .combinedClickable(
                    onClick = {
                        // Archived apps cannot launch; a tap requests
                        // unarchive through the host instead.
                        if (app.isArchived && onUnarchive != null) {
                            onUnarchive()
                        } else {
                            onClick()
                        }
                    },
                    onLongClick = null,
                )
                .then(
                    if (isFavorite != null) {
                        Modifier.pointerInput(reorderIndex, reorderCount) {
                            val activationPx = FAVORITE_REORDER_ACTIVATION.toPx()
                            val spacingPx = HOME_LIST_ITEM_SPACING.toPx()
                            val edgeZonePx = REORDER_EDGE_SCROLL_ZONE.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                // Manual long-press wait: same semantics as
                                // awaitLongPressOrCancellation (bail on up /
                                // consume / touch-slop movement, succeed on
                                // timeout) but lets us
                                // consume the down so combinedClickable — which
                                // sits outside this detector — cannot also
                                // handle the gesture.
                                var holdDistance = Offset.Zero
                                var cancelled = false
                                withTimeoutOrNull(
                                    viewConfiguration.longPressTimeoutMillis,
                                ) {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes
                                            .firstOrNull { it.id == down.id }
                                        when {
                                            change == null -> {
                                                cancelled = true
                                                return@withTimeoutOrNull
                                            }
                                            !change.pressed -> {
                                                cancelled = true
                                                return@withTimeoutOrNull
                                            }
                                            change.isConsumed -> {
                                                cancelled = true
                                                return@withTimeoutOrNull
                                            }
                                            else -> {
                                                val d = change.positionChange()
                                                if (d != Offset.Zero) {
                                                    holdDistance += d
                                                    if (holdDistance.getDistance() >
                                                        viewConfiguration.touchSlop
                                                    ) {
                                                        cancelled = true
                                                        return@withTimeoutOrNull
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                if (cancelled) return@awaitEachGesture
                                down.consume()
                                // Niagara parity: picking up a row with a
                                // long-press gives haptic feedback.
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                var accumulated = 0f
                                var dragging = false
                                var edgeScrollJob: Job? = null
                                var settleLaunched = false
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes
                                            .firstOrNull { it.id == down.id }
                                            ?: continue
                                        if (!change.pressed) {
                                            // Consume the up so combinedClickable
                                            // cannot turn a long-press release
                                            // into a click.
                                            change.consume()
                                            break
                                        }
                                        val delta = change.positionChange()
                                        if (delta == Offset.Zero) continue
                                        accumulated += delta.y
                                        // Claim vertical movement so the list
                                        // cannot scroll while a favorite is held.
                                        change.consume()
                                        // Only favorite-strip rows reorder;
                                        // other rows just hold for the menu.
                                        if (reorderIndex >= 0 && !dragging &&
                                            abs(accumulated) >= activationPx
                                        ) {
                                            dragging = true
                                            reorderDragging = true
                                            menuExpanded = false
                                            // Edge auto-scroll: while the
                                            // dragged row sits within
                                            // REORDER_EDGE_SCROLL_ZONE of the
                                            // viewport edge, scroll the list
                                            // proportionally to the penetration
                                            // depth so long favorite lists can
                                            // be reordered across the screen.
                                            val ls = reorderListState
                                            if (ls != null) {
                                                val lazyIndex =
                                                    reorderLazyBaseIndex + reorderIndex
                                                edgeScrollJob = rowScope.launch {
                                                    while (true) {
                                                        val info = ls.layoutInfo
                                                        val itemInfo = info.visibleItemsInfo
                                                            .firstOrNull { it.index == lazyIndex }
                                                        if (itemInfo != null) {
                                                            val draggedTop =
                                                                itemInfo.offset + reorderDragOffsetY
                                                            val draggedBottom =
                                                                draggedTop + itemInfo.size
                                                            val maxStep = edgeZonePx * 0.5f
                                                            val bottomPen = draggedBottom -
                                                                (info.viewportEndOffset - edgeZonePx)
                                                            val topPen =
                                                                (info.viewportStartOffset + edgeZonePx) -
                                                                    draggedTop
                                                            val amount = when {
                                                                bottomPen > 0f ->
                                                                    (bottomPen / edgeZonePx * maxStep)
                                                                        .coerceIn(0f, maxStep)
                                                                topPen > 0f ->
                                                                    -(topPen / edgeZonePx * maxStep)
                                                                        .coerceIn(0f, maxStep)
                                                                else -> 0f
                                                            }
                                                            if (amount != 0f) {
                                                                val consumedScroll =
                                                                    ls.dispatchRawDelta(amount)
                                                                // The content moves
                                                                // under the finger, so the
                                                                // drag offset must absorb
                                                                // whatever was scrolled.
                                                                accumulated += consumedScroll
                                                                reorderDragOffsetY = accumulated
                                                            }
                                                        }
                                                        delay(16)
                                                    }
                                                }
                                            }
                                        }
                                        if (dragging) reorderDragOffsetY = accumulated
                                    }
                                    if (dragging) {
                                        haptics.performHapticFeedback(
                                            HapticFeedbackType.LongPress,
                                        )
                                        // Rows with inline notification previews
                                        // are taller than the fixed pitch, so the
                                        // drop target prefers measured viewport
                                        // offsets over rowHeight + spacing.
                                        val fallbackPitch = (rowHeightPx + spacingPx)
                                            .coerceAtLeast(1f)
                                        val visibleOffsets = reorderListState
                                            ?.layoutInfo
                                            ?.visibleItemsInfo
                                            ?.mapNotNull { info ->
                                                val favIndex =
                                                    info.index - reorderLazyBaseIndex
                                                if (favIndex in 0 until reorderCount) {
                                                    ReorderItemOffset(
                                                        index = favIndex,
                                                        offset = info.offset,
                                                        size = info.size,
                                                    )
                                                } else {
                                                    null
                                                }
                                            }
                                            .orEmpty()
                                        val target = computeReorderTargetIndex(
                                            fromIndex = reorderIndex,
                                            dragOffsetYPx = reorderDragOffsetY,
                                            visibleItems = visibleOffsets,
                                            reorderCount = reorderCount,
                                            fallbackPitchPx = fallbackPitch,
                                        )
                                        if (target != reorderIndex) {
                                            onReorder(reorderIndex, target)
                                        }
                                        // Settle into the target slot with a
                                        // short animation instead of snapping
                                        // the translation back to zero. Runs on
                                        // the row scope: the gesture coroutine
                                        // finishes here, but the row keeps the
                                        // raised translation until the settle
                                        // lands and clears it.
                                        val settleTarget =
                                            (target - reorderIndex) * fallbackPitch
                                        if (abs(settleTarget - reorderDragOffsetY) > 0.5f) {
                                            val startOffset = reorderDragOffsetY
                                            settleLaunched = true
                                            rowScope.launch {
                                                val anim = Animatable(startOffset)
                                                anim.animateTo(
                                                    targetValue = settleTarget,
                                                    animationSpec = tween(durationMillis = 150),
                                                ) {
                                                    reorderDragOffsetY = value
                                                }
                                                reorderDragging = false
                                                reorderDragOffsetY = 0f
                                            }
                                        }
                                    } else {
                                        // Long-press released without a drag:
                                        // this detector consumed the down, so
                                        // combinedClickable's long-click never
                                        // fires — open the menu here instead.
                                        menuExpanded = true
                                    }
                                } finally {
                                    edgeScrollJob?.cancel()
                                    if (!settleLaunched) {
                                        reorderDragging = false
                                        reorderDragOffsetY = 0f
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 4.dp, horizontal = 4.dp)
                // Descendants merge only when no interactive notification
                // preview is present: merging would bury the preview's
                // Reply/Dismiss buttons so TalkBack can never focus them.
                .semantics(mergeDescendants = notif == null) {
                    contentDescription = buildString {
                        append(app.effectiveLabel)
                        if (badgeCount > 0) append(", $badgeCount unread")
                        notif?.let { append(", ${it.title}: ${it.text}") }
                    }
                    // Mirror the long-press menu as custom accessibility
                    // actions so TalkBack users can reach them without the
                    // long-press gesture.
                    if (isFavorite != null) {
                        val favorite = isFavorite == true
                        customActions = buildList {
                            add(
                                CustomAccessibilityAction(
                                    if (favorite) "Remove from favorites" else "Add to favorites",
                                ) {
                                    onAppAction(
                                        if (favorite) AppAction.UNFAVORITE else AppAction.FAVORITE,
                                    )
                                    true
                                },
                            )
                            add(
                                CustomAccessibilityAction("Rename") {
                                    renameDialogVisible = true
                                    true
                                },
                            )
                            add(
                                CustomAccessibilityAction("Hide app") {
                                    onAppAction(AppAction.HIDE)
                                    true
                                },
                            )
                            add(
                                CustomAccessibilityAction("App info") {
                                    onAppAction(AppAction.APP_INFO)
                                    true
                                },
                            )
                            add(
                                CustomAccessibilityAction("Pop-up") {
                                    onAppAction(AppAction.POPUP)
                                    true
                                },
                            )
                        }
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
        AppIconBox(
            canonicalId = app.key.toCanonicalId(),
            label = app.effectiveLabel,
            icon = icon,
            badgeCount = badgeCount,
            profileType = app.key.profileType,
            colors = colors,
            size = 40.dp * coerceIconSizeScale(iconSizeScale),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.effectiveLabel,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Normal,
                color = colors.textPrimary,
                maxLines = 1,
            )
            if (app.isArchived) {
                Text(
                    text = archivedLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textFaint,
                )
            }
            when {
                notif != null -> InlineNotificationPreview(
                    item = notif,
                    colors = colors,
                    onOpen = { onOpenNotification(notif) },
                    onDismiss = { onDismissNotification(notif) },
                    onReply = { text -> onReplyNotification(notif, text) },
                )
                showLaunchMetadata -> {
                    val meta = buildList {
                        if (app.launchCount > 0) add("${app.launchCount} launches")
                        if (app.isArchived) add("archived")
                        if (app.isHidden) add("hidden")
                    }.joinToString(" • ")
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textFaint,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        }
        if (isFavorite != null) {
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                if (isFavorite) {
                    DropdownMenuItem(
                        text = { Text("Remove from favorites") },
                        onClick = {
                            menuExpanded = false
                            onAppAction(AppAction.UNFAVORITE)
                        },
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text("Add to favorites") },
                        onClick = {
                            menuExpanded = false
                            onAppAction(AppAction.FAVORITE)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Add to folder") },
                    onClick = {
                        menuExpanded = false
                        folderDialogVisible = true
                    },
                )
                DropdownMenuItem(
                    text = { Text("Rename") },
                    onClick = {
                        menuExpanded = false
                        renameDialogVisible = true
                    },
                )
                DropdownMenuItem(
                    text = { Text("Change icon") },
                    onClick = {
                        menuExpanded = false
                        onAppAction(AppAction.CHANGE_ICON)
                    },
                )
                DropdownMenuItem(
                    text = { Text("Hide app") },
                    onClick = {
                        menuExpanded = false
                        onAppAction(AppAction.HIDE)
                    },
                )
                DropdownMenuItem(
                    text = { Text("App info") },
                    onClick = {
                        menuExpanded = false
                        onAppAction(AppAction.APP_INFO)
                    },
                )
                DropdownMenuItem(
                    text = { Text("Pop-up") },
                    onClick = {
                        menuExpanded = false
                        onAppAction(AppAction.POPUP)
                    },
                )
                DropdownMenuItem(
                    text = { Text("Uninstall") },
                    onClick = {
                        menuExpanded = false
                        onAppAction(AppAction.UNINSTALL)
                    },
                )
            }
        }
    }
    if (renameDialogVisible) {
        RenameFieldDialog(
            title = "Rename app",
            initialValue = app.effectiveLabel,
            colors = colors,
            onDismiss = { renameDialogVisible = false },
            onConfirm = { label ->
                renameDialogVisible = false
                onRename(label)
                onAppAction(AppAction.RENAME)
            },
        )
    }
    if (folderDialogVisible) {
        AddToFolderDialog(
            folders = folders,
            colors = colors,
            onDismiss = { folderDialogVisible = false },
            onSelect = { folderId ->
                folderDialogVisible = false
                onAddToFolder(folderId)
            },
            onCreateFolder = { name ->
                folderDialogVisible = false
                onCreateFolder(name)
            },
        )
    }
}

/**
 * Inline notification preview inside an app row: tap opens the notification,
 * horizontal swipe or the Dismiss button dismisses it, and reply-capable
 * notifications expand an inline reply field. Callers must already filter
 * [NotificationItem.isSensitiveRedacted] items out.
 */
@Composable
private fun InlineNotificationPreview(
    item: NotificationItem,
    colors: HomeColors,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onReply: (String) -> Unit,
) {
    var offsetX by remember { mutableFloatStateOf(0f) }
    var replyOpen by remember { mutableStateOf(false) }
    var replyText by remember { mutableStateOf("") }
    val dismissThreshold = with(LocalDensity.current) { 96.dp.toPx() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.cardBackground.copy(alpha = 0.6f))
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (abs(offsetX) > dismissThreshold) onDismiss() else offsetX = 0f
                    },
                    onDragCancel = { offsetX = 0f },
                ) { change, dragAmount ->
                    change.consume()
                    offsetX = (offsetX + dragAmount)
                        .coerceIn(-dismissThreshold * 1.5f, dismissThreshold * 1.5f)
                }
            }
            .graphicsLayer { translationX = offsetX }
            .clickable(onClick = onOpen)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                )
                if (item.text.isNotBlank()) {
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                    )
                }
            }
            if (item.hasReplyAction && !replyOpen) {
                TextButton(onClick = { replyOpen = true }) {
                    Text(
                        text = "Reply",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accent,
                    )
                }
            }
            TextButton(onClick = onDismiss) {
                Text(
                    text = "Dismiss",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textFaint,
                )
            }
        }
        if (replyOpen) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = replyText,
                    onValueChange = { replyText = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("Reply…", style = MaterialTheme.typography.bodySmall) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (replyText.isNotBlank()) {
                                onReply(replyText)
                                replyText = ""
                                replyOpen = false
                            }
                        },
                    ),
                )
                TextButton(
                    onClick = {
                        if (replyText.isNotBlank()) {
                            onReply(replyText)
                            replyText = ""
                            replyOpen = false
                        }
                    },
                ) {
                    Text(
                        text = "Send",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accent,
                    )
                }
            }
        }
    }
}

@Composable
private fun AddToFolderDialog(
    folders: List<PopupFolder>,
    colors: HomeColors,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onCreateFolder: (String?) -> Unit = {},
) {
    var newFolderPrompt by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.cardBackground,
        title = { Text(text = "Add to folder", color = colors.textPrimary) },
        text = {
            Column {
                folders.forEach { folder ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(folder.id) }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                            .semantics(mergeDescendants = true) {
                                contentDescription = "${folder.name}, ${folder.appKeys.size} apps"
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = folder.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${folder.appKeys.size} apps",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { newFolderPrompt = true }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "+ New folder",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = colors.accent,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
    if (newFolderPrompt) {
        RenameFieldDialog(
            title = "New folder",
            initialValue = "",
            colors = colors,
            onDismiss = { newFolderPrompt = false },
            onConfirm = { name ->
                newFolderPrompt = false
                onCreateFolder(name)
            },
        )
    }
}

@Composable
private fun RenameFieldDialog(
    title: String,
    initialValue: String,
    colors: HomeColors,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    var value by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.cardBackground,
        title = { Text(text = title, color = colors.textPrimary) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                placeholder = { Text("Default name") },
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value.trim().takeIf { it.isNotEmpty() }) },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun AppIconBox(
    canonicalId: String,
    label: String,
    icon: ImageBitmap?,
    badgeCount: Int,
    profileType: ProfileType,
    colors: HomeColors,
    size: Dp,
) {
    Box(modifier = Modifier.size(size)) {
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(size / 4)),
            )
        } else {
            Monogram(label = label, seed = canonicalId, modifier = Modifier.fillMaxSize())
        }
        ProfileBadge(profileType = profileType, modifier = Modifier.align(Alignment.BottomEnd))
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(16.dp)
                    .background(colors.badge, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (badgeCount > 9) "9+" else badgeCount.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = colors.onBadge,
                )
            }
        }
    }
}

/**
 * Compose-shape mirror of the platform icon geometry for monogram fallbacks.
 * Squircle uses the same superellipse exponent (4.5) as IconShapeGeometry.
 */
private fun monogramClipShape(iconShape: IconShape?): androidx.compose.ui.graphics.Shape = when (iconShape) {
    null, IconShape.ROUNDED_SQUARE -> RoundedCornerShape(10.dp)
    IconShape.CIRCLE -> CircleShape
    IconShape.TEARDROP -> RoundedCornerShape(topStart = 0.dp, topEnd = 10.dp, bottomEnd = 10.dp, bottomStart = 10.dp)
    IconShape.SQUIRCLE -> GenericShape { size, _ ->
        val n = 4.5f
        val exp = 2f / n
        val cx = size.width / 2f
        val cy = size.height / 2f
        val steps = 90
        for (i in 0..steps) {
            val theta = (i * 2.0 * Math.PI / steps)
            val cosT = Math.cos(theta)
            val sinT = Math.sin(theta)
            val x = cx + cx * Math.signum(cosT).toFloat() * Math.pow(Math.abs(cosT), exp.toDouble()).toFloat()
            val y = cy + cy * Math.signum(sinT).toFloat() * Math.pow(Math.abs(sinT), exp.toDouble()).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    IconShape.HEXAGON -> GenericShape { size, _ ->
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.width / 2f
        for (i in 0..6) {
            val theta = Math.toRadians((60.0 * i) - 30.0)
            val x = cx + (r * Math.cos(theta)).toFloat()
            val y = cy + (r * Math.sin(theta)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

@Composable
private fun Monogram(label: String, seed: String, modifier: Modifier = Modifier) {
    val hue = (seed.hashCode() and 0x7FFFFFFF) % 360
    val clipShape = monogramClipShape(LocalIconShape.current)
    Box(
        modifier = modifier.background(
            brush = SolidColor(Color.hsv(hue.toFloat(), 0.45f, 0.45f)),
            shape = clipShape,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.firstOrNull()?.uppercase() ?: "#",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFF3F5F8),
        )
    }
}

@Composable
private fun ProfileBadge(profileType: ProfileType, modifier: Modifier = Modifier) {
    val (tag, bg) = when (profileType) {
        ProfileType.PERSONAL -> return
        ProfileType.WORK -> "W" to Color(0xFF5B7EC4)
        ProfileType.PRIVATE -> "P" to Color(0xFF7A5BC4)
        ProfileType.CLONE -> "C" to Color(0xFF4E9E8E)
    }
    Box(
        modifier = modifier
            .size(14.dp)
            .background(bg, CircleShape)
            .border(1.dp, Color(0xFF0E1013), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = tag,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = Color.White,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PopupFolderRow(
    folder: PopupFolder,
    expanded: Boolean,
    appsById: Map<String, AppEntry>,
    appIcons: Map<String, ImageBitmap>,
    colors: HomeColors,
    onToggle: () -> Unit,
    onLaunchCanonicalId: (String) -> Unit,
    onFolderAction: (FolderAction) -> Unit = {},
    onRenameFolder: (String?) -> Unit = {},
    onFolderMemberAction: (String, FolderMemberAction) -> Unit = { _, _ -> },
    folderWidgetViews: Map<Int, View> = emptyMap(),
    onRemoveWidget: (Int) -> Unit = {},
    /** Icon size multiplier for the preview tile and member grid icons. */
    iconSizeScale: Float = 1f,
) {
    val folderInfo = buildList {
        add("${folder.appKeys.size} apps")
        if (folder.hideMembersFromAllApps) add("members hidden")
        if (folder.widgetIds.isNotEmpty()) {
            add("${folder.widgetIds.size} widget" + if (folder.widgetIds.size > 1) "s" else "")
        }
    }.joinToString(" • ")

    var menuExpanded by remember { mutableStateOf(false) }
    var renameDialogVisible by remember { mutableStateOf(false) }
    var memberMenuFor by remember { mutableStateOf<String?>(null) }
    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.cardBackground, RoundedCornerShape(12.dp))
                .combinedClickable(
                    onClick = onToggle,
                    onLongClick = { menuExpanded = true },
                )
                .padding(12.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = buildString {
                        append(folder.name)
                        append(if (expanded) ", expanded" else ", collapsed")
                        append(", $folderInfo")
                    }
                },
        ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FolderPreviewIcon(
                folder = folder,
                appsById = appsById,
                appIcons = appIcons,
                colors = colors,
                iconSizeScale = iconSizeScale,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = folderInfo,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
            }
            Text(
                text = if (expanded) "▾" else "▸",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textSecondary,
            )
        }
        if (expanded) {
            Spacer(modifier = Modifier.height(8.dp))
            folder.appKeys.chunked(FOLDER_GRID_COLUMNS).forEach { rowKeys ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rowKeys.forEach { canonicalId ->
                        val member = appsById[canonicalId]
                        val memberIndex = folder.appKeys.indexOf(canonicalId)
                        Box(modifier = Modifier.weight(1f)) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .combinedClickable(
                                        onClick = { onLaunchCanonicalId(canonicalId) },
                                        onLongClick = { memberMenuFor = canonicalId },
                                    )
                                    .padding(vertical = 6.dp, horizontal = 2.dp)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = buildString {
                                            append(member?.effectiveLabel ?: canonicalId.substringBefore('/'))
                                            if (member?.isHidden == true) append(", hidden")
                                        }
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                AppIconBox(
                                    canonicalId = canonicalId,
                                    label = member?.effectiveLabel ?: canonicalId.substringBefore('/'),
                                    icon = appIcons[canonicalId],
                                    badgeCount = 0,
                                    profileType = member?.key?.profileType ?: ProfileType.PERSONAL,
                                    colors = colors,
                                    size = 40.dp * coerceIconSizeScale(iconSizeScale),
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = member?.effectiveLabel ?: canonicalId.substringBefore('/'),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontStyle = if (member == null) FontStyle.Italic else FontStyle.Normal,
                                    color = if (member?.isHidden == true) colors.textFaint else colors.textPrimary,
                                    maxLines = 1,
                                )
                            }
                            DropdownMenu(
                                expanded = memberMenuFor == canonicalId,
                                onDismissRequest = { memberMenuFor = null },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Remove from folder") },
                                    onClick = {
                                        memberMenuFor = null
                                        onFolderMemberAction(
                                            canonicalId, FolderMemberAction.REMOVE,
                                        )
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Move earlier") },
                                    enabled = memberIndex > 0,
                                    onClick = {
                                        memberMenuFor = null
                                        onFolderMemberAction(
                                            canonicalId, FolderMemberAction.MOVE_EARLIER,
                                        )
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Move later") },
                                    enabled = memberIndex >= 0 &&
                                        memberIndex < folder.appKeys.size - 1,
                                    onClick = {
                                        memberMenuFor = null
                                        onFolderMemberAction(
                                            canonicalId, FolderMemberAction.MOVE_LATER,
                                        )
                                    },
                                )
                            }
                        }
                    }
                    repeat(FOLDER_GRID_COLUMNS - rowKeys.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
            // Widgets bound to this folder render inside the expanded view;
            // they never appear on the home surface itself.
            folder.widgetIds.forEach { widgetId ->
                // Keyed per widget id: unkeyed iteration recycles the wrong
                // host view into a sibling slot when one widget is removed.
                key(widgetId) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val hostView = folderWidgetViews[widgetId]
                    if (hostView == null) {
                        MissingWidgetCard(colors) { onRemoveWidget(widgetId) }
                    } else {
                        WidgetSlotCard(
                            view = hostView,
                            colors = colors,
                            minHeightDp = 140,
                            appWidgetId = widgetId,
                            onRemove = { onRemoveWidget(widgetId) },
                        )
                    }
                }
            }
        }
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            DropdownMenuItem(
                text = { Text("Rename folder") },
                onClick = {
                    menuExpanded = false
                    renameDialogVisible = true
                },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        if (folder.hideMembersFromAllApps) {
                            "Show members in All Apps"
                        } else {
                            "Hide members from All Apps"
                        },
                    )
                },
                onClick = {
                    menuExpanded = false
                    onFolderAction(FolderAction.TOGGLE_HIDE_MEMBERS)
                },
            )
            DropdownMenuItem(
                text = { Text("Add widget") },
                onClick = {
                    menuExpanded = false
                    onFolderAction(FolderAction.ADD_WIDGET)
                },
            )
            DropdownMenuItem(
                text = { Text("Remove folder (apps stay in All Apps)") },
                onClick = {
                    menuExpanded = false
                    onFolderAction(FolderAction.REMOVE)
                },
            )
        }
    }
    if (renameDialogVisible) {
        RenameFieldDialog(
            title = "Rename folder",
            initialValue = folder.name,
            colors = colors,
            onDismiss = { renameDialogVisible = false },
            onConfirm = { name ->
                renameDialogVisible = false
                onRenameFolder(name)
                onFolderAction(FolderAction.RENAME)
            },
        )
    }
}

@Composable
private fun FolderPreviewIcon(
    folder: PopupFolder,
    appsById: Map<String, AppEntry>,
    appIcons: Map<String, ImageBitmap>,
    colors: HomeColors,
    iconSizeScale: Float = 1f,
) {
    Box(
        modifier = Modifier
            .size(40.dp * coerceIconSizeScale(iconSizeScale))
            .background(colors.scrim, RoundedCornerShape(10.dp))
            .border(1.dp, colors.outline, RoundedCornerShape(10.dp))
            .padding(4.dp),
    ) {
        val members = folder.appKeys.take(4)
        if (members.isEmpty()) {
            Monogram(label = folder.name, seed = folder.id, modifier = Modifier.fillMaxSize())
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                members.chunked(2).forEach { rowMembers ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        rowMembers.forEach { canonicalId ->
                            val member = appsById[canonicalId]
                            val memberIcon = appIcons[canonicalId]
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp)),
                            ) {
                                if (memberIcon != null) {
                                    Image(
                                        bitmap = memberIcon,
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Monogram(
                                        label = member?.effectiveLabel
                                            ?: canonicalId.substringBefore('/'),
                                        seed = canonicalId,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                        if (rowMembers.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
                if (members.size <= 2) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Home widget surface
// ---------------------------------------------------------------------------

/** Height presets offered by the widget resize menu (clamped to 120-320dp). */
private val WIDGET_SIZE_PRESETS = listOf(
    WidgetSizePreset(heightDp = 120, label = "Small"),
    WidgetSizePreset(heightDp = 200, label = "Medium"),
    WidgetSizePreset(heightDp = 300, label = "Large"),
)

private data class WidgetSizePreset(val heightDp: Int, val label: String)

@Composable
private fun WidgetSlotCard(
    view: View,
    colors: HomeColors,
    /** Desired card height from the slot; clamped to 120-320dp. */
    minHeightDp: Int = 160,
    /** Bound appWidgetId, forwarded to the provider via updateAppWidgetSize. */
    appWidgetId: Int? = null,
    /** "Remove widget" action; null hides the menu when nothing can remove it. */
    onRemove: (() -> Unit)? = null,
    /** Resize menu: emits the chosen preset height in dp. */
    onResize: ((Int) -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val hasMenu = onRemove != null || onResize != null
    val density = LocalDensity.current
    Box {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(minHeightDp.dp.coerceIn(120.dp, 320.dp))
                .onSizeChanged { size ->
                    // AppWidget sizes are specified in dp, not pixels.
                    if (appWidgetId != null && view is AppWidgetHostView) {
                        val widthDp = (size.width / density.density).roundToInt()
                        val heightDp = (size.height / density.density).roundToInt()
                        runCatching {
                            @Suppress("DEPRECATION")
                            view.updateAppWidgetSize(Bundle(), widthDp, heightDp, widthDp, heightDp)
                        }
                    }
                }
                .clip(RoundedCornerShape(12.dp))
                .background(colors.cardBackground)
                .border(1.dp, colors.outline, RoundedCornerShape(12.dp))
                .then(
                    if (hasMenu) {
                        Modifier.pointerInput(Unit) {
                            // Long-press on the Initial pass so it still fires when the
                            // embedded widget view consumes the touch events.
                            val slop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial,
                                )
                                val released = withTimeoutOrNull(
                                    viewConfiguration.longPressTimeoutMillis,
                                ) {
                                    var done = false
                                    while (!done) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes
                                            .firstOrNull { it.id == down.id }
                                            ?: continue
                                        done = !change.pressed ||
                                            (change.position - down.position).getDistance() > slop
                                    }
                                }
                                // Null = pointer held still until the long-press timeout.
                                if (released == null) menuExpanded = true
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .semantics { contentDescription = "Home widget" },
        ) {
            // Keyed on the view instance: factory runs exactly once per node,
            // so when the host rebinds and hands in a different host view the
            // old composition must be discarded rather than keep displaying
            // the stale widget.
            key(view) {
                AndroidView(
                    factory = {
                        // Host views can be re-attached on recomposition; detach any stale parent.
                        (view.parent as? ViewGroup)?.removeView(view)
                        view
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (hasMenu) {
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                onRemove?.let { remove ->
                    DropdownMenuItem(
                        text = { Text("Remove widget") },
                        onClick = {
                            menuExpanded = false
                            remove()
                        },
                    )
                }
                onResize?.let { resize ->
                    WIDGET_SIZE_PRESETS.forEach { preset ->
                        val current = preset.heightDp == minHeightDp
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Size: ${preset.label}" +
                                        if (current) " (current)" else "",
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                resize(preset.heightDp)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Shown when Android no longer knows a stored widget (restore, uninstall, lost binding). */
@Composable
private fun MissingWidgetCard(colors: HomeColors, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.cardBackground)
            .border(1.dp, colors.outline, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "This widget is no longer available. Remove it, then add it again from Settings.",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
        )
        TextButton(onClick = onRemove) { Text("Remove", color = colors.accent) }
    }
}

/**
 * All placed widgets as a single home row: a [HorizontalPager] over the bound
 * slots with page dots on top, replacing the former vertical stack.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WidgetPagerRow(
    slots: List<WidgetSlot>,
    widgetViews: Map<Int, View>,
    colors: HomeColors,
    onRemoveWidget: (Int) -> Unit,
    onResizeWidget: (appWidgetId: Int, minHeightDp: Int) -> Unit,
    onPickWidget: () -> Unit = {},
) {
    val pagerState = rememberPagerState(pageCount = { slots.size })
    // Per-page heights deliberately key off settledPage, not
    // currentPageOffsetFraction: mid-swipe two pages share the viewport, so
    // interpolating a single container height has no correct value and causes
    // the LazyColumn below to oscillate. When the gesture settles the target
    // snaps to that page's clamped height and animateDpAsState performs one
    // smooth post-settle resize.
    val settledPage = pagerState.settledPage.coerceIn(0, slots.lastIndex.coerceAtLeast(0))
    val settledHeightDp = slots.getOrNull(settledPage)?.minHeightDp?.coerceIn(120, 320) ?: 120
    val pagerHeight by animateDpAsState(
        targetValue = (settledHeightDp + 8).dp,
        label = "widgetPagerHeight",
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            repeat(slots.size) { page ->
                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .size(6.dp)
                        .background(
                            if (pagerState.currentPage == page) {
                                colors.accent
                            } else {
                                colors.textFaint.copy(alpha = 0.35f)
                            },
                            CircleShape,
                        ),
                )
            }
            // Add-widget affordance: without it the only entry point was the
            // folder menu, so home widgets were undiscoverable.
            Box(
                modifier = Modifier
                    .padding(start = 6.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(colors.cardBackground)
                    .border(1.dp, colors.outline, CircleShape)
                    .clickable(onClick = onPickWidget)
                    .semantics { contentDescription = "Add widget" },
                contentAlignment = Alignment.Center,
            ) {
                Text("+", color = colors.textFaint, fontSize = 12.sp)
            }
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .height(pagerHeight),
            // Keyed by appWidgetId: without this a removed widget leaves its
            // composed page (and host view) recycled into the next slot.
            key = { slots[it].appWidgetId },
        ) { page ->
            val slot = slots[page]
            val hostView = widgetViews[slot.appWidgetId]
            if (hostView == null) {
                MissingWidgetCard(colors) { onRemoveWidget(slot.appWidgetId) }
                return@HorizontalPager
            }
            Box(modifier = Modifier.fillMaxSize()) {
                WidgetSlotCard(
                    view = hostView,
                    colors = colors,
                    minHeightDp = slot.minHeightDp,
                    appWidgetId = slot.appWidgetId,
                    onRemove = { onRemoveWidget(slot.appWidgetId) },
                    onResize = { height -> onResizeWidget(slot.appWidgetId, height) },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Search
// ---------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeSearchPill(
    query: String,
    onQueryChange: (String) -> Unit,
    providers: List<MercurySearchProvider>,
    colors: HomeColors,
    focusRequester: FocusRequester,
    onOpenProvider: (MercurySearchProvider) -> Unit,
    onSubmit: () -> Unit = {},
    /** Long-press on the search glyph — host launches the assistant. */
    onAssistant: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.cardBackground)
            .border(1.dp, colors.outline, CircleShape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics { contentDescription = "Search" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .combinedClickable(onClick = {}, onLongClick = onAssistant)
                .semantics { contentDescription = "Assistant" },
        ) {
            SearchGlyph(color = colors.textSecondary, glyphSize = 16.dp)
        }
        Spacer(modifier = Modifier.width(10.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search apps, math, units, or !bangs",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textFaint,
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
            },
        )
        providers.firstOrNull()?.let { provider ->
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.scrim)
                    .border(1.dp, colors.outline, CircleShape)
                    .clickable { onOpenProvider(provider) }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .semantics { contentDescription = "Search with ${provider.label}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = provider.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accent,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun UtilityResultCard(
    result: UtilityResult,
    colors: HomeColors,
    onClick: () -> Unit = {},
) {
    val label = when (result) {
        is UtilityResult.Calculation -> "${result.expression} = ${result.value}"
        // Offline currency rates are hardcoded approximations — say so.
        is UtilityResult.Conversion ->
            if (result.isApproximateCurrency) "${result.formatted} (approx.)" else result.formatted
        is UtilityResult.BangRedirect -> "${result.bang.name}: ${result.resolvedUrl}"
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.cardBackground),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (result is UtilityResult.BangRedirect) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = colors.accent,
        )
    }
}

@Composable
private fun ExtraSearchResultRow(
    result: MercurySearchResult,
    colors: HomeColors,
    onClick: () -> Unit,
    /** Icon size multiplier for the result icon. */
    iconSizeScale: Float = 1f,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 4.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "${result.title}, ${result.kind.name.lowercase()}"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(40.dp * coerceIconSizeScale(iconSizeScale))) {
            if (result.icon != null) {
                Image(
                    bitmap = result.icon,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(10.dp)),
                )
            } else {
                Monogram(label = result.title, seed = result.id, modifier = Modifier.fillMaxSize())
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = result.title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                maxLines = 1,
            )
            val sub = buildList {
                if (result.subtitle.isNotBlank()) add(result.subtitle)
                add(result.kind.name.lowercase().replaceFirstChar { it.uppercase() })
            }.joinToString(" • ")
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
            )
        }
        if (result.deepLink != null) {
            Text(text = "↗", style = MaterialTheme.typography.titleSmall, color = colors.accent)
        }
    }
}

/**
 * Shown under search results while contacts/calendar permissions are missing:
 * explains why those sources are empty and opens app settings on tap.
 */
@Composable
private fun SearchPermissionHintRow(colors: HomeColors, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.cardBackground)
            .border(1.dp, colors.outline, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Contacts & calendar search is off",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
            )
            Text(
                text = "Grant permission to include them in results",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Text(
            text = "Settings",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.accent,
        )
    }
}

@Composable
private fun SearchProviderRow(
    providers: List<MercurySearchProvider>,
    colors: HomeColors,
    onOpenProvider: (MercurySearchProvider) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        providers.forEach { provider ->
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.cardBackground)
                    .border(1.dp, colors.outline, CircleShape)
                    .clickable { onOpenProvider(provider) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics { contentDescription = "Search with ${provider.label}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = (provider.trigger?.let { "$it " } ?: "") + provider.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textPrimary,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Wave alphabet rail
// ---------------------------------------------------------------------------

@Composable
fun WaveAlphabetScrollbar(
    buckets: List<Char>,
    handedness: Handedness,
    onSelectBucket: (Char, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Buckets with content; missing ones are dimmed like Niagara. */
    activeBuckets: Set<Char> = buckets.toSet(),
    accentColor: Color = Color(0xFF9AC5FF),
    textColor: Color = Color(0xFFAAB2BE),
    /** Called with the bucket under the pointer while scrubbing, null on release. */
    onActiveBucketChange: (Char?) -> Unit = {},
    /** Passive highlight for the section under the list's first visible row. */
    highlightedBucket: Char? = null,
    /**
     * Scrub-drag bucket selection; defaults to [onSelectBucket] when null.
     * Hosts pass an instant-scroll variant here so the list tracks the finger
     * instead of trailing it with animations, while plain taps stay animated.
     */
    onScrubBucket: ((Char, Boolean) -> Unit)? = null,
) {
    // Gesture handlers below live inside long-running pointerInput coroutines
    // keyed only on `buckets`; without rememberUpdatedState they would close
    // over the first composition's callbacks (and their captured anchor maps)
    // forever, scrolling to stale offsets after favorites/folders change.
    val currentOnSelectBucket by rememberUpdatedState(onSelectBucket)
    val currentOnScrubBucket by rememberUpdatedState(onScrubBucket)
    val currentOnActiveBucketChange by rememberUpdatedState(onActiveBucketChange)
    val currentActiveBuckets by rememberUpdatedState(activeBuckets)
    var pointerY by remember { mutableStateOf<Float?>(null) }
    var trackHeightPx by remember { mutableFloatStateOf(1f) }
    val waveConfig = remember { WaveConfig() }
    val railScope = rememberCoroutineScope()
    // After release the wave keeps the last pointer position but its energy
    // spring-settles to zero instead of snapping off.
    var settlePointerY by remember { mutableStateOf<Float?>(null) }
    var settleEnergy by remember { mutableFloatStateOf(0f) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var lastDragY by remember { mutableFloatStateOf(0f) }

    fun bucketAt(y: Float): Char? =
        buckets.getOrNull(
            WavePhysicsEngine.indexForY(y, trackHeightPx, buckets.size),
        )

    fun settleWave() {
        settleJob?.cancel()
        settlePointerY = lastDragY
        settleJob = railScope.launch {
            var state = SpringState(value = 1f, velocity = 0f)
            var frames = 0
            // Overdamped spring (damping 60 > critical ~41) decays without
            // overshoot so the wave never pops back after settling.
            while (
                frames < 240 &&
                (abs(state.value) > 0.02f || abs(state.velocity) > 1f)
            ) {
                state = WavePhysicsEngine.springSettle(
                    state = state,
                    target = 0f,
                    damping = 60f,
                    dtSec = 1f / 60f,
                )
                settleEnergy = state.value.coerceIn(0f, 1f)
                delay(16)
                frames++
            }
            settleEnergy = 0f
            settlePointerY = null
            settleJob = null
        }
    }

    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1).toFloat() }
                .semantics {
                    contentDescription = "Alphabetical wave scrollbar"
                    customActions = buckets.map { bucket ->
                        val name = if (bucket == MERCURY_FAVORITES_BUCKET) "favorites" else bucket.toString()
                        CustomAccessibilityAction("Jump to $name") {
                            currentOnSelectBucket(bucket, bucket in currentActiveBuckets)
                            true
                        }
                    }
                }
                .pointerInput(buckets) {
                    var lastBucket: Char? = null
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            settleJob?.cancel()
                            settleJob = null
                            settlePointerY = null
                            settleEnergy = 0f
                            pointerY = offset.y
                            lastDragY = offset.y
                            lastBucket = null
                            bucketAt(offset.y)?.let { bucket ->
                                lastBucket = bucket
                                val select = currentOnScrubBucket ?: currentOnSelectBucket
                                select(bucket, bucket in currentActiveBuckets)
                                currentOnActiveBucketChange(bucket)
                            }
                        },
                        onVerticalDrag = { change, _ ->
                            pointerY = change.position.y
                            lastDragY = change.position.y
                            val bucket = bucketAt(change.position.y)
                            if (bucket != null && bucket != lastBucket) {
                                lastBucket = bucket
                                val select = currentOnScrubBucket ?: currentOnSelectBucket
                                select(bucket, bucket in currentActiveBuckets)
                                currentOnActiveBucketChange(bucket)
                            }
                        },
                        onDragEnd = {
                            pointerY = null
                            lastBucket = null
                            currentOnActiveBucketChange(null)
                            settleWave()
                        },
                        onDragCancel = {
                            pointerY = null
                            lastBucket = null
                            currentOnActiveBucketChange(null)
                            settleWave()
                        },
                    )
                }
                // Plain taps jump straight to the bucket under the finger.
                .pointerInput(buckets) {
                    detectTapGestures { offset ->
                        bucketAt(offset.y)?.let {
                            currentOnSelectBucket(it, it in currentActiveBuckets)
                        }
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            val stepPx = trackHeightPx / buckets.size.coerceAtLeast(1)
            val activeIdx = pointerY?.let {
                WavePhysicsEngine.indexForY(it, trackHeightPx, buckets.size)
            }
            // While a settle is running the last drag position keeps bending
            // the wave; its amplitude decays to zero via the spring above.
            val wavePointerY = pointerY ?: settlePointerY
            val waveAmplitude = if (pointerY != null) 1f else settleEnergy
            buckets.forEachIndexed { idx, bucket ->
                val itemCenterY = (idx + 0.5f) * stepPx
                Text(
                    text = bucket.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        activeIdx == idx -> accentColor
                        bucket == highlightedBucket -> accentColor
                        bucket in activeBuckets -> textColor
                        else -> textColor.copy(alpha = 0.32f)
                    },
                    modifier = Modifier.graphicsLayer {
                        val transform = WavePhysicsEngine.evaluateWave(
                            itemCenterY = itemCenterY,
                            pointerY = wavePointerY,
                            handedness = handedness,
                            config = waveConfig,
                            amplitude = waveAmplitude,
                        )
                        translationX = transform.translationXPx
                        scaleX = transform.scale
                        scaleY = transform.scale
                    },
                )
            }
        }
    }
}
