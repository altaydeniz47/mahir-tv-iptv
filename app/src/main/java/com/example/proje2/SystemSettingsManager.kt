package com.example.proje2

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.view.WindowManager
import com.bumptech.glide.Glide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SystemSettingsManager {

    private const val PREFS_NAME = "IPTV_Prefs"
    private var crashHandlerInstalled = false
    private var startupTasksDone = false
    @Volatile
    private var cachedTimeoutMs: Int = -1
    @Volatile
    private var cachedCatchUpMarginMin: Int = 0

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Uygulama veya BaseActivity açılışında 1 kez çağrılır:
     * - IPv4 zorlama
     * - Hata günlüğü (Crash Log) yakalayıcı
     * - Otomatik önbellek temizleme
     */
    fun applyAppStartupSettings(context: Context) {
        val appCtx = context.applicationContext
        refreshCachedNetworkValues(appCtx)
        applyIpv4Preference(appCtx)
        installCrashLogger(appCtx)
        if (!startupTasksDone) {
            startupTasksDone = true
            runAutoCacheCleanupIfNeeded(appCtx)
        }
    }

    /**
     * Her ekranın (Activity) onCreate / onResume aşamasında çağrılabilir:
     * - Ekranı açık tutma (keep_screen_on_global)
     */
    fun applyActivityWindowSettings(activity: Activity) {
        val keepScreenOn = prefs(activity).getBoolean("keep_screen_on_global", true)
        if (keepScreenOn) {
            activity.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // 1) IPv4 Zorla (IPv6 Devre Dışı)
    fun applyIpv4Preference(context: Context) {
        val forceIpv4 = prefs(context).getBoolean("system_force_ipv4", false)
        try {
            System.setProperty("java.net.preferIPv4Stack", if (forceIpv4) "true" else "false")
            System.setProperty("java.net.preferIPv6Addresses", "false")
        } catch (_: Exception) {
        }
    }

    // 2) Bağlantı Zaman Aşımı (milisaniye) ve Yeniden Deneme Sayısı
    fun refreshCachedNetworkValues(context: Context) {
        val p = prefs(context)
        if (p.contains("system_connection_timeout_sec")) {
            cachedTimeoutMs = p.getInt("system_connection_timeout_sec", 10).coerceIn(5, 30) * 1000
        }
        cachedCatchUpMarginMin = p.getInt("epg_catchup_margin_min", 0).coerceIn(0, 30)
    }

    fun getEffectiveCatchUpMarginMin(): Int {
        return cachedCatchUpMarginMin
    }

    fun getEffectiveTimeoutMs(fallbackMs: Int): Int {
        return if (cachedTimeoutMs > 0) cachedTimeoutMs else fallbackMs
    }

    fun getConnectionTimeoutMs(context: Context): Int {
        val sec = prefs(context).getInt("system_connection_timeout_sec", 10).coerceIn(5, 30)
        cachedTimeoutMs = sec * 1000
        return cachedTimeoutMs
    }

    fun getReconnectAttempts(context: Context): Int {
        return prefs(context).getInt("system_reconnect_attempts", 3).coerceIn(1, 10)
    }

    // 3) Özel DNS (DoH) Sunucu Adresi (0 = Sistem Varsayılanı)
    fun getSelectedDnsMode(context: Context): Int {
        return prefs(context).getInt("system_dns_mode", 0).coerceIn(0, 3)
    }

    fun getDohUrl(context: Context): String? {
        return when (getSelectedDnsMode(context)) {
            1 -> "https://cloudflare-dns.com/dns-query"
            2 -> "https://dns.google/dns-query"
            3 -> "https://dns.adguard-dns.com/dns-query"
            else -> null
        }
    }

    // 4) Düşük RAM / Performans Modu (Lite Mode)
    fun isLiteModeEnabled(context: Context): Boolean {
        return prefs(context).getBoolean("system_lite_mode", false)
    }

    // 5) Otomatik Kare Hızı (AFR)
    fun isAutoFrameRateEnabled(context: Context): Boolean {
        return prefs(context).getBoolean("system_auto_frame_rate", false)
    }

    fun applyAutoFrameRate(activity: Activity, videoFrameRate: Float) {
        if (!isAutoFrameRateEnabled(activity) || videoFrameRate <= 1f) return
        try {
            val lp = activity.window?.attributes ?: return
            lp.preferredRefreshRate = videoFrameRate
            activity.window?.attributes = lp
        } catch (_: Exception) {
        }
    }

    // 6) Cihaz Arayüz Modu (TV mi Mobil mi?)
    fun isTvMode(context: Context): Boolean {
        return when (prefs(context).getInt("system_device_ui_mode", 0)) {
            1 -> true   // Zorla Android TV
            2 -> false  // Zorla Mobil / Tablet
            else -> {
                val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
                uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
            }
        }
    }

    // 7) Hata Günlüğü (Crash Log) Yakalayıcı
    fun installCrashLogger(context: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val appCtx = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val stamp = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date())
                val report = "Tarih: $stamp\nThread: ${thread.name}\nHata: ${throwable.message}\n\n${sw}"
                val logFile = File(appCtx.filesDir, "last_crash.log")
                logFile.writeText(report.take(4000))
                prefs(appCtx).edit().putString("system_last_crash_log", report.take(1500)).apply()
            } catch (_: Exception) {
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    // 8) Otomatik Önbellek Temizleme
    fun runAutoCacheCleanupIfNeeded(context: Context) {
        val appCtx = context.applicationContext
        val p = prefs(appCtx)
        val mode = p.getInt("system_auto_cache_cleanup", 0)
        if (mode == 0) return

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                val lastClean = p.getLong("system_last_auto_cache_clean_ms", 0L)
                val shouldClean = when (mode) {
                    1 -> (now - lastClean) >= 7L * 24L * 60L * 60L * 1000L // Haftada bir
                    2 -> (dirSize(appCtx.cacheDir) + dirSize(appCtx.externalCacheDir)) >= 250L * 1024L * 1024L // 250 MB+
                    3 -> true // Her açılışta
                    else -> false
                }
                if (shouldClean) {
                    try { Glide.get(appCtx).clearDiskCache() } catch (_: Exception) {}
                    try { appCtx.cacheDir?.deleteRecursively() } catch (_: Exception) {}
                    try { appCtx.externalCacheDir?.deleteRecursively() } catch (_: Exception) {}
                    p.edit().putLong("system_last_auto_cache_clean_ms", now).apply()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.listFiles()?.forEach { total += dirSize(it) }
        return total
    }
}
