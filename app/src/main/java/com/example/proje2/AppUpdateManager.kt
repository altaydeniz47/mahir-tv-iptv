package com.example.proje2

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object AppUpdateManager {

    private val otaScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var hasCheckedSilentlyThisSession = false

    data class ReleaseInfo(
        val versionTag: String,
        val releaseNotes: String,
        val apkDownloadUrl: String,
        val apkSizeBytes: Long
    )

    private const val DEFAULT_GITHUB_REPO = "altaydeniz47/mahir-tv-iptv"

    fun getConfiguredRepo(context: Context): String {
        val saved = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .getString("ota_github_repo", "")?.trim().orEmpty()
        return saved.ifBlank { DEFAULT_GITHUB_REPO }
    }

    fun setConfiguredRepo(context: Context, rawInput: String) {
        val cleaned = normalizeRepoInput(rawInput)
        context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .edit().putString("ota_github_repo", cleaned).apply()
    }

    fun normalizeRepoInput(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        s = s.removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .trim('/')
        // "owner/repo/releases..." gibi bir link yapıştırıldıysa sadece "owner/repo" kısmını al
        val parts = s.split("/").filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[0]}/${parts[1]}" else s
    }

    private fun getCurrentVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val clean = raw.trim().removePrefix("v").removePrefix("V").substringBefore("-")
        return clean.split(".").map { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
    }

    private fun isRemoteNewer(remoteTag: String, localVersion: String): Boolean {
        val r = parseVersionParts(remoteTag)
        val l = parseVersionParts(localVersion)
        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv > lv) return true
            if (rv < lv) return false
        }
        return false
    }

    fun checkForUpdates(activity: Activity, silent: Boolean = false) {
        val prefs = activity.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        if (silent) {
            if (hasCheckedSilentlyThisSession) return
            if (!prefs.getBoolean("system_auto_update_check", true)) return
        }

        val repo = getConfiguredRepo(activity)
        if (repo.isBlank() || !repo.contains("/")) {
            if (!silent) {
                Toast.makeText(
                    activity,
                    "ℹ️ Önce Ayarlar → Sistem bölümünden GitHub Güncelleme Adresini (örn: kullanici/proje2) girin.",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        if (silent) hasCheckedSilentlyThisSession = true
        if (!silent) {
            Toast.makeText(activity, "🔍 Güncellemeler kontrol ediliyor...", Toast.LENGTH_SHORT).show()
        }

        val appCtx = activity.applicationContext
        val currentVersion = getCurrentVersionName(appCtx)

        otaScope.launch {
            val release = fetchLatestGithubRelease(repo)
            withContext(Dispatchers.Main) {
                if (activity.isFinishing || activity.isDestroyed) return@withContext
                if (release == null) {
                    if (!silent) {
                        Toast.makeText(
                            activity,
                            "⚠️ Güncelleme bilgisi alınamadı. GitHub adresini ve internet bağlantısını kontrol edin.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    return@withContext
                }

                if (release.apkDownloadUrl.isBlank()) {
                    if (!silent) {
                        Toast.makeText(
                            activity,
                            "ℹ️ Sürüm (${release.versionTag}) bulundu ancak içinde .apk dosyası ekli değil.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    return@withContext
                }

                if (isRemoteNewer(release.versionTag, currentVersion)) {
                    showUpdateAvailableDialog(activity, currentVersion, release)
                } else if (!silent) {
                    Toast.makeText(
                        activity,
                        "✅ Uygulamanız güncel! (Mevcut: v$currentVersion)",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun fetchLatestGithubRelease(repo: String): ReleaseInfo? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("https://api.github.com/repos/$repo/releases/latest")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "MahirIPTVPlayer-Updater")
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            if (tag.isBlank()) return null
            val notes = json.optString("body", "").trim().ifBlank { "Performans iyileştirmeleri ve hata düzeltmeleri." }
            val assets = json.optJSONArray("assets")
            var apkUrl = ""
            var apkSize = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url", "").trim()
                        apkSize = asset.optLong("size", 0L)
                        break
                    }
                }
            }
            ReleaseInfo(tag, notes, apkUrl, apkSize)
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun showUpdateAvailableDialog(activity: Activity, currentVersion: String, release: ReleaseInfo) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(activity)
        val isLight = WallpaperThemeManager.isLightThemeActive(activity)
        val bgCol = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F5121624")
        val primaryTxt = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val subTxt = if (isLight) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(22))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(bgCol)
                setStroke(dp(2), focusColor)
            }
        }

        val sizeMb = if (release.apkSizeBytes > 0L) {
            String.format(java.util.Locale.US, "  •  %.1f MB", release.apkSizeBytes / (1024.0 * 1024.0))
        } else ""

        container.addView(TextView(activity).apply {
            text = "⬆️ Yeni Güncelleme Mevcut!"
            setTextColor(focusColor)
            textSize = 19f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
        })

        container.addView(TextView(activity).apply {
            text = "Mevcut Sürüm: v$currentVersion   ➔   Yeni Sürüm: ${release.versionTag}$sizeMb"
            setTextColor(primaryTxt)
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        })

        val notesScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(130)
            ).apply { bottomMargin = dp(16) }
        }
        notesScroll.addView(TextView(activity).apply {
            text = release.releaseNotes
            setTextColor(subTxt)
            textSize = 13f
            setLineSpacing(4f, 1.1f)
        })
        container.addView(notesScroll)

        val dialog = AlertDialog.Builder(activity).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun makeBtn(label: String, isPrimary: Boolean, onClick: () -> Unit): TextView {
            fun style(tv: TextView, focused: Boolean) {
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(12).toFloat()
                    setColor(
                        when {
                            focused -> focusColor
                            isPrimary -> Color.parseColor("#1D3557")
                            else -> if (isLight) Color.parseColor("#E2E8F0") else Color.parseColor("#1E2436")
                        }
                    )
                    setStroke(dp(2), if (focused) Color.WHITE else focusColor)
                }
                tv.setTextColor(if (focused) Color.parseColor("#0B0D14") else if (isLight && !isPrimary) primaryTxt else Color.WHITE)
            }
            return TextView(activity).apply {
                text = label
                textSize = 14.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(12), dp(16), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (isPrimary) marginEnd = dp(10)
                }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                style(this, false)
                setOnFocusChangeListener { v, hasFocus -> style(v as TextView, hasFocus) }
                setOnClickListener { onClick() }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                        (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                    ) {
                        onClick(); true
                    } else false
                }
            }
        }

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val btnInstall = makeBtn("⬇️ Şimdi İndir ve Kur", isPrimary = true) {
            dialog.dismiss()
            downloadAndInstallApk(activity, release)
        }
        val btnLater = makeBtn("Daha Sonra", isPrimary = false) {
            dialog.dismiss()
        }
        btnRow.addView(btnInstall)
        btnRow.addView(btnLater)
        container.addView(btnRow)

        dialog.show()
        dialog.window?.setLayout((activity.resources.displayMetrics.widthPixels * 0.72).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        btnInstall.post { btnInstall.requestFocus() }
    }

    private fun downloadAndInstallApk(activity: Activity, release: ReleaseInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(
                activity,
                "⚙️ Lütfen açılan ekrandan 'Bilinmeyen uygulamaları yükle' iznini verin, sonra tekrar deneyin.",
                Toast.LENGTH_LONG
            ).show()
            try {
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${activity.packageName}")
                    }
                )
            } catch (_: Exception) {}
            return
        }

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(activity)

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(22))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#F5121624"))
                setStroke(dp(2), focusColor)
            }
        }
        val txtTitle = TextView(activity).apply {
            text = "⬇️ Güncelleme İndiriliyor (${release.versionTag})"
            setTextColor(focusColor)
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        }
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply {
                bottomMargin = dp(8)
            }
        }
        val txtProgress = TextView(activity).apply {
            text = "Bağlanılıyor..."
            setTextColor(Color.WHITE)
            textSize = 13.5f
        }
        container.addView(txtTitle)
        container.addView(progressBar)
        container.addView(txtProgress)

        val dlg = AlertDialog.Builder(activity).setView(container).setCancelable(false).create()
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.show()

        val appCtx = activity.applicationContext
        otaScope.launch {
            var conn: HttpURLConnection? = null
            try {
                val outFile = File(appCtx.cacheDir, "app_update.apk")
                if (outFile.exists()) outFile.delete()

                conn = (URL(release.apkDownloadUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 20000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "MahirIPTVPlayer-Updater")
                }
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")

                val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
                var downloaded = 0L
                var lastUiUpdateMs = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(32768)
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdateMs > 180L) {
                                lastUiUpdateMs = now
                                val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                                val mbStr = String.format(java.util.Locale.US, "%.1f MB", downloaded / (1024.0 * 1024.0))
                                withContext(Dispatchers.Main) {
                                    if (!activity.isFinishing && !activity.isDestroyed) {
                                        progressBar.isIndeterminate = totalBytes <= 0L
                                        progressBar.progress = pct
                                        txtProgress.text = if (totalBytes > 0L) "%$pct  ($mbStr)" else "İndirildi: $mbStr"
                                    }
                                }
                            }
                        }
                    }
                }

                withContext(Dispatchers.Main) {
                    try { dlg.dismiss() } catch (_: Exception) {}
                    if (activity.isFinishing || activity.isDestroyed) return@withContext
                    val apkUri = FileProvider.getUriForFile(
                        appCtx,
                        "${appCtx.packageName}.fileprovider",
                        outFile
                    )
                    val installIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(apkUri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(installIntent)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    try { dlg.dismiss() } catch (_: Exception) {}
                    Toast.makeText(activity, "❌ Güncelleme indirilemedi: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
    }
}
