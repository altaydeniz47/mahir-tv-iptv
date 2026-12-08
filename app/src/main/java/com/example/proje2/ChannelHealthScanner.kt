package com.example.proje2

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object ChannelHealthScanner {

    private fun fixBrokenEncoding(input: String?): String {
        if (input.isNullOrBlank()) return ""
        if (input.indexOf('Ã') == -1 && input.indexOf('Å') == -1 && input.indexOf('Ä') == -1 && input.indexOf('â') == -1) {
            return input.trim()
        }
        return try {
            input.replace("â€™", "'").replace("â€œ", """).replace("â€", """)
                .replace("Ãœ", "Ü").replace("Ã¼", "ü").replace("ÅŸ", "ş")
                .replace("Åž", "Ş").replace("Ä°", "İ").replace("Ä±", "ı")
                .replace("Ã–", "Ö").replace("Ã¶", "ö").replace("Ã‡", "Ç")
                .replace("Ã§", "ç").replace("ÄŸ", "ğ").replace("Äž", "Ğ")
                .trim()
        } catch (_: Exception) {
            input.trim()
        }
    }

    fun scanGroupOrPanel(
        context: Context,
        playlistId: Long,
        groupName: String?, // null ise paneldeki tüm canlı kanallar taranır (en fazla 250)
        onChanged: () -> Unit
    ) {
        val activity = context as? Activity
        if (activity != null && (activity.isFinishing || activity.isDestroyed)) return

        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(context)
        val isLight = WallpaperThemeManager.isLightThemeActive(context)
        val bgCol = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F5121624")
        val primaryTxt = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val subTxt = if (isLight) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(bgCol)
                setStroke(dp(2), focusColor)
            }
        }

        val cleanGroup = fixBrokenEncoding(groupName)
        val scopeLabel = if (cleanGroup.isBlank()) "Paneldeki Canlı Kanallar" else "Grup: $cleanGroup"
        container.addView(TextView(context).apply {
            text = "Bozuk / Çalışmayan Kanal Tarayıcı"
            setTextColor(focusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(4))
        })

        val txtSub = TextView(context).apply {
            text = "$scopeLabel hazırlanıyor..."
            setTextColor(subTxt)
            textSize = 13f
            setPadding(0, 0, 0, dp(10))
        }
        container.addView(txtSub)

        val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply {
                bottomMargin = dp(10)
            }
        }
        container.addView(progressBar)

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (context.resources.displayMetrics.heightPixels * 0.38).toInt()
            ).apply { bottomMargin = dp(12) }
        }
        val deadListLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(deadListLayout)
        container.addView(scroll)

        val btnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        container.addView(btnRow)

        val dialog = AlertDialog.Builder(context).setView(container).setCancelable(true).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val cancelled = AtomicBoolean(false)
        val scanScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val deadChannels = Collections.synchronizedList(mutableListOf<Channel>())
        val checked = AtomicInteger(0)
        val deadCount = AtomicInteger(0)
        val totalRef = AtomicInteger(0)

        fun makeBtn(label: String, isPrimary: Boolean, onClick: () -> Unit): TextView {
            fun style(tv: TextView, focused: Boolean) {
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(12).toFloat()
                    setColor(
                        when {
                            focused -> focusColor
                            isPrimary -> Color.parseColor("#B91C1C")
                            else -> if (isLight) Color.parseColor("#E2E8F0") else Color.parseColor("#1E2436")
                        }
                    )
                    setStroke(dp(2), if (focused) Color.WHITE else focusColor)
                }
                tv.setTextColor(if (focused) Color.parseColor("#0B0D14") else if (isLight && !isPrimary) primaryTxt else Color.WHITE)
            }
            return TextView(context).apply {
                text = label
                textSize = 13.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(12), dp(11), dp(12), dp(11))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (isPrimary) marginEnd = dp(8)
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

        fun showFinalButtons() {
            btnRow.removeAllViews()
            val deadCopy = synchronized(deadChannels) { deadChannels.toList() }
            if (deadCopy.isNotEmpty()) {
                val btnHideAll = makeBtn("Bozukları Gizle (${deadCopy.size})", isPrimary = true) {
                    val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    val ed = prefs.edit()
                    deadCopy.forEach { ch ->
                        ed.putBoolean("channel_visible_${ch.playlistId}_${ch.title}", false)
                    }
                    ed.apply()
                    MainActivity.clearMemoryCache()
                    DashboardActivity.clearDashboardCache()
                    Toast.makeText(context, "${deadCopy.size} bozuk kanal gizlendi.", Toast.LENGTH_LONG).show()
                    dialog.dismiss()
                    onChanged()
                }
                btnRow.addView(btnHideAll)
                btnHideAll.post { btnHideAll.requestFocus() }
            }
            val btnClose = makeBtn("Kapat", isPrimary = false) { dialog.dismiss() }
            btnRow.addView(btnClose)
            if (deadCopy.isEmpty()) btnClose.post { btnClose.requestFocus() }
        }

        val btnStop = makeBtn("Taramayı Durdur", isPrimary = false) {
            if (cancelled.compareAndSet(false, true)) {
                scanScope.cancel()
                val done = checked.get()
                val tot = totalRef.get()
                val dCnt = deadCount.get()
                txtSub.text = "Tarama durduruldu ($done/$tot)  •  Çalışmayan: $dCnt"
                showFinalButtons()
            }
        }
        btnRow.addView(btnStop)

        dialog.setOnDismissListener {
            cancelled.set(true)
            scanScope.cancel()
        }
        dialog.show()
        val screenW = context.resources.displayMetrics.widthPixels
        val dialogWidthRatio = if (screenW < 1100) 0.92 else 0.76
        dialog.window?.setLayout((screenW * dialogWidthRatio).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        btnStop.post { btnStop.requestFocus() }

        val appCtx = context.applicationContext
        scanScope.launch {
            val db = DatabaseHelper.getInstance(appCtx)
            val prefs = appCtx.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val playlistUrl = db.getAllPlaylists().firstOrNull { it.id == playlistId }?.urlOrPath ?: ""
            val isStalker = playlistUrl.startsWith("stalker://", ignoreCase = true)

            val rawList = if (!groupName.isNullOrBlank()) {
                db.getChannelsByGroup(playlistId, ContentType.LIVE, groupName)
            } else {
                db.getFilteredChannelsByType(appCtx, playlistId, ContentType.LIVE).take(250)
            }.filter { prefs.getBoolean("channel_visible_${playlistId}_${it.title}", true) }

            val total = rawList.size
            totalRef.set(total)
            if (total == 0) {
                withContext(Dispatchers.Main) {
                    if (!dialog.isShowing) return@withContext
                    txtSub.text = "Taranacak görünür canlı kanal bulunamadı."
                    progressBar.progress = 100
                    showFinalButtons()
                }
                return@launch
            }

            withContext(Dispatchers.Main) {
                if (!dialog.isShowing) return@withContext
                txtSub.text = "Taranıyor: 0/$total  •  Çalışmayan: 0"
            }

            val sem = Semaphore(6)
            val stalkerClient = if (isStalker) StalkerApiClient() else null
            val stalkerHeaders = if (isStalker) stalkerClient!!.getPlaybackHeaders(playlistUrl) else emptyMap()

            val jobs = mutableListOf<Job>()
            for (ch in rawList) {
                if (cancelled.get()) break
                val job = launch {
                    sem.withPermit {
                        if (cancelled.get()) return@withPermit
                        val ok = checkSingleStream(ch.streamUrl, isStalker, playlistUrl, stalkerClient, stalkerHeaders)
                        if (cancelled.get()) return@withPermit
                        val done = checked.incrementAndGet()
                        if (!ok) {
                            deadChannels.add(ch)
                            val dCnt = deadCount.incrementAndGet()
                            val cleanTitle = fixBrokenEncoding(TitleCleaner.clean(appCtx, ch.title))
                            val cleanGrp = fixBrokenEncoding(ch.groupTitle ?: "Genel")
                            withContext(Dispatchers.Main) {
                                if (!dialog.isShowing || cancelled.get()) return@withContext
                                deadListLayout.addView(TextView(context).apply {
                                    text = "- $cleanTitle  ($cleanGrp)"
                                    setTextColor(Color.parseColor("#FF6E6E"))
                                    textSize = 13f
                                    maxLines = 2
                                    ellipsize = TextUtils.TruncateAt.END
                                    setPadding(dp(8), dp(4), dp(8), dp(4))
                                })
                                progressBar.progress = (done * 100) / total
                                txtSub.text = "Taranıyor: $done/$total  •  Çalışmayan: $dCnt"
                            }
                        } else if (done % 3 == 0 || done == total) {
                            withContext(Dispatchers.Main) {
                                if (!dialog.isShowing || cancelled.get()) return@withContext
                                progressBar.progress = (done * 100) / total
                                txtSub.text = "Taranıyor: $done/$total  •  Çalışmayan: ${deadCount.get()}"
                            }
                        }
                    }
                }
                jobs.add(job)
            }
            jobs.forEach { try { it.join() } catch (_: Exception) {} }

            if (cancelled.get()) return@launch

            withContext(Dispatchers.Main) {
                if (!dialog.isShowing || cancelled.get()) return@withContext
                progressBar.progress = 100
                val finalDead = deadCount.get()
                txtSub.text = if (finalDead == 0) {
                    "Tarama tamamlandı ($total kanal): Tüm kanallar çalışıyor!"
                } else {
                    "Tarama tamamlandı (${checked.get()}/$total)  •  $finalDead çalışmayan kanal bulundu"
                }
                if (finalDead == 0) {
                    deadListLayout.addView(TextView(context).apply {
                        text = "Harika! Çalışmayan kanal tespit edilmedi."
                        setTextColor(Color.parseColor("#69F0AE"))
                        textSize = 14f
                        setPadding(dp(8), dp(14), dp(8), dp(14))
                    })
                }
                showFinalButtons()
            }
        }
    }

    private suspend fun checkSingleStream(
        rawUrl: String,
        isStalker: Boolean,
        playlistUrl: String,
        stalkerClient: StalkerApiClient?,
        stalkerHeaders: Map<String, String>
    ): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val targetUrl = if (isStalker && stalkerClient != null) {
            try {
                stalkerClient.resolvePlayableUrl(playlistUrl, trimmed, ContentType.LIVE).ifBlank { trimmed }
            } catch (_: Exception) {
                return false
            }
        } else trimmed

        if (!targetUrl.startsWith("http://", true) && !targetUrl.startsWith("https://", true)) {
            return false
        }

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3200
                readTimeout = 3200
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", stalkerHeaders["User-Agent"] ?: "IPTVSmartersPro")
                setRequestProperty("Range", "bytes=0-1024")
                setRequestProperty("Connection", "close")
                stalkerHeaders.forEach { (k, v) -> if (!k.equals("User-Agent", true)) setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            code in 200..399
        } catch (_: Exception) {
            false
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
