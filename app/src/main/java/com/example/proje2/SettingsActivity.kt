package com.example.proje2

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputType
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SettingsCategory(val id: Int, val title: String)
data class SettingRowItem(val key: String, val label: String, val onClick: (Int) -> Unit)

object UIHelper {
    fun getScaledSize(context: Context, baseSize: Float): Float {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        return when (prefs.getInt("global_font_size_index", 1)) {
            0 -> baseSize * 0.85f
            1 -> baseSize * 1.0f
            2 -> baseSize * 1.15f
            3 -> baseSize * 1.30f
            else -> baseSize
        }
    }
}

object TitleCleaner {
    fun clean(context: Context, title: String): String {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val isEnabled = prefs.getBoolean("clean_channel_prefixes", false)
        if (!isEnabled || title.isBlank()) return title
        var cleaned = title.trim()
        val bracketRegex = Regex("^(\\[[^\\]]+\\]|\\([^\\)]+\\)|\\[[^\\]]+\\])\\s*")
        cleaned = cleaned.replace(bracketRegex, "")
        val prefixRegex = Regex("^([A-Z]{2,3}|[A-ZÇĞİÖŞÜ]{2,3}|HD|FHD|4K|HEVC|VOD|IPTV)\\s*([\\:\\-\\|\\/•\\–\\—])\\s*", RegexOption.IGNORE_CASE)
        cleaned = cleaned.replace(prefixRegex, "").replace(prefixRegex, "")
        return cleaned.ifBlank { title }
    }
}

class SettingsActivity : BaseActivity() {

    private var layoutRightContainer: LinearLayout? = null
    private var recyclerCategories: RecyclerView? = null
    private lateinit var txtCategoryTitle: TextView
    private val expandedPanelIds = mutableSetOf<Long>()
    private var currentCategoryId: Int = 0
    private var pendingBackupFocusIndex: Int = 0
    private var pendingWallpaperFocusIndex: Int = 1
    private var pendingPanelEpgId: Long = -1L
    private var pendingPanelEpgName: String = ""
    private var pendingPanelEpgReturnCategory: Int = 5
    private var consumedBackFromRightPanel: Boolean = false
    private var hasCompletedInitialResume: Boolean = false
    private var lastRightFocusIndex: Int = -1
    private val categoryLoadHandler = Handler(Looper.getMainLooper())
    private var pendingCategoryLoad: Runnable? = null
    private val activityIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun lockLeftCategoryFocusBriefly(durationMs: Long = 350L) {
        (recyclerCategories?.adapter as? SettingsCategoryAdapter)?.suppressAutoFocusFor(durationMs)
    }

