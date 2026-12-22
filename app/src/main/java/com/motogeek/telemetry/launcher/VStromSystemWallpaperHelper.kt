package com.motogeek.telemetry.launcher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.Log
import com.motogeek.telemetry.BuildConfig
import kotlin.math.cos
import kotlin.math.sin

enum class VStromWallpaperTheme(
    val displayName: String,
    val bgTop: Int,
    val bgBottom: Int,
    val accent: Int,
    val gridColor: Int,
    val style: String
) {
    YELLOW_CARBON(
        displayName = "YELLOW CARBON",
        bgTop = 0xFF14161A.toInt(),
        bgBottom = 0xFF07080A.toInt(),
        accent = 0xFFF5C400.toInt(),
        gridColor = 0xFF2B2E36.toInt(),
        style = "carbon"
    ),
    DAKAR_TOPO(
        displayName = "DAKAR TOPO",
        bgTop = 0xFF1D1712.toInt(),
        bgBottom = 0xFF0C0907.toInt(),
        accent = 0xFFFF8C24.toInt(),
        gridColor = 0xFF473726.toInt(),
        style = "topo"
    ),
    NIGHT_RADAR(
        displayName = "NIGHT RADAR",
        bgTop = 0xFF07131A.toInt(),
        bgBottom = 0xFF03080D.toInt(),
        accent = 0xFF00E5FF.toInt(),
        gridColor = 0xFF143D4D.toInt(),
        style = "radar"
    ),
    ALPINE_BLUEPRINT(
        displayName = "ALPINE BLUEPRINT",
        bgTop = 0xFF0B1C33.toInt(),
        bgBottom = 0xFF050D1A.toInt(),
        accent = 0xFF4FC3F7.toInt(),
        gridColor = 0xFF1B3B66.toInt(),
        style = "blueprint"
    ),
    STEALTH_AMBER(
        displayName = "STEALTH AMBER",
        bgTop = 0xFF14110E.toInt(),
        bgBottom = 0xFF070605.toInt(),
        accent = 0xFFFFB300.toInt(),
        gridColor = 0xFF33281A.toInt(),
        style = "stealth"
    ),
    SUNSET_HORIZON(
        displayName = "SUNSET HORIZON",
        bgTop = 0xFF261224.toInt(),
        bgBottom = 0xFF0B0710.toInt(),
        accent = 0xFFFF5E3A.toInt(),
        gridColor = 0xFF4D233D.toInt(),
        style = "horizon"
    )
}

/**
 * Generates and rotates 6-theme procedural 1440x720 RGB_565 V-Strom 650 wallpapers
 * for dvrLauncher builds with anti-bootloop thermal and cooldown guards.
 */
object VStromSystemWallpaperHelper {

    private const val TAG = "VStromWallpaper"
    private const val PREFS_NAME = "vstrom_os_theme_prefs"
    private const val KEY_APPLIED = "wallpaper_v2_applied"
    private const val KEY_CYCLE_IDX = "wallpaper_cycle_idx"
    private const val KEY_LAST_ROTATED_MS = "wallpaper_last_rotated_ms"
    private const val HERO_DRAWABLE_NAME = "vstrom_startup_hero"

    const val WALLPAPER_WIDTH = 1440
    const val WALLPAPER_HEIGHT = 720
    const val THERMAL_SKIP_TEMP_C = 68
    const val MIN_ROTATION_INTERVAL_MS = 60_000L

    fun nextThemeIndex(currentIdx: Int): Int {
        val count = VStromWallpaperTheme.entries.size
        return ((currentIdx + 1) % count + count) % count
    }

    fun shouldAllowRotation(socTempC: Int?, force: Boolean): Boolean =
        force || socTempC == null || socTempC < THERMAL_SKIP_TEMP_C

    internal fun shouldAllowRotationByTime(
        lastRotatedMs: Long,
        nowMs: Long,
        force: Boolean = false
    ): Boolean =
        force || lastRotatedMs <= 0L || nowMs < lastRotatedMs || (nowMs - lastRotatedMs) >= MIN_ROTATION_INTERVAL_MS

    fun applySystemWallpaperOnce(context: Context, force: Boolean = false): Boolean {
        if (!BuildConfig.IS_DVR_LAUNCHER) return false
        val appContext = context.applicationContext ?: context
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!force && prefs.getBoolean(KEY_APPLIED, false)) return false
        return rotateWallpaperSafely(appContext, socTempC = null, force = force) != null
    }

    fun rotateWallpaperSafely(
        context: Context,
        socTempC: Int? = null,
        force: Boolean = false
    ): String? {
        if (!BuildConfig.IS_DVR_LAUNCHER) return null
        if (!shouldAllowRotation(socTempC, force)) {
            Log.i(TAG, "Skipping wallpaper rotation due to thermal guard (${socTempC}C)")
            return null
        }

        val appContext = context.applicationContext ?: context
        val nowMs = System.currentTimeMillis()
        if (!force && FastResumeStateStore.isCrashLoopBlocked(appContext, nowMs)) {
            Log.w(TAG, "Skipping wallpaper rotation due to crash-loop guard")
            return null
        }

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastRotatedMs = prefs.getLong(KEY_LAST_ROTATED_MS, 0L)
        if (!shouldAllowRotationByTime(lastRotatedMs, nowMs, force)) {
            Log.i(TAG, "Skipping wallpaper rotation within cooldown window")
            return null
        }

        val themes = VStromWallpaperTheme.entries
        val storedIdx = prefs.getInt(KEY_CYCLE_IDX, 0)
        val themeIdx = ((storedIdx % themes.size) + themes.size) % themes.size
        val theme = themes[themeIdx]

        val bitmap = renderThemeWallpaper(appContext, theme) ?: return null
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
                val nextIdx = nextThemeIndex(themeIdx)
                prefs.edit()
                    .putInt(KEY_CYCLE_IDX, nextIdx)
                    .putLong(KEY_LAST_ROTATED_MS, nowMs)
                    .putBoolean(KEY_APPLIED, true)
                    .apply()
                Log.i(TAG, "Rotated V-Strom wallpaper -> ${theme.displayName} (idx=$themeIdx -> $nextIdx)")
                theme.displayName
            },
            onFailure = { error ->
                Log.w(TAG, "Failed to apply V-Strom wallpaper (${theme.displayName})", error)
                null
            }
        )
    }

    private fun renderThemeWallpaper(context: Context, theme: VStromWallpaperTheme): Bitmap? {
        val bitmap = runCatching {
            Bitmap.createBitmap(WALLPAPER_WIDTH, WALLPAPER_HEIGHT, Bitmap.Config.RGB_565)
        }.getOrNull() ?: return null

        return try {
            val canvas = Canvas(bitmap)
            drawBackdrop(canvas, theme)
            drawThemePattern(canvas, theme)
            drawHeroSilhouette(context, canvas, theme)
            drawThemeBadge(canvas, theme)
            bitmap
        } catch (t: Throwable) {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
            Log.w(TAG, "Failed rendering procedural wallpaper (${theme.displayName})", t)
            null
        }
    }

    private fun drawBackdrop(canvas: Canvas, theme: VStromWallpaperTheme) {
        val w = WALLPAPER_WIDTH.toFloat()
        val h = WALLPAPER_HEIGHT.toFloat()
        val bgPaint = Paint(Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.25f, h,
                theme.bgTop, theme.bgBottom,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.65f, h * 0.48f, w * 0.42f,
                intArrayOf(withAlpha(theme.accent, 0x38), withAlpha(theme.accent, 0x0C), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, glowPaint)
    }

    private fun drawThemePattern(canvas: Canvas, theme: VStromWallpaperTheme) {
        val w = WALLPAPER_WIDTH.toFloat()
        val h = WALLPAPER_HEIGHT.toFloat()
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.gridColor
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(theme.accent, 0x88)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }

        when (theme.style) {
            "carbon" -> {
                gridPaint.strokeWidth = 2.5f
                var x = -h
                while (x < w + h) {
                    canvas.drawLine(x, h, x + h, 0f, gridPaint)
                    canvas.drawLine(x, 0f, x + h * 0.55f, h, withAlphaPaint(gridPaint, 0x66))
                    x += 28f
                }
                val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(theme.accent, 0x55)
                    style = Paint.Style.FILL
                }
                val stripe = Path().apply {
                    moveTo(w * 0.14f, h)
                    lineTo(w * 0.34f, 0f)
                    lineTo(w * 0.38f, 0f)
                    lineTo(w * 0.18f, h)
                    close()
                }
                canvas.drawPath(stripe, stripePaint)
                canvas.drawLine(w * 0.195f, h, w * 0.395f, 0f, accentPaint)
            }

            "topo" -> {
                val cx = w * 0.64f
                val cy = h * 0.54f
                for (i in 1..11) {
                    val rx = 110f * i
                    val ry = 54f * i
                    val rect = RectF(cx - rx, cy - ry, cx + rx, cy + ry)
                    canvas.save()
                    canvas.rotate(-9f + (i % 3) * 2.5f, cx, cy)
                    val p = if (i % 4 == 0) accentPaint else gridPaint
                    canvas.drawOval(rect, p)
                    canvas.restore()
                }
            }

            "radar" -> {
                val cx = w * 0.64f
                val cy = h * 0.50f
                for (r in 1..6) {
                    val radius = r * 92f
                    canvas.drawCircle(cx, cy, radius, if (r == 4) accentPaint else gridPaint)
                }
                canvas.drawLine(cx - 600f, cy, cx + 600f, cy, gridPaint)
                canvas.drawLine(cx, cy - 340f, cx, cy + 340f, gridPaint)
                for (deg in 0 until 360 step 30) {
                    val rad = Math.toRadians(deg.toDouble())
                    val x1 = cx + (510f * cos(rad)).toFloat()
                    val y1 = cy + (510f * sin(rad)).toFloat()
                    val x2 = cx + (552f * cos(rad)).toFloat()
                    val y2 = cy + (552f * sin(rad)).toFloat()
                    canvas.drawLine(x1, y1, x2, y2, accentPaint)
                }
            }

            "blueprint" -> {
                var x = 0f
                var col = 0
                while (x <= w) {
                    val p = if (col % 4 == 0) withAlphaPaint(accentPaint, 0x44) else gridPaint
                    canvas.drawLine(x, 0f, x, h, p)
                    x += 48f
                    col++
                }
                var y = 0f
                var row = 0
                while (y <= h) {
                    val p = if (row % 4 == 0) withAlphaPaint(accentPaint, 0x44) else gridPaint
                    canvas.drawLine(0f, y, w, y, p)
                    y += 48f
                    row++
                }
                canvas.drawCircle(w * 0.64f, h * 0.50f, 220f, accentPaint)
            }

            "stealth" -> {
                val facetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(theme.gridColor, 0xAA)
                    style = Paint.Style.FILL
                }
                val chevron = Path().apply {
                    moveTo(0f, h * 0.78f)
                    lineTo(w * 0.42f, h * 0.30f)
                    lineTo(w * 0.78f, h * 0.58f)
                    lineTo(w, h * 0.38f)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                canvas.drawPath(chevron, facetPaint)
                canvas.drawLine(0f, h * 0.78f, w * 0.42f, h * 0.30f, accentPaint)
                canvas.drawLine(w * 0.42f, h * 0.30f, w * 0.78f, h * 0.58f, accentPaint)
                canvas.drawLine(w * 0.78f, h * 0.58f, w, h * 0.38f, accentPaint)
            }

            else -> { // "horizon"
                val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        w * 0.64f, h * 0.14f, w * 0.64f, h * 0.66f,
                        withAlpha(theme.accent, 0x99), withAlpha(theme.accent, 0x18),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawCircle(w * 0.64f, h * 0.44f, 185f, sunPaint)
                val ridgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(theme.bgBottom, 0xEE)
                    style = Paint.Style.FILL
                }
                val ridge = Path().apply {
                    moveTo(0f, h * 0.76f)
                    lineTo(w * 0.22f, h * 0.62f)
                    lineTo(w * 0.38f, h * 0.71f)
                    lineTo(w * 0.58f, h * 0.56f)
                    lineTo(w * 0.80f, h * 0.68f)
                    lineTo(w, h * 0.58f)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                canvas.drawPath(ridge, ridgePaint)
                canvas.drawLine(0f, h * 0.76f, w * 0.22f, h * 0.62f, accentPaint)
                canvas.drawLine(w * 0.38f, h * 0.71f, w * 0.58f, h * 0.56f, accentPaint)
            }
        }
    }

    private fun drawHeroSilhouette(context: Context, canvas: Canvas, theme: VStromWallpaperTheme) {
        val resId = context.resources.getIdentifier(HERO_DRAWABLE_NAME, "drawable", context.packageName)
        if (resId == 0) return

        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inSampleSize = 2
        }
        val hero = BitmapFactory.decodeResource(context.resources, resId, opts) ?: return
        try {
            if (hero.width <= 0 || hero.height <= 0) return
            val targetH = WALLPAPER_HEIGHT * 0.78f
            val scale = targetH / hero.height.toFloat()
            val targetW = hero.width * scale
            val left = (WALLPAPER_WIDTH * 0.64f) - (targetW * 0.5f)
            val top = (WALLPAPER_HEIGHT - targetH) * 0.5f
            val dst = RectF(left, top, left + targetW, top + targetH)

            val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = 220
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            }
            canvas.drawBitmap(hero, Rect(0, 0, hero.width, hero.height), dst, heroPaint)

            // Subtle accent underline beneath bike silhouette
            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(theme.accent, 0xAA)
                strokeWidth = 3f
            }
            canvas.drawLine(dst.left + 40f, dst.bottom - 12f, dst.right - 40f, dst.bottom - 12f, linePaint)
        } finally {
            if (!hero.isRecycled) {
                hero.recycle()
            }
        }
    }

    private fun drawThemeBadge(canvas: Canvas, theme: VStromWallpaperTheme) {
        val badgeLeft = 56f
        val badgeBottom = WALLPAPER_HEIGHT - 54f
        val badgeTop = badgeBottom - 76f
        val badgeRight = badgeLeft + 430f

        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xAA080A0D.toInt()
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(theme.accent, 0xB8)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val rect = RectF(badgeLeft, badgeTop, badgeRight, badgeBottom)
        canvas.drawRoundRect(rect, 14f, 14f, pillPaint)
        canvas.drawRoundRect(rect, 14f, 14f, borderPaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.accent
            style = Paint.Style.FILL
        }
        canvas.drawCircle(badgeLeft + 26f, badgeTop + 38f, 6f, dotPaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.accent
            textSize = 14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.12f
        }
        canvas.drawText("DL650 V-STROM // MOTODVR", badgeLeft + 46f, badgeTop + 29f, subPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFEAECEF.toInt()
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        canvas.drawText(theme.displayName, badgeLeft + 46f, badgeTop + 56f, titlePaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)

    private fun withAlphaPaint(base: Paint, alpha: Int): Paint =
        Paint(base).apply { color = withAlpha(base.color, alpha) }
}
