package com.motogeek.telemetry.launcher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.util.Log
import com.motogeek.telemetry.BuildConfig
import java.io.File

/**
 * Applies the V-Strom 650 system/lockscreen wallpaper once on dvrLauncher builds.
 */
object VStromSystemWallpaperHelper {

    private const val TAG = "VStromWallpaper"
    private const val PREFS_NAME = "vstrom_os_theme_prefs"
    private const val KEY_APPLIED = "wallpaper_v2_applied"
    private const val CUSTOM_WALLPAPER_RELATIVE_PATH = "MotoDVR/wallpapers/vstrom650_yellow_black.png"
    private const val FALLBACK_DRAWABLE_NAME = "vstrom_startup_hero"

    fun applySystemWallpaperOnce(context: Context, force: Boolean = false): Boolean {
        if (!BuildConfig.IS_DVR_LAUNCHER) return false

        val appContext = context.applicationContext ?: context
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!force && prefs.getBoolean(KEY_APPLIED, false)) return false

        val (bitmap, source) = loadWallpaperBitmap(appContext) ?: return false

        val result = try {
            runCatching {
                WallpaperManager.getInstance(appContext).setBitmap(
                    bitmap,
                    null,
                    true,
                    WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                )
            }
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }

        return result.fold(
            onSuccess = {
                prefs.edit().putBoolean(KEY_APPLIED, true).apply()
                Log.i(TAG, "Applied V-Strom 650 system wallpaper (source=$source)")
                true
            },
            onFailure = { error ->
                Log.w(TAG, "Failed to apply V-Strom 650 system wallpaper", error)
                false
            }
        )
    }

    private fun loadWallpaperBitmap(context: Context): Pair<Bitmap, String>? {
        val customFile = File(Environment.getExternalStorageDirectory(), CUSTOM_WALLPAPER_RELATIVE_PATH)
        if (customFile.isFile && customFile.canRead()) {
            BitmapFactory.decodeFile(customFile.absolutePath)?.let { bmp ->
                return bmp to "sdcard"
            }
        }

        val resId = context.resources.getIdentifier(
            FALLBACK_DRAWABLE_NAME,
            "drawable",
            context.packageName
        )
        if (resId != 0) {
            BitmapFactory.decodeResource(context.resources, resId)?.let { bmp ->
                return bmp to "drawable"
            }
        }

        return null
    }
}