    private val panelUpdatePrefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && (key.startsWith("panel_last_updated_") || key.startsWith("panel_epg_last_updated_")) && currentCategoryId == 1) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed && currentCategoryId == 1) {
                    showPlaylistManagementUI()
                }
            }
        }
    }
    private lateinit var categories: List<SettingsCategory>

    private val createBackupDocLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) saveBackupToUri(uri, pendingBackupFocusIndex)
    }

    private val openBackupDocLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) restoreFromUri(uri, pendingBackupFocusIndex)
    }

    private val pickWallpaperLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) saveSelectedWallpaperFromUri(uri, pendingWallpaperFocusIndex)
    }

    private val pickWallpaperFallbackLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) saveSelectedWallpaperFromUri(uri, pendingWallpaperFocusIndex)
    }

    private val openPanelEpgFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && pendingPanelEpgId > 0L) {
            savePanelEpgFileFromUri(pendingPanelEpgId, pendingPanelEpgName, uri)
        }
    }

    private val openPanelEpgFallbackLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null && pendingPanelEpgId > 0L) {
            savePanelEpgFileFromUri(pendingPanelEpgId, pendingPanelEpgName, uri)
        }
    }

    private fun launchPanelEpgFilePicker(playlistId: Long, playlistName: String, returnCategory: Int) {
        pendingPanelEpgId = playlistId
        pendingPanelEpgName = playlistName
        pendingPanelEpgReturnCategory = returnCategory
        try {
            openPanelEpgFileLauncher.launch(arrayOf("text/xml", "application/xml", "application/gzip", "application/x-gzip", "*/*"))
        } catch (_: Exception) {
            try {
                openPanelEpgFallbackLauncher.launch("*/*")
            } catch (_: Exception) {
                Toast.makeText(this, "Bu cihazda dosya seçici bulunamadı.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun savePanelEpgFileFromUri(playlistId: Long, playlistName: String, uri: Uri) {
        Toast.makeText(this, "⏳ EPG dosyası '$playlistName' için kaydediliyor...", Toast.LENGTH_SHORT).show()
        activityIoScope.launch {
            try {
                val targetFile = File(filesDir, "epg_panel_${playlistId}.xml")
                contentResolver.openInputStream(uri)?.use { input ->
                    targetFile.outputStream().use { output ->
                        input.copyTo(output, 65536)
                    }
                } ?: throw Exception("Dosya okunamadı.")

                if (targetFile.length() <= 0L) {
                    targetFile.delete()
                    throw Exception("Seçilen EPG dosyası boş.")
                }

                val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                prefs.edit()
                    .putString("panel_epg_file_$playlistId", targetFile.absolutePath)
                    .remove("panel_epg_url_$playlistId")
                    .apply()
                XtreamApiClient.clearPanelEpgCache(playlistId)
                NotificationCenterManager.markPanelEpgUpdated(this@SettingsActivity, playlistId)

                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@SettingsActivity,
                        "✅ '$playlistName' için özel EPG dosyası yüklendi! (${(targetFile.length() / 1024L).coerceAtLeast(1L)} KB)",
                        Toast.LENGTH_LONG
                    ).show()
                    if (pendingPanelEpgReturnCategory == 1) {
                        showPlaylistManagementUI()
                    } else {
                        showEpgSettingsUI(2)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, "❌ EPG dosyası yüklenemedi: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun launchDeviceWallpaperPicker(restoreFocusIdx: Int) {
        pendingWallpaperFocusIndex = restoreFocusIdx
        try {
            pickWallpaperLauncher.launch(arrayOf("image/*"))
        } catch (_: Exception) {
            try {
                pickWallpaperFallbackLauncher.launch("image/*")
            } catch (_: Exception) {
                Toast.makeText(this, "Bu cihazda galeri/dosya seçici bulunamadı.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        categories = listOf(
            SettingsCategory(0, LangHelper.t(this, "cat_general")),
            SettingsCategory(1, LangHelper.t(this, "cat_playlists")),
            SettingsCategory(2, LangHelper.t(this, "cat_groups")),
            SettingsCategory(3, LangHelper.t(this, "cat_player")),
            SettingsCategory(8, LangHelper.t(this, "cat_remote")),
            SettingsCategory(4, LangHelper.t(this, "cat_appearance")),
            SettingsCategory(9, LangHelper.t(this, "cat_interface")),
            SettingsCategory(7, LangHelper.t(this, "cat_dashboard")),
            SettingsCategory(5, LangHelper.t(this, "cat_epg")),
            SettingsCategory(6, LangHelper.t(this, "cat_backup")),
            SettingsCategory(12, "🔔 Bildirimler"),
            SettingsCategory(11, "⚙️ Sistem"),
            SettingsCategory(10, LangHelper.t(this, "cat_about"))
        )

        refreshStorageSizesAsync()
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val lastCatId = prefs.getInt("last_settings_category", 0)
        currentCategoryId = lastCatId
        val lastFocusIdx = prefs.getInt("last_settings_focus_index", -1)
        prefs.edit().remove("last_settings_focus_index").apply()

        WallpaperThemeManager.applyBackground(this)
        val contentView = findViewById<ViewGroup>(android.R.id.content)

        txtCategoryTitle = findViewById(R.id.txtCategoryTitle)
        txtCategoryTitle.textSize = UIHelper.getScaledSize(this, 18f)

        recyclerCategories = findViewById(R.id.recyclerSettingsCategories)
        val isLightTheme = WallpaperThemeManager.isLightThemeActive(this)
        if (isLightTheme) {
            // Sol "Ayarlar" sütunu ve başlığını açık temaya uyarla
            var leftCol: ViewGroup? = recyclerCategories?.parent as? ViewGroup
            if (leftCol is FrameLayout && leftCol.parent is LinearLayout) {
                leftCol = leftCol.parent as? ViewGroup
            }
            leftCol?.let { col ->
                col.setBackgroundColor(Color.parseColor("#EBF1F5F9"))
                for (i in 0 until col.childCount) {
                    val child = col.getChildAt(i)
                    if (child is TextView) {
                        child.setTextColor(WallpaperThemeManager.getPrimaryTextColor(this))
                    }
                }
            }
        }
        layoutRightContainer = findViewById<LinearLayout>(R.id.layoutRightContainer)?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(if (isLightTheme) Color.parseColor("#D9F8FAFC") else Color.parseColor("#CC141926"))
                setStroke(3, if (isLightTheme) Color.parseColor("#440F172A") else Color.parseColor("#8094A3B8"))
            }
            setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12))
            clipChildren = false
            clipToPadding = false
        }

        findViewById<TextView>(R.id.btnNavHome)?.let {
            setupFocusableButton(it) {
                startActivity(Intent(this, DashboardActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                })
                finish()
            }
        }
        findViewById<TextView>(R.id.btnNavLive)?.let {
            it.text = "📺 ${LangHelper.t(this, "live_tv")}"
            setupFocusableButton(it) { navigateToMain("LIVE") }
        }
        findViewById<TextView>(R.id.btnNavMovies)?.let {
            it.text = "🎬 ${LangHelper.t(this, "movies")}"
            setupFocusableButton(it) { navigateToMain("MOVIE") }
        }
        findViewById<TextView>(R.id.btnNavSeries)?.let {
            it.text = "🍿 ${LangHelper.t(this, "series")}"
            setupFocusableButton(it) { navigateToMain("SERIES") }
        }

        val isRestoringRightPanel = lastFocusIdx != -1

        recyclerCategories?.itemAnimator = null
        recyclerCategories?.layoutManager = LinearLayoutManager(this)
        recyclerCategories?.adapter = SettingsCategoryAdapter(this, categories, lastCatId, isRestoringRightPanel) { selectedCategory ->
            currentCategoryId = selectedCategory.id
            prefs.edit().putInt("last_settings_category", selectedCategory.id).apply()
            txtCategoryTitle.text = selectedCategory.title.substringAfter(" ")
            // Hızlı gezinirken her kategoriyi tek tek yüklemeyelim: kullanıcı durunca yükle
            pendingCategoryLoad?.let { categoryLoadHandler.removeCallbacks(it) }
            val loadTask = Runnable {
                if (!isFinishing && !isDestroyed && currentCategoryId == selectedCategory.id) {
                    loadCategoryUI(selectedCategory.id, -1)
                }
            }
            pendingCategoryLoad = loadTask
            categoryLoadHandler.postDelayed(loadTask, 60L)
        }

        recyclerCategories?.let { attachRecyclerScrollIndicators(it) }

        recyclerCategories?.post {
            val targetPos = categories.indexOfFirst { it.id == lastCatId }.coerceAtLeast(0)
            (recyclerCategories?.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(targetPos, 100)
        }

        val initialCat = categories.find { it.id == lastCatId } ?: categories[0]
        txtCategoryTitle.text = initialCat.title.substringAfter(" ")
        loadCategoryUI(lastCatId, lastFocusIdx)

        val kidsActive = prefs.getBoolean("kids_mode_enabled", false)
        val masterPin = prefs.getString("parental_master_pin", "") ?: ""
        if (kidsActive && masterPin.isNotEmpty()) {
            contentView?.visibility = View.INVISIBLE
            showCustomInputDialog("🔒 Çocuk Modu PIN Koruması", "Ayarlara girmek için Ebeveyn PIN girin", "", true) { enteredPin ->
                if (enteredPin == masterPin) {
                    contentView?.visibility = View.VISIBLE
                } else {
                    Toast.makeText(this, "❌ Hatalı PIN! Ayarlar kilitli.", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(panelUpdatePrefListener)
        if (hasCompletedInitialResume && currentCategoryId == 1) {
            showPlaylistManagementUI()
        }
        hasCompletedInitialResume = true
    }

    override fun onPause() {
        super.onPause()
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(panelUpdatePrefListener)
    }

    override fun onDestroy() {
        super.onDestroy()
        categoryLoadHandler.removeCallbacksAndMessages(null)
        activityIoScope.cancel()
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun getThemeFocusColorInt(): Int {
        return WallpaperThemeManager.getEffectiveFocusColor(this)
    }

    private fun applyThemedDialogBg(view: View) {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val focusColor = getThemeFocusColorInt()
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E"))
            setStroke(strokeWidth, focusColor)
        }
    }

    private fun dialogSubTextColor(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#334155") else Color.LTGRAY

    private fun dialogMutedTextColor(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#475569") else Color.parseColor("#A5B0C2")

    private fun dialogPrimaryTextColor(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#0F172A") else Color.WHITE

    private fun dialogInputBgColor(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#FFFFFF") else Color.parseColor("#1E1E2F")

    private fun dialogRowIdleBgColor(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#FFFFFF") else Color.parseColor("#181B29")

    private fun dialogRowIdleTextColor(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")

    private fun sortItemsBySavedOrder(categoryKey: String, items: List<SettingRowItem>): List<SettingRowItem> {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val savedOrderStr = prefs.getString("settings_order_$categoryKey", "") ?: ""
        if (savedOrderStr.isBlank()) return items
        val savedKeys = savedOrderStr.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val itemMap = items.associateBy { it.key }
        val ordered = mutableListOf<SettingRowItem>()
        savedKeys.forEach { key -> itemMap[key]?.let { ordered.add(it) } }
        items.forEach { item -> if (ordered.none { it.key == item.key }) ordered.add(item) }
        return ordered
    }

    private fun getSettingHintNote(key: String): String = when (key) {
        // Genel Ayarlar
        "gen_lang" -> "Menü ve uyarıların dilini değiştirir."
        "gen_time" -> "Yayın akışı ve saat göstergelerinin 24 saat (21:30) veya 12 saat biçiminde görünmesini sağlar."
        "gen_parental" -> "Yetişkin (+18) kategorileri gizlemek ve ayarlara 4 haneli PIN kilidi koymak için kullanılır."
        "gen_kids" -> "Sadece çocuk/çizgi film içeriklerini gösterir, diğer kanalları ve ayarları PIN ile korur."
        "gen_intro_anim" -> "Uygulama açılırken kısa açılış videosunu oynatır ve arka planda ana sayfayı eksiksiz hazırlar."
        "gen_intro_sound" -> "Açılış videosunun sesini açar veya sessize alır."
        "gen_last_ch" -> "Uygulama açıldığında doğrudan en son izlediğiniz canlı kanalı başlatır."
        "gen_double_back" -> "Yanlışlıkla uygulamadan çıkmayı önlemek için Geri tuşuna iki kez basılmasını ister."
        "gen_profile" -> "Ana, Misafir veya Çocuk profili arasında hızlı geçiş yapar."

        // Sistem Ayarları
        "sys_dns" -> "Panel bağlantısında engelleme veya yavaşlık varsa Cloudflare (1.1.1.1) veya Google DNS seçin."
        "sys_timeout" -> "Sunucu yavaş yanıt veriyorsa bekleme süresini artırın. Dengeli (10 sn / 3 deneme) önerilir."
        "sys_ipv4" -> "Bazı modemlerde IPv6 kaynaklı yayın açılmama ve donma sorunlarını giderir. Sorun varsa açın."
        "sys_lite_mode" -> "Eski veya düşük RAM'li TV'lerde animasyonları ve ağır efektleri kapatarak menüyü hızlandırır."
        "sys_storage_info" -> "Afiş, EPG ve veritabanının cihazınızda ne kadar yer kapladığını gösterir."
        "sys_auto_cache" -> "Biriken geçici afiş ve önbellek dosyalarını otomatik temizleyerek cihazı rahatlatır."
        "sys_device_mode" -> "Kumanda veya dokunmatik ekran düzenini seçer. 'Otomatik Algıla' çoğu cihaz için idealdir."
        "sys_afr" -> "TV yenileme hızını yayının orijinal kare hızına (24/50/60 Hz) eşitler. Spor ve sinemada akıcılık sağlar; geçişte kısa kararma yapabilir."
        "sys_boot" -> "Android TV açıldığında uygulamanın otomatik olarak başlamasını sağlar."
        "sys_screen_on" -> "Yayın izlerken TV ekran koruyucusunun devreye girmesini engeller. Açık kalması önerilir."
        "sys_auto_update" -> "Yeni uygulama sürümü çıktığında otomatik kontrol eder."
        "sys_ota_repo" -> "GitHub Releases üzerinden tek tıkla güncelleme için depo adresini girin (ör: kullaniciadi/proje2)."
        "sys_ota_check_now" -> "GitHub üzerinde yeni sürüm (APK) olup olmadığını hemen kontrol eder ve kurar."
        "sys_crash_log" -> "Uygulama beklenmedik şekilde kapanırsa son hata kaydını incelemenizi sağlar."
        "sys_inactivity" -> "Kumandaya uzun süre basılmazsa uygulamayı otomatik kapatarak TV'nin boşuna açık kalmasını önler."
        "sys_mobile_warn" -> "Telefonunuzda Wi-Fi yerine mobil veri (4G/5G) kullanırken kota uyarısı verir."
        "sys_cache" -> "Afiş ve geçici dosyaları temizler; kayıtlı panelleriniz ve favorileriniz silinmez."
        "sys_reset" -> "Tüm görünüm ve oynatıcı ayarlarını fabrika değerlerine döndürür; panelleriniz korunur."
        "gen_reset" -> "Genel sekmesindeki dil, saat, açılış animasyonu ve çıkış onayını varsayılana döndürür."
        "rem_reset" -> "Tüm kumanda kısa, uzun ve renkli tuş atamalarını varsayılan değerlere döndürür."
        "epg_reset" -> "EPG güncelleme aralığı, arşiv günleri ve zaman çizelgesi ayarlarını varsayılana döndürür."
        "pl_osd_timeout" -> "Kanal değiştirince ekranda beliren kanal bilgi çubuğunun kapanma süresini ayarlar."
        "pl_reset" -> "Oynatıcı, altyazı, OSD ve sarma ayarlarını varsayılana döndürür."
        "app_reset" -> "Tema modu, duvar kağıdı, odak rengi ve çerçeve kalınlığını varsayılana döndürür."
        "ui_reset" -> "Yazı boyutu, sütun düzeni, logo ve başlangıç ekranı ayarlarını varsayılana döndürür."

        // Bildirimler
        "notif_match_min" -> "Hatırlatıcı kurduğunuz maçlar başlamadan kaç dakika önce uyarı verileceğini belirler."
        "notif_series_ep" -> "Takip ettiğiniz dizilere yeni bölüm eklendiğinde bildirim gösterir."
        "notif_panel_expiry" -> "IPTV panelinizin abonelik süresi dolmadan önce size hatırlatma yapar."
        "notif_sound" -> "Uygulama içi hatırlatma ve uyarı bildirimlerinin sesini açar veya kapatır."

        // Kumanda Ayarları
        "rem_invert" -> "Canlı TV'de Yukarı/Aşağı tuşlarının kanal değiştirme yönünü alışkanlığınıza göre ters çevirir."
        "rem_ok" -> "Tam ekranda OK tuşuna kısa basınca hangi menünün açılacağını belirler."
        "rem_right" -> "Tam ekranda Sağ yön tuşuna kısa basınca çalışacak kısayolu seçer."
        "rem_left" -> "Tam ekranda Sol yön tuşuna kısa basınca çalışacak kısayolu seçer."
        "rem_long_up" -> "Tam ekranda Yukarı tuşuna uzun basınca çalışacak kısayolu atar."
        "rem_long_down" -> "Tam ekranda Aşağı tuşuna uzun basınca çalışacak kısayolu atar."
        "rem_long_right" -> "Tam ekranda Sağ tuşuna uzun basınca çalışacak kısayolu atar."
        "rem_long_left" -> "Tam ekranda Sol tuşuna uzun basınca çalışacak kısayolu atar."
        "rem_color_red" -> "TV kumandasındaki Kırmızı tuşa özel kısayol atar."
        "rem_color_green" -> "TV kumandasındaki Yeşil tuşa özel kısayol atar."
        "rem_color_yellow" -> "TV kumandasındaki Sarı tuşa özel kısayol atar."
        "rem_color_blue" -> "TV kumandasındaki Mavi tuşa özel kısayol atar."
        "rem_long_ms" -> "Uzun basma hareketinin ne kadar sürede algılanacağını ayarlar. 800 ms önerilir."

        // Yedekleme
        "bkp_downloads" -> "Tüm panellerinizi ve ayarlarınızı cihazın İndirilenler (Download) klasörüne tek dosyada yedekler."
        "bkp_custom_save" -> "Yedek dosyasını USB bellek, Google Drive veya seçtiğiniz özel bir klasöre kaydeder."
        "bkp_custom_restore" -> "Daha önce aldığınız yedek dosyasını seçerek tüm ayarları ve panelleri geri yükler."
        "bkp_cloud" -> "Yandex Disk veya Nextcloud (WebDAV) üzerinden cihazlar arası yedek senkronizasyonu yapar."
        "bkp_quick_restore" -> "Uygulama içinde kayıtlı son yedeklerden tek tıkla geri dönüş yapar."

        // EPG Ayarları
        "epg_enabled" -> "Canlı kanallarda yayın akışını (şu an ne var / sonra ne var) açar veya kapatır."
        "epg_interval" -> "Yayın akışının ne sıklıkla güncelleneceğini belirler. Günlük veya 2 saatte bir önerilir."
        "epg_per_panel" -> "Her panel için ayrı EPG linki, yerel XML dosyası veya saat kaydırması ayarlamanızı sağlar."
        "epg_url" -> "Panelin kendi EPG'si yoksa tüm paneller için ortak XMLTV adresi tanımlayabilirsiniz."
        "epg_past_days" -> "Arşiv (Catch-Up) destekli kanallarda geriye dönük kaç günlük akışın tutulacağını belirler."
        "epg_future_days" -> "Yayın akışının ileriye dönük kaç gün gösterileceğini ayarlar. 2 gün hızlı ve yeterlidir."
        "epg_update_startup" -> "Uygulama her açıldığında EPG'yi yeniler. Açılışı hızlandırmak için kapalı kalması önerilir."
        "epg_smart_match" -> "Kanal isimleri birebir tutmasa bile akıllı eşleştirme ile doğru yayın akışını bulur."
        "epg_timeline_scale" -> "Tam ekran TV Rehberinde ekranda aynı anda kaç saatlik yayın çizelgesi görüneceğini seçer."
        "epg_progress_style" -> "Programın ne kadarının geçtiğini gösteren ilerleme çubuğunun kalınlığını ayarlar."
        "epg_archive_badge" -> "Geriye dönük izlenebilen (Catch-Up) kanalların yanında arşiv simgesi gösterir."
        "epg_catchup_margin" -> "Arşivden program izlerken başını kaçırmamak için yayını birkaç dakika erken başlatır."
        "epg_clear" -> "EPG bozulursa veya saatler şaşarsa önbelleği sıfırlayıp temiz akış çeker."

        // Ana Sayfa (Dashboard)
        "dash_order" -> "Ana sayfadaki satırların (Favoriler, Son İzlenenler, Uygulamalar vb.) sırasını ve görünürlüğünü düzenler."
        "dash_apps" -> "Ana sayfada görünmesini istediğiniz yüklü Android uygulamalarını seçmenizi sağlar."
        "dash_section_frames" -> "Ana sayfa satırlarının etrafındaki çerçeve kutularını açar veya kapatır."
        "dash_section_frame_color" -> "Ana sayfa satır çerçevelerinin tonunu belirler."
        "dash_info_bar" -> "Ana sayfanın üst kısmındaki saat ve bilgi çubuğunu gösterir veya gizler."
        "dash_clear_live" -> "Ana sayfadaki son izlenen canlı kanallar geçmişini temizler."
        "dash_clear_vod" -> "Yarıda kalan film ve dizi devam etme kayıtlarını temizler."
        "dash_reset" -> "Ana sayfa sıralamasını ve görünürlüğünü ilk haline döndürür."

        // Oynatıcı Ayarları
        "pl_advanced" -> "Tampon bellek (buffer), kanal geçiş animasyonları, çözünürlük sınırı ve yedek kanal ayarlarına girer."
        "pl_seek" -> "Film ve dizilerde Sağ/Sol tuşlarıyla ileri-geri sarma adımını belirler. 10 saniye idealdir."
        "pl_ua" -> "Bazı paneller özel oynatıcı kimliği ister; yayın açılmıyorsa 'IPTV Smarters Pro' veya 'VLC' deneyin."
        "pl_vod_pref" -> "Film ve dizilerin doğrudan dahili oynatıcıda mı yoksa harici oynatıcıda (VLC/MX) mı açılacağını seçer."
        "pl_ctrl_timeout" -> "Film ve dizilerde alt kontrol çubuğunun kaç saniye sonra gizleneceğini belirler."
        "pl_osd_pos" -> "Canlı TV'de kanal bilgi çubuğunun ekranın altında mı üstünde mi görüneceğini seçer."
        "pl_multiview" -> "Aynı anda birden fazla kanalı izlerken ekranın kaça bölüneceğini belirler."
        "pl_sub_size" -> "Film ve dizilerdeki altyazıların büyüklüğünü ayarlar."
        "pl_sub_color" -> "Altyazı metin rengini seçer. Sarı ve Beyaz en rahat okunan renklerdir."
        "pl_engine" -> "ExoPlayer en hızlı ve stabil motordur. Ses/görüntü sorunu olan yayınlarda VLC denenebilir."
        "pl_hw" -> "Donanım (GPU) çözme en akıcı ve serin çalışandır. Görüntü yeşil/bozuk çıkarsa 'Yazılım' seçin."
        "pl_resume" -> "Yarım kalan film ve dizilerin kaldığı dakikadan otomatik devam etmesini sağlar."
        "pl_autonext" -> "Bir yayın sona erdiğinde sıradaki kanala veya bölüme otomatik geçer."
        "pl_aspect" -> "Orijinal oran için 'Sığdır', siyah kenarları kaldırmak için 'Ekranı Doldur' seçin."
        "pl_osd_bitrate" -> "Yayın bilgi çubuğunda anlık internet hızını (Mbps) gösterir; donma kaynağını anlamanıza yardımcı olur."

        // Görünüm
        "app_light_dark" -> "Tek tıkla Karanlık (Gece) ve Açık (Gündüz Ferah) tema arasında geçiş yapar."
        "app_theme_preset" -> "Tek tıkla uyumlu arka plan, odak rengi ve duvar kağıdı paketi uygular."
        "app_wallpaper" -> "Arka plan için hazır sinematik desenlerden veya kendi fotoğrafınızdan seçim yapar."
        "app_wallpaper_custom" -> "Cihaz galerisinden veya USB bellekten kendi duvar kağıdınızı yükler."
        "app_wallpaper_dim" -> "Duvar kağıdını koyulaştırarak menü yazılarının daha net okunmasını sağlar."
        "app_bg" -> "Duvar kağıdı kapalıyken kullanılacak düz arka plan rengini seçer. OLED TV'lerde Saf Siyah önerilir."
        "app_theme" -> "Kumanda ile seçili olan butonların vurgu ve parlama rengini belirler."
        "app_border" -> "Seçili öğenin etrafındaki odak çerçevesinin kalınlığını ayarlar."
        "app_alpha" -> "Menü panellerinin arka plan saydamlığını belirler."
        "app_auto_night" -> "Akşam 22:00 ile sabah 07:00 arasında canlı yayın parlaklığını otomatik kısar ve sıcak göz koruma tonunu açar."

        // Arayüz
        "ui_live_shortcuts" -> "Canlı TV'de sağ alt kutuda görünecek hızlı kısayol butonlarını seçer ve sıralar."
        "ui_live_preview_mode" -> "Canlı TV listesinde gezinirken mini oynatıcının otomatik mi yoksa OK tuşuna basınca mı başlayacağını seçer."
        "ui_live_preview_delay" -> "Kanal listesinde gezinirken mini oynatıcının kaç milisaniye bekleyip başlayacağını ayarlar."
        "ui_font" -> "Uygulama genelindeki yazı büyüklüğünü TV izleme mesafenize göre ayarlar."
        "ui_density" -> "'Sadece İsim' ekrana daha çok kanal sığdırır, 'Detaylı' ise kanal yanında 4K/FHD/HD etiketi gösterir."
        "ui_channel_numbers" -> "Canlı TV kanal listesinde her kanalın başında sıra numarası (1., 2., 3.) gösterir."
        "ui_grid" -> "Film ve dizi ekranında yan yana kaç afiş görüneceğini belirler. TV'ler için 5 sütun idealdir."
        "ui_logo" -> "Kanal logolarını büyütür, küçültür veya tamamen gizleyerek listeyi sadeleştirir."
        "ui_cleaner" -> "Kanal adlarındaki 'TR:', 'FHD |', '[HD]' gibi gereksiz ön ekleri otomatik temizler."
        "ui_startup" -> "Uygulama açıldığında hangi ekranın doğrudan karşınıza geleceğini seçer."
        "ui_osd_timeout" -> "Kanal değiştirince ekranda beliren kanal bilgi çubuğunun kapanma süresini ayarlar."

        // Hakkında
        "about_version" -> "Uygulama sürümü, derleme numarası ve cihaz donanım bilgilerini gösterir."
        "about_legal" -> "Uygulamanın yalnızca medya oynatıcı olduğuna dair yasal sorumluluk reddi metni."
        "about_privacy" -> "Verilerinizin yalnızca cihazınızda saklandığına dair gizlilik politikası."
        "about_changelog" -> "Son güncellemede eklenen yeni özellikler ve iyileştirmeler."
        "about_contact" -> "Öneri, destek ve hata bildirimi bilgileri."
        "about_licenses" -> "Uygulamada kullanılan açık kaynak kütüphanelerin lisans bilgileri."

        else -> ""
    }

    private fun renderReorderableSettingsList(
        categoryKey: String,
        items: List<SettingRowItem>,
        restoreIndex: Int,
        footerView: View? = null,
        reload: (Int) -> Unit
    ) {
        val container = layoutRightContainer ?: return
        lockLeftCategoryFocusBriefly(450L)
        if (restoreIndex >= 0) lastRightFocusIndex = restoreIndex
        container.removeAllViews()
        val innerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 28)
        }

        val orderedItems = sortItemsBySavedOrder(categoryKey, items)
        val focusColor = getThemeFocusColorInt()

        val topToolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 20 }
        }
        val btnSearchSettings = TextView(this).apply {
            text = "🔍 Ayarlarda Ara"
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f)
            setTextColor(focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(20, 18, 20, 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 10 }
            setupFocusableButton(this) {
                showQuickSettingsSearchDialog()
            }
        }
        val btnReorder = TextView(this).apply {
            text = "↕️ Bu Sayfayı Sırala"
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f)
            setTextColor(focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(20, 18, 20, 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 10 }
            setupFocusableButton(this) {
                showSettingsOrderDialog(categoryKey, orderedItems) {
                    reload(0)
                }
            }
        }
        topToolsRow.addView(btnSearchSettings)
        topToolsRow.addView(btnReorder)
        innerContainer.addView(topToolsRow)

        fun buildColorDotDrawable(colorHex: String): GradientDrawable {
            val sizePx = dpToPx(16)
            return GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(colorHex))
                setStroke(dpToPx(1).coerceAtLeast(1), Color.WHITE)
                setBounds(0, 0, sizePx, sizePx)
            }
        }

        orderedItems.forEachIndexed { index, item ->
            val hintNote = getSettingHintNote(item.key)
            val btn = TextView(this).apply {
                if (hintNote.isNotEmpty()) {
                    val ssb = android.text.SpannableStringBuilder(item.label)
                    ssb.append("\n")
                    val start = ssb.length
                    ssb.append(hintNote)
                    ssb.setSpan(
                        android.text.style.RelativeSizeSpan(0.76f),
                        start, ssb.length,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    ssb.setSpan(
                        android.text.style.ForegroundColorSpan(WallpaperThemeManager.getMutedTextColor(this@SettingsActivity)),
                        start, ssb.length,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    text = ssb
                    setLineSpacing(5f, 1.05f)
                } else {
                    text = item.label
                }
                textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(28, 22, 28, 22)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 16 }
                val dotHex = when (item.key) {
                    "rem_color_red" -> "#FF3B30"
                    "rem_color_green" -> "#00E676"
                    "rem_color_yellow" -> "#FFD600"
                    "rem_color_blue" -> "#2979FF"
                    else -> null
                }
                if (dotHex != null) {
                    val dot = buildColorDotDrawable(dotHex)
                    setCompoundDrawables(dot, null, null, null)
                    compoundDrawablePadding = dpToPx(12)
                }
                setupFocusableButton(this) {
                    lastRightFocusIndex = index
                    item.onClick(index)
                }
            }
            innerContainer.addView(btn)
            if (index == restoreIndex) {
                btn.post {
                    if (!isFinishing && !isDestroyed) btn.requestFocus()
                }
            }
        }

        if (footerView != null) {
            innerContainer.addView(footerView)
        }

        container.addView(wrapWithScrollIndicators(innerContainer))
    }

    private fun showSettingsOrderDialog(
        categoryKey: String,
        currentItems: List<SettingRowItem>,
        onOrderChanged: () -> Unit
    ) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = getThemeFocusColorInt()
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        val orderList = currentItems.toMutableList()
        var selectedPos = 0

        val rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(36, 32, 36, 32)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(if (WallpaperThemeManager.isLightThemeActive(this@SettingsActivity)) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E"))
                setStroke(strokeWidth, focusColor)
            }
        }

        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.5f).apply { marginEnd = 24 }
        }
        leftCol.addView(TextView(this).apply {
            text = "↕️ Ayar Sıralaması"
            setTextColor(focusColor)
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 17f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(4, 0, 0, 18)
        })

        val listScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.56).toInt()
            )
            clipChildren = true
            clipToPadding = true
        }
        val itemsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listScroll.addView(itemsContainer)
        leftCol.addView(listScroll)

        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
        }
        rightCol.addView(TextView(this).apply {
            text = "🛠️ İşlemler"
            setTextColor(focusColor)
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 17f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(4, 0, 0, 18)
        })

        val dialog = AlertDialog.Builder(this).setView(rootContainer).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun saveCurrentOrder() {
            prefs.edit().putString("settings_order_$categoryKey", orderList.joinToString(",") { it.key }).apply()
        }

        val rowViews = mutableListOf<TextView>()
        fun updateAllRowVisuals() {
            rowViews.forEachIndexed { idx, tv ->
                val isFocused = tv.hasFocus()
                val isSelected = (idx == selectedPos)
                when {
                    isFocused -> {
                        tv.background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                Color.argb(165, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                                Color.argb(45, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                            )
                        ).apply {
                            cornerRadius = 14f
                            setStroke(strokeWidth, if (WallpaperThemeManager.isLightThemeActive(this@SettingsActivity)) focusColor else Color.WHITE)
                        }
                        tv.setTextColor(dialogPrimaryTextColor())
                        tv.setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    isSelected -> {
                        tv.background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                Color.argb(75, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                                Color.argb(20, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                            )
                        ).apply {
                            cornerRadius = 14f
                            setStroke(3, focusColor)
                        }
                        tv.setTextColor(dialogPrimaryTextColor())
                        tv.setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    else -> {
                        tv.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 14f
                            setColor(dialogRowIdleBgColor())
                            setStroke(2, Color.argb(70, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
                        }
                        tv.setTextColor(dialogRowIdleTextColor())
                        tv.setTypeface(null, android.graphics.Typeface.NORMAL)
                    }
                }
            }
        }

        fun renderList(requestFocusOnSelected: Boolean = false) {
            itemsContainer.removeAllViews()
            rowViews.clear()
            orderList.forEachIndexed { index, item ->
                val shortLabel = item.label.substringBefore(":").trim()
                val itemView = TextView(this).apply {
                    text = "${index + 1}.  $shortLabel"
                    textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f)
                    setPadding(24, 20, 24, 20)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 10 }
                    isFocusable = true
                    isFocusableInTouchMode = false
                    isClickable = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                }
                rowViews.add(itemView)
                val selectAction = {
                    selectedPos = index
                    updateAllRowVisuals()
                }
                itemView.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) selectedPos = index
                    updateAllRowVisuals()
                }
                itemView.setOnClickListener { selectAction() }
                itemView.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        selectAction(); true
                    } else false
                }
                itemsContainer.addView(itemView)
                if (requestFocusOnSelected && index == selectedPos) {
                    itemView.post { itemView.requestFocus() }
                }
            }
            updateAllRowVisuals()
        }

        fun createActionBtn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
            setPadding(24, 22, 24, 22)
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
            setupFocusableButton(this) { onClick() }
        }

        rightCol.addView(createActionBtn("▲  Yukarı Taşı") {
            if (selectedPos > 0) {
                val moved = orderList.removeAt(selectedPos)
                selectedPos -= 1
                orderList.add(selectedPos, moved)
                saveCurrentOrder()
                renderList(false)
            }
        })

        rightCol.addView(createActionBtn("▼  Aşağı Taşı") {
            if (selectedPos < orderList.lastIndex) {
                val moved = orderList.removeAt(selectedPos)
                selectedPos += 1
                orderList.add(selectedPos, moved)
                saveCurrentOrder()
                renderList(false)
            }
        })

        rightCol.addView(createActionBtn("🔄 Varsayılan Sıra") {
            prefs.edit().remove("settings_order_$categoryKey").apply()
            Toast.makeText(this, "✅ Varsayılan sıraya döndürüldü", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
            onOrderChanged()
        })

        rightCol.addView(createActionBtn("✔️  Kaydet ve Kapat") {
            saveCurrentOrder()
            dialog.dismiss()
            onOrderChanged()
        })

        rootContainer.addView(leftCol)
        rootContainer.addView(rightCol)
        renderList(true)
        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.80).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun createScrollArrowIndicator(symbol: String, gravityMode: Int, focusColor: Int): TextView {
        return TextView(this).apply {
            text = symbol
            textSize = 13f
            setTextColor(focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dpToPx(14), dpToPx(2), dpToPx(14), dpToPx(2))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(Color.parseColor("#D90D101A"))
                setStroke(1, Color.argb(140, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                gravityMode
            ).apply {
                val m = dpToPx(4)
                setMargins(m, m, m, m)
            }
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            elevation = 8f
        }
    }

    private fun attachRecyclerScrollIndicators(rv: RecyclerView) {
        try {
            val parent = rv.parent as? ViewGroup ?: return
            val index = parent.indexOfChild(rv)
            if (index < 0) return

            val focusColor = getThemeFocusColorInt()
            val originalLp = rv.layoutParams

            val wrapper = FrameLayout(this).apply {
                id = View.generateViewId()
                layoutParams = originalLp
            }

            parent.removeViewAt(index)
            rv.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            wrapper.addView(rv)

            val upArrow = createScrollArrowIndicator("▲", Gravity.TOP or Gravity.CENTER_HORIZONTAL, focusColor)
            val downArrow = createScrollArrowIndicator("▼", Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, focusColor)
            wrapper.addView(upArrow)
            wrapper.addView(downArrow)

            parent.addView(wrapper, index)

            fun updateArrows() {
                rv.post {
                    if (!isFinishing && !isDestroyed) {
                        upArrow.visibility = if (rv.canScrollVertically(-1)) View.VISIBLE else View.GONE
                        downArrow.visibility = if (rv.canScrollVertically(1)) View.VISIBLE else View.GONE
                    }
                }
            }

            rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    updateArrows()
                }
            })
            rv.postDelayed({ updateArrows() }, 250)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun wrapWithScrollIndicators(innerContainer: LinearLayout): FrameLayout {
        val focusColor = getThemeFocusColorInt()
        val wrapper = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val scrollView = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        scrollView.addView(innerContainer)
        wrapper.addView(scrollView)

        val upArrow = createScrollArrowIndicator("▲", Gravity.TOP or Gravity.CENTER_HORIZONTAL, focusColor)
        val downArrow = createScrollArrowIndicator("▼", Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, focusColor)
        wrapper.addView(upArrow)
        wrapper.addView(downArrow)

        fun updateArrows() {
            scrollView.post {
                if (!isFinishing && !isDestroyed) {
                    upArrow.visibility = if (scrollView.canScrollVertically(-1)) View.VISIBLE else View.GONE
                    downArrow.visibility = if (scrollView.canScrollVertically(1)) View.VISIBLE else View.GONE
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            scrollView.setOnScrollChangeListener { _, _, _, _, _ -> updateArrows() }
        }
        scrollView.postDelayed({ updateArrows() }, 200)

        return wrapper
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && consumedBackFromRightPanel) {
            consumedBackFromRightPanel = false
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            val focusedView = currentFocus
            val rightContainer = layoutRightContainer
            if (focusedView != null && rightContainer != null && isDescendantOf(focusedView, rightContainer)) {
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    // Liste bittiğinde odak sağ panelin dışına kaçmasın, son öğede kalsın
                    val nextFocus = focusedView.focusSearch(View.FOCUS_DOWN)
                    if (nextFocus == null || !isDescendantOf(nextFocus, rightContainer)) {
                        return true
                    }
                }
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                        consumedBackFromRightPanel = true
                    }
                    if (focusActiveSettingsCategory()) return true
                }
            }
        }
        // Basılı tutma (tuş tekrarı) koruması:
        //  - OK / renkli tuşlar basılı tutulunca aynı ayar tekrar tekrar tetiklenmesin
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_PROG_GREEN,
                KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_PROG_BLUE -> return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // Ayarlar ekranı Picture-in-Picture desteklemiyor (Manifest'te yok). Herhangi bir kısayol
    // PiP isterse IllegalStateException ile çökmek yerine sessizce yok sayılır.
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun enterPictureInPictureMode() { /* desteklenmiyor */ }

    override fun enterPictureInPictureMode(params: android.app.PictureInPictureParams): Boolean = false

    private fun isDescendantOf(child: View?, parent: View): Boolean {
        var current = child
        while (current != null) {
            if (current == parent) return true
            current = current.parent as? View
        }
        return false
    }

    private fun focusActiveSettingsCategory(): Boolean {
        val rv = recyclerCategories ?: return false
        val targetPos = categories.indexOfFirst { it.id == currentCategoryId }.coerceAtLeast(0)
        val catAdapter = rv.adapter as? SettingsCategoryAdapter
        catAdapter?.suppressAutoFocusFor(350L)
        catAdapter?.setSelectedPositionSilently(targetPos)
        (rv.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(targetPos, dpToPx(80))
            ?: rv.scrollToPosition(targetPos)
        val existingView = rv.layoutManager?.findViewByPosition(targetPos)
            ?: rv.findViewHolderForAdapterPosition(targetPos)?.itemView
        if (existingView != null) {
            existingView.requestFocus()
        } else {
            rv.post {
                val v = rv.layoutManager?.findViewByPosition(targetPos)
                    ?: rv.findViewHolderForAdapterPosition(targetPos)?.itemView
                v?.requestFocus() ?: rv.requestFocus()
            }
        }
        return true
    }

    private fun loadCategoryUI(categoryId: Int, focusIndex: Int = -1) {
        when (categoryId) {
            0 -> showGeneralSettingsUI(focusIndex)
            1 -> showPlaylistManagementUI()
            2 -> showGroupManagementUI()
            3 -> showPlayerSettingsUI(focusIndex)
            4 -> showAppearanceUI(focusIndex)
            5 -> showEpgSettingsUI(focusIndex)
            6 -> showBackupSettingsUI(focusIndex)
            7 -> showDashboardSettingsUI(focusIndex)
            8 -> showRemoteControlSettingsUI(focusIndex)
            9 -> showInterfaceSettingsUI(focusIndex)
            10 -> showAboutSettingsUI(focusIndex)
            11 -> showSystemSettingsUI(focusIndex)
            12 -> showNotificationSettingsUI(focusIndex)
            else -> showGeneralUIMessage("Bu ayar menüsü yapım aşamasında.")
        }
    }

    private fun showGeneralSettingsUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val items = mutableListOf<SettingRowItem>()

        val currentLang = LangHelper.getCurrentLanguage(this)
        val langLabels = LangHelper.supportedLanguages.map { it.displayName }.toTypedArray()
        val currentLangIdx = LangHelper.supportedLanguages.indexOfFirst { it.code == currentLang.code }.coerceAtLeast(0)
        items.add(SettingRowItem("gen_lang", "🌍 Uygulama Dili: ${currentLang.displayName}") { idx ->
            showSelectionDialog("🌍 Uygulama Dili", langLabels, currentLangIdx, idx) { sel ->
                val chosen = LangHelper.supportedLanguages[sel]
                LangHelper.setLanguage(this, chosen.code)
                prefs.edit().putInt("last_settings_category", 0).putInt("last_settings_focus_index", idx).apply()
                Toast.makeText(this, "✅ Dil güncellendi: ${chosen.displayName}", Toast.LENGTH_SHORT).show()
                recreate()
            }
        })

        val timeFmtTitles = arrayOf("24 Saat (Örn: 21:30)", "12 Saat (Örn: 09:30 PM)")
        val timeFmtIdx = prefs.getInt("time_format_mode", 0).coerceIn(0, 1)
        items.add(SettingRowItem("gen_time", "🕒 Saat Formatı: ${timeFmtTitles[timeFmtIdx]}") { idx ->
            showSelectionDialog("🕒 Saat Formatı", timeFmtTitles, timeFmtIdx, idx) { sel ->
                prefs.edit().putInt("time_format_mode", sel).apply()
                showGeneralSettingsUI(idx)
            }
        })

        val masterPin = prefs.getString("parental_master_pin", "") ?: ""
        val adultHidden = prefs.getBoolean("parental_hide_adult", true)
        val parentalSummary = when {
            masterPin.isNotEmpty() && adultHidden -> "Aktif (+18 Gizli)"
            masterPin.isNotEmpty() -> "PIN Ayarlı"
            adultHidden -> "+18 Gizli (Varsayılan)"
            else -> "Kapalı"
        }
        items.add(SettingRowItem("gen_parental", "🔐 Genel Ebeveyn Kontrolü: $parentalSummary") { idx ->
            showParentalControlDialog(idx)
        })

        val kidsEnabled = prefs.getBoolean("kids_mode_enabled", false)
        val kidsKeywords = prefs.getString("kids_mode_keywords", "çocuk,kid,kids,çizgi,cartoon,animasyon,bebek,junior,disney,nickelodeon") ?: ""
        val kidsKeywordCount = kidsKeywords.split(",").map { it.trim() }.filter { it.isNotEmpty() }.size
        items.add(SettingRowItem("gen_kids", "🧸 Çocuk Modu Ayarları: ${if (kidsEnabled) "AÇIK ($kidsKeywordCount Kelime)" else "KAPALI ($kidsKeywordCount Kelime)"}") { idx ->
            showKidsModeSettingsDialog(idx)
        })

        val introEnabled = prefs.getBoolean("startup_intro_enabled", true)
        items.add(SettingRowItem("gen_intro_anim", "🎬 Açılış Videosu / Animasyonu: ${if (introEnabled) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🎬 Açılış Videosu / Animasyonu", arrayOf("AÇIK (Açılış Videosu)", "KAPALI"), if (introEnabled) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("startup_intro_enabled", sel == 0).apply()
                showGeneralSettingsUI(idx)
            }
        })

        val introSoundEnabled = prefs.getBoolean("startup_intro_sound_enabled", true)
        items.add(SettingRowItem("gen_intro_sound", "🔊 Açılış Videosu Sesi: ${if (introSoundEnabled) "AÇIK (Sesli)" else "KAPALI (Sessiz)"}") { idx ->
            showSelectionDialog("🔊 Açılış Videosu Sesi", arrayOf("AÇIK (Sesli)", "KAPALI (Sessiz)"), if (introSoundEnabled) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("startup_intro_sound_enabled", sel == 0).apply()
                showGeneralSettingsUI(idx)
            }
        })

        val doubleBackToExit = prefs.getBoolean("double_back_to_exit", true)
        items.add(SettingRowItem("gen_double_back", "🚪 Çıkış İçin Geri Düğmesine İki Kez Bas: ${if (doubleBackToExit) LangHelper.t(this, "on") else LangHelper.t(this, "off")}") { idx ->
            showSelectionDialog("🚪 Çıkış Onayı (Çift Geri)", arrayOf("AÇIK (Önerilen)", "KAPALI (Tek Basışta Çık)"), if (doubleBackToExit) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("double_back_to_exit", sel == 0).apply()
                showGeneralSettingsUI(idx)
            }
        })

        items.add(SettingRowItem("gen_reset", "🔄 Genel Ayarları Varsayılana Sıfırla") { idx ->
            showCustomConfirmDialog("🔄 Genel Ayarları Sıfırla", "Genel sekmesindeki ayarlar varsayılana döndürülecek (panelleriniz ve PIN korunur). Devam edilsin mi?", "Evet, Sıfırla", true) {
                prefs.edit()
                    .remove("time_format_mode")
                    .remove("startup_intro_enabled")
                    .remove("startup_intro_sound_enabled")
                    .remove("double_back_to_exit")
                    .remove("settings_order_general")
                    .apply()
                Toast.makeText(this, "✅ Genel ayarlar varsayılana döndürüldü", Toast.LENGTH_SHORT).show()
                showGeneralSettingsUI(idx)
            }
        })

        renderReorderableSettingsList("general", items, restoreIndex) { showGeneralSettingsUI(it) }
    }

    private fun getDirectorySizeBytes(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.listFiles()?.forEach { child ->
            total += getDirectorySizeBytes(child)
        }
        return total
    }

    private var storageCacheBytes: Long = -1L
    private var storageFilesBytes: Long = -1L

    private fun refreshStorageSizesAsync() {
        activityIoScope.launch {
            val cb = getDirectorySizeBytes(cacheDir) + getDirectorySizeBytes(externalCacheDir)
            val fb = getDirectorySizeBytes(filesDir)
            storageCacheBytes = cb
            storageFilesBytes = fb
        }
    }

    private fun formatSizeMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb)
    }

    private fun showSystemSettingsUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val items = mutableListOf<SettingRowItem>()

        // 1) Ağ ve Bağlantı Ayarları
        val dnsLabels = arrayOf(
            "Sistem Varsayılanı",
            "Cloudflare (1.1.1.1)",
            "Google DNS (8.8.8.8)",
            "AdGuard DNS (Reklam Engelleyici)"
        )
        val dnsIdx = prefs.getInt("system_dns_mode", 0).coerceIn(0, dnsLabels.lastIndex)
        items.add(SettingRowItem("sys_dns", "🌐 Özel DNS (DoH) Desteği: ${dnsLabels[dnsIdx]}") { idx ->
            showSelectionDialog("🌐 Özel DNS (DoH) Seçimi", dnsLabels, dnsIdx, idx) { sel ->
                prefs.edit().putInt("system_dns_mode", sel).apply()
                Toast.makeText(this, "✅ DNS ayarı güncellendi: ${dnsLabels[sel]}", Toast.LENGTH_SHORT).show()
                showSystemSettingsUI(idx)
            }
        })

        val timeoutLabels = arrayOf(
            "Hızlı (5 sn / 2 Deneme)",
            "Dengeli (10 sn / 3 Deneme - Önerilen)",
            "Sabırlı (15 sn / 5 Deneme)",
            "Maksimum (20 sn / 8 Deneme)"
        )
        val timeoutSecs = intArrayOf(5, 10, 15, 20)
        val retryCounts = intArrayOf(2, 3, 5, 8)
        val timeoutIdx = prefs.getInt("system_connection_timeout_index", 1).coerceIn(0, timeoutLabels.lastIndex)
        items.add(SettingRowItem("sys_timeout", "🔌 Bağlantı Zaman Aşımı ve Yeniden Bağlanma: ${timeoutLabels[timeoutIdx]}") { idx ->
            showSelectionDialog("🔌 Bağlantı Zaman Aşımı", timeoutLabels, timeoutIdx, idx) { sel ->
                prefs.edit()
                    .putInt("system_connection_timeout_index", sel)
                    .putInt("system_connection_timeout_sec", timeoutSecs[sel])
                    .putInt("player_network_timeout_sec", timeoutSecs[sel])
                    .putInt("system_reconnect_attempts", retryCounts[sel])
                    .apply()
                showSystemSettingsUI(idx)
            }
        })

        val forceIpv4 = prefs.getBoolean("system_force_ipv4", false)
        items.add(SettingRowItem("sys_ipv4", "📡 IPv4 Zorla (IPv6 Devre Dışı): ${if (forceIpv4) LangHelper.t(this, "on") else LangHelper.t(this, "off")}") { idx ->
            showSelectionDialog("📡 IPv4 Zorla (IPv6 Devre Dışı)", arrayOf("AÇIK (IPv6 Sorunlarını Çözer)", "KAPALI (Varsayılan)"), if (forceIpv4) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("system_force_ipv4", sel == 0).apply()
                showSystemSettingsUI(idx)
            }
        })

        // 2) Performans ve Bellek (RAM)
        val liteMode = prefs.getBoolean("system_lite_mode", false)
        items.add(SettingRowItem("sys_lite_mode", "⚡ Düşük RAM / Performans Modu (Lite): ${if (liteMode) LangHelper.t(this, "on") else LangHelper.t(this, "off")}") { idx ->
            showSelectionDialog("⚡ Düşük RAM / Performans Modu", arrayOf("AÇIK (Eski Cihazlar İçin Hızlı)", "KAPALI (Tam Görsel Efekt)"), if (liteMode) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("system_lite_mode", sel == 0).putBoolean("low_perf_mode", sel == 0).apply()
                Toast.makeText(this, if (sel == 0) "⚡ Performans Modu açıldı" else "✅ Standart mod aktif", Toast.LENGTH_SHORT).show()
                showSystemSettingsUI(idx)
            }
        })

        // Klasör boyutu hesabı diske dokunur; ana thread'de yapılırsa menü takılır. Arka planda hesaplanır.
        val totalSizeStr = if (storageCacheBytes >= 0L) formatSizeMb(storageCacheBytes + storageFilesBytes) else "hesaplanıyor"
        items.add(SettingRowItem("sys_storage_info", "💾 Depolama ve Önbellek Dökümü (Toplam: $totalSizeStr)") { _ ->
            activityIoScope.launch {
                val cb = getDirectorySizeBytes(cacheDir) + getDirectorySizeBytes(externalCacheDir)
                val fb = getDirectorySizeBytes(filesDir)
                val dbBytes = getDirectorySizeBytes(getDatabasePath("iptv_database.db").parentFile)
                storageCacheBytes = cb
                storageFilesBytes = fb
                val msg = "Geçici Önbellek (Afiş & EPG): ${formatSizeMb(cb)}\n" +
                        "Uygulama Dosyaları (Yedek & Özel EPG): ${formatSizeMb(fb)}\n" +
                        "Veritabanı (Paneller & Kanallar): ${formatSizeMb(dbBytes)}\n\n" +
                        "Önbellek büyüdüğünde aşağıdaki temizleme seçeneğiyle panellerinizi kaybetmeden yer açabilirsiniz."
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) showCustomConfirmDialog("💾 Depolama ve Önbellek Dökümü", msg, "Kapat", false, null)
                }
            }
        })

        val autoCacheLabels = arrayOf("Kapalı (Manuel)", "Haftada Bir", "250 MB Geçince", "Her Açılışta")
        val autoCacheIdx = prefs.getInt("system_auto_cache_cleanup", 0).coerceIn(0, autoCacheLabels.lastIndex)
        items.add(SettingRowItem("sys_auto_cache", "🧹 Otomatik Önbellek Temizleme: ${autoCacheLabels[autoCacheIdx]}") { idx ->
            showSelectionDialog("🧹 Otomatik Önbellek Temizleme", autoCacheLabels, autoCacheIdx, idx) { sel ->
                prefs.edit().putInt("system_auto_cache_cleanup", sel).apply()
                showSystemSettingsUI(idx)
            }
        })

        // 3) Cihaz ve Ekran Uyumu
        val deviceModeLabels = arrayOf("Otomatik Algıla", "Android TV (Kumanda Modu)", "Mobil / Tablet (Dokunmatik)")
        val deviceModeIdx = prefs.getInt("system_device_ui_mode", 0).coerceIn(0, deviceModeLabels.lastIndex)
        items.add(SettingRowItem("sys_device_mode", "📺 Cihaz Arayüz Modu: ${deviceModeLabels[deviceModeIdx]}") { idx ->
            showSelectionDialog("📺 Cihaz Arayüz Modu", deviceModeLabels, deviceModeIdx, idx) { sel ->
                prefs.edit().putInt("system_device_ui_mode", sel).apply()
                Toast.makeText(this, "✅ Cihaz modu: ${deviceModeLabels[sel]}", Toast.LENGTH_SHORT).show()
                showSystemSettingsUI(idx)
            }
        })

        val afrEnabled = prefs.getBoolean("system_auto_frame_rate", false)
        items.add(SettingRowItem("sys_afr", "🎞️ Otomatik Kare Hızı (AFR): ${if (afrEnabled) LangHelper.t(this, "on") else LangHelper.t(this, "off")}") { idx ->
            showSelectionDialog("🎞️ Otomatik Kare Hızı (AFR)", arrayOf("AÇIK (24/50/60 Hz Otomatik)", "KAPALI"), if (afrEnabled) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("system_auto_frame_rate", sel == 0).apply()
                showSystemSettingsUI(idx)
            }
        })

        val autoStartOnBoot = prefs.getBoolean("auto_start_on_boot", false)
        items.add(SettingRowItem("sys_boot", "🚀 Cihaz Açılışında Uygulamayı Başlat: ${if (autoStartOnBoot) LangHelper.t(this, "on") else LangHelper.t(this, "off")}") { idx ->
            showSelectionDialog("🚀 Cihaz Açılışında Başlat", arrayOf("AÇIK (TV Açılınca Başlat)", "KAPALI"), if (autoStartOnBoot) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("auto_start_on_boot", sel == 0).apply()
                showSystemSettingsUI(idx)
            }
        })

        val keepScreenOn = prefs.getBoolean("keep_screen_on_global", true)
        items.add(SettingRowItem("sys_screen_on", "🔆 Ekran Koruyucuyu Engelle (Ekranı Açık Tut): ${if (keepScreenOn) LangHelper.t(this, "on") else LangHelper.t(this, "off")}") { idx ->
            showSelectionDialog("🔆 Ekranı Sürekli Açık Tut", arrayOf("AÇIK", "KAPALI"), if (keepScreenOn) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("keep_screen_on_global", sel == 0).apply()
                showSystemSettingsUI(idx)
            }
        })

        // 4) Bakım ve Güncelleme (GitHub OTA)
        val autoUpdateCheck = prefs.getBoolean("system_auto_update_check", true)
        items.add(SettingRowItem("sys_auto_update", "⬆️ Otomatik Güncelleme Kontrolü: ${if (autoUpdateCheck) LangHelper.t(this, "on") else LangHelper.t(this, "off")}") { idx ->
            showSelectionDialog("⬆️ Otomatik Güncelleme Kontrolü", arrayOf("AÇIK (Önerilen)", "KAPALI"), if (autoUpdateCheck) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("system_auto_update_check", sel == 0).apply()
                showSystemSettingsUI(idx)
            }
        })

        val otaRepo = AppUpdateManager.getConfiguredRepo(this)
        items.add(SettingRowItem("sys_ota_repo", "🔗 GitHub Güncelleme Adresi (OTA): ${if (otaRepo.isNotBlank()) otaRepo else "Ayarlanmadı"}") { idx ->
            showCustomInputDialog("🔗 GitHub Depo Adresi", "Örn: kullaniciadi/proje2", otaRepo) { typed ->
                AppUpdateManager.setConfiguredRepo(this, typed)
                Toast.makeText(this, "✅ Güncelleme adresi kaydedildi", Toast.LENGTH_SHORT).show()
                showSystemSettingsUI(idx)
            }
        })

        items.add(SettingRowItem("sys_ota_check_now", "🚀 Güncellemeleri Şimdi Kontrol Et (İndir ve Kur)") { _ ->
            AppUpdateManager.checkForUpdates(this, silent = false)
        })

        items.add(SettingRowItem("sys_crash_log", "🛠️ Hata Günlüğü (Crash Log)") { idx ->
            val logFile = File(filesDir, "last_crash.log")
            val savedLog = prefs.getString("system_last_crash_log", "") ?: ""
            val logContent = when {
                logFile.exists() && logFile.length() > 0L -> try { logFile.readText().take(1500) } catch (_: Exception) { savedLog }
                savedLog.isNotBlank() -> savedLog.take(1500)
                else -> ""
            }
            if (logContent.isBlank()) {
                showCustomConfirmDialog("🛠️ Hata Günlüğü", "Henüz kaydedilmiş bir uygulama hatası (crash) bulunmuyor. Sistem sorunsuz çalışıyor.", "Tamam", false, null)
            } else {
                showCustomConfirmDialog("🛠️ Son Kaydedilen Hata", logContent, "Günlüğü Temizle", true) {
                    try { if (logFile.exists()) logFile.delete() } catch (_: Exception) {}
                    prefs.edit().remove("system_last_crash_log").apply()
                    Toast.makeText(this, "✅ Hata günlüğü temizlendi", Toast.LENGTH_SHORT).show()
                    showSystemSettingsUI(idx)
                }
            }
        })

        val inactivityLabels = arrayOf("Kapalı", "2 Saat Hareketsizlikte", "4 Saat Hareketsizlikte", "6 Saat Hareketsizlikte")
        val inactivityVals = intArrayOf(0, 2, 4, 6)
        val curInactivity = prefs.getInt("system_inactivity_shutdown_hours", 0)
        val inactIdx = inactivityVals.indexOf(curInactivity).let { if (it == -1) 0 else it }
        items.add(SettingRowItem("sys_inactivity", "🌙 Hareketsizlikte Otomatik Kapanma: ${inactivityLabels[inactIdx]}") { idx ->
            showSelectionDialog("🌙 Hareketsizlikte Otomatik Kapanma", inactivityLabels, inactIdx, idx) { sel ->
                prefs.edit().putInt("system_inactivity_shutdown_hours", inactivityVals[sel]).apply()
                showSystemSettingsUI(idx)
            }
        })

        val mobileDataWarn = prefs.getBoolean("system_mobile_data_warning", true)
        items.add(SettingRowItem("sys_mobile_warn", "📶 Mobil Veri (4G/5G) Uyarısı: ${if (mobileDataWarn) LangHelper.t(this, "on") else LangHelper.t(this, "off")}") { idx ->
            showSelectionDialog("📶 Mobil Veri Uyarısı", arrayOf("AÇIK (Wi-Fi Yokken Uyar)", "KAPALI"), if (mobileDataWarn) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("system_mobile_data_warning", sel == 0).apply()
                showSystemSettingsUI(idx)
            }
        })

        items.add(SettingRowItem("sys_cache", "🧹 Afiş ve Uygulama Önbelleğini Temizle") { idx ->
            showCustomConfirmDialog("🧹 Önbelleği Temizle", "İndirilen film/dizi afişleri ve geçici önbellek dosyaları temizlenecek. Panelleriniz ve ayarlarınız etkilenmez. Devam edilsin mi?", "Evet, Temizle", false) {
                activityIoScope.launch {
                    try {
                        Glide.get(this@SettingsActivity).clearDiskCache()
                        cacheDir?.deleteRecursively()
                        externalCacheDir?.deleteRecursively()
                    } catch (_: Exception) {}
                    withContext(Dispatchers.Main) {
                        try { Glide.get(this@SettingsActivity).clearMemory() } catch (_: Exception) {}
                        XtreamApiClient.clearEpgCache()
                        refreshStorageSizesAsync()
                        Toast.makeText(this@SettingsActivity, "✅ Uygulama önbelleği temizlendi.", Toast.LENGTH_LONG).show()
                        showSystemSettingsUI(idx)
                    }
                }
            }
        })

        items.add(SettingRowItem("sys_reset", "🔄 Tüm Ayarları Varsayılana Sıfırla") { idx ->
            showCustomConfirmDialog("⚠️ Ayarları Sıfırla", "Tema, oynatıcı, EPG, sistem ve görünüm ayarlarınız fabrika varsayılanlarına dönecek. Kayıtlı panelleriniz silinmeyecek. Emin misiniz?", "Evet, Sıfırla", true) {
                WallpaperThemeManager.clearCustomWallpaper(this)
                prefs.edit().clear().putInt("last_settings_category", 11).putInt("last_settings_focus_index", idx).apply()
                Toast.makeText(this, "✅ Ayarlar varsayılana sıfırlandı.", Toast.LENGTH_LONG).show()
                recreate()
            }
        })

        renderReorderableSettingsList("system", items, restoreIndex) { showSystemSettingsUI(it) }
    }

    private fun showNotificationSettingsUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val items = mutableListOf<SettingRowItem>()

        val matchMinLabels = arrayOf("5 Dakika Önce", "15 Dakika Önce (Önerilen)", "30 Dakika Önce", "60 Dakika Önce")
        val matchMinVals = intArrayOf(5, 15, 30, 60)
        val curMatchMin = prefs.getInt("notif_match_reminder_min", 15)
        val matchIdx = matchMinVals.indexOf(curMatchMin).let { if (it == -1) 1 else it }
        items.add(SettingRowItem("notif_match_min", "⚽ Maç Hatırlatma Zamanı: ${matchMinLabels[matchIdx]}") { idx ->
            showSelectionDialog("⚽ Maç Hatırlatma Zamanı", matchMinLabels, matchIdx, idx) { sel ->
                prefs.edit().putInt("notif_match_reminder_min", matchMinVals[sel]).apply()
                Toast.makeText(this, "✅ Maç hatırlatması: ${matchMinLabels[sel]}", Toast.LENGTH_SHORT).show()
                showNotificationSettingsUI(idx)
            }
        })

        val seriesNotif = prefs.getBoolean("notif_series_new_episode", true)
        items.add(SettingRowItem("notif_series_ep", "🍿 Takip Edilen Dizi Yeni Bölüm Bildirimi: ${if (seriesNotif) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🍿 Yeni Bölüm Bildirimi", arrayOf("AÇIK", "KAPALI"), if (seriesNotif) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("notif_series_new_episode", sel == 0).apply()
                showNotificationSettingsUI(idx)
            }
        })

        val expiryLabels = arrayOf("Kapalı", "3 Gün Kala Uyar", "7 Gün Kala Uyar (Önerilen)", "15 Gün Kala Uyar")
        val expiryVals = intArrayOf(0, 3, 7, 15)
        val curExpiry = prefs.getInt("notif_panel_expiry_days", 7)
        val expiryIdx = expiryVals.indexOf(curExpiry).let { if (it == -1) 2 else it }
        items.add(SettingRowItem("notif_panel_expiry", "⏳ Panel Süresi Bitiş Uyarısı: ${expiryLabels[expiryIdx]}") { idx ->
            showSelectionDialog("⏳ Panel Süresi Bitiş Uyarısı", expiryLabels, expiryIdx, idx) { sel ->
                prefs.edit().putInt("notif_panel_expiry_days", expiryVals[sel]).apply()
                showNotificationSettingsUI(idx)
            }
        })

        val notifSound = prefs.getBoolean("notif_sound_enabled", true)
        items.add(SettingRowItem("notif_sound", "🔊 Bildirim Sesi: ${if (notifSound) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🔊 Bildirim Sesi", arrayOf("AÇIK", "KAPALI"), if (notifSound) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("notif_sound_enabled", sel == 0).apply()
                showNotificationSettingsUI(idx)
            }
        })

        renderReorderableSettingsList("notifications", items, restoreIndex) { showNotificationSettingsUI(it) }
    }

    private fun showQuickSettingsSearchDialog() {
        val searchEntries = listOf(
            Triple("🌍 Uygulama Dili & Saat Formatı", "dil turkce ingilizce saat format", 0),
            Triple("🔐 Ebeveyn Kontrolü & Çocuk Modu & Profil", "ebeveyn pin cocuk profil adult", 0),
            Triple("📺 Oynatma Listeleri & Panel Hız Testi", "panel m3u xtream stalker hiz test", 1),
            Triple("📁 Gruplar & Kanal Listesi Yönetimi", "grup kategori gizle sabitle", 2),
            Triple("🎬 Oynatıcı, Altyazı, User-Agent, Bitrate", "oynatici player altyazi subtitle bitrate hiz sarma", 3),
            Triple("🎮 Kumanda Tuş Atamaları & Renkli Tuşlar", "kumanda tus kirmizi yesil sari mavi uzun basma", 8),
            Triple("🎨 Tema Paketi, Duvar Kağıdı & Odak Rengi", "tema duvar kagidi renk cerceve seffaflik", 4),
            Triple("🔠 Yazı Boyutu, Logo, Kanal Numarası & Hızlı Kısayollar", "yazi boyut font logo numara sutun arayuz kisayol hizli buton canli tv", 9),
            Triple("🏠 Ana Sayfa (Dashboard) Düzeni & Uygulamalar", "ana sayfa dashboard uygulama gecmis", 7),
            Triple("📅 EPG Yayın Akışı, Geçmiş/Gelecek Gün", "epg yayin akisi xmltv arsiv gun", 5),
            Triple("☁️ Yedekleme, Geri Yükleme & Bulut (WebDAV)", "yedek backup bulut webdav drive", 6),
            Triple("🔔 Bildirimler, Maç Hatırlatma & Süre Uyarısı", "bildirim mac hatirlatma dizi sure", 12),
            Triple("⚙️ Sistem: DNS, IPv4, Performans, Önbellek, AFR", "sistem dns ipv4 ram lite onbellek sifirla afr kapanma mobil", 11),
            Triple("ℹ️ Hakkında, Sürüm & Yasal Uyarı", "hakkinda surum yasal gizlilik lisans", 10)
        )

        showCustomInputDialog("🔍 Ayarlarda Ara", "Örn: altyazı, dns, epg, tema, kumanda...", "") { query ->
            val q = query.lowercase(Locale("tr", "TR"))
                .replace('ı', 'i').replace('ç', 'c').replace('ş', 's')
                .replace('ğ', 'g').replace('ö', 'o').replace('ü', 'u')
            val matches = searchEntries.filter { (label, keywords, _) ->
                val normLabel = label.lowercase(Locale("tr", "TR"))
                    .replace('ı', 'i').replace('ç', 'c').replace('ş', 's')
                    .replace('ğ', 'g').replace('ö', 'o').replace('ü', 'u')
                normLabel.contains(q) || keywords.contains(q)
            }
            if (matches.isEmpty()) {
                Toast.makeText(this, "🔍 '$query' ile eşleşen ayar bulunamadı.", Toast.LENGTH_SHORT).show()
                return@showCustomInputDialog
            }
            val labels = matches.map { it.first }.toTypedArray()
            showSelectionDialog("🔍 Arama Sonuçları (${matches.size})", labels, -1, -1) { sel ->
                val targetCatId = matches[sel].third
                currentCategoryId = targetCatId
                getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .edit().putInt("last_settings_category", targetCatId).apply()
                val targetCat = categories.find { it.id == targetCatId }
                if (targetCat != null) {
                    txtCategoryTitle.text = targetCat.title.substringAfter(" ")
                }
                val pos = categories.indexOfFirst { it.id == targetCatId }.coerceAtLeast(0)
                (recyclerCategories?.adapter as? SettingsCategoryAdapter)?.setSelectedPositionSilently(pos)
                (recyclerCategories?.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(pos, dpToPx(80))
                loadCategoryUI(targetCatId, 0)
            }
        }
    }

    private fun showKidsModeSettingsDialog(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val defaultKeywords = "çocuk,kid,kids,çizgi,cartoon,animasyon,bebek,junior,disney,nickelodeon"
        val isKidsEnabled = prefs.getBoolean("kids_mode_enabled", false)
        val masterPin = prefs.getString("parental_master_pin", "") ?: ""
        val currentKeywords = prefs.getString("kids_mode_keywords", defaultKeywords) ?: defaultKeywords

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 40, 40, 40)
        }
        container.addView(TextView(this).apply {
            text = "🧸 Çocuk Modu Ayarları"
            setTextColor(getThemeFocusColorInt())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 12)
        })
        container.addView(TextView(this).apply {
            text = "Çocuk profili aktifken yalnızca seçili çocuk kelimeleriyle eşleşen içerikler görünür ve ayarlara PIN ile girilir."
            setTextColor(dialogSubTextColor())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 13f)
            setPadding(0, 0, 0, 20)
        })

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun addOpt(label: String, action: () -> Unit) {
            val btn = TextView(this).apply {
                text = label
                textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                setPadding(24, 22, 24, 22)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                setupFocusableButton(this) { action() }
            }
            container.addView(btn)
        }

        addOpt("🧸 Çocuk Modu Durumu: ${if (isKidsEnabled) "AÇIK" else "KAPALI"}") {
            dialog.dismiss()
            if (isKidsEnabled && masterPin.isNotEmpty()) {
                showCustomInputDialog("🔓 Çocuk Modunu Kapat", "Ebeveyn PIN Şifresini Girin", "", true) { enteredPin ->
                    if (enteredPin == masterPin) {
                        prefs.edit().putBoolean("kids_mode_enabled", false).apply()
                        Toast.makeText(this, "✅ Çocuk Modu KAPATILDI", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "❌ Hatalı PIN!", Toast.LENGTH_SHORT).show()
                    }
                    showKidsModeSettingsDialog(restoreFocusIdx)
                }
            } else {
                prefs.edit().putBoolean("kids_mode_enabled", !isKidsEnabled).apply()
                Toast.makeText(this, if (!isKidsEnabled) "🧸 Çocuk Modu AÇILDI" else "✅ Çocuk Modu KAPATILDI", Toast.LENGTH_SHORT).show()
                showKidsModeSettingsDialog(restoreFocusIdx)
            }
        }

        addOpt(if (masterPin.isEmpty()) "🔑 Çocuk Modu PIN Şifresi Belirle" else "🔑 Çocuk Modu PIN Şifresini Değiştir / Kaldır") {
            dialog.dismiss()
            if (masterPin.isEmpty()) {
                showCustomInputDialog("🔑 Yeni Ebeveyn PIN", "En az 4 haneli PIN girin", "", true) { newPin ->
                    if (newPin.length >= 4) {
                        prefs.edit().putString("parental_master_pin", newPin).apply()
                        Toast.makeText(this, "✅ PIN kaydedildi", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "PIN en az 4 hane olmalı", Toast.LENGTH_SHORT).show()
                    }
                    showKidsModeSettingsDialog(restoreFocusIdx)
                }
            } else {
                showCustomInputDialog("🔓 Mevcut PIN'i Doğrula", "Mevcut PIN'i girin", "", true) { entered ->
                    if (entered == masterPin) {
                        showCustomInputDialog("🔑 Yeni PIN Girin", "Yeni 4 haneli PIN (kaldırmak için boş onaylayın)", "", true) { newPin ->
                            when {
                                newPin.isEmpty() -> {
                                    prefs.edit().remove("parental_master_pin").apply()
                                    Toast.makeText(this, "🔓 PIN kaldırıldı", Toast.LENGTH_SHORT).show()
                                }
                                newPin.length >= 4 -> {
                                    prefs.edit().putString("parental_master_pin", newPin).apply()
                                    Toast.makeText(this, "✅ Yeni PIN kaydedildi", Toast.LENGTH_SHORT).show()
                                }
                                else -> {
                                    Toast.makeText(this, "PIN en az 4 hane olmalı", Toast.LENGTH_SHORT).show()
                                }
                            }
                            showKidsModeSettingsDialog(restoreFocusIdx)
                        }
                    } else {
                        Toast.makeText(this, "❌ Hatalı PIN!", Toast.LENGTH_SHORT).show()
                        showKidsModeSettingsDialog(restoreFocusIdx)
                    }
                }
            }
        }

        addOpt("🏷️ Çocuk İçerik Anahtar Kelimelerini Düzenle") {
            dialog.dismiss()
            showCustomInputDialog("🏷️ Çocuk Anahtar Kelimeleri", "Virgülle ayırın (ör: çocuk, çizgi, cartoon)", currentKeywords, false) { newKw ->
                val cleaned = newKw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.joinToString(",")
                prefs.edit().putString("kids_mode_keywords", if (cleaned.isNotEmpty()) cleaned else defaultKeywords).apply()
                Toast.makeText(this, "✅ Çocuk kelimeleri güncellendi", Toast.LENGTH_SHORT).show()
                showKidsModeSettingsDialog(restoreFocusIdx)
            }
        }

        addOpt("🔄 Çocuk Kelimelerini Varsayılana Sıfırla") {
            dialog.dismiss()
            prefs.edit().putString("kids_mode_keywords", defaultKeywords).apply()
            Toast.makeText(this, "✅ Varsayılan çocuk kelimeleri yüklendi", Toast.LENGTH_SHORT).show()
            showKidsModeSettingsDialog(restoreFocusIdx)
        }

        addOpt("✔ Kapat") {
            dialog.dismiss()
            showGeneralSettingsUI(restoreFocusIdx)
        }

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    private fun showParentalControlDialog(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val masterPin = prefs.getString("parental_master_pin", "") ?: ""
        val adultHidden = prefs.getBoolean("parental_hide_adult", true)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 40, 40, 40)
        }
        container.addView(TextView(this).apply {
            text = "🔐 Genel Ebeveyn Kontrolü"
            setTextColor(getThemeFocusColorInt())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 20)
        })

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun addOpt(label: String, action: () -> Unit) {
            val btn = TextView(this).apply {
                text = label
                textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                setPadding(24, 22, 24, 22)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                setupFocusableButton(this) { action() }
            }
            container.addView(btn)
        }

        addOpt(if (masterPin.isEmpty()) "🔑 Ana PIN Oluştur (4 Hane)" else "🔑 Ana PIN Değiştir / Kaldır") {
            dialog.dismiss()
            if (masterPin.isEmpty()) {
                showCustomInputDialog("🔑 Yeni Ana PIN", "4 Haneli Şifre Girin", "", true) { newPin ->
                    if (newPin.length >= 4) {
                        prefs.edit().putString("parental_master_pin", newPin).apply()
                        Toast.makeText(this, "✅ Ana PIN kaydedildi", Toast.LENGTH_SHORT).show()
                    } else Toast.makeText(this, "En az 4 hane olmalı", Toast.LENGTH_SHORT).show()
                    showGeneralSettingsUI(restoreFocusIdx)
                }
            } else {
                showCustomInputDialog("🔓 Mevcut PIN'i Doğrula", "Mevcut PIN (Kaldırmak için boş bırakın)", "", true) { entered ->
                    if (entered == masterPin) {
                        prefs.edit().remove("parental_master_pin").putBoolean("parental_hide_adult", false).apply()
                        Toast.makeText(this, "🔓 Ana PIN kaldırıldı", Toast.LENGTH_SHORT).show()
                    } else Toast.makeText(this, "❌ Hatalı PIN", Toast.LENGTH_SHORT).show()
                    showGeneralSettingsUI(restoreFocusIdx)
                }
            }
        }

        addOpt("🔞 +18 / Adult Kategorilerini Gizle: ${if (adultHidden) "AÇIK" else "KAPALI"}") {
            dialog.dismiss()
            if (masterPin.isNotEmpty() && adultHidden) {
                showCustomInputDialog("🔓 PIN Girin", "Yetişkin gizlemeyi kapatmak için PIN", "", true) { entered ->
                    if (entered == masterPin) {
                        prefs.edit().putBoolean("parental_hide_adult", false).apply()
                        DashboardActivity.clearDashboardCache()
                        MainActivity.clearMemoryCache()
                        Toast.makeText(this, "Yetişkin gizleme kapatıldı", Toast.LENGTH_SHORT).show()
                    } else Toast.makeText(this, "❌ Hatalı PIN", Toast.LENGTH_SHORT).show()
                    showGeneralSettingsUI(restoreFocusIdx)
                }
            } else {
                prefs.edit().putBoolean("parental_hide_adult", !adultHidden).apply()
                DashboardActivity.clearDashboardCache()
                MainActivity.clearMemoryCache()
                Toast.makeText(this, if (!adultHidden) "🔞 +18 kategoriler gizlendi" else "Gizleme kapatıldı", Toast.LENGTH_SHORT).show()
                showGeneralSettingsUI(restoreFocusIdx)
            }
        }

        addOpt("✔ Kapat") {
            dialog.dismiss()
            showGeneralSettingsUI(restoreFocusIdx)
        }

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    private fun showRemoteControlSettingsUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val items = mutableListOf<SettingRowItem>()

        val invertDir = prefs.getBoolean("remote_invert_channel_buttons", false)
        items.add(SettingRowItem("rem_invert", "↕️ Kanal Değiştirme Yönü (Yukarı/Aşağı): ${if (invertDir) "Ters (Yukarı = Önceki)" else "Normal (Yukarı = Sonraki)"}") { idx ->
            showSelectionDialog("↕️ Kanal Değiştirme Yönü", arrayOf("Normal (Yukarı = Sonraki Kanal)", "Ters (Yukarı = Önceki Kanal)"), if (invertDir) 1 else 0, idx) { sel ->
                prefs.edit().putBoolean("remote_invert_channel_buttons", sel == 1).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val okActions = arrayOf("Kanal Listesine Dön (Varsayılan)", "OSD Bilgi Çubuğunu Göster", "Hızlı Menüyü Aç")
        val okIdx = prefs.getInt("remote_live_ok_action", 0).coerceIn(0, okActions.lastIndex)
        items.add(SettingRowItem("rem_ok", "🆗 Canlı TV'de OK Tuşu (Kısa Basma): ${okActions[okIdx]}") { idx ->
            showSelectionDialog("🆗 Canlı TV'de OK Tuşu", okActions, okIdx, idx) { sel ->
                prefs.edit().putInt("remote_live_ok_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val rightActions = arrayOf("Önceki Kanala Dön (Recall)", "OSD Bilgi Çubuğunu Göster", "Yatay TV Rehberini Aç")
        val rightIdx = prefs.getInt("remote_live_right_action", 0).coerceIn(0, rightActions.lastIndex)
        items.add(SettingRowItem("rem_right", "➡️ Canlı TV'de Sağ Tuş (Kısa Basma): ${rightActions[rightIdx]}") { idx ->
            showSelectionDialog("➡️ Canlı TV'de Sağ Tuş", rightActions, rightIdx, idx) { sel ->
                prefs.edit().putInt("remote_live_right_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val leftActions = arrayOf("Sol Kanal Çekmecesini Aç (Varsayılan)", "Yatay TV Rehberini Aç", "Önceki Kanala Dön (Recall)")
        val leftIdx = prefs.getInt("remote_live_left_action", 0).coerceIn(0, leftActions.lastIndex)
        items.add(SettingRowItem("rem_left", "⬅️ Canlı TV'de Sol Tuş (Kısa Basma): ${leftActions[leftIdx]}") { idx ->
            showSelectionDialog("⬅️ Canlı TV'de Sol Tuş", leftActions, leftIdx, idx) { sel ->
                prefs.edit().putInt("remote_live_left_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val longPressActionTitles = arrayOf(
            "Kapalı (İşlev Yok)",
            "Hızlı Menüyü Aç",
            "Sol Kanal Çekmecesini Aç",
            "OSD Bilgi Çubuğunu Göster",
            "Yatay TV Rehberini Aç (EPG)",
            "Önceki Kanala Dön (Recall)",
            "Ses Kanalı Seçimi",
            "Altyazı Seçimi",
            "Görüntü Oranı Değiştir",
            "Sesi Kapat / Aç (Mute)",
            "Uyku Zamanlayıcısı",
            "Son 5-6 Kanal Şeridini Göster",
            "Yedek Kanalları Göster (Liste)",
            "Sonraki Yedek Kanala Otomatik Geç",
            "Favorilere Ekle / Çıkar",
            "Çoklu Ekran (Multi-View) Aç",
            "Harici Oynatıcıda Aç (VLC / MX)",
            "PiP (Küçük Ekran) Modu",
            "Ayarları Aç",
            "Filmlere Git",
            "Dizilere Git"
        )

        val longUpIdx = prefs.getInt("remote_long_press_up_action", 0).coerceIn(0, longPressActionTitles.lastIndex)
        items.add(SettingRowItem("rem_long_up", "⬆️ Yukarı Tuş (Uzun Basma): ${longPressActionTitles[longUpIdx]}") { idx ->
            showSelectionDialog("⬆️ Yukarı Tuş Uzun Basma", longPressActionTitles, longUpIdx, idx) { sel ->
                prefs.edit().putInt("remote_long_press_up_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val longDownIdx = prefs.getInt("remote_long_press_down_action", 0).coerceIn(0, longPressActionTitles.lastIndex)
        items.add(SettingRowItem("rem_long_down", "⬇️ Aşağı Tuş (Uzun Basma): ${longPressActionTitles[longDownIdx]}") { idx ->
            showSelectionDialog("⬇️ Aşağı Tuş Uzun Basma", longPressActionTitles, longDownIdx, idx) { sel ->
                prefs.edit().putInt("remote_long_press_down_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val longRightIdx = prefs.getInt("remote_long_press_right_action", 0).coerceIn(0, longPressActionTitles.lastIndex)
        items.add(SettingRowItem("rem_long_right", "⏩ Sağ Tuş (Uzun Basma): ${longPressActionTitles[longRightIdx]}") { idx ->
            showSelectionDialog("⏩ Sağ Tuş Uzun Basma", longPressActionTitles, longRightIdx, idx) { sel ->
                prefs.edit().putInt("remote_long_press_right_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val longLeftIdx = prefs.getInt("remote_long_press_left_action", 0).coerceIn(0, longPressActionTitles.lastIndex)
        items.add(SettingRowItem("rem_long_left", "⏪ Sol Tuş (Uzun Basma): ${longPressActionTitles[longLeftIdx]}") { idx ->
            showSelectionDialog("⏪ Sol Tuş Uzun Basma", longPressActionTitles, longLeftIdx, idx) { sel ->
                prefs.edit().putInt("remote_long_press_left_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        // Kumanda Renkli Tuşları (TV'lerde çarpı çıkmaması için gerçek çizilmiş renkli LED daire ile gösterilir)
        val redIdx = prefs.getInt("remote_color_red_action", 12).coerceIn(0, longPressActionTitles.lastIndex)
        items.add(SettingRowItem("rem_color_red", "Kırmızı Tuş: ${longPressActionTitles[redIdx]}") { idx ->
            showSelectionDialog("Kırmızı Tuş İşlevi", longPressActionTitles, redIdx, idx) { sel ->
                prefs.edit().putInt("remote_color_red_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val greenIdx = prefs.getInt("remote_color_green_action", 11).coerceIn(0, longPressActionTitles.lastIndex)
        items.add(SettingRowItem("rem_color_green", "Yeşil Tuş: ${longPressActionTitles[greenIdx]}") { idx ->
            showSelectionDialog("Yeşil Tuş İşlevi", longPressActionTitles, greenIdx, idx) { sel ->
                prefs.edit().putInt("remote_color_green_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val yellowIdx = prefs.getInt("remote_color_yellow_action", 4).coerceIn(0, longPressActionTitles.lastIndex)
        items.add(SettingRowItem("rem_color_yellow", "Sarı Tuş: ${longPressActionTitles[yellowIdx]}") { idx ->
            showSelectionDialog("Sarı Tuş İşlevi", longPressActionTitles, yellowIdx, idx) { sel ->
                prefs.edit().putInt("remote_color_yellow_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val blueIdx = prefs.getInt("remote_color_blue_action", 14).coerceIn(0, longPressActionTitles.lastIndex)
        items.add(SettingRowItem("rem_color_blue", "Mavi Tuş: ${longPressActionTitles[blueIdx]}") { idx ->
            showSelectionDialog("Mavi Tuş İşlevi", longPressActionTitles, blueIdx, idx) { sel ->
                prefs.edit().putInt("remote_color_blue_action", sel).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        val longPressLabels = arrayOf("Hızlı (500 ms)", "Normal (800 ms - Önerilen)", "Yavaş (1200 ms)")
        val longPressVals = intArrayOf(500, 800, 1200)
        val curLongPress = prefs.getInt("remote_long_press_ms", 800)
        val lpIdx = longPressVals.indexOf(curLongPress).let { if (it == -1) 1 else it }
        items.add(SettingRowItem("rem_long_ms", "⏱️ Uzun Basma Algılama Süresi: ${longPressLabels[lpIdx]}") { idx ->
            showSelectionDialog("⏱️ Uzun Basma Algılama Süresi", longPressLabels, lpIdx, idx) { sel ->
                prefs.edit().putInt("remote_long_press_ms", longPressVals[sel]).apply()
                showRemoteControlSettingsUI(idx)
            }
        })

        items.add(SettingRowItem("rem_reset", "🔄 Kumanda Ayarlarını Varsayılana Sıfırla") { idx ->
            showCustomConfirmDialog("🔄 Kumanda Ayarlarını Sıfırla", "Tüm kumanda tuş atamaları ve uzun basma süresi varsayılana döndürülecek. Devam edilsin mi?", "Evet, Sıfırla", true) {
                prefs.edit()
                    .remove("remote_invert_channel_buttons")
                    .remove("remote_live_ok_action")
                    .remove("remote_live_right_action")
                    .remove("remote_live_left_action")
                    .remove("remote_long_press_up_action")
                    .remove("remote_long_press_down_action")
                    .remove("remote_long_press_right_action")
                    .remove("remote_long_press_left_action")
                    .remove("remote_color_red_action")
                    .remove("remote_color_green_action")
                    .remove("remote_color_yellow_action")
                    .remove("remote_color_blue_action")
                    .remove("remote_long_press_ms")
                    .remove("settings_order_remote")
                    .apply()
                Toast.makeText(this, "✅ Kumanda ayarları varsayılana döndürüldü", Toast.LENGTH_SHORT).show()
                showRemoteControlSettingsUI(idx)
            }
        })

        renderReorderableSettingsList("remote", items, restoreIndex) { showRemoteControlSettingsUI(it) }
    }

    private fun getBackupDir(): File {
        val baseDir = getExternalFilesDir(null) ?: filesDir
        val dir = File(baseDir, "backups")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun buildBackupJsonString(): String {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val dbHelper = DatabaseHelper.getInstance(this)
        val playlists = dbHelper.getAllPlaylists()

        val rootJson = JSONObject()
        rootJson.put("version", 1)
        rootJson.put("created_at", System.currentTimeMillis())

        val prefsObj = JSONObject()
        for ((key, value) in prefs.all) {
            if (value == null) continue
            val entry = JSONObject()
            when (value) {
                is Boolean -> { entry.put("type", "boolean"); entry.put("value", value) }
                is Int -> { entry.put("type", "int"); entry.put("value", value) }
                is Long -> { entry.put("type", "long"); entry.put("value", value) }
                is Float -> { entry.put("type", "float"); entry.put("value", value.toDouble()) }
                is String -> { entry.put("type", "string"); entry.put("value", value) }
                is Set<*> -> {
                    entry.put("type", "string_set")
                    val arr = JSONArray()
                    value.forEach { item -> if (item is String) arr.put(item) }
                    entry.put("value", arr)
                }
                else -> continue
            }
            prefsObj.put(key, entry)
        }
        rootJson.put("prefs", prefsObj)

        val playlistsArr = JSONArray()
        for (pl in playlists) {
            playlistsArr.put(JSONObject().apply {
                put("name", pl.name)
                put("type", pl.type)
                put("urlOrPath", pl.urlOrPath)
                put("isActive", pl.isActive)
            })
        }
        rootJson.put("playlists", playlistsArr)
        return rootJson.toString(2)
    }

    private fun applyBackupJsonString(jsonText: String, restoreFocusIdx: Int): Int {
        val rootJson = JSONObject(jsonText)
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val editor = prefs.edit()

        val prefsObj = rootJson.optJSONObject("prefs")
        if (prefsObj != null) {
            val keys = prefsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val entry = prefsObj.optJSONObject(key) ?: continue
                when (entry.optString("type")) {
                    "boolean" -> editor.putBoolean(key, entry.optBoolean("value"))
                    "int" -> editor.putInt(key, entry.optInt("value"))
                    "long" -> editor.putLong(key, entry.optLong("value"))
                    "float" -> editor.putFloat(key, entry.optDouble("value").toFloat())
                    "string" -> editor.putString(key, entry.optString("value"))
                    "string_set" -> {
                        val arr = entry.optJSONArray("value")
                        val set = mutableSetOf<String>()
                        if (arr != null) for (i in 0 until arr.length()) set.add(arr.optString(i))
                        editor.putStringSet(key, set)
                    }
                }
            }
        }
        editor.putInt("last_settings_category", 6)
        editor.putInt("last_settings_focus_index", restoreFocusIdx)
        editor.apply()

        var addedPlaylistsCount = 0
        val playlistsArr = rootJson.optJSONArray("playlists")
        if (playlistsArr != null) {
            val dbHelper = DatabaseHelper.getInstance(this)
            val existingUrls = dbHelper.getAllPlaylists().map { it.urlOrPath.trim() }.toSet()
            for (i in 0 until playlistsArr.length()) {
                val plObj = playlistsArr.optJSONObject(i) ?: continue
                val url = plObj.optString("urlOrPath", "").trim()
                if (url.isNotEmpty() && !existingUrls.contains(url)) {
                    dbHelper.insertPlaylist(
                        Playlist(0L, plObj.optString("name", "Yedek Panel"), plObj.optString("type", "M3U"), url, plObj.optInt("isActive", 1))
                    )
                    addedPlaylistsCount++
                }
            }
        }
        return addedPlaylistsCount
    }

    private fun showBackupSettingsUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val backupDir = getBackupDir()
        val existingBackups = backupDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() } ?: emptyList()
        val cloudUrl = prefs.getString("cloud_webdav_url", "") ?: ""
        val cloudStatus = if (cloudUrl.isNotBlank()) "Bağlı" else "Ayarlanmadı"

        val items = mutableListOf<SettingRowItem>()
        items.add(SettingRowItem("bkp_downloads", "📥 Download (İndirilenler) Klasörüne Yedekle") { idx -> createBackupToDownloads(idx) })
        items.add(SettingRowItem("bkp_custom_save", "📂 Klasör / USB / Google Drive Seçerek Yedekle") { idx ->
            pendingBackupFocusIndex = idx
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            try { createBackupDocLauncher.launch("iptv_yedek_$stamp.json") } catch (e: Exception) {
                Toast.makeText(this, "Download klasörüne yedekleniyor...", Toast.LENGTH_LONG).show()
                createBackupToDownloads(idx)
            }
        })
        items.add(SettingRowItem("bkp_custom_restore", "📂 Cihazdan / Download / Google Drive'dan Geri Yükle") { idx ->
            pendingBackupFocusIndex = idx
            try { openBackupDocLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) } catch (e: Exception) {
                showRestoreBackupDialog(existingBackups, idx)
            }
        })
        items.add(SettingRowItem("bkp_cloud", "☁️ Bulut Senkronizasyonu (WebDAV): $cloudStatus") { idx -> showCloudSyncDialog(idx) })
        items.add(SettingRowItem("bkp_quick_restore", "♻️ Hızlı Geri Yükle (Uygulama İçi Yedekler: ${existingBackups.size})") { idx -> showRestoreBackupDialog(existingBackups, idx) })

        val footerNote = TextView(this).apply {
            text = "📥 İndirilenler (Download) klasörüne alınan yedeklere tüm dosya yöneticilerinden kolayca ulaşabilirsiniz.\n☁️ Bulut Senkronizasyonu ile Yandex Disk, Nextcloud veya kendi WebDAV sunucunuza tek tuşla yedek alıp başka cihazdan geri yükleyebilirsiniz."
            setTextColor(dialogMutedTextColor())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 13f)
            setPadding(12, 16, 12, 16)
        }

        renderReorderableSettingsList("backup", items, restoreIndex, footerNote) { showBackupSettingsUI(it) }
    }

    private fun createBackupToDownloads(restoreFocusIdx: Int) {
        activityIoScope.launch {
            try {
                val jsonString = buildBackupJsonString()
                val jsonBytes = jsonString.toByteArray(Charsets.UTF_8)
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                val fileName = "iptv_yedek_$stamp.json"

                // 1) Her zaman uygulama içi yedek klasörüne de kopya al (Hızlı Geri Yükle için garanti)
                var appBackupFile: File? = null
                try {
                    val f = File(getBackupDir(), fileName)
                    f.writeBytes(jsonBytes)
                    if (f.exists() && f.length() > 0L) appBackupFile = f
                } catch (_: Exception) {}

                var savedLocationLabel: String? = null

                // 2) Android 10+ cihazlarda MediaStore.Downloads dene (TV kutularında kısıtlıysa hata fırlatmadan sıradaki yola geç)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    for (mime in arrayOf("application/json", "text/plain", "application/octet-stream")) {
                        try {
                            val values = ContentValues().apply {
                                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                                put(MediaStore.Downloads.MIME_TYPE, mime)
                                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                            }
                            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            if (uri != null) {
                                contentResolver.openOutputStream(uri)?.use { it.write(jsonBytes) }
                                savedLocationLabel = "Download/$fileName"
                                break
                            }
                        } catch (_: Exception) {}
                    }
                }

                // 3) MediaStore başarısız olduysa veya Android 9 ve altıysa doğrudan Download klasörüne yazmayı dene
                if (savedLocationLabel == null) {
                    try {
                        @Suppress("DEPRECATION")
                        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        if (downloadsDir != null) {
                            if (!downloadsDir.exists()) downloadsDir.mkdirs()
                            val outFile = File(downloadsDir, fileName)
                            outFile.writeBytes(jsonBytes)
                            if (outFile.exists() && outFile.length() > 0L) {
                                savedLocationLabel = "Download/$fileName"
                            }
                        }
                    } catch (_: Exception) {}
                }

                // 4) Android TV kutusu ortak Download klasörünü tamamen kilitlediyse uygulamanın kendi harici Download klasörüne yaz
                if (savedLocationLabel == null) {
                    try {
                        val appExtDownload = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                        if (appExtDownload != null) {
                            if (!appExtDownload.exists()) appExtDownload.mkdirs()
                            val outFile = File(appExtDownload, fileName)
                            outFile.writeBytes(jsonBytes)
                            if (outFile.exists() && outFile.length() > 0L) {
                                savedLocationLabel = "Android/data/$packageName/files/Download/$fileName (Hızlı Geri Yükle'de hazır)"
                            }
                        }
                    } catch (_: Exception) {}
                }

                // 5) Son güvence: uygulama içi yedek klasörü
                if (savedLocationLabel == null && appBackupFile != null) {
                    savedLocationLabel = "Uygulama İçi Yedekler/$fileName (Hızlı Geri Yükle'de hazır)"
                }

                if (savedLocationLabel == null) {
                    throw Exception("Cihaz depolama alanına yazılamadı.")
                }

                val finalMsg = "✅ Yedek kaydedildi: $savedLocationLabel"
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, finalMsg, Toast.LENGTH_LONG).show()
                    showBackupSettingsUI(restoreFocusIdx)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, "❌ Yedekleme hatası: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun saveBackupToUri(uri: Uri, restoreFocusIdx: Int) {
        activityIoScope.launch {
            try {
                val jsonString = buildBackupJsonString()
                contentResolver.openOutputStream(uri)?.use { it.write(jsonString.toByteArray(Charsets.UTF_8)) } ?: throw Exception("Seçilen konuma yazılamadı.")
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, "✅ Yedek seçilen konuma kaydedildi!", Toast.LENGTH_LONG).show()
                    showBackupSettingsUI(restoreFocusIdx)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, "❌ Kayıt hatası: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun restoreFromUri(uri: Uri, restoreFocusIdx: Int) {
        activityIoScope.launch {
            try {
                val jsonText = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: throw Exception("Dosya okunamadı.")
                val addedCount = applyBackupJsonString(jsonText, restoreFocusIdx)
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, if (addedCount > 0) "✅ Yedek geri yüklendi ($addedCount panel eklendi)." else "✅ Tüm ayarlar geri yüklendi!", Toast.LENGTH_LONG).show()
                    recreate()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, "❌ Geri yükleme hatası: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showCloudSyncDialog(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; applyThemedDialogBg(this); setPadding(36, 36, 36, 36); clipChildren = false; clipToPadding = false }
        container.addView(TextView(this).apply { text = "☁️ Bulut Senkronizasyonu (WebDAV)"; setTextColor(getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 16) })

        val currentUrl = prefs.getString("cloud_webdav_url", "") ?: ""
        val currentUser = prefs.getString("cloud_webdav_user", "") ?: ""
        val currentPass = prefs.getString("cloud_webdav_pass", "") ?: ""
        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun addCloudBtn(title: String, action: () -> Unit) {
            val btn = TextView(this).apply {
                text = title; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 22, 24, 22)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                setupFocusableButton(this) { action() }
            }
            container.addView(btn)
        }

        addCloudBtn("🌐 WebDAV Adresi: ${if (currentUrl.isNotBlank()) currentUrl else "Ayarla"}") {
            dialog.dismiss()
            showCustomInputDialog("🌐 WebDAV Sunucu Adresi", "https://webdav.yandex.com", currentUrl) { newUrl ->
                prefs.edit().putString("cloud_webdav_url", newUrl.trimEnd('/')).apply(); showCloudSyncDialog(restoreFocusIdx)
            }
        }
        addCloudBtn("👤 Kullanıcı Adı: ${if (currentUser.isNotBlank()) currentUser else "Ayarla"}") {
            dialog.dismiss()
            showCustomInputDialog("👤 Bulut Kullanıcı Adı", "E-posta veya kullanıcı adı", currentUser) { newUser ->
                prefs.edit().putString("cloud_webdav_user", newUser).apply(); showCloudSyncDialog(restoreFocusIdx)
            }
        }
        addCloudBtn("🔑 Uygulama Şifresi: ${if (currentPass.isNotBlank()) "••••••••" else "Ayarla"}") {
            dialog.dismiss()
            showCustomInputDialog("🔑 Bulut Şifresi", "WebDAV / Uygulama Şifresi", currentPass, false) { newPass ->
                prefs.edit().putString("cloud_webdav_pass", newPass).apply(); showCloudSyncDialog(restoreFocusIdx)
            }
        }
        addCloudBtn("⬆️ Buluta Yedekle (Şimdi Yükle)") { dialog.dismiss(); uploadBackupToWebDav(restoreFocusIdx) }
        addCloudBtn("⬇️ Buluttan Geri Yükle (İndir)") { dialog.dismiss(); downloadBackupFromWebDav(restoreFocusIdx) }
        addCloudBtn("✔ Kapat") { dialog.dismiss(); showBackupSettingsUI(restoreFocusIdx) }
        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    private fun uploadBackupToWebDav(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val baseUrl = (prefs.getString("cloud_webdav_url", "") ?: "").trim().trimEnd('/')
        val user = (prefs.getString("cloud_webdav_user", "") ?: "").trim()
        val pass = (prefs.getString("cloud_webdav_pass", "") ?: "").trim()
        if (baseUrl.isBlank()) { Toast.makeText(this, "Önce WebDAV bulut adresini girin.", Toast.LENGTH_LONG).show(); return }

        Toast.makeText(this, "☁️ Buluta yükleniyor...", Toast.LENGTH_SHORT).show()
        activityIoScope.launch {
            var conn: HttpURLConnection? = null
            try {
                val jsonBytes = buildBackupJsonString().toByteArray(Charsets.UTF_8)
                conn = (URL("$baseUrl/iptv_bulut_yedek.json").openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"; doOutput = true; connectTimeout = 15000; readTimeout = 15000
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    if (user.isNotBlank() || pass.isNotBlank()) {
                        setRequestProperty("Authorization", "Basic " + Base64.encodeToString("$user:$pass".toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    }
                }
                conn.outputStream.use { it.write(jsonBytes) }
                if (conn.responseCode in 200..299) {
                    withContext(Dispatchers.Main) { Toast.makeText(this@SettingsActivity, "✅ Bulut yedeği yüklendi!", Toast.LENGTH_LONG).show(); showBackupSettingsUI(restoreFocusIdx) }
                } else throw Exception("HTTP ${conn.responseCode}")
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { Toast.makeText(this@SettingsActivity, "❌ Yükleme hatası: ${e.localizedMessage}", Toast.LENGTH_LONG).show() }
            } finally { conn?.disconnect() }
        }
    }

    private fun downloadBackupFromWebDav(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val baseUrl = (prefs.getString("cloud_webdav_url", "") ?: "").trim().trimEnd('/')
        val user = (prefs.getString("cloud_webdav_user", "") ?: "").trim()
        val pass = (prefs.getString("cloud_webdav_pass", "") ?: "").trim()
        if (baseUrl.isBlank()) { Toast.makeText(this, "Önce WebDAV bulut adresini girin.", Toast.LENGTH_LONG).show(); return }

        Toast.makeText(this, "☁️ Buluttan indiriliyor...", Toast.LENGTH_SHORT).show()
        activityIoScope.launch {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("$baseUrl/iptv_bulut_yedek.json").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"; connectTimeout = 15000; readTimeout = 15000
                    if (user.isNotBlank() || pass.isNotBlank()) {
                        setRequestProperty("Authorization", "Basic " + Base64.encodeToString("$user:$pass".toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    }
                }
                if (conn.responseCode in 200..299) {
                    val jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val addedCount = applyBackupJsonString(jsonText, restoreFocusIdx)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SettingsActivity, if (addedCount > 0) "✅ Buluttan geri yüklendi ($addedCount panel eklendi)." else "✅ Bulut yedeği geri yüklendi!", Toast.LENGTH_LONG).show()
                        recreate()
                    }
                } else throw Exception("HTTP ${conn.responseCode}")
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { Toast.makeText(this@SettingsActivity, "❌ İndirme hatası: ${e.localizedMessage}", Toast.LENGTH_LONG).show() }
            } finally { conn?.disconnect() }
        }
    }

    private fun showRestoreBackupDialog(backupFiles: List<File>, restoreFocusIdx: Int) {
        if (backupFiles.isEmpty()) { Toast.makeText(this, "Uygulama içi yedek bulunamadı.", Toast.LENGTH_LONG).show(); return }
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; applyThemedDialogBg(this); setPadding(36, 36, 36, 36); clipChildren = false; clipToPadding = false }
        container.addView(TextView(this).apply { text = "♻️ Geri Yüklenecek Yedeği Seçin"; setTextColor(getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 20) })

        val scrollView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.5).toInt()); clipChildren = true; clipToPadding = true }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 8, 14, 8); clipChildren = false; clipToPadding = false }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val dateFmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        backupFiles.forEach { file ->
            val btn = TextView(this).apply {
                text = "📄 ${file.name}\n     🕒 ${dateFmt.format(Date(file.lastModified()))}  •  ${(file.length() / 1024L).coerceAtLeast(1L)} KB"
                textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f); setPadding(24, 20, 24, 20)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                setupFocusableButton(this) {
                    dialog.dismiss()
                    showCustomConfirmDialog("♻️ Yedekten Geri Yükle", "${file.name} geri yüklenecek. Devam edilsin mi?", "Evet, Geri Yükle", false) {
                        restoreFromBackupFile(file, restoreFocusIdx)
                    }
                }
            }
            listContainer.addView(btn)
        }
        scrollView.addView(listContainer)
        container.addView(scrollView)
        container.addView(TextView(this).apply { text = "Kapat"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20); gravity = Gravity.CENTER; setupFocusableButton(this) { dialog.dismiss() } })
        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    private fun restoreFromBackupFile(file: File, restoreFocusIdx: Int) {
        activityIoScope.launch {
            try {
                val added = applyBackupJsonString(file.readText(), restoreFocusIdx)
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, if (added > 0) "✅ Yedek geri yüklendi ($added panel eklendi)." else "✅ Ayarlar geri yüklendi!", Toast.LENGTH_LONG).show()
                    recreate()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { Toast.makeText(this@SettingsActivity, "❌ Hata: ${e.localizedMessage}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun getPanelEpgSummaryLabel(playlistId: Long): String {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val shift = NotificationCenterManager.getPanelTimeShift(this, playlistId)
        val shiftTag = "🕒 ${NotificationCenterManager.formatTimeShiftLabel(shift)}"
        val filePath = prefs.getString("panel_epg_file_$playlistId", "")?.trim().orEmpty()
        if (filePath.isNotEmpty() && File(filePath).exists()) {
            return "📁 Yerel EPG Dosyası Yüklü  •  $shiftTag"
        }
        val url = prefs.getString("panel_epg_url_$playlistId", "")?.trim().orEmpty()
        if (url.isNotEmpty()) {
            return "🌐 Özel EPG URL Ayarlı  •  $shiftTag"
        }
        return "🔄 Otomatik (Panelin Kendi EPG'si)  •  $shiftTag"
    }

    private fun showPerPanelEpgListDialog(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 36, 40, 36)
        }
        container.addView(TextView(this).apply {
            text = "📡 Panele Özel EPG Sistemi"
            setTextColor(getThemeFocusColorInt())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })
        container.addView(TextView(this).apply {
            text = "Her panelin EPG kaynağını ayrı ayrı ayarlayabilir, cihazdan .xml / .xml.gz dosyası yükleyebilirsiniz."
            setTextColor(dialogSubTextColor())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 13f)
            setPadding(0, 0, 0, 18)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.52).toInt()
            )
        }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 8, 14, 8); clipChildren = false; clipToPadding = false }
        listContainer.addView(TextView(this).apply {
            text = "⏳ Paneller yükleniyor..."
            setTextColor(dialogSubTextColor())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f)
            setPadding(12, 16, 12, 16)
        })
        scrollView.addView(listContainer)
        container.addView(scrollView)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        container.addView(TextView(this).apply {
            text = "✔ Kapat"
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
            setPadding(24, 20, 24, 20)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
            setupFocusableButton(this) {
                dialog.dismiss()
                showEpgSettingsUI(restoreFocusIdx)
            }
        })

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.74).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)

        activityIoScope.launch {
            val playlists = DatabaseHelper.getInstance(this@SettingsActivity).getAllPlaylists()
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                listContainer.removeAllViews()
                if (playlists.isEmpty()) {
                    listContainer.addView(TextView(this@SettingsActivity).apply {
                        text = "Henüz kayıtlı panel bulunmuyor."
                        setTextColor(dialogSubTextColor())
                        textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                        setPadding(12, 16, 12, 16)
                    })
                    return@withContext
                }
                playlists.forEach { pl ->
                    val alias = prefs.getString("panel_alias_${pl.id}", pl.name) ?: pl.name
                    val summary = getPanelEpgSummaryLabel(pl.id)
                    listContainer.addView(TextView(this@SettingsActivity).apply {
                        text = "📺 $alias\n     $summary"
                        textSize = UIHelper.getScaledSize(this@SettingsActivity, 14.5f)
                        setPadding(24, 20, 24, 20)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 12 }
                        setupFocusableButton(this) {
                            dialog.dismiss()
                            showSinglePanelEpgConfigDialog(pl.id, alias, returnCategory = 5)
                        }
                    })
                }
            }
        }
    }

    private fun showSinglePanelEpgConfigDialog(playlistId: Long, playlistName: String, returnCategory: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val currentUrl = prefs.getString("panel_epg_url_$playlistId", "") ?: ""
        val currentSummary = getPanelEpgSummaryLabel(playlistId)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 36, 40, 36)
        }
        container.addView(TextView(this).apply {
            text = "📅 Panel EPG Ayarı: $playlistName"
            setTextColor(getThemeFocusColorInt())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })
        container.addView(TextView(this).apply {
            text = "Aktif Kaynak: $currentSummary"
            setTextColor(dialogSubTextColor())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 13.5f)
            setPadding(0, 0, 0, 20)
        })

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun addOpt(label: String, action: () -> Unit) {
            container.addView(TextView(this).apply {
                text = label
                textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                setPadding(24, 22, 24, 22)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
                setupFocusableButton(this) { action() }
            })
        }

        val currentPanelShift = NotificationCenterManager.getPanelTimeShift(this, playlistId)
        val shiftValues = (-12..12).toList()
        val shiftLabels = shiftValues.map { NotificationCenterManager.formatTimeShiftLabel(it) }.toTypedArray()
        val currentShiftIdx = shiftValues.indexOf(currentPanelShift).let { if (it == -1) 12 else it }

        addOpt("🔄 Bu Panelin EPG'sini Şimdi Güncelle") {
            dialog.dismiss()
            Toast.makeText(this, "⏳ '$playlistName' EPG yayın akışı güncelleniyor...", Toast.LENGTH_SHORT).show()
            NotificationCenterManager.refreshPanelEpgAsync(this, playlistId) { ok, count ->
                if (isFinishing || isDestroyed) return@refreshPanelEpgAsync
                val msg = if (ok) {
                    if (count > 0) "✅ '$playlistName' EPG güncellendi ($count program yüklendi)"
                    else "✅ '$playlistName' EPG önbelleği yenilendi"
                } else {
                    "⚠️ '$playlistName' EPG güncellenirken hata oluştu"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                if (returnCategory == 1) showPlaylistManagementUI() else showEpgSettingsUI(2)
            }
        }

        addOpt("🕒 Bu Panelin EPG Saat Kaydırması: ${NotificationCenterManager.formatTimeShiftLabel(currentPanelShift)}") {
            dialog.dismiss()
            showSelectionDialog("🕒 $playlistName — EPG Saat Kaydırması", shiftLabels, currentShiftIdx, -1) { sel ->
                val chosen = shiftValues[sel]
                NotificationCenterManager.setPanelTimeShift(this, playlistId, chosen)
                Toast.makeText(
                    this,
                    "✅ '$playlistName' saat kaydırması: ${NotificationCenterManager.formatTimeShiftLabel(chosen)}",
                    Toast.LENGTH_SHORT
                ).show()
                showSinglePanelEpgConfigDialog(playlistId, playlistName, returnCategory)
            }
        }

        addOpt("📁 Cihazdan EPG Dosyası Yükle (.xml / .xml.gz)") {
            dialog.dismiss()
            launchPanelEpgFilePicker(playlistId, playlistName, returnCategory)
        }

        addOpt("🌐 Bu Panel İçin Özel EPG URL Gir (XMLTV)") {
            dialog.dismiss()
            showCustomInputDialog("🌐 $playlistName — EPG URL", "https://.../epg.xml veya .xml.gz", currentUrl) { newUrl ->
                val clean = newUrl.trim()
                if (clean.isNotEmpty()) {
                    try {
                        val oldFile = prefs.getString("panel_epg_file_$playlistId", "")
                        if (!oldFile.isNullOrBlank()) File(oldFile).delete()
                    } catch (_: Exception) {}
                    prefs.edit()
                        .putString("panel_epg_url_$playlistId", clean)
                        .remove("panel_epg_file_$playlistId")
                        .apply()
                    XtreamApiClient.clearPanelEpgCache(playlistId)
                    NotificationCenterManager.markPanelEpgUpdated(this, playlistId)
                    Toast.makeText(this, "✅ '$playlistName' için özel EPG URL kaydedildi", Toast.LENGTH_SHORT).show()
                }
                if (returnCategory == 1) showPlaylistManagementUI() else showEpgSettingsUI(2)
            }
        }

        addOpt("🔄 Panelin Kendi Varsayılan EPG'sine Dön") {
            dialog.dismiss()
            try {
                val oldFile = prefs.getString("panel_epg_file_$playlistId", "")
                if (!oldFile.isNullOrBlank()) File(oldFile).delete()
            } catch (_: Exception) {}
            prefs.edit()
                .remove("panel_epg_url_$playlistId")
                .remove("panel_epg_file_$playlistId")
                .apply()
            XtreamApiClient.clearPanelEpgCache(playlistId)
            Toast.makeText(this, "✅ '$playlistName' varsayılan EPG'ye döndürüldü", Toast.LENGTH_SHORT).show()
            if (returnCategory == 1) showPlaylistManagementUI() else showEpgSettingsUI(2)
        }

        addOpt("🧹 Bu Panelin EPG Önbelleğini Temizle") {
            dialog.dismiss()
            XtreamApiClient.clearPanelEpgCache(playlistId)
            Toast.makeText(this, "✅ '$playlistName' EPG önbelleği temizlendi", Toast.LENGTH_SHORT).show()
            if (returnCategory == 1) showPlaylistManagementUI() else showEpgSettingsUI(2)
        }

        addOpt("✔ Kapat") {
            dialog.dismiss()
        }

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.72).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showEpgSettingsUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val items = mutableListOf<SettingRowItem>()

        val isEpgEnabled = prefs.getBoolean("epg_enabled", true)
        items.add(SettingRowItem("epg_enabled", "📅 EPG (Yayın Akışı) Durumu: ${if (isEpgEnabled) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("📅 EPG (Yayın Akışı)", arrayOf("AÇIK", "KAPALI"), if (isEpgEnabled) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("epg_enabled", sel == 0).apply(); showEpgSettingsUI(idx)
            }
        })

        val intervalLabels = arrayOf("2 Saatte Bir", "Günlük (24 Saat)", "Haftalık (7 Gün)", "Aylık (30 Gün)")
        val intervalIdx = prefs.getInt("epg_update_interval_index", 0).coerceIn(0, intervalLabels.lastIndex)
        items.add(SettingRowItem("epg_interval", "🔄 EPG Güncelleme Aralığı: ${intervalLabels[intervalIdx]}") { idx ->
            showSelectionDialog("🔄 EPG Güncelleme Aralığı", intervalLabels, intervalIdx, idx) { sel ->
                prefs.edit().putInt("epg_update_interval_index", sel).apply()
                XtreamApiClient.clearEpgCache()
                Toast.makeText(this, "✅ EPG güncelleme aralığı: ${intervalLabels[sel]}", Toast.LENGTH_SHORT).show()
                showEpgSettingsUI(idx)
            }
        })

        items.add(SettingRowItem("epg_per_panel", "📡 Panele Özel EPG Sistemi (Saat Kaydırma / URL / Dosya)") { idx ->
            showPerPanelEpgListDialog(idx)
        })
        val customEpgUrl = prefs.getString("epg_custom_xmltv_url", "") ?: ""
        items.add(SettingRowItem("epg_url", "🌐 Genel Özel EPG (XMLTV) Adresi: ${if (customEpgUrl.isNotBlank()) "Ayarlandı" else "Otomatik (Panel EPG)"}") { idx ->
            showCustomInputDialog("🌐 Genel Özel EPG (XMLTV) Adresi", "https://.../epg.xml", customEpgUrl) { newUrl ->
                prefs.edit().putString("epg_custom_xmltv_url", newUrl).apply(); XtreamApiClient.clearEpgCache()
                Toast.makeText(this, "✅ EPG adresi kaydedildi", Toast.LENGTH_SHORT).show(); showEpgSettingsUI(idx)
            }
        })
        val pastDaysLabels = arrayOf("1 Gün (Varsayılan)", "2 Gün", "3 Gün", "5 Gün", "7 Gün")
        val pastDaysVals = intArrayOf(1, 2, 3, 5, 7)
        val curPastDays = prefs.getInt("epg_past_days", 1)
        val pastDaysIdx = pastDaysVals.indexOf(curPastDays).let { if (it == -1) 0 else it }
        items.add(SettingRowItem("epg_past_days", "⏪ Geçmiş EPG Gün Sayısı (Arşiv): ${pastDaysLabels[pastDaysIdx]}") { idx ->
            showSelectionDialog("⏪ Geçmiş EPG Gün Sayısı", pastDaysLabels, pastDaysIdx, idx) { sel ->
                prefs.edit().putInt("epg_past_days", pastDaysVals[sel]).apply()
                XtreamApiClient.clearEpgCache()
                Toast.makeText(this, "✅ Geçmiş EPG: ${pastDaysLabels[sel]}", Toast.LENGTH_SHORT).show()
                showEpgSettingsUI(idx)
            }
        })

        val futureDaysLabels = arrayOf("1 Gün", "2 Gün (Varsayılan)", "3 Gün", "5 Gün", "7 Gün")
        val futureDaysVals = intArrayOf(1, 2, 3, 5, 7)
        val curFutureDays = prefs.getInt("epg_future_days", 2)
        val futureDaysIdx = futureDaysVals.indexOf(curFutureDays).let { if (it == -1) 1 else it }
        items.add(SettingRowItem("epg_future_days", "⏩ Gelecek EPG Gün Sayısı: ${futureDaysLabels[futureDaysIdx]}") { idx ->
            showSelectionDialog("⏩ Gelecek EPG Gün Sayısı", futureDaysLabels, futureDaysIdx, idx) { sel ->
                prefs.edit().putInt("epg_future_days", futureDaysVals[sel]).apply()
                XtreamApiClient.clearEpgCache()
                Toast.makeText(this, "✅ Gelecek EPG: ${futureDaysLabels[sel]}", Toast.LENGTH_SHORT).show()
                showEpgSettingsUI(idx)
            }
        })

        val updateOnStartup = prefs.getBoolean("epg_update_on_startup", false)
        items.add(SettingRowItem("epg_update_startup", "🚀 Uygulama Açılışında EPG Güncelle: ${if (updateOnStartup) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🚀 Açılışta EPG Güncelle", arrayOf("AÇIK", "KAPALI (Önerilen)"), if (updateOnStartup) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("epg_update_on_startup", sel == 0).apply()
                showEpgSettingsUI(idx)
            }
        })

        val smartMatch = prefs.getBoolean("epg_smart_matching", true)
        items.add(SettingRowItem("epg_smart_match", "🧠 Akıllı Kanal-EPG Eşleştirme: ${if (smartMatch) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🧠 Akıllı Kanal-EPG Eşleştirme", arrayOf("AÇIK (Önerilen)", "KAPALI (Sadece Tam Eşleşme)"), if (smartMatch) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("epg_smart_matching", sel == 0).apply()
                XtreamApiClient.clearEpgCache()
                showEpgSettingsUI(idx)
            }
        })

        val timelineLabels = arrayOf("2 Saat", "3 Saat (Önerilen)", "4 Saat")
        val timelineVals = intArrayOf(2, 3, 4)
        val curTimeline = prefs.getInt("epg_timeline_hours", 3)
        val timelineIdx = timelineVals.indexOf(curTimeline).let { if (it == -1) 1 else it }
        items.add(SettingRowItem("epg_timeline_scale", "📏 TV Rehberi Zaman Çizelgesi Ölçeği: ${timelineLabels[timelineIdx]}") { idx ->
            showSelectionDialog("📏 TV Rehberi Zaman Çizelgesi", timelineLabels, timelineIdx, idx) { sel ->
                prefs.edit().putInt("epg_timeline_hours", timelineVals[sel]).apply()
                Toast.makeText(this, "✅ Zaman çizelgesi: ${timelineLabels[sel]}", Toast.LENGTH_SHORT).show()
                showEpgSettingsUI(idx)
            }
        })

        val progStyleLabels = arrayOf("İnce Çizgi (Varsayılan)", "Dolgulu (Kalın)", "Kapalı (Gizle)")
        val progStyleIdx = prefs.getInt("epg_progress_bar_style", 0).coerceIn(0, progStyleLabels.lastIndex)
        items.add(SettingRowItem("epg_progress_style", "📊 İlerleme Çubuğu Stili: ${progStyleLabels[progStyleIdx]}") { idx ->
            showSelectionDialog("📊 İlerleme Çubuğu Stili", progStyleLabels, progStyleIdx, idx) { sel ->
                prefs.edit().putInt("epg_progress_bar_style", sel).apply()
                showEpgSettingsUI(idx)
            }
        })

        val showArchiveBadge = prefs.getBoolean("epg_show_archive_badge", true)
        items.add(SettingRowItem("epg_archive_badge", "⏪ Arşiv (Catch-Up) Rozetini Göster: ${if (showArchiveBadge) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("⏪ Arşiv (Catch-Up) Rozeti", arrayOf("AÇIK (Önerilen)", "KAPALI"), if (showArchiveBadge) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("epg_show_archive_badge", sel == 0).apply()
                showEpgSettingsUI(idx)
            }
        })

        val catchupMarginLabels = arrayOf("Kapalı (Tam Saatinde)", "2 Dakika Önce Başlat", "5 Dakika Önce Başlat (Önerilen)", "10 Dakika Önce Başlat")
        val catchupMarginVals = intArrayOf(0, 2, 5, 10)
        val curCatchupMargin = prefs.getInt("epg_catchup_margin_min", 0)
        val catchupMarginIdx = catchupMarginVals.indexOf(curCatchupMargin).let { if (it == -1) 0 else it }
        items.add(SettingRowItem("epg_catchup_margin", "⏱️ Arşiv (Catch-Up) Geri Alma Payı: ${catchupMarginLabels[catchupMarginIdx]}") { idx ->
            showSelectionDialog("⏱️ Arşiv Geri Alma Payı", catchupMarginLabels, catchupMarginIdx, idx) { sel ->
                prefs.edit().putInt("epg_catchup_margin_min", catchupMarginVals[sel]).apply()
                SystemSettingsManager.refreshCachedNetworkValues(this)
                Toast.makeText(this, "✅ Arşiv geri alma payı: ${catchupMarginLabels[sel]}", Toast.LENGTH_SHORT).show()
                showEpgSettingsUI(idx)
            }
        })

        items.add(SettingRowItem("epg_clear", "🧹 Tüm EPG Önbelleğini Temizle ve Yenile") { idx ->
            XtreamApiClient.clearEpgCache(); Toast.makeText(this, "✅ EPG önbelleği temizlendi", Toast.LENGTH_SHORT).show(); showEpgSettingsUI(idx)
        })

        items.add(SettingRowItem("epg_reset", "🔄 EPG Ayarlarını Varsayılana Sıfırla") { idx ->
            showCustomConfirmDialog("🔄 EPG Ayarlarını Sıfırla", "EPG ayarları varsayılan değerlere döndürülecek. Devam edilsin mi?", "Evet, Sıfırla", true) {
                prefs.edit()
                    .remove("epg_enabled")
                    .remove("epg_update_interval_index")
                    .remove("epg_custom_xmltv_url")
                    .remove("epg_past_days")
                    .remove("epg_future_days")
                    .remove("epg_update_on_startup")
                    .remove("epg_smart_matching")
                    .remove("epg_timeline_hours")
                    .remove("epg_progress_bar_style")
                    .remove("epg_show_archive_badge")
                    .remove("epg_catchup_margin_min")
                    .remove("settings_order_epg")
                    .apply()
                XtreamApiClient.clearEpgCache()
                Toast.makeText(this, "✅ EPG ayarları varsayılana döndürüldü", Toast.LENGTH_SHORT).show()
                showEpgSettingsUI(idx)
            }
        })

        renderReorderableSettingsList("epg", items, restoreIndex) { showEpgSettingsUI(it) }
    }

    private fun getDashboardSectionLabel(key: String): String = when (key) {
        "live_matches" -> "⚽ Günün Maçları (Canlı & Yaklaşan)"
        "followed_series" -> "🔔 Takip Ettiğim Diziler"
        "apps" -> "📱 Yüklü Uygulamalar (APK)"
        "continue_watching" -> "⏯️ İzlemeye Devam Et"
        "recent_live" -> "📺 Son İzlenen Canlı Kanallar"
        "new_series" -> "🆕 Yeni Eklenen Diziler"
        "new_movies" -> "🎬 Yeni Eklenen Filmler"
        "favorites" -> "⭐ Favorilerim"
        else -> key
    }

    private fun showDashboardSettingsUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val defaultOrder = "live_matches,followed_series,apps,continue_watching,recent_live,new_series,new_movies,favorites"
        val items = mutableListOf<SettingRowItem>()

        items.add(SettingRowItem("dash_order", "🏠 Ana Sayfa Sıralaması ve Görünürlüğü (Düzenle / Taşı)") { idx -> showDashboardOrderDialog(idx) })
        val isFilterEnabled = prefs.getBoolean("dashboard_apps_filter_enabled", false)
        val selectedCount = prefs.getStringSet("dashboard_selected_apps", emptySet())?.size ?: 0
        items.add(SettingRowItem("dash_apps", "📱 Ana Sayfada Görünecek Uygulamaları Seç (${if (isFilterEnabled) "Seçili: $selectedCount Uygulama" else "Tümü Gösteriliyor"})") { idx -> showDashboardAppsSelectionDialog(idx) })
        val showSectionFrames = prefs.getBoolean("dashboard_section_frames_enabled", true)
        items.add(SettingRowItem("dash_section_frames", "🖼️ Yatay Sütun Çerçeveleri: ${if (showSectionFrames) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🖼️ Yatay Sütun Çerçeveleri", arrayOf("AÇIK (Çerçeveli Görünüm)", "KAPALI (Çerçevesiz)"), if (showSectionFrames) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("dashboard_section_frames_enabled", sel == 0).apply()
                DashboardActivity.clearDashboardCache()
                showDashboardSettingsUI(idx)
            }
        })
        val frameColorLabels = arrayOf(
            "Koyu Füme (Az Belirgin - Varsayılan)",
            "Ultra Koyu (Çok Hafif)",
            "Tema Rengi (Hafif)",
            "Gece Mavisi",
            "Koyu Altın",
            "Koyu Bordo"
        )
        val frameColorIdx = prefs.getInt("dashboard_section_frame_color", 0).coerceIn(0, frameColorLabels.lastIndex)
        items.add(SettingRowItem("dash_section_frame_color", "🎨 Yatay Sütun Çerçeve Rengi: ${frameColorLabels[frameColorIdx]}") { idx ->
            showSelectionDialog("🎨 Yatay Sütun Çerçeve Rengi", frameColorLabels, frameColorIdx, idx) { sel ->
                prefs.edit().putInt("dashboard_section_frame_color", sel).apply()
                DashboardActivity.clearDashboardCache()
                showDashboardSettingsUI(idx)
            }
        })
        val showInfoBar = prefs.getBoolean("dashboard_show_info_bar", true)
        items.add(SettingRowItem("dash_info_bar", "🕒 Üst Bilgi Çubuğu (Saat): ${if (showInfoBar) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🕒 Üst Bilgi Çubuğu", arrayOf("AÇIK", "KAPALI"), if (showInfoBar) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("dashboard_show_info_bar", sel == 0).apply(); showDashboardSettingsUI(idx)
            }
        })
        items.add(SettingRowItem("dash_clear_live", "🧹 Son İzlenen Canlı Kanalları Temizle") { idx ->
            showCustomConfirmDialog("🧹 Geçmişi Temizle", "Son izlenen canlı kanallar listesini temizlemek istiyor musunuz?", "Evet, Temizle", true) {
                prefs.edit().remove("recent_live_urls").remove("last_watched_channel_url").apply()
                Toast.makeText(this, "✅ Temizlendi", Toast.LENGTH_SHORT).show(); showDashboardSettingsUI(idx)
            }
        })
        items.add(SettingRowItem("dash_clear_vod", "🧹 İzlemeye Devam Et Geçmişini Temizle") { idx ->
            showCustomConfirmDialog("🧹 Geçmişi Temizle", "Yarıda kalan film ve dizi geçmişini temizlemek istiyor musunuz?", "Evet, Temizle", true) {
                val editor = prefs.edit()
                prefs.all.keys.filter { it.startsWith("resume_pos_") }.forEach { editor.remove(it) }
                editor.apply(); Toast.makeText(this, "✅ Temizlendi", Toast.LENGTH_SHORT).show(); showDashboardSettingsUI(idx)
            }
        })
        items.add(SettingRowItem("dash_reset", "🔄 Ana Sayfa Düzenini Varsayılana Sıfırla") { idx ->
            val editor = prefs.edit().putString("dashboard_sections_order", defaultOrder).putBoolean("dashboard_show_info_bar", true).putBoolean("dashboard_section_frames_enabled", true).putInt("dashboard_section_frame_color", 0).putBoolean("dashboard_apps_filter_enabled", false).remove("dashboard_selected_apps")
            defaultOrder.split(",").forEach { editor.putBoolean("dashboard_section_visible_$it", true) }
            editor.apply(); Toast.makeText(this, "✅ Sıfırlandı", Toast.LENGTH_SHORT).show(); showDashboardSettingsUI(idx)
        })

        renderReorderableSettingsList("dashboard", items, restoreIndex) { showDashboardSettingsUI(it) }
    }

    private fun getAllLaunchableAppsForSettings(): List<Pair<String, String>> {
        val pm = packageManager
        val appMap = LinkedHashMap<String, String>()
        fun collectByCategory(category: String) {
            val intent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(category) }
            val resolveInfos = try { pm.queryIntentActivities(intent, 0) } catch (e: Exception) { emptyList() }
            for (info in resolveInfos) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == packageName || appMap.containsKey(pkg)) continue
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isNotEmpty()) appMap[pkg] = label
            }
        }
        collectByCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        collectByCategory(Intent.CATEGORY_LAUNCHER)
        return appMap.entries.map { it.key to it.value }.sortedBy { it.second.lowercase(Locale("tr", "TR")) }
    }

    private fun showDashboardAppsSelectionDialog(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = getThemeFocusColorInt()
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        val allApps = getAllLaunchableAppsForSettings()
        if (allApps.isEmpty()) { Toast.makeText(this, "Uygulama bulunamadı.", Toast.LENGTH_SHORT).show(); return }

        val selectedPkgs = if (prefs.getBoolean("dashboard_apps_filter_enabled", false)) {
            (prefs.getStringSet("dashboard_selected_apps", emptySet()) ?: emptySet()).toMutableSet()
        } else allApps.map { it.first }.toMutableSet()

        val rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(36, 30, 36, 30)
            background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 24f; setColor(if (WallpaperThemeManager.isLightThemeActive(this@SettingsActivity)) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E")); setStroke(strokeWidth, focusColor) }
        }
        rootContainer.addView(TextView(this).apply { text = "📱 Ana Sayfada Görünecek Uygulamalar"; setTextColor(focusColor); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 16) })

        val topActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 16 } }
        val listScroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.52).toInt()); clipChildren = true; clipToPadding = true }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 8, 14, 8); clipChildren = false; clipToPadding = false }
        listScroll.addView(listContainer)
        val dialog = AlertDialog.Builder(this).setView(rootContainer).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun saveSelection() { prefs.edit().putBoolean("dashboard_apps_filter_enabled", true).putStringSet("dashboard_selected_apps", selectedPkgs.toSet()).apply() }
        fun renderAppRows() {
            listContainer.removeAllViews()
            allApps.forEach { (pkg, label) ->
                val rowBtn = TextView(this).apply {
                    text = if (selectedPkgs.contains(pkg)) "✅  $label" else "⬜  $label"
                    textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
                    setupFocusableButton(this) {
                        if (selectedPkgs.contains(pkg)) { selectedPkgs.remove(pkg); this.text = "⬜  $label" } else { selectedPkgs.add(pkg); this.text = "✅  $label" }
                        saveSelection()
                    }
                }
                listContainer.addView(rowBtn)
            }
        }
        topActions.addView(TextView(this).apply { text = "✅ Tümünü Seç"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f); gravity = Gravity.CENTER; setPadding(16, 18, 16, 18); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 10 }; setupFocusableButton(this) { selectedPkgs.clear(); selectedPkgs.addAll(allApps.map { it.first }); saveSelection(); renderAppRows() } })
        topActions.addView(TextView(this).apply { text = "🚫 Tümünü Temizle"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f); gravity = Gravity.CENTER; setPadding(16, 18, 16, 18); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 10 }; setupFocusableButton(this) { selectedPkgs.clear(); saveSelection(); renderAppRows() } })
        rootContainer.addView(topActions); rootContainer.addView(listScroll)
        rootContainer.addView(TextView(this).apply { text = "✔️  Kaydet ve Kapat"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); gravity = Gravity.CENTER; setPadding(24, 20, 24, 20); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 16 }; setupFocusableButton(this) { saveSelection(); dialog.dismiss(); showDashboardSettingsUI(restoreFocusIdx) } })
        renderAppRows(); dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.72).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showDashboardOrderDialog(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = getThemeFocusColorInt()
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        val defaultOrder = "live_matches,followed_series,apps,continue_watching,recent_live,new_series,new_movies,favorites"
        val orderList = (prefs.getString("dashboard_sections_order", defaultOrder) ?: defaultOrder).split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        if (!orderList.contains("followed_series")) orderList.add(0, "followed_series")
        if (!orderList.contains("live_matches")) orderList.add(0, "live_matches")
        var selectedPos = 0

        val rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(36, 32, 36, 32)
            background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 24f; setColor(if (WallpaperThemeManager.isLightThemeActive(this@SettingsActivity)) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E")); setStroke(strokeWidth, focusColor) }
        }
        val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.45f).apply { marginEnd = 24 } }
        leftCol.addView(TextView(this).apply { text = "🏠 Ana Sayfa Sıralaması"; setTextColor(focusColor); textSize = UIHelper.getScaledSize(this@SettingsActivity, 17f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(4, 0, 0, 18) })
        val listScroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.56).toInt()); clipChildren = true; clipToPadding = true }
        val itemsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listScroll.addView(itemsContainer); leftCol.addView(listScroll)

        val rightCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f) }
        rightCol.addView(TextView(this).apply { text = "🛠️ İşlemler"; setTextColor(focusColor); textSize = UIHelper.getScaledSize(this@SettingsActivity, 17f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(4, 0, 0, 18) })
        val dialog = AlertDialog.Builder(this).setView(rootContainer).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        lateinit var btnToggleVisibility: TextView
        fun updateToggleButtonText() {
            if (selectedPos in orderList.indices) {
                btnToggleVisibility.text = if (prefs.getBoolean("dashboard_section_visible_${orderList[selectedPos]}", true)) "👁️ Bölümü Gizle" else "👁️ Bölümü Göster"
            }
        }
        val dashRowViews = mutableListOf<TextView>()
        fun updateAllDashRowVisuals() {
            dashRowViews.forEachIndexed { idx, tv ->
                val isFocused = tv.hasFocus()
                val isSelected = (idx == selectedPos)
                when {
                    isFocused -> {
                        tv.background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                Color.argb(165, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                                Color.argb(45, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                            )
                        ).apply { cornerRadius = 14f; setStroke(strokeWidth, if (WallpaperThemeManager.isLightThemeActive(this@SettingsActivity)) focusColor else Color.WHITE) }
                        tv.setTextColor(dialogPrimaryTextColor())
                        tv.setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    isSelected -> {
                        tv.background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                Color.argb(75, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                                Color.argb(20, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                            )
                        ).apply { cornerRadius = 14f; setStroke(3, focusColor) }
                        tv.setTextColor(dialogPrimaryTextColor())
                        tv.setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    else -> {
                        tv.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 14f
                            setColor(dialogRowIdleBgColor())
                            setStroke(2, Color.argb(70, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
                        }
                        tv.setTextColor(dialogRowIdleTextColor())
                        tv.setTypeface(null, android.graphics.Typeface.NORMAL)
                    }
                }
            }
        }

        fun renderList(requestFocusOnSelected: Boolean = false) {
            itemsContainer.removeAllViews()
            dashRowViews.clear()
            orderList.forEachIndexed { index, key ->
                val isVisible = prefs.getBoolean("dashboard_section_visible_$key", true)
                val itemView = TextView(this).apply {
                    text = "${index + 1}. ${if (isVisible) "✅" else "🚫"}  ${getDashboardSectionLabel(key)}"
                    textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 22, 24, 22)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                    isFocusable = true; isFocusableInTouchMode = false; isClickable = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                }
                dashRowViews.add(itemView)
                val selectAction = {
                    selectedPos = index
                    updateToggleButtonText()
                    updateAllDashRowVisuals()
                }
                itemView.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) {
                        selectedPos = index
                        updateToggleButtonText()
                    }
                    updateAllDashRowVisuals()
                }
                itemView.setOnClickListener { selectAction() }
                itemView.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        selectAction(); true
                    } else false
                }
                itemsContainer.addView(itemView)
                if (requestFocusOnSelected && index == selectedPos) itemView.post { itemView.requestFocus() }
            }
            updateToggleButtonText()
            updateAllDashRowVisuals()
        }
        fun createActionBtn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 22, 24, 22); gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
            setupFocusableButton(this) { onClick() }
        }
        rightCol.addView(createActionBtn("▲  Yukarı Taşı") { if (selectedPos > 0) { val item = orderList.removeAt(selectedPos); selectedPos -= 1; orderList.add(selectedPos, item); prefs.edit().putString("dashboard_sections_order", orderList.joinToString(",")).apply(); renderList(false) } })
        rightCol.addView(createActionBtn("▼  Aşağı Taşı") { if (selectedPos < orderList.lastIndex) { val item = orderList.removeAt(selectedPos); selectedPos += 1; orderList.add(selectedPos, item); prefs.edit().putString("dashboard_sections_order", orderList.joinToString(",")).apply(); renderList(false) } })
        btnToggleVisibility = createActionBtn("👁️ Bölümü Gizle") { if (selectedPos in orderList.indices) { val key = orderList[selectedPos]; prefs.edit().putBoolean("dashboard_section_visible_$key", !prefs.getBoolean("dashboard_section_visible_$key", true)).apply(); DashboardActivity.clearDashboardCache(); renderList(false) } }
        rightCol.addView(btnToggleVisibility)
        rightCol.addView(createActionBtn("✔️  Kapat") { dialog.dismiss(); showDashboardSettingsUI(restoreFocusIdx) })
        rootContainer.addView(leftCol); rootContainer.addView(rightCol)
        renderList(true); dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.78).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    fun applyFocusStyle(view: View, isHighlighted: Boolean) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = getThemeFocusColorInt()
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 5; 2 -> 9; else -> 5 }

        if (view is TextView) {
            val isLight = WallpaperThemeManager.isLightThemeActive(this)
            val normalTextColor = if (isLight) Color.parseColor("#0F172A") else Color.parseColor("#E6EAF2")
            val focusedTextColor = if (isLight) Color.parseColor("#0B1120") else Color.WHITE
            if (isHighlighted) {
                view.background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(
                        Color.argb(if (isLight) 110 else 165, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                        Color.argb(if (isLight) 35 else 45, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                    )
                ).apply {
                    cornerRadius = 16f
                    setStroke(strokeWidth, if (isLight) focusColor else Color.WHITE)
                }
                view.setTextColor(focusedTextColor)
                view.setTypeface(null, android.graphics.Typeface.BOLD)
                if (!isLight) {
                    view.setShadowLayer(4f, 0f, 0f, Color.BLACK)
                } else {
                    view.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
                view.elevation = 10f
            } else {
                val subtleBorder = Color.argb(110, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                view.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f
                    setColor(if (isLight) Color.parseColor("#EBF1F7") else Color.parseColor("#161926"))
                    setStroke(2, subtleBorder)
                }
                view.setTextColor(normalTextColor)
                view.setTypeface(null, android.graphics.Typeface.NORMAL)
                view.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                view.elevation = 2f
            }
        }
    }

    private fun setupFocusableButton(view: View, onClick: () -> Unit) {
        view.isFocusable = true; view.isFocusableInTouchMode = false; view.isClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }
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
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) { onClick(); true } else false
        }
    }

    private fun navigateToMain(contentType: String) {
        val lastPlId = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getLong("last_active_playlist_id", -1L)
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra("SELECTED_TYPE", contentType)
            if (lastPlId > 0L) putExtra("PLAYLIST_ID", lastPlId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    private fun showCustomInputDialog(titleStr: String, hintStr: String, currentText: String, isPassword: Boolean = false, onSave: (String) -> Unit) {
        val focusColorStr = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; applyThemedDialogBg(this); setPadding(36, 36, 36, 36); clipChildren = false; clipToPadding = false }
        container.addView(TextView(this).apply { text = titleStr; setTextColor(getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) })
        val inputEdit = EditText(this).apply {
            setText(currentText); hint = hintStr; setHintTextColor(Color.GRAY); setTextColor(dialogPrimaryTextColor()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(32, 32, 32, 32)
            inputType = if (isPassword) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
            background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 12f; setColor(dialogInputBgColor()); setStroke(2, getThemeFocusColorInt()) }
            isSingleLine = true
        }
        container.addView(inputEdit)
        val btnContainer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 32, 0, 0) }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        btnContainer.addView(TextView(this).apply {
            text = LangHelper.t(this@SettingsActivity, "save"); textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20); gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 }
            setupFocusableButton(this) { val txt = inputEdit.text.toString().trim(); if (txt.isNotEmpty() || isPassword) { onSave(txt); dialog.dismiss() } }
        })
        btnContainer.addView(TextView(this).apply {
            text = LangHelper.t(this@SettingsActivity, "cancel"); textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20); gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 8 }
            setupFocusableButton(this) { dialog.dismiss() }
        })
        container.addView(btnContainer)
        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    private fun showCustomConfirmDialog(titleStr: String, messageStr: String, confirmBtnText: String = "Tamam", isDestructive: Boolean = false, onConfirm: (() -> Unit)? = null) {
        val focusColorStr = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; applyThemedDialogBg(this); setPadding(36, 36, 36, 36); clipChildren = false; clipToPadding = false }
        container.addView(TextView(this).apply { text = titleStr; setTextColor(if (isDestructive) Color.parseColor("#F44336") else getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 16) })
        container.addView(TextView(this).apply { text = messageStr; setTextColor(dialogSubTextColor()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(0, 0, 0, 32) })
        val btnContainer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        btnContainer.addView(TextView(this).apply {
            text = confirmBtnText; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20); gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = if (onConfirm != null) 8 else 0 }
            setupFocusableButton(this) { onConfirm?.invoke(); dialog.dismiss() }
        })
        if (onConfirm != null) {
            btnContainer.addView(TextView(this).apply {
                text = LangHelper.t(this@SettingsActivity, "cancel"); textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20); gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 8 }
                setupFocusableButton(this) { dialog.dismiss() }
            })
        }
        container.addView(btnContainer)
        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    private fun showGroupManagementUI() {
        val container = layoutRightContainer ?: return
        container.removeAllViews()
        val innerContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 16, 16, 28) }
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        innerContainer.addView(TextView(this).apply { text = "📁 Gruplar ve Kanal Listeleri"; setTextColor(getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) })
        container.addView(wrapWithScrollIndicators(innerContainer))

        activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(this@SettingsActivity)
            val playlists = dbHelper.getAllPlaylists()
            withContext(Dispatchers.Main) {
                if (playlists.isNotEmpty()) {
                    for (playlist in playlists) {
                        val customPanelName = prefs.getString("panel_alias_${playlist.id}", playlist.name) ?: playlist.name
                        val panelContainer = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
                        val groupsContainer = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL; visibility = if (expandedPanelIds.contains(playlist.id)) View.VISIBLE else View.GONE }
                        val panelBtn = TextView(this@SettingsActivity).apply {
                            text = if (expandedPanelIds.contains(playlist.id)) "▼  📌 Panel: $customPanelName" else "▶  📌 Panel: $customPanelName"
                            textSize = UIHelper.getScaledSize(this@SettingsActivity, 16f); setPadding(24, 24, 24, 24)
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 16 }
                        }
                        setupFocusableButton(panelBtn) {
                            if (groupsContainer.visibility == View.VISIBLE) { groupsContainer.visibility = View.GONE; panelBtn.text = "▶  📌 Panel: $customPanelName"; expandedPanelIds.remove(playlist.id) }
                            else { groupsContainer.visibility = View.VISIBLE; panelBtn.text = "▼  📌 Panel: $customPanelName"; expandedPanelIds.add(playlist.id) }
                        }
                        panelContainer.addView(panelBtn)
                        activityIoScope.launch {
                            val categories = dbHelper.getFilteredCategoriesByType(this@SettingsActivity, playlist.id, ContentType.LIVE)
                            val visibleCats = categories.filter { prefs.getBoolean("group_visible_${playlist.id}_$it", true) }
                            val hiddenCats = categories.filter { !prefs.getBoolean("group_visible_${playlist.id}_$it", true) }
                            withContext(Dispatchers.Main) {
                                if (visibleCats.isNotEmpty()) {
                                    visibleCats.forEach { catName ->
                                        val groupBtn = TextView(this@SettingsActivity).apply { text = "      📁 $catName"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f); setPadding(64, 24, 24, 24); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 } }
                                        setupFocusableButton(groupBtn) { showGroupOptionsDialog(playlist.id, catName, customPanelName) }
                                        groupsContainer.addView(groupBtn)
                                    }
                                } else groupsContainer.addView(TextView(this@SettingsActivity).apply { text = "      Görünür grup bulunmuyor."; setTextColor(Color.GRAY); textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f); setPadding(64, 8, 16, 16) })
                                if (hiddenCats.isNotEmpty()) {
                                    val hiddenBtn = TextView(this@SettingsActivity).apply { text = "      👁️ Gizlenen Grupları Göster (${hiddenCats.size})"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f); setPadding(64, 24, 24, 24); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 } }
                                    setupFocusableButton(hiddenBtn) { showHiddenGroupsCustomDialog(playlist.id, customPanelName, hiddenCats, panelBtn) }
                                    groupsContainer.addView(hiddenBtn, 0)
                                }
                            }
                        }
                        panelContainer.addView(groupsContainer); innerContainer.addView(panelContainer)
                    }
                } else innerContainer.addView(TextView(this@SettingsActivity).apply { text = "Henüz yüklü panel bulunmuyor."; setTextColor(Color.WHITE); textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f) })
            }
        }
    }

    private fun showHiddenGroupsCustomDialog(playlistId: Long, panelName: String, hiddenGroups: List<String>, focusReturnBtn: TextView) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; applyThemedDialogBg(this); setPadding(36, 36, 36, 36); clipChildren = false; clipToPadding = false }
        container.addView(TextView(this).apply { text = "👁️ Gizlenen Gruplar:\n$panelName"; setTextColor(getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) })
        val scrollView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f); clipChildren = true; clipToPadding = true }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 8, 14, 8); clipChildren = false; clipToPadding = false }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        hiddenGroups.forEach { catName ->
            listContainer.addView(TextView(this).apply {
                text = "👁️ Geri Getir: $catName"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 24, 24, 24)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                setupFocusableButton(this) { prefs.edit().putBoolean("group_visible_${playlistId}_$catName", true).apply(); dialog.dismiss(); showGroupManagementUI(); focusReturnBtn.postDelayed({ focusReturnBtn.requestFocus() }, 100) }
            })
        }
        listContainer.addView(TextView(this).apply { text = "Kapat"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20); gravity = Gravity.CENTER; setupFocusableButton(this) { dialog.dismiss() } })
        scrollView.addView(listContainer); container.addView(scrollView); dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    private fun normalizeMacForEdit(rawMac: String): String {
        val hexOnly = rawMac.replace(Regex("[^0-9a-fA-F]"), "").uppercase(Locale.US)
        if (hexOnly.length != 12) return rawMac.trim().uppercase(Locale.US)
        return hexOnly.chunked(2).joinToString(":")
    }

    private fun parseXtreamFieldsForEdit(rawUrl: String): Triple<String, String, String>? {
        val trimmed = rawUrl.trim()
        if (trimmed.startsWith("xtream://", ignoreCase = true)) {
            val body = trimmed.substringAfter("://")
            val user = body.substringBefore(":", "")
            val pass = body.substringAfter(":", "")
            return Triple("", user, pass)
        }
        return try {
            val uri = Uri.parse(trimmed)
            val scheme = uri.scheme ?: return null
            val authority = uri.authority ?: return null
            val serverBase = "$scheme://$authority"
            val qUser = uri.getQueryParameter("username")?.trim().orEmpty()
            val qPass = uri.getQueryParameter("password")?.trim().orEmpty()
            if (qUser.isNotEmpty() || qPass.isNotEmpty()) {
                return Triple(serverBase, qUser, qPass)
            }
            val segs = uri.pathSegments ?: emptyList()
            if (segs.size >= 3 && (segs[0].equals("live", true) || segs[0].equals("movie", true) || segs[0].equals("series", true))) {
                Triple(serverBase, segs[1], segs[2])
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun showEditPanelDetailsDialog(playlistId: Long, fallbackName: String) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { getThemeFocusColorInt() } catch (_: Exception) { Color.parseColor("#00E5FF") }

        activityIoScope.launch {
            val db = DatabaseHelper.getInstance(this@SettingsActivity)
            val playlist = db.getAllPlaylists().firstOrNull { it.id == playlistId }
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (playlist == null) {
                    Toast.makeText(this@SettingsActivity, "❌ Panel bulunamadı", Toast.LENGTH_SHORT).show()
                    return@withContext
                }

                val currentAlias = prefs.getString("panel_alias_$playlistId", playlist.name) ?: playlist.name
                val rawUrl = playlist.urlOrPath.trim()
                val isStalker = rawUrl.startsWith("stalker://", ignoreCase = true) ||
                        playlist.type.equals("STALKER", ignoreCase = true)
                val parsedXtream = if (!isStalker) parseXtreamFieldsForEdit(rawUrl) else null
                val isXtream = !isStalker && (parsedXtream != null || playlist.type.equals("XTREAM", ignoreCase = true))

                val container = LinearLayout(this@SettingsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    applyThemedDialogBg(this)
                    setPadding(36, 36, 36, 36)
                    clipChildren = false
                    clipToPadding = false
                }

                container.addView(TextView(this@SettingsActivity).apply {
                    text = "✏️ Paneli Düzenle"
                    setTextColor(focusColor)
                    textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setPadding(0, 0, 0, 8)
                })

                container.addView(TextView(this@SettingsActivity).apply {
                    text = when {
                        isStalker -> "Tür: Stalker Portal (URL ve MAC adresini düzenleyebilirsiniz)"
                        isXtream -> "Tür: Xtream API (URL, Kullanıcı Adı ve Şifreyi düzenleyebilirsiniz)"
                        else -> "Tür: M3U / Panel Bağlantısı (Ad ve URL adresini düzenleyebilirsiniz)"
                    }
                    setTextColor(dialogMutedTextColor())
                    textSize = UIHelper.getScaledSize(this@SettingsActivity, 12.5f)
                    setPadding(0, 0, 0, 16)
                })

                val scroll = ScrollView(this@SettingsActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                val formLayout = LinearLayout(this@SettingsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                }

                fun addField(label: String, initialValue: String, hintText: String): EditText {
                    formLayout.addView(TextView(this@SettingsActivity).apply {
                        text = label
                        setTextColor(dialogSubTextColor())
                        textSize = UIHelper.getScaledSize(this@SettingsActivity, 13f)
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setPadding(4, 10, 4, 6)
                    })
                    val edit = EditText(this@SettingsActivity).apply {
                        setText(initialValue)
                        hint = hintText
                        setHintTextColor(Color.GRAY)
                        setTextColor(dialogPrimaryTextColor())
                        textSize = UIHelper.getScaledSize(this@SettingsActivity, 14.5f)
                        setPadding(24, 22, 24, 22)
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        isSingleLine = true
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 12f
                            setColor(dialogInputBgColor())
                            setStroke(2, focusColor)
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 8 }
                    }
                    formLayout.addView(edit)
                    return edit
                }

                val edtName = addField("Panel Adı", currentAlias, "Panel adı")
                var edtUrl: EditText? = null
                var edtUser: EditText? = null
                var edtPass: EditText? = null
                var edtMac: EditText? = null

                when {
                    isStalker -> {
                        val stalkerCreds = StalkerApiClient().parseCredentials(rawUrl)
                        edtUrl = addField("Stalker Portal URL", stalkerCreds?.portalUrl ?: rawUrl, "http://portal-adresi:port/c/")
                        edtMac = addField("MAC Adresi", stalkerCreds?.mac ?: "", "00:1A:79:XX:XX:XX")
                    }
                    isXtream -> {
                        val (host, user, pass) = parsedXtream ?: Triple(rawUrl, "", "")
                        edtUrl = addField("Sunucu URL Adresi", host, "http://sunucu:port")
                        edtUser = addField("Kullanıcı Adı", user, "Kullanıcı adı")
                        edtPass = addField("Şifre", pass, "Şifre")
                    }
                    else -> {
                        edtUrl = addField("Panel / M3U URL Adresi", rawUrl, "http://...")
                    }
                }

                scroll.addView(formLayout)
                container.addView(scroll)

                val dialog = AlertDialog.Builder(this@SettingsActivity).setView(container).create()
                dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

                val btnRow = LinearLayout(this@SettingsActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 22, 0, 0)
                }

                btnRow.addView(TextView(this@SettingsActivity).apply {
                    text = "💾 Kaydet ve Çık"
                    textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                    setPadding(24, 20, 24, 20)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 }
                    setupFocusableButton(this) {
                        val newName = edtName.text.toString().trim().ifEmpty { fallbackName }
                        val newUrlFinal = when {
                            isStalker -> {
                                val pUrl = edtUrl?.text?.toString()?.trim().orEmpty()
                                val mac = normalizeMacForEdit(edtMac?.text?.toString()?.trim().orEmpty())
                                if (pUrl.isEmpty() || mac.isEmpty()) {
                                    Toast.makeText(this@SettingsActivity, "⚠️ Portal URL ve MAC adresi boş olamaz", Toast.LENGTH_SHORT).show()
                                    return@setupFocusableButton
                                }
                                "stalker://$mac|$pUrl"
                            }
                            isXtream -> {
                                val host = edtUrl?.text?.toString()?.trim()?.trimEnd('/').orEmpty()
                                val user = edtUser?.text?.toString()?.trim().orEmpty()
                                val pass = edtPass?.text?.toString()?.trim().orEmpty()
                                if (user.isEmpty() || pass.isEmpty()) {
                                    Toast.makeText(this@SettingsActivity, "⚠️ Kullanıcı adı ve şifre boş olamaz", Toast.LENGTH_SHORT).show()
                                    return@setupFocusableButton
                                }
                                if (host.isEmpty()) {
                                    "xtream://$user:$pass"
                                } else if (host.contains("username=", true)) {
                                    host
                                } else {
                                    "$host/get.php?username=$user&password=$pass&type=m3u_plus&output=ts"
                                }
                            }
                            else -> {
                                val u = edtUrl?.text?.toString()?.trim().orEmpty()
                                if (u.isEmpty()) {
                                    Toast.makeText(this@SettingsActivity, "⚠️ Panel URL adresi boş olamaz", Toast.LENGTH_SHORT).show()
                                    return@setupFocusableButton
                                }
                                u
                            }
                        }

                        val updated = playlist.copy(name = newName, urlOrPath = newUrlFinal)
                        activityIoScope.launch {
                            db.updatePlaylist(updated)
                            prefs.edit().putString("panel_alias_$playlistId", newName).apply()
                            MainActivity.clearMemoryCache()
                            DashboardActivity.clearDashboardCache()
                            XtreamApiClient.clearPanelEpgCache(playlistId)
                            withContext(Dispatchers.Main) {
                                dialog.dismiss()
                                Toast.makeText(this@SettingsActivity, "✅ Panel bilgileri güncellendi", Toast.LENGTH_SHORT).show()
                                showPlaylistManagementUI()
                            }
                        }
                    }
                })

                btnRow.addView(TextView(this@SettingsActivity).apply {
                    text = "İptal"
                    textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                    setPadding(24, 20, 24, 20)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 8 }
                    setupFocusableButton(this) { dialog.dismiss() }
                })

                container.addView(btnRow)
                dialog.show(); LangHelper.attachAutoTranslate(this@SettingsActivity, dialog.window?.decorView)
                dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.74).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        }
    }

    private fun showGroupOptionsDialog(playlistId: Long, groupName: String, panelName: String) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val isPinned = prefs.getBoolean("group_pinned_${playlistId}_$groupName", false)
        val isHidden = !prefs.getBoolean("group_visible_${playlistId}_$groupName", true)
        val currentPin = prefs.getString("group_pin_${playlistId}_$groupName", "")
        val isLocked = !currentPin.isNullOrEmpty()
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; applyThemedDialogBg(this); setPadding(36, 36, 36, 36); clipChildren = false; clipToPadding = false }
        container.addView(TextView(this).apply { text = "⚙️ Grup Ayarları:\n$panelName ➔ $groupName"; setTextColor(getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) })
        val scrollView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f); clipChildren = true; clipToPadding = true }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 8, 14, 8); clipChildren = false; clipToPadding = false }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val options = listOf(
            (if (isPinned) "☆ Sabitlemeyi Kaldır" else "⭐ Favoriye Al / Sabitle") to { prefs.edit().putBoolean("group_pinned_${playlistId}_$groupName", !isPinned).apply(); dialog.dismiss() },
            (if (isHidden) "👁️ Grubu Görünür Yap" else "👁️‍🗨️ Grubu Gizle") to { prefs.edit().putBoolean("group_visible_${playlistId}_$groupName", isHidden).apply(); dialog.dismiss(); showGroupManagementUI() },
            (if (isLocked) "🔓 Ebeveyn Kilidini Kaldır" else "🔒 Ebeveyn Kilidi Koy") to {
                dialog.dismiss()
                showCustomInputDialog(if (isLocked) "🔓 Grup Kilidini Kaldır" else "🔒 Gruba Kilit Koy", if (isLocked) "Mevcut PIN" else "Yeni 4 Haneli PIN", "", true) { enteredPin ->
                    if (isLocked) { if (enteredPin == currentPin) prefs.edit().remove("group_pin_${playlistId}_$groupName").apply() else Toast.makeText(this, "❌ Hatalı şifre", Toast.LENGTH_SHORT).show() }
                    else { if (enteredPin.length >= 4) prefs.edit().putString("group_pin_${playlistId}_$groupName", enteredPin).apply() else Toast.makeText(this, "En az 4 hane olmalı", Toast.LENGTH_SHORT).show() }
                }
            },
            "✏️ Grubu Yeniden Adlandır" to {
                dialog.dismiss()
                showCustomInputDialog("✏️ Grubu Yeniden Adlandır", "Yeni İsim", prefs.getString("group_alias_${playlistId}_$groupName", groupName) ?: groupName) { newName ->
                    prefs.edit().putString("group_alias_${playlistId}_$groupName", newName).apply(); showGroupManagementUI()
                }
            }
        )
        options.forEach { (textStr, action) ->
            listContainer.addView(TextView(this).apply { text = textStr; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 24, 24, 24); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }; setupFocusableButton(this) { action() } })
        }
        listContainer.addView(TextView(this).apply { text = "Kapat"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20); gravity = Gravity.CENTER; setupFocusableButton(this) { dialog.dismiss() } })
        scrollView.addView(listContainer); container.addView(scrollView); dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    private fun showPlaylistManagementUI() {
        val container = layoutRightContainer ?: return
        lockLeftCategoryFocusBriefly(350L)
        container.removeAllViews()
        val innerContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 16, 16, 16); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT) }
        val focusColor = getThemeFocusColorInt()

        val topActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 20 }
        }
        topActionRow.addView(TextView(this).apply {
            text = "+ Yeni Oynatma Listesi Ekle"
            setTextColor(focusColor)
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f)
            gravity = Gravity.CENTER
            setPadding(20, 16, 20, 16)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 10 }
            setupFocusableButton(this) { AddPlaylistDialog(this@SettingsActivity) { showPlaylistManagementUI() }.show() }
        })
        topActionRow.addView(TextView(this).apply {
            text = "⚡ Panel Hız ve Sağlık Testi"
            setTextColor(focusColor)
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f)
            gravity = Gravity.CENTER
            setPadding(20, 16, 20, 16)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 10 }
            setupFocusableButton(this) { showPanelSpeedTestDialog(null) }
        })
        innerContainer.addView(topActionRow)
        innerContainer.addView(TextView(this).apply {
            text = "👁️ Gizlenen Panelleri Göster"
            setTextColor(focusColor)
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f)
            gravity = Gravity.CENTER
            setPadding(20, 16, 20, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 20 }
            setupFocusableButton(this) { showHiddenPanelsDialog() }
        })
        val recyclerView = RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            layoutManager = LinearLayoutManager(this@SettingsActivity)
        }
        innerContainer.addView(recyclerView)
        container.addView(innerContainer)
        attachRecyclerScrollIndicators(recyclerView)

        activityIoScope.launch {
            val playlists = DatabaseHelper.getInstance(this@SettingsActivity).getAllPlaylists().distinctBy { it.id }.toMutableList()
            withContext(Dispatchers.Main) { recyclerView.adapter = PlaylistAdapter(playlists) { showPlaylistOptionsDialog(it.id, it.name) } }
        }
    }

    private fun showHiddenPanelsDialog() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        activityIoScope.launch {
            val allPlaylists = DatabaseHelper.getInstance(this@SettingsActivity).getAllPlaylists().distinctBy { it.id }
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                val hiddenPanels = allPlaylists.filter { prefs.getBoolean("panel_hidden_${it.id}", false) }
                if (hiddenPanels.isEmpty()) {
                    Toast.makeText(this@SettingsActivity, "Gizlenmiş panel bulunmuyor.", Toast.LENGTH_SHORT).show()
                    return@withContext
                }
                val container = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL; applyThemedDialogBg(this); setPadding(40, 40, 40, 40) }
                container.addView(TextView(this@SettingsActivity).apply { text = "👁️ Gizlenen Paneller"; setTextColor(getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) })
                val scrollView = ScrollView(this@SettingsActivity).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
                val listContainer = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL }
                val dialog = AlertDialog.Builder(this@SettingsActivity).setView(container).create()
                dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                hiddenPanels.forEach { playlist ->
                    val panelName = prefs.getString("panel_alias_${playlist.id}", playlist.name) ?: playlist.name
                    listContainer.addView(TextView(this@SettingsActivity).apply {
                        text = "👁️ Geri Getir: $panelName"
                        textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 24, 24, 24)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                        setupFocusableButton(this) {
                            prefs.edit().putBoolean("panel_hidden_${playlist.id}", false).apply()
                            dialog.dismiss()
                            showPlaylistManagementUI()
                        }
                    })
                }
                listContainer.addView(TextView(this@SettingsActivity).apply { text = "Kapat"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20); gravity = Gravity.CENTER; setupFocusableButton(this) { dialog.dismiss() } })
                scrollView.addView(listContainer); container.addView(scrollView); dialog.show(); LangHelper.attachAutoTranslate(this@SettingsActivity, dialog.window?.decorView)
            }
        }
    }

    private fun showPlaylistOptionsDialog(playlistId: Long, playlistName: String) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val isPinned = prefs.getBoolean("panel_pinned_$playlistId", false)
        val isHidden = prefs.getBoolean("panel_hidden_$playlistId", false)
        val currentFreq = prefs.getInt("panel_update_freq_$playlistId", 0)
        val freqText = when (currentFreq) {
            1 -> "Her Açılışta"
            2 -> "Haftada Bir (Arka Plan)"
            3 -> "15 Günde Bir (Arka Plan)"
            4 -> "6 Saatte Bir (Arka Plan)"
            5 -> "12 Saatte Bir (Arka Plan)"
            6 -> "Günlük / 24 Saat (Arka Plan)"
            else -> "Manuel"
        }
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; applyThemedDialogBg(this); setPadding(36, 36, 36, 36); clipChildren = false; clipToPadding = false }
        container.addView(TextView(this).apply { text = "⚙️ Panel İşlemleri:\n$playlistName"; setTextColor(getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 18f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) })
        val scrollView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f); clipChildren = true; clipToPadding = true }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 8, 14, 8); clipChildren = false; clipToPadding = false }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val options = listOf(
            (if (isPinned) "☆ Sabitlemeyi Kaldır" else "⭐ Favoriye Al / Sabitle") to { prefs.edit().putBoolean("panel_pinned_$playlistId", !isPinned).apply(); dialog.dismiss(); showPlaylistManagementUI() },
            (if (isHidden) "👁️ Paneli Görünür Yap" else "👁️‍🗨️ Paneli Gizle") to { prefs.edit().putBoolean("panel_hidden_$playlistId", !isHidden).apply(); dialog.dismiss(); showPlaylistManagementUI() },
            "🕒 Güncelleme Sıklığı: $freqText" to {
                dialog.dismiss()
                val freqOptions = arrayOf(
                    "Sadece Manuel Güncelle",
                    "Her Açılışta",
                    "Haftada Bir (Uygulama Kapalıyken de)",
                    "15 Günde Bir (Uygulama Kapalıyken de)",
                    "6 Saatte Bir (Arka Plan • Pil Dostu)",
                    "12 Saatte Bir (Arka Plan • Önerilen)",
                    "Günlük / 24 Saatte Bir (Arka Plan)"
                )
                showSelectionDialog("🕒 Panel Güncelleme Sıklığı", freqOptions, currentFreq.coerceIn(0, freqOptions.lastIndex), -1) { sel ->
                    prefs.edit().putInt("panel_update_freq_$playlistId", sel).apply()
                    PanelUpdateScheduler.schedule(this)
                    Toast.makeText(this, "✅ Panel güncelleme sıklığı kaydedildi", Toast.LENGTH_SHORT).show()
                    showPlaylistManagementUI()
                }
            },
            "🔄 Paneli Şimdi Güncelle" to { dialog.dismiss(); try { startActivity(Intent(this, PanelUpdateActivity::class.java).apply { putExtra("PLAYLIST_ID", playlistId); putExtra("PLAYLIST_NAME", playlistName) }) } catch (_: Exception) {} },
            "⚡ Bu Paneli Hız ve Sağlık Testine Sok" to { dialog.dismiss(); showPanelSpeedTestDialog(playlistId) },
            "🩺 Bozuk / Çalışmayan Kanalları Tara" to {
                dialog.dismiss()
                ChannelHealthScanner.scanGroupOrPanel(this, playlistId, null) {
                    showPlaylistManagementUI()
                }
            },
            "📅 Panel EPG Ayarları (Güncelle / Saat Kaydırma / Kaynak)" to { dialog.dismiss(); showSinglePanelEpgConfigDialog(playlistId, playlistName, returnCategory = 1) },
            "✏️ Paneli Düzenle" to { dialog.dismiss(); showEditPanelDetailsDialog(playlistId, playlistName) },
            "🗑️ Paneli Sil" to {
                dialog.dismiss()
                showCustomConfirmDialog("⚠️ Paneli Sil", "Bu paneli kalıcı olarak silmek istiyor musunuz?", "Evet, Sil", true) {
                    activityIoScope.launch { DatabaseHelper.getInstance(this@SettingsActivity).deletePlaylist(playlistId); withContext(Dispatchers.Main) { showPlaylistManagementUI() } }
                }
            },
            "ℹ️ Panel Bilgileri & Aktif Kullanıcılar" to {
                dialog.dismiss()
                Toast.makeText(this, "⏳ Sunucu ve aktif bağlantı sayısı sorgulanıyor...", Toast.LENGTH_SHORT).show()
                activityIoScope.launch {
                    val pl = DatabaseHelper.getInstance(this@SettingsActivity).getAllPlaylists().firstOrNull { it.id == playlistId }
                    val accInfo = if (pl != null) XtreamApiClient().fetchAccountInfo(pl.urlOrPath, forceRefresh = true) else null
                    withContext(Dispatchers.Main) {
                        if (isFinishing || isDestroyed) return@withContext
                        val msg = if (accInfo != null) {
                            val warningLine = when {
                                accInfo.activeCons > 1 -> "\n\n⚠️ DİKKAT: Bu paneli şu an ${accInfo.activeCons} cihaz aynı anda kullanıyor (başka biri izliyor olabilir)!"
                                accInfo.activeCons == 1 -> "\n\n✅ Şu an yalnızca 1 cihaz aktif."
                                else -> "\n\n✅ Şu an aktif izleyen cihaz yok."
                            }
                            "Panel Adı: $playlistName\n" +
                                    "Hesap Durumu: ${accInfo.status}\n" +
                                    "Bitiş Tarihi: ${accInfo.expDate}\n" +
                                    "Anlık Aktif Bağlantı: ${accInfo.activeCons} / ${accInfo.maxConnections} cihaz" +
                                    warningLine
                        } else {
                            "Panel Adı: $playlistName\n" +
                                    "Tür: ${pl?.type ?: "M3U / Portal"}\n" +
                                    "Bitiş Tarihi: ${pl?.expDate?.ifBlank { "Belirtilmemiş" } ?: "Belirtilmemiş"}\n\n" +
                                    "ℹ️ Bu panel türünde (M3U veya Stalker) sunucu anlık aktif cihaz sayısını paylaşmıyor."
                        }
                        showCustomConfirmDialog("📡 Sunucu ve Aktif Bağlantı Bilgisi", msg, "Kapat", accInfo != null && accInfo.activeCons > 1, null)
                    }
                }
            }
        )
        options.forEach { (textStr, action) ->
            listContainer.addView(TextView(this).apply { text = textStr; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 24, 24, 24); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }; setupFocusableButton(this) { action() } })
        }
        listContainer.addView(TextView(this).apply { text = "Kapat"; textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f); setPadding(24, 20, 24, 20); gravity = Gravity.CENTER; setupFocusableButton(this) { dialog.dismiss() } })
        scrollView.addView(listContainer); container.addView(scrollView); dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }


    // =========================================================================
    // ⚡ TEK TUŞLA PANEL HIZ VE SAĞLIK TESTİ
    // =========================================================================
    private fun showPanelSpeedTestDialog(singlePlaylistId: Long?) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(dpToPx(24), dpToPx(20), dpToPx(24), dpToPx(20))
        }

        container.addView(TextView(this).apply {
            text = "⚡ Panel Hız ve Sağlık Testi"
            setTextColor(getThemeFocusColorInt())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 19f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dpToPx(6))
        })

        // TV'lerde emoji renk sorunu olmaması için gerçek çizilmiş renkli noktalarla açıklama çubuğu
        val legendRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpToPx(14) }
        }
        fun addLegendItem(dotHex: String, label: String) {
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dpToPx(11), dpToPx(11)).apply { marginEnd = dpToPx(5) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(dotHex))
                }
            }
            val tv = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor(dotHex))
                textSize = UIHelper.getScaledSize(this@SettingsActivity, 12f)
                setTypeface(null, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dpToPx(14) }
            }
            legendRow.addView(dot)
            legendRow.addView(tv)
        }
        addLegendItem("#00E676", "Hızlı (<400ms)")
        addLegendItem("#FFD600", "Orta (400-1200ms)")
        addLegendItem("#FF9100", "Yavaş")
        addLegendItem("#FF5252", "Kapalı")
        container.addView(legendRow)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.52).toInt()
            )
        }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 8, 14, 8); clipChildren = false; clipToPadding = false }
        scrollView.addView(listContainer)
        container.addView(scrollView)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnClose = TextView(this).apply {
            text = "✔ Kapat"
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
            setPadding(24, 20, 24, 20)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dpToPx(12) }
            setupFocusableButton(this) { dialog.dismiss() }
        }
        container.addView(btnClose)

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.78).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        btnClose.post { btnClose.requestFocus() }

        activityIoScope.launch {
            val all = DatabaseHelper.getInstance(this@SettingsActivity).getAllPlaylists()
            val targetList = if (singlePlaylistId != null) all.filter { it.id == singlePlaylistId } else all

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (targetList.isEmpty()) {
                    listContainer.addView(TextView(this@SettingsActivity).apply {
                        text = "Test edilecek kayıtlı panel bulunamadı."
                        setTextColor(dialogSubTextColor())
                        textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                        setPadding(12, 16, 12, 16)
                    })
                    return@withContext
                }

                targetList.forEach { pl ->
                    val alias = prefs.getString("panel_alias_${pl.id}", pl.name) ?: pl.name

                    val rowBox = LinearLayout(this@SettingsActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(12))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dpToPx(10) }
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dpToPx(12).toFloat()
                            setColor(dialogRowIdleBgColor())
                            setStroke(dpToPx(2), Color.parseColor("#44FFFFFF"))
                        }
                    }

                    // Gerçek çizilmiş renkli LED nokta (tüm TV'lerde renkli görünür)
                    val ledDot = View(this@SettingsActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(dpToPx(16), dpToPx(16)).apply {
                            marginEnd = dpToPx(12)
                        }
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.parseColor("#90A4AE"))
                        }
                    }

                    val tvPanelName = TextView(this@SettingsActivity).apply {
                        text = alias
                        setTextColor(dialogPrimaryTextColor())
                        textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dpToPx(10)
                        }
                    }

                    val tvBadge = TextView(this@SettingsActivity).apply {
                        text = "ÖLÇÜLÜYOR..."
                        setTextColor(Color.WHITE)
                        textSize = UIHelper.getScaledSize(this@SettingsActivity, 12.5f)
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setPadding(dpToPx(12), dpToPx(5), dpToPx(12), dpToPx(5))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dpToPx(10).toFloat()
                            setColor(Color.parseColor("#37474F"))
                        }
                    }

                    rowBox.addView(ledDot)
                    rowBox.addView(tvPanelName)
                    rowBox.addView(tvBadge)
                    listContainer.addView(rowBox)

                    activityIoScope.launch {
                        val (ms, statusLabel, colorHex) = measurePanelLatency(pl.urlOrPath)
                        withContext(Dispatchers.Main) {
                            if (isFinishing || isDestroyed) return@withContext
                            val statusColor = Color.parseColor(colorHex)
                            val tintedBg = Color.argb(42, Color.red(statusColor), Color.green(statusColor), Color.blue(statusColor))

                            ledDot.background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(statusColor)
                                setStroke(dpToPx(1), Color.WHITE)
                            }

                            rowBox.background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = dpToPx(12).toFloat()
                                setColor(tintedBg)
                                setStroke(dpToPx(2), statusColor)
                            }

                            tvBadge.text = if (ms >= 0L) "$statusLabel • ${ms} ms" else statusLabel
                            tvBadge.setTextColor(if (colorHex == "#FFD600" || colorHex == "#00E676") Color.parseColor("#0B0D14") else Color.WHITE)
                            tvBadge.background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = dpToPx(10).toFloat()
                                setColor(statusColor)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun measurePanelLatency(rawUrl: String): Triple<Long, String, String> {
        fun formatSpeedResult(elapsedMs: Long): Triple<Long, String, String> = when {
            elapsedMs < 400L -> Triple(elapsedMs, "ÇOK HIZLI", "#00E676")
            elapsedMs <= 1200L -> Triple(elapsedMs, "ORTA", "#FFD600")
            else -> Triple(elapsedMs, "YAVAŞ", "#FF9100")
        }

        var testUrl = rawUrl.trim()
        val isStalker = testUrl.startsWith("stalker://", ignoreCase = true)
        if (isStalker) {
            testUrl = testUrl.substringAfter("|", "").trim()
        }
        if (!testUrl.startsWith("http://", ignoreCase = true) && !testUrl.startsWith("https://", ignoreCase = true)) {
            return Triple(-1L, "GEÇERSİZ ADRES", "#FF5252")
        }

        val uri = try { URL(testUrl) } catch (_: Exception) {
            return Triple(-1L, "GEÇERSİZ ADRES", "#FF5252")
        }
        val host = uri.host ?: return Triple(-1L, "GEÇERSİZ ADRES", "#FF5252")
        val port = if (uri.port > 0) uri.port else if (uri.protocol.equals("https", true)) 443 else 80

        val pingTarget = when {
            isStalker -> {
                val base = "${uri.protocol}://${uri.authority}"
                "$base/portal.php?type=stb&action=handshake"
            }
            testUrl.contains("get.php", ignoreCase = true) && testUrl.contains("username=", ignoreCase = true) -> {
                val base = "${uri.protocol}://${uri.authority}"
                val q = uri.query ?: ""
                val u = Regex("username=([^&]+)", RegexOption.IGNORE_CASE).find(q)?.groupValues?.get(1) ?: ""
                val p = Regex("password=([^&]+)", RegexOption.IGNORE_CASE).find(q)?.groupValues?.get(1) ?: ""
                if (u.isNotEmpty() && p.isNotEmpty()) "$base/player_api.php?username=$u&password=$p" else testUrl
            }
            else -> testUrl
        }

        var conn: HttpURLConnection? = null
        try {
            val start = System.currentTimeMillis()
            val rawConn = URL(pingTarget).openConnection()
            if (rawConn is HttpsURLConnection) {
                try {
                    val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                    })
                    val sc = SSLContext.getInstance("SSL")
                    sc.init(null, trustAll, SecureRandom())
                    rawConn.sslSocketFactory = sc.socketFactory
                    rawConn.hostnameVerifier = HostnameVerifier { _, _ -> true }
                } catch (_: Exception) {}
            }
            conn = (rawConn as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 7000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", if (isStalker) "Mozilla/5.0 (QtEmbedded; U; Linux; C)" else "IPTVSmartersPro")
                setRequestProperty("Range", "bytes=0-64")
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Connection", "close")
            }
            val code = conn.responseCode
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            if (code in 200..499) {
                return formatSpeedResult(elapsed)
            }
        } catch (_: Exception) {
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }

        var socket: Socket? = null
        return try {
            val start = System.currentTimeMillis()
            socket = Socket()
            socket.connect(InetSocketAddress(host, port), 5000)
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            formatSpeedResult(elapsed)
        } catch (_: Exception) {
            Triple(-1L, "ERİŞİLEMİYOR", "#FF5252")
        } finally {
            try { socket?.close() } catch (_: Exception) {}
        }
    }

    private fun showPlayerSettingsUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val items = mutableListOf<SettingRowItem>()

        items.add(SettingRowItem("pl_advanced", "🌟 Gelişmiş Oynatıcı Ayarları") {
            startActivity(Intent(this@SettingsActivity, PlayerSettingsActivity::class.java))
        })

        val seekValues = intArrayOf(5, 10, 15, 20, 30)
        val seekTitles = arrayOf("5 Saniye", "10 Saniye (Varsayılan)", "15 Saniye", "20 Saniye", "30 Saniye")
        val currentSeek = prefs.getInt("player_seek_seconds", 10)
        val seekIdx = seekValues.indexOf(currentSeek).let { if (it == -1) 1 else it }
        items.add(SettingRowItem("pl_seek", "⏩ İleri / Geri Sarma Süresi: ${seekTitles[seekIdx]}") { idx ->
            showSelectionDialog("⏩ İleri / Geri Sarma Süresi", seekTitles, seekIdx, idx) { sel ->
                prefs.edit().putInt("player_seek_seconds", seekValues[sel]).apply()
                showPlayerSettingsUI(idx)
            }
        })

        val uaTitles = arrayOf("ExoPlayer (Varsayılan)", "IPTV Smarters Pro", "VLC Media Player", "Kodi", "Özel User-Agent Gir")
        val uaValues = arrayOf("", "IPTVSmartersPro", "VLC/3.0.18 LibVLC/3.0.18", "Kodi/20.2 (Linux; Android)", "CUSTOM")
        val uaIdx = prefs.getInt("player_user_agent_index", 0).coerceIn(0, uaTitles.lastIndex)
        val customUa = prefs.getString("player_custom_user_agent", "") ?: ""
        val uaDisplay = if (uaIdx == 4 && customUa.isNotBlank()) "Özel ($customUa)" else uaTitles[uaIdx]
        items.add(SettingRowItem("pl_ua", "🌐 Özel User-Agent: $uaDisplay") { idx ->
            showSelectionDialog("🌐 User-Agent Seçimi", uaTitles, uaIdx, idx) { sel ->
                if (sel == 4) {
                    showCustomInputDialog("🌐 Özel User-Agent", "Örn: Mozilla/5.0 ...", customUa) { typed ->
                        prefs.edit().putInt("player_user_agent_index", 4).putString("player_custom_user_agent", typed).apply()
                        showPlayerSettingsUI(idx)
                    }
                } else {
                    prefs.edit().putInt("player_user_agent_index", sel).putString("player_custom_user_agent", uaValues[sel]).apply()
                    showPlayerSettingsUI(idx)
                }
            }
        })

        val vodPrefTitles = arrayOf("Her defasında bana sor", "Her zaman Normal Player (ExoPlayer)", "Her zaman Harici Player (VLC/MX)")
        val vodPrefIndex = prefs.getInt("vod_player_preference", 0).coerceIn(0, vodPrefTitles.lastIndex)
        items.add(SettingRowItem("pl_vod_pref", "🎬 Film ve Dizi Oynatıcı: ${vodPrefTitles[vodPrefIndex]}") {
            showSelectionDialog("🎬 Film ve Dizi Açılış Tercihi", vodPrefTitles, vodPrefIndex, it) { sel -> prefs.edit().putInt("vod_player_preference", sel).apply(); showPlayerSettingsUI(it) }
        })
        val controllerTitles = arrayOf("2 Saniye", "3 Saniye", "4 Saniye", "5 Saniye", "6 Saniye", "8 Saniye")
        val controllerValues = intArrayOf(2000, 3000, 4000, 5000, 6000, 8000)
        val timeoutIndex = controllerValues.indexOf(prefs.getInt("player_controller_timeout", 4000)).let { if (it == -1) 2 else it }
        items.add(SettingRowItem("pl_ctrl_timeout", "🎛️ Kontrol Çubuğu Kapanma Süresi: ${controllerTitles[timeoutIndex]}") {
            showSelectionDialog("🎛️ Kontrol Çubuğu Kapanma Süresi", controllerTitles, timeoutIndex, it) { sel -> prefs.edit().putInt("player_controller_timeout", controllerValues[sel]).apply(); showPlayerSettingsUI(it) }
        })
        val osdPosTitles = arrayOf("Altta (Önerilen)", "Üstte", "Ortada", "Gizli (Kapalı)")
        val osdPosIndex = prefs.getInt("osd_position_index", 0).coerceIn(0, osdPosTitles.lastIndex)
        items.add(SettingRowItem("pl_osd_pos", "📍 Kanal Bilgi Çubuğu (OSD) Konumu: ${osdPosTitles[osdPosIndex]}") {
            showSelectionDialog("📍 OSD Konumu", osdPosTitles, osdPosIndex, it) { sel -> prefs.edit().putInt("osd_position_index", sel).apply(); showPlayerSettingsUI(it) }
        })
        val osdIndex = prefs.getInt("osd_timeout_index", 1).coerceIn(0, 3)
        items.add(SettingRowItem("pl_osd_timeout", "⏱️ Kanal Bilgi Çubuğu (OSD) Süresi: ${arrayOf("2 Saniye", "4 Saniye", "6 Saniye", "Sürekli")[osdIndex]}") { idx ->
            showSelectionDialog("⏱️ OSD Süresi", arrayOf("2 Saniye", "4 Saniye", "6 Saniye", "Sürekli"), osdIndex, idx) { sel ->
                val osdMsVals = intArrayOf(2000, 4000, 6000, -1)
                prefs.edit().putInt("osd_timeout_index", sel).putInt("player_osd_timeout", osdMsVals[sel]).apply()
                showPlayerSettingsUI(idx)
            }
        })
        val multiViewTitles = arrayOf("2 Ekran (Yan Yana)", "3 Ekran (1 Büyük + 2 Küçük)", "4 Ekran (2x2)")
        val multiViewIndex = prefs.getInt("multiview_layout_mode", 2).coerceIn(0, multiViewTitles.lastIndex)
        items.add(SettingRowItem("pl_multiview", "📺 Çoklu Ekran (Multi-View) Düzeni: ${multiViewTitles[multiViewIndex]}") {
            showSelectionDialog("📺 Çoklu Ekran Düzeni", multiViewTitles, multiViewIndex, it) { sel -> prefs.edit().putInt("multiview_layout_mode", sel).apply(); showPlayerSettingsUI(it) }
        })
        val subtitleSizeTitles = arrayOf("Küçük", "Normal (Önerilen)", "Büyük", "Çok Büyük")
        val subtitleSizeIndex = prefs.getInt("subtitle_size_index", 1).coerceIn(0, subtitleSizeTitles.lastIndex)
        items.add(SettingRowItem("pl_sub_size", "💬 Altyazı Boyutu: ${subtitleSizeTitles[subtitleSizeIndex]}") {
            showSelectionDialog("💬 Altyazı Boyutu", subtitleSizeTitles, subtitleSizeIndex, it) { sel -> prefs.edit().putInt("subtitle_size_index", sel).apply(); showPlayerSettingsUI(it) }
        })
        val subtitleColorTitles = arrayOf("Beyaz (Varsayılan)", "Sarı", "Camgöbeği (Turkuaz)", "Yeşil")
        val subtitleColorIndex = prefs.getInt("subtitle_color_index", 0).coerceIn(0, subtitleColorTitles.lastIndex)
        items.add(SettingRowItem("pl_sub_color", "🎨 Altyazı Rengi: ${subtitleColorTitles[subtitleColorIndex]}") {
            showSelectionDialog("🎨 Altyazı Rengi", subtitleColorTitles, subtitleColorIndex, it) { sel -> prefs.edit().putInt("subtitle_color_index", sel).apply(); showPlayerSettingsUI(it) }
        })

        val hwTitles = arrayOf("Tam Donanım İvmesi (GPU)", "Yazılım Çözme (Software)", "Otomatik")
        val hwIndex = prefs.getInt("player_hw_acceleration", 0).coerceIn(0, hwTitles.lastIndex)
        items.add(SettingRowItem("pl_hw", "⚡ Donanım İvmesi: ${hwTitles[hwIndex]}") {
            showSelectionDialog("⚡ Donanım İvmesi", arrayOf("Tam GPU", "Yazılım", "Otomatik"), hwIndex, it) { sel -> prefs.edit().putInt("player_hw_acceleration", sel).apply(); showPlayerSettingsUI(it) }
        })
        val isResumeEnabled = prefs.getBoolean("player_resume_playback", true)
        items.add(SettingRowItem("pl_resume", "⏯️ Kaldığı Yerden Devam Et: ${if (isResumeEnabled) "AÇIK" else "KAPALI"}") {
            showSelectionDialog("⏯️ Kaldığı Yerden Devam Et", arrayOf("AÇIK", "KAPALI"), if (isResumeEnabled) 0 else 1, it) { sel -> prefs.edit().putBoolean("player_resume_playback", sel == 0).apply(); showPlayerSettingsUI(it) }
        })
        val isAutoNextEnabled = prefs.getBoolean("player_auto_next", false)
        items.add(SettingRowItem("pl_autonext", "⏩ Sonraki Kanala Otomatik Geç: ${if (isAutoNextEnabled) "AÇIK" else "KAPALI"}") {
            showSelectionDialog("⏩ Sonraki Kanala Otomatik Geç", arrayOf("AÇIK", "KAPALI"), if (isAutoNextEnabled) 0 else 1, it) { sel -> prefs.edit().putBoolean("player_auto_next", sel == 0).apply(); showPlayerSettingsUI(it) }
        })
        val aspectTitles = arrayOf("Sığdır (Orijinal)", "Yakınlaştır (Zoom)", "Ekranı Doldur (Fill)", "Geniş Ekran")
        val aspectIndex = prefs.getInt("player_aspect_ratio", 0).coerceIn(0, aspectTitles.lastIndex)
        items.add(SettingRowItem("pl_aspect", "📺 Ekran En Boy Oranı: ${aspectTitles[aspectIndex]}") {
            showSelectionDialog("📺 Ekran En Boy Oranı", aspectTitles, aspectIndex, it) { sel -> prefs.edit().putInt("player_aspect_ratio", sel).apply(); showPlayerSettingsUI(it) }
        })

        val showOsdBitrate = prefs.getBoolean("player_osd_show_bitrate", false)
        items.add(SettingRowItem("pl_osd_bitrate", "📊 OSD'de Anlık Yayın Hızı (Bitrate): ${if (showOsdBitrate) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("📊 OSD'de Yayın Hızı (Bitrate)", arrayOf("AÇIK (Mbps Göster)", "KAPALI"), if (showOsdBitrate) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("player_osd_show_bitrate", sel == 0).apply()
                showPlayerSettingsUI(idx)
            }
        })

        items.add(SettingRowItem("pl_reset", "🔄 Oynatıcı Ayarlarını Varsayılana Sıfırla") { idx ->
            showCustomConfirmDialog("🔄 Oynatıcı Ayarlarını Sıfırla", "Oynatıcı, altyazı, OSD ve sarma ayarları varsayılana döndürülecek. Devam edilsin mi?", "Evet, Sıfırla", true) {
                prefs.edit()
                    .remove("player_seek_seconds")
                    .remove("player_user_agent_index")
                    .remove("player_custom_user_agent")
                    .remove("vod_player_preference")
                    .remove("player_controller_timeout")
                    .remove("osd_position_index")
                    .remove("osd_timeout_index")
                    .remove("player_osd_timeout")
                    .remove("multiview_layout_mode")
                    .remove("subtitle_size_index")
                    .remove("subtitle_color_index")
                    .remove("player_hw_acceleration")
                    .remove("player_resume_playback")
                    .remove("player_auto_next")
                    .remove("player_aspect_ratio")
                    .remove("player_osd_show_bitrate")
                    .remove("settings_order_player")
                    .apply()
                Toast.makeText(this, "✅ Oynatıcı ayarları varsayılana döndürüldü", Toast.LENGTH_SHORT).show()
                showPlayerSettingsUI(idx)
            }
        })

        renderReorderableSettingsList("player", items, restoreIndex) { showPlayerSettingsUI(it) }
    }

    private fun saveSelectedWallpaperFromUri(uri: Uri, restoreFocusIdx: Int) {
        Toast.makeText(this, "🖼️ Duvar kağıdı hazırlanıyor...", Toast.LENGTH_SHORT).show()
        activityIoScope.launch {
            val saved = WallpaperThemeManager.saveCustomWallpaperFromUri(this@SettingsActivity, uri)
            withContext(Dispatchers.Main) {
                if (saved) {
                    val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    prefs.edit()
                        .putInt("last_settings_category", 4)
                        .putInt("last_settings_focus_index", restoreFocusIdx)
                        .apply()
                    Toast.makeText(this@SettingsActivity, "✅ Özel duvar kağıdı uygulandı!", Toast.LENGTH_SHORT).show()
                    recreate()
                } else {
                    Toast.makeText(this@SettingsActivity, "❌ Görsel okunamadı. Farklı bir fotoğraf deneyin.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showWallpaperSelectionDialog(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val currentMode = WallpaperThemeManager.getCurrentWallpaperMode(this)
        val hasCustom = WallpaperThemeManager.hasCustomWallpaper(this)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 36, 40, 36)
        }
        container.addView(TextView(this).apply {
            text = "🖼️ Duvar Kağıdı Seçimi"
            setTextColor(getThemeFocusColorInt())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 19f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 18)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.58).toInt()
            )
        }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 8, 14, 8); clipChildren = false; clipToPadding = false }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun addOptionRow(label: String, action: () -> Unit) {
            listContainer.addView(TextView(this).apply {
                text = label
                textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
                setPadding(24, 22, 24, 22)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
                setupFocusableButton(this) { action() }
            })
        }

        // Cihazdan kendi fotoğrafını seç
        val customPrefix = if (currentMode == WallpaperThemeManager.WALLPAPER_CUSTOM && hasCustom) "✅ " else ""
        addOptionRow("${customPrefix}📁 Cihazdan Fotoğraf Seç (Galeri / USB)") {
            dialog.dismiss()
            launchDeviceWallpaperPicker(restoreFocusIdx)
        }

        if (hasCustom) {
            addOptionRow("🗑️ Kayıtlı Özel Fotoğrafı Kaldır") {
                dialog.dismiss()
                WallpaperThemeManager.clearCustomWallpaper(this)
                prefs.edit()
                    .putInt("last_settings_category", 4)
                    .putInt("last_settings_focus_index", restoreFocusIdx)
                    .apply()
                Toast.makeText(this, "✅ Özel duvar kağıdı kaldırıldı", Toast.LENGTH_SHORT).show()
                recreate()
            }
        }

        // Hazır 0 MB RAM dostu sinematik duvar kağıtları
        WallpaperThemeManager.builtInWallpaperNames.forEachIndexed { idx, name ->
            val prefix = if (currentMode == idx) "✅ " else "      "
            addOptionRow("$prefix$name") {
                dialog.dismiss()
                prefs.edit()
                    .putInt("app_wallpaper_mode", idx)
                    .putInt("last_settings_category", 4)
                    .putInt("last_settings_focus_index", restoreFocusIdx)
                    .apply()
                recreate()
            }
        }

        scrollView.addView(listContainer)
        container.addView(scrollView)
        container.addView(TextView(this).apply {
            text = "Kapat"
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 15f)
            setPadding(24, 20, 24, 20)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 12 }
            setupFocusableButton(this) { dialog.dismiss() }
        })
        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    private fun showAppearanceUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val items = mutableListOf<SettingRowItem>()

        // 0) Tek Tıkla Karanlık / Açık Tema Geçişi
        val isLightNow = WallpaperThemeManager.isLightThemeActive(this)
        items.add(SettingRowItem("app_light_dark", "🌗 Tema Modu: ${if (isLightNow) "☀️ Açık Tema (Gündüz)" else "🌙 Karanlık Tema (Gece)"}") { idx ->
            val switchedToLight = WallpaperThemeManager.toggleLightDarkTheme(this)
            prefs.edit()
                .putInt("last_settings_category", 4)
                .putInt("last_settings_focus_index", idx)
                .apply()
            Toast.makeText(
                this,
                if (switchedToLight) "☀️ Açık Tema (Gündüz Ferah) aktif edildi" else "🌙 Karanlık Tema aktif edildi",
                Toast.LENGTH_SHORT
            ).show()
            recreate()
        })

        // 1) Hazır Tema Paketleri (tek tıkla komple tema)
        val presetNames = WallpaperThemeManager.themePresets.map { it.name }.toTypedArray()
        val currentPresetIdx = WallpaperThemeManager.getCurrentThemePresetIndex(this)
        items.add(SettingRowItem("app_theme_preset", "✨ Hazır Tema Paketi: ${WallpaperThemeManager.getCurrentThemePresetName(this)}") { idx ->
            showSelectionDialog("✨ Hazır Tema Paketi", presetNames, currentPresetIdx, idx) { sel ->
                WallpaperThemeManager.applyThemePreset(this, sel)
                prefs.edit()
                    .putInt("last_settings_category", 4)
                    .putInt("last_settings_focus_index", idx)
                    .apply()
                Toast.makeText(this, "✨ Tema uygulandı: ${presetNames[sel]}", Toast.LENGTH_SHORT).show()
                recreate()
            }
        })

        // 2) Duvar Kağıdı (Desenli Hazırlar + Cihazdan Fotoğraf Seçme)
        items.add(SettingRowItem("app_wallpaper", "🖼️ Duvar Kağıdı: ${WallpaperThemeManager.getCurrentWallpaperLabel(this)}") { idx ->
            showWallpaperSelectionDialog(idx)
        })



        // 4) Duvar Kağıdı Karartma Perdesi
        val dimIdx = WallpaperThemeManager.getDimLevelIndex(this)
        items.add(SettingRowItem("app_wallpaper_dim", "🌑 Duvar Kağıdı Karartma: ${WallpaperThemeManager.getDimLevelLabel(this)}") { idx ->
            showSelectionDialog("🌑 Duvar Kağıdı Karartma", WallpaperThemeManager.dimLevelLabels, dimIdx, idx) { sel ->
                prefs.edit()
                    .putInt("app_wallpaper_dim_level", sel)
                    .putInt("last_settings_category", 4)
                    .putInt("last_settings_focus_index", idx)
                    .apply()
                recreate()
            }
        })

        // 5) Arka Plan Tema Tonu
        val bgIndex = prefs.getInt("app_bg_mode", 0).coerceIn(0, 9)
        val bgModeLabels = arrayOf("Saf Siyah (OLED)", "Koyu Lacivert", "Koyu Gri", "Bordo", "Orman Yeşili", "Derin Mor", "Koyu Kahve", "Okyanus Mavisi", "☀️ Gündüz Gri-Mavi (Açık)", "🌤️ Buz Mavisi (Açık)")
        items.add(SettingRowItem("app_bg", "🌌 Arka Plan Tema Tonu: ${bgModeLabels[bgIndex]}") { idx ->
            showSelectionDialog("🌌 Arka Plan Tema", bgModeLabels, bgIndex, idx) { sel ->
                prefs.edit()
                    .putInt("app_theme_preset_index", -1)
                    .putInt("app_bg_mode", sel)
                    .putInt("app_wallpaper_mode", WallpaperThemeManager.WALLPAPER_OFF)
                    .putInt("last_settings_category", 4)
                    .putInt("last_settings_focus_index", idx)
                    .apply()
                recreate()
            }
        })

        // 6) Vurgu ve Odak Rengi
        val themeIndex = prefs.getInt("global_theme_color_index", 0).coerceIn(0, 11)
        val themeColorLabels = arrayOf("Camgöbeği Mavisi", "Canlı Turuncu", "Zümrüt Yeşili", "Mor", "Neon Pembe", "Gece Mavisi", "Kan Kırmızısı", "Altın Sarısı", "Deniz Yeşili", "Derin Siyah", "Buzul Mavisi", "Gül Kurusu")
        items.add(SettingRowItem("app_theme", "🎨 Vurgu ve Odak Rengi: ${themeColorLabels[themeIndex]}") { idx ->
            showSelectionDialog("🎨 Vurgu Rengi", arrayOf("Camgöbeği", "Turuncu", "Yeşil", "Mor", "Pembe", "Mavi", "Kırmızı", "Sarı", "Deniz", "Gri/Siyah", "Buzul", "Gül"), themeIndex, idx) { sel ->
                val colorsHex = arrayOf("#00E5FF", "#FF9800", "#4CAF50", "#9C27B0", "#FF4081", "#3F51B5", "#F44336", "#FFEB3B", "#009688", "#78909C", "#03A9F4", "#E91E63")
                prefs.edit()
                    .putInt("app_theme_preset_index", -1)
                    .putInt("global_theme_color_index", sel)
                    .putString("theme_focus_color", colorsHex[sel])
                    .putInt("last_settings_category", 4)
                    .putInt("last_settings_focus_index", idx)
                    .apply()
                recreate()
            }
        })

        // 7) Odaklanma Çerçeve Kalınlığı
        val borderIndex = prefs.getInt("focus_border_thickness", 1).coerceIn(0, 2)
        items.add(SettingRowItem("app_border", "🔲 Odaklanma Çerçeve Kalınlığı: ${arrayOf("İnce", "Standart", "Kalın")[borderIndex]}") { idx ->
            showSelectionDialog("🔲 Çerçeve Kalınlığı", arrayOf("İnce", "Standart", "Kalın"), borderIndex, idx) { sel ->
                prefs.edit()
                    .putInt("focus_border_thickness", sel)
                    .putInt("last_settings_category", 4)
                    .putInt("last_settings_focus_index", idx)
                    .apply()
                recreate()
            }
        })



        // 9) Otomatik Gece Modu (22:00 – 07:00)
        val isAutoNightOn = prefs.getBoolean("player_auto_night_mode", false)
        items.add(SettingRowItem("app_auto_night", "🌙 Otomatik Gece Modu (22:00 – 07:00): ${if (isAutoNightOn) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🌙 Otomatik Gece Modu", arrayOf("AÇIK (22:00 – 07:00 Otomatik)", "KAPALI"), if (isAutoNightOn) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("player_auto_night_mode", sel == 0).apply()
                showAppearanceUI(idx)
            }
        })

        items.add(SettingRowItem("app_reset", "🔄 Görünüm Ayarlarını Varsayılana Sıfırla") { idx ->
            showCustomConfirmDialog("🔄 Görünüm Ayarlarını Sıfırla", "Tema, duvar kağıdı, odak rengi ve çerçeve kalınlığı varsayılana döndürülecek. Devam edilsin mi?", "Evet, Sıfırla", true) {
                WallpaperThemeManager.clearCustomWallpaper(this)
                prefs.edit()
                    .remove("app_theme_preset_index")
                    .remove("app_wallpaper_mode")
                    .remove("app_wallpaper_dim_level")
                    .remove("app_bg_mode")
                    .remove("global_theme_color_index")
                    .remove("theme_focus_color")
                    .remove("focus_border_thickness")
                    .remove("player_auto_night_mode")
                    .remove("settings_order_appearance")
                    .putInt("last_settings_category", 4)
                    .putInt("last_settings_focus_index", idx)
                    .apply()
                Toast.makeText(this, "✅ Görünüm ayarları varsayılana döndürüldü", Toast.LENGTH_SHORT).show()
                recreate()
            }
        })

        renderReorderableSettingsList("appearance", items, restoreIndex) { showAppearanceUI(it) }
    }

    private fun getLiveSideShortcutLabel(key: String): String = when (key) {
        "favorite" -> "⭐ Favoriye Ekle / Çıkar"
        "info" -> "ℹ️ Kanal Bilgisi"
        "fullscreen" -> "📺 Tam Ekran İzle"
        "mute" -> "🔇 Ön İzleme Sesi (Aç/Kapat)"
        "refresh" -> "🔄 Yayını Yenile"
        "play_pause" -> "⏯️ Oynat / Duraklat"
        "epg" -> "📅 Tam TV Rehberi (EPG)"
        "search" -> "🔍 Kanal Ara"
        "mylist" -> "📋 Favori Listem"
        "sports" -> "⚽ Spor / Maçlar"
        "movies" -> "🎬 Filmlere Git"
        "series" -> "🍿 Dizilere Git"
        "quick_update" -> "⚡ Hızlı Güncelle"
        "kids" -> "🧸 Çocuk Modu"
        "add_panel" -> "➕ Panel Ekle"
        "transfer" -> "📤 Paylaş / Aktar"
        "home" -> "🏠 Ana Sayfa"
        "settings" -> "⚙️ Ayarlar"
        else -> key
    }

    private fun showLiveShortcutsOrderDialog(restoreFocusIdx: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = getThemeFocusColorInt()
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        val defaultOrder = "favorite,info,fullscreen,mute,refresh,play_pause,epg,search,mylist,sports,movies,series,quick_update,kids,add_panel,transfer,home,settings"
        val defaultVisible = setOf("favorite", "info", "fullscreen", "mute", "refresh")
        val allDefaultKeys = defaultOrder.split(",")

        val orderList = (prefs.getString("live_side_shortcuts_order", defaultOrder) ?: defaultOrder)
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        allDefaultKeys.forEach { k -> if (!orderList.contains(k)) orderList.add(k) }
        var selectedPos = 0

        val rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(36, 32, 36, 32)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(if (WallpaperThemeManager.isLightThemeActive(this@SettingsActivity)) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E"))
                setStroke(strokeWidth, focusColor)
            }
        }

        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.45f).apply { marginEnd = 24 }
        }
        leftCol.addView(TextView(this).apply {
            text = "⚡ Canlı TV Hızlı Kısayolları"
            setTextColor(focusColor)
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 17f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(4, 0, 0, 6)
        })
        leftCol.addView(TextView(this).apply {
            text = "OK tuşu ile aç/kapat, sağdan sırasını değiştirin."
            setTextColor(dialogMutedTextColor())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 12.5f)
            setPadding(4, 0, 0, 14)
        })

        val listScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.56).toInt()
            )
            clipChildren = true
            clipToPadding = true
        }
        val itemsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listScroll.addView(itemsContainer)
        leftCol.addView(listScroll)

        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
        }
        rightCol.addView(TextView(this).apply {
            text = "🛠️ İşlemler"
            setTextColor(focusColor)
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 17f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(4, 0, 0, 18)
        })

        val dialog = AlertDialog.Builder(this).setView(rootContainer).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        lateinit var btnToggleVisibility: TextView

        fun isShortcutVisible(key: String): Boolean =
            prefs.getBoolean("live_side_shortcut_visible_$key", defaultVisible.contains(key))

        fun updateToggleButtonText() {
            if (selectedPos in orderList.indices) {
                btnToggleVisibility.text = if (isShortcutVisible(orderList[selectedPos])) "👁️ Kısayolu Gizle" else "👁️ Kısayolu Göster"
            }
        }

        val rowViews = mutableListOf<TextView>()
        fun updateAllRowVisuals() {
            rowViews.forEachIndexed { idx, tv ->
                val isFocused = tv.hasFocus()
                val isSelected = (idx == selectedPos)
                when {
                    isFocused -> {
                        tv.background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                Color.argb(165, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                                Color.argb(45, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                            )
                        ).apply { cornerRadius = 14f; setStroke(strokeWidth, if (WallpaperThemeManager.isLightThemeActive(this@SettingsActivity)) focusColor else Color.WHITE) }
                        tv.setTextColor(dialogPrimaryTextColor())
                        tv.setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    isSelected -> {
                        tv.background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                Color.argb(75, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                                Color.argb(20, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                            )
                        ).apply { cornerRadius = 14f; setStroke(3, focusColor) }
                        tv.setTextColor(dialogPrimaryTextColor())
                        tv.setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    else -> {
                        tv.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 14f
                            setColor(dialogRowIdleBgColor())
                            setStroke(2, Color.argb(70, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
                        }
                        tv.setTextColor(dialogRowIdleTextColor())
                        tv.setTypeface(null, android.graphics.Typeface.NORMAL)
                    }
                }
            }
        }

        fun renderList(requestFocusOnSelected: Boolean = false) {
            itemsContainer.removeAllViews()
            rowViews.clear()
            orderList.forEachIndexed { index, key ->
                val visible = isShortcutVisible(key)
                val itemView = TextView(this).apply {
                    text = "${index + 1}. ${if (visible) "✅" else "⬜"}  ${getLiveSideShortcutLabel(key)}"
                    textSize = UIHelper.getScaledSize(this@SettingsActivity, 14.5f)
                    setPadding(24, 20, 24, 20)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 10 }
                    isFocusable = true
                    isFocusableInTouchMode = false
                    isClickable = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                }
                rowViews.add(itemView)
                val toggleAction = {
                    selectedPos = index
                    val nowVisible = !isShortcutVisible(key)
                    prefs.edit().putBoolean("live_side_shortcut_visible_$key", nowVisible).apply()
                    itemView.text = "${index + 1}. ${if (nowVisible) "✅" else "⬜"}  ${getLiveSideShortcutLabel(key)}"
                    updateToggleButtonText()
                    updateAllRowVisuals()
                }
                itemView.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) {
                        selectedPos = index
                        updateToggleButtonText()
                    }
                    updateAllRowVisuals()
                }
                itemView.setOnClickListener { toggleAction() }
                itemView.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        toggleAction(); true
                    } else false
                }
                itemsContainer.addView(itemView)
                if (requestFocusOnSelected && index == selectedPos) {
                    itemView.post { itemView.requestFocus() }
                }
            }
            updateToggleButtonText()
            updateAllRowVisuals()
        }

        fun createActionBtn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 14.5f)
            setPadding(24, 20, 24, 20)
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
            setupFocusableButton(this) { onClick() }
        }

        rightCol.addView(createActionBtn("▲  Yukarı Taşı") {
            if (selectedPos > 0) {
                val item = orderList.removeAt(selectedPos)
                selectedPos -= 1
                orderList.add(selectedPos, item)
                prefs.edit().putString("live_side_shortcuts_order", orderList.joinToString(",")).apply()
                renderList(false)
            }
        })
        rightCol.addView(createActionBtn("▼  Aşağı Taşı") {
            if (selectedPos < orderList.lastIndex) {
                val item = orderList.removeAt(selectedPos)
                selectedPos += 1
                orderList.add(selectedPos, item)
                prefs.edit().putString("live_side_shortcuts_order", orderList.joinToString(",")).apply()
                renderList(false)
            }
        })
        btnToggleVisibility = createActionBtn("👁️ Kısayolu Gizle") {
            if (selectedPos in orderList.indices) {
                val key = orderList[selectedPos]
                prefs.edit().putBoolean("live_side_shortcut_visible_$key", !isShortcutVisible(key)).apply()
                renderList(false)
            }
        }
        rightCol.addView(btnToggleVisibility)
        rightCol.addView(createActionBtn("🔄 Varsayılana Sıfırla") {
            val ed = prefs.edit().putString("live_side_shortcuts_order", defaultOrder)
            allDefaultKeys.forEach { k -> ed.putBoolean("live_side_shortcut_visible_$k", defaultVisible.contains(k)) }
            ed.apply()
            orderList.clear()
            orderList.addAll(allDefaultKeys)
            selectedPos = 0
            Toast.makeText(this, "✅ Kısayollar varsayılana sıfırlandı", Toast.LENGTH_SHORT).show()
            renderList(false)
        })
        rightCol.addView(createActionBtn("✔️  Kaydet ve Kapat") {
            prefs.edit().putString("live_side_shortcuts_order", orderList.joinToString(",")).apply()
            dialog.dismiss()
            showInterfaceSettingsUI(restoreFocusIdx)
        })

        rootContainer.addView(leftCol)
        rootContainer.addView(rightCol)
        renderList(true)
        dialog.show()
        LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.80).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showInterfaceSettingsUI(restoreIndex: Int = -1) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val items = mutableListOf<SettingRowItem>()

        // 0) Canlı TV Hızlı Kısayolları (Seç / Sırala)
        val liveDefaultOrder = "favorite,info,fullscreen,mute,refresh,play_pause,epg,search,mylist,sports,movies,series,quick_update,kids,add_panel,transfer,home,settings"
        val liveDefaultVisible = setOf("favorite", "info", "fullscreen", "mute", "refresh")
        val liveActiveCount = (prefs.getString("live_side_shortcuts_order", liveDefaultOrder) ?: liveDefaultOrder)
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .count { key -> prefs.getBoolean("live_side_shortcut_visible_$key", liveDefaultVisible.contains(key)) }
        items.add(SettingRowItem("ui_live_shortcuts", "⚡ Canlı TV Hızlı Kısayolları ($liveActiveCount Aktif • Seç / Sırala)") { idx ->
            showLiveShortcutsOrderDialog(idx)
        })

        // Canlı TV Mini Ön İzleme Modu & Gecikmesi
        val previewModeTitles = arrayOf("Otomatik (Gezinirken Oynat)", "Manuel (OK Tuşuyla Başlat)")
        val previewModeIdx = prefs.getInt("live_preview_mode", 0).coerceIn(0, 1)
        items.add(SettingRowItem("ui_live_preview_mode", "📺 Canlı TV Ön İzleme Modu: ${previewModeTitles[previewModeIdx]}") { idx ->
            showSelectionDialog("📺 Canlı TV Ön İzleme Modu", previewModeTitles, previewModeIdx, idx) { sel ->
                prefs.edit().putInt("live_preview_mode", sel).apply()
                showInterfaceSettingsUI(idx)
            }
        })

        val previewDelayTitles = arrayOf("Anında (0 ms)", "Hızlı (220 ms — Önerilen)", "Orta (600 ms)", "Yavaş (1200 ms)")
        val previewDelayIdx = prefs.getInt("live_preview_delay_index", 1).coerceIn(0, previewDelayTitles.lastIndex)
        items.add(SettingRowItem("ui_live_preview_delay", "⏱️ Ön İzleme Başlama Gecikmesi: ${previewDelayTitles[previewDelayIdx]}") { idx ->
            showSelectionDialog("⏱️ Ön İzleme Başlama Gecikmesi", previewDelayTitles, previewDelayIdx, idx) { sel ->
                prefs.edit().putInt("live_preview_delay_index", sel).apply()
                showInterfaceSettingsUI(idx)
            }
        })

        // 1) Genel Yazı Boyutu
        val fontIndex = prefs.getInt("global_font_size_index", 1).coerceIn(0, 3)
        items.add(SettingRowItem("ui_font", "🔠 Genel Yazı Boyutu: ${arrayOf("Küçük", "Normal", "Büyük", "Çok Büyük")[fontIndex]}") { idx ->
            showSelectionDialog("🔠 Genel Yazı Boyutu", arrayOf("Küçük", "Normal", "Büyük", "Çok Büyük"), fontIndex, idx) { sel ->
                prefs.edit()
                    .putInt("global_font_size_index", sel)
                    .putInt("last_settings_category", 9)
                    .putInt("last_settings_focus_index", idx)
                    .apply()
                recreate()
            }
        })

        // 2) Kanal Listesi Görünümü
        val densityIndex = prefs.getInt("channel_list_density", 0).coerceIn(0, 2)
        items.add(SettingRowItem("ui_density", "📺 Kanal Listesi Görünümü: ${arrayOf("Standart (Logo + İsim)", "Sadece İsim (Kompakt)", "Detaylı (Logo + İsim + Kalite)")[densityIndex]}") { idx ->
            showSelectionDialog("📺 Kanal Listesi Görünümü", arrayOf("Standart", "Sadece İsim", "Detaylı"), densityIndex, idx) { sel ->
                prefs.edit().putInt("channel_list_density", sel).apply()
                showInterfaceSettingsUI(idx)
            }
        })

        // Kanal Sıra Numarası
        val showChannelNumbers = prefs.getBoolean("channel_show_numbers", true)
        items.add(SettingRowItem("ui_channel_numbers", "🔢 Kanal Sıra Numarası: ${if (showChannelNumbers) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🔢 Kanal Sıra Numarası", arrayOf("AÇIK", "KAPALI"), if (showChannelNumbers) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("channel_show_numbers", sel == 0).apply()
                showInterfaceSettingsUI(idx)
            }
        })

        // 3) Film ve Dizi Sütun Düzeni
        val gridIndex = prefs.getInt("vod_grid_columns", 1).coerceIn(0, 2)
        items.add(SettingRowItem("ui_grid", "🖼️ Film ve Dizi Sütun Düzeni: ${arrayOf("4 Sütun", "5 Sütun (Önerilen)", "6 Sütun")[gridIndex]}") { idx ->
            showSelectionDialog("🖼️ Sütun Düzeni", arrayOf("4 Sütun", "5 Sütun", "6 Sütun"), gridIndex, idx) { sel ->
                prefs.edit().putInt("vod_grid_columns", sel).apply()
                showInterfaceSettingsUI(idx)
            }
        })

        // 4) Kanal Logo Boyutu
        val logoIndex = prefs.getInt("channel_logo_mode", 0).coerceIn(0, 2)
        items.add(SettingRowItem("ui_logo", "🖼️ Kanal Logo Boyutu: ${arrayOf("Büyük", "Küçük", "Gizle")[logoIndex]}") { idx ->
            showSelectionDialog("🖼️ Logo Boyutu", arrayOf("Büyük", "Küçük", "Gizle"), logoIndex, idx) { sel ->
                prefs.edit().putInt("channel_logo_mode", sel).apply()
                showInterfaceSettingsUI(idx)
            }
        })

        // 5) Kanal İsimlerindeki Ön Ekleri Temizle
        val isCleanerEnabled = prefs.getBoolean("clean_channel_prefixes", false)
        items.add(SettingRowItem("ui_cleaner", "🧹 Kanal İsimlerindeki Ön Ekleri Temizle: ${if (isCleanerEnabled) "AÇIK" else "KAPALI"}") { idx ->
            showSelectionDialog("🧹 Kanal İsimlerini Temizle", arrayOf("AÇIK", "KAPALI"), if (isCleanerEnabled) 0 else 1, idx) { sel ->
                prefs.edit().putBoolean("clean_channel_prefixes", sel == 0).apply()
                showInterfaceSettingsUI(idx)
            }
        })

        // 6) Uygulama Başlangıç Ekranı
        val startupIndex = prefs.getInt("app_startup_screen", 0).coerceIn(0, 2)
        items.add(SettingRowItem("ui_startup", "🚀 Uygulama Başlangıç Ekranı: ${arrayOf("Panel Seçim Ekranı", "Doğrudan Canlı TV", "Son İzlenen Kanal")[startupIndex]}") { idx ->
            showSelectionDialog("🚀 Başlangıç Ekranı", arrayOf("Panel", "Canlı", "Son İzlenen"), startupIndex, idx) { sel ->
                prefs.edit().putInt("app_startup_screen", sel).putBoolean("auto_open_last_channel", sel == 2).apply()
                showInterfaceSettingsUI(idx)
            }
        })



        items.add(SettingRowItem("ui_reset", "🔄 Arayüz Ayarlarını Varsayılana Sıfırla") { idx ->
            showCustomConfirmDialog("🔄 Arayüz Ayarlarını Sıfırla", "Yazı boyutu, kanal listesi görünümü, sütun düzeni, logo ve başlangıç ekranı varsayılana döndürülecek. Devam edilsin mi?", "Evet, Sıfırla", true) {
                prefs.edit()
                    .remove("global_font_size_index")
                    .remove("channel_list_density")
                    .remove("channel_show_numbers")
                    .remove("vod_grid_columns")
                    .remove("channel_logo_mode")
                    .remove("clean_channel_prefixes")
                    .remove("app_startup_screen")
                    .remove("auto_open_last_channel")
                    .remove("live_preview_mode")
                    .remove("live_preview_delay_index")
                    .remove("settings_order_interface_layout")
                    .putInt("last_settings_category", 9)
                    .putInt("last_settings_focus_index", idx)
                    .apply()
                Toast.makeText(this, "✅ Arayüz ayarları varsayılana döndürüldü", Toast.LENGTH_SHORT).show()
                recreate()
            }
        })

        renderReorderableSettingsList("interface_layout", items, restoreIndex) { showInterfaceSettingsUI(it) }
    }

    private fun showAboutSettingsUI(restoreIndex: Int = -1) {
        val versionName = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" } catch (_: Exception) { "1.0" }
        val versionCode = try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pInfo.longVersionCode else @Suppress("DEPRECATION") pInfo.versionCode.toLong()
        } catch (_: Exception) { 1L }

        val items = mutableListOf<SettingRowItem>()

        items.add(SettingRowItem("about_version", "📱 Uygulama Sürümü ve Sistem Bilgisi (v$versionName)") { _ ->
            val infoMsg = "Uygulama: Mahir IPTV Player\n" +
                    "Sürüm: v$versionName (Build $versionCode)\n" +
                    "Paket Adı: $packageName\n" +
                    "Cihaz Modeli: ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                    "Android Sürümü: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
            showCustomConfirmDialog("📱 Uygulama ve Sistem Bilgisi", infoMsg, "Kapat", false, null)
        })

        items.add(SettingRowItem("about_legal", "⚖️ Yasal Uyarı (Sorumluluk Reddi)") { _ ->
            val legalMsg = "Mahir IPTV Player yalnızca kullanıcıların kendi sahip oldukları yasal M3U, Xtream Codes veya Stalker Portal oynatma listelerini oynatmaları için geliştirilmiş bir medya oynatıcıdır.\n\n" +
                    "• Uygulama içerisinde hiçbir canlı TV kanalı, film, dizi veya telif hakkıyla korunan yayın içeriği bulunmaz.\n" +
                    "• Uygulama herhangi bir yayın satışı, abonelik veya içerik sağlayıcılığı yapmaz.\n" +
                    "• Eklenen oynatma listelerinin yasal sorumluluğu tamamen kullanıcıya aittir."
            showCustomConfirmDialog("⚖️ Yasal Uyarı", legalMsg, "Anladım", false, null)
        })

        items.add(SettingRowItem("about_privacy", "🔒 Gizlilik Politikası") { _ ->
            val privacyMsg = "Gizliliğinize önem veriyoruz:\n\n" +
                    "• Eklediğiniz oynatma listeleri, favoriler, izleme geçmişi ve tema ayarları yalnızca kendi cihazınızın yerel belleğinde saklanır.\n" +
                    "• Kişisel verileriniz veya panel bilgileriniz hiçbir üçüncü taraf sunucuya gönderilmez, satılmaz veya paylaşılmaz.\n" +
                    "• İsteğe bağlı bulut yedekleme özelliği yalnızca sizin belirlediğiniz WebDAV hesabıyla doğrudan iletişim kurar."
            showCustomConfirmDialog("🔒 Gizlilik Politikası", privacyMsg, "Kapat", false, null)
        })

        items.add(SettingRowItem("about_changelog", "✨ Yenilikler (Sürüm Notları)") { _ ->
            val notesMsg = "• Hızlandırılmış ana sayfa ve akıcı film/dizi geçişleri\n" +
                    "• Genişleyen sol dikey menü ve tek tıkla hızlı panel güncelleme\n" +
                    "• Canlı ve yaklaşan maçlar için akıllı Spor ekranı ve maç hatırlatıcı\n" +
                    "• Hazır tema paketleri, desenli duvar kağıtları ve cihazdan fotoğraf seçme\n" +
                    "• Arka planda kesintisiz panel ekleme ve güncelleme desteği\n" +
                    "• Türkiye öncelikli akıllı grup ve son bölüm sıralaması"
            showCustomConfirmDialog("✨ Sürüm Notları (v$versionName)", notesMsg, "Kapat", false, null)
        })

        items.add(SettingRowItem("about_contact", "📧 İletişim ve Destek") { _ ->
            val contactMsg = "Öneri, hata bildirimi ve destek talepleriniz için bizimle iletişime geçebilirsiniz.\n\n" +
                    "Geliştirici: Mahir IPTV Player\n" +
                    "Geri bildirimleriniz uygulamayı geliştirmemize yardımcı olur."
            showCustomConfirmDialog("📧 İletişim ve Destek", contactMsg, "Kapat", false, null)
        })

        items.add(SettingRowItem("about_licenses", "📜 Açık Kaynak Lisansları") { _ ->
            val licMsg = "Bu uygulama aşağıdaki açık kaynak kütüphaneleri kullanmaktadır:\n\n" +
                    "• AndroidX & Material Components (Apache License 2.0)\n" +
                    "• AndroidX Media3 / ExoPlayer (Apache License 2.0)\n" +
                    "• Glide Image Loading Library (BSD / MIT / Apache 2.0)\n" +
                    "• Kotlin Standard Library & Coroutines (Apache License 2.0)"
            showCustomConfirmDialog("📜 Açık Kaynak Lisansları", licMsg, "Kapat", false, null)
        })

        val footerNote = TextView(this).apply {
            text = "Mahir IPTV Player  •  v$versionName (Build $versionCode)\nAndroid TV & Mobil için optimize edilmiştir."
            setTextColor(dialogMutedTextColor())
            textSize = UIHelper.getScaledSize(this@SettingsActivity, 13f)
            gravity = Gravity.CENTER
            setPadding(12, 20, 12, 16)
        }

        renderReorderableSettingsList("about", items, restoreIndex, footerNote) { showAboutSettingsUI(it) }
    }

    private fun showSelectionDialog(titleStr: String, options: Array<String>, currentIndex: Int, actionIdx: Int, onSelected: (Int) -> Unit) {
        val focusColorStr = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; applyThemedDialogBg(this); setPadding(36, 36, 36, 36); clipChildren = false; clipToPadding = false }
        container.addView(TextView(this).apply { text = titleStr; setTextColor(getThemeFocusColorInt()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 20f); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) })
        val scrollView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f); clipChildren = true; clipToPadding = true }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 8, 14, 8); clipChildren = false; clipToPadding = false }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        options.forEachIndexed { index, optText ->
            listContainer.addView(TextView(this).apply {
                text = if (index == currentIndex) "✅ $optText" else "      $optText"
                textSize = UIHelper.getScaledSize(this@SettingsActivity, 16f); setPadding(24, 24, 24, 24)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
                setupFocusableButton(this) { dialog.dismiss(); onSelected(index) }
            })
        }
        dialog.setOnCancelListener {
            lockLeftCategoryFocusBriefly(350L)
            if (actionIdx >= 0) loadCategoryUI(currentCategoryId, actionIdx)
        }
        scrollView.addView(listContainer); container.addView(scrollView); dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        if (options.size > 6) {
            dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.72).toInt(), (resources.displayMetrics.heightPixels * 0.80).toInt())
        }
    }

    private fun showGeneralUIMessage(message: String) {
        val container = layoutRightContainer ?: return
        container.removeAllViews()
        container.addView(TextView(this).apply { text = message; setTextColor(dialogPrimaryTextColor()); textSize = UIHelper.getScaledSize(this@SettingsActivity, 14f); setPadding(24, 24, 24, 24) })
    }
}

