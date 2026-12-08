package com.example.proje2

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class InstalledAppItem(
    val label: String,
    val packageName: String,
    val icon: Drawable
)

data class GlobalSearchItem(
    val channel: Channel,
    val playlistId: Long,
    val panelName: String
)

private data class DashboardSnapshot(
    val playlistId: Long,
    val kidsActive: Boolean,
    val panelStatusText: String,
    val orderList: List<String>,
    val appsList: List<InstalledAppItem>,
    val followedSeries: List<Pair<Channel, Boolean>>,
    val continueWatching: List<Channel>,
    val recentLive: List<Channel>,
    val newSeries: List<Channel>,
    val newMovies: List<Channel>,
    val favorites: List<Channel>,
    val liveMatches: List<LiveFootballFixture> = emptyList()
)

class DashboardActivity : BaseActivity() {

    companion object {
        private var hasAutoLaunchedStartup = false
        private var hasShownIntroAnimation = false
        private var hasPromptedFirstRunPlaylist = false

        // Hızlı anında açılış için RAM önbelleği
        private const val MAX_DASHBOARD_ROW_ITEMS = 12
        private val appsLoadLock = Any()

        @Volatile
        private var cachedApps: List<InstalledAppItem>? = null
        @Volatile
        private var cachedAppsFilterSignature: String = ""
        @Volatile
        private var cachedSnapshot: DashboardSnapshot? = null

        // Arka planda panel ekleme / güncelleme durum bilgisi (saatin yanında gösterilir)
        @Volatile
        var isBackgroundSyncRunning: Boolean = false
        @Volatile
        var backgroundSyncMessage: String = "İçerikler güncelleniyor..."

        fun setBackgroundSyncState(running: Boolean, message: String = "İçerikler güncelleniyor...") {
            isBackgroundSyncRunning = running
            if (message.isNotBlank()) {
                backgroundSyncMessage = message
            }
            if (!running) {
                clearDashboardCache()
            }
        }

        @Volatile
        private var cachedGlobalSearchAtMs: Long = 0L
        @Volatile
        private var cachedGlobalSearchKids: Boolean = false
        @Volatile
        private var cachedGlobalSearchIndex: List<Pair<GlobalSearchItem, String>> = emptyList()

        fun clearDashboardCache() {
            cachedSnapshot = null
            cachedGlobalSearchAtMs = 0L
            cachedGlobalSearchIndex = emptyList()
        }

        fun isKidsModeEnabled(context: Context): Boolean {
            return context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                .getBoolean("kids_mode_enabled", false)
        }

        private val ADULT_WORD_REGEX = Regex(
            "(?:\\+18|18\\+|\\b(?:adult|adults|xxx|porn|porno|erotic|erotik|erotique|sex|seks|nsfw|yetişkin|yetiskin|brazzers|playboy|penthouse|hustler|dorcel|redlight|vivid|bangbros|naughty|milf|hentai|xvideos|xnxx|onlyfans|stripclub|fetish|bdsm|hardcore|softcore)\\b)",
            RegexOption.IGNORE_CASE
        )

        fun isAdultContent(groupTitle: String?, title: String?): Boolean {
            val grp = groupTitle?.trim().orEmpty()
            val ttl = title?.trim().orEmpty()
            if (grp.isNotEmpty() && ADULT_WORD_REGEX.containsMatchIn(grp)) return true
            if (ttl.isNotEmpty() && ADULT_WORD_REGEX.containsMatchIn(ttl)) return true
            return false
        }

        fun matchesKidsContent(context: Context, groupTitle: String?, title: String?): Boolean {
            if (isAdultContent(groupTitle, title)) return false
            val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val customKeywords = (prefs.getString("kids_mode_keywords", "çocuk,kid,kids,çizgi,cartoon,animasyon,bebek,junior,disney,nickelodeon") ?: "")
                .split(",")
                .map { it.trim().lowercase(Locale("tr", "TR")) }
                .filter { it.isNotEmpty() }

            val grp = (groupTitle ?: "").lowercase(Locale("tr", "TR"))
            val ttl = (title ?: "").lowercase(Locale("tr", "TR"))
            return customKeywords.any { kw -> grp.contains(kw) || ttl.contains(kw) }
        }
    }

    private var targetPlaylistId: Long = -1L
    private lateinit var layoutDashboardSections: LinearLayout
    private lateinit var layoutTopInfoBar: LinearLayout
    private lateinit var txtClockDate: TextView
    private lateinit var txtPanelStatus: TextView
    private var btnDashboardNotifications: TextView? = null
    private var txtSyncStatusBadge: TextView? = null
    private var txtActiveConsBadge: TextView? = null
    private var lastActiveConsCheckMs: Long = 0L

    private val headerActionButtons = mutableListOf<ImageButton>()
    private var btnKidsModeHeader: ImageButton? = null
    private var btnNightModeHeader: ImageButton? = null
    private var headerTooltipPopup: android.widget.PopupWindow? = null

    private var themeFocusColor: Int = Color.parseColor("#00E5FF")
    private var themeStrokeWidth: Int = 5
    private var lastBackPressedTime: Long = 0L
    private var dashboardLoadJob: Job? = null
    private var liveMatchesLoadJob: Job? = null
    private val activityIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainUiHandler = Handler(Looper.getMainLooper())
    private var introExoPlayer: ExoPlayer? = null
    private val introHandler = Handler(Looper.getMainLooper())
    private var introOverlayView: View? = null
    @Volatile private var isDashboardInitialDataReady: Boolean = false
    @Volatile private var isIntroMinDurationReached: Boolean = false
    @Volatile private var pendingFirstRunPlaylistPrompt: Boolean = false

    // Önceden derlenmiş Regex'ler (açılışta binlerce kez tekrar derlenmesini önler)
    private val rxBrackets = Regex("\\([^)]*\\)|\\[[^\\]]*\\]|\\{[^}]*\\}")
    private val rxLangPrefix = Regex("^\\s*(?:\\|?[a-z]{2,7}\\|?)\\s*[:|\\-]+\\s*")
    private val rxSeasonEp1 = Regex("\\b(?:s\\d{1,2}\\s*e\\d{1,3}|\\d{1,2}x\\d{1,3}|ep\\.?\\s*\\d{1,3}|episode\\s*\\d{1,3})\\b")
    private val rxSeasonEp2 = Regex("\\b\\d{1,2}\\s*\\.?\\s*(sezon|bolum|part)\\b")
    private val rxSeasonEp3 = Regex("\\b(sezon|bolum|part)\\s*\\d{1,3}\\b")
    private val rxQualityTags = Regex("\\b(4k|uhd|fhd|hd|sd|raw|hevc|h265|h264|x264|x265|1080p|720p|2160p|bluray|webdl|webrip|hdrip|dublaj|dublajli|dub|dual|altyazili|altyazi|turkce|multi|sub|tr|en|eng|yerli|yabanci|yeni|full|netflix|amazon|prime|disney|blutv|exxen|tabii|gain|tod|mubi|hbo|max|appletv|puhutv|kanald|showtv|startv|atv|trt|trt1|tv8|nowtv)\\b")
    private val rxYear = Regex("\\b(19|20)\\d{2}\\b")
    private val rxNonAlnum = Regex("[^a-z0-9]")
    private val rxTrCode = Regex("""(^|[\s|\[\(\-_:/])tr([\s|\]\)\-_:/]|$)""", RegexOption.IGNORE_CASE)
    private val rxEnCode = Regex("""(^|[\s|\[\(\-_:])(en|eng|uk|us|usa)([\s|\]\)\-_:]|$)""", RegexOption.IGNORE_CASE)

    private fun dialogBgColor(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E")

    private fun dialogPrimaryText(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#0F172A") else Color.WHITE

    private fun dialogSubText(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#334155") else Color.LTGRAY

    private fun dialogMutedText(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#475569") else Color.parseColor("#A5B0C2")

    private fun dialogInputBg(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.WHITE else Color.parseColor("#1E1E2F")
    private var lastRenderedSignature: String = ""
    private var lastSyncVisibleState: Boolean = false
    private var lastDashboardLoadMs: Long = 0L
    private var activeVoiceSearchInput: EditText? = null
    private var activeVoiceSearchDialog: AlertDialog? = null
    private var pendingVoicePrompt: String = ""

    private fun handleSpokenText(spoken: String) {
        val forceDirect = (activeVoiceSearchInput == null)
        VoiceCommandHelper.handleVoiceCommandIfApplicable(
            activity = this,
            scope = activityIoScope,
            spokenRaw = spoken,
            forceDirectLaunch = forceDirect,
            onBeforeNavigate = {
                try { activeVoiceSearchDialog?.dismiss() } catch (_: Exception) {}
            },
            onNotACommand = { queryText ->
                activeVoiceSearchInput?.let { input ->
                    input.setText(queryText)
                    input.setSelection(queryText.length)
                }
            }
        )
    }

    private fun launchSystemVoiceIntent(promptText: String) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PROMPT, promptText)
        }
        try {
            voiceSearchLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            try {
                voiceSearchLauncher.launch(Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE))
            } catch (_: Exception) {
                Toast.makeText(this, "🎙️ Bu cihazda sesli arama servisi bulunamadı. QR ile telefondan arayabilirsiniz.", Toast.LENGTH_LONG).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "🎙️ Sesli arama başlatılamadı.", Toast.LENGTH_SHORT).show()
        }
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val prompt = pendingVoicePrompt.ifBlank { "Kanal, film veya dizi adını söyleyin..." }
        if (granted) {
            VoiceCommandHelper.showInAppVoiceDialog(
                activity = this,
                promptText = prompt,
                onSpokenResult = { handleSpokenText(it) },
                onFallbackSystemIntent = { launchSystemVoiceIntent(prompt) }
            )
        } else {
            launchSystemVoiceIntent(prompt)
        }
    }

    private fun launchVoiceWithBestMethod(promptText: String) {
        pendingVoicePrompt = promptText
        if (VoiceCommandHelper.hasAudioPermission(this)) {
            VoiceCommandHelper.showInAppVoiceDialog(
                activity = this,
                promptText = promptText,
                onSpokenResult = { handleSpokenText(it) },
                onFallbackSystemIntent = { launchSystemVoiceIntent(promptText) }
            )
        } else {
            audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startDirectVoiceCommand() {
        activeVoiceSearchInput = null
        launchVoiceWithBestMethod("Örn: 'TRT 1 aç', 'Spor aç', 'Ayarları aç'...")
    }

    private val voiceSearchLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrEmpty()) {
                handleSpokenText(spoken)
            }
        }
    }

    private fun normalizeSearchText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                'İ', 'I', 'ı', 'i' -> sb.append('i')
                'Ş', 'ş' -> sb.append('s')
                'Ğ', 'ğ' -> sb.append('g')
                'Ç', 'ç' -> sb.append('c')
                'Ö', 'ö' -> sb.append('o')
                'Ü', 'ü' -> sb.append('u')
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    private fun startVoiceSearchForInput(targetInput: EditText) {
        activeVoiceSearchInput = targetInput
        launchVoiceWithBestMethod("Kanal, film veya dizi adını söyleyin...")
    }

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockRunnable = object : Runnable {
        override fun run() {
            val sdf = SimpleDateFormat("HH:mm  •  dd MMMM yyyy, EEEE", Locale("tr", "TR"))
            txtClockDate.text = "🕒 ${sdf.format(Date())}"
            txtClockDate.setTextColor(
                if (WallpaperThemeManager.isLightThemeActive(this@DashboardActivity))
                    Color.parseColor("#0F172A")
                else
                    Color.parseColor("#E0E0E0")
            )
            if (NotificationCenterManager.promoteDueSportReminders(this@DashboardActivity)) {
                updateNotificationBadgeUI()
            }
            clockHandler.postDelayed(this, 30000)
        }
    }

    private val syncStatusRunnable = object : Runnable {
        override fun run() {
            updateSyncBadgeUI()
            clockHandler.postDelayed(this, 1200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dashboard)

        val intentPlId = intent.getLongExtra("PLAYLIST_ID", -1L)
        val savedActivePl = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getLong("last_active_playlist_id", -1L)
        targetPlaylistId = if (intentPlId > 0L) intentPlId else savedActivePl

        layoutDashboardSections = findViewById(R.id.layoutDashboardSections)
        layoutDashboardSections.clipChildren = true
        layoutDashboardSections.clipToPadding = true

        layoutTopInfoBar = findViewById(R.id.layoutTopInfoBar)
        txtClockDate = findViewById(R.id.txtClockDate)
        txtPanelStatus = findViewById(R.id.txtPanelStatus)
        btnDashboardNotifications = findViewById(R.id.btnDashboardNotifications)

        setupSyncStatusBadge()
        setupNotificationButtonTrigger()
        txtPanelStatus.visibility = View.GONE
        txtPanelStatus.isFocusable = false
        txtPanelStatus.isClickable = false

        try { startService(Intent(this, TransferBackgroundService::class.java)) } catch (_: Exception) {}

        findViewById<ImageButton>(R.id.btnHeaderBack)?.let {
            setupHeaderIconButton(it, "🚪 Çıkış / Geri") { handleExitAction() }
        }

        setupCard(R.id.cardLiveTv, "LIVE")
        setupCard(R.id.cardMovies, "MOVIE")
        setupCard(R.id.cardSeries, "SERIES")
        setupCard(R.id.cardSports, "SPORTS")
        setupCard(R.id.cardMusic, "MUSIC")

        val btnAdd = findViewById<ImageButton>(R.id.btnAddPlaylistHeader)
        val btnSettings = findViewById<ImageButton>(R.id.btnSettings)

        if (btnAdd != null) {
            val headerParent = btnAdd.parent as? LinearLayout
            if (headerParent != null) {
                val insertIndex = headerParent.indexOfChild(btnAdd).coerceAtLeast(0)
                val sizePx = dpToPx(40)
                val padPx = dpToPx(8)
                val marginEndPx = dpToPx(8)

                val btnKids = ImageButton(this).apply {
                    id = View.generateViewId()
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        marginEnd = marginEndPx
                    }
                    setPadding(padPx, padPx, padPx, padPx)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(android.R.drawable.ic_menu_compass)
                    contentDescription = "Çocuk Modu"
                }
                btnKidsModeHeader = btnKids

                val btnMyList = ImageButton(this).apply {
                    id = View.generateViewId()
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        marginEnd = marginEndPx
                    }
                    setPadding(padPx, padPx, padPx, padPx)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(android.R.drawable.btn_star_big_on)
                    contentDescription = "Listem"
                }

                val btnTransfer = ImageButton(this).apply {
                    id = View.generateViewId()
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        marginEnd = marginEndPx
                    }
                    setPadding(padPx, padPx, padPx, padPx)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(android.R.drawable.ic_menu_share)
                    contentDescription = "Paylaş"
                }

                val btnTonightPick = ImageButton(this).apply {
                    id = View.generateViewId()
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        marginEnd = marginEndPx
                    }
                    setPadding(padPx, padPx, padPx, padPx)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(android.R.drawable.ic_menu_help)
                    contentDescription = "Bu Akşam Ne İzlesem?"
                }

