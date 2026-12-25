package com.aras.client.ui.compose

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.palette.graphics.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Backports the wallpaper-derived seed colour behind the Dynamic appearances
 * to Android 7.0–11 (API 24–30). Android 12+ keeps using the platform's
 * Material You schemes, so this manager is inert there.
 */
internal object LegacyDynamicColors {
    // Only the palette matters, so decode a tiny version of the wallpaper
    // instead of the full-resolution bitmap.
    private const val WALLPAPER_SAMPLE = 16

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val _seed = MutableStateFlow<Color?>(null)
    val seed: StateFlow<Color?> = _seed.asStateFlow()

    private var appContext: Context? = null
    @Volatile
    private var loadedWallpaperId: Int = Int.MIN_VALUE

    private val wallpaperChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refresh()
        }
    }

    /**
     * Starts listening for wallpaper changes and loads the current seed once.
     * Safe to call repeatedly; does nothing on Android 12+.
     */
    @Suppress("DEPRECATION")
    fun start(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        val app = context.applicationContext
        synchronized(this) {
            if (appContext == null) {
                appContext = app
                runCatching {
                    ContextCompat.registerReceiver(
                        app,
                        wallpaperChanged,
                        IntentFilter(Intent.ACTION_WALLPAPER_CHANGED),
                        ContextCompat.RECEIVER_NOT_EXPORTED
                    )
                }
            }
        }
        refresh()
    }

    fun refresh() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        val context = appContext ?: return
        scope.launch {
            refreshMutex.withLock {
                val manager = runCatching {
                    context.getSystemService(Context.WALLPAPER_SERVICE) as? WallpaperManager
                }.getOrNull() ?: return@withLock
                val wallpaperId = runCatching {
                    manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
                }.getOrDefault(Int.MIN_VALUE)
                if (wallpaperId != Int.MIN_VALUE && wallpaperId == loadedWallpaperId && _seed.value != null) {
                    return@withLock
                }
                val color = runCatching { extractSeed(manager) }.getOrNull()
                loadedWallpaperId = wallpaperId
                if (_seed.value != color) _seed.value = color
            }
        }
    }

    // API 27+ is handled by Api27 before this branch, and Android 7/8 did not
    // enforce a storage permission on WallpaperManager.getWallpaper(). Any
    // OEM SecurityException is caught by refresh() and falls back safely.
    @SuppressLint("MissingPermission")
    private fun extractSeed(manager: WallpaperManager): Color? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            return Api27.primaryColor(manager)
        }
        // Before API 27 WallpaperColors does not exist, so sample the
        // wallpaper file instead.
        val file = manager.getWallpaperFile(WallpaperManager.FLAG_SYSTEM) ?: return null
        file.use { descriptor ->
            val options = BitmapFactory.Options().apply {
                inSampleSize = WALLPAPER_SAMPLE
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = BitmapFactory.decodeFileDescriptor(
                descriptor.fileDescriptor, null, options
            ) ?: return null
            return try {
                seedFromBitmap(bitmap)
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun seedFromBitmap(bitmap: Bitmap): Color? {
        val palette = Palette.from(bitmap)
            .clearFilters()
            .maximumColorCount(32)
            .generate()
        val swatch = palette.vibrantSwatch
            ?: palette.lightVibrantSwatch
            ?: palette.darkVibrantSwatch
            ?: palette.mutedSwatch
            ?: palette.lightMutedSwatch
            ?: palette.darkMutedSwatch
            ?: palette.dominantSwatch
            ?: return null
        return Color(swatch.rgb)
    }

    @RequiresApi(Build.VERSION_CODES.O_MR1)
    private object Api27 {
        fun primaryColor(manager: WallpaperManager): Color? {
            val colors = manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return null
            val argb = colors.primaryColor.toArgb()
            if (AndroidColor.alpha(argb) == 0) return null
            return Color(argb)
        }
    }
}
