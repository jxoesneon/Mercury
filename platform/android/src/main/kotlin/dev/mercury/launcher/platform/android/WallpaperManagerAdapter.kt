package dev.mercury.launcher.platform.android

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import dev.mercury.launcher.domain.model.WallpaperPalette
import dev.mercury.launcher.domain.port.WallpaperPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * WallpaperManager-backed [WallpaperPort]. Pulls live wallpaper colors,
 * exposes the raw wallpaper drawable, and can subscribe to color changes.
 * All framework calls are fail-closed.
 */
class AndroidWallpaperManagerAdapter(
    private val context: Context,
    initial: WallpaperPalette = DEFAULT_PALETTE,
    private val whichWallpaper: Int = WallpaperManager.FLAG_SYSTEM,
) : WallpaperPort {
    private val _palette = MutableStateFlow(initial)
    override val palette: Flow<WallpaperPalette> = _palette.asStateFlow()

    private val wallpaperManager: WallpaperManager?
        get() = context.getSystemService(WallpaperManager::class.java)

    private var colorsListener: WallpaperManager.OnColorsChangedListener? = null

    /** Re-reads the system wallpaper colors and pushes a new palette. */
    fun refresh(): WallpaperPalette {
        val colors = wallpaperColors() ?: run {
            _palette.value = DEFAULT_PALETTE
            return DEFAULT_PALETTE
        }
        val mapped = mapColors(colors)
        _palette.value = mapped
        return mapped
    }

    fun wallpaperColors(): WallpaperColors? = runCatching {
        wallpaperManager?.getWallpaperColors(whichWallpaper)
    }.getOrNull()

    /** Live wallpaper/home-screen drawable when the platform exposes one. */
    fun wallpaperDrawable(): Drawable? = runCatching {
        wallpaperManager?.peekFastDrawable()
            ?: wallpaperManager?.drawable
    }.getOrNull()

    fun mapColors(colors: WallpaperColors): WallpaperPalette = WallpaperPalette(
        primaryArgb = colors.primaryColor.toArgb(),
        secondaryArgb = colors.secondaryColor?.toArgb() ?: colors.primaryColor.toArgb(),
        tertiaryArgb = colors.tertiaryColor?.toArgb() ?: colors.primaryColor.toArgb(),
        supportsDarkText = colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0,
        supportsDarkTheme = colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_THEME != 0,
    )

    /**
     * Subscribes to wallpaper color changes; every update refreshes [palette].
     * Returns false when the platform rejects the listener.
     */
    fun startColorSync(handler: Handler? = null): Boolean {
        val manager = wallpaperManager ?: return false
        if (colorsListener != null) return true
        val listener = WallpaperManager.OnColorsChangedListener { _, which ->
            if (which and whichWallpaper != 0) refresh()
        }
        return runCatching {
            manager.addOnColorsChangedListener(
                listener,
                handler ?: android.os.Handler(android.os.Looper.getMainLooper()),
            )
            colorsListener = listener
            true
        }.getOrDefault(false)
    }

    fun stopColorSync() {
        val listener = colorsListener ?: return
        runCatching { wallpaperManager?.removeOnColorsChangedListener(listener) }
        colorsListener = null
    }

    companion object {
        val DEFAULT_PALETTE = WallpaperPalette(
            primaryArgb = 0xFF63D8EC.toInt(),
            secondaryArgb = 0xFF2E3236.toInt(),
            tertiaryArgb = 0xFF4F8FF7.toInt(),
            supportsDarkText = false,
            supportsDarkTheme = true,
        )
    }
}
