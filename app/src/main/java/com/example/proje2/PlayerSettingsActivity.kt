package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class PlayerSettingsActivity : BaseActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var containerLayout: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val isLight = WallpaperThemeManager.isLightThemeActive(this)

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(40, 48, 40, 48)
            clipChildren = false
            clipToPadding = false
        }

        val txtTitle = TextView(this).apply {
            text = "⚙️ Gelişmiş Oynatıcı Ayarları"
            setTextColor(ThemeHelper.getThemeColor(this@PlayerSettingsActivity))
            textSize = UIHelper.getScaledSize(this@PlayerSettingsActivity, 22f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(16, 0, 0, 28)
        }
        rootLayout.addView(txtTitle)

        val panelWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(if (isLight) Color.parseColor("#E6F8FAFC") else Color.parseColor("#CC141926"))
                setStroke(3, if (isLight) Color.parseColor("#330F172A") else Color.parseColor("#8094A3B8"))
            }
            setPadding(24, 24, 24, 24)
            clipChildren = true
            clipToPadding = true
        }

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
        }
        containerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 10, 16, 10)
            clipChildren = false
            clipToPadding = false
        }
        scrollView.addView(containerLayout)
        panelWrapper.addView(scrollView)
        rootLayout.addView(panelWrapper)

        setContentView(rootLayout)
        WallpaperThemeManager.applyBackground(this)
        buildSettingsMenu()
    }

    // Basılı tutma koruması + PiP desteklenmeyen ekranda çökmeyi önleme
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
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

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun enterPictureInPictureMode() { /* desteklenmiyor */ }

    override fun enterPictureInPictureMode(params: android.app.PictureInPictureParams): Boolean = false

    private fun buildSettingsMenu() {
        containerLayout.removeAllViews()

        addSettingItem("🔘 Hızlı Menü Sıralaması ve Butonlar", "İzleme ekranındaki alt hızlı menüde hangi butonların görüneceğini ve sırasını belirler.", "") {
            showButtonToggleDialog()
        }

        val picPresetTitles = arrayOf("Orijinal", "Sinema (Koyu)", "Gece Modu (Sıcak)", "Yumuşak", "Canlı", "Özel")
        val curPicPreset = prefs.getInt("player_picture_preset", 0).coerceIn(0, picPresetTitles.lastIndex)
        addSettingItem(
            "🎨 Hazır Görüntü Modu",
            "Yayın çok parlak geliyorsa 'Sinema (Koyu)' veya 'Gece Modu' seçerek tek tıkla göz yormayan tona geçebilirsiniz.",
            picPresetTitles[curPicPreset]
        ) {
            val presetOptions = arrayOf("Orijinal", "Sinema (Koyu)", "Gece Modu (Sıcak)", "Yumuşak", "Canlı")
            showCustomSelectionDialog("🎨 Hazır Görüntü Modu", presetOptions) { sel ->
                val (dim, warmth, contrast, sat) = when (sel) {
                    1 -> intArrayOf(25, 0, 110, 100)
                    2 -> intArrayOf(30, 25, 95, 90)
                    3 -> intArrayOf(15, 10, 90, 95)
                    4 -> intArrayOf(0, 0, 120, 120)
                    else -> intArrayOf(0, 0, 100, 100)
                }
                prefs.edit()
                    .putInt("player_picture_preset", sel)
                    .putInt("player_picture_dim", dim)
                    .putInt("player_picture_warmth", warmth)
                    .putInt("player_picture_contrast", contrast)
                    .putInt("player_picture_saturation", sat)
                    .apply()
                buildSettingsMenu()
            }
        }

        val dimTitles = arrayOf("Kapalı (%0)", "Hafif (%10)", "Orta (%20)", "Koyu (%30)", "Çok Koyu (%40)", "Sinema (%50)", "Maksimum (%60)")
        val dimVals = intArrayOf(0, 10, 20, 30, 40, 50, 60)
        val curDim = prefs.getInt("player_picture_dim", 0)
        val dimIdx = dimVals.indexOf(curDim).let { if (it == -1) 0 else it }
        addSettingItem(
            "🌑 Görüntü Karartma (Parlaklık Kısma)",
            "Parlak canlı TV yayınlarını koyulaştırır. Sıfır işlemci yüküyle 4K yayınlarda bile kasmadan çalışır.",
            dimTitles[dimIdx]
        ) {
            showCustomSelectionDialog("🌑 Görüntü Karartma", dimTitles) { sel ->
                prefs.edit().putInt("player_picture_dim", dimVals[sel]).putInt("player_picture_preset", 5).apply()
                buildSettingsMenu()
            }
        }

        val warmTitles = arrayOf("Kapalı (%0)", "Hafif (%10)", "Orta (%20)", "Güçlü (%30)", "Maksimum (%40)")
        val warmVals = intArrayOf(0, 10, 20, 30, 40)
        val curWarm = prefs.getInt("player_picture_warmth", 0)
        val warmIdx = warmVals.indexOf(curWarm).let { if (it == -1) 0 else it }
        addSettingItem(
            "🌙 Göz Koruma / Gece Modu (Sıcak Ton)",
            "Sert beyaz ışığı yumuşatarak karanlık odada izlerken göz yorgunluğunu azaltır.",
            warmTitles[warmIdx]
        ) {
            showCustomSelectionDialog("🌙 Göz Koruma (Sıcak Ton)", warmTitles) { sel ->
                prefs.edit().putInt("player_picture_warmth", warmVals[sel]).putInt("player_picture_preset", 5).apply()
                buildSettingsMenu()
            }
        }

        val contrastTitles = arrayOf("Düşük (%80)", "Hafif Düşük (%90)", "Orijinal (%100)", "Canlı (%110)", "Yüksek (%120)", "Çok Yüksek (%130)")
        val contrastVals = intArrayOf(80, 90, 100, 110, 120, 130)
        val curContrast = prefs.getInt("player_picture_contrast", 100)
        val contrastIdx = contrastVals.indexOf(curContrast).let { if (it == -1) 2 else it }
        addSettingItem(
            "🎛️ Kontrast",
            "Görüntüdeki siyah-beyaz derinliğini ayarlar. Orijinal görüntü için %100, daha derin siyahlar için %110–120 seçin.",
            contrastTitles[contrastIdx]
        ) {
            showCustomSelectionDialog("🎛️ Kontrast", contrastTitles) { sel ->
                prefs.edit().putInt("player_picture_contrast", contrastVals[sel]).putInt("player_picture_preset", 5).apply()
                buildSettingsMenu()
            }
        }

        val satTitles = arrayOf("Soluk (%70)", "Doğal (%85)", "Orijinal (%100)", "Canlı (%115)", "Çok Canlı (%130)")
        val satVals = intArrayOf(70, 85, 100, 115, 130)
        val curSat = prefs.getInt("player_picture_saturation", 100)
        val satIdx = satVals.indexOf(curSat).let { if (it == -1) 2 else it }
        addSettingItem(
            "🌈 Renk Canlılığı (Doygunluk)",
            "Renklerin ne kadar canlı veya doğal görüneceğini ayarlar. Doğal görünüm için %100 önerilir.",
            satTitles[satIdx]
        ) {
            showCustomSelectionDialog("🌈 Renk Canlılığı", satTitles) { sel ->
                prefs.edit().putInt("player_picture_saturation", satVals[sel]).putInt("player_picture_preset", 5).apply()
                buildSettingsMenu()
            }
        }

        val zapTitles = arrayOf("Anında Geçiş (Hızlı Zapping)", "Listeden Seçerek Geçiş")
        val currentZap = prefs.getInt("player_zapping_mode", 0)
        addSettingItem("⚡ Zapping Stili", "'Anında Geçiş' TV kumandası gibi tek tuşla kanalı değiştirir. 'Listeden Seçerek' önce listeyi gösterir.", zapTitles[currentZap]) {
            showSelectionDialog("Zapping Stili", zapTitles, "player_zapping_mode")
        }

        val zapAnimTitles = arrayOf(
            "Kapalı (Anında Geçiş)",
            "Yumuşak Geçiş (Solma / Fade)",
            "Yatay Kayma (Sağ / Sol)",
            "Dikey Kayma (Yukarı / Aşağı)",
            "Yakınlaşarak Geçiş (Zoom In)",
            "Uzaklaşarak Geçiş (Zoom Out)",
            "Rastgele (Karışık)"
        )
        val curZapAnim = prefs.getInt("zapping_animation", 0).coerceIn(0, zapAnimTitles.lastIndex)
        addSettingItem("🎞️ Kanal Geçiş Animasyonu", "Kanal değiştirirken ekranda oynayacak geçiş efektini seçer. En hızlı geçiş için 'Kapalı', akıcı efekt için 'Yatay Kayma' veya 'Zoom' seçin.", zapAnimTitles[curZapAnim]) {
            showSelectionDialog("🎞️ Kanal Geçiş Animasyonu", zapAnimTitles, "zapping_animation")
        }

        val zapSpeedTitles = arrayOf(
            "Çok Hızlı (180 ms)",
            "Hızlı (260 ms)",
            "Normal (360 ms — Varsayılan)",
            "Yavaş (520 ms)",
            "Çok Yavaş (720 ms)"
        )
        val curZapSpeed = prefs.getInt("zapping_animation_speed", 2).coerceIn(0, zapSpeedTitles.lastIndex)
        addSettingItem("⚡ Kanal Geçiş Hızı", "Efektin ekranda ne kadar hızlı tamamlanacağını belirler. Hızlı ve hissedilir geçiş için 180–260 ms önerilir.", zapSpeedTitles[curZapSpeed]) {
            showSelectionDialog("⚡ Kanal Geçiş Hızı", zapSpeedTitles, "zapping_animation_speed")
        }

        val bufferTitles = arrayOf(
            "Hızlı Zapping (Düşük Buffer)",
            "Standart",
            "Stabil Mod (Yavaş İnternet İçin)",
            "Ultra Stabil (Geniş Tampon)"
        )
        val currentBuffer = prefs.getInt("player_buffer_size", 1).coerceIn(0, bufferTitles.lastIndex)
        addSettingItem("📡 Tampon Bellek (Buffer)", "Hızlı kanal değişimi için 'Düşük Buffer', yavaş internette donmadan rahat izlemek için 'Stabil Mod' veya 'Ultra Stabil' seçin.", bufferTitles[currentBuffer]) {
            showSelectionDialog("Tampon Bellek", bufferTitles, "player_buffer_size")
        }

        val streamFmtTitles = arrayOf("Otomatik", "HLS (M3U8) Öncelikli", "TS Öncelikli")
        val currentFmt = prefs.getInt("player_live_stream_format", 0).coerceIn(0, streamFmtTitles.lastIndex)
        addSettingItem("🎞️ Canlı Yayın Formatı", "Çoğu panelde 'Otomatik' en iyisidir. Sürekli takılma varsa 'HLS (M3U8)' daha dengeli, 'TS' ise daha hızlı açılır.", streamFmtTitles[currentFmt]) {
            showSelectionDialog("Canlı Yayın Formatı", streamFmtTitles, "player_live_stream_format")
        }

        val resLimitTitles = arrayOf("Sınırsız (Otomatik)", "En Fazla 1080p (FHD)", "En Fazla 720p (HD)")
        val currentResLimit = prefs.getInt("player_max_resolution", 0).coerceIn(0, resLimitTitles.lastIndex)
        addSettingItem("📺 Video Çözünürlük Sınırı", "Orijinal 4K/FHD kalite için 'Sınırsız' bırakın. İnternetiniz yavaşsa 1080p veya 720p seçerek donmayı azaltabilirsiniz.", resLimitTitles[currentResLimit]) {
            showSelectionDialog("Video Çözünürlük Sınırı", resLimitTitles, "player_max_resolution")
        }

        val isReconnectOn = prefs.getBoolean("player_auto_reconnect", true)
        addSettingItem("🔄 Donmada Otomatik Yeniden Bağlan", "Canlı yayın anlık koparsa siyah ekranda kalmadan otomatik yeniden bağlanır. Açık kalması önerilir.", if (isReconnectOn) "Açık" else "Kapalı") {
            prefs.edit().putBoolean("player_auto_reconnect", !isReconnectOn).apply()
            buildSettingsMenu()
        }

        val isAutoExternalOn = prefs.getBoolean("player_auto_external_on_error", false)
        addSettingItem("🚀 Hatada Harici Oynatıcıya Geç", "ExoPlayer bir yayını açamazsa cihazdaki VLC veya MX Player'a otomatik yönlendirir.", if (isAutoExternalOn) "Açık" else "Kapalı") {
            prefs.edit().putBoolean("player_auto_external_on_error", !isAutoExternalOn).apply()
            buildSettingsMenu()
        }

        val zapDelayTitles = arrayOf(
            "Anında Aç (Gecikmesiz — En Hızlı)",
            "300 ms (Hızlı Gezinme)",
            "500 ms (Önerilen — Aradaki Kanalları Yüklemez)",
            "800 ms (Rahat / Yavaş Gezinme)"
        )
        val zapDelayValues = intArrayOf(0, 300, 500, 800)
        val curZapDelay = prefs.getInt("player_zapping_delay_ms", 0)
        val zapDelayIdx = zapDelayValues.indexOf(curZapDelay).let { if (it == -1) 0 else it }
        addSettingItem(
            "⏳ Kanal Değiştirme (Zap) Gecikmesi",
            "Yukarı/Aşağı ile art arda kanal atlarken aradaki kanalların yüklenmemesi için bekleme süresi. 'Anında Aç' en hızlısıdır; 500 ms ise hızlı kanal gezerken TV'nin kasmasını önler.",
            zapDelayTitles[zapDelayIdx]
        ) {
            showValueSelectionDialog("Kanal Değiştirme Gecikmesi", zapDelayTitles, zapDelayValues, "player_zapping_delay_ms")
        }

        val audioLangTitles = arrayOf("Uygulama Dili (Varsayılan)", "Türkçe", "İngilizce", "Orijinal / Otomatik")
        val curAudioLang = prefs.getInt("player_default_audio_lang", 0).coerceIn(0, audioLangTitles.lastIndex)
        addSettingItem("🗣️ Varsayılan Ses Dili", "Çok dilli film ve dizilerde otomatik açılacak ses dilini seçer. Orijinal ses için 'Orijinal / Otomatik' seçin.", audioLangTitles[curAudioLang]) {
            showSelectionDialog("Varsayılan Ses Dili", audioLangTitles, "player_default_audio_lang")
        }

        val subLangTitles = arrayOf("Uygulama Dili (Varsayılan)", "Kapalı", "Türkçe", "İngilizce")
        val curSubLang = prefs.getInt("player_default_subtitle_lang", 0).coerceIn(0, subLangTitles.lastIndex)
        addSettingItem("💬 Varsayılan Altyazı Dili", "Film ve dizilerde altyazının otomatik açılmasını veya tamamen kapalı başlamasını sağlar.", subLangTitles[curSubLang]) {
            showSelectionDialog("Varsayılan Altyazı Dili", subLangTitles, "player_default_subtitle_lang")
        }

        val subBgTitles = arrayOf("Yarı Saydam Kutu (Varsayılan)", "Şeffaf (Sadece Gölgeli)", "Siyah Kutu (Yüksek Kontrast)")
        val curSubBg = prefs.getInt("subtitle_bg_style", 0).coerceIn(0, subBgTitles.lastIndex)
        addSettingItem("🎨 Altyazı Arka Plan Stili", "Parlak sahnelerde yazıları rahat okumak için 'Yarı Saydam' veya 'Siyah Kutu' seçebilirsiniz.", subBgTitles[curSubBg]) {
            showSelectionDialog("Altyazı Arka Plan Stili", subBgTitles, "subtitle_bg_style")
        }

        val isTunnelOn = prefs.getBoolean("player_tunneled_playback", false)
        addSettingItem("⚡ Tünel Modu (4K / HDR Tunneled Playback)", "4K/HDR ve 60fps yayınlarda TV donanımını doğrudan kullanarak akıcılığı artırır. Eski cihazlarda görüntü bozulursa kapatın.", if (isTunnelOn) "Açık" else "Kapalı") {
            prefs.edit().putBoolean("player_tunneled_playback", !isTunnelOn).apply()
            buildSettingsMenu()
        }

        val isAutoBackupOn = prefs.getBoolean("player_auto_backup_switch", true)
        addSettingItem("🛡️ Yayın Kopunca Yedek Kanala Otomatik Geç", "İzlediğiniz kanal açılmazsa veya koparsa diğer panellerdeki aynı kanalın yedeğine otomatik atlar. Açık olması önerilir.", if (isAutoBackupOn) "Açık" else "Kapalı") {
            prefs.edit().putBoolean("player_auto_backup_switch", !isAutoBackupOn).apply()
            buildSettingsMenu()
        }
    }

    private fun addSettingItem(title: String, desc: String, value: String, onClick: () -> Unit) {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val primaryText = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val descText = if (isLight) Color.parseColor("#475569") else Color.parseColor("#94A3B8")
        val cardNormalBg = if (isLight) Color.parseColor("#FFFFFF") else Color.parseColor("#161926")

        val itemLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 20
                marginStart = 6
                marginEnd = 6
            }
            setPadding(32, 30, 32, 30)
            isFocusable = true; isClickable = true; isFocusableInTouchMode = false
        }

        val textContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        textContainer.addView(TextView(this).apply { text = title; setTextColor(primaryText); textSize = 16f; setTypeface(null, android.graphics.Typeface.BOLD) })
        textContainer.addView(TextView(this).apply { text = desc; setTextColor(descText); textSize = 13f; setPadding(0, 8, 0, 0) })
        itemLayout.addView(textContainer)

        if (value.isNotEmpty()) {
            val txtValue = TextView(this).apply { text = value; setTextColor(ThemeHelper.getThemeColor(this@PlayerSettingsActivity)); textSize = 14f; setTypeface(null, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER_VERTICAL }
            itemLayout.addView(txtValue)
        }

        val focusColor = ThemeHelper.getThemeColor(this)
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 5; 2 -> 8; else -> 5 }
        val subtleBorder = if (isLight) Color.parseColor("#330F172A") else Color.argb(110, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))

        itemLayout.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f
            setColor(cardNormalBg)
            setStroke(2, subtleBorder)
        }
        itemLayout.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                v.background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(
                        Color.argb(if (isLight) 110 else 150, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                        Color.argb(if (isLight) 35 else 40, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                    )
                ).apply { cornerRadius = 18f; setStroke(strokeWidth, if (isLight) focusColor else Color.WHITE) }
                v.animate().scaleX(1.02f).scaleY(1.02f).setDuration(150).start()
            } else {
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 18f
                    setColor(cardNormalBg)
                    setStroke(2, subtleBorder)
                }
                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start()
            }
        }

        itemLayout.setOnClickListener { onClick() }
        itemLayout.setOnKeyListener { _, keyCode, event -> if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) { onClick(); true } else false }

        containerLayout.addView(itemLayout)
    }

    private fun applyThemedDialogBackground(view: android.view.View) {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val focusColor = ThemeHelper.getThemeColor(this)
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F2121524"))
            setStroke(strokeWidth, focusColor)
        }
    }

    private fun setupThemedDialogButton(btn: TextView, onClick: () -> Unit) {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val focusColor = ThemeHelper.getThemeColor(this)
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 5; 2 -> 8; else -> 5 }
        val normalBgColor = if (isLight) Color.parseColor("#FFFFFF") else Color.parseColor("#181C2B")
        val normalBorder = if (isLight) Color.parseColor("#330F172A") else Color.argb(100, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
        val normalText = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val focusedText = if (isLight) Color.parseColor("#0B1120") else Color.WHITE

        fun style(focused: Boolean) {
            if (focused) {
                btn.background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(
                        Color.argb(if (isLight) 110 else 160, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                        Color.argb(if (isLight) 35 else 45, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                    )
                ).apply {
                    cornerRadius = 16f
                    setStroke(strokeWidth, if (isLight) focusColor else Color.WHITE)
                }
                btn.setTextColor(focusedText)
                btn.setTypeface(null, android.graphics.Typeface.BOLD)
            } else {
                btn.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f
                    setColor(normalBgColor)
                    setStroke(2, normalBorder)
                }
                btn.setTextColor(normalText)
                btn.setTypeface(null, android.graphics.Typeface.NORMAL)
            }
        }

        btn.isFocusable = true
        btn.isFocusableInTouchMode = false
        btn.isClickable = true
        style(false)
        btn.setOnFocusChangeListener { v, hasFocus ->
            style(hasFocus)
            v.animate().scaleX(if (hasFocus) 1.02f else 1.0f).scaleY(if (hasFocus) 1.02f else 1.0f).setDuration(120).start()
        }
        btn.setOnClickListener { onClick() }
        btn.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                onClick()
                true
            } else false
        }
    }

    private fun showCustomSelectionDialog(title: String, options: Array<String>, onSelected: (Int) -> Unit) {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
            clipChildren = false
            clipToPadding = false
        }
        applyThemedDialogBackground(container)
        container.addView(TextView(this).apply { text = title; setTextColor(ThemeHelper.getThemeColor(this@PlayerSettingsActivity)); textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD); setPadding(12, 0, 12, 20) })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
            clipChildren = false
            clipToPadding = false
        }

        options.forEachIndexed { index, optTitle ->
            val btn = TextView(this).apply {
                text = optTitle
                textSize = 15f
                setPadding(32, 22, 32, 22)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 12
                }
            }
            setupThemedDialogButton(btn) { onSelected(index); dialog.dismiss() }
            listContainer.addView(btn)
        }
        scrollView.addView(listContainer)
        container.addView(scrollView)
        dialog.setContentView(container)
        dialog.show()
        val maxH = (resources.displayMetrics.heightPixels * 0.82).toInt()
        dialog.window?.setLayout(if (resources.displayMetrics.widthPixels > 1000) 820 else (resources.displayMetrics.widthPixels * 0.88).toInt(), if (options.size > 6) maxH else ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showSelectionDialog(title: String, options: Array<String>, prefKey: String) {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
            clipChildren = false
            clipToPadding = false
        }
        applyThemedDialogBackground(container)
        container.addView(TextView(this).apply { text = title; setTextColor(ThemeHelper.getThemeColor(this@PlayerSettingsActivity)); textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD); setPadding(12, 0, 12, 20) })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
            clipChildren = false
            clipToPadding = false
        }

        options.forEachIndexed { index, optTitle ->
            val btn = TextView(this).apply {
                text = optTitle
                textSize = 15f
                setPadding(32, 22, 32, 22)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 12
                }
            }
            setupThemedDialogButton(btn) { prefs.edit().putInt(prefKey, index).apply(); buildSettingsMenu(); dialog.dismiss() }
            listContainer.addView(btn)
        }
        scrollView.addView(listContainer)
        container.addView(scrollView)
        dialog.setContentView(container)
        dialog.show()
        val maxH = (resources.displayMetrics.heightPixels * 0.82).toInt()
        dialog.window?.setLayout(if (resources.displayMetrics.widthPixels > 1000) 820 else (resources.displayMetrics.widthPixels * 0.88).toInt(), if (options.size > 6) maxH else ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showValueSelectionDialog(title: String, options: Array<String>, values: IntArray, prefKey: String) {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
            clipChildren = false
            clipToPadding = false
        }
        applyThemedDialogBackground(container)
        container.addView(TextView(this).apply { text = title; setTextColor(ThemeHelper.getThemeColor(this@PlayerSettingsActivity)); textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD); setPadding(12, 0, 12, 20) })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
            clipChildren = false
            clipToPadding = false
        }

        options.forEachIndexed { index, optTitle ->
            val btn = TextView(this).apply {
                text = optTitle
                textSize = 15f
                setPadding(32, 22, 32, 22)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 12
                }
            }
            setupThemedDialogButton(btn) { prefs.edit().putInt(prefKey, values[index]).apply(); buildSettingsMenu(); dialog.dismiss() }
            listContainer.addView(btn)
        }
        scrollView.addView(listContainer)
        container.addView(scrollView)
        dialog.setContentView(container)
        dialog.show()
        val maxH = (resources.displayMetrics.heightPixels * 0.82).toInt()
        dialog.window?.setLayout(if (resources.displayMetrics.widthPixels > 1000) 820 else (resources.displayMetrics.widthPixels * 0.88).toInt(), if (options.size > 6) maxH else ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showButtonToggleDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val isLight = WallpaperThemeManager.isLightThemeActive(this)

        val mainContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(36, 36, 36, 36)
            clipChildren = false
            clipToPadding = false
        }
        applyThemedDialogBackground(mainContainer)

        val leftPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.4f)
            clipChildren = true
            clipToPadding = true
        }
        leftPanel.addView(TextView(this).apply { text = "🔘 Hızlı Menü Sıralaması"; setTextColor(ThemeHelper.getThemeColor(this@PlayerSettingsActivity)); textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD); setPadding(12, 0, 0, 20) })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            isSmoothScrollingEnabled = true
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipChildren = true
            clipToPadding = true
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 24, 8)
            clipChildren = false
            clipToPadding = false
        }
        scrollView.addView(listContainer)
        leftPanel.addView(scrollView)

        val rightPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f).apply { leftMargin = 24 }
            setPadding(12, 8, 12, 8)
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        rightPanel.addView(TextView(this).apply { text = "🛠️ İşlemler"; setTextColor(ThemeHelper.getThemeColor(this@PlayerSettingsActivity)); textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD); setPadding(8, 0, 0, 20) })

        val allAvailableButtons = linkedMapOf(
            "btn_settings" to "⚙️ Ayarlar (Genel)",
            "btn_recent_strip" to "🕒 Son Kanallar",
            "btn_backup_channel" to "🛡️ Yedek Kanal",
            "btn_epg_guide" to "📅 TV Rehberi (EPG)",
            "btn_recall" to "🔁 Önceki Kanal",
            "btn_audio_track" to "🗣️ Ses Kanalı",
            "btn_subtitle" to "💬 Altyazı",
            "btn_external" to "🚀 Harici Oynatıcı (VLC/MX)",
            "btn_fav" to "⭐ Favoriye Ekle / Çıkar",
            "btn_audio" to "🔊 Sesi Aç / Kapat",
            "btn_ratio" to "📐 Görüntü Oranı",
            "btn_picture" to "🎨 Görüntü Ayarı",
            "btn_pip" to "🔲 PiP Modu",
            "btn_multiview" to "📺 Çoklu Ekran",
            "btn_sleep" to "⏱️ Uyku Zamanlayıcı",
            "btn_vod" to "🎬 Filmler (VOD)",
            "btn_series" to "🍿 Diziler",
            "btn_zap_anim" to "🎞️ Kanal Geçiş Animasyonu",
            "btn_zap_speed" to "⚡ Geçiş Hızı",
            "btn_playback_speed" to "⏩ Oynatma Hızı (Film/Dizi)",
            "btn_subtitle_sync" to "⏱️ Altyazı Senkronu (Film/Dizi)"
        )

        val defaultOrder = allAvailableButtons.keys.joinToString(",")
        val currentOrder = (prefs.getString("quick_menu_order", defaultOrder) ?: defaultOrder).split(",").filter { allAvailableButtons.containsKey(it) }.toMutableList()
        allAvailableButtons.keys.forEach { if (!currentOrder.contains(it)) currentOrder.add(it) }

        var selectedIndex = 0
        val rowViews = mutableListOf<TextView>()

        for (i in 0 until currentOrder.size) {
            val rowBtn = TextView(this).apply { textSize = 15f; setPadding(32, 22, 32, 22); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }; isFocusable = true; isClickable = true; isFocusableInTouchMode = false; id = android.view.View.generateViewId() }
            listContainer.addView(rowBtn)
            rowViews.add(rowBtn)
        }

        val btnUp = TextView(this).apply { text = "▲ Yukarı Taşı"; textSize = 15f; setPadding(32, 22, 32, 22); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }; id = android.view.View.generateViewId() }
        val btnDown = TextView(this).apply { text = "▼ Aşağı Taşı"; textSize = 15f; setPadding(32, 22, 32, 22); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }; id = android.view.View.generateViewId() }
        val btnToggle = TextView(this).apply { text = "👁️ Görünürlüğü Değiştir"; textSize = 15f; setPadding(32, 22, 32, 22); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 20 }; id = android.view.View.generateViewId() }
        val btnClose = TextView(this).apply { text = "✔ Kapat"; textSize = 15f; setPadding(32, 22, 32, 22); gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); id = android.view.View.generateViewId() }

        rightPanel.addView(btnUp)
        rightPanel.addView(btnDown)
        rightPanel.addView(btnToggle)
        rightPanel.addView(btnClose)

        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        fun updateUI() {
            currentOrder.forEachIndexed { i, key ->
                val title = allAvailableButtons[key]!!
                val isEnabled = prefs.getBoolean("show_$key", true)
                val isSelected = (i == selectedIndex)

                rowViews[i].text = "${i + 1}. " + (if (isEnabled) "✅ $title" else "❌ $title (Gizli)")

                if (isSelected) {
                    rowViews[i].background = GradientDrawable().apply {
                        cornerRadius = 16f
                        setColor(if (isLight) Color.argb(65, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)) else Color.parseColor("#33FFFFFF"))
                        setStroke(3, focusColor)
                    }
                    rowViews[i].setTextColor(if (isLight) Color.parseColor("#0B1120") else Color.WHITE)
                    rowViews[i].setTypeface(null, android.graphics.Typeface.BOLD)
                } else {
                    rowViews[i].background = GradientDrawable().apply {
                        cornerRadius = 16f
                        setColor(if (isLight) Color.parseColor("#FFFFFF") else Color.parseColor("#1A1A24"))
                        if (isLight) setStroke(1, Color.parseColor("#330F172A"))
                    }
                    rowViews[i].setTextColor(if (isLight) Color.parseColor("#334155") else Color.LTGRAY)
                    rowViews[i].setTypeface(null, android.graphics.Typeface.NORMAL)
                }
            }

            val currentKey = currentOrder[selectedIndex]
            val isCurrentEnabled = prefs.getBoolean("show_$currentKey", true)
            btnToggle.text = if (isCurrentEnabled) "👁️‍🗨️ Butonu Gizle" else "👁️ Butonu Görünür Yap"

            prefs.edit().putString("quick_menu_order", currentOrder.joinToString(",")).apply()
        }

        rowViews.forEachIndexed { i, row ->
            row.setOnClickListener {
                selectedIndex = i
                updateUI()
            }
            row.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    selectedIndex = i
                    updateUI()
                    v.animate().scaleX(1.03f).scaleY(1.03f).setDuration(120).start()
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                }
            }
            row.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (i < rowViews.size - 1) rowViews[i + 1].requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (i > 0) rowViews[i - 1].requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { btnUp.requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> true
                    else -> false
                }
            }
        }

        setupThemedDialogButton(btnUp) {
            if (selectedIndex > 0) { val temp = currentOrder[selectedIndex]; currentOrder[selectedIndex] = currentOrder[selectedIndex - 1]; currentOrder[selectedIndex - 1] = temp; selectedIndex--; updateUI(); scrollView.post { scrollView.requestChildRectangleOnScreen(listContainer, android.graphics.Rect(0, rowViews[selectedIndex].top, 1, rowViews[selectedIndex].bottom), false) } }
        }
        setupThemedDialogButton(btnDown) {
            if (selectedIndex < currentOrder.size - 1) { val temp = currentOrder[selectedIndex]; currentOrder[selectedIndex] = currentOrder[selectedIndex + 1]; currentOrder[selectedIndex + 1] = temp; selectedIndex++; updateUI(); scrollView.post { scrollView.requestChildRectangleOnScreen(listContainer, android.graphics.Rect(0, rowViews[selectedIndex].top, 1, rowViews[selectedIndex].bottom), false) } }
        }
        setupThemedDialogButton(btnToggle) {
            val key = currentOrder[selectedIndex]; val isEnabled = prefs.getBoolean("show_$key", true); prefs.edit().putBoolean("show_$key", !isEnabled).apply(); updateUI()
        }
        setupThemedDialogButton(btnClose) { dialog.dismiss() }

        btnUp.nextFocusUpId = btnUp.id
        btnUp.nextFocusDownId = btnDown.id
        btnDown.nextFocusUpId = btnUp.id
        btnDown.nextFocusDownId = btnToggle.id
        btnToggle.nextFocusUpId = btnDown.id
        btnToggle.nextFocusDownId = btnClose.id
        btnClose.nextFocusUpId = btnToggle.id
        btnClose.nextFocusDownId = btnClose.id
        listOf(btnUp, btnDown, btnToggle, btnClose).forEach { b ->
            b.nextFocusLeftId = rowViews[0].id
            b.nextFocusRightId = b.id
            b.setOnKeyListener { v, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            rowViews[selectedIndex.coerceIn(0, rowViews.lastIndex)].requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            if (event.repeatCount == 0) v.performClick()
                            true
                        }
                        else -> false
                    }
                } else false
            }
        }

        updateUI()

        mainContainer.addView(leftPanel)
        mainContainer.addView(rightPanel)

        dialog.setContentView(mainContainer, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val dialogWidth = if (screenWidth > 1000) minOf((screenWidth * 0.92).toInt(), 1400) else (screenWidth * 0.95).toInt()
        val dialogHeight = (screenHeight * 0.92).toInt()
        dialog.window?.setLayout(dialogWidth, dialogHeight)
        dialog.show()
        rowViews[0].post { rowViews[0].requestFocus() }
    }
}
