package com.example.proje2

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity

open class BaseActivity : AppCompatActivity() {

    companion object {
        @Volatile private var crashRecorderInstalled = false

        // Hatanın özetini dosyaya yazar (ana sayfa açılınca ekranda gösterilir)
        fun writeErrorReport(ctx: Context, label: String, error: Throwable) {
            try {
                val lines = android.util.Log.getStackTraceString(error).lines()
                val picked = ArrayList<String>()
                lines.forEachIndexed { i, l ->
                    if (i < 2 || l.contains("Caused by") || l.contains("com.example.proje2")) {
                        picked.add(l.trim().take(170))
                    }
                }
                val report = "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n" +
                        label + "\n" + picked.take(26).joinToString("\n")
                java.io.File(ctx.filesDir, "crash_log.txt").writeText(report)
            } catch (_: Throwable) {
            }
        }
    }

    private fun installCrashRecorder() {
        if (crashRecorderInstalled) return
        crashRecorderInstalled = true
        val appCtx = applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            writeErrorReport(appCtx, "KAPANDI - Thread: " + thread.name, error)
            previous?.uncaughtException(thread, error)
        }
    }

    private fun showPendingCrashReport() {
        try {
            val f = java.io.File(applicationContext.filesDir, "crash_log.txt")
            if (!f.exists()) return
            val text = f.readText()
            f.delete()
            val tv = android.widget.TextView(this).apply {
                this.text = text
                textSize = 12f
                setPadding(32, 24, 32, 24)
            }
            val sv = android.widget.ScrollView(this).apply { addView(tv) }
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Son çökme kaydı (ekran fotoğrafını gönderin)")
                .setView(sv)
                .setPositiveButton("Kapat", null)
                .show()
        } catch (_: Throwable) {
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashRecorder()

        SystemSettingsManager.applyAppStartupSettings(this)
        hideSystemUI()
        applyKeepScreenOnPreference()

        window.decorView.post {
            LangHelper.attachAutoTranslate(this, window.decorView)
        }
    }

    // Sayfadan sayfaya geçişte animasyon beklemeden anında aç
    @Suppress("DEPRECATION")
    override fun startActivity(intent: Intent?, options: Bundle?) {
        super.startActivity(intent, options)
        overridePendingTransition(0, 0)
    }

    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        if (this is DashboardActivity) showPendingCrashReport()
        SystemSettingsManager.refreshCachedNetworkValues(this)
        SystemSettingsManager.applyIpv4Preference(this)
        hideSystemUI()
        applyKeepScreenOnPreference()
        WallpaperThemeManager.applyBackground(this)
        LangHelper.translateViewTree(this, window.decorView)
    }

    private fun applyKeepScreenOnPreference() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val keepScreenOn = prefs.getBoolean("keep_screen_on_global", true)
        if (keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUI() {
        window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                )
    }
}