class SettingsCategoryAdapter(
    private val context: Context,
    private val categories: List<SettingsCategory>,
    initialCategoryId: Int,
    private val isRestoringRightPanel: Boolean,
    private val onItemSelected: (SettingsCategory) -> Unit
) : RecyclerView.Adapter<SettingsCategoryAdapter.ViewHolder>() {

    private var selectedPosition = categories.indexOfFirst { it.id == initialCategoryId }.coerceAtLeast(0)
    private var ignoreFocusEvents = true
    private var suppressUntilElapsedMs = 0L
    private var lastUserNavElapsedMs = 0L
    private var recycler: RecyclerView? = null

    // Renk/kalınlık hesapları bir kez yapılır (tema değişince Activity zaten yeniden oluşur)
    private val density = context.resources.displayMetrics.density
    private val isLightCat = WallpaperThemeManager.isLightThemeActive(context)
    private val focusColor = WallpaperThemeManager.getEffectiveFocusColor(context)
    private val strokeWidth = when (context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 5; 2 -> 9; else -> 5 }
    private val catTextNormal = if (isLightCat) Color.parseColor("#0F172A") else Color.WHITE
    private val catTextSelected = if (isLightCat) Color.parseColor("#0B1120") else Color.WHITE
    private val catBgNormal = if (isLightCat) Color.parseColor("#E6FFFFFF") else Color.parseColor("#1E1E2F")

    init { Handler(Looper.getMainLooper()).postDelayed({ ignoreFocusEvents = false }, 400) }

    fun suppressAutoFocusFor(durationMs: Long) {
        suppressUntilElapsedMs = android.os.SystemClock.elapsedRealtime() + durationMs
    }

    fun getSelectedPosition(): Int = selectedPosition

    fun setSelectedPositionSilently(pos: Int) {
        if (pos in categories.indices && pos != selectedPosition) {
            val oldPos = selectedPosition
            selectedPosition = pos
            restyle(oldPos)
            restyle(selectedPosition)
        }
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val txtTitle: TextView? = view.findViewById(R.id.txtCategoryName)
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        recycler = recyclerView
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        if (recycler === recyclerView) recycler = null
    }

    private fun styleHolder(holder: ViewHolder, highlighted: Boolean) {
        if (highlighted) {
            holder.itemView.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.argb(if (isLightCat) 95 else 120, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)), Color.argb(if (isLightCat) 25 else 15, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))).apply { cornerRadius = 12f; setStroke(strokeWidth, focusColor) }
            holder.txtTitle?.setTextColor(catTextSelected); holder.txtTitle?.setTypeface(null, android.graphics.Typeface.BOLD); holder.txtTitle?.setShadowLayer(if (isLightCat) 0f else 4f, 0f, 0f, Color.BLACK)
        } else {
            holder.itemView.background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 12f; setColor(catBgNormal); setStroke(if (isLightCat) 1 else 0, if (isLightCat) Color.parseColor("#330F172A") else Color.TRANSPARENT) }
            holder.txtTitle?.setTextColor(catTextNormal); holder.txtTitle?.setTypeface(null, android.graphics.Typeface.NORMAL); holder.txtTitle?.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
    }

    // Satırı yeniden bind etmeden doğrudan boyar (kaydırırken takılmayı önler)
    private fun restyle(position: Int) {
        if (position !in categories.indices) return
        val holder = recycler?.findViewHolderForAdapterPosition(position) as? ViewHolder
        if (holder != null) {
            val sel = (position == selectedPosition)
            holder.itemView.isSelected = sel; holder.itemView.isActivated = sel
            styleHolder(holder, sel)
        } else {
            notifyItemChanged(position)
        }
    }

    private fun selectPosition(newPos: Int) {
        if (newPos == RecyclerView.NO_POSITION || newPos == selectedPosition) return
        val oldPos = selectedPosition
        selectedPosition = newPos
        restyle(oldPos)
        restyle(newPos)
        onItemSelected(categories[newPos])
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_category, parent, false)
        val holder = ViewHolder(view)

        holder.txtTitle?.textSize = UIHelper.getScaledSize(context, 15f)
        val padH = (12 * density).toInt()
        val padV = (8 * density).toInt()
        view.setPadding(padH, padV, padH, padV)
        (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.bottomMargin = (6 * density).toInt()
            view.layoutParams = lp
        }
        view.isFocusable = true; view.isFocusableInTouchMode = false; view.isClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) view.defaultFocusHighlightEnabled = false

        view.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
            if (pos == selectedPosition) onItemSelected(categories[pos]) else selectPosition(pos)
        }
        view.setOnTouchListener { _, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> styleHolder(holder, true)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> styleHolder(holder, selectedPosition == holder.bindingAdapterPosition)
            }
            false
        }
        view.setOnFocusChangeListener { v, hasFocus ->
            val currentPos = holder.bindingAdapterPosition
            if (!hasFocus || ignoreFocusEvents || currentPos == RecyclerView.NO_POSITION) return@setOnFocusChangeListener
            val now = android.os.SystemClock.elapsedRealtime()
            // Sağ panel yenilenirken odak kendiliğinden 0. sıraya düştüyse aktif kategoriye geri çek.
            // Kullanıcı kumandayla geziniyorsa (son 600 ms) buna asla karışma.
            if (now < suppressUntilElapsedMs && currentPos != selectedPosition && now - lastUserNavElapsedMs > 600L) {
                val rv = v.parent as? RecyclerView
                rv?.post {
                    rv.layoutManager?.findViewByPosition(selectedPosition)?.requestFocus()
                        ?: rv.findViewHolderForAdapterPosition(selectedPosition)?.itemView?.requestFocus()
                }
                return@setOnFocusChangeListener
            }
            if (currentPos != selectedPosition) selectPosition(currentPos) else styleHolder(holder, true)
        }
        view.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
                lastUserNavElapsedMs = android.os.SystemClock.elapsedRealtime()
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) { if (pos == selectedPosition) onItemSelected(categories[pos]) else selectPosition(pos) }
                true
            } else false
        }
        return holder
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.txtTitle?.text = categories[position].title
        val isSelected = (position == selectedPosition)
        holder.itemView.isSelected = isSelected; holder.itemView.isActivated = isSelected
        styleHolder(holder, isSelected)
        if (isSelected && ignoreFocusEvents && !isRestoringRightPanel) holder.itemView.post { holder.itemView.requestFocus() }
    }

    override fun getItemCount(): Int = categories.size
}