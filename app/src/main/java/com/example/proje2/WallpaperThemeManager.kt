package com.example.proje2

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.view.ViewGroup
import java.io.File
import java.io.FileOutputStream
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

data class ThemePreset(
    val name: String,
    val bgMode: Int,
    val focusColorHex: String,
    val themeColorIndex: Int,
    val borderThickness: Int,
    val wallpaperMode: Int
)

object WallpaperThemeManager {

    const val WALLPAPER_OFF = 0
    const val WALLPAPER_CUSTOM = 99
    private const val CUSTOM_WALLPAPER_FILENAME = "custom_wallpaper.jpg"

    val themePresets = listOf(
        ThemePreset("Sinema Film Şeridi (Önerilen)", bgMode = 0, focusColorHex = "#00E5FF", themeColorIndex = 0, borderThickness = 1, wallpaperMode = 1),
        ThemePreset("Sinema Altın Projektör", bgMode = 2, focusColorHex = "#FFEB3B", themeColorIndex = 7, borderThickness = 1, wallpaperMode = 2),
        ThemePreset("Stadyum Gecesi (Spor)", bgMode = 4, focusColorHex = "#4CAF50", themeColorIndex = 2, borderThickness = 1, wallpaperMode = 3),
        ThemePreset("Mor Yıldızlı Galaksi", bgMode = 5, focusColorHex = "#9C27B0", themeColorIndex = 3, borderThickness = 1, wallpaperMode = 4),
        ThemePreset("Neon Teknoloji Petek", bgMode = 0, focusColorHex = "#00E5FF", themeColorIndex = 0, borderThickness = 1, wallpaperMode = 5),
        ThemePreset("Okyanus OLED Dalgalar", bgMode = 1, focusColorHex = "#03A9F4", themeColorIndex = 10, borderThickness = 1, wallpaperMode = 6),
        ThemePreset("☀️ Gündüz Ferah (Açık Tema)", bgMode = 8, focusColorHex = "#0288D1", themeColorIndex = 10, borderThickness = 1, wallpaperMode = 7),
        ThemePreset("🌤️ Buz Mavisi (Açık Tema)", bgMode = 9, focusColorHex = "#00ACC1", themeColorIndex = 0, borderThickness = 1, wallpaperMode = 8)
    )

    val builtInWallpaperNames = arrayOf(
        "Kapalı (Düz Arka Plan Rengi)",
        "🎬 Sinema Film Şeridi (Desenli)",
        "🍿 Sinema Projektör & Bokeh (Desenli)",
        "🏟️ Stadyum Gecesi & Işıklar (Desenli)",
        "🌌 Yıldızlı Galaksi (Desenli)",
        "🔷 Neon Teknoloji Petek (Desenli)",
        "🌊 Gece Okyanus Dalgaları (Desenli)",
        "☀️ Gündüz Ferah (Açık Tema)",
        "🌤️ Buz Mavisi (Açık Tema)"
    )

    val dimLevelLabels = arrayOf(
        "Hafif (%40 - Desen Daha Belirgin)",
        "Standart (%60 - Önerilen)",
        "Koyu (%78 - Yüksek Okunabilirlik)"
    )

    // Tek kopya RAM önbelleği (RGB_565 1280x720 -> ~1.8 MB, TV ve telefonda kasma yapmaz)
    @Volatile
    private var cachedCustomBitmap: Bitmap? = null
    @Volatile
    private var cachedCustomTimestamp: Long = -1L

    @Volatile
    private var cachedPatternBitmap: Bitmap? = null
    @Volatile
    private var cachedPatternMode: Int = -1

    fun getRootBgHex(context: Context): String {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        return when (prefs.getInt("app_bg_mode", 0)) {
            0 -> "#000000"
            1 -> "#080B14"
            2 -> "#18191A"
            3 -> "#2C0707"
            4 -> "#052411"
            5 -> "#1A0924"
            6 -> "#2E1905"
            7 -> "#051821"
            8 -> "#DCE6F2"
            9 -> "#CFE3F5"
            else -> "#000000"
        }
    }

    fun getCurrentThemePresetIndex(context: Context): Int {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        return prefs.getInt("app_theme_preset_index", 0).coerceIn(0, themePresets.lastIndex)
    }

