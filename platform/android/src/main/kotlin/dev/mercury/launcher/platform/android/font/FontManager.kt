package dev.mercury.launcher.platform.android.font

import android.content.Context
import android.graphics.Typeface
import dev.mercury.launcher.platform.android.font.FontCatalog.BundledFont
import dev.mercury.launcher.platform.android.font.FontCatalog.DownloadableFont
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lifecycle of a downloadable font, exposed to settings UI via [FontManager.downloadState].
 */
sealed interface FontDownloadState {
    /** No usable file on disk (never downloaded, or a failed/partial download was cleaned up). */
    data object NotDownloaded : FontDownloadState

    /** Download in flight. [totalBytes] is -1 when the server does not report a length. */
    data class Downloading(val bytesReceived: Long, val totalBytes: Long) : FontDownloadState

    /** File present on disk, size-validated, and resolvable to a [Typeface]. */
    data object Ready : FontDownloadState

    /** Last download attempt failed; [message] is a short user-presentable reason. */
    data class Error(val message: String) : FontDownloadState
}

/**
 * Resolves [dev.mercury.launcher.domain.model.ThemePreference.fontId] values to
 * [android.graphics.Typeface] instances, offline-first.
 *
 * Resolution rules:
 *  - `"system"` (or anything unknown) -> `null`; callers must fall back to the system default.
 *  - `"bundled:<name>"` -> copied once from assets into `filesDir/fonts/bundled/` (version-stamped
 *    file name) and loaded with [Typeface.createFromFile]. Corrupt copies are deleted, re-copied
 *    once, and abandoned if still broken.
 *  - `"dl:<name>"` -> loaded from `filesDir/fonts/dl/` when present and size-valid; otherwise
 *    `null` is returned immediately (never network on the resolution path). Use [download] to
 *    fetch and [downloadState] to observe progress.
 *
 * This class NEVER throws: every failure mode degrades to `null` or a [FontDownloadState.Error].
 * All disk and network IO is marshalled onto [ioDispatcher].
 *
 * ### Sample use from a composable
 * ```kotlin
 * val fontManager = remember { FontManager() }
 * val typeface by produceState<Typeface?>(initialValue = null, fontId) {
 *     value = fontManager.resolve(context, fontId)   // null -> use system default
 * }
 * // then: TextStyle(fontFamily = typeface?.toFontFamily() ?: FontFamily.Default)
 * ```
 *
 * ### Sample use from a settings screen
 * ```kotlin
 * // List every candidate: bundled first (always ready), then downloadable with state badges.
 * val rows = FontCatalog.bundledFonts.map { it.fontId to it.displayName } +
 *     FontCatalog.downloadableFonts.map { it.fontId to it.displayName }
 * // Observe per-font state for a download button / progress bar:
 * val state by fontManager.downloadState("dl:montserrat").collectAsState()
 * // Trigger a fetch (fire-and-forget from a coroutine scope):
 * scope.launch { fontManager.download(context, "dl:montserrat") }
 * ```
 */