                val btnNight = ImageButton(this).apply {
                    id = View.generateViewId()
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        marginEnd = marginEndPx
                    }
                    setPadding(padPx, padPx, padPx, padPx)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(android.R.drawable.ic_lock_idle_alarm)
                    contentDescription = "Otomatik Gece Modu"
                }
                btnNightModeHeader = btnNight

                val isLightNow = WallpaperThemeManager.isLightThemeActive(this)
                val btnTheme = ImageButton(this).apply {
                    id = View.generateViewId()
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        marginEnd = marginEndPx
                    }
                    setPadding(padPx, padPx, padPx, padPx)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageBitmap(createThemeToggleBitmap())
                    contentDescription = if (isLightNow) "Karanlık Temaya Geç" else "Aydınlık Temaya Geç"
                }

                val btnVoiceCmd = ImageButton(this).apply {
                    id = View.generateViewId()
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        marginEnd = marginEndPx
                    }
                    setPadding(padPx, padPx, padPx, padPx)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(android.R.drawable.ic_btn_speak_now)
                    contentDescription = "Sesli Komut"
                }

                headerParent.addView(btnVoiceCmd, insertIndex)
                headerParent.addView(btnNight, insertIndex + 1)
                headerParent.addView(btnTonightPick, insertIndex + 2)
                headerParent.addView(btnKids, insertIndex + 3)
                headerParent.addView(btnMyList, insertIndex + 4)
                headerParent.addView(btnTransfer, insertIndex + 5)
                headerParent.addView(btnTheme, insertIndex + 6)

                setupHeaderIconButton(btnVoiceCmd, "🎙️ Sesli Komut (Örn: TRT 1 aç)") { startDirectVoiceCommand() }
                setupHeaderIconButton(btnNight, "🌙 Otomatik Gece Modu") { toggleAutoNightModeOneTap() }
                setupHeaderIconButton(btnTheme, "🌗 Karanlık / Aydınlık Tema") { toggleLightDarkThemeOneTap() }
                setupHeaderIconButton(btnTonightPick, "🎲 Bu Akşam Ne İzlesem?") { showTonightPickDialog() }
                setupHeaderIconButton(btnKids, "🧸 Çocuk Modu") { toggleKidsModeOneTap() }
                setupHeaderIconButton(btnMyList, "⭐ Listem") { showMyListDialog() }
                setupHeaderIconButton(btnTransfer, "📤 Paylaş") {
                    if (isKidsModeEnabled(this)) {
                        verifyMasterPinOrNotify("Paylaşım menüsü Çocuk Modunda kilitlidir.") {
                            try {
                                startActivity(Intent(this, TransferActivity::class.java))
                            } catch (e: Exception) {
                                Toast.makeText(this, "Paylaşım ekranı açılamadı", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else {
                        try {
                            startActivity(Intent(this, TransferActivity::class.java))
                        } catch (e: Exception) {
                            Toast.makeText(this, "Paylaşım ekranı açılamadı", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }

            setupHeaderIconButton(btnAdd, "➕ Panel Ekle") {
                if (isKidsModeEnabled(this)) {
                    verifyMasterPinOrNotify("Panel ekleme Çocuk Modunda kilitlidir.") {
                        AddPlaylistDialog(this) {
                            clearDashboardCache()
                            MainActivity.clearMemoryCache()
                            loadDashboardSections(forceRefresh = true)
                        }.show()
                    }
                } else {
                    AddPlaylistDialog(this) {
                        clearDashboardCache()
                        MainActivity.clearMemoryCache()
                        loadDashboardSections(forceRefresh = true)
                    }.show()
                }
            }
        }

        btnSettings?.let {
            setupHeaderIconButton(it, "⚙️ Ayarlar") {
                if (isKidsModeEnabled(this)) {
                    verifyMasterPinOrNotify("Ayarlar Çocuk Modunda kilitlidir.") {
                        try {
                            startActivity(Intent(this, SettingsActivity::class.java))
                        } catch (e: Exception) {
                            e.printStackTrace()
                            Toast.makeText(this, "Ayarlar ekranı henüz mevcut değil", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    try {
                        startActivity(Intent(this, SettingsActivity::class.java))
                    } catch (e: Exception) {
                        e.printStackTrace()
                        Toast.makeText(this, "Ayarlar ekranı henüz mevcut değil", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        findViewById<ImageButton>(R.id.btnSearch)?.let {
            setupHeaderIconButton(it, "🔍 Ara") {
                showDashboardSearchDialog()
            }
        }

        setupLeftSideRail()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleExitAction()
            }
        })

        applyAppTheme()
        findViewById<View>(R.id.cardLiveTv)?.requestFocus()
        checkStartupAutoLaunch()

        // Önce açılış videosunu ekrana getir; ana sayfa arka planda sessizce dolsun
        playStartupIntroAnimationIfNeeded()

        // Önbellekteki ana sayfa verisini (RAM veya Disk) ve Yüklü Uygulamaları video oynarken arka planda hazırla
        val prefsInit = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val kidsInit = isKidsModeEnabled(this)
        val needsAppsRow = !kidsInit && prefsInit.getBoolean("dashboard_section_visible_apps", true)

        val ramSnap = cachedSnapshot
        if (ramSnap != null && ramSnap.kidsActive == kidsInit && (!needsAppsRow || ramSnap.appsList.isNotEmpty() || cachedApps != null)) {
            renderDashboardSnapshot(ramSnap)
            isDashboardInitialDataReady = true
        } else {
            activityIoScope.launch {
                // Yüklü uygulamaları (APK) açılış videosu oynarken hemen tara ki ana sayfa bir bütün olarak gelsin
                val preloadedApps = if (needsAppsRow) getInstalledApps(forceReload = false) else emptyList()
                val diskSnap = loadSnapshotFromDiskCache()
                if (diskSnap != null && diskSnap.kidsActive == kidsInit) {
                    val completeDiskSnap = diskSnap.copy(appsList = preloadedApps)
                    cachedSnapshot = completeDiskSnap
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            renderDashboardSnapshot(completeDiskSnap)
                            isDashboardInitialDataReady = true
                            finishIntroOverlayIfReady(force = false)
                        }
                    }
                }
            }
        }

        loadDashboardSections(forceRefresh = false)
        NotificationCenterManager.runScheduledPanelUpdatesIfDue(this) {
            if (!isFinishing && !isDestroyed) {
                loadDashboardSections(forceRefresh = true)
            }
        }
        mainUiHandler.postDelayed({
            if (!isFinishing && !isDestroyed) {
                AppUpdateManager.checkForUpdates(this, silent = true)
            }
        }, 7500L)
    }

    // =========================================================================
    // 🎬 SESLİ MP4 AÇILIŞ VİDEOSU (ARKA PLANDA ANA SAYFAYI EŞZAMANLI HAZIRLAR)
    // res/raw/startup_intro.mp4 varsa videoyu oynatır; yoksa yedek logo animasyonunu gösterir.
    // =========================================================================
    private fun releaseIntroPlayer() {
        try {
            introExoPlayer?.let { player ->
                player.stop()
                player.release()
            }
        } catch (_: Exception) {}
        introExoPlayer = null
    }

    private fun finishIntroOverlayIfReady(force: Boolean = false) {
        val overlay = introOverlayView ?: return
        if (!force && (!isIntroMinDurationReached || !isDashboardInitialDataReady)) return
        introOverlayView = null
        introHandler.removeCallbacksAndMessages(null)
        releaseIntroPlayer()

        val rootContent = findViewById<ViewGroup>(android.R.id.content)
        overlay.animate()
            .alpha(0f)
            .setDuration(300L)
            .withEndAction {
                try {
                    rootContent?.removeView(overlay)
                    findViewById<View>(R.id.cardLiveTv)?.requestFocus()
                    LegalConsentHelper.showIfNeeded(this) {
                        maybeShowFirstRunPlaylistDialog()
                    }
                } catch (_: Exception) {}
            }
            .start()
    }

    private fun maybeShowFirstRunPlaylistDialog() {
        if (!LegalConsentHelper.isAccepted(this)) {
            if (introOverlayView == null && !isFinishing && !isDestroyed) {
                LegalConsentHelper.showIfNeeded(this) {
                    maybeShowFirstRunPlaylistDialog()
                }
            }
            return
        }
        if (!pendingFirstRunPlaylistPrompt || hasPromptedFirstRunPlaylist) return
        if (introOverlayView != null || isFinishing || isDestroyed) return
        pendingFirstRunPlaylistPrompt = false
        hasPromptedFirstRunPlaylist = true
        mainUiHandler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            try {
                AddPlaylistDialog(this, isFirstRunSetup = true) {
                    clearDashboardCache()
                    MainActivity.clearMemoryCache()
                    loadDashboardSections(forceRefresh = true)
                }.show()
            } catch (_: Exception) {}
        }, 250L)
    }

    @OptIn(UnstableApi::class)
    private fun playStartupIntroAnimationIfNeeded() {
        if (hasShownIntroAnimation) return
        hasShownIntroAnimation = true

        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("startup_intro_enabled", true)) return

        val rootContent = findViewById<ViewGroup>(android.R.id.content) ?: return
        val soundEnabled = prefs.getBoolean("startup_intro_sound_enabled", true)
        val rawVideoResId = resources.getIdentifier("startup_intro", "raw", packageName)

        isIntroMinDurationReached = false
        val visibleHoldMs = 8500L          // Video ekranda GERÇEKTEN göründükten sonra 8.5 saniye kalsın (tüm sütunlar ve APK'lar hazırlansın)
        val maxAfterVisibleMs = 11000L     // Veri hâlâ gelmediyse en geç 11 saniyede ana sayfayı aç
        val stallSafetyMs = 13000L         // Video hiç başlamazsa siyah ekranda kalmaması için emniyet süresi
        var visibleTimerStarted = false

        fun startVisibleCountdown() {
            if (visibleTimerStarted) return
            visibleTimerStarted = true
            introHandler.removeCallbacksAndMessages(null)
            introHandler.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    isIntroMinDurationReached = true
                    finishIntroOverlayIfReady(force = false)
                }
            }, visibleHoldMs)
            introHandler.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    isIntroMinDurationReached = true
                    finishIntroOverlayIfReady(force = true)
                }
            }, maxAfterVisibleMs)
        }

        val overlay = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#060810"))
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            elevation = dpToPx(96).toFloat()
            translationZ = dpToPx(96).toFloat()
        }
        introOverlayView = overlay
        rootContent.addView(overlay)
        overlay.requestFocus()

        fun showFallbackLogoInsideOverlay() {
            overlay.removeAllViews()
            overlay.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#060810"),
                    Color.parseColor("#0D1324"),
                    Color.parseColor("#05070E")
                )
            )
            val centerCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            }
            val logoFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dpToPx(116), dpToPx(116)).apply {
                    bottomMargin = dpToPx(18)
                }
                setPadding(dpToPx(14), dpToPx(14), dpToPx(14), dpToPx(14))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#141B2E"))
                    setStroke(dpToPx(2), themeFocusColor)
                }
                scaleX = 0.7f
                scaleY = 0.7f
                alpha = 0f
            }
            val logoImg = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                try {
                    setImageDrawable(packageManager.getApplicationIcon(applicationInfo))
                } catch (_: Exception) {
                    setImageResource(android.R.drawable.ic_media_play)
                }
            }
            logoFrame.addView(logoImg)

            val titleView = TextView(this).apply {
                text = "MAHİR IPTV PLAYER"
                setTextColor(Color.WHITE)
                textSize = 23f
                setTypeface(null, android.graphics.Typeface.BOLD)
                letterSpacing = 0.14f
                gravity = Gravity.CENTER
                alpha = 0f
            }
            val subView = TextView(this).apply {
                text = "İçerikleriniz hazırlanıyor..."
                setTextColor(Color.parseColor("#9BA8BD"))
                textSize = 12.5f
                gravity = Gravity.CENTER
                setPadding(0, dpToPx(10), 0, 0)
                alpha = 0f
            }
            centerCol.addView(logoFrame)
            centerCol.addView(titleView)
            centerCol.addView(subView)
            overlay.addView(centerCol)

            logoFrame.animate().alpha(1f).scaleX(1.0f).scaleY(1.0f).setDuration(600L).start()
            titleView.animate().alpha(1f).setStartDelay(200L).setDuration(500L).start()
            subView.animate().alpha(1f).setStartDelay(400L).setDuration(400L).start()
            if (soundEnabled) playSoftStartupChime()
            startVisibleCountdown()
        }

        if (rawVideoResId != 0) {
            try {
                val playerView = PlayerView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    setShutterBackgroundColor(Color.parseColor("#060810"))
                }
                overlay.addView(playerView)

                val player = ExoPlayer.Builder(this).build().apply {
                    volume = if (soundEnabled) 1.0f else 0.0f
                    repeatMode = Player.REPEAT_MODE_OFF
                    addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() {
                            // İlk video karesi ekrana geldiği ANDA 3 saniyelik sayacı başlat
                            startVisibleCountdown()
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED && !visibleTimerStarted) {
                                startVisibleCountdown()
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            releaseIntroPlayer()
                            showFallbackLogoInsideOverlay()
                        }
                    })
                }
                introExoPlayer = player
                playerView.player = player

                val videoUri = Uri.parse("android.resource://$packageName/$rawVideoResId")
                player.setMediaItem(MediaItem.fromUri(videoUri))
                player.prepare()
                player.playWhenReady = true
            } catch (_: Exception) {
                releaseIntroPlayer()
                showFallbackLogoInsideOverlay()
            }
        } else {
            showFallbackLogoInsideOverlay()
        }

        // Emniyet kilidi: Video hiç kare çizemezse siyah ekranda takılı kalmasın
        introHandler.postDelayed({
            if (!isFinishing && !isDestroyed && !visibleTimerStarted) {
                isIntroMinDurationReached = true
                finishIntroOverlayIfReady(force = true)
            }
        }, stallSafetyMs)
    }

    private fun playSoftStartupChime() {
        activityIoScope.launch {
            var track: AudioTrack? = null
            try {
                val sampleRate = 22050
                val durationSec = 1.05
                val numSamples = (sampleRate * durationSec).toInt()
                val pcm = ShortArray(numSamples)

                // Yumuşak sinematik akor (C4 + G4 + C5 -> E5 -> G5)
                val notes = doubleArrayOf(261.63, 392.00, 523.25, 659.25)
                val starts = doubleArrayOf(0.0, 0.08, 0.16, 0.28)

                for (i in 0 until numSamples) {
                    val t = i.toDouble() / sampleRate.toDouble()
                    var sample = 0.0
                    for (n in notes.indices) {
                        val dt = t - starts[n]
                        if (dt >= 0.0) {
                            val attack = (dt / 0.04).coerceAtMost(1.0)
                            val decay = kotlin.math.exp(-dt * 3.4)
                            sample += kotlin.math.sin(2.0 * Math.PI * notes[n] * dt) * attack * decay
                        }
                    }
                    val fadeOut = if (t > durationSec - 0.15) ((durationSec - t) / 0.15).coerceIn(0.0, 1.0) else 1.0
                    val value = (sample * 0.22 * fadeOut * Short.MAX_VALUE).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    pcm[i] = value.toShort()
                }

                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(pcm.size * 2)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(1150L)
            } catch (_: Exception) {
            } finally {
                try { track?.stop() } catch (_: Exception) {}
                try { track?.release() } catch (_: Exception) {}
            }
        }
    }

    private fun setupSyncStatusBadge() {
        val parent = txtClockDate.parent as? LinearLayout ?: return
        val clockIndex = parent.indexOfChild(txtClockDate)
        if (clockIndex < 0) return

        val badge = TextView(this).apply {
            text = "🔄 İçerikler güncelleniyor..."
            setTextColor(Color.WHITE)
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dpToPx(10), dpToPx(4), dpToPx(10), dpToPx(4))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dpToPx(10)
                marginEnd = dpToPx(6)
            }
        }
        parent.addView(badge, clockIndex + 1)
        txtSyncStatusBadge = badge

        val connBadge = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 11.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dpToPx(10), dpToPx(4), dpToPx(10), dpToPx(4))
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(Color.parseColor("#D9B71C1C"))
                setStroke(2, Color.parseColor("#FFD54F"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dpToPx(8)
                marginEnd = dpToPx(6)
            }
        }
        parent.addView(connBadge, clockIndex + 2)
        txtActiveConsBadge = connBadge

        updateSyncBadgeUI()
    }

    private fun checkActivePanelConnectionsAsync(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastActiveConsCheckMs < 60_000L) return
        lastActiveConsCheckMs = now
        activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(applicationContext)
            val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val playlists = dbHelper.getAllPlaylists().filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }
            val activePl = playlists.firstOrNull { it.id == targetPlaylistId }
                ?: playlists.firstOrNull { it.isActive == 1 }
                ?: playlists.firstOrNull()
                ?: return@launch

            val accInfo = XtreamApiClient().fetchAccountInfo(activePl.urlOrPath, forceRefresh = force)
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                val badge = txtActiveConsBadge ?: return@withContext
                if (accInfo != null && accInfo.activeCons > 1) {
                    val alias = prefs.getString("panel_alias_${activePl.id}", activePl.name) ?: activePl.name
                    badge.text = "⚠️ $alias: ${accInfo.activeCons}/${accInfo.maxConnections} cihaz aktif!"
                    badge.visibility = View.VISIBLE
                } else {
                    badge.visibility = View.GONE
                }
            }
        }
    }

    private fun updateSyncBadgeUI() {
        val badge = txtSyncStatusBadge ?: return
        val running = isBackgroundSyncRunning
        if (running) {
            badge.text = "🔄 $backgroundSyncMessage"
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(Color.parseColor("#CC1A2A38"))
                setStroke(2, themeFocusColor)
            }
            badge.setTextColor(themeFocusColor)
            if (badge.visibility != View.VISIBLE) {
                badge.visibility = View.VISIBLE
            }
        } else {
            if (badge.visibility != View.GONE) {
                badge.visibility = View.GONE
            }
            // Arka plan güncellemesi az önce bittiyse sütunları tazele
            if (lastSyncVisibleState) {
                loadDashboardSections(forceRefresh = true)
            }
        }
        lastSyncVisibleState = running
    }

    private fun setupNotificationButtonTrigger() {
        val btn = btnDashboardNotifications ?: return
        btn.isFocusable = true
        btn.isFocusableInTouchMode = false
        btn.isClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            btn.defaultFocusHighlightEnabled = false
        }
        applyNotificationButtonStyle(false)
        btn.setOnFocusChangeListener { _, hasFocus ->
            applyNotificationButtonStyle(hasFocus)
        }
        btn.setOnClickListener {
            showNotificationCenterDialog()
        }
        btn.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                showNotificationCenterDialog()
                true
            } else false
        }
        updateNotificationBadgeUI()
    }

    private fun applyNotificationButtonStyle(isFocused: Boolean) {
        val btn = btnDashboardNotifications ?: return
        val unread = NotificationCenterManager.getUnreadCount(this)
        val padH = dpToPx(10)
        val padV = dpToPx(4)
        btn.setPadding(padH, padV, padH, padV)
        val accent = if (unread > 0) Color.parseColor("#FF5252") else themeFocusColor
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        if (isFocused) {
            val startColor = Color.argb(165, Color.red(accent), Color.green(accent), Color.blue(accent))
            val endColor = Color.argb(55, Color.red(accent), Color.green(accent), Color.blue(accent))
            btn.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(startColor, endColor)).apply {
                cornerRadius = dpToPx(12).toFloat()
                setStroke(themeStrokeWidth, if (isLight) accent else Color.WHITE)
            }
            btn.setTextColor(Color.WHITE)
        } else {
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                val bgCol = if (isLight) {
                    if (unread > 0) Color.parseColor("#26DC2626") else Color.parseColor("#E6FFFFFF")
                } else {
                    if (unread > 0) Color.parseColor("#35FF5252") else Color.parseColor("#24FFFFFF")
                }
                setColor(bgCol)
                setStroke(dpToPx(1).coerceAtLeast(2), Color.argb(if (unread > 0) 210 else 110, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
            val txtCol = if (isLight) {
                if (unread > 0) Color.parseColor("#B91C1C") else Color.parseColor("#0F172A")
            } else {
                if (unread > 0) Color.parseColor("#FFD54F") else Color.parseColor("#E0E0E0")
            }
            btn.setTextColor(txtCol)
        }
    }

    private fun updateNotificationBadgeUI() {
        val btn = btnDashboardNotifications ?: return
        val unread = NotificationCenterManager.getUnreadCount(this)
        btn.text = if (unread > 0) "🔔 Bildirimler ($unread)" else "🔔 Bildirimler"
        applyNotificationButtonStyle(btn.hasFocus())
    }

    private fun showNotificationCenterDialog() {
        NotificationCenterManager.promoteDueSportReminders(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 34, 40, 34)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(dialogBgColor())
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }

        container.addView(TextView(this).apply {
            text = "🔔 Bildirim Merkezi"
            setTextColor(themeFocusColor)
            textSize = 19f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 6)
        })

        container.addView(TextView(this).apply {
            text = "Takip ettiğiniz dizilere yeni bölüm eklendiğinde ve hatırlattığınız maçlar yaklaştığında burada görünür."
            setTextColor(dialogMutedText())
            textSize = 12.5f
            setPadding(0, 0, 0, 14)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.52).toInt()
            )
            clipChildren = true
            clipToPadding = true
        }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scrollView.addView(listContainer)
        container.addView(scrollView)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val fmtTime = SimpleDateFormat("dd.MM HH:mm", Locale("tr", "TR"))

        fun populateList() {
            listContainer.removeAllViews()
            val items = NotificationCenterManager.getNotifications(this)
            if (items.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "Şu an yeni bir bildiriminiz yok.\n\n• Dizi detay sayfasından 'Takip Et' yaptığınız dizilere yeni bölüm geldiğinde,\n• Spor sayfasından 'Hatırlat' dediğiniz maçlara 5 dakika kaldığında bildirimler burada görünecektir."
                    setTextColor(Color.parseColor("#B8C2D4"))
                    textSize = 14f
                    setPadding(16, 28, 16, 28)
                })
                return
            }

            items.forEachIndexed { idx, notif ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(24, 18, 24, 18)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 10 }
                    isFocusable = true
                    isFocusableInTouchMode = false
                    isClickable = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                }

                val prefixDot = if (!notif.isRead) "🔴 " else "✓ "
                val tvTitle = TextView(this).apply {
                    text = "$prefixDot${notif.title}"
                    setTextColor(if (!notif.isRead) dialogPrimaryText() else dialogMutedText())
                    textSize = 15f
                    setTypeface(null, if (!notif.isRead) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                }
                val timeStr = if (notif.timestampMs > 0L) fmtTime.format(Date(notif.timestampMs)) else ""
                val subText = listOfNotNull(
                    notif.subtitle.takeIf { it.isNotBlank() },
                    timeStr.takeIf { it.isNotBlank() }
                ).joinToString("  •  ")
                val tvSub = TextView(this).apply {
                    text = subText
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 12.5f
                    setPadding(0, dpToPx(4), 0, 0)
                }

                row.addView(tvTitle)
                row.addView(tvSub)
                applyThemedCardBackground(row, false, 12)
                row.setOnFocusChangeListener { v, hasFocus ->
                    applyThemedCardBackground(v, hasFocus, 12)
                }

                val openAction = {
                    NotificationCenterManager.markRead(this, notif.id)
                    updateNotificationBadgeUI()
                    dialog.dismiss()
                    if (notif.type == "SERIES_NEW") {
                        markFollowedSeriesSeen(notif.channelTitle.ifBlank { notif.title.substringAfter(":").trim() }, notif.timestampMs / 1000L)
                        startActivity(Intent(this, SeriesDetailActivity::class.java).apply {
                            putExtra("SERIES_NAME", notif.channelTitle.ifBlank { notif.title.substringAfter(":").trim() })
                            putExtra("SERIES_ID", notif.streamUrl.substringAfterLast("/"))
                            putExtra("PLAYLIST_ID", notif.playlistId)
                        })
                    } else if (notif.streamUrl.isNotBlank() && notif.playlistId > 0L) {
                        startActivity(Intent(this, PlayerActivity::class.java).apply {
                            putExtra("url", notif.streamUrl)
                            putExtra("VIDEO_ID", notif.channelTitle.ifBlank { notif.title })
                            putExtra("PLAYLIST_ID", notif.playlistId)
                            putExtra("GROUP_NAME", notif.groupName.ifBlank { "Spor" })
                            putExtra("CONTENT_TYPE", "LIVE")
                        })
                    } else {
                        startActivity(Intent(this, SportsActivity::class.java))
                    }
                }
                row.setOnClickListener { openAction() }
                row.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        openAction()
                        true
                    } else false
                }
                listContainer.addView(row)
                if (idx == 0) row.post { row.requestFocus() }
            }
        }

        populateList()

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 0)
        }

        fun makeActionBtn(label: String, weight: Float = 1f, marginEndDp: Int = 8, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(dialogPrimaryText())
                setPadding(16, 16, 16, 16)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
                    marginEnd = dpToPx(marginEndDp)
                }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                applyThemedCardBackground(this, false, 12)
                setOnFocusChangeListener { v, hasFocus -> applyThemedCardBackground(v, hasFocus, 12) }
                setOnClickListener { onClick() }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        onClick()
                        true
                    } else false
                }
            }
        }

        actionRow.addView(makeActionBtn("✔ Tümünü Okundu İşaretle") {
            NotificationCenterManager.markAllRead(this)
            updateNotificationBadgeUI()
            populateList()
        })
        actionRow.addView(makeActionBtn("🗑️ Temizle") {
            NotificationCenterManager.clearAll(this)
            updateNotificationBadgeUI()
            populateList()
        })
        actionRow.addView(makeActionBtn("Kapat", marginEndDp = 0) {
            dialog.dismiss()
        })

        container.addView(actionRow)
        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.76).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun setupPanelStatusTrigger() {
        txtPanelStatus.isFocusable = true
        txtPanelStatus.isFocusableInTouchMode = false
        txtPanelStatus.isClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            txtPanelStatus.defaultFocusHighlightEnabled = false
        }
        applyPanelStatusStyle(false)

        txtPanelStatus.setOnFocusChangeListener { _, hasFocus ->
            applyPanelStatusStyle(hasFocus)
        }
        txtPanelStatus.setOnClickListener {
            showAllPanelsExpiryDialog()
        }
        txtPanelStatus.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN &&
                (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                showAllPanelsExpiryDialog()
                true
            } else false
        }
    }

    private fun applyPanelStatusStyle(isFocused: Boolean) {
        val padH = dpToPx(12)
        val padV = dpToPx(6)
        txtPanelStatus.setPadding(padH, padV, padH, padV)
        if (isFocused) {
            val startColor = Color.argb(140, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            val endColor = Color.argb(40, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            txtPanelStatus.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(startColor, endColor)).apply {
                cornerRadius = dpToPx(12).toFloat()
                setStroke(themeStrokeWidth, themeFocusColor)
            }
            txtPanelStatus.setTextColor(Color.WHITE)
        } else {
            txtPanelStatus.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(Color.parseColor("#B8161926"))
                setStroke(1, Color.argb(110, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)))
            }
            txtPanelStatus.setTextColor(themeFocusColor)
        }
    }

    private fun showAllPanelsExpiryDialog() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 36)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(dialogBgColor())
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }

        container.addView(TextView(this).apply {
            text = "📡 Tüm Paneller ve Bitiş Tarihleri"
            setTextColor(themeFocusColor)
            textSize = 19f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 6)
        })

        container.addView(TextView(this).apply {
            text = "Panele tıklayarak aktif paneli değiştirebilirsiniz."
            setTextColor(dialogMutedText())
            textSize = 12.5f
            setPadding(0, 0, 0, 16)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.56).toInt()
            )
            clipChildren = true
            clipToPadding = true
        }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listContainer.addView(TextView(this).apply {
            text = "⏳ Panel bilgileri yükleniyor..."
            setTextColor(dialogSubText())
            textSize = 14f
            setPadding(12, 16, 12, 16)
        })
        scrollView.addView(listContainer)
        container.addView(scrollView)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnClose = TextView(this).apply {
            text = "✔ Kapat"
            textSize = 15f
            setTextColor(dialogPrimaryText())
            setPadding(24, 18, 24, 18)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16 }
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
        }
        applyThemedCardBackground(btnClose, false, 12)
        btnClose.setOnFocusChangeListener { v, hasFocus -> applyThemedCardBackground(v, hasFocus, 12) }
        btnClose.setOnClickListener { dialog.dismiss() }
        btnClose.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                dialog.dismiss()
                true
            } else false
        }
        container.addView(btnClose)

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.72).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(this@DashboardActivity)
            val allPlaylists = dbHelper.getAllPlaylists()

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                listContainer.removeAllViews()

                if (allPlaylists.isEmpty()) {
                    listContainer.addView(TextView(this@DashboardActivity).apply {
                        text = "Henüz kayıtlı bir panel bulunmuyor."
                        setTextColor(dialogSubText())
                        textSize = 15f
                        setPadding(12, 20, 12, 20)
                    })
                    return@withContext
                }

                allPlaylists.forEach { pl ->
                    val alias = prefs.getString("panel_alias_${pl.id}", pl.name) ?: pl.name
                    val isHidden = prefs.getBoolean("panel_hidden_${pl.id}", false)
                    val isSelected = pl.id == targetPlaylistId
                    val cachedStalkerExp = prefs.getString("stalker_exp_${pl.id}", "")?.trim().orEmpty()
                    val rawExp = pl.expDate.trim().ifEmpty { cachedStalkerExp }
                    val isStalkerMissingExp = rawExp.isEmpty() && pl.urlOrPath.startsWith("stalker://", ignoreCase = true)

                    val expiryLabel = when {
                        rawExp.isNotEmpty() -> "Bitiş: $rawExp"
                        isStalkerMissingExp -> "Bitiş: Kontrol ediliyor..."
                        else -> "Bitiş: Belirtilmemiş / Süresiz"
                    }
                    val stateLabel = when {
                        isHidden -> "Gizli"
                        isSelected -> "Seçili"
                        else -> pl.type.ifBlank { "Panel" }
                    }

                    val row = LinearLayout(this@DashboardActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(24, 18, 24, 18)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 10 }
                        isFocusable = true
                        isFocusableInTouchMode = false
                        isClickable = true
                    }

                    val tvTitle = TextView(this@DashboardActivity).apply {
                        text = "${if (isSelected) "✅ " else "🗂️ "}$alias  •  [$stateLabel]"
                        setTextColor(if (isSelected) themeFocusColor else dialogPrimaryText())
                        textSize = 15.5f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                    }

                    val tvExpiry = TextView(this@DashboardActivity).apply {
                        text = "📅 $expiryLabel"
                        setTextColor(if (rawExp.isNotEmpty()) Color.parseColor("#E6EAF2") else Color.parseColor("#A5B0C2"))
                        textSize = 13.5f
                        setPadding(0, dpToPx(4), 0, 0)
                    }

                    row.addView(tvTitle)
                    row.addView(tvExpiry)

                    applyThemedCardBackground(row, false, 12)
                    row.setOnFocusChangeListener { v, hasFocus ->
                        applyThemedCardBackground(v, hasFocus, 12)
                        tvTitle.setTextColor(if (hasFocus) dialogPrimaryText() else if (isSelected) themeFocusColor else dialogPrimaryText())
                    }

                    val selectPanelAction = {
                        prefs.edit()
                            .putBoolean("panel_hidden_${pl.id}", false)
                            .putLong("last_active_playlist_id", pl.id)
                            .apply()
                        targetPlaylistId = pl.id
                        MainActivity.clearMemoryCache()
                        dialog.dismiss()
                        loadDashboardSections(forceRefresh = false)
                        Toast.makeText(this@DashboardActivity, "📡 Aktif panel: $alias", Toast.LENGTH_SHORT).show()
                    }
                    row.setOnClickListener { selectPanelAction() }
                    row.setOnKeyListener { _, keyCode, event ->
                        if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                            selectPanelAction()
                            true
                        } else false
                    }

                    listContainer.addView(row)

                    if (isStalkerMissingExp) {
                        activityIoScope.launch {
                            val fetchedExp = try {
                                StalkerApiClient().fetchAccountExpiryDate(pl.urlOrPath)?.trim().orEmpty()
                            } catch (_: Exception) {
                                ""
                            }
                            if (fetchedExp.isNotEmpty()) {
                                prefs.edit().putString("stalker_exp_${pl.id}", fetchedExp).apply()
                            }
                            withContext(Dispatchers.Main) {
                                if (isFinishing || isDestroyed) return@withContext
                                if (fetchedExp.isNotEmpty()) {
                                    tvExpiry.text = "📅 Bitiş: $fetchedExp"
                                    tvExpiry.setTextColor(Color.parseColor("#E6EAF2"))
                                    if (pl.id == targetPlaylistId) {
                                        val kidsActive = isKidsModeEnabled(this@DashboardActivity)
                                        val baseStr = "📡 $alias  •  Bitiş: $fetchedExp"
                                        txtPanelStatus.text = if (kidsActive) "🧸 Çocuk Modu Aktif  •  $baseStr" else baseStr
                                    }
                                } else {
                                    tvExpiry.text = "📅 Bitiş: Belirtilmemiş / Süresiz"
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun toggleAutoNightModeOneTap() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val nowOn = !prefs.getBoolean("player_auto_night_mode", false)
        prefs.edit().putBoolean("player_auto_night_mode", nowOn).apply()
        btnNightModeHeader?.let { applyHeaderButtonStyle(it, it.hasFocus()) }
        Toast.makeText(
            this,
            if (nowOn) "🌙 Otomatik Gece Modu AÇILDI (22:00 – 07:00)" else "☀️ Otomatik Gece Modu KAPATILDI",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun toggleKidsModeOneTap() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val currentlyEnabled = prefs.getBoolean("kids_mode_enabled", false)
        if (!currentlyEnabled) {
            prefs.edit().putBoolean("kids_mode_enabled", true).apply()
            clearDashboardCache()
            MainActivity.clearMemoryCache()
            applyAppTheme()
            loadDashboardSections(forceRefresh = true)
            Toast.makeText(this, "🧸 Çocuk Modu AÇILDI", Toast.LENGTH_SHORT).show()
        } else {
            verifyMasterPinOrNotify("Çocuk Modunu kapatmak için PIN girin.") {
                prefs.edit().putBoolean("kids_mode_enabled", false).apply()
                clearDashboardCache()
                MainActivity.clearMemoryCache()
                applyAppTheme()
                loadDashboardSections(forceRefresh = true)
                Toast.makeText(this, "✅ Çocuk Modu KAPATILDI", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun verifyMasterPinOrNotify(reasonText: String, onSuccess: () -> Unit) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val savedPin = prefs.getString("parental_master_pin", "") ?: ""
        if (savedPin.isEmpty()) {
            onSuccess()
            return
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 36)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(dialogBgColor())
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }

        container.addView(TextView(this).apply {
            text = "🔒 Ebeveyn PIN Doğrulama"
            setTextColor(themeFocusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })

        container.addView(TextView(this).apply {
            text = reasonText
            setTextColor(dialogSubText())
            textSize = 13.5f
            setPadding(0, 0, 0, 16)
        })

        val pinInput = EditText(this).apply {
            hint = "4 haneli PIN"
            setHintTextColor(Color.GRAY)
            setTextColor(dialogPrimaryText())
            textSize = 16f
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(24, 18, 24, 18)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(dialogInputBg())
                setStroke(2, themeFocusColor)
            }
            isSingleLine = true
            requestFocus()
        }
        container.addView(pinInput)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnOk = TextView(this).apply {
            text = "✔ Onayla"
            textSize = 15f
            setTextColor(dialogPrimaryText())
            gravity = Gravity.CENTER
            setPadding(24, 18, 24, 18)
            isFocusable = true
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16 }
        }
        applyThemedCardBackground(btnOk, false, 12)
        btnOk.setOnClickListener {
            if (pinInput.text.toString().trim() == savedPin) {
                dialog.dismiss()
                onSuccess()
            } else {
                Toast.makeText(this, "❌ Hatalı PIN!", Toast.LENGTH_SHORT).show()
            }
        }
        container.addView(btnOk)
        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
    }

    // Karanlık / Aydınlık tema kısayolu: yarısı dolu daire ikonu (renk, buton stiliyle verilir)
    private fun createThemeToggleBitmap(): android.graphics.Bitmap {
        val size = 96
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 8f
        }
        val rect = android.graphics.RectF(12f, 12f, 84f, 84f)
        canvas.drawOval(rect, paint)
        paint.style = android.graphics.Paint.Style.FILL
        canvas.drawArc(rect, 90f, 180f, true, paint)
        return bmp
    }

    private fun toggleLightDarkThemeOneTap() {
        hideHeaderTooltip()
        val switchedToLight = WallpaperThemeManager.toggleLightDarkTheme(this)
        Toast.makeText(
            this,
            if (switchedToLight) "☀️ Açık Tema aktif edildi" else "🌙 Karanlık Tema aktif edildi",
            Toast.LENGTH_SHORT
        ).show()
        recreate()
    }

    private fun applyHeaderButtonStyle(button: ImageButton, isFocused: Boolean) {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val isKidsActive = (button == btnKidsModeHeader) && isKidsModeEnabled(this)
        val isNightActive = (button == btnNightModeHeader) && getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getBoolean("player_auto_night_mode", false)
        val isSpecialActive = isKidsActive || isNightActive
        val activeTint = when {
            isKidsActive -> if (isLight) Color.parseColor("#15803D") else Color.parseColor("#4CAF50")
            isNightActive -> if (isLight) Color.parseColor("#B45309") else Color.parseColor("#FFD54F")
            isLight -> Color.parseColor("#0F172A")
            else -> themeFocusColor
        }

        if (isFocused) {
            val startColor = Color.argb(175, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            val endColor = Color.argb(65, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            button.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(startColor, endColor)).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setStroke(themeStrokeWidth, themeFocusColor)
            }
            button.setColorFilter(Color.WHITE)
        } else {
            val subtleBorder = if (isSpecialActive) activeTint else if (isLight) Color.parseColor("#330F172A") else Color.argb(95, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            val bgColor = when {
                isLight -> Color.WHITE
                isKidsActive -> Color.parseColor("#183320")
                isNightActive -> Color.parseColor("#332910")
                else -> Color.parseColor("#CC181B28")
            }
            button.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(bgColor)
                setStroke(if (isSpecialActive) 3 else 2, subtleBorder)
            }
            button.setColorFilter(activeTint)
        }
    }

    // =========================================================================
    // 📌 SOL DİKEY MENÜ: Üstteki 8 buton sol kenarda dar bir ikon sütununa taşınır.
    // Kumandayla sola basınca odak sütuna geçer ve sütun yazılarıyla açılır;
    // sağa basınca / odak içeriğe dönünce tekrar daralır.
    // =========================================================================
    private var sideRailActive = false
    private var railStyleRefresher: (() -> Unit)? = null

    private fun setupLeftSideRail() {
        try {
            val anySrc = findViewById<ImageButton>(R.id.btnSearch) ?: return
            val oldGroup = anySrc.parent as? LinearLayout ?: return
            val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                    as? androidx.constraintlayout.widget.ConstraintLayout ?: return
            val header = findViewById<View>(R.id.globalHeader)

            val buttons = (0 until oldGroup.childCount).mapNotNull { oldGroup.getChildAt(it) as? ImageButton }
            if (buttons.isEmpty()) return
            oldGroup.removeAllViews()

            val btnSize = dpToPx(38)
            val labels = mutableListOf<TextView>()
            val rowRefreshers = mutableListOf<() -> Unit>()

            // Odak sadece ikona değil, ikon + yazı satırının tamamına verilir.
            // Yazı rengi sütun arka planıyla aynı tema bilgisinden seçilir (açık temada koyu, koyu temada açık).
            fun styleRailRow(row: LinearLayout, btn: ImageButton, label: TextView, focused: Boolean) {
                val light = WallpaperThemeManager.isLightThemeActive(this)
                if (focused) {
                    row.background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(
                            Color.argb(175, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)),
                            Color.argb(65, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
                        )
                    ).apply {
                        cornerRadius = dpToPx(12).toFloat()
                        setStroke(themeStrokeWidth, themeFocusColor)
                    }
                    btn.background = ColorDrawable(Color.TRANSPARENT)
                    btn.setColorFilter(if (light) Color.parseColor("#0F172A") else Color.WHITE)
                    label.setTextColor(if (light) Color.parseColor("#0B1120") else Color.WHITE)
                } else {
                    row.background = null
                    label.setTextColor(if (light) Color.parseColor("#0F172A") else Color.parseColor("#E6EAF2"))
                }
            }

            val rail = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpToPx(8), dpToPx(8), dpToPx(8), dpToPx(8))
                clipChildren = false
                clipToPadding = false
            }

            buttons.forEach { btn ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    clipChildren = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dpToPx(2)
                        bottomMargin = dpToPx(2)
                    }
                }
                btn.layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
                row.addView(btn)

                val label = TextView(this).apply {
                    text = btn.contentDescription?.toString() ?: ""
                    setTextColor(WallpaperThemeManager.getPrimaryTextColor(this@DashboardActivity))
                    textSize = 14f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    maxLines = 1
                    setPadding(dpToPx(12), 0, dpToPx(10), 0)
                    visibility = View.GONE
                    isFocusable = false
                    isClickable = false
                }
                row.addView(label)
                labels.add(label)
                rail.addView(row)

                val prevFocusListener = btn.onFocusChangeListener
                btn.setOnFocusChangeListener { v, hasFocus ->
                    prevFocusListener?.onFocusChange(v, hasFocus)
                    styleRailRow(row, btn, label, hasFocus)
                }
                styleRailRow(row, btn, label, btn.hasFocus())
                rowRefreshers.add { styleRailRow(row, btn, label, btn.hasFocus()) }
            }

            fun railBackground(expanded: Boolean): GradientDrawable {
                val r = dpToPx(14).toFloat()
                val isLightRail = WallpaperThemeManager.isLightThemeActive(this)
                return GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
                    val bgHex = if (isLightRail) {
                        if (expanded) "#FFFFFF" else "#F8FAFC"
                    } else {
                        if (expanded) "#F2161925" else "#E6161925"
                    }
                    setColor(Color.parseColor(bgHex))
                    setStroke(
                        dpToPx(if (isLightRail) 2 else 1),
                        if (isLightRail) Color.parseColor("#330F172A") else Color.argb(if (expanded) 150 else 80, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
                    )
                }
            }

            val scroll = ScrollView(this).apply {
                id = View.generateViewId()
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                isFillViewport = true
                clipChildren = false
                clipToPadding = false
                background = railBackground(false)
                // Kartların yükselti (elevation) değerlerinin üstünde çizilsin
                elevation = dpToPx(80).toFloat()
                translationZ = dpToPx(80).toFloat()
                addView(rail, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }

            val lp = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 0).apply {
                topToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                topMargin = dpToPx(4)
                bottomMargin = dpToPx(4)
            }
            root.addView(scroll, lp)

            // Üst başlık satırı artık boş: gizle (üstteki içerik yukarı kayar, yer kazanılır)
            header?.visibility = View.GONE

            // İçeriği dar sütunun sağına al (sütun kapalıyken yer kaplar, açılınca üstüne biner)
            val railWidthPx = btnSize + dpToPx(16) + dpToPx(6)
            listOf(R.id.layoutTopInfoBar, R.id.layoutTopCards, R.id.scrollDashboardSections).forEach { viewId ->
                findViewById<View>(viewId)?.let { v ->
                    (v.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams)?.let { clp ->
                        clp.marginStart = railWidthPx
                        v.layoutParams = clp
                    }
                }
            }

            var expanded = false
            fun setExpanded(value: Boolean) {
                if (value == expanded) return
                expanded = value
                labels.forEach { it.visibility = if (value) View.VISIBLE else View.GONE }
                scroll.background = railBackground(value)
            }

            railStyleRefresher = {
                scroll.background = railBackground(expanded)
                rowRefreshers.forEach { it() }
            }

            root.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus ->
                var inRail = false
                var v: View? = newFocus
                while (v != null) {
                    if (v === scroll) { inRail = true; break }
                    v = v.parent as? View
                }
                setExpanded(inRail)
            }

            sideRailActive = true
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun hideHeaderTooltip() {
        try {
            headerTooltipPopup?.dismiss()
        } catch (_: Exception) {}
        headerTooltipPopup = null
    }

    private fun showHeaderTooltip(anchor: View, label: String) {
        hideHeaderTooltip()
        if (sideRailActive) return
        if (label.isBlank() || isFinishing || isDestroyed) return

        val dynamicLabel = when {
            anchor == btnKidsModeHeader && isKidsModeEnabled(this) -> "🧸 Çocuk Modu: AÇIK"
            anchor == btnNightModeHeader && getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getBoolean("player_auto_night_mode", false) -> "🌙 Gece Modu: AÇIK (22:00 – 07:00)"
            else -> label
        }

        val tooltipView = TextView(this).apply {
            text = dynamicLabel
            setTextColor(Color.WHITE)
            textSize = 12.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dpToPx(12), dpToPx(6), dpToPx(12), dpToPx(6))
            maxLines = 1
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(Color.parseColor("#F0121624"))
                setStroke(dpToPx(2), themeFocusColor)
            }
            elevation = dpToPx(16).toFloat()
        }

        tooltipView.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val tipW = tooltipView.measuredWidth
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val screenW = resources.displayMetrics.widthPixels
        val marginPx = dpToPx(10)

        var xPos = loc[0] + (anchor.width - tipW) / 2
        if (xPos + tipW > screenW - marginPx) {
            xPos = screenW - tipW - marginPx
        }
        if (xPos < marginPx) {
            xPos = marginPx
        }
        val yPos = loc[1] + anchor.height + dpToPx(6)

        val popup = android.widget.PopupWindow(
            tooltipView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = false
            isTouchable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dpToPx(18).toFloat()
        }

        try {
            popup.showAtLocation(anchor, Gravity.NO_GRAVITY, xPos, yPos)
            headerTooltipPopup = popup
        } catch (_: Exception) {}
    }

    private fun setupHeaderIconButton(button: ImageButton, tooltipLabel: String = "", onClick: () -> Unit) {
        button.isFocusable = true
        button.isFocusableInTouchMode = false
        button.isClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            button.defaultFocusHighlightEnabled = false
        }
        if (!headerActionButtons.contains(button)) {
            headerActionButtons.add(button)
        }
        applyHeaderButtonStyle(button, button.hasFocus())

        button.setOnFocusChangeListener { v, hasFocus ->
            applyHeaderButtonStyle(v as ImageButton, hasFocus)
            if (hasFocus) {
                v.animate().scaleX(1.10f).scaleY(1.10f).setDuration(120).start()
                if (tooltipLabel.isNotBlank()) {
                    v.post { if (v.hasFocus()) showHeaderTooltip(v, tooltipLabel) }
                }
            } else {
                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                hideHeaderTooltip()
            }
        }
        button.setOnClickListener {
            hideHeaderTooltip()
            onClick()
        }
        button.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                hideHeaderTooltip()
                onClick()
                true
            } else false
        }
    }

    private fun showMyListDialog() {
        val kidsActive = isKidsModeEnabled(this)
        CustomFolderManager.showMyListAndFoldersDialog(
            context = this,
            kidsActive = kidsActive,
            activePlaylistId = targetPlaylistId
        ) { item, plId ->
            openChannelFromDashboard(item, if (plId > 0L) plId else targetPlaylistId)
        }
    }

    private fun showDashboardSearchDialog() {
        val kidsActive = isKidsModeEnabled(this)
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val dialogBgColor = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E")
        val primaryTxt = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val subTxt = if (isLight) Color.parseColor("#475569") else Color.parseColor("#A5B0C2")
        val inputBg = if (isLight) Color.WHITE else Color.parseColor("#1E1E2F")

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 32)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(dialogBgColor)
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }

        val searchHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 }
        }
        searchHeaderRow.addView(TextView(this).apply {
            text = if (kidsActive) "🧸 Çocuk Modu Arama" else "🔍 Tüm Panellerde Ortak Arama"
            setTextColor(themeFocusColor)
            textSize = 19f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val btnVoiceSearch = TextView(this).apply {
            text = "🎙️ Sesli Ara"
            textSize = 13.5f
            setTextColor(primaryTxt)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(22, 12, 22, 12)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 10 }
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
        }
        val btnQrSearch = TextView(this).apply {
            text = "📱 QR ile Telefondan Yaz"
            textSize = 13.5f
            setTextColor(primaryTxt)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(22, 12, 22, 12)
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
        }
        applyThemedCardBackground(btnVoiceSearch, false, 10)
        btnVoiceSearch.setOnFocusChangeListener { v, hasFocus ->
            applyThemedCardBackground(v, hasFocus, 10)
            (v as TextView).setTextColor(if (hasFocus && !isLight) Color.WHITE else primaryTxt)
        }
        searchHeaderRow.addView(btnVoiceSearch)

        applyThemedCardBackground(btnQrSearch, false, 10)
        btnQrSearch.setOnFocusChangeListener { v, hasFocus ->
            applyThemedCardBackground(v, hasFocus, 10)
            (v as TextView).setTextColor(if (hasFocus && !isLight) Color.WHITE else primaryTxt)
        }
        searchHeaderRow.addView(btnQrSearch)
        container.addView(searchHeaderRow)

        val txtSearchStatus = TextView(this).apply {
            text = "⏳ Tüm paneller hazırlanıyor..."
            setTextColor(subTxt)
            textSize = 12.5f
            setPadding(0, 0, 0, 12)
        }
        container.addView(txtSearchStatus)

        val searchInput = EditText(this).apply {
            hint = "En az 2 harf yazın veya 🎙️ Sesli Ara'ya basın..."
            setHintTextColor(if (isLight) Color.parseColor("#64748B") else Color.GRAY)
            setTextColor(primaryTxt)
            textSize = 16f
            setPadding(28, 20, 28, 20)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(inputBg)
                setStroke(3, themeFocusColor)
            }
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            isSingleLine = true
            requestFocus()
        }
        container.addView(searchInput)

        val openQrSearchAction = {
            QrRemoteHelper.showQrSearchDialog(this) { query ->
                searchInput.setText(query)
                searchInput.setSelection(query.length)
            }
        }
        val startVoiceAction = { startVoiceSearchForInput(searchInput) }
        btnVoiceSearch.setOnClickListener { startVoiceAction() }
        btnVoiceSearch.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                startVoiceAction()
                true
            } else false
        }
        btnQrSearch.setOnClickListener { openQrSearchAction() }
        btnQrSearch.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                openQrSearchAction()
                true
            } else false
        }

        val recyclerResults = RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.50).toInt()
            ).apply { topMargin = 14 }
            layoutManager = LinearLayoutManager(this@DashboardActivity)
            clipChildren = true
            clipToPadding = true
        }
        container.addView(recyclerResults)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        activeVoiceSearchDialog = dialog
        dialog.setOnDismissListener { if (activeVoiceSearchDialog === dialog) activeVoiceSearchDialog = null }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        val btnClose = TextView(this).apply {
            text = "❌ Kapat"
            textSize = 15f
            setTextColor(primaryTxt)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(24, 18, 24, 18)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
        }
        applyThemedCardBackground(btnClose, false, 12)
        btnClose.setOnFocusChangeListener { v, hasFocus ->
            applyThemedCardBackground(v, hasFocus, 12)
            (v as TextView).setTextColor(if (hasFocus && !isLight) Color.WHITE else primaryTxt)
        }
        btnClose.setOnClickListener { dialog.dismiss() }
        btnClose.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                dialog.dismiss()
                true
            } else false
        }
        container.addView(btnClose)

        var indexedSearchItems = listOf<Pair<GlobalSearchItem, String>>()
        var searchReady = false
        var filterJob: Job? = null

        fun runFilter(rawQuery: String) {
            filterJob?.cancel()
            val query = normalizeSearchText(rawQuery.trim())
            if (query.isEmpty()) {
                recyclerResults.adapter = null
                if (searchReady) {
                    txtSearchStatus.text = "✅ ${indexedSearchItems.size} içerik aramaya hazır (en az 2 harf yazın)"
                }
                return
            }
            if (query.length < 2) {
                recyclerResults.adapter = null
                txtSearchStatus.text = "🔎 Benzerliklerin çıkması için en az 2 harf yazın..."
                return
            }
            if (!searchReady) {
                txtSearchStatus.text = "⏳ İçerikler yükleniyor, hazır olunca otomatik aranacak..."
                return
            }
            filterJob = activityIoScope.launch(Dispatchers.Default) {
                val filtered = indexedSearchItems
                    .asSequence()
                    .filter { it.second.contains(query) }
                    .sortedWith(
                        compareBy<Pair<GlobalSearchItem, String>> {
                            when {
                                it.second.startsWith(query) -> 0
                                it.second.substringBefore(" | ").contains(query) -> 1
                                else -> 2
                            }
                        }.thenBy { it.first.channel.title.length }
                    )
                    .take(150)
                    .map { it.first }
                    .toList()

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    txtSearchStatus.text = if (filtered.isEmpty()) {
                        "❌ '$rawQuery' için sonuç bulunamadı."
                    } else {
                        "✅ ${filtered.size} benzer sonuç bulundu (Panel & Grup bilgisiyle)"
                    }
                    recyclerResults.adapter = GlobalSearchAdapter(filtered) { clickedItem ->
                        dialog.dismiss()
                        openChannelFromDashboard(clickedItem.channel, clickedItem.playlistId)
                    }
                }
            }
        }

        val nowMs = System.currentTimeMillis()
        if (cachedGlobalSearchIndex.isNotEmpty() && cachedGlobalSearchKids == kidsActive && (nowMs - cachedGlobalSearchAtMs) < 180_000L) {
            indexedSearchItems = cachedGlobalSearchIndex
            searchReady = true
            txtSearchStatus.text = "✅ ${indexedSearchItems.size} içerik aramaya hazır (en az 2 harf yazın)"
        } else {
            activityIoScope.launch {
                val dbHelper = DatabaseHelper.getInstance(this@DashboardActivity)
                val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                val allPrefsSnap = prefs.all
                val visiblePlaylists = dbHelper.getAllPlaylists()
                    .filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }

                val collected = ArrayList<Pair<GlobalSearchItem, String>>(2048)
                for (pl in visiblePlaylists) {
                    val panelName = prefs.getString("panel_alias_${pl.id}", pl.name) ?: pl.name
                    val hiddenGroups = allPrefsSnap.keys
                        .filter { it.startsWith("group_visible_${pl.id}_") && allPrefsSnap[it] == false }
                        .map { it.removePrefix("group_visible_${pl.id}_") }
                        .toSet()

                    val live = dbHelper.getFilteredChannelsByType(this@DashboardActivity, pl.id, ContentType.LIVE)
                    val movies = dbHelper.getFilteredChannelsByType(this@DashboardActivity, pl.id, ContentType.MOVIE)
                    val series = dbHelper.getFilteredChannelsByType(this@DashboardActivity, pl.id, ContentType.SERIES)

                    for (ch in (live + movies + series)) {
                        val grp = ch.groupTitle ?: "Genel"
                        val allowedByKids = !kidsActive || matchesKidsContent(this@DashboardActivity, grp, ch.title)
                        if (allowedByKids && !hiddenGroups.contains(grp) && allPrefsSnap["channel_visible_${pl.id}_${ch.title}"] != false) {
                            val normKey = normalizeSearchText(ch.title) + " | " + normalizeSearchText(grp)
                            collected.add(GlobalSearchItem(ch, pl.id, panelName) to normKey)
                        }
                    }
                }

                cachedGlobalSearchIndex = collected
                cachedGlobalSearchKids = kidsActive
                cachedGlobalSearchAtMs = System.currentTimeMillis()

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    indexedSearchItems = collected
                    searchReady = true
                    txtSearchStatus.text = "✅ ${visiblePlaylists.size} panelde toplam ${collected.size} içerik aramaya hazır (en az 2 harf yazın)"
                    if (searchInput.text.isNotEmpty()) {
                        runFilter(searchInput.text.toString())
                    }
                }
            }
        }

        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                runFilter(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.88).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        searchInput.post {
            searchInput.requestFocus()
            try {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Exception) {}
        }
    }


    // =========================================================================
    // 🎲 TEK TIKLA "BU AKŞAM NE İZLESEM?" ÖNERİ SİHİRBAZI
    // =========================================================================
    private fun showTonightPickDialog() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val kidsActive = isKidsModeEnabled(this)
        val screenH = resources.displayMetrics.heightPixels
        val posterHeightPx = (screenH * 0.28f).toInt().coerceIn(dpToPx(78), dpToPx(116))

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(18).toFloat()
                setColor(dialogBgColor())
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }

        container.addView(TextView(this).apply {
            text = "🎲 Bu Akşam Ne İzlesem?"
            setTextColor(themeFocusColor)
            textSize = 16.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dpToPx(2))
        })

        val txtSub = TextView(this).apply {
            text = "⏳ Panelinizdeki yüksek puanlı ve öne çıkan yapımlar seçiliyor..."
            setTextColor(dialogMutedText())
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, dpToPx(8))
        }
        container.addView(txtSub)

        val cardsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpToPx(10) }
        }
        container.addView(cardsRow)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val rootScroll = ScrollView(this).apply {
            isFillViewport = false
            addView(container)
        }

        val dialog = AlertDialog.Builder(this).setView(rootScroll).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun styleTonightActionBtn(btn: TextView, isFocused: Boolean, isPrimary: Boolean) {
            if (isFocused) {
                btn.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(10).toFloat()
                    setColor(themeFocusColor)
                    setStroke(dpToPx(2), Color.WHITE)
                }
                btn.setTextColor(Color.parseColor("#0B0D14"))
            } else {
                btn.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(10).toFloat()
                    setColor(if (isPrimary) Color.parseColor("#1E2940") else Color.parseColor("#1A1E2E"))
                    setStroke(dpToPx(2), if (isPrimary) themeFocusColor else Color.parseColor("#66FFFFFF"))
                }
                btn.setTextColor(Color.WHITE)
            }
        }

        val btnShuffle = TextView(this).apply {
            text = "🔄 Başka Öner"
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dpToPx(14), dpToPx(9), dpToPx(14), dpToPx(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpToPx(8)
            }
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
        }
        styleTonightActionBtn(btnShuffle, isFocused = false, isPrimary = true)
        btnShuffle.setOnFocusChangeListener { v, hasFocus -> styleTonightActionBtn(v as TextView, hasFocus, isPrimary = true) }

        val btnClose = TextView(this).apply {
            text = "✖ Kapat"
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dpToPx(14), dpToPx(9), dpToPx(14), dpToPx(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
        }
        styleTonightActionBtn(btnClose, isFocused = false, isPrimary = false)
        btnClose.setOnFocusChangeListener { v, hasFocus -> styleTonightActionBtn(v as TextView, hasFocus, isPrimary = false) }
        btnClose.setOnClickListener { dialog.dismiss() }
        btnClose.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                dialog.dismiss(); true
            } else false
        }

        btnRow.addView(btnShuffle)
        btnRow.addView(btnClose)
        container.addView(btnRow)

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.88).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        var candidatePool: List<Pair<Channel, Long>> = emptyList()

        fun renderFourPicks() {
            cardsRow.removeAllViews()
            if (candidatePool.isEmpty()) {
                txtSub.text = "Panelinizde önerilebilecek film veya dizi bulunamadı."
                return
            }
            val picks = candidatePool.shuffled().take(4)
            txtSub.text = "İzlemek istediğiniz afişe tıklayın veya 'Başka Öner' ile yenileyin."

            picks.forEach { (ch, plId) ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dpToPx(6), dpToPx(6), dpToPx(6), dpToPx(6))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dpToPx(4)
                        marginEnd = dpToPx(4)
                    }
                    isFocusable = true
                    isFocusableInTouchMode = false
                    isClickable = true
                }

                val img = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, posterHeightPx)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                val logo = (ch.logo?.takeIf { it.isNotBlank() } ?: ch.logoUrl)?.trim()?.replace(" ", "%20")
                if (!logo.isNullOrEmpty()) {
                    Glide.with(this).load(logo).override(200, 260).diskCacheStrategy(DiskCacheStrategy.ALL).into(img)
                } else {
                    img.setImageResource(android.R.drawable.ic_menu_gallery)
                }

                val typeTag = if (ch.contentType == ContentType.SERIES) "🍿 Dizi" else "🎬 Film"
                val ratingVal = ch.rating.trim().takeIf { it.isNotEmpty() }?.let { " ⭐$it" } ?: ""
                val tvMeta = TextView(this).apply {
                    text = "$typeTag$ratingVal"
                    setTextColor(Color.parseColor("#FFEB3B"))
                    textSize = 9.5f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(0, dpToPx(3), 0, 0)
                }

                val tvName = TextView(this).apply {
                    text = TitleCleaner.clean(this@DashboardActivity, ch.title)
                    setTextColor(Color.WHITE)
                    textSize = 11f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(0, dpToPx(2), 0, 0)
                }

                card.addView(img)
                card.addView(tvMeta)
                card.addView(tvName)

                applyThemedCardBackground(card, false, 10)
                card.setOnFocusChangeListener { v, hasFocus ->
                    applyThemedCardBackground(v, hasFocus, 10)
                    v.scaleX = if (hasFocus) 1.04f else 1.0f
                    v.scaleY = if (hasFocus) 1.04f else 1.0f
                }
                val openAction = {
                    dialog.dismiss()
                    openChannelFromDashboard(ch, plId)
                }
                card.setOnClickListener { openAction() }
                card.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        openAction(); true
                    } else false
                }
                cardsRow.addView(card)
            }
            cardsRow.getChildAt(0)?.post { cardsRow.getChildAt(0)?.requestFocus() }
        }

        btnShuffle.setOnClickListener { renderFourPicks() }
        btnShuffle.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                renderFourPicks(); true
            } else false
        }

        activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(this@DashboardActivity)
            val playlists = dbHelper.getAllPlaylists().filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }
            val activePlId = if (targetPlaylistId > 0L) targetPlaylistId else playlists.firstOrNull()?.id ?: -1L

            val pool = mutableListOf<Pair<Channel, Long>>()
            if (activePlId > 0L) {
                val movies = dbHelper.getLatestAddedByType(activePlId, ContentType.MOVIE, emptySet(), 400)
                val series = dbHelper.getLatestAddedByType(activePlId, ContentType.SERIES, emptySet(), 300)
                val combined = (movies + series).filter { ch ->
                    !isAdultContent(ch.groupTitle, ch.title) &&
                            (!kidsActive || matchesKidsContent(this@DashboardActivity, ch.groupTitle, ch.title))
                }
                // Öncelik: Yüksek IMDb (>= 6.8) veya Türkçe/Dublaj içerikler
                val highRated = combined.filter { ch ->
                    val r = ch.rating.replace(",", ".").toDoubleOrNull() ?: 0.0
                    r >= 6.8 || isTurkishContent(ch) || isLikelyTurkishByChars(ch)
                }
                val chosenSource = if (highRated.size >= 8) highRated else combined
                chosenSource.forEach { pool.add(it to activePlId) }
            }

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                candidatePool = pool
                renderFourPicks()
            }
        }
    }

    private fun handleExitAction() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val doubleBackEnabled = prefs.getBoolean("double_back_to_exit", true)
        if (!doubleBackEnabled) {
            finishAffinity()
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastBackPressedTime < 2000L) {
            finishAffinity()
        } else {
            lastBackPressedTime = now
            Toast.makeText(this, "Çıkmak için geri tuşuna tekrar basın", Toast.LENGTH_SHORT).show()
        }
    }

    private fun checkStartupAutoLaunch() {
        if (hasAutoLaunchedStartup) return
        hasAutoLaunchedStartup = true
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val startupMode = prefs.getInt("app_startup_screen", 0)
        if (startupMode == 0) return

        val lastPlId = if (targetPlaylistId > 0L) targetPlaylistId else prefs.getLong("last_active_playlist_id", -1L)
        if (startupMode == 1) {
            // Doğrudan Canlı TV ekranını aç
            Handler(Looper.getMainLooper()).postDelayed({
                if (isFinishing || isDestroyed) return@postDelayed
                startActivity(Intent(this, MainActivity::class.java).apply {
                    putExtra("SELECTED_TYPE", "LIVE")
                    if (lastPlId > 0L) putExtra("PLAYLIST_ID", lastPlId)
                })
            }, 300L)
        } else if (startupMode == 2) {
            // Son İzlenen Canlı Kanalı doğrudan oynatıcıda başlat
            val lastUrl = (prefs.getString("recent_live_urls", "") ?: "")
                .split("|||")
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                ?: prefs.getString("last_watched_channel_url", "")?.trim().orEmpty()
            if (lastUrl.isNotEmpty()) {
                activityIoScope.launch {
                    val db = DatabaseHelper.getInstance(this@DashboardActivity)
                    val matched = if (lastPlId > 0L) {
                        db.getChannelsByUrls(lastPlId, listOf(lastUrl)).firstOrNull()
                    } else null
                    withContext(Dispatchers.Main) {
                        if (isFinishing || isDestroyed) return@withContext
                        startActivity(Intent(this@DashboardActivity, PlayerActivity::class.java).apply {
                            putExtra("url", lastUrl)
                            putExtra("VIDEO_ID", matched?.title ?: "Son İzlenen Kanal")
                            putExtra("PLAYLIST_ID", matched?.playlistId ?: lastPlId)
                            putExtra("GROUP_NAME", matched?.groupTitle ?: "Canlı TV")
                            putExtra("CONTENT_TYPE", "LIVE")
                        })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val savedActivePl = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getLong("last_active_playlist_id", -1L)
        if (savedActivePl > 0L && targetPlaylistId == -1L) {
            targetPlaylistId = savedActivePl
        }
        NotificationCenterManager.promoteDueSportReminders(this)
        NotificationCenterManager.runScheduledEpgUpdatesIfDue(this)
        EpgUpdateScheduler.schedule(this)
        PanelUpdateScheduler.schedule(this)
        applyAppTheme()
        updateNotificationBadgeUI()
        clockHandler.removeCallbacks(clockRunnable)
        clockHandler.removeCallbacks(syncStatusRunnable)
        clockHandler.post(clockRunnable)
        clockHandler.post(syncStatusRunnable)
        if (dashboardLoadJob?.isActive != true) {
            loadDashboardSections(forceRefresh = false)
        }
        checkActivePanelConnectionsAsync(force = false)
    }

    override fun onPause() {
        super.onPause()
        hideHeaderTooltip()
        clockHandler.removeCallbacks(clockRunnable)
        clockHandler.removeCallbacks(syncStatusRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        mainUiHandler.removeCallbacksAndMessages(null)
        introHandler.removeCallbacksAndMessages(null)
        releaseIntroPlayer()
        dashboardLoadJob?.cancel()
        liveMatchesLoadJob?.cancel()
        activityIoScope.cancel()
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun applyAppTheme() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        WallpaperThemeManager.applyBackground(this)

        themeFocusColor = WallpaperThemeManager.getEffectiveFocusColor(this)

        val thicknessIndex = prefs.getInt("focus_border_thickness", 1)
        themeStrokeWidth = when (thicknessIndex) {
            0 -> 2
            1 -> 5
            2 -> 8
            else -> 5
        }

        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val showInfoBar = prefs.getBoolean("dashboard_show_info_bar", true)
        layoutTopInfoBar.visibility = if (showInfoBar) View.VISIBLE else View.GONE
        layoutTopInfoBar.setBackgroundColor(if (isLight) Color.parseColor("#66FFFFFF") else Color.TRANSPARENT)
        txtClockDate.setTextColor(if (isLight) Color.parseColor("#0F172A") else Color.parseColor("#E0E0E0"))
        applyPanelStatusStyle(txtPanelStatus.hasFocus())
        updateNotificationBadgeUI()
        updateSyncBadgeUI()

        headerActionButtons.forEach { btn ->
            applyHeaderButtonStyle(btn, btn.hasFocus())
        }
        railStyleRefresher?.invoke()

        mapOf(
            R.id.cardLiveTv to "LIVE",
            R.id.cardMovies to "MOVIE",
            R.id.cardSeries to "SERIES",
            R.id.cardSports to "SPORTS",
            R.id.cardMusic to "MUSIC"
        ).forEach { (cardId, selType) ->
            findViewById<View>(cardId)?.let { cardView ->
                enhanceMainCardVisuals(cardView, selType)
                applyThemedCardBackground(cardView, cardView.hasFocus(), 22)
            }
        }
    }

    private fun applyThemedCardBackground(view: View, isFocused: Boolean, cornerRadiusDp: Int = 14) {
        val isMainCard = view.id == R.id.cardLiveTv || view.id == R.id.cardMovies || view.id == R.id.cardSeries || view.id == R.id.cardSports || view.id == R.id.cardMusic
        val radiusPx = dpToPx(if (isMainCard) 22 else cornerRadiusDp).toFloat()
        val strokePx = if (isMainCard) themeStrokeWidth.coerceAtLeast(3) else themeStrokeWidth
        val isLightCard = WallpaperThemeManager.isLightThemeActive(this)

        if (isFocused) {
            val startColor = Color.argb(if (isLightCard) 210 else 160, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            val endColor = Color.argb(if (isLightCard) 120 else 60, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            view.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(startColor, endColor)).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setStroke(strokePx, if (isLightCard) Color.parseColor("#0F172A") else themeFocusColor)
            }
        } else {
            val normalStrokeWidth = 2
            val normalStrokeColor = if (isLightCard && isMainCard) Color.parseColor("#330F172A") else WallpaperThemeManager.getCardStrokeColor(this)
            val fillCol = if (isLightCard && isMainCard) Color.WHITE else WallpaperThemeManager.getCardFillColor(this@DashboardActivity, isMainCard)
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(fillCol)
                setStroke(normalStrokeWidth, normalStrokeColor)
            }
        }
    }
    private fun enhanceMainCardVisuals(card: View, selectedType: String) {
        val cardHeightPx = dpToPx(88)
        val lp = card.layoutParams
        if (lp is LinearLayout.LayoutParams) {
            lp.weight = 0.85f
            lp.leftMargin = dpToPx(5)
            lp.rightMargin = dpToPx(5)
            lp.topMargin = dpToPx(2)
            lp.bottomMargin = dpToPx(2)
            lp.height = cardHeightPx
            card.layoutParams = lp
        } else if (lp != null) {
            lp.height = cardHeightPx
            card.layoutParams = lp
        }

        card.elevation = dpToPx(24).toFloat()
        card.translationZ = dpToPx(24).toFloat()

        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val primaryTxt = WallpaperThemeManager.getPrimaryTextColor(this)
        val secondaryTxt = WallpaperThemeManager.getSecondaryTextColor(this)
        val badgeFill = if (isLight) Color.parseColor("#180F172A") else Color.parseColor("#26FFFFFF")

        val (visualBadge, mainTitle, subLabel) = when (selectedType) {
            "LIVE" -> Triple("📺", "Canlı TV", "TV Kanalları")
            "MOVIE" -> Triple("🍿🥤", "Filmler", "Sinema & VOD")
            "SPORTS" -> Triple("⚽", "Spor", "Spor Kanalları")
            "MUSIC" -> Triple("🎵", "Müzik", "Müzik & Liste")
            else -> Triple("🎞️🎬", "Diziler", "Sezon & Bölüm")
        }

        if (card is ViewGroup) {
            card.clipChildren = false
            card.clipToPadding = false
            (card.parent as? ViewGroup)?.let { parentGroup ->
                parentGroup.clipChildren = false
                parentGroup.clipToPadding = false
                parentGroup.elevation = dpToPx(24).toFloat()
                parentGroup.translationZ = dpToPx(24).toFloat()
            }

            val innerColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setPadding(dpToPx(6), dpToPx(5), dpToPx(6), dpToPx(6))
            }

            val badgePill = TextView(this).apply {
                text = visualBadge
                textSize = 14f
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dpToPx(8), dpToPx(1), dpToPx(8), dpToPx(1))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(14).toFloat()
                    setColor(badgeFill)
                }
            }

            val mainTitleColor = if (isLight) Color.parseColor("#0F172A") else primaryTxt
            val mainSubColor = if (isLight) Color.parseColor("#334155") else secondaryTxt
            val tvTitle = TextView(this).apply {
                text = mainTitle
                setTextColor(mainTitleColor)
                textSize = 13f
                setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dpToPx(2), 0, 0)
            }

            val tvSub = TextView(this).apply {
                text = subLabel
                setTextColor(mainSubColor)
                textSize = 10.5f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dpToPx(1), 0, 0)
            }

            innerColumn.addView(badgePill)
            innerColumn.addView(tvTitle)
            innerColumn.addView(tvSub)

            card.removeAllViews()
            card.addView(innerColumn)
        }
    }

    private fun setupCard(viewId: Int, selectedType: String) {
        val card = findViewById<View>(viewId) ?: return
        enhanceMainCardVisuals(card, selectedType)
        applyThemedCardBackground(card, card.hasFocus(), 22)

        card.setOnFocusChangeListener { v, hasFocus ->
            applyThemedCardBackground(v, hasFocus, 22)
            if (hasFocus) {
                v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(120).start()
            } else {
                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
            }
        }

        card.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    applyThemedCardBackground(v, true, 22)
                    v.animate().scaleX(1.03f).scaleY(1.03f).setDuration(90).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val keepFocused = v.hasFocus()
                    applyThemedCardBackground(v, keepFocused, 22)
                    v.animate().scaleX(if (keepFocused) 1.04f else 1.0f)
                        .scaleY(if (keepFocused) 1.04f else 1.0f)
                        .setDuration(110).start()
                }
            }
            false
        }

        card.setOnClickListener {
            openTargetScreen(selectedType)
        }

        card.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                if (event.repeatCount == 0) openTargetScreen(selectedType)
                true
            } else {
                false
            }
        }
    }

    private fun openTargetScreen(selectedType: String) {
        if (selectedType == "SPORTS") {
            try {
                startActivity(Intent(this, SportsActivity::class.java))
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, "Spor sayfası açılırken hata oluştu", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (selectedType == "MUSIC") {
            startActivity(Intent(this, YouTubeMusicActivity::class.java))
            return
        }
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                putExtra("SELECTED_TYPE", selectedType)
                putExtra("PLAYLIST_ID", targetPlaylistId)
            }
            startActivity(intent)
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Sayfa açılırken hata oluştu", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showHistoryCleanDialog(channel: Channel, isLiveHistory: Boolean) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 36)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(dialogBgColor())
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }

        container.addView(TextView(this).apply {
            text = if (isLiveHistory) "📺 Son İzlenen Kanal" else "⏯️ İzlemeye Devam Et"
            setTextColor(themeFocusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })

        container.addView(TextView(this).apply {
            text = TitleCleaner.clean(this@DashboardActivity, channel.title)
            setTextColor(dialogSubText())
            textSize = 14f
            setPadding(0, 0, 0, 24)
        })

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        var dialogOpenedAt = 0L
        var hasFreshKeyPress = false
        var defaultFocusBtn: TextView? = null

        fun addDialogBtn(label: String, isDefaultFocus: Boolean = false, action: () -> Unit) {
            val btn = TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(dialogPrimaryText())
                setPadding(24, 22, 24, 22)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 12
                }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
            }
            applyThemedCardBackground(btn, false, 12)
            btn.setOnFocusChangeListener { v, hasFocus -> applyThemedCardBackground(v, hasFocus, 12) }
            btn.setOnClickListener {
                if (SystemClock.uptimeMillis() - dialogOpenedAt < 450L) return@setOnClickListener
                dialog.dismiss()
                action()
            }
            btn.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        // Uzun basmadan gelen tekrar tuşlarını yoksay
                        if (event.repeatCount > 0 || SystemClock.uptimeMillis() - dialogOpenedAt < 450L) {
                            return@setOnKeyListener true
                        }
                        hasFreshKeyPress = true
                        dialog.dismiss()
                        action()
                        return@setOnKeyListener true
                    } else if (event.action == KeyEvent.ACTION_UP) {
                        // Uzun basmayı bırakınca gelen ACTION_UP'ın onClick tetiklemesini engelle
                        if (!hasFreshKeyPress) {
                            return@setOnKeyListener true
                        }
                        hasFreshKeyPress = false
                        return@setOnKeyListener true
                    }
                }
                false
            }
            if (isDefaultFocus) defaultFocusBtn = btn
            container.addView(btn)
        }

        addDialogBtn("❌ Bu İçeriği Listeden Kaldır") {
            if (isLiveHistory) {
                val updated = (prefs.getString("recent_live_urls", "") ?: "")
                    .split("|||")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it != channel.streamUrl }
                prefs.edit().putString("recent_live_urls", updated.joinToString("|||")).apply()
                Toast.makeText(this, "Kanal geçmişten kaldırıldı", Toast.LENGTH_SHORT).show()
            } else {
                prefs.edit()
                    .remove("resume_pos_${channel.title}")
                    .remove("resume_pos_${channel.streamUrl}")
                    .apply()
                Toast.makeText(this, "İçerik listeden kaldırıldı", Toast.LENGTH_SHORT).show()
            }
            clearDashboardCache()
            loadDashboardSections(forceRefresh = true)
        }

        addDialogBtn("🗑️ Tüm Listeyi Temizle") {
            if (isLiveHistory) {
                prefs.edit().remove("recent_live_urls").remove("last_watched_channel_url").apply()
                Toast.makeText(this, "✅ Son izlenen kanallar temizlendi", Toast.LENGTH_SHORT).show()
            } else {
                val editor = prefs.edit()
                prefs.all.keys.filter { it.startsWith("resume_pos_") }.forEach { editor.remove(it) }
                editor.apply()
                Toast.makeText(this, "✅ İzlemeye devam et listesi temizlendi", Toast.LENGTH_SHORT).show()
            }
            clearDashboardCache()
            loadDashboardSections(forceRefresh = true)
        }

        addDialogBtn("Kapat", isDefaultFocus = true) { }

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialogOpenedAt = SystemClock.uptimeMillis()
        defaultFocusBtn?.post { defaultFocusBtn?.requestFocus() }
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.55).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun showMediaOptionsDialog(channel: Channel, playlistId: Long) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val pinKey = "channel_pinned_${playlistId}_${channel.title}"
        val isPinned = prefs.getBoolean(pinKey, false)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 36)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(dialogBgColor())
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }

        container.addView(TextView(this).apply {
            text = "⚙️ Afiş Seçenekleri"
            setTextColor(themeFocusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })

        container.addView(TextView(this).apply {
            text = TitleCleaner.clean(this@DashboardActivity, channel.title)
            setTextColor(dialogSubText())
            textSize = 14f
            setPadding(0, 0, 0, 24)
        })

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        var dialogOpenedAt = 0L
        var hasFreshKeyPress = false
        var defaultFocusBtn: TextView? = null

        fun addDialogBtn(label: String, isDefaultFocus: Boolean = false, action: () -> Unit) {
            val btn = TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(dialogPrimaryText())
                setPadding(24, 22, 24, 22)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
            }
            applyThemedCardBackground(btn, false, 12)
            btn.setOnFocusChangeListener { v, hasFocus -> applyThemedCardBackground(v, hasFocus, 12) }
            btn.setOnClickListener {
                if (SystemClock.uptimeMillis() - dialogOpenedAt < 450L) return@setOnClickListener
                dialog.dismiss()
                action()
            }
            btn.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        // Uzun basmadan gelen tekrar tuşlarını yoksay
                        if (event.repeatCount > 0 || SystemClock.uptimeMillis() - dialogOpenedAt < 450L) {
                            return@setOnKeyListener true
                        }
                        hasFreshKeyPress = true
                        dialog.dismiss()
                        action()
                        return@setOnKeyListener true
                    } else if (event.action == KeyEvent.ACTION_UP) {
                        // Uzun basmayı bırakınca gelen ACTION_UP'ın onClick tetiklemesini engelle
                        if (!hasFreshKeyPress) {
                            return@setOnKeyListener true
                        }
                        hasFreshKeyPress = false
                        return@setOnKeyListener true
                    }
                }
                false
            }
            if (isDefaultFocus) defaultFocusBtn = btn
            container.addView(btn)
        }

        if (channel.contentType == ContentType.SERIES) {
            addDialogBtn("📋 Tüm Sezon ve Bölümleri Aç (Detay)") {
                openSeriesDetailScreen(channel, playlistId)
            }
        }

        addDialogBtn(if (isPinned) "☆ Favorilerden Çıkar" else "⭐ Favorilere Ekle") {
            prefs.edit().putBoolean(pinKey, !isPinned).apply()
            Toast.makeText(
                this,
                if (!isPinned) "⭐ Favorilere eklendi" else "☆ Favorilerden çıkarıldı",
                Toast.LENGTH_SHORT
            ).show()
            clearDashboardCache()
            loadDashboardSections(forceRefresh = true)
        }

        addDialogBtn("🧹 Önbelleği Temizle (Afişleri Yenile)", isDefaultFocus = true) {
            Glide.get(this).clearMemory()
            cachedApps = null
            clearDashboardCache()
            activityIoScope.launch {
                try {
                    Glide.get(this@DashboardActivity).clearDiskCache()
                } catch (_: Exception) {}
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this@DashboardActivity, "✅ Önbellek temizlendi", Toast.LENGTH_SHORT).show()
                        loadDashboardSections(forceRefresh = true)
                    }
                }
            }
        }

        addDialogBtn("🔄 Listeyi Yenile") {
            clearDashboardCache()
            loadDashboardSections(forceRefresh = true)
        }

        addDialogBtn("Kapat") { }

        dialog.show(); LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialogOpenedAt = SystemClock.uptimeMillis()
        defaultFocusBtn?.post { defaultFocusBtn?.requestFocus() }
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.55).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    /**
     * Aynı dizi/film farklı yazımlarla (TR| önekleri, kalite etiketleri, yıl, sezon/bölüm bilgisi) birden fazla
     * kez geldiğinde tek afiş gösterebilmek için başlığın "sade anahtarını" üretir.
     */
    private fun dashboardTitleKey(rawTitle: String): String {
        var t = try { TitleCleaner.clean(this, rawTitle) } catch (_: Exception) { rawTitle }
        t = t.lowercase(Locale("tr", "TR"))
        val sb = StringBuilder(t.length)
        for (ch in t) {
            when (ch) {
                'ı', 'İ' -> sb.append('i')
                'ş' -> sb.append('s')
                'ğ' -> sb.append('g')
                'ç' -> sb.append('c')
                'ö' -> sb.append('o')
                'ü' -> sb.append('u')
                else -> sb.append(ch)
            }
        }
        t = sb.toString()
        // Parantez / köşeli parantez içindeki etiketler (yıl, dil, kalite)
        t = rxBrackets.replace(t, " ")
        // Baştaki dil/ülke/platform öneklerini (birden fazla olsa bile) temizle: "tr:", "tr | netflix |", "en -", "tur|" ...
        repeat(3) {
            val cleaned = rxLangPrefix.replace(t, "")
            if (cleaned == t) return@repeat
            t = cleaned
        }
        // Sezon / bölüm bilgisi
        t = rxSeasonEp1.replace(t, " ")
        t = rxSeasonEp2.replace(t, " ")
        t = rxSeasonEp3.replace(t, " ")
        // Kalite / dil etiketleri ve yıl
        t = rxQualityTags.replace(t, " ")
        t = rxYear.replace(t, " ")
        return rxNonAlnum.replace(t, "")
    }

    /**
     * Yeni Eklenen Diziler sıralama önceliği:
     * 0 = Güncel Yerli TV Dizileri (Kanal D, ATV, Now TV, Star, Show TV, TRT 1, TV8, Kanal 7, Günlük Diziler)
     * 1 = Dijital Platform Dizileri (Netflix, Amazon/Prime, Disney+, HBO, Apple TV, BluTV, Exxen, Tabii, Gain, MUBI vb.)
     * 2 = Diğer Türkçe / Yabancı Diziler
     */
    private fun getSeriesHomePriorityTier(ch: Channel): Int {
        val trLocale = Locale("tr", "TR")
        val grp = (ch.groupTitle ?: "").lowercase(trLocale)
        val ttl = ch.title.lowercase(trLocale)
        val combined = "$grp $ttl"

        val platformKeywords = listOf(
            "netflix", "amazon", "prime", "disney", "apple tv", "appletv",
            "hbo", "max ", " mubi", "mubi", "hulu", "paramount", "peacock",
            "blutv", "blu tv", "exxen", "gain", "tabii", "tod", "puhutv",
            "yabancı", "yabanci", "dublaj", "altyazı", "altyazi", "kore", "anime", "hint"
        )
        val isPlatformOrForeignTag = platformKeywords.any { combined.contains(it) }

        val domesticTvKeywords = listOf(
            "kanal d", "kanald", "atv", "now tv", "nowtv", "fox tv", "foxtv",
            "star tv", "startv", "show tv", "showtv", "trt 1", "trt1", "trt ",
            "tv8", "tv 8", "kanal 7", "kanal7",
            "yerli dizi", "güncel dizi", "guncel dizi", "günlük dizi", "gunluk dizi",
            "türk dizileri", "turk dizileri", "ulusal",
            "pazartesi", "salı", "sali", "çarşamba", "carsamba",
            "perşembe", "persembe", "cuma", "cumartesi", "pazar"
        )
        val isDomesticTv = domesticTvKeywords.any { combined.contains(it) }

        return when {
            isDomesticTv && !isPlatformOrForeignTag -> 0
            (isTurkishContent(ch) || isLikelyTurkishByChars(ch)) && !isPlatformOrForeignTag -> 0
            isPlatformOrForeignTag -> 1
            else -> 2
        }
    }

    private fun isTurkishContent(ch: Channel): Boolean {
        val trLocale = Locale("tr", "TR")
        val grp = (ch.groupTitle ?: "").lowercase(trLocale)
        val ttl = ch.title.lowercase(trLocale)
        val combined = "$grp $ttl"
        if (rxTrCode.containsMatchIn(combined)) return true
        val keywords = listOf(
            "türk", "turk", "türkiye", "turkiye", "yerli", "türkçe", "turkce", "dublaj",
            "blutv", "blu tv", "exxen", "gain", "tabii", "puhutv",
            "kanal d", "show tv", "star tv", "atv", "trt 1", "trt1", "now tv", "tv8"
        )
        return keywords.any { combined.contains(it) }
    }

    private fun isLikelyTurkishByChars(ch: Channel): Boolean {
        val grpUpper = (ch.groupTitle ?: "").uppercase(Locale.US)
        val foreignPrefixes = listOf("DE", "FR", "ES", "IT", "RU", "AR", "PL", "NL", "PT", "GR", "RO", "AL", "BG", "UK", "US", "EN", "IN")
        if (foreignPrefixes.any { p -> grpUpper.startsWith("$p ") || grpUpper.startsWith("$p:") || grpUpper.startsWith("$p|") || grpUpper.contains("|$p|") }) {
            return false
        }
        val title = ch.title
        return title.any { it == 'ğ' || it == 'Ğ' || it == 'ş' || it == 'Ş' || it == 'ı' || it == 'İ' }
    }

    private fun isEnglishContent(ch: Channel): Boolean {
        val enLocale = Locale.US
        val grp = (ch.groupTitle ?: "").lowercase(enLocale)
        val ttl = ch.title.lowercase(enLocale)
        val combined = "$grp $ttl"
        if (rxEnCode.containsMatchIn(combined)) return true
        val keywords = listOf("english", "ingilizce", "united states", "united kingdom")
        return keywords.any { combined.contains(it) }
    }

    private fun getInstalledApps(forceReload: Boolean = false): List<InstalledAppItem> = synchronized(appsLoadLock) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val isFilterEnabled = prefs.getBoolean("dashboard_apps_filter_enabled", false)
        val selectedPkgs = if (isFilterEnabled) {
            prefs.getStringSet("dashboard_selected_apps", emptySet()) ?: emptySet()
        } else {
            emptySet()
        }
        val signature = "${isFilterEnabled}_${selectedPkgs.sorted().joinToString(",")}"
        val existing = cachedApps
        if (!forceReload && existing != null && cachedAppsFilterSignature == signature) {
            return@synchronized existing
        }

        val pm = packageManager
        val appMap = LinkedHashMap<String, InstalledAppItem>()

        fun collectByCategory(category: String) {
            val intent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(category) }
            val resolveInfos = try {
                pm.queryIntentActivities(intent, 0)
            } catch (e: Exception) {
                emptyList()
            }
            for (info in resolveInfos) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == packageName || appMap.containsKey(pkg)) continue
                if (isFilterEnabled && !selectedPkgs.contains(pkg)) continue
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) continue
                val icon = try {
                    info.loadIcon(pm)
                } catch (e: Exception) {
                    continue
                }
                appMap[pkg] = InstalledAppItem(label, pkg, icon)
            }
        }

        collectByCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        collectByCategory(Intent.CATEGORY_LAUNCHER)

        val sorted = appMap.values.sortedBy { it.label.lowercase(Locale("tr", "TR")) }
        cachedApps = sorted
        cachedAppsFilterSignature = signature
        return@synchronized sorted
    }

    private fun launchInstalledApp(pkgName: String) {
        try {
            val intent = packageManager.getLeanbackLaunchIntentForPackage(pkgName)
                ?: packageManager.getLaunchIntentForPackage(pkgName)
            if (intent != null) {
                intent.flags = intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
                startActivity(intent)
            } else {
                Toast.makeText(this, "Uygulama başlatılamadı", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Uygulama açılamadı", Toast.LENGTH_SHORT).show()
        }
    }


    private fun channelToCacheJson(ch: Channel): JSONObject = JSONObject().apply {
        put("id", ch.id)
        put("pl", ch.playlistId)
        put("t", ch.title)
        put("u", ch.streamUrl)
        put("g", ch.groupTitle ?: "")
        put("l", ch.logoUrl ?: "")
        put("c", ch.contentType.name)
        put("f", ch.isFavorite)
        put("r", ch.rating)
        put("m", ch.lastModified)
    }

    private fun cacheJsonToChannel(obj: JSONObject): Channel? {
        return try {
            val ct = try { ContentType.valueOf(obj.optString("c", "LIVE")) } catch (_: Exception) { ContentType.LIVE }
            val logo = obj.optString("l", "")
            Channel(
                id = obj.optLong("id", 0L),
                playlistId = obj.optLong("pl", -1L),
                title = obj.optString("t", ""),
                streamUrl = obj.optString("u", ""),
                groupTitle = obj.optString("g", ""),
                logoUrl = logo.ifBlank { null },
                contentType = ct,
                isFavorite = obj.optBoolean("f", false),
                logo = logo,
                rating = obj.optString("r", ""),
                lastModified = obj.optLong("m", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun saveSnapshotToDiskCache(snap: DashboardSnapshot) {
        try {
            val root = JSONObject().apply {
                put("playlistId", snap.playlistId)
                put("kidsActive", snap.kidsActive)
                put("panelStatusText", snap.panelStatusText)
                put("orderList", snap.orderList.joinToString(","))

                fun putChList(key: String, list: List<Channel>) {
                    val arr = JSONArray()
                    list.forEach { arr.put(channelToCacheJson(it)) }
                    put(key, arr)
                }

                val fArr = JSONArray()
                snap.followedSeries.forEach { (ch, hasNew) ->
                    fArr.put(channelToCacheJson(ch).apply { put("hasNew", hasNew) })
                }
                put("followedSeries", fArr)
                putChList("continueWatching", snap.continueWatching)
                putChList("recentLive", snap.recentLive)
                putChList("newSeries", snap.newSeries)
                putChList("newMovies", snap.newMovies)
                putChList("favorites", snap.favorites)
            }
            File(filesDir, "dashboard_instant_cache.json").writeText(root.toString())
        } catch (_: Exception) {}
    }

    private fun loadSnapshotFromDiskCache(): DashboardSnapshot? {
        return try {
            val file = File(filesDir, "dashboard_instant_cache.json")
            if (!file.exists() || file.length() <= 0L) return null
            val root = JSONObject(file.readText())
            fun readChList(key: String): List<Channel> {
                val arr = root.optJSONArray(key) ?: return emptyList()
                val out = ArrayList<Channel>(arr.length())
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { cacheJsonToChannel(it) }?.let { out.add(it) }
                }
                return out
            }
            val fArr = root.optJSONArray("followedSeries")
            val followed = ArrayList<Pair<Channel, Boolean>>()
            if (fArr != null) {
                for (i in 0 until fArr.length()) {
                    val obj = fArr.optJSONObject(i) ?: continue
                    val ch = cacheJsonToChannel(obj) ?: continue
                    followed.add(ch to obj.optBoolean("hasNew", false))
                }
            }
            val orderStr = root.optString("orderList", "apps,continue_watching,recent_live,new_series,new_movies,favorites")
            DashboardSnapshot(
                playlistId = root.optLong("playlistId", -1L),
                kidsActive = root.optBoolean("kidsActive", false),
                panelStatusText = root.optString("panelStatusText", "📡 Aktif"),
                orderList = orderStr.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                appsList = cachedApps ?: emptyList(),
                followedSeries = followed,
                continueWatching = readChList("continueWatching"),
                recentLive = readChList("recentLive"),
                newSeries = readChList("newSeries"),
                newMovies = readChList("newMovies"),
                favorites = readChList("favorites")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun buildSnapshotSignature(snap: DashboardSnapshot): String {
        val sigPrefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val framesOn = sigPrefs.getBoolean("dashboard_section_frames_enabled", true)
        val frameColorIdx = sigPrefs.getInt("dashboard_section_frame_color", 0)
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        return listOf(
            isLight,
            framesOn,
            frameColorIdx,
            sigPrefs.getBoolean("dashboard_section_visible_live_matches", true),
            sigPrefs.getBoolean("dashboard_section_visible_followed_series", true),
            snap.playlistId,
            snap.kidsActive,
            snap.panelStatusText,
            snap.orderList.joinToString(","),
            snap.appsList.size,
            snap.followedSeries.joinToString(",") { "${it.first.id}:${it.second}" },
            snap.continueWatching.joinToString(",") { "${it.id}:${it.title}" },
            snap.recentLive.joinToString(",") { "${it.id}:${it.streamUrl}" },
            snap.newSeries.joinToString(",") { "${it.id}:${it.lastModified}" },
            snap.newMovies.joinToString(",") { "${it.id}" },
            snap.favorites.joinToString(",") { "${it.id}" },
            snap.liveMatches.joinToString(",") { "${it.homeTeam}-${it.awayTeam}:${it.state}:${it.homeScore}-${it.awayScore}" }
        ).joinToString("|")
    }

    private fun renderDashboardSnapshot(snap: DashboardSnapshot, forceRender: Boolean = false) {
        val signature = buildSnapshotSignature(snap)
        txtPanelStatus.text = snap.panelStatusText
        if (!forceRender && signature == lastRenderedSignature && layoutDashboardSections.childCount > 0) {
            return
        }
        lastRenderedSignature = signature

        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val useSectionFrames = prefs.getBoolean("dashboard_section_frames_enabled", true)
        layoutDashboardSections.removeAllViews()

        // Eski kayıtlı sıralamada "followed_series" veya "live_matches" yoksa en üste ekle
        val effectiveOrder = snap.orderList.toMutableList()
        if (!effectiveOrder.contains("followed_series")) effectiveOrder.add(0, "followed_series")
        if (!effectiveOrder.contains("live_matches")) effectiveOrder.add(0, "live_matches")

        for (sectionKey in effectiveOrder) {
            if (!prefs.getBoolean("dashboard_section_visible_$sectionKey", true)) continue

            when (sectionKey) {
                "live_matches" -> {
                    if (!snap.kidsActive && snap.liveMatches.isNotEmpty()) {
                        val liveCount = snap.liveMatches.count { it.state == "in" }
                        val matchHeader = if (liveCount > 0) {
                            "⚽ Günün Maçları  •  🔴 $liveCount CANLI"
                        } else {
                            "⚽ Günün Maçları (Canlı & Yaklaşan)"
                        }
                        addDashboardSection(
                            title = matchHeader,
                            adapter = DashboardLiveMatchAdapter(snap.liveMatches) { fixture ->
                                openLiveMatchFromDashboard(fixture)
                            },
                            framed = useSectionFrames
                        )
                    }
                }
                "followed_series" -> {
                    if (snap.followedSeries.isNotEmpty()) {
                        val newEpCount = snap.followedSeries.count { it.second }
                        val headerTxt = if (newEpCount > 0) {
                            "🔔 Takip Ettiğim Diziler  •  $newEpCount Yeni Bölüm!"
                        } else {
                            "🔔 Takip Ettiğim Diziler"
                        }
                        val newBadgeSet = snap.followedSeries.filter { it.second }.map { it.first.id }.toSet()
                        addDashboardSection(
                            title = headerTxt,
                            adapter = DashboardMediaAdapter(
                                items = snap.followedSeries.map { it.first },
                                isLiveCompact = false,
                                showDateNote = true,
                                newEpisodeIds = newBadgeSet,
                                onClick = { ch -> openChannelFromDashboard(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) },
                                onLongClick = { ch -> showMediaOptionsDialog(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) }
                            ),
                            framed = useSectionFrames
                        )
                    }
                }
                "apps" -> {
                    if (snap.appsList.isNotEmpty()) {
                        addDashboardSection(
                            title = "📱 Yüklü Uygulamalar (APK)",
                            adapter = AppShortcutAdapter(snap.appsList) { app ->
                                launchInstalledApp(app.packageName)
                            },
                            framed = useSectionFrames
                        )
                    }
                }
                "continue_watching" -> {
                    if (snap.continueWatching.isNotEmpty()) {
                        addDashboardSection(
                            title = "⏯️ İzlemeye Devam Et  (Temizlemek için uzun bas)",
                            adapter = DashboardMediaAdapter(
                                items = snap.continueWatching,
                                isLiveCompact = false,
                                onClick = { ch -> openChannelFromDashboard(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) },
                                onLongClick = { ch -> showHistoryCleanDialog(ch, isLiveHistory = false) }
                            ),
                            framed = useSectionFrames
                        )
                    }
                }
                "recent_live" -> {
                    if (snap.recentLive.isNotEmpty()) {
                        addDashboardSection(
                            title = "📺 Son İzlenen Canlı Kanallar  (Temizlemek için uzun bas)",
                            adapter = DashboardMediaAdapter(
                                items = snap.recentLive,
                                isLiveCompact = true,
                                onClick = { ch -> openChannelFromDashboard(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) },
                                onLongClick = { ch -> showHistoryCleanDialog(ch, isLiveHistory = true) }
                            ),
                            framed = useSectionFrames
                        )
                    }
                }
                "new_series" -> {
                    if (snap.newSeries.isNotEmpty()) {
                        addDashboardSection(
                            title = "🆕 Yeni Bölümü Eklenen Diziler (Türkiye Öncelikli)",
                            adapter = DashboardMediaAdapter(
                                items = snap.newSeries,
                                isLiveCompact = false,
                                showDateNote = true,
                                onClick = { ch -> openChannelFromDashboard(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) },
                                onLongClick = { ch -> showMediaOptionsDialog(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) }
                            ),
                            framed = useSectionFrames
                        )
                    }
                }
                "new_movies" -> {
                    if (snap.newMovies.isNotEmpty()) {
                        addDashboardSection(
                            title = "🎬 Son Eklenen Filmler",
                            adapter = DashboardMediaAdapter(
                                items = snap.newMovies,
                                isLiveCompact = false,
                                showDateNote = true,
                                onClick = { ch -> openChannelFromDashboard(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) },
                                onLongClick = { ch -> showMediaOptionsDialog(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) }
                            ),
                            framed = useSectionFrames
                        )
                    }
                }
                "favorites" -> {
                    if (snap.favorites.isNotEmpty()) {
                        addDashboardSection(
                            title = "⭐ Favorilerim",
                            adapter = DashboardMediaAdapter(
                                items = snap.favorites,
                                isLiveCompact = false,
                                isFavoritesCompact = true,
                                onClick = { ch -> openChannelFromDashboard(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) },
                                onLongClick = { ch -> showMediaOptionsDialog(ch, if (ch.playlistId > 0L) ch.playlistId else snap.playlistId) }
                            ),
                            framed = useSectionFrames
                        )
                    }
                }
            }
        }
    }

    private fun loadDashboardSections(forceRefresh: Boolean = false) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val kidsActive = isKidsModeEnabled(this)

        // Önbellekte veri varsa beklemeden anında ekrana bas
        if (!forceRefresh) {
            cachedSnapshot?.let { snap ->
                if (snap.kidsActive == kidsActive && (targetPlaylistId == -1L || snap.playlistId == targetPlaylistId)) {
                    renderDashboardSnapshot(snap)
                    if (System.currentTimeMillis() - lastDashboardLoadMs < 45_000L && layoutDashboardSections.childCount > 0) {
                        return
                    }
                }
            }
        }

        val defaultOrder = "live_matches,followed_series,apps,continue_watching,recent_live,new_series,new_movies,favorites"
        val orderList = (prefs.getString("dashboard_sections_order", defaultOrder) ?: defaultOrder)
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        dashboardLoadJob?.cancel()
        dashboardLoadJob = activityIoScope.launch {
            try {
                val dbHelper = DatabaseHelper.getInstance(applicationContext)
                val allPrefs = prefs.all
                val allDbPlaylists = dbHelper.getAllPlaylists()
                if (allDbPlaylists.isEmpty() && !hasPromptedFirstRunPlaylist) {
                    pendingFirstRunPlaylistPrompt = true
                }
                val playlists = allDbPlaylists.filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }
                val activePlaylist = if (targetPlaylistId != -1L) {
                    playlists.firstOrNull { it.id == targetPlaylistId } ?: playlists.firstOrNull()
                } else {
                    playlists.firstOrNull { it.isActive == 1 } ?: playlists.firstOrNull()
                }

                val resolvedPlaylistId = activePlaylist?.id ?: -1L
                if (targetPlaylistId == -1L && resolvedPlaylistId != -1L) {
                    targetPlaylistId = resolvedPlaylistId
                }

                val cachedStalkerExp = if (activePlaylist != null) {
                    prefs.getString("stalker_exp_${activePlaylist.id}", "")?.trim().orEmpty()
                } else ""
                val resolvedExp = activePlaylist?.expDate?.trim().orEmpty().ifEmpty { cachedStalkerExp }

                val panelStatusText = if (activePlaylist != null) {
                    val alias = prefs.getString("panel_alias_${activePlaylist.id}", activePlaylist.name) ?: activePlaylist.name
                    val baseStr = if (resolvedExp.isNotEmpty()) "📡 $alias  •  Bitiş: $resolvedExp" else "📡 $alias  •  Aktif"
                    if (kidsActive) "🧸 Çocuk Modu Aktif  •  $baseStr" else baseStr
                } else {
                    if (kidsActive) "🧸 Çocuk Modu Aktif" else "📡 Panel Eklenmedi"
                }

                if (activePlaylist != null && resolvedExp.isEmpty() && activePlaylist.urlOrPath.startsWith("stalker://", ignoreCase = true)) {
                    val alias = prefs.getString("panel_alias_${activePlaylist.id}", activePlaylist.name) ?: activePlaylist.name
                    val plId = activePlaylist.id
                    val plUrl = activePlaylist.urlOrPath
                    activityIoScope.launch {
                        val fetchedExp = try {
                            StalkerApiClient().fetchAccountExpiryDate(plUrl)?.trim().orEmpty()
                        } catch (_: Exception) {
                            ""
                        }
                        if (fetchedExp.isNotEmpty()) {
                            prefs.edit().putString("stalker_exp_$plId", fetchedExp).apply()
                            withContext(Dispatchers.Main) {
                                if (!isFinishing && !isDestroyed && targetPlaylistId == plId) {
                                    val baseStr = "📡 $alias  •  Bitiş: $fetchedExp"
                                    txtPanelStatus.text = if (isKidsModeEnabled(this@DashboardActivity)) "🧸 Çocuk Modu Aktif  •  $baseStr" else baseStr
                                }
                            }
                        }
                    }
                }

                val hiddenGroups = if (resolvedPlaylistId != -1L) {
                    allPrefs.keys
                        .filter { it.startsWith("group_visible_${resolvedPlaylistId}_") && allPrefs[it] == false }
                        .map { it.removePrefix("group_visible_${resolvedPlaylistId}_") }
                        .toSet()
                } else emptySet()

                fun passesFilter(ch: Channel): Boolean {
                    val grp = ch.groupTitle ?: "Genel"
                    if (isAdultContent(grp, ch.title)) return false
                    return !hiddenGroups.contains(grp) && (!kidsActive || matchesKidsContent(this@DashboardActivity, grp, ch.title))
                }

                // Tüm sütun sorgularını paralel (eşzamanlı) çalıştırarak süreyi milisaniyelere indir
                val snapshot = coroutineScope {
                    val appsDeferred = async(Dispatchers.IO) {
                        if (!kidsActive && prefs.getBoolean("dashboard_section_visible_apps", true)) {
                            getInstalledApps(forceReload = false)
                        } else emptyList()
                    }

                    val orderedPlaylistsForGlobal = buildList {
                        activePlaylist?.let { add(it) }
                        playlists.forEach { if (it.id != activePlaylist?.id) add(it) }
                    }

                    fun passesFilterForPanel(plId: Long, ch: Channel): Boolean {
                        val grp = ch.groupTitle ?: "Genel"
                        if (isAdultContent(grp, ch.title)) return false
                        val isGrpHidden = allPrefs["group_visible_${plId}_$grp"] == false
                        return !isGrpHidden && (!kidsActive || matchesKidsContent(this@DashboardActivity, grp, ch.title))
                    }

                    val followedSeriesDeferred = async(Dispatchers.IO) {
                        val trLoc = Locale("tr", "TR")
                        // Hangi panelde takip edilmiş olursa olsun, takip edilen tüm dizi adlarını topla
                        val followedNames = LinkedHashMap<String, String>()   // küçük harfli ad -> orijinal ad
                        val followedSeenTs = HashMap<String, Long>()          // küçük harfli ad -> en son görülme zamanı
                        for (pl in orderedPlaylistsForGlobal) {
                            val prefix = "series_follow_${pl.id}_"
                            allPrefs.entries
                                .filter { it.key.startsWith(prefix) && it.value == true }
                                .forEach { e ->
                                    val name = e.key.removePrefix(prefix)
                                    val low = name.lowercase(trLoc).trim()
                                    followedNames.putIfAbsent(low, name)
                                    val seen = prefs.getLong("series_follow_seen_ts_${pl.id}_$name", 0L)
                                    if (seen > (followedSeenTs[low] ?: 0L)) followedSeenTs[low] = seen
                                }
                        }
                        if (followedNames.isEmpty()) return@async emptyList<Pair<Channel, Boolean>>()

                        // Her panelde bu dizileri ara (sadece takip edilen panelde değil)
                        val nameSet = followedNames.values.toSet()
                        val plById = orderedPlaylistsForGlobal.associateBy { it.id }
                        val seriesByPanel = HashMap<Long, List<Channel>>()
                        for (pl in orderedPlaylistsForGlobal) {
                            seriesByPanel[pl.id] = dbHelper.getFollowedSeriesByNames(pl.id, nameSet)
                                .filter { passesFilterForPanel(pl.id, it) }
                                .map { it.copy(playlistId = pl.id) }
                        }

                        val matched = mutableListOf<Pair<Channel, Boolean>>()
                        for ((lowName, _) in followedNames) {
                            // Aynı dizi birden fazla panelde varsa en güncel olanı seç
                            var best: Channel? = null
                            var bestPlId = -1L
                            for (pl in orderedPlaylistsForGlobal) {
                                val found = seriesByPanel[pl.id].orEmpty().firstOrNull { ch ->
                                    val cLow = ch.title.lowercase(trLoc).trim()
                                    cLow == lowName || cLow.startsWith(lowName) || lowName.startsWith(cLow)
                                } ?: continue
                                if (best == null || found.lastModified > best.lastModified) {
                                    best = found
                                    bestPlId = pl.id
                                }
                            }
                            val bestChannel = best ?: continue
                            val seenTs = followedSeenTs[lowName] ?: 0L
                            val hasNew = bestChannel.lastModified > 0L && seenTs > 0L && bestChannel.lastModified > seenTs
                            if (hasNew) {
                                val panelObj = plById[bestPlId]
                                val panelAlias = prefs.getString("panel_alias_$bestPlId", panelObj?.name ?: "") ?: (panelObj?.name ?: "")
                                // Panel güncellenince veritabanı satır numarası (bestChannel.id) değişiyordu; bu yüzden her güncellemede
                                // aynı bölüm "yeni" sanılıp tekrar bildirim geliyordu. Kimlik artık sadece dizi adı + bölüm tarihinden oluşur.
                                val stableSeriesKey = lowName.replace(Regex("\\s+"), "_")
                                val alreadyListed = NotificationCenterManager.getNotifications(this@DashboardActivity).any {
                                    it.type == "SERIES_NEW" &&
                                            it.channelTitle.lowercase(trLoc).trim() == bestChannel.title.lowercase(trLoc).trim() &&
                                            it.timestampMs == bestChannel.lastModified * 1000L
                                }
                                if (!alreadyListed) NotificationCenterManager.addNotification(
                                    this@DashboardActivity,
                                    AppNotificationItem(
                                        id = "series_${stableSeriesKey}_${bestChannel.lastModified}",
                                        type = "SERIES_NEW",
                                        title = "🍿 Yeni Bölüm Eklendi: ${bestChannel.title}",
                                        subtitle = "📡 $panelAlias  •  Takip ettiğiniz dizinin yeni bölümü sunucuya yüklendi",
                                        timestampMs = bestChannel.lastModified * 1000L,
                                        isRead = false,
                                        playlistId = bestPlId,
                                        streamUrl = bestChannel.streamUrl,
                                        channelTitle = bestChannel.title,
                                        groupName = bestChannel.groupTitle ?: "Diziler",
                                        contentType = "SERIES"
                                    )
                                )
                            }
                            matched.add(bestChannel to hasNew)
                        }
                        matched.sortedWith(
                            compareByDescending<Pair<Channel, Boolean>> { it.second }
                                .thenByDescending { it.first.lastModified }
                        )
                    }

                    val continueDeferred = async(Dispatchers.IO) {
                        if (orderedPlaylistsForGlobal.isNotEmpty() && prefs.getBoolean("dashboard_section_visible_continue_watching", true)) {
                            val resumeKeys = allPrefs.entries
                                .filter { it.key.startsWith("resume_pos_") && (it.value as? Long ?: 0L) > 5000L }
                                .map { it.key.removePrefix("resume_pos_") }
                                .toSet()
                            if (resumeKeys.isEmpty()) emptyList()
                            else {
                                val collected = mutableListOf<Channel>()
                                val seenTitles = HashSet<String>()
                                for (pl in orderedPlaylistsForGlobal) {
                                    val rows = dbHelper.getContinueWatchingChannels(pl.id, resumeKeys, MAX_DASHBOARD_ROW_ITEMS)
                                        .filter { passesFilterForPanel(pl.id, it) }
                                    for (ch in rows) {
                                        val dedupKey = "${ch.contentType.name}|${dashboardTitleKey(ch.title).ifEmpty { ch.title.lowercase(Locale("tr", "TR")).trim() }}"
                                        if (seenTitles.add(dedupKey) && collected.size < MAX_DASHBOARD_ROW_ITEMS) collected.add(ch)
                                    }
                                    if (collected.size >= MAX_DASHBOARD_ROW_ITEMS) break
                                }
                                collected
                            }
                        } else emptyList()
                    }

                    val recentLiveDeferred = async(Dispatchers.IO) {
                        if (orderedPlaylistsForGlobal.isNotEmpty() && prefs.getBoolean("dashboard_section_visible_recent_live", true)) {
                            val recentLiveUrls = (prefs.getString("recent_live_urls", "") ?: "")
                                .split("|||")
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                            if (recentLiveUrls.isEmpty()) emptyList()
                            else {
                                val byUrl = LinkedHashMap<String, Channel>()
                                for (pl in orderedPlaylistsForGlobal) {
                                    val rows = dbHelper.getChannelsByUrls(pl.id, recentLiveUrls)
                                        .filter { passesFilterForPanel(pl.id, it) }
                                    for (ch in rows) {
                                        if (!byUrl.containsKey(ch.streamUrl)) byUrl[ch.streamUrl] = ch
                                    }
                                }
                                recentLiveUrls.mapNotNull { byUrl[it] }.take(MAX_DASHBOARD_ROW_ITEMS)
                            }
                        } else emptyList()
                    }

                    val newSeriesDeferred = async(Dispatchers.IO) {
                        if (orderedPlaylistsForGlobal.isNotEmpty() && prefs.getBoolean("dashboard_section_visible_new_series", true)) {
                            // Tüm (gizlenmemiş) panellerden son eklenen diziler toplanır
                            // 1. sıra: Güncel Yerli TV Dizileri, 2. sıra: Platform Dizileri; her grup en yeni tarihe göre
                            val collected = mutableListOf<Channel>()
                            for (pl in orderedPlaylistsForGlobal) {
                                val plHiddenGroups = allPrefs.keys
                                    .filter { it.startsWith("group_visible_${pl.id}_") && allPrefs[it] == false }
                                    .map { it.removePrefix("group_visible_${pl.id}_") }
                                    .toSet()
                                dbHelper.getLatestAddedByType(pl.id, ContentType.SERIES, plHiddenGroups, 220)
                                    .filter { passesFilterForPanel(pl.id, it) }
                                    .forEach { collected.add(it.copy(playlistId = pl.id)) }
                            }
                            val seenTitles = HashSet<String>()
                            collected
                                .sortedWith(
                                    compareBy<Channel> { getSeriesHomePriorityTier(it) }
                                        .thenByDescending { it.lastModified }
                                        .thenByDescending { it.id }
                                )
                                .filter {
                                    val key = dashboardTitleKey(it.title).ifEmpty { it.title.lowercase(Locale("tr", "TR")).trim() }
                                    seenTitles.add(key)
                                }
                                .take(MAX_DASHBOARD_ROW_ITEMS)
                        } else emptyList()
                    }

                    val newMoviesDeferred = async(Dispatchers.IO) {
                        if (orderedPlaylistsForGlobal.isNotEmpty() && prefs.getBoolean("dashboard_section_visible_new_movies", true)) {
                            // Tüm (gizlenmemiş) panellerden son eklenen filmler toplanır
                            val collected = mutableListOf<Channel>()
                            for (pl in orderedPlaylistsForGlobal) {
                                val plHiddenGroups = allPrefs.keys
                                    .filter { it.startsWith("group_visible_${pl.id}_") && allPrefs[it] == false }
                                    .map { it.removePrefix("group_visible_${pl.id}_") }
                                    .toSet()
                                dbHelper.getLatestAddedByType(pl.id, ContentType.MOVIE, plHiddenGroups, 160)
                                    .filter { passesFilterForPanel(pl.id, it) }
                                    .forEach { collected.add(it.copy(playlistId = pl.id)) }
                            }
                            val seenTitles = HashSet<String>()
                            val rawMovies = collected
                                .sortedWith(compareByDescending<Channel> { it.lastModified }.thenByDescending { it.id })
                                .filter {
                                    val key = dashboardTitleKey(it.title).ifEmpty { it.title.lowercase(Locale("tr", "TR")).trim() }
                                    seenTitles.add(key)
                                }
                            val turkishMovies = rawMovies.filter { isTurkishContent(it) || isLikelyTurkishByChars(it) }
                            val englishMovies = rawMovies.filter { !(isTurkishContent(it) || isLikelyTurkishByChars(it)) && isEnglishContent(it) }
                            val otherMovies = rawMovies.filter { !(isTurkishContent(it) || isLikelyTurkishByChars(it)) && !isEnglishContent(it) }
                            (turkishMovies + englishMovies + otherMovies).take(MAX_DASHBOARD_ROW_ITEMS)
                        } else emptyList()
                    }

                    val favoritesDeferred = async(Dispatchers.IO) {
                        if (orderedPlaylistsForGlobal.isNotEmpty() && prefs.getBoolean("dashboard_section_visible_favorites", true)) {
                            val collected = mutableListOf<Channel>()
                            val seenKeys = HashSet<String>()
                            for (pl in orderedPlaylistsForGlobal) {
                                val plId = pl.id
                                val pinnedTitles = allPrefs.keys
                                    .filter { it.startsWith("channel_pinned_${plId}_") && allPrefs[it] == true }
                                    .map { it.removePrefix("channel_pinned_${plId}_") }
                                    .toSet()
                                val rows = dbHelper.getFavoriteChannels(plId, pinnedTitles, MAX_DASHBOARD_ROW_ITEMS)
                                    .filter { passesFilterForPanel(plId, it) }
                                for (ch in rows) {
                                    val cleanKey = dashboardTitleKey(ch.title).ifEmpty { ch.title.lowercase(Locale("tr", "TR")).trim() }
                                    val k = "${ch.contentType.name}|$cleanKey"
                                    if (seenKeys.add(k) && collected.size < MAX_DASHBOARD_ROW_ITEMS) collected.add(ch)
                                }
                                if (collected.size >= MAX_DASHBOARD_ROW_ITEMS) break
                            }
                            collected
                        } else emptyList()
                    }

                    val existingLiveMatches = if (!kidsActive && prefs.getBoolean("dashboard_section_visible_live_matches", true)) {
                        val nowSec = System.currentTimeMillis() / 1000L
                        val cachedRaw = cachedSnapshot?.liveMatches?.takeIf { it.isNotEmpty() }
                            ?: LiveFootballFixtureProvider.getCachedFixturesNow()
                        cachedRaw
                            .filter { it.state == "in" || (it.state != "post" && it.startSec >= nowSec - 7200L && it.startSec <= nowSec + 48L * 3600L) }
                            .sortedWith(
                                compareBy<LiveFootballFixture> { LiveFootballFixtureProvider.leaguePriorityRank(it.leagueCode, it.leagueName) }
                                    .thenByDescending { it.state == "in" }
                                    .thenBy { it.startSec }
                            )
                            .take(MAX_DASHBOARD_ROW_ITEMS)
                    } else emptyList()

                    DashboardSnapshot(
                        playlistId = resolvedPlaylistId,
                        kidsActive = kidsActive,
                        panelStatusText = panelStatusText,
                        orderList = orderList,
                        appsList = appsDeferred.await(),
                        followedSeries = followedSeriesDeferred.await(),
                        continueWatching = continueDeferred.await(),
                        recentLive = recentLiveDeferred.await(),
                        newSeries = newSeriesDeferred.await(),
                        newMovies = newMoviesDeferred.await(),
                        favorites = favoritesDeferred.await(),
                        liveMatches = existingLiveMatches
                    )
                }

                cachedSnapshot = snapshot
                lastDashboardLoadMs = System.currentTimeMillis()
                saveSnapshotToDiskCache(snapshot)

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    renderDashboardSnapshot(snapshot, forceRender = forceRefresh)
                    updateNotificationBadgeUI()
                    isDashboardInitialDataReady = true
                    finishIntroOverlayIfReady(force = false)
                    maybeShowFirstRunPlaylistDialog()
                }

                // Canlı maçları yerel veritabanını bekletmeden ayrı arka plan görevinde çek
                if (!kidsActive && prefs.getBoolean("dashboard_section_visible_live_matches", true)) {
                    liveMatchesLoadJob?.cancel()
                    liveMatchesLoadJob = activityIoScope.launch {
                        try {
                            val nowSec = System.currentTimeMillis() / 1000L
                            val freshMatches = LiveFootballFixtureProvider.fetchLiveAndUpcoming2Days(forceRefresh = false)
                                .filter { it.state == "in" || (it.state != "post" && it.startSec >= nowSec - 7200L && it.startSec <= nowSec + 48L * 3600L) }
                                .sortedWith(
                                    compareBy<LiveFootballFixture> { LiveFootballFixtureProvider.leaguePriorityRank(it.leagueCode, it.leagueName) }
                                        .thenByDescending { it.state == "in" }
                                        .thenBy { it.startSec }
                                )
                                .take(MAX_DASHBOARD_ROW_ITEMS)
                            if (freshMatches.isNotEmpty()) {
                                val updatedSnap = (cachedSnapshot ?: snapshot).copy(liveMatches = freshMatches)
                                cachedSnapshot = updatedSnap
                                withContext(Dispatchers.Main) {
                                    if (!isFinishing && !isDestroyed) {
                                        renderDashboardSnapshot(updatedSnap, forceRender = false)
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        isDashboardInitialDataReady = true
                        finishIntroOverlayIfReady(force = false)
                    }
                }
            }
        }
    }

    // Takip edilen dizi açıldığında, hangi panelde takip edilmiş olursa olsun "görüldü" say
    private fun markFollowedSeriesSeen(seriesTitle: String, lastModified: Long) {
        if (lastModified <= 0L) return
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val trLoc = Locale("tr", "TR")
        val tLow = seriesTitle.lowercase(trLoc).trim()
        if (tLow.isEmpty()) return
        val editor = prefs.edit()
        var changed = false
        prefs.all.entries
            .filter { it.key.startsWith("series_follow_") && !it.key.startsWith("series_follow_seen_ts_") && it.value == true }
            .forEach { e ->
                val rest = e.key.removePrefix("series_follow_")
                val plIdStr = rest.substringBefore('_')
                val name = rest.substringAfter('_', "")
                if (plIdStr.isEmpty() || name.isEmpty()) return@forEach
                val nLow = name.lowercase(trLoc).trim()
                if (tLow == nLow || tLow.startsWith(nLow) || nLow.startsWith(tLow)) {
                    val seenKey = "series_follow_seen_ts_${plIdStr}_$name"
                    val old = try { prefs.getLong(seenKey, 0L) } catch (_: Exception) { 0L }
                    if (lastModified > old) { editor.putLong(seenKey, lastModified); changed = true }
                }
            }
        if (changed) editor.apply()
    }

    private fun openLiveMatchFromDashboard(fixture: LiveFootballFixture) {
        activityIoScope.launch {
            val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val dbHelper = DatabaseHelper.getInstance(this@DashboardActivity)
            val visibleIds = dbHelper.getAllPlaylists()
                .filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }
                .map { it.id }
            val sportChannels = if (visibleIds.isNotEmpty()) dbHelper.getSportLiveChannels(visibleIds) else emptyList()

            var matched: Channel? = null
            if (sportChannels.isNotEmpty() && fixture.preferredChannelKeywords.isNotEmpty()) {
                for (kw in fixture.preferredChannelKeywords) {
                    val lowKw = kw.lowercase(Locale("tr", "TR"))
                    matched = sportChannels.firstOrNull { ch ->
                        ch.title.lowercase(Locale("tr", "TR")).contains(lowKw)
                    }
                    if (matched != null) break
                }
            }

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                val target = matched
                if (target != null && fixture.state == "in") {
                    openChannelFromDashboard(target, if (target.playlistId > 0L) target.playlistId else targetPlaylistId)
                } else {
                    startActivity(Intent(this@DashboardActivity, SportsActivity::class.java))
                }
            }
        }
    }

    inner class DashboardLiveMatchAdapter(
        private val items: List<LiveFootballFixture>,
        private val onClick: (LiveFootballFixture) -> Unit
    ) : RecyclerView.Adapter<DashboardLiveMatchAdapter.MatchVH>() {

        inner class MatchVH(
            val card: LinearLayout,
            val txtTop: TextView,
            val txtTeams: TextView,
            val txtLeague: TextView
        ) : RecyclerView.ViewHolder(card)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MatchVH {
            val card = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = RecyclerView.LayoutParams(dpToPx(195), dpToPx(74)).apply {
                    marginEnd = dpToPx(8)
                }
                setPadding(dpToPx(10), dpToPx(6), dpToPx(10), dpToPx(6))
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
            }
            val txtTop = TextView(parent.context).apply {
                textSize = 10f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val txtTeams = TextView(parent.context).apply {
                setTextColor(Color.WHITE)
                textSize = 11.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dpToPx(2), 0, dpToPx(2))
            }
            val txtLeague = TextView(parent.context).apply {
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 9.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            card.addView(txtTop)
            card.addView(txtTeams)
            card.addView(txtLeague)
            return MatchVH(card, txtTop, txtTeams, txtLeague)
        }

        override fun onBindViewHolder(holder: MatchVH, position: Int) {
            val fx = items[position]
            val isLive = fx.state == "in"
            val fmtHm = SimpleDateFormat("HH:mm", Locale.getDefault())
            val timeStr = fmtHm.format(Date(fx.startSec * 1000L))

            val isLight = WallpaperThemeManager.isLightThemeActive(this@DashboardActivity)
            holder.txtTeams.setTextColor(WallpaperThemeManager.getPrimaryTextColor(this@DashboardActivity))
            holder.txtLeague.setTextColor(WallpaperThemeManager.getMutedTextColor(this@DashboardActivity))
            if (isLive) {
                val clk = if (fx.displayClock.isNotBlank()) " • ${fx.displayClock}" else ""
                holder.txtTop.text = "🔴 CANLI$clk"
                holder.txtTop.setTextColor(if (isLight) Color.parseColor("#C62828") else Color.parseColor("#FF6E6E"))
                holder.txtTeams.text = "${fx.homeTeam} ${fx.homeScore} - ${fx.awayScore} ${fx.awayTeam}"
            } else {
                holder.txtTop.text = "⏰ $timeStr"
                holder.txtTop.setTextColor(if (isLight) Color.parseColor("#B45309") else Color.parseColor("#FFB74D"))
                holder.txtTeams.text = "${fx.homeTeam} - ${fx.awayTeam}"
            }
            holder.txtLeague.text = "🏆 ${fx.leagueName}"

            applyThemedCardBackground(holder.card, holder.card.hasFocus(), 12)
            holder.card.setOnFocusChangeListener { v, hasFocus ->
                applyThemedCardBackground(v, hasFocus, 12)
                v.animate().scaleX(if (hasFocus) 1.04f else 1.0f).scaleY(if (hasFocus) 1.04f else 1.0f).setDuration(110).start()
            }
            holder.card.setOnClickListener { onClick(fx) }
            holder.card.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick(fx)
                    true
                } else false
            }
        }

        override fun getItemCount(): Int = items.size
    }

    private fun openSeriesDetailScreen(channel: Channel, playlistId: Long) {
        markFollowedSeriesSeen(channel.title, channel.lastModified)
        startActivity(Intent(this, SeriesDetailActivity::class.java).apply {
            putExtra("SERIES_NAME", channel.title)
            putExtra("SERIES_ID", channel.streamUrl.substringAfterLast("/"))
            putExtra("PLAYLIST_ID", playlistId)
        })
    }

    private fun openChannelFromDashboard(channel: Channel, playlistId: Long) {
        if (channel.contentType == ContentType.SERIES) {
            markFollowedSeriesSeen(channel.title, channel.lastModified)
            val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val sKey = dashboardTitleKey(channel.title).ifEmpty { channel.title.lowercase(Locale("tr", "TR")).trim() }
            val savedEpUrl = prefs.getString("series_last_ep_url_$sKey", "")?.trim().orEmpty()
            val savedEpTitle = prefs.getString("series_last_ep_title_$sKey", "")?.trim().orEmpty()
            val savedEpPlId = prefs.getLong("series_last_ep_pl_$sKey", playlistId)

            if (savedEpUrl.isNotEmpty()) {
                Toast.makeText(
                    this,
                    "▶ Kaldığınız bölümden başlatılıyor: ${savedEpTitle.ifBlank { channel.title }}",
                    Toast.LENGTH_SHORT
                ).show()
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("url", savedEpUrl)
                    putExtra("VIDEO_ID", savedEpTitle.ifBlank { channel.title })
                    putExtra("PLAYLIST_ID", if (savedEpPlId > 0L) savedEpPlId else playlistId)
                    putExtra("GROUP_NAME", channel.title)
                    putExtra("CONTENT_TYPE", "SERIES")
                    putExtra("SERIES_NAME", channel.title)
                })
            } else {
                openSeriesDetailScreen(channel, playlistId)
            }
        } else {
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("url", channel.streamUrl)
                putExtra("VIDEO_ID", channel.title)
                putExtra("PLAYLIST_ID", playlistId)
                putExtra("GROUP_NAME", channel.groupTitle ?: "Genel")
                putExtra("CONTENT_TYPE", channel.contentType.name)
            })
        }
    }

    private fun addDashboardSection(title: String, adapter: RecyclerView.Adapter<*>, framed: Boolean) {
        if (!framed) {
            addSectionHeader(title)
            addHorizontalRecycler(adapter)
            return
        }

        val frameBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(3)
                bottomMargin = dpToPx(4)
            }
            val frameColorIdx = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                .getInt("dashboard_section_frame_color", 0)
            val (fillColor, borderColor) = WallpaperThemeManager.getSectionFrameColors(this@DashboardActivity, frameColorIdx, themeFocusColor)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(fillColor)
                setStroke(dpToPx(1).coerceAtLeast(1), borderColor)
            }
        }

        val tv = TextView(this).apply {
            text = title
            setTextColor(themeFocusColor)
            textSize = 12.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dpToPx(4), dpToPx(1), 0, dpToPx(2))
        }

        val rv = RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            layoutManager = LinearLayoutManager(this@DashboardActivity, LinearLayoutManager.HORIZONTAL, false).apply {
                initialPrefetchItemCount = 8
            }
            setHasFixedSize(true)
            setItemViewCacheSize(20)
            itemAnimator = null
            // Üst/alt 14dp boşluk büyüyen oval çerçeveyi korur, clipChildren=true yatay taşmayı engeller
            clipToPadding = false
            clipChildren = true
            setPadding(dpToPx(8), dpToPx(14), dpToPx(8), dpToPx(14))
            this.adapter = adapter
        }

        frameBox.addView(tv)
        frameBox.addView(rv)
        layoutDashboardSections.addView(frameBox)
    }

    private fun addSectionHeader(title: String) {
        val tv = TextView(this).apply {
            text = title
            setTextColor(themeFocusColor)
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dpToPx(4), dpToPx(6), 0, dpToPx(2))
        }
        layoutDashboardSections.addView(tv)
    }

    private fun addHorizontalRecycler(adapter: RecyclerView.Adapter<*>) {
        val rv = RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(1)
            }
            layoutManager = LinearLayoutManager(this@DashboardActivity, LinearLayoutManager.HORIZONTAL, false).apply {
                initialPrefetchItemCount = 8
            }
            setHasFixedSize(true)
            setItemViewCacheSize(20)
            itemAnimator = null
            // Üst/alt 14dp boşluk büyüyen oval çerçeveyi korur, clipChildren=true yatay taşmayı engeller
            clipToPadding = false
            clipChildren = true
            setPadding(dpToPx(8), dpToPx(14), dpToPx(8), dpToPx(14))
            this.adapter = adapter
        }
        layoutDashboardSections.addView(rv)
    }

    inner class GlobalSearchAdapter(
        private val items: List<GlobalSearchItem>,
        private val onClick: (GlobalSearchItem) -> Unit
    ) : RecyclerView.Adapter<GlobalSearchAdapter.SearchVH>() {

        inner class SearchVH(val row: LinearLayout, val txtTitle: TextView, val txtMeta: TextView) :
            RecyclerView.ViewHolder(row)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SearchVH {
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpToPx(8) }
                setPadding(dpToPx(14), dpToPx(10), dpToPx(14), dpToPx(10))
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    defaultFocusHighlightEnabled = false
                }
            }

            val isLightItem = WallpaperThemeManager.isLightThemeActive(parent.context)
            val txtTitle = TextView(parent.context).apply {
                setTextColor(if (isLightItem) Color.parseColor("#0F172A") else Color.WHITE)
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val txtMeta = TextView(parent.context).apply {
                setTextColor(if (isLightItem) Color.parseColor("#475569") else Color.parseColor("#B0BAC9"))
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dpToPx(3), 0, 0)
            }

            row.addView(txtTitle)
            row.addView(txtMeta)
            return SearchVH(row, txtTitle, txtMeta)
        }

        override fun onBindViewHolder(holder: SearchVH, position: Int) {
            val item = items[position]
            val typeBadge = when (item.channel.contentType) {
                ContentType.LIVE -> "📺 Canlı TV"
                ContentType.MOVIE -> "🎬 Film"
                ContentType.SERIES -> "🍿 Dizi"
            }
            val cleanTitle = TitleCleaner.clean(this@DashboardActivity, item.channel.title)
            val groupName = item.channel.groupTitle?.takeIf { it.isNotBlank() } ?: "Genel"

            holder.txtTitle.text = "$typeBadge  •  $cleanTitle"
            holder.txtMeta.text = "📡 ${item.panelName}  •  📁 $groupName"

            val isLightRow = WallpaperThemeManager.isLightThemeActive(this@DashboardActivity)
            val normalMetaColor = if (isLightRow) Color.parseColor("#475569") else Color.parseColor("#B0BAC9")
            val focusedMetaColor = if (isLightRow) Color.parseColor("#0F172A") else Color.WHITE
            holder.txtTitle.setTextColor(if (isLightRow) Color.parseColor("#0F172A") else Color.WHITE)
            holder.txtMeta.setTextColor(normalMetaColor)

            applyThemedCardBackground(holder.row, holder.row.hasFocus(), 10)
            holder.row.setOnFocusChangeListener { v, hasFocus ->
                applyThemedCardBackground(v, hasFocus, 10)
                holder.txtMeta.setTextColor(if (hasFocus) focusedMetaColor else normalMetaColor)
            }
            holder.row.setOnClickListener { onClick(item) }
            holder.row.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick(item)
                    true
                } else false
            }
        }

        override fun getItemCount(): Int = items.size
    }

    inner class AppShortcutAdapter(
        private val apps: List<InstalledAppItem>,
        private val onClick: (InstalledAppItem) -> Unit
    ) : RecyclerView.Adapter<AppShortcutAdapter.AppViewHolder>() {

        inner class AppViewHolder(val container: LinearLayout, val imgIcon: ImageView, val txtName: TextView) :
            RecyclerView.ViewHolder(container)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
            val container = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = RecyclerView.LayoutParams(dpToPx(74), dpToPx(74)).apply {
                    marginEnd = dpToPx(8)
                }
                setPadding(dpToPx(6), dpToPx(6), dpToPx(6), dpToPx(5))
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
            }

            val imgIcon = ImageView(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(dpToPx(34), dpToPx(34))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }

            val txtName = TextView(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpToPx(4) }
                gravity = Gravity.CENTER
                setTextColor(WallpaperThemeManager.getPrimaryTextColor(parent.context))
                textSize = 10f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            container.addView(imgIcon)
            container.addView(txtName)
            return AppViewHolder(container, imgIcon, txtName)
        }

        override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
            val app = apps[position]
            holder.imgIcon.setImageDrawable(app.icon)
            holder.txtName.text = app.label

            applyThemedCardBackground(holder.container, holder.container.hasFocus(), 14)
            holder.container.setOnFocusChangeListener { v, hasFocus ->
                applyThemedCardBackground(v, hasFocus, 14)
                if (hasFocus) {
                    v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120).start()
                    holder.txtName.setTextColor(themeFocusColor)
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                    holder.txtName.setTextColor(WallpaperThemeManager.getPrimaryTextColor(this@DashboardActivity))
                }
            }
            holder.container.setOnClickListener { onClick(app) }
            holder.container.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick(app)
                    true
                } else false
            }
        }

        override fun getItemCount(): Int = apps.size
    }

    private val addedDateFmt = SimpleDateFormat("dd.MM.yyyy", Locale("tr", "TR"))

    private fun formatAddedDateNote(timestampSec: Long): String {
        if (timestampSec <= 0L) return ""
        val tsMs = if (timestampSec > 10_000_000_000L) timestampSec else timestampSec * 1000L
        return synchronized(addedDateFmt) { "📅 ${addedDateFmt.format(Date(tsMs))}" }
    }

    inner class DashboardMediaAdapter(
        private val items: List<Channel>,
        private val isLiveCompact: Boolean,
        private val showDateNote: Boolean = false,
        private val isFavoritesCompact: Boolean = false,
        private val newEpisodeIds: Set<Long> = emptySet(),
        private val onClick: (Channel) -> Unit,
        private val onLongClick: ((Channel) -> Unit)? = null
    ) : RecyclerView.Adapter<DashboardMediaAdapter.MediaViewHolder>() {

        inner class MediaViewHolder(
            val container: LinearLayout,
            val imgPoster: ImageView,
            val txtTitle: TextView,
            val txtDateNote: TextView
        ) : RecyclerView.ViewHolder(container)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MediaViewHolder {
            val cardW = when {
                isFavoritesCompact -> dpToPx(82)
                isLiveCompact -> dpToPx(104)
                else -> dpToPx(84)
            }
            val imgH = when {
                isFavoritesCompact -> dpToPx(36)
                isLiveCompact -> dpToPx(46)
                else -> dpToPx(100)
            }

            val container = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = RecyclerView.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dpToPx(8)
                }
                val pad = if (isFavoritesCompact) dpToPx(4) else dpToPx(5)
                setPadding(pad, pad, pad, pad)
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                isLongClickable = true
            }

            val imgPoster = ImageView(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, imgH)
                scaleType = if (isLiveCompact || isFavoritesCompact) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            }

            val txtTitle = TextView(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpToPx(4) }
                gravity = Gravity.CENTER
                setTextColor(WallpaperThemeManager.getPrimaryTextColor(parent.context))
                textSize = if (isFavoritesCompact) 9.5f else 10f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val txtDateNote = TextView(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpToPx(1) }
                gravity = Gravity.CENTER
                setTextColor(themeFocusColor)
                textSize = 8.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                visibility = View.GONE
            }

            container.addView(imgPoster)
            container.addView(txtTitle)
            container.addView(txtDateNote)
            return MediaViewHolder(container, imgPoster, txtTitle, txtDateNote)
        }

        override fun onBindViewHolder(holder: MediaViewHolder, position: Int) {
            val item = items[position]
            holder.txtTitle.text = TitleCleaner.clean(this@DashboardActivity, item.title)

            if (newEpisodeIds.contains(item.id)) {
                holder.txtDateNote.text = "🔔 YENİ BÖLÜM"
                holder.txtDateNote.setTextColor(if (WallpaperThemeManager.isLightThemeActive(this@DashboardActivity)) Color.parseColor("#B45309") else Color.parseColor("#FFEB3B"))
                holder.txtDateNote.setTypeface(null, android.graphics.Typeface.BOLD)
                holder.txtDateNote.visibility = View.VISIBLE
            } else if (showDateNote && item.lastModified > 0L) {
                holder.txtDateNote.text = formatAddedDateNote(item.lastModified)
                holder.txtDateNote.setTextColor(themeFocusColor)
                holder.txtDateNote.setTypeface(null, android.graphics.Typeface.NORMAL)
                holder.txtDateNote.visibility = View.VISIBLE
            } else {
                holder.txtDateNote.visibility = View.GONE
            }

            val cardW = when {
                isFavoritesCompact -> dpToPx(82)
                isLiveCompact -> dpToPx(104)
                else -> dpToPx(84)
            }
            val imgH = when {
                isFavoritesCompact -> dpToPx(36)
                isLiveCompact -> dpToPx(46)
                else -> dpToPx(100)
            }
            val logo = item.logoUrl?.trim()?.replace(" ", "%20")
            if (!logo.isNullOrEmpty()) {
                Glide.with(holder.itemView.context)
                    .load(logo)
                    .override(cardW, imgH)
                    .thumbnail(0.25f)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(holder.imgPoster)
            } else {
                holder.imgPoster.setImageResource(android.R.drawable.ic_menu_gallery)
            }

            applyThemedCardBackground(holder.container, holder.container.hasFocus(), 12)
            holder.container.setOnFocusChangeListener { v, hasFocus ->
                applyThemedCardBackground(v, hasFocus, 12)
                if (hasFocus) {
                    v.animate().scaleX(1.05f).scaleY(1.05f).setDuration(120).start()
                    holder.txtTitle.setTextColor(themeFocusColor)
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                    holder.txtTitle.setTextColor(WallpaperThemeManager.getPrimaryTextColor(this@DashboardActivity))
                }
            }

            holder.container.setOnClickListener { onClick(item) }
            holder.container.setOnLongClickListener {
                if (onLongClick != null) {
                    onLongClick.invoke(item)
                    true
                } else false
            }

            var longPressTriggered = false
            val longPressTask = Runnable {
                longPressTriggered = true
                onLongClick?.invoke(item)
            }

            holder.container.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (event.repeatCount == 0) {
                            longPressTriggered = false
                            if (onLongClick != null) {
                                mainUiHandler.postDelayed(longPressTask, 700)
                            }
                        }
                        return@setOnKeyListener true
                    } else if (event.action == KeyEvent.ACTION_UP) {
                        mainUiHandler.removeCallbacks(longPressTask)
                        if (!longPressTriggered) {
                            onClick(item)
                        }
                        return@setOnKeyListener true
                    }
                }
                false
            }
        }

        override fun getItemCount(): Int = items.size
    }
}