    fun getCurrentThemePresetName(context: Context): String {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val idx = prefs.getInt("app_theme_preset_index", -1)
        return if (idx in themePresets.indices) themePresets[idx].name else "Özel Tema"
    }

    fun applyThemePreset(context: Context, presetIndex: Int) {
        if (presetIndex !in themePresets.indices) return
        val preset = themePresets[presetIndex]
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val currentWallpaperMode = prefs.getInt("app_wallpaper_mode", WALLPAPER_OFF)
        val nextWallpaperMode = if (currentWallpaperMode == WALLPAPER_CUSTOM && hasCustomWallpaper(context)) {
            WALLPAPER_CUSTOM
        } else {
            preset.wallpaperMode
        }

        prefs.edit()
            .putInt("app_theme_preset_index", presetIndex)
            .putInt("app_bg_mode", preset.bgMode)
            .putString("theme_focus_color", preset.focusColorHex)
            .putInt("global_theme_color_index", preset.themeColorIndex)
            .putInt("focus_border_thickness", preset.borderThickness)
            .putInt("app_wallpaper_mode", nextWallpaperMode)
            .apply()
    }

    fun isLightThemeActive(context: Context): Boolean {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val wpMode = prefs.getInt("app_wallpaper_mode", WALLPAPER_OFF)
        val bgMode = prefs.getInt("app_bg_mode", 0)
        // Tema, EKRANDA GERÇEKTEN ÇİZİLEN arka plana göre belirlenir; aksi halde yazı renkleri arka planla çakışır
        // (ör. açık tema + koyu fotoğraf/desen => koyu yazılar görünmez olurdu).
        return when {
            wpMode in 7..8 -> true                                              // açık desenli duvar kağıdı
            wpMode == WALLPAPER_CUSTOM && hasCustomWallpaper(context) -> false  // kullanıcı fotoğrafı + koyu perde
            wpMode in 1..6 -> false                                             // koyu desenli duvar kağıtları
            else -> bgMode in 8..9                                              // düz arka plan rengi
        }
    }

    fun toggleLightDarkTheme(context: Context): Boolean {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val currentlyLight = isLightThemeActive(context)
        return if (!currentlyLight) {
            prefs.edit()
                .putInt("saved_dark_preset_idx", prefs.getInt("app_theme_preset_index", 0))
                .putInt("saved_dark_bg_mode", prefs.getInt("app_bg_mode", 0))
                .putInt("saved_dark_wp_mode", prefs.getInt("app_wallpaper_mode", 1))
                .putString("saved_dark_focus_hex", prefs.getString("theme_focus_color", "#00E5FF"))
                .putInt("saved_dark_color_idx", prefs.getInt("global_theme_color_index", 0))
                .apply()
            applyThemePreset(context, 6)
            // Özel fotoğraf koyu olduğu için açık temada kalmamalı; açık duvar kağıdına geç (koyu temaya dönünce geri gelir)
            prefs.edit().putInt("app_wallpaper_mode", themePresets[6].wallpaperMode).apply()
            true
        } else {
            prefs.edit()
                .putInt("app_theme_preset_index", prefs.getInt("saved_dark_preset_idx", 0))
                .putInt("app_bg_mode", prefs.getInt("saved_dark_bg_mode", 0))
                .putInt("app_wallpaper_mode", prefs.getInt("saved_dark_wp_mode", 1))
                .putString("theme_focus_color", prefs.getString("saved_dark_focus_hex", "#00E5FF") ?: "#00E5FF")
                .putInt("global_theme_color_index", prefs.getInt("saved_dark_color_idx", 0))
                .apply()
            false
        }
    }

    fun getPrimaryTextColor(context: Context): Int {
        return if (isLightThemeActive(context)) Color.parseColor("#0F172A") else Color.WHITE
    }

    fun getSecondaryTextColor(context: Context): Int {
        return if (isLightThemeActive(context)) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")
    }

    fun getMutedTextColor(context: Context): Int {
        return if (isLightThemeActive(context)) Color.parseColor("#475569") else Color.parseColor("#94A3B8")
    }

    fun getCardFillColor(context: Context, isMainCard: Boolean = false): Int {
        return if (isLightThemeActive(context)) {
            if (isMainCard) Color.parseColor("#F8FAFC") else Color.parseColor("#E6FFFFFF")
        } else {
            if (isMainCard) Color.parseColor("#181824") else Color.parseColor("#CC1A1A26")
        }
    }