class FontManager(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val filesRootOverride: File? = null,
    private val assetOpener: (Context, String) -> InputStream? = { context, path ->
        runCatching { context.assets.open(path) }.getOrNull()
    },
    private val connectionFactory: (String) -> HttpURLConnection = { url ->
        URL(url).openConnection() as HttpURLConnection
    },
) {

    private val typefaceCache = HashMap<String, Typeface>()
    private val cacheLock = Any()
    private val downloadStates = HashMap<String, MutableStateFlow<FontDownloadState>>()
    private val stateLock = Any()

    /**
     * Resolve [fontId] to a [Typeface], or `null` when the system default should be used.
     * Never throws; never blocks on network.
     */
    suspend fun resolve(context: Context, fontId: String): Typeface? {
        if (fontId.isBlank() || fontId == FontCatalog.SYSTEM_FONT_ID) return null
        synchronized(cacheLock) { typefaceCache[fontId] }?.let { return it }
        return try {
            withContext(ioDispatcher) {
                val typeface = resolveLocked(context, fontId)
                if (typeface != null) {
                    synchronized(cacheLock) { typefaceCache[fontId] = typeface }
                }
                typeface
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    /** Must run on [ioDispatcher]. */
    private fun resolveLocked(context: Context, fontId: String): Typeface? {
        FontCatalog.bundledFor(fontId)?.let { return resolveBundled(context, it) }
        FontCatalog.downloadableFor(fontId)?.let { font ->
            val file = downloadedFile(context, font)
            if (!file.isFile || !font.sizeWithinBounds(file.length()) || !isPlausibleTtf(file)) return null
            val typeface = runCatching { Typeface.createFromFile(file) }.getOrNull()
            if (typeface != null && stateFlowFor(fontId).value !is FontDownloadState.Downloading) {
                stateFlowFor(fontId).value = FontDownloadState.Ready
            }
            return typeface
        }
        return null
    }

    /** Must run on [ioDispatcher]. Copy-then-load with a single re-copy retry on corruption. */
    private fun resolveBundled(context: Context, font: BundledFont): Typeface? {
        val target = bundledFile(context, font)
        for (attempt in 1..2) {
            if (!target.isFile || !isPlausibleTtf(target)) {
                target.delete()
                if (!copyAsset(context, font, target)) return null
            }
            val typeface = runCatching { Typeface.createFromFile(target) }.getOrNull()
            if (typeface != null) return typeface
            // Corrupt or unreadable copy: delete so the retry (or next resolve) re-copies.
            target.delete()
        }
        return null
    }

    private fun copyAsset(context: Context, font: BundledFont, target: File): Boolean {
        return runCatching {
            val input = assetOpener(context, font.assetPath) ?: return false
            input.use { stream ->
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, target.name + ".tmp")
                tmp.outputStream().use { stream.copyTo(it) }
                if (!isPlausibleTtf(tmp)) {
                    tmp.delete()
                    return false
                }
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    return false
                }
                true
            }
        }.getOrDefault(false)
    }

    /**
     * Observe the lifecycle of a `dl:<name>` font. Unknown or bundled ids yield a flow that
     * stays [FontDownloadState.NotDownloaded] forever.
     */
    fun downloadState(fontId: String): StateFlow<FontDownloadState> = stateFlowFor(fontId)

    private fun stateFlowFor(fontId: String): MutableStateFlow<FontDownloadState> =
        synchronized(stateLock) {
            downloadStates.getOrPut(fontId) { MutableStateFlow(initialStateFor(fontId)) }
        }

    private fun initialStateFor(fontId: String): FontDownloadState = FontDownloadState.NotDownloaded

    /** True when a `dl:<name>` file is present, size-valid, and plausibly a font. */
    suspend fun isDownloaded(context: Context, fontId: String): Boolean = withContext(ioDispatcher) {
        val font = FontCatalog.downloadableFor(fontId) ?: return@withContext false
        val file = downloadedFile(context, font)
        file.isFile && font.sizeWithinBounds(file.length()) && isPlausibleTtf(file)
    }

    /**
     * Download a `dl:<name>` font using a plain [HttpURLConnection] (no new dependencies).
     *
     * Writes to a `<name>.ttf.part` temp file first and atomically renames it into place only
     * after the byte count validates against the catalog window — a cancelled or failed
     * download never leaves a partial file behind. Safe to cancel: the temp file is removed.
     *
     * @return true when the font is ready to [resolve]; false on any failure (also reflected
     *   in [downloadState]).
     */
    suspend fun download(context: Context, fontId: String): Boolean {
        val font = FontCatalog.downloadableFor(fontId) ?: return false
        val flow = stateFlowFor(fontId)
        if (flow.value is FontDownloadState.Downloading) return false
        flow.value = FontDownloadState.Downloading(0, -1)
        return try {
            withContext(ioDispatcher) { performDownload(context, font, flow) }
        } catch (cancelled: CancellationException) {
            flow.value = FontDownloadState.NotDownloaded
            throw cancelled
        } catch (t: Throwable) {
            flow.value = FontDownloadState.Error(t.message ?: "download failed")
            false
        }
    }

    /** Must run on [ioDispatcher]. */
    private fun performDownload(
        context: Context,
        font: DownloadableFont,
        flow: MutableStateFlow<FontDownloadState>,
    ): Boolean {
        val target = downloadedFile(context, font)
        val tmp = File(target.parentFile, target.name + PART_SUFFIX)
        try {
            target.parentFile?.mkdirs()
            val connection = connectionFactory(font.downloadUrl)
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            val total: Long
            val written: Long
            try {
                connection.connect()
                val code = connection.responseCode
                if (code !in 200..299) {
                    flow.value = FontDownloadState.Error("server returned HTTP $code")
                    return false
                }
                total = connection.contentLength.toLong()
                connection.inputStream.use { input ->
                    written = copyWithProgress(input, tmp, total) { received ->
                        flow.value = FontDownloadState.Downloading(received, total)
                    }
                }
            } finally {
                connection.disconnect()
            }
            if (!font.sizeWithinBounds(written) || !isPlausibleTtf(tmp)) {
                flow.value = FontDownloadState.Error("download failed validation")
                return false
            }
            if (!tmp.renameTo(target)) {
                flow.value = FontDownloadState.Error("could not move font into place")
                return false
            }
            synchronized(cacheLock) { typefaceCache.remove(font.fontId) }
            flow.value = FontDownloadState.Ready
            return true
        } catch (e: IOException) {
            flow.value = FontDownloadState.Error(e.message ?: "network error")
            return false
        } finally {
            if (tmp.isFile) tmp.delete()
        }
    }

    private fun copyWithProgress(
        input: InputStream,
        target: File,
        total: Long,
        onProgress: (Long) -> Unit,
    ): Long {
        target.outputStream().use { out ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var received = 0L
            while (true) {
                if (Thread.currentThread().isInterrupted) throw IOException("interrupted")
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                received += read
                onProgress(received)
            }
            out.flush()
            return received
        }
    }

    /**
     * Remove a downloaded font and evict it from the typeface cache. Bundled fonts are not
     * affected. Never throws.
     */
    suspend fun deleteDownload(context: Context, fontId: String): Boolean = withContext(ioDispatcher) {
        val font = FontCatalog.downloadableFor(fontId) ?: return@withContext false
        synchronized(cacheLock) { typefaceCache.remove(fontId) }
        stateFlowFor(fontId).value = FontDownloadState.NotDownloaded
        downloadedFile(context, font).delete()
    }

    /** Drop every cached [Typeface]; files on disk are untouched. */
    fun clearMemoryCache() {
        synchronized(cacheLock) { typefaceCache.clear() }
    }

    // ---- file layout ----

    private fun filesRoot(context: Context): File = filesRootOverride ?: context.filesDir

    /**
     * Version-stamped target for bundled copies: bumping [SCHEMA_VERSION] after shipping a
     * corrected asset forces a re-copy on next resolve instead of trusting a stale file.
     */
    private fun bundledFile(context: Context, font: BundledFont): File =
        File(filesRoot(context), "fonts/bundled/${font.name}.v$SCHEMA_VERSION.ttf")

    private fun downloadedFile(context: Context, font: DownloadableFont): File =
        File(filesRoot(context), "fonts/dl/${font.name}.ttf")

    companion object {
        /** Bump when the copy/validation pipeline changes incompatibly. */
        const val SCHEMA_VERSION = 1
        private const val PART_SUFFIX = ".part"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000

        /**
         * Cheap structural check so corrupt/truncated files are rejected without relying on
         * [Typeface.createFromFile] throwing (it does not reliably do so on every platform).
         * Valid sfnt headers: 0x00010000 (TrueType), 'OTTO' (CFF), 'true', 'ttcf' (collection).
         */
        internal fun isPlausibleTtf(file: File): Boolean {
            if (!file.isFile || file.length() < 12) return false
            return runCatching {
                file.inputStream().use { input ->
                    val header = ByteArray(4)
                    if (input.read(header) != 4) return false
                    val magic = header[0].toInt() and 0xFF shl 24 or
                        (header[1].toInt() and 0xFF shl 16) or
                        (header[2].toInt() and 0xFF shl 8) or
                        (header[3].toInt() and 0xFF)
                    magic == 0x00010000 ||
                        magic == 0x4F54544F || // 'OTTO'
                        magic == 0x74727565 || // 'true'
                        magic == 0x74746366    // 'ttcf'
                }
            }.getOrDefault(false)
        }
    }
}
