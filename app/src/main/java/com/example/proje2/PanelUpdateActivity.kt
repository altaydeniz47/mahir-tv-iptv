package com.example.proje2

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PanelUpdateActivity : AppCompatActivity() {

    companion object {
        // Kullanıcı bu ekrandan çıksa bile güncelleme arka planda kesintisiz devam eder
        private val backgroundUpdateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    private lateinit var txtUpdateTitle: TextView
    private lateinit var txtUpdateSubtitle: TextView
    private lateinit var txtPercentage: TextView
    private lateinit var progressBarUpdate: ProgressBar
    private lateinit var txtStatLive: TextView
    private lateinit var txtStatMovies: TextView
    private lateinit var txtStatSeries: TextView
    private lateinit var btnCloseUpdate: TextView

    private var themeFocusColorStr = "#00E5FF"

    private var playlistId: Long = -1L
    private var playlistName: String = ""
    private var isUpdateRunning: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        setContentView(R.layout.activity_panel_update)

        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        themeFocusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"

        val bgMode = prefs.getInt("app_bg_mode", 0)
        window.decorView.post {
            val rootLayout = findViewById<View>(android.R.id.content)?.rootView ?: window.decorView
            when (bgMode) {
                0 -> rootLayout.setBackgroundColor(Color.parseColor("#000000"))
                1 -> rootLayout.setBackgroundColor(Color.parseColor("#0A0E1A"))
                2 -> rootLayout.setBackgroundColor(Color.parseColor("#18191A"))
            }
        }

        playlistId = intent.getLongExtra("PLAYLIST_ID", -1L)
        playlistName = intent.getStringExtra("PLAYLIST_NAME") ?: "Panel"

        txtUpdateTitle = findViewById(R.id.txtUpdateTitle)
        txtUpdateSubtitle = findViewById(R.id.txtUpdateSubtitle)
        txtPercentage = findViewById(R.id.txtPercentage)
        progressBarUpdate = findViewById(R.id.progressBarUpdate)
        txtStatLive = findViewById(R.id.txtStatLive)
        txtStatMovies = findViewById(R.id.txtStatMovies)
        txtStatSeries = findViewById(R.id.txtStatSeries)
        btnCloseUpdate = findViewById(R.id.btnCloseUpdate)

        progressBarUpdate.progressDrawable?.setTint(Color.parseColor(themeFocusColorStr))

        val closeOrBackgroundAction = {
            if (isUpdateRunning) {
                Toast.makeText(
                    applicationContext,
                    "🔄 $playlistName arka planda güncellenmeye devam ediyor...",
                    Toast.LENGTH_SHORT
                ).show()
            }
            finish()
        }

        btnCloseUpdate.setOnClickListener { closeOrBackgroundAction() }
        setupFocusableButton(btnCloseUpdate) { closeOrBackgroundAction() }

        startRealPanelUpdateProcess()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (isUpdateRunning) {
            Toast.makeText(
                applicationContext,
                "🔄 $playlistName arka planda güncellenmeye devam ediyor...",
                Toast.LENGTH_SHORT
            ).show()
        }
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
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

    private fun applyFocusStyle(view: View, isHighlighted: Boolean) {
        val focusColor = try { Color.parseColor(themeFocusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        val bgShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f
        }

        if (view is TextView) {
            if (isHighlighted) {
                bgShape.setColor(focusColor)
                view.background = bgShape
                view.setTextColor(Color.parseColor("#121212"))
                view.setTypeface(null, android.graphics.Typeface.BOLD)
            } else {
                bgShape.setColor(Color.parseColor("#1E1E2F"))
                view.background = bgShape
                view.setTextColor(Color.WHITE)
                view.setTypeface(null, android.graphics.Typeface.NORMAL)
            }
        }
    }

    private fun setupFocusableButton(view: View, onClick: () -> Unit) {
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        view.isClickable = true

        applyFocusStyle(view, false)

        view.setOnFocusChangeListener { v, hasFocus -> applyFocusStyle(v, hasFocus) }
        view.setOnTouchListener { v, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> applyFocusStyle(v, true)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> applyFocusStyle(v, v.hasFocus())
            }
            false
        }
        view.setOnClickListener { onClick() }
        view.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN &&
                (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                onClick()
                true
            } else false
        }
    }

    private fun safeUiUpdate(block: () -> Unit) {
        if (!isFinishing && !isDestroyed) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    try { block() } catch (_: Exception) {}
                }
            }
        }
    }

    private fun startRealPanelUpdateProcess() {
        val appContext = applicationContext
        val targetPlId = playlistId
        val targetPlName = playlistName

        isUpdateRunning = true
        btnCloseUpdate.visibility = View.VISIBLE
        btnCloseUpdate.text = "⏳ Arka Planda Devam Et"
        btnCloseUpdate.requestFocus()

        DashboardActivity.setBackgroundSyncState(true, "Güncelleniyor: $targetPlName (%10)")

        backgroundUpdateScope.launch {
            try {
                val dbHelper = DatabaseHelper.getInstance(appContext)
                val playlist = dbHelper.getAllPlaylists().find { it.id == targetPlId }

                if (playlist == null) {
                    throw Exception("Panel veritabanında bulunamadı!")
                }

                safeUiUpdate {
                    txtUpdateTitle.text = "🔄 Panel Güncelleniyor"
                    txtUpdateTitle.setTextColor(Color.parseColor(themeFocusColorStr))
                    txtUpdateSubtitle.text = "Sunucuya bağlanılıyor... (Çıkarsanız arka planda devam eder)"
                    progressBarUpdate.isIndeterminate = false
                    progressBarUpdate.progress = 10
                    txtPercentage.text = "%10"
                }

                val urlToFetch = playlist.urlOrPath

                if (urlToFetch.isNullOrEmpty()) {
                    throw Exception("Panel sunucu bağlantı (URL) adresi eksik veya hatalı!")
                }

                val isStalker = playlist.type.equals("STALKER", ignoreCase = true) ||
                        urlToFetch.startsWith("stalker://", ignoreCase = true)

                val hasXtreamCreds = urlToFetch.contains("username=", ignoreCase = true) &&
                        urlToFetch.contains("password=", ignoreCase = true)
                val isXtream = !isStalker && (
                        playlist.type.equals("XTREAM", ignoreCase = true) ||
                                hasXtreamCreds ||
                                urlToFetch.contains("get.php", ignoreCase = true) ||
                                urlToFetch.contains("player_api.php", ignoreCase = true)
                        )

                var newChannels: List<Channel> = emptyList()

                if (isStalker) {
                    DashboardActivity.setBackgroundSyncState(true, "Stalker güncelleniyor (%30)...")
                    safeUiUpdate {
                        txtUpdateSubtitle.text = "Stalker portal kategorileri ve içerikleri paralel çekiliyor..."
                        progressBarUpdate.progress = 30
                        txtPercentage.text = "%30"
                    }

                    val stalkerClient = StalkerApiClient()
                    val stalkerChannels = stalkerClient.fetchChannelsWithCategories(
                        rawUrlOrCredential = urlToFetch,
                        playlistId = targetPlId
                    ) { pct, liveTotal ->
                        DashboardActivity.setBackgroundSyncState(true, "Güncelleniyor: $targetPlName (%$pct)")
                        safeUiUpdate {
                            progressBarUpdate.progress = pct
                            txtPercentage.text = "%$pct"
                            txtStatLive.text = "📺 Canlı TV: $liveTotal kanal"
                        }
                    }

                    if (stalkerChannels.isNotEmpty()) {
                        newChannels = stalkerChannels
                        val liveC = newChannels.count { it.contentType == ContentType.LIVE }
                        val movC = newChannels.count { it.contentType == ContentType.MOVIE }
                        val serC = newChannels.count { it.contentType == ContentType.SERIES }
                        safeUiUpdate {
                            progressBarUpdate.progress = 85
                            txtPercentage.text = "%85"
                            txtStatLive.text = "📺 Canlı TV: $liveC kanal"
                            txtStatMovies.text = "🎬 Filmler: $movC film"
                            txtStatSeries.text = "🍿 Diziler: $serC dizi"
                        }
                    } else {
                        val detail = stalkerClient.lastError.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                        throw Exception("Stalker portalından içerik alınamadı$detail.")
                    }
                } else if (isXtream) {
                    DashboardActivity.setBackgroundSyncState(true, "Xtream güncelleniyor (%35)...")
                    safeUiUpdate {
                        txtUpdateSubtitle.text = "Xtream API sunucusuna bağlanıldı, veriler paralel çekiliyor..."
                        progressBarUpdate.progress = 35
                        txtPercentage.text = "%35"
                    }

                    val xtreamChannels = XtreamApiClient().getDataFromXtream(urlToFetch)
                    if (xtreamChannels.isNotEmpty()) {
                        newChannels = xtreamChannels
                        val liveC = newChannels.count { it.contentType == ContentType.LIVE }
                        val movC = newChannels.count { it.contentType == ContentType.MOVIE }
                        val serC = newChannels.count { it.contentType == ContentType.SERIES }
                        safeUiUpdate {
                            progressBarUpdate.progress = 75
                            txtPercentage.text = "%75"
                            txtStatLive.text = "📺 Canlı TV: $liveC kanal"
                            txtStatMovies.text = "🎬 Filmler: $movC film"
                            txtStatSeries.text = "🍿 Diziler: $serC dizi"
                        }
                    } else {
                        safeUiUpdate {
                            txtUpdateSubtitle.text = "M3U listesi taranıyor..."
                        }
                        newChannels = M3uParser.parseFromUrl(urlToFetch) { percent, live, movie, series ->
                            DashboardActivity.setBackgroundSyncState(true, "Güncelleniyor: $targetPlName (%$percent)")
                            safeUiUpdate {
                                progressBarUpdate.progress = percent
                                txtPercentage.text = "%$percent"
                                txtStatLive.text = "📺 Canlı TV: $live kanal"
                                txtStatMovies.text = "🎬 Filmler: $movie film"
                                txtStatSeries.text = "🍿 Diziler: $series bölüm"
                            }
                        }
                    }
                } else {
                    safeUiUpdate {
                        txtUpdateSubtitle.text = "M3U Listesi indiriliyor ve taranıyor..."
                    }

                    newChannels = M3uParser.parseFromUrl(urlToFetch) { percent, live, movie, series ->
                        DashboardActivity.setBackgroundSyncState(true, "Güncelleniyor: $targetPlName (%$percent)")
                        safeUiUpdate {
                            progressBarUpdate.progress = percent
                            txtPercentage.text = "%$percent"
                            txtStatLive.text = "📺 Canlı TV: $live kanal"
                            txtStatMovies.text = "🎬 Filmler: $movie film"
                            txtStatSeries.text = "🍿 Diziler: $series bölüm"
                        }
                    }
                }

                if (newChannels.isEmpty()) {
                    throw Exception("Sunucu erişimi reddetti veya panelden boş liste döndü (403 / Engellendi).")
                }

                DashboardActivity.setBackgroundSyncState(true, "Kaydediliyor (%90)...")
                safeUiUpdate {
                    txtUpdateSubtitle.text = "Veriler veritabanına kaydediliyor..."
                    progressBarUpdate.progress = 90
                    txtPercentage.text = "%90"
                }

                dbHelper.insertChannels(targetPlId, newChannels)

                // Eski karışık özel grup sıralamasını sıfırla ki akıllı sıralama (TR Ulusal -> 4K/HEVC -> Pazartesi..Pazar) hemen devreye girsin
                appContext.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .edit()
                    .remove("custom_group_order_$targetPlId")
                    .apply()

                var liveCount = 0
                var movieCount = 0
                var seriesCount = 0
                for (ch in newChannels) {
                    when (ch.contentType) {
                        ContentType.LIVE -> liveCount++
                        ContentType.MOVIE -> movieCount++
                        ContentType.SERIES -> seriesCount++
                    }
                }

                MainActivity.clearMemoryCache()
                DashboardActivity.clearDashboardCache()
                DashboardActivity.setBackgroundSyncState(false)

                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        appContext,
                        "✅ $targetPlName güncellendi! (Canlı:$liveCount, Film:$movieCount, Dizi:$seriesCount)",
                        Toast.LENGTH_LONG
                    ).show()
                }

                safeUiUpdate {
                    progressBarUpdate.progress = 100
                    txtPercentage.text = "%100"

                    txtStatLive.text = "📺 Canlı TV: $liveCount (Güncel)"
                    txtStatMovies.text = "🎬 Filmler: $movieCount (Güncel)"
                    txtStatSeries.text = "🍿 Diziler: $seriesCount (Güncel)"

                    txtUpdateTitle.text = "✅ Güncelleme Başarılı!"
                    txtUpdateTitle.setTextColor(Color.parseColor("#4CAF50"))
                    txtUpdateSubtitle.text = "$targetPlName paneli sunucuyla tamamen eşitlendi."

                    isUpdateRunning = false
                    btnCloseUpdate.text = "✔ Kapat"
                    btnCloseUpdate.visibility = View.VISIBLE
                    btnCloseUpdate.requestFocus()
                }

            } catch (e: Exception) {
                e.printStackTrace()
                DashboardActivity.setBackgroundSyncState(false)
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, "❌ $targetPlName güncelleme hatası: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
                safeUiUpdate {
                    isUpdateRunning = false
                    txtUpdateTitle.text = "❌ Güncelleme Başarısız!"
                    txtUpdateTitle.setTextColor(Color.parseColor("#FF5252"))

                    val errorMsg = e.localizedMessage?.lowercase() ?: ""
                    if (errorMsg.contains("timeout") || errorMsg.contains("time out") || errorMsg.contains("timed out")) {
                        txtUpdateSubtitle.text = "Sunucu yanıt vermedi (Zaman Aşımı). İnternet bağlantınızı ve sunucuyu kontrol edin."
                    } else if (errorMsg.contains("engellendi") || errorMsg.contains("reddetti") || errorMsg.contains("401") || errorMsg.contains("403")) {
                        txtUpdateSubtitle.text = "Sunucu erişiminizi reddetti. Sunucu isteği engellemiş veya geçici olarak yanıt vermiyor olabilir."
                    } else {
                        txtUpdateSubtitle.text = "Hata oluştu: ${e.localizedMessage}"
                    }

                    txtStatLive.text = "📺 Canlı TV: Hata"
                    txtStatMovies.text = "🎬 Filmler: Hata"
                    txtStatSeries.text = "🍿 Diziler: Hata"

                    btnCloseUpdate.text = "✔ Kapat"
                    btnCloseUpdate.visibility = View.VISIBLE
                    btnCloseUpdate.requestFocus()
                }
            }
        }
    }
}