    fun getCardStrokeColor(context: Context): Int {
        return if (isLightThemeActive(context)) Color.parseColor("#330F172A") else Color.parseColor("#2AFFFFFF")
    }

    fun getSectionFrameColors(context: Context, frameColorIdx: Int, themeFocusColor: Int): Pair<Int, Int> {
        if (isLightThemeActive(context)) {
            return when (frameColorIdx) {
                1 -> Color.parseColor("#80FFFFFF") to Color.parseColor("#280F172A")
                2 -> Color.parseColor("#99FFFFFF") to Color.argb(110, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
                3 -> Color.parseColor("#99E3F2FD") to Color.parseColor("#661976D2")
                4 -> Color.parseColor("#99FFF8E1") to Color.parseColor("#66F57F17")
                5 -> Color.parseColor("#99FFEBEE") to Color.parseColor("#66C62828")
                else -> Color.parseColor("#99F1F5F9") to Color.parseColor("#380F172A")
            }
        }
        return when (frameColorIdx) {
            1 -> Color.parseColor("#4D080A10") to Color.parseColor("#22FFFFFF")
            2 -> Color.parseColor("#660A0D14") to Color.argb(56, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            3 -> Color.parseColor("#6609111E") to Color.parseColor("#482196F3")
            4 -> Color.parseColor("#66141109") to Color.parseColor("#48FFB300")
            5 -> Color.parseColor("#66160A0D") to Color.parseColor("#48E53935")
            else -> Color.parseColor("#660A0D14") to Color.parseColor("#388090A8")
        }
    }

    fun getEffectiveFocusColor(context: Context): Int {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val rawStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val parsed = try { Color.parseColor(rawStr) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        if (!isLightThemeActive(context)) return parsed
        val upper = rawStr.uppercase(java.util.Locale.US)
        return when {
            upper == "#FFEB3B" || upper == "#FFD600" -> Color.parseColor("#B45309")
            upper == "#00E5FF" -> Color.parseColor("#0277BD")
            upper == "#4CAF50" || upper == "#00E676" -> Color.parseColor("#1B5E20")
            upper == "#FF9800" -> Color.parseColor("#C2410C")
            upper == "#FF4081" || upper == "#E91E63" -> Color.parseColor("#BE185D")
            else -> parsed
        }
    }

    fun getCurrentWallpaperMode(context: Context): Int {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        return prefs.getInt("app_wallpaper_mode", WALLPAPER_OFF)
    }

    fun getCurrentWallpaperLabel(context: Context): String {
        val mode = getCurrentWallpaperMode(context)
        return when {
            mode == WALLPAPER_CUSTOM && hasCustomWallpaper(context) -> "Özel Fotoğraf (Cihazdan)"
            mode in builtInWallpaperNames.indices -> builtInWallpaperNames[mode]
            else -> builtInWallpaperNames[0]
        }
    }

    fun getDimLevelIndex(context: Context): Int {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        return prefs.getInt("app_wallpaper_dim_level", 1).coerceIn(0, 2)
    }

    fun getDimLevelLabel(context: Context): String {
        return dimLevelLabels[getDimLevelIndex(context)]
    }

    private fun getDimAlpha(context: Context): Int {
        return when (getDimLevelIndex(context)) {
            0 -> 102 // ~%40
            1 -> 153 // ~%60
            2 -> 200 // ~%78
            else -> 153
        }
    }

    fun getCustomWallpaperFile(context: Context): File {
        return File(context.applicationContext.filesDir, CUSTOM_WALLPAPER_FILENAME)
    }

    @Volatile private var customWallpaperCheckAtMs: Long = 0L
    @Volatile private var customWallpaperCheckResult: Boolean = false

    fun hasCustomWallpaper(context: Context): Boolean {
        // Her odak değişiminde diske bakmamak için sonuç 1.5 sn önbellekte tutulur
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (customWallpaperCheckAtMs != 0L && (nowMs - customWallpaperCheckAtMs) < 1500L) return customWallpaperCheckResult
        val file = getCustomWallpaperFile(context)
        val result = file.exists() && file.length() > 0L
        customWallpaperCheckResult = result
        customWallpaperCheckAtMs = nowMs
        return result
    }

    fun clearCustomWallpaper(context: Context) {
        try {
            val file = getCustomWallpaperFile(context)
            if (file.exists()) file.delete()
        } catch (_: Exception) {}
        cachedCustomBitmap = null
        cachedCustomTimestamp = -1L
        customWallpaperCheckAtMs = 0L
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        if (prefs.getInt("app_wallpaper_mode", WALLPAPER_OFF) == WALLPAPER_CUSTOM) {
            prefs.edit().putInt("app_wallpaper_mode", WALLPAPER_OFF).apply()
        }
    }

    /**
     * Cihazdan seçilen fotoğrafı TV/Telefon için 1280x720 sınırında RGB_565 olarak küçültüp dahili hafızaya kaydeder.
     * Böylece 4K fotoğraf seçilse bile RAM şişmez.
     */
    fun saveCustomWallpaperFromUri(context: Context, uri: Uri): Boolean {
        return try {
            val appCtx = context.applicationContext
            val maxW = 1280
            val maxH = 720

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appCtx.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return false

            var sampleSize = 1
            while ((boundsOpts.outWidth / sampleSize) > maxW * 2 || (boundsOpts.outHeight / sampleSize) > maxH * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }

            val decoded = appCtx.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return false

            val finalBitmap = if (decoded.width > maxW || decoded.height > maxH) {
                val scale = minOf(maxW.toFloat() / decoded.width, maxH.toFloat() / decoded.height)
                val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                if (scaled !== decoded) decoded.recycle()
                scaled
            } else {
                decoded
            }

            val outFile = getCustomWallpaperFile(appCtx)
            FileOutputStream(outFile).use { fos ->
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, 82, fos)
            }

            cachedCustomBitmap = finalBitmap
            cachedCustomTimestamp = outFile.lastModified()
            customWallpaperCheckAtMs = 0L

            appCtx.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                .edit()
                .putInt("app_wallpaper_mode", WALLPAPER_CUSTOM)
                .apply()

            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    private fun loadCachedCustomBitmap(context: Context): Bitmap? {
        val file = getCustomWallpaperFile(context)
        if (!file.exists() || file.length() == 0L) {
            cachedCustomBitmap = null
            return null
        }
        val mod = file.lastModified()
        val existing = cachedCustomBitmap
        if (existing != null && !existing.isRecycled && cachedCustomTimestamp == mod) {
            return existing
        }
        return try {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
            cachedCustomBitmap = bmp
            cachedCustomTimestamp = mod
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun getOrCreatePatternBitmap(mode: Int): Bitmap {
        val existing = cachedPatternBitmap
        if (existing != null && !existing.isRecycled && cachedPatternMode == mode) {
            return existing
        }

        val w = 1280
        val h = 720
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        val canvas = Canvas(bmp)

        when (mode) {
            1 -> drawCinemaFilmstripWallpaper(canvas, w.toFloat(), h.toFloat())
            2 -> drawCinemaProjectorWallpaper(canvas, w.toFloat(), h.toFloat())
            3 -> drawStadiumNightWallpaper(canvas, w.toFloat(), h.toFloat())
            4 -> drawStarryGalaxyWallpaper(canvas, w.toFloat(), h.toFloat())
            5 -> drawNeonHexTechWallpaper(canvas, w.toFloat(), h.toFloat())
            6 -> drawOceanWavesWallpaper(canvas, w.toFloat(), h.toFloat())
            7 -> drawDaylightSoftWallpaper(canvas, w.toFloat(), h.toFloat())
            8 -> drawDaylightFrostWallpaper(canvas, w.toFloat(), h.toFloat())
            else -> canvas.drawColor(Color.BLACK)
        }

        cachedPatternBitmap = bmp
        cachedPatternMode = mode
        return bmp
    }

    // 1) Sinema Film Şeridi & Makara Deseni
    private fun drawCinemaFilmstripWallpaper(canvas: Canvas, w: Float, h: Float) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.parseColor("#0A060E"), Color.parseColor("#240A12"), Color.parseColor("#080912")),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Kırmızı kadife sinema perdesi yan parıltıları
        val leftGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(0f, h * 0.5f, w * 0.45f, Color.parseColor("#55B71C1C"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, leftGlow)

        val rightGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(w, h * 0.25f, w * 0.45f, Color.parseColor("#44FFB300"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, rightGlow)

        // Çapraz sinema film şeritleri
        drawFilmStrip(canvas, w * 0.15f, -80f, -18f, 130f, w * 1.3f, Color.parseColor("#33FFFFFF"), Color.parseColor("#22FFD54F"))
        drawFilmStrip(canvas, w * 0.62f, -120f, -18f, 105f, w * 1.3f, Color.parseColor("#26FFFFFF"), Color.parseColor("#1800E5FF"))

        // Sağ alt köşede büyük sinema makarası (film reel) silueti
        drawFilmReel(canvas, w * 0.84f, h * 0.78f, 210f, Color.parseColor("#28FFD54F"))
        drawFilmReel(canvas, w * 0.14f, h * 0.22f, 130f, Color.parseColor("#2200E5FF"))
    }

    private fun drawFilmStrip(
        canvas: Canvas,
        startX: Float,
        startY: Float,
        angleDeg: Float,
        stripWidth: Float,
        stripLength: Float,
        strokeColor: Int,
        frameFillColor: Int
    ) {
        canvas.save()
        canvas.translate(startX, startY)
        canvas.rotate(angleDeg)

        val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38000000")
            style = Paint.Style.FILL
        }
        canvas.drawRect(0f, 0f, stripWidth, stripLength, bandPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        canvas.drawLine(0f, 0f, 0f, stripLength, borderPaint)
        canvas.drawLine(stripWidth, 0f, stripWidth, stripLength, borderPaint)

        val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.FILL
        }
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = frameFillColor
            style = Paint.Style.FILL
        }

        val holeW = stripWidth * 0.10f
        val holeH = holeW * 1.35f
        var y = 16f
        while (y < stripLength) {
            canvas.drawRoundRect(RectF(8f, y, 8f + holeW, y + holeH), 3f, 3f, holePaint)
            canvas.drawRoundRect(RectF(stripWidth - 8f - holeW, y, stripWidth - 8f, y + holeH), 3f, 3f, holePaint)
            y += holeH + 14f
        }

        val frameMarginX = holeW + 18f
        val frameW = stripWidth - frameMarginX * 2f
        val frameH = frameW * 0.68f
        var fy = 20f
        while (fy < stripLength) {
            val rect = RectF(frameMarginX, fy, frameMarginX + frameW, fy + frameH)
            canvas.drawRoundRect(rect, 6f, 6f, framePaint)
            canvas.drawRoundRect(rect, 6f, 6f, borderPaint)
            fy += frameH + 16f
        }

        canvas.restore()
    }

    private fun drawFilmReel(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        canvas.drawCircle(cx, cy, radius, paint)
        canvas.drawCircle(cx, cy, radius * 0.86f, paint)
        canvas.drawCircle(cx, cy, radius * 0.22f, paint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.argb(30, Color.red(color), Color.green(color), Color.blue(color))
            style = Paint.Style.FILL
        }
        for (i in 0 until 6) {
            val rad = Math.toRadians(i * 60.0)
            val hx = cx + (radius * 0.54f * cos(rad)).toFloat()
            val hy = cy + (radius * 0.54f * sin(rad)).toFloat()
            canvas.drawCircle(hx, hy, radius * 0.17f, fillPaint)
            canvas.drawCircle(hx, hy, radius * 0.17f, paint)
        }
    }

    // 2) Sinema Projektör Işıkları & Altın Bokeh
    private fun drawCinemaProjectorWallpaper(canvas: Canvas, w: Float, h: Float) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(Color.parseColor("#0B0908"), Color.parseColor("#1E150A"), Color.parseColor("#080706")),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Sol ve sağ üstten süzülen sinema projektör ışıkları
        val leftBeam = Path().apply {
            moveTo(0f, 0f)
            lineTo(w * 0.72f, h)
            lineTo(w * 0.22f, h)
            close()
        }
        val leftBeamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w * 0.55f, h, Color.parseColor("#44FFD54F"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawPath(leftBeam, leftBeamPaint)

        val rightBeam = Path().apply {
            moveTo(w, 0f)
            lineTo(w * 0.78f, h)
            lineTo(w * 0.30f, h)
            close()
        }
        val rightBeamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(w, 0f, w * 0.45f, h, Color.parseColor("#3800E5FF"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawPath(rightBeam, rightBeamPaint)

        // Bokeh ışık halkaları
        val rng = Random(42)
        val bokehPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 45) {
            val bx = rng.nextFloat() * w
            val by = rng.nextFloat() * h
            val br = 10f + rng.nextFloat() * 48f
            val isGold = i % 3 != 0
            val alpha = 16 + rng.nextInt(38)
            bokehPaint.color = if (isGold) Color.argb(alpha, 255, 213, 79) else Color.argb(alpha, 0, 229, 255)
            bokehPaint.style = Paint.Style.FILL
            canvas.drawCircle(bx, by, br, bokehPaint)
        }
    }

    // 3) Stadyum Gecesi & Projektörler
    private fun drawStadiumNightWallpaper(canvas: Canvas, w: Float, h: Float) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(Color.parseColor("#040C14"), Color.parseColor("#072219"), Color.parseColor("#05150D")),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Stadyum projektör ışıkları
        val spotLeft = Path().apply {
            moveTo(w * 0.12f, 0f)
            lineTo(w * 0.65f, h)
            lineTo(w * 0.18f, h)
            close()
        }
        val spotRight = Path().apply {
            moveTo(w * 0.88f, 0f)
            lineTo(w * 0.82f, h)
            lineTo(w * 0.35f, h)
            close()
        }
        val beamPaintL = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(w * 0.12f, 0f, w * 0.45f, h, Color.parseColor("#44FFFFFF"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        val beamPaintR = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(w * 0.88f, 0f, w * 0.55f, h, Color.parseColor("#444CAF50"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawPath(spotLeft, beamPaintL)
        canvas.drawPath(spotRight, beamPaintR)

        // Altta yeşil saha parıltısı ve orta saha çizgisi
        val pitchGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(w * 0.5f, h * 1.05f, w * 0.65f, Color.parseColor("#552E7D32"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, pitchGlow)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2AFFFFFF")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawOval(RectF(w * 0.25f, h * 0.68f, w * 0.75f, h * 1.25f), linePaint)
        canvas.drawLine(0f, h * 0.82f, w, h * 0.82f, linePaint)
    }

    // 4) Yıldızlı Galaksi & Nebula
    private fun drawStarryGalaxyWallpaper(canvas: Canvas, w: Float, h: Float) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.parseColor("#070412"), Color.parseColor("#1B0A33"), Color.parseColor("#050A18")),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val nebula1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(w * 0.28f, h * 0.35f, w * 0.42f, Color.parseColor("#559C27B0"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        val nebula2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(w * 0.76f, h * 0.65f, w * 0.45f, Color.parseColor("#4400B0FF"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, nebula1)
        canvas.drawRect(0f, 0f, w, h, nebula2)

        val rng = Random(99)
        val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 140) {
            val sx = rng.nextFloat() * w
            val sy = rng.nextFloat() * h
            val sr = 0.8f + rng.nextFloat() * 2.4f
            val alpha = 70 + rng.nextInt(170)
            starPaint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawCircle(sx, sy, sr, starPaint)
        }
    }

    // 5) Neon Teknoloji Petek (Hex Grid)
    private fun drawNeonHexTechWallpaper(canvas: Canvas, w: Float, h: Float) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.parseColor("#02060D"), Color.parseColor("#081B2A"), Color.parseColor("#02050A")),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(w * 0.75f, h * 0.25f, w * 0.50f, Color.parseColor("#4400E5FF"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        val hexPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A00E5FF")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        val radius = 52f
        val dx = radius * 1.5f
        val dy = (radius * kotlin.math.sqrt(3.0)).toFloat()
        val path = Path()

        var col = 0
        var x = -radius
        while (x < w + radius) {
            var y = if (col % 2 == 0) -radius else -radius + dy / 2f
            while (y < h + radius) {
                path.reset()
                for (i in 0 until 6) {
                    val angle = Math.toRadians(60.0 * i)
                    val px = x + (radius * cos(angle)).toFloat()
                    val py = y + (radius * sin(angle)).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                canvas.drawPath(path, hexPaint)
                y += dy
            }
            x += dx
            col++
        }
    }

    // 6) Gece Okyanus Dalgaları
    private fun drawOceanWavesWallpaper(canvas: Canvas, w: Float, h: Float) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(Color.parseColor("#020A16"), Color.parseColor("#062640"), Color.parseColor("#03101F")),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val waveColors = intArrayOf(
            Color.parseColor("#2800B0FF"),
            Color.parseColor("#2200E5FF"),
            Color.parseColor("#330288D1"),
            Color.parseColor("#4001579B")
        )

        waveColors.forEachIndexed { idx, col ->
            val path = Path()
            val baseY = h * (0.42f + idx * 0.13f)
            val amp = 32f + idx * 10f
            path.moveTo(0f, h)
            path.lineTo(0f, baseY)
            var x = 0f
            while (x <= w + 40f) {
                val y = baseY + (sin((x / w) * Math.PI * (2.2 + idx * 0.4) + idx) * amp).toFloat()
                path.lineTo(x, y)
                x += 32f
            }
            path.lineTo(w, h)
            path.close()

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = col
                style = Paint.Style.FILL
            }
            canvas.drawPath(path, paint)
        }
    }

    // 7) Gündüz Ferah (Açık Tema) — Yumuşak açık mavi-gümüş geçişli, kartlarla yüksek kontrastlı zemin
    private fun drawDaylightSoftWallpaper(canvas: Canvas, w: Float, h: Float) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(
                    Color.parseColor("#E3EDF7"),
                    Color.parseColor("#C7D9EC"),
                    Color.parseColor("#DAE6F2")
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val sunGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(w * 0.82f, h * 0.16f, w * 0.55f, Color.parseColor("#99FFFFFF"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, sunGlow)

        val softWave = Path().apply {
            moveTo(0f, h * 0.72f)
            quadTo(w * 0.35f, h * 0.58f, w * 0.7f, h * 0.74f)
            quadTo(w * 0.88f, h * 0.82f, w, h * 0.70f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#33607D8B")
            style = Paint.Style.FILL
        }
        canvas.drawPath(softWave, wavePaint)
    }

    // 8) Buz Mavisi (Açık Tema) — Ferah gökyüzü & yumuşak dalga desenli gündüz zemini
    private fun drawDaylightFrostWallpaper(canvas: Canvas, w: Float, h: Float) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.parseColor("#D8EEF8"),
                    Color.parseColor("#B5D8EC"),
                    Color.parseColor("#CCE5F4")
                ),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(w * 0.25f, h * 0.22f, w * 0.48f, Color.parseColor("#88FFFFFF"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, glow)

        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#220288D1")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawCircle(w * 0.84f, h * 0.78f, 220f, circlePaint)
        canvas.drawCircle(w * 0.84f, h * 0.78f, 150f, circlePaint)
    }

    fun buildBackgroundDrawable(context: Context): Drawable {
        val mode = getCurrentWallpaperMode(context)
        val dimAlpha = getDimAlpha(context)

        if (mode == WALLPAPER_CUSTOM) {
            val bmp = loadCachedCustomBitmap(context)
            if (bmp != null) {
                val bmpDrawable = BitmapDrawable(context.resources, bmp)
                val scrim = ColorDrawable(Color.argb(dimAlpha, 0, 0, 0))
                return LayerDrawable(arrayOf(bmpDrawable, scrim))
            }
        }

        if (mode in 7..8) {
            val patternBmp = getOrCreatePatternBitmap(mode)
            return BitmapDrawable(context.resources, patternBmp)
        }

        if (mode in 1..6) {
            val patternBmp = getOrCreatePatternBitmap(mode)
            val bmpDrawable = BitmapDrawable(context.resources, patternBmp)
            val subtleScrimAlpha = (dimAlpha * 0.55f).toInt().coerceIn(30, 150)
            val scrim = ColorDrawable(Color.argb(subtleScrimAlpha, 0, 0, 0))
            return LayerDrawable(arrayOf(bmpDrawable, scrim))
        }

        val rootColor = try {
            Color.parseColor(getRootBgHex(context))
        } catch (_: Exception) {
            Color.BLACK
        }
        return ColorDrawable(rootColor)
    }

    fun applyBackground(activity: Activity) {
        try {
            val bgDrawable = buildBackgroundDrawable(activity)
            val contentView = activity.findViewById<ViewGroup>(android.R.id.content)
            // Duvar kağıdı yalnızca içerik katmanında çizilir; pencere arkasında ikinci bir tam ekran çizim yapılmaz
            if (contentView != null) activity.window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
            else activity.window.setBackgroundDrawable(bgDrawable)
            contentView?.background = bgDrawable
            if (contentView != null && contentView.childCount > 0) {
                contentView.getChildAt(0).setBackgroundColor(Color.TRANSPARENT)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}