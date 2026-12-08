package com.example.proje2

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.util.Xml
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import kotlin.random.Random

data class YoutubePlaylistItem(
    val id: String,
    val name: String,
    val rawUrl: String,
    val playlistId: String,
    val videoId: String
)

data class YoutubeTrackItem(
    val videoId: String,
    val title: String,
    val author: String = "",
    val duration: String = ""
)

class YouTubeMusicActivity : BaseActivity() {

    private data class PanelMusicItem(
        val channel: Channel,
        val playlistId: Long,
        val panelName: String,
        val isTurkish: Boolean,
        val isRadio: Boolean
    )

    companion object {
        private const val PREFS_KEY = "youtube_music_playlists_json"
        private const val PREFS_WEB_MODE = "youtube_music_prefer_web_mode"
        private const val PREFS_LAST_MAIN_TAB = "music_hub_last_tab"
        private const val TRACK_CACHE_TTL_MS = 20 * 60 * 1000L
        private const val PANEL_MUSIC_CACHE_TTL_MS = 5 * 60 * 1000L

        private val trackListCache = ConcurrentHashMap<String, Pair<Long, List<YoutubeTrackItem>>>()

        @Volatile private var cachedMusicAtMs: Long = 0L
        @Volatile private var cachedMusicItems: List<PanelMusicItem> = emptyList()
        @Volatile private var cachedMusicPanelCount: Int = 0

        fun clearMusicCache() {
            cachedMusicAtMs = 0L
            cachedMusicItems = emptyList()
        }
    }

    private var themeFocusColor: Int = Color.parseColor("#00E5FF")
    private var themeStrokeWidth: Int = 4

    private var activeMainTab: Int = 0
    private var onlyTurkishPanelMusic: Boolean = true

    private var allPanelMusicItems: List<PanelMusicItem> = emptyList()
    private var panelCount: Int = 0

    private val userPlaylists = mutableListOf<YoutubePlaylistItem>()
    private var activeItem: YoutubePlaylistItem? = null
    private val currentTracks = mutableListOf<YoutubeTrackItem>()
    private var currentTrackIndex: Int = -1
    private var isTracksLoading: Boolean = false
    private var showTracksTab: Boolean = false

    private var isPlayerReady: Boolean = false
    private var isPlayingState: Boolean = false
    private var isShuffleOn: Boolean = false
    private var isDirectWebMode: Boolean = true
    private var hasAutoFallbackedForCurrentLoad: Boolean = false

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var panelMusicJob: Job? = null
    private var trackFetchJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var embedHealthCheckRunnable: Runnable? = null

    private lateinit var btnMainPanelMusic: TextView
    private lateinit var btnMainYoutube: TextView
    private lateinit var btnRefreshPanelMusic: TextView
    private lateinit var btnQrAdd: TextView
    private lateinit var btnAddManual: TextView

    private lateinit var layoutPanelMusicView: LinearLayout
    private lateinit var txtPanelMusicStatus: TextView
    private lateinit var btnFilterTrMusic: TextView
    private lateinit var btnFilterAllMusic: TextView
    private lateinit var layoutMusicRows: LinearLayout

    private lateinit var layoutYoutubeView: LinearLayout
    private lateinit var btnTabLists: TextView
    private lateinit var btnTabTracks: TextView
    private lateinit var scrollLeft: ScrollView
    private lateinit var listContainer: LinearLayout
    private lateinit var txtLeftHint: TextView
    private lateinit var txtNowPlaying: TextView
    private lateinit var txtPlayerHint: TextView
    private lateinit var webView: WebView
    private lateinit var btnPlayPause: TextView
    private lateinit var btnShuffle: TextView
    private lateinit var btnPlayerMode: TextView

    private val foreignRegex = Regex(
        "(^|[\\s|\\[(\\-_/])(ar|fr|uk|gb|de|es|it|pt|us|usa|ca|nl|pl|ru|gr|ro|bg|rs|al|az|ir|ex|br|latino|arab|arabic|france|germany|italy|spain|portugal|english)([\\s|:\\])\\-_/]|$)"
    )
    private val trPrefixRegex = Regex(
        "(^|[\\s|\\[(\\-_/])(tr|tur)([\\s|:\\])\\-_/]|$)"
    )
    private val fmWordRegex = Regex("(?<![a-z0-9])fm(?![a-z0-9])")
    private val trMusicBrandTokens = listOf(
        "turk", "turkiye", "turkey", "trt muzik", "trt nagme", "trt turku",
        "kral", "powerturk", "power turk", "dream turk", "tatlises",
        "arabesk", "turku", "damar", "radyo", "alaturka", "seymer", "tmb",
        "karadeniz", "nostalji", "slow turk", "show radyo", "super fm", "metro fm", "joyturk", "fenomen"
    )
    private val musicMatchTokens = listOf(
        "muzik", "music", "radyo", "radio", "kral", "powerturk", "power turk",
        "power tv", "power pop", "power love", "power dance", "dream turk",
        "number1", "number 1", "nr1", "mtv", "vh1", "mezzo", "mcm", "tmb",
        "arabesk", "turku", "damar", "pop tv", "rock", "nostalji", "slow",
        "trt nagme", "tatlises", "akustik", "klip", "hit tv", "joyturk", "fenomen", "concert", "konser"
    )
    private val musicExcludeTokens = listOf(
        "haber", "news", "spor", "sport", "bein", "sinema", "film", "cinema", "movie", "dizi", "series", "belgesel", "cocuk", "adult", "xxx", "+18"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        themeFocusColor = try { Color.parseColor(focusColorStr) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        themeStrokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        isDirectWebMode = prefs.getBoolean(PREFS_WEB_MODE, true)
        activeMainTab = prefs.getInt(PREFS_LAST_MAIN_TAB, 0).coerceIn(0, 1)

        loadSavedPlaylists()
        setContentView(buildRootView())
        WallpaperThemeManager.applyBackground(this)

        updateMainTabUI()
        updateLeftTabStyles()
        renderLeftPanel()

        loadPanelMusicChannels(forceReload = false)
        if (activeMainTab == 1 && userPlaylists.isNotEmpty()) {
            selectAndPlayItem(userPlaylists.first(), switchToTracks = true)
        }
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun norm(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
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

    private fun readableOn(color: Int): Int =
        if (ColorUtils.calculateLuminance(color) > 0.5) Color.BLACK else Color.WHITE

    private fun buildCleanChromeUserAgent(rawUa: String): String {
        var cleaned = rawUa
            .replace("; wv)", ")")
            .replace("; wv;", ";")
            .replace(Regex("Version/\\d+\\.\\d+\\s*"), "")
            .trim()
        if (!cleaned.contains("Chrome/", ignoreCase = true)) {
            cleaned = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        }
        return cleaned
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildRootView(): View {
        val isLightYm = WallpaperThemeManager.isLightThemeActive(this)
        val ymPrimary = WallpaperThemeManager.getPrimaryTextColor(this)
        val ymSecondary = WallpaperThemeManager.getSecondaryTextColor(this)
        val ymSurface = if (isLightYm) Color.parseColor("#E6FFFFFF") else Color.parseColor("#CC141724")
        val ymBorder = if (isLightYm) Color.parseColor("#330F172A") else Color.parseColor("#388090A8")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            clipChildren = true
            clipToPadding = true
        }

        val headerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
            setBackgroundColor(if (isLightYm) Color.parseColor("#EBF8FAFC") else Color.parseColor("#EB0D111C"))
            elevation = dp(16).toFloat()
            translationZ = dp(16).toFloat()
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val btnBack = createActionButton("⬅ Geri") { finish() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
        }

        val tvHeader = TextView(this).apply {
            text = "🎵 MÜZİK"
            setTextColor(if (isLightYm) Color.parseColor("#0F172A") else themeFocusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(14) }
        }

        btnMainPanelMusic = createMainChip("📻 Panel Müzik Kanalları") {
            switchMainTab(0)
        }
        btnMainYoutube = createMainChip("▶ Benim YouTube Listelerim") {
            switchMainTab(1)
        }

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        btnRefreshPanelMusic = createActionButton("🔄 Yenile") {
            clearMusicCache()
            Toast.makeText(this, "🔄 Panel müzik kanalları yenileniyor...", Toast.LENGTH_SHORT).show()
            loadPanelMusicChannels(forceReload = true)
        }

        btnQrAdd = createActionButton("📱 QR ile Ekle") {
            QrRemoteHelper.showQrYoutubeDialog(this) { name, url ->
                handleNewPlaylistInput(name, url)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }

        btnAddManual = createActionButton("➕ Liste Ekle") {
            showAddPlaylistDialog()
        }

        topBar.addView(btnBack)
        topBar.addView(tvHeader)
        topBar.addView(btnMainPanelMusic)
        topBar.addView(btnMainYoutube)
        topBar.addView(spacer)
        topBar.addView(btnRefreshPanelMusic)
        topBar.addView(btnQrAdd)
        topBar.addView(btnAddManual)
        headerContainer.addView(topBar)

        val headerDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(2))
            setBackgroundColor(Color.argb(95, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)))
        }

        layoutPanelMusicView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            clipChildren = true
            clipToPadding = true
        }

        val musicSubBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(6))
            setBackgroundColor(if (isLightYm) Color.parseColor("#D9F1F5F9") else Color.parseColor("#C00D111C"))
            elevation = dp(8).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        btnFilterTrMusic = createMainChip("🇹🇷 Türkiye") {
            if (!onlyTurkishPanelMusic) {
                onlyTurkishPanelMusic = true
                updateMusicFilterChips()
                renderPanelMusicRows(focusFirst = true)
            }
        }
        btnFilterAllMusic = createMainChip("🌍 Tümü") {
            if (onlyTurkishPanelMusic) {
                onlyTurkishPanelMusic = false
                updateMusicFilterChips()
                renderPanelMusicRows(focusFirst = true)
            }
        }
        updateMusicFilterChips()

        txtPanelMusicStatus = TextView(this).apply {
            text = "⏳ Panellerdeki müzik ve radyo kanalları yükleniyor..."
            setTextColor(ymSecondary)
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }

        musicSubBar.addView(btnFilterTrMusic)
        musicSubBar.addView(btnFilterAllMusic)
        musicSubBar.addView(txtPanelMusicStatus)

        layoutMusicRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(18), dp(16))
            clipChildren = false
            clipToPadding = false
        }

        val scrollMusic = ScrollView(this).apply {
            clipChildren = true
            clipToPadding = true
            elevation = 0f
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            addView(layoutMusicRows)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        layoutPanelMusicView.addView(musicSubBar)
        layoutPanelMusicView.addView(scrollMusic)

        layoutYoutubeView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            visibility = View.GONE
        }

        val leftBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.40f).apply {
                marginEnd = dp(10)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(ymSurface)
                setStroke(dp(1), ymBorder)
            }
        }

        val leftTabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        btnTabLists = createTabButton("📋 Listelerim") {
            showTracksTab = false
            updateLeftTabStyles()
            renderLeftPanel()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }

        btnTabTracks = createTabButton("🎵 Şarkılar") {
            showTracksTab = true
            updateLeftTabStyles()
            renderLeftPanel()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        leftTabsRow.addView(btnTabLists)
        leftTabsRow.addView(btnTabTracks)
        leftBox.addView(leftTabsRow)

        scrollLeft = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isFillViewport = true
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollLeft.addView(listContainer)
        leftBox.addView(scrollLeft)

        txtLeftHint = TextView(this).apply {
            text = "İpucu: Listeyi silmek için uzun basın; şarkıları tek tek seçmek için listeye tıklayın."
            setTextColor(WallpaperThemeManager.getMutedTextColor(this@YouTubeMusicActivity))
            textSize = 10.5f
            setPadding(dp(4), dp(6), dp(4), 0)
        }
        leftBox.addView(txtLeftHint)

        val rightBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.60f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(ymSurface)
                setStroke(dp(1), ymBorder)
            }
        }

        txtNowPlaying = TextView(this).apply {
            text = "🎵 Dinlemek için kendi YouTube oynatma listenizi seçin veya ekleyin"
            setTextColor(ymPrimary)
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        rightBox.addView(txtNowPlaying)

        val playerFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = dp(8) }
            setBackgroundColor(Color.BLACK)
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.userAgentString = buildCleanChromeUserAgent(settings.userAgentString)

            try {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, true)
            } catch (_: Exception) {}

            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    if (scheme == "http" || scheme == "https") {
                        return false
                    }
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (isDirectWebMode && activeMainTab == 1 && url != null && url.contains("youtube.com", ignoreCase = true)) {
                        injectDirectWebHelperJs()
                    }
                }
            }
            addJavascriptInterface(YtBridge(), "AndroidYt")
        }
        playerFrame.addView(webView)

        txtPlayerHint = TextView(this).apply {
            text = "🎵 Kendi YouTube oynatma listelerinizi buradan dinleyebilirsiniz.\n\nSağ üstteki '➕ Liste Ekle' veya '📱 QR ile Ekle' butonuna basarak\nYouTube listenizi ekleyin; içindeki şarkılar otomatik listelensin ve sırayla çalsın."
            setTextColor(Color.parseColor("#B8C2D4"))
            textSize = 13.5f
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        playerFrame.addView(txtPlayerHint)
        rightBox.addView(playerFrame)

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val btnPrev = createControlButton("⏮ Önceki") {
            playPreviousTrack()
        }
        btnPlayPause = createControlButton("⏯ Oynat / Duraklat") {
            if (isDirectWebMode) {
                runPlayerJs("(function(){var v=document.querySelector('video');if(v){if(v.paused){v.play();}else{v.pause();}}})();")
            } else {
                runPlayerJs("if(window.ytPlayer && ytPlayer.getPlayerState){if(ytPlayer.getPlayerState()===1){ytPlayer.pauseVideo();}else{ytPlayer.playVideo();}}")
            }
        }
        val btnNext = createControlButton("⏭ Sonraki") {
            playNextTrack(autoTriggered = false)
        }
        btnShuffle = createControlButton("🔀 Karıştır") {
            isShuffleOn = !isShuffleOn
            btnShuffle.text = if (isShuffleOn) "🔀 Karıştır: Açık" else "🔀 Karıştır"
            if (currentTracks.isEmpty()) {
                if (isDirectWebMode) {
                    runPlayerJs("(function(){var b=document.querySelector('button[aria-label*=\"Shuffle\"], button[aria-label*=\"Karıştır\"]');if(b){b.click();}})();")
                } else {
                    runPlayerJs("if(window.ytPlayer && ytPlayer.setShuffle) ytPlayer.setShuffle(${if (isShuffleOn) "true" else "false"});")
                }
            }
        }
        btnPlayerMode = createControlButton(if (isDirectWebMode) "🌐 Mod: Web" else "▶ Mod: Gömülü") {
            isDirectWebMode = !isDirectWebMode
            getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                .edit().putBoolean(PREFS_WEB_MODE, isDirectWebMode).apply()
            updateModeButtonLabel()
            if (currentTracks.isNotEmpty() && currentTrackIndex in currentTracks.indices) {
                playTrackAt(currentTrackIndex, showToast = false)
            } else {
                activeItem?.let { item ->
                    hasAutoFallbackedForCurrentLoad = false
                    if (isDirectWebMode) {
                        loadPlaylistDirectFallback(item, showToast = true)
                    } else {
                        loadPlaylistEmbedFallback(item)
                    }
                }
            }
        }
        val btnOpenYt = createControlButton("📺 YouTube") {
            openActiveInYoutubeApp()
        }

        listOf(btnPrev, btnPlayPause, btnNext, btnShuffle, btnPlayerMode, btnOpenYt).forEachIndexed { i, b ->
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = dp(5)
            }
            controlsRow.addView(b)
        }
        rightBox.addView(controlsRow)

        layoutYoutubeView.addView(leftBox)
        layoutYoutubeView.addView(rightBox)

        root.addView(headerContainer)
        root.addView(headerDivider)
        root.addView(layoutPanelMusicView)
        root.addView(layoutYoutubeView)

        return root
    }

    private fun switchMainTab(tab: Int) {
        if (activeMainTab == tab) return
        activeMainTab = tab
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .edit().putInt(PREFS_LAST_MAIN_TAB, tab).apply()

        if (tab == 0) {
            pauseYoutubePlaybackNow()
        } else {
            if (activeItem == null && userPlaylists.isNotEmpty()) {
                selectAndPlayItem(userPlaylists.first(), switchToTracks = true)
            }
        }
        updateMainTabUI()
    }

    private fun pauseYoutubePlaybackNow() {
        cancelPendingHealthCheck()
        if (isDirectWebMode) {
            runPlayerJs("var v=document.querySelector('video'); if(v){v.pause();}")
        } else {
            runPlayerJs("if(window.ytPlayer && ytPlayer.pauseVideo) ytPlayer.pauseVideo();")
        }
    }

    private fun createMainChip(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            id = View.generateViewId()
            text = label
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener { onClick() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick(); true
                } else false
            }
            setOnFocusChangeListener { _, _ ->
                updateMainTabChipsStyle()
                updateMusicFilterChips()
            }
        }
    }

    private fun styleChip(chip: TextView, selected: Boolean) {
        val focused = chip.hasFocus()
        val isLightC = WallpaperThemeManager.isLightThemeActive(this)
        chip.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(if (selected) themeFocusColor else if (isLightC) Color.WHITE else Color.parseColor("#CC1A1A2E"))
            setStroke(
                if (focused) themeStrokeWidth else 2,
                if (focused) (if (isLightC) themeFocusColor else Color.WHITE) else if (isLightC) Color.parseColor("#330F172A") else Color.parseColor("#38FFFFFF")
            )
        }
        chip.setTextColor(if (selected) readableOn(themeFocusColor) else if (isLightC) Color.parseColor("#0F172A") else Color.WHITE)
    }

    private fun updateMainTabChipsStyle() {
        if (!::btnMainPanelMusic.isInitialized) return
        styleChip(btnMainPanelMusic, activeMainTab == 0)
        styleChip(btnMainYoutube, activeMainTab == 1)
    }

    private fun updateMusicFilterChips() {
        if (!::btnFilterTrMusic.isInitialized) return
        styleChip(btnFilterTrMusic, onlyTurkishPanelMusic)
        styleChip(btnFilterAllMusic, !onlyTurkishPanelMusic)
    }

    private fun updateMainTabUI() {
        updateMainTabChipsStyle()
        val isPanelTab = (activeMainTab == 0)
        layoutPanelMusicView.visibility = if (isPanelTab) View.VISIBLE else View.GONE
        layoutYoutubeView.visibility = if (isPanelTab) View.GONE else View.VISIBLE
        btnRefreshPanelMusic.visibility = if (isPanelTab) View.VISIBLE else View.GONE
        btnQrAdd.visibility = if (isPanelTab) View.GONE else View.VISIBLE
        btnAddManual.visibility = if (isPanelTab) View.GONE else View.VISIBLE
    }

    private fun isTurkishMusicChannel(ch: Channel): Boolean {
        val grp = norm(ch.groupTitle ?: "")
        val ttl = norm(ch.title)
        if (foreignRegex.containsMatchIn(grp) || foreignRegex.containsMatchIn(ttl)) return false
        if (trPrefixRegex.containsMatchIn(grp) || trPrefixRegex.containsMatchIn(ttl)) return true
        val text = "$grp $ttl"
        return trMusicBrandTokens.any { text.contains(it) }
    }

    private fun isMusicOrRadioChannel(ch: Channel): Boolean {
        val grp = norm(ch.groupTitle ?: "")
        val ttl = norm(ch.title)
        val combined = "$grp $ttl"
        if (musicExcludeTokens.any { grp.contains(it) }) return false
        if (musicMatchTokens.any { combined.contains(it) }) return true
        if (fmWordRegex.containsMatchIn(combined)) return true
        return false
    }

    private fun queryMusicChannelsFast(playlistIds: List<Long>): List<Channel> {
        if (playlistIds.isEmpty()) return emptyList()
        val db = DatabaseHelper.getInstance(this).readableDatabase
        val plPlaceholders = playlistIds.joinToString(",") { "?" }
        val sqlTokens = listOf(
            "muzik", "müzik", "music", "radyo", "radio", "kral", "power",
            "dream", "number", "nr1", "mtv", "vh1", "mezzo", "tmb",
            "arabesk", "turku", "türkü", "damar", "nostalji", "slow", "rock", "fm", "nagme", "nağme"
        )
        val likeClauses = sqlTokens.joinToString(" OR ") { "(group_title LIKE ? OR title LIKE ?)" }
        val args = ArrayList<String>(1 + playlistIds.size + sqlTokens.size * 2)
        args.add(ContentType.LIVE.name)
        playlistIds.forEach { args.add(it.toString()) }
        sqlTokens.forEach { tok ->
            args.add("%$tok%")
            args.add("%$tok%")
        }
        val channels = ArrayList<Channel>(256)
        val sql = "SELECT * FROM channels WHERE content_type = ? AND playlist_id IN ($plPlaceholders) AND ($likeClauses) LIMIT 1500"
        val cursor = db.rawQuery(sql, args.toTypedArray())
        try {
            if (cursor.moveToFirst()) {
                val idIdx = cursor.getColumnIndexOrThrow("id")
                val plIdx = cursor.getColumnIndexOrThrow("playlist_id")
                val titleIdx = cursor.getColumnIndexOrThrow("title")
                val urlIdx = cursor.getColumnIndexOrThrow("stream_url")
                val grpIdx = cursor.getColumnIndexOrThrow("group_title")
                val logoIdx = cursor.getColumnIndexOrThrow("logo_url")
                val favIdx = cursor.getColumnIndex("is_favorite")
                val ratingIdx = cursor.getColumnIndex("rating")
                val lastModIdx = cursor.getColumnIndex("last_modified")
                do {
                    channels.add(
                        Channel(
                            id = cursor.getLong(idIdx),
                            playlistId = cursor.getLong(plIdx),
                            title = cursor.getString(titleIdx) ?: "",
                            streamUrl = cursor.getString(urlIdx) ?: "",
                            groupTitle = cursor.getString(grpIdx) ?: "Müzik",
                            logoUrl = cursor.getString(logoIdx),
                            contentType = ContentType.LIVE,
                            isFavorite = favIdx != -1 && cursor.getInt(favIdx) == 1,
                            rating = if (ratingIdx != -1) cursor.getString(ratingIdx) ?: "" else "",
                            lastModified = if (lastModIdx != -1) cursor.getLong(lastModIdx) else 0L
                        )
                    )
                } while (cursor.moveToNext())
            }
        } finally {
            cursor.close()
        }
        return channels
    }

    private fun loadPanelMusicChannels(forceReload: Boolean) {
        val nowMs = System.currentTimeMillis()
        if (!forceReload && cachedMusicItems.isNotEmpty() && (nowMs - cachedMusicAtMs) < PANEL_MUSIC_CACHE_TTL_MS) {
            allPanelMusicItems = cachedMusicItems
            panelCount = cachedMusicPanelCount
            renderPanelMusicRows(focusFirst = (activeMainTab == 0))
            return
        }

        panelMusicJob?.cancel()
        panelMusicJob = ioScope.launch {
            val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val allPrefs = prefs.all
            val dbHelper = DatabaseHelper.getInstance(this@YouTubeMusicActivity)
            val visiblePlaylists = dbHelper.getAllPlaylists()
                .filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }

            val names = visiblePlaylists.associate { it.id to (prefs.getString("panel_alias_${it.id}", it.name) ?: it.name) }
            val visibleIds = visiblePlaylists.map { it.id }

            val hiddenGroupsByPanel = HashMap<Long, Set<String>>()
            for (plId in visibleIds) {
                val prefix = "group_visible_${plId}_"
                hiddenGroupsByPanel[plId] = allPrefs.entries
                    .filter { it.key.startsWith(prefix) && it.value == false }
                    .map { it.key.removePrefix(prefix) }
                    .toSet()
            }

            val rawCandidates = try {
                queryMusicChannelsFast(visibleIds)
            } catch (_: Exception) {
                emptyList()
            }

            val collected = ArrayList<PanelMusicItem>(rawCandidates.size)
            for (ch in rawCandidates) {
                val plId = ch.playlistId
                val grp = ch.groupTitle ?: "Müzik"
                if (hiddenGroupsByPanel[plId]?.contains(grp) == true) continue
                if (allPrefs["channel_visible_${plId}_${ch.title}"] == false) continue
                if (!isMusicOrRadioChannel(ch)) continue
                val normText = norm("$grp ${ch.title}")
                val isRadio = normText.contains("radyo") || normText.contains("radio") || fmWordRegex.containsMatchIn(normText)
                collected.add(
                    PanelMusicItem(
                        channel = ch,
                        playlistId = plId,
                        panelName = names[plId] ?: "Panel",
                        isTurkish = isTurkishMusicChannel(ch),
                        isRadio = isRadio
                    )
                )
            }

            cachedMusicItems = collected
            cachedMusicPanelCount = visiblePlaylists.size
            cachedMusicAtMs = System.currentTimeMillis()

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                allPanelMusicItems = collected
                panelCount = visiblePlaylists.size
                if (onlyTurkishPanelMusic && collected.none { it.isTurkish } && collected.isNotEmpty()) {
                    onlyTurkishPanelMusic = false
                    updateMusicFilterChips()
                }
                renderPanelMusicRows(focusFirst = (activeMainTab == 0))
            }
        }
    }

    private fun renderPanelMusicRows(focusFirst: Boolean) {
        layoutMusicRows.removeAllViews()
        val filtered = if (onlyTurkishPanelMusic) {
            allPanelMusicItems.filter { it.isTurkish }
        } else {
            allPanelMusicItems
        }

        if (filtered.isEmpty()) {
            txtPanelMusicStatus.text = if (onlyTurkishPanelMusic && allPanelMusicItems.isNotEmpty()) {
                "Türkiye müzik kanalı bulunamadı ('🌍 Tümü' sekmesini deneyebilirsiniz)"
            } else {
                "Panellerinizde müzik veya radyo kanalı bulunamadı."
            }
            layoutMusicRows.addView(TextView(this).apply {
                text = "Panellerinizde bu filtreye uygun müzik/radyo kanalı bulunamadı.\n\n• Üstten '🌍 Tümü' filtresine geçebilir,\n• Veya '▶ Benim YouTube Listelerim' sekmesinden kendi YouTube müzik listelerinizi dinleyebilirsiniz."
                setTextColor(WallpaperThemeManager.getSecondaryTextColor(this@YouTubeMusicActivity))
                textSize = 14f
                setPadding(dp(8), dp(24), dp(8), dp(12))
            })
            return
        }

        val trCount = filtered.count { it.isTurkish }
        txtPanelMusicStatus.text = if (onlyTurkishPanelMusic) {
            "🇹🇷 $panelCount panelde $trCount Türkiye müzik & radyo kanalı (Reklamsız)"
        } else {
            "🌍 $panelCount panelde ${filtered.size} müzik & radyo kanalı (Reklamsız)"
        }

        val trLocale = Locale("tr", "TR")
        val grouped = filtered
            .groupBy { it.channel.groupTitle?.takeIf { g -> g.isNotBlank() } ?: "Müzik Kanalları" }
            .entries
            .sortedWith { a, b ->
                val aTr = if (a.value.any { item -> item.isTurkish }) 0 else 1
                val bTr = if (b.value.any { item -> item.isTurkish }) 0 else 1
                if (aTr != bTr) return@sortedWith aTr.compareTo(bTr)

                val aRank = DatabaseHelper.getGroupPriorityRank(a.key)
                val bRank = DatabaseHelper.getGroupPriorityRank(b.key)
                if (aRank != bRank) return@sortedWith aRank.compareTo(bRank)

                a.key.lowercase(trLocale).compareTo(b.key.lowercase(trLocale))
            }

        var firstRow: RecyclerView? = null
        for ((groupName, items) in grouped) {
            val header = TextView(this).apply {
                text = "🎵 $groupName  (${items.size})"
                setTextColor(if (WallpaperThemeManager.isLightThemeActive(this@YouTubeMusicActivity)) Color.parseColor("#0F172A") else themeFocusColor)
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(dp(4), dp(10), 0, dp(4))
            }
            val row = RecyclerView(this).apply {
                id = View.generateViewId()
                layoutManager = LinearLayoutManager(this@YouTubeMusicActivity, LinearLayoutManager.HORIZONTAL, false).apply {
                    initialPrefetchItemCount = 6
                }
                setHasFixedSize(true)
                itemAnimator = null
                clipChildren = false
                clipToPadding = false
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                setPadding(dp(4), dp(6), dp(4), dp(10))
                adapter = PanelMusicAdapter(items) { openPanelMusicChannel(it) }
            }
            layoutMusicRows.addView(header)
            layoutMusicRows.addView(row)
            if (firstRow == null) firstRow = row
        }

        val firstRowId = firstRow?.id ?: View.NO_ID
        btnFilterTrMusic.nextFocusDownId = firstRowId
        btnFilterAllMusic.nextFocusDownId = firstRowId

        if (focusFirst && activeMainTab == 0) {
            firstRow?.post {
                firstRow.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                    ?: firstRow.getChildAt(0)?.requestFocus()
            }
        }
    }

    private fun openPanelMusicChannel(item: PanelMusicItem) {
        val ch = item.channel
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .edit().putLong("last_active_playlist_id", item.playlistId).apply()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("url", ch.streamUrl)
            putExtra("VIDEO_ID", ch.title)
            putExtra("PLAYLIST_ID", item.playlistId)
            putExtra("GROUP_NAME", ch.groupTitle ?: "Müzik")
            putExtra("CONTENT_TYPE", ContentType.LIVE.name)
        })
    }

    private fun musicCardBackground(focused: Boolean) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(14).toFloat()
        val isLightCard = WallpaperThemeManager.isLightThemeActive(this@YouTubeMusicActivity)
        if (focused) {
            setColor(
                Color.argb(
                    115, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)
                )
            )
            setStroke(themeStrokeWidth, if (isLightCard) themeFocusColor else Color.WHITE)
        } else {
            setColor(if (isLightCard) Color.parseColor("#F2FFFFFF") else Color.parseColor("#CC141724"))
            setStroke(2, if (isLightCard) Color.parseColor("#260F172A") else Color.argb(95, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)))
        }
    }

    private inner class PanelMusicAdapter(
        private val items: List<PanelMusicItem>,
        private val onClick: (PanelMusicItem) -> Unit
    ) : RecyclerView.Adapter<PanelMusicAdapter.VH>() {

        inner class VH(
            val card: LinearLayout,
            val img: ImageView,
            val initials: TextView,
            val panel: TextView,
            val name: TextView,
            val badge: TextView
        ) : RecyclerView.ViewHolder(card)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val isLightVh = WallpaperThemeManager.isLightThemeActive(ctx)
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                isFocusableInTouchMode = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = RecyclerView.LayoutParams(dp(250), dp(148)).apply {
                    rightMargin = dp(10)
                }
                background = musicCardBackground(false)
            }

            val topRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }

            val logoBox = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(30)).apply {
                    marginEnd = dp(8)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(6).toFloat()
                    setColor(if (isLightVh) Color.parseColor("#180F172A") else Color.parseColor("#24FFFFFF"))
                }
            }

            val img = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(2), dp(2), dp(2), dp(2))
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            val initials = TextView(ctx).apply {
                setTextColor(WallpaperThemeManager.getPrimaryTextColor(ctx))
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            logoBox.addView(initials)
            logoBox.addView(img)

            val panel = TextView(ctx).apply {
                setTextColor(if (isLightVh) Color.parseColor("#0369A1") else Color.parseColor("#80DEEA"))
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            topRow.addView(logoBox)
            topRow.addView(panel)

            val name = TextView(ctx).apply {
                setTextColor(WallpaperThemeManager.getPrimaryTextColor(ctx))
                textSize = 13.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dp(2).toFloat(), 1f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }

            val badge = TextView(ctx).apply {
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(if (isLightVh) Color.parseColor("#047857") else Color.parseColor("#A5D6A7"))
                setPadding(0, dp(4), 0, 0)
            }

            card.addView(topRow)
            card.addView(name)
            card.addView(badge)

            card.setOnFocusChangeListener { v, hasFocus ->
                v.background = musicCardBackground(hasFocus)
                v.animate().scaleX(if (hasFocus) 1.04f else 1f)
                    .scaleY(if (hasFocus) 1.04f else 1f).setDuration(100).start()
            }
            return VH(card, img, initials, panel, name, badge)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val title = item.channel.title
            holder.panel.text = "📡 ${item.panelName}"
            holder.name.text = title
            holder.badge.text = if (item.isRadio) "📻 Canlı Radyo" else "🎵 Canlı Müzik"

            holder.card.setOnClickListener { onClick(item) }
            holder.card.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick(item)
                    true
                } else false
            }

            val logo = item.channel.logoUrl?.trim()?.replace(" ", "%20")
            if (!logo.isNullOrEmpty()) {
                holder.initials.visibility = View.GONE
                holder.img.visibility = View.VISIBLE
                Glide.with(holder.card.context)
                    .load(logo)
                    .override(dp(64), dp(48))
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .error(android.R.drawable.ic_menu_gallery)
                    .into(holder.img)
            } else {
                holder.img.visibility = View.GONE
                holder.initials.visibility = View.VISIBLE
                holder.initials.text = title.trim().split(" ")
                    .filter { it.isNotEmpty() }
                    .take(2)
                    .joinToString("") { it.first().uppercase() }
            }
        }

        override fun getItemCount(): Int = items.size
    }

    private fun createTabButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
            setOnFocusChangeListener { _, _ -> updateLeftTabStyles() }
            setOnClickListener { onClick() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick(); true
                } else false
            }
        }
    }

    private fun updateLeftTabStyles() {
        btnTabLists.text = if (userPlaylists.isNotEmpty()) "📋 Listelerim (${userPlaylists.size})" else "📋 Listelerim"
        btnTabTracks.text = if (currentTracks.isNotEmpty()) "🎵 Şarkılar (${currentTracks.size})" else "🎵 Şarkılar"
        val isLightTab = WallpaperThemeManager.isLightThemeActive(this)

        fun styleTab(btn: TextView, selected: Boolean) {
            val focused = btn.hasFocus()
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(
                    when {
                        focused -> themeFocusColor
                        selected -> Color.argb(95, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
                        isLightTab -> Color.WHITE
                        else -> Color.parseColor("#CC161B29")
                    }
                )
                setStroke(
                    if (focused) dp(2) else dp(1),
                    if (focused) Color.WHITE else if (selected) themeFocusColor else (if (isLightTab) Color.parseColor("#330F172A") else Color.parseColor("#38FFFFFF"))
                )
            }
            btn.setTextColor(
                when {
                    focused -> Color.parseColor("#0B0D14")
                    isLightTab -> Color.parseColor("#0F172A")
                    else -> Color.WHITE
                }
            )
        }

        styleTab(btnTabLists, !showTracksTab)
        styleTab(btnTabTracks, showTracksTab)
    }

    private fun updateModeButtonLabel() {
        btnPlayerMode.text = if (isDirectWebMode) "🌐 Mod: Web" else "▶ Mod: Gömülü"
    }

    private fun cancelPendingHealthCheck() {
        embedHealthCheckRunnable?.let { mainHandler.removeCallbacks(it) }
        embedHealthCheckRunnable = null
    }

    private fun injectDirectWebHelperJs() {
        val hasManagedTracks = currentTracks.isNotEmpty()
        val js = """
            (function() {
              try {
                if (!$hasManagedTracks && window.location.pathname.indexOf('/playlist') === 0) {
                  setTimeout(function() {
                    var playLink = document.querySelector('a[href*="/watch?v="]');
                    if (playLink) { playLink.click(); }
                  }, 1200);
                }
                function attachVideoMonitor() {
                  var v = document.querySelector('video');
                  if (!v || v.__mahirBound) return;
                  v.__mahirBound = true;
                  v.addEventListener('play', function() {
                    if (window.AndroidYt) AndroidYt.onStateChanged(1);
                    if (window.AndroidYt && document.title) AndroidYt.onVideoTitle(document.title.replace(' - YouTube', ''));
                  });
                  v.addEventListener('pause', function() {
                    if (window.AndroidYt) AndroidYt.onStateChanged(2);
                  });
                  v.addEventListener('ended', function() {
                    if (window.AndroidYt) AndroidYt.onTrackEnded();
                  });
                  if (!v.__mahirAutoStarted) {
                    v.__mahirAutoStarted = true;
                    try { v.muted = false; v.play(); } catch(e) {}
                  }
                }
                attachVideoMonitor();
                setInterval(attachVideoMonitor, 2000);
              } catch(e) {}
            })();
        """.trimIndent()
        runPlayerJs(js)
    }

    inner class YtBridge {
        @JavascriptInterface
        fun onPlayerReady() {
            runOnUiThread { isPlayerReady = true }
        }

        @JavascriptInterface
        fun onStateChanged(state: Int) {
            runOnUiThread {
                if (state == 1) {
                    cancelPendingHealthCheck()
                } else if (state == 0 && currentTracks.isNotEmpty() && activeMainTab == 1) {
                    playNextTrack(autoTriggered = true)
                    return@runOnUiThread
                }
                isPlayingState = (state == 1)
                btnPlayPause.text = if (isPlayingState) "⏸ Duraklat" else "▶ Oynat"
            }
        }

        @JavascriptInterface
        fun onTrackEnded() {
            runOnUiThread {
                if (currentTracks.isNotEmpty() && activeMainTab == 1) {
                    playNextTrack(autoTriggered = true)
                }
            }
        }

        @JavascriptInterface
        fun onVideoTitle(title: String?) {
            val clean = title?.trim().orEmpty()
            if (clean.isNotEmpty() && !clean.equals("YouTube", ignoreCase = true)) {
                runOnUiThread {
                    val listName = activeItem?.name ?: "YouTube"
                    txtNowPlaying.text = "🎵 $listName  •  $clean"
                }
            }
        }

        @JavascriptInterface
        fun onPlayerError(errorCode: Int) {
            runOnUiThread {
                val item = activeItem ?: return@runOnUiThread
                if (!isDirectWebMode && !hasAutoFallbackedForCurrentLoad) {
                    hasAutoFallbackedForCurrentLoad = true
                    isDirectWebMode = true
                    getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                        .edit().putBoolean(PREFS_WEB_MODE, true).apply()
                    updateModeButtonLabel()
                    Toast.makeText(
                        this@YouTubeMusicActivity,
                        "🔄 YouTube kısıtlaması (Hata $errorCode) aşıldı — Web Modunda açılıyor...",
                        Toast.LENGTH_SHORT
                    ).show()
                    if (currentTracks.isNotEmpty() && currentTrackIndex in currentTracks.indices) {
                        loadTrackInDirectWebMode(currentTracks[currentTrackIndex])
                    } else {
                        loadPlaylistDirectFallback(item, showToast = false)
                    }
                } else {
                    txtNowPlaying.text = "⚠️ ${item.name}  •  Oynatma kısıtlandı (Hata $errorCode)"
                }
            }
        }
    }

    private fun runPlayerJs(js: String) {
        if (!isFinishing && !isDestroyed) {
            try {
                webView.evaluateJavascript(js, null)
            } catch (_: Exception) {}
        }
    }

    private fun openActiveInYoutubeApp() {
        val currentTrack = currentTracks.getOrNull(currentTrackIndex)
        val item = activeItem
        if (currentTrack == null && item == null) {
            Toast.makeText(this, "Önce bir oynatma listesi seçin.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val url = when {
                currentTrack != null -> "https://www.youtube.com/watch?v=${currentTrack.videoId}"
                item != null -> buildFallbackDirectUrl(item)
                else -> "https://www.youtube.com"
            }
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "YouTube uygulaması açılamadı.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildFallbackDirectUrl(item: YoutubePlaylistItem): String {
        return when {
            item.videoId.isNotBlank() && item.playlistId.isNotBlank() ->
                "https://m.youtube.com/watch?v=${item.videoId}&list=${item.playlistId}&autoplay=1"
            item.playlistId.isNotBlank() ->
                "https://m.youtube.com/playlist?list=${item.playlistId}"
            item.videoId.isNotBlank() ->
                "https://m.youtube.com/watch?v=${item.videoId}&autoplay=1"
            else -> item.rawUrl.ifBlank { "https://m.youtube.com" }
        }
    }

    private fun selectAndPlayItem(item: YoutubePlaylistItem, switchToTracks: Boolean = true) {
        cancelPendingHealthCheck()
        trackFetchJob?.cancel()

        activeItem = item
        currentTracks.clear()
        currentTrackIndex = -1
        isTracksLoading = true
        isPlayerReady = false
        isPlayingState = false
        hasAutoFallbackedForCurrentLoad = false
        txtPlayerHint.visibility = View.GONE
        txtNowPlaying.text = "🎵 ${item.name}  •  Şarkılar yükleniyor..."

        if (switchToTracks) {
            showTracksTab = true
        }
        updateLeftTabStyles()
        renderLeftPanel()

        val cacheKey = when {
            item.playlistId.isNotBlank() -> "pl:${item.playlistId}"
            item.videoId.isNotBlank() -> "v:${item.videoId}"
            else -> item.id
        }

        val cached = trackListCache[cacheKey]
        if (cached != null && (System.currentTimeMillis() - cached.first) < TRACK_CACHE_TTL_MS && cached.second.isNotEmpty()) {
            isTracksLoading = false
            currentTracks.addAll(cached.second)
            val initialIdx = if (item.videoId.isNotBlank()) {
                currentTracks.indexOfFirst { it.videoId == item.videoId }.let { if (it >= 0) it else 0 }
            } else 0
            updateLeftTabStyles()
            playTrackAt(initialIdx, showToast = false)
            return
        }

        trackFetchJob = ioScope.launch {
            val fetched: List<YoutubeTrackItem> = try {
                when {
                    item.playlistId.isNotBlank() -> fetchPlaylistTracks(item.playlistId, item.videoId)
                    item.videoId.isNotBlank() -> listOf(fetchSingleVideoTrack(item.videoId, item.name))
                    else -> emptyList()
                }
            } catch (_: Exception) {
                emptyList()
            }

            if (fetched.isNotEmpty()) {
                trackListCache[cacheKey] = System.currentTimeMillis() to fetched
            }

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed || activeItem?.id != item.id) return@withContext
                isTracksLoading = false
                currentTracks.clear()
                currentTracks.addAll(fetched)
                updateLeftTabStyles()

                if (currentTracks.isNotEmpty()) {
                    val initialIdx = if (item.videoId.isNotBlank()) {
                        currentTracks.indexOfFirst { it.videoId == item.videoId }.let { if (it >= 0) it else 0 }
                    } else 0
                    playTrackAt(initialIdx, showToast = false)
                } else {
                    renderLeftPanel()
                    val isAutoMix = item.playlistId.startsWith("RD", ignoreCase = true)
                    if (isDirectWebMode || isAutoMix) {
                        loadPlaylistDirectFallback(item, showToast = false)
                    } else {
                        loadPlaylistEmbedFallback(item)
                    }
                }
            }
        }
    }

    private fun playTrackAt(index: Int, showToast: Boolean = false) {
        if (index !in currentTracks.indices) return
        cancelPendingHealthCheck()
        currentTrackIndex = index
        isPlayerReady = false
        isPlayingState = false
        hasAutoFallbackedForCurrentLoad = false

        val track = currentTracks[index]
        val listName = activeItem?.name ?: "YouTube"
        txtPlayerHint.visibility = View.GONE
        txtNowPlaying.text = "🎵 ${index + 1}/${currentTracks.size}  •  ${track.title}"
        if (showToast) {
            Toast.makeText(this, "▶ ${track.title}", Toast.LENGTH_SHORT).show()
        }
        renderLeftPanel()

        if (isDirectWebMode) {
            loadTrackInDirectWebMode(track)
        } else {
            loadTrackInEmbedMode(track, listName)
        }
    }

    private fun playNextTrack(autoTriggered: Boolean) {
        if (currentTracks.isNotEmpty()) {
            val nextIdx = if (isShuffleOn && currentTracks.size > 1) {
                var candidate = Random.nextInt(currentTracks.size)
                if (candidate == currentTrackIndex) candidate = (candidate + 1) % currentTracks.size
                candidate
            } else {
                (currentTrackIndex + 1) % currentTracks.size
            }
            playTrackAt(nextIdx, showToast = !autoTriggered)
            return
        }
        if (isDirectWebMode) {
            runPlayerJs("(function(){var b=document.querySelector('.ytp-next-button, button[aria-label*=\"Next\"], button[aria-label*=\"Sonraki\"]');if(b){b.click();}})();")
        } else {
            runPlayerJs("if(window.ytPlayer && ytPlayer.nextVideo) ytPlayer.nextVideo();")
        }
    }

    private fun playPreviousTrack() {
        if (currentTracks.isNotEmpty()) {
            val prevIdx = if (currentTrackIndex > 0) currentTrackIndex - 1 else currentTracks.lastIndex
            playTrackAt(prevIdx, showToast = true)
            return
        }
        if (isDirectWebMode) {
            runPlayerJs("(function(){var b=document.querySelector('.ytp-prev-button, button[aria-label*=\"Previous\"], button[aria-label*=\"Önceki\"]');if(b){b.click();}else{window.history.back();}})();")
        } else {
            runPlayerJs("if(window.ytPlayer && ytPlayer.previousVideo) ytPlayer.previousVideo();")
        }
    }

    private fun loadTrackInDirectWebMode(track: YoutubeTrackItem) {
        cancelPendingHealthCheck()
        isDirectWebMode = true
        updateModeButtonLabel()
        val targetUrl = "https://m.youtube.com/watch?v=${track.videoId}&autoplay=1"
        val headers = mapOf(
            "Referer" to "https://m.youtube.com/",
            "Accept-Language" to "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7"
        )
        webView.loadUrl(targetUrl, headers)
    }

    private fun loadTrackInEmbedMode(track: YoutubeTrackItem, listName: String) {
        cancelPendingHealthCheck()
        isDirectWebMode = false
        updateModeButtonLabel()

        val appOrigin = "https://${packageName.lowercase()}"
        val playerConfig = "videoId: '${escapeJs(track.videoId)}', playerVars: { autoplay: 1, controls: 1, rel: 0, modestbranding: 1, playsinline: 1, enablejsapi: 1, origin: '$appOrigin', widget_referrer: '$appOrigin' }"
        loadEmbedHtml(appOrigin, playerConfig)

        val expectedVideoId = track.videoId
        embedHealthCheckRunnable = Runnable {
            if (!isFinishing && !isDestroyed && !isDirectWebMode && !isPlayingState &&
                currentTracks.getOrNull(currentTrackIndex)?.videoId == expectedVideoId &&
                !hasAutoFallbackedForCurrentLoad
            ) {
                hasAutoFallbackedForCurrentLoad = true
                isDirectWebMode = true
                getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .edit().putBoolean(PREFS_WEB_MODE, true).apply()
                updateModeButtonLabel()
                Toast.makeText(this, "🌐 $listName — Web Moduna geçiliyor...", Toast.LENGTH_SHORT).show()
                loadTrackInDirectWebMode(track)
            }
        }
        mainHandler.postDelayed(embedHealthCheckRunnable!!, 5500L)
    }

    private fun loadPlaylistDirectFallback(item: YoutubePlaylistItem, showToast: Boolean) {
        cancelPendingHealthCheck()
        isDirectWebMode = true
        updateModeButtonLabel()
        txtNowPlaying.text = "🎵 ${item.name}  •  🌐 Web Modu"
        if (showToast) {
            Toast.makeText(this, "🌐 Direkt YouTube Web Modu aktif", Toast.LENGTH_SHORT).show()
        }
        val targetUrl = buildFallbackDirectUrl(item)
        val headers = mapOf(
            "Referer" to "https://m.youtube.com/",
            "Accept-Language" to "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7"
        )
        webView.loadUrl(targetUrl, headers)
    }

    private fun loadPlaylistEmbedFallback(item: YoutubePlaylistItem) {
        cancelPendingHealthCheck()
        isDirectWebMode = false
        updateModeButtonLabel()

        val appOrigin = "https://${packageName.lowercase()}"
        val playerConfig = when {
            item.videoId.isNotBlank() && item.playlistId.isNotBlank() ->
                "videoId: '${escapeJs(item.videoId)}', playerVars: { autoplay: 1, controls: 1, rel: 0, modestbranding: 1, playsinline: 1, enablejsapi: 1, origin: '$appOrigin', widget_referrer: '$appOrigin', listType: 'playlist', list: '${escapeJs(item.playlistId)}' }"
            item.playlistId.isNotBlank() ->
                "playerVars: { autoplay: 1, controls: 1, rel: 0, modestbranding: 1, playsinline: 1, enablejsapi: 1, origin: '$appOrigin', widget_referrer: '$appOrigin', listType: 'playlist', list: '${escapeJs(item.playlistId)}' }"
            else ->
                "videoId: '${escapeJs(item.videoId)}', playerVars: { autoplay: 1, controls: 1, rel: 0, modestbranding: 1, playsinline: 1, enablejsapi: 1, origin: '$appOrigin', widget_referrer: '$appOrigin' }"
        }
        loadEmbedHtml(appOrigin, playerConfig)

        embedHealthCheckRunnable = Runnable {
            if (!isFinishing && !isDestroyed && !isDirectWebMode && !isPlayingState && activeItem?.id == item.id && !hasAutoFallbackedForCurrentLoad) {
                hasAutoFallbackedForCurrentLoad = true
                isDirectWebMode = true
                getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .edit().putBoolean(PREFS_WEB_MODE, true).apply()
                updateModeButtonLabel()
                loadPlaylistDirectFallback(item, showToast = false)
            }
        }
        mainHandler.postDelayed(embedHealthCheckRunnable!!, 5500L)
    }

    private fun loadEmbedHtml(appOrigin: String, playerConfig: String) {
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1.0">
              <meta name="referrer" content="strict-origin-when-cross-origin">
              <style>
                html, body { margin:0; padding:0; width:100%; height:100%; background:#000; overflow:hidden; }
                #player { width:100%; height:100%; }
              </style>
            </head>
            <body>
              <div id="player"></div>
              <script src="https://www.youtube.com/iframe_api"></script>
              <script>
                var ytPlayer = null;
                function onYouTubeIframeAPIReady() {
                  ytPlayer = new YT.Player('player', {
                    width: '100%',
                    height: '100%',
                    host: 'https://www.youtube.com',
                    $playerConfig,
                    events: {
                      'onReady': function(e) {
                        if (window.AndroidYt) AndroidYt.onPlayerReady();
                        try {
                          var ifr = e.target.getIframe();
                          if (ifr) {
                            ifr.setAttribute('referrerpolicy', 'strict-origin-when-cross-origin');
                            ifr.setAttribute('allow', 'autoplay; encrypted-media; fullscreen; picture-in-picture');
                          }
                          e.target.playVideo();
                        } catch(err) {}
                      },
                      'onStateChange': function(e) {
                        if (window.AndroidYt) {
                          AndroidYt.onStateChanged(e.data);
                          try {
                            var d = e.target.getVideoData();
                            if (d && d.title) AndroidYt.onVideoTitle(d.title);
                          } catch(err) {}
                        }
                      },
                      'onError': function(e) {
                        if (window.AndroidYt) AndroidYt.onPlayerError(e && e.data ? e.data : 152);
                      }
                    }
                  });
                }
              </script>
            </body>
            </html>
        """.trimIndent()
        webView.loadDataWithBaseURL(appOrigin, html, "text/html", "UTF-8", null)
    }

    private fun httpGetString(urlString: String): String {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 10000
                readTimeout = 12000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
                setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7")
                setRequestProperty("Accept-Encoding", "gzip")
                setRequestProperty("Cookie", "CONSENT=YES+cb.20240101-01-p0.tr+FX+111; SOCS=CAI")
            }
            if (conn.responseCode !in 200..299) return ""
            val stream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
                GZIPInputStream(conn.inputStream, 32768)
            } else {
                conn.inputStream
            }
            val out = ByteArrayOutputStream(65536)
            val buf = ByteArray(16384)
            stream.use { input ->
                var n: Int
                while (input.read(buf).also { n = it } != -1) {
                    out.write(buf, 0, n)
                }
            }
            out.toString("UTF-8")
        } catch (_: Exception) {
            ""
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun extractBalancedJsonAfter(source: String, marker: String): String? {
        val markerIdx = source.indexOf(marker)
        if (markerIdx < 0) return null
        val startBrace = source.indexOf('{', markerIdx + marker.length)
        if (startBrace < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in startBrace until source.length) {
            val c = source[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return source.substring(startBrace, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun extractYtInitialData(html: String): JSONObject? {
        if (html.isBlank()) return null
        val markers = arrayOf("var ytInitialData =", "window[\"ytInitialData\"] =", "ytInitialData =")
        for (m in markers) {
            val jsonStr = extractBalancedJsonAfter(html, m)
            if (!jsonStr.isNullOrBlank()) {
                try { return JSONObject(jsonStr) } catch (_: Exception) {}
            }
        }
        return null
    }

    private fun extractYoutubeText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText", "").trim()
        if (simple.isNotEmpty()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
        }
        return sb.toString().trim()
    }

    private fun collectRenderers(node: Any?, targetKey: String, out: MutableList<JSONObject>, maxCount: Int) {
        if (node == null || out.size >= maxCount) return
        when (node) {
            is JSONObject -> {
                if (node.has(targetKey)) {
                    node.optJSONObject(targetKey)?.let { out.add(it) }
                    if (out.size >= maxCount) return
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < maxCount) {
                    val k = keys.next()
                    if (k != targetKey) collectRenderers(node.opt(k), targetKey, out, maxCount)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= maxCount) break
                    collectRenderers(node.opt(i), targetKey, out, maxCount)
                }
            }
        }
    }

    private fun fetchPlaylistTracks(playlistId: String, fallbackVideoId: String): List<YoutubeTrackItem> {
        val result = mutableListOf<YoutubeTrackItem>()
        val seenIds = HashSet<String>()

        val html = httpGetString("https://www.youtube.com/playlist?list=${URLEncoder.encode(playlistId, "UTF-8")}&hl=tr&gl=TR")
        val initialData = extractYtInitialData(html)
        if (initialData != null) {
            val renderers = mutableListOf<JSONObject>()
            collectRenderers(initialData, "playlistVideoRenderer", renderers, 100)
            for (r in renderers) {
                val vid = r.optString("videoId", "").trim()
                val title = extractYoutubeText(r.optJSONObject("title"))
                if (vid.length != 11 || title.isBlank()) continue
                if (title.equals("[Private video]", true) || title.equals("[Deleted video]", true) ||
                    title.equals("[Gizli video]", true) || title.equals("[Silinmiş video]", true)
                ) continue
                if (!seenIds.add(vid)) continue
                val author = extractYoutubeText(r.optJSONObject("shortBylineText"))
                val duration = extractYoutubeText(r.optJSONObject("lengthText"))
                result.add(YoutubeTrackItem(vid, title, author, duration))
            }
        }

        if (result.isEmpty()) {
            val rssXml = httpGetString("https://www.youtube.com/feeds/videos.xml?playlist_id=${URLEncoder.encode(playlistId, "UTF-8")}")
            if (rssXml.isNotBlank()) {
                try {
                    val parser = Xml.newPullParser()
                    parser.setInput(rssXml.reader())
                    var inEntry = false
                    var inAuthor = false
                    var curVid = ""
                    var curTitle = ""
                    var curAuthor = ""
                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
                        when (event) {
                            XmlPullParser.START_TAG -> when (parser.name) {
                                "entry" -> { inEntry = true; curVid = ""; curTitle = ""; curAuthor = "" }
                                "author" -> if (inEntry) inAuthor = true
                                "videoId" -> if (inEntry) curVid = parser.nextText().trim()
                                "title" -> if (inEntry && curTitle.isEmpty()) curTitle = parser.nextText().trim()
                                "name" -> if (inEntry && inAuthor && curAuthor.isEmpty()) curAuthor = parser.nextText().trim()
                            }
                            XmlPullParser.END_TAG -> when (parser.name) {
                                "author" -> inAuthor = false
                                "entry" -> {
                                    if (curVid.length == 11 && curTitle.isNotBlank() && seenIds.add(curVid)) {
                                        result.add(YoutubeTrackItem(curVid, curTitle, curAuthor, ""))
                                    }
                                    inEntry = false
                                }
                            }
                        }
                        event = parser.next()
                    }
                } catch (_: Exception) {}
            }
        }

        if (result.isEmpty() && fallbackVideoId.length == 11) {
            result.add(fetchSingleVideoTrack(fallbackVideoId, activeItem?.name ?: "YouTube Video"))
        }
        return result
    }

    private fun fetchSingleVideoTrack(videoId: String, fallbackTitle: String): YoutubeTrackItem {
        try {
            val jsonStr = httpGetString("https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$videoId&format=json")
            if (jsonStr.startsWith("{")) {
                val obj = JSONObject(jsonStr)
                val title = obj.optString("title", "").trim().ifBlank { fallbackTitle }
                val author = obj.optString("author_name", "").trim()
                return YoutubeTrackItem(videoId, title, author, "")
            }
        } catch (_: Exception) {}
        return YoutubeTrackItem(videoId, fallbackTitle, "", "")
    }

    private fun escapeJs(s: String): String = s.replace("\\", "\\\\").replace("'", "\\'")

    private fun extractYoutubeIds(rawUrl: String): Pair<String, String> {
        val trimmed = rawUrl.trim()
        val listMatch = Regex("[?&]list=([A-Za-z0-9_-]+)").find(trimmed)
        val playlistId = listMatch?.groupValues?.get(1) ?: ""

        val vMatch = Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(trimmed)
            ?: Regex("youtu\\.be/([A-Za-z0-9_-]{6,})").find(trimmed)
            ?: Regex("youtube\\.com/embed/([A-Za-z0-9_-]{6,})").find(trimmed)
            ?: Regex("youtube\\.com/shorts/([A-Za-z0-9_-]{6,})").find(trimmed)
        val videoId = vMatch?.groupValues?.get(1) ?: ""

        if (playlistId.isEmpty() && videoId.isEmpty() && Regex("^(PL|RD|OLAK|UU|LL)[A-Za-z0-9_-]{8,}$").matches(trimmed)) {
            return trimmed to ""
        }
        return playlistId to videoId
    }

    private fun handleNewPlaylistInput(rawName: String, rawUrl: String) {
        val (plId, vidId) = extractYoutubeIds(rawUrl)
        if (plId.isBlank() && vidId.isBlank()) {
            Toast.makeText(
                this,
                "❌ Geçerli bir YouTube oynatma listesi veya video linki bulunamadı.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val finalName = rawName.trim().ifEmpty {
            if (plId.isNotBlank()) "YouTube Listesi ${userPlaylists.size + 1}" else "YouTube Müzik ${userPlaylists.size + 1}"
        }
        val item = YoutubePlaylistItem(
            id = System.currentTimeMillis().toString(),
            name = finalName,
            rawUrl = rawUrl.trim(),
            playlistId = plId,
            videoId = vidId
        )
        userPlaylists.add(0, item)
        savePlaylists()
        if (activeMainTab != 1) {
            activeMainTab = 1
            updateMainTabUI()
        }
        selectAndPlayItem(item, switchToTracks = true)
        Toast.makeText(this, "✅ '$finalName' eklendi, şarkılar yükleniyor...", Toast.LENGTH_SHORT).show()
    }

    private fun showAddPlaylistDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(18))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#F5111522"))
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }

        container.addView(TextView(this).apply {
            text = "➕ YouTube Oynatma Listesi Ekle"
            setTextColor(themeFocusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
        })

        container.addView(TextView(this).apply {
            text = "Kendi YouTube oynatma listesi linkinizi (list=PL...) yapıştırın. TV'de kolayca yapıştırmak için QR butonunu da kullanabilirsiniz."
            setTextColor(Color.parseColor("#B8C2D4"))
            textSize = 12.5f
            setPadding(0, 0, 0, dp(12))
        })

        val nameInput = EditText(this).apply {
            hint = "Liste Adı (Örn: Arabesk, Rock, 90'lar)"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#1A1E2E"))
                setStroke(dp(1), themeFocusColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            isSingleLine = true
        }

        val urlInput = EditText(this).apply {
            hint = "https://www.youtube.com/playlist?list=..."
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 14.5f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#1A1E2E"))
                setStroke(dp(1), themeFocusColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
            isSingleLine = true
        }

        container.addView(nameInput)
        container.addView(urlInput)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val btnSave = createActionButton("✔ Kaydet ve Çal") {
            val u = urlInput.text.toString().trim()
            if (u.isEmpty()) {
                Toast.makeText(this, "Lütfen YouTube linkini girin.", Toast.LENGTH_SHORT).show()
            } else {
                dialog.dismiss()
                handleNewPlaylistInput(nameInput.text.toString(), u)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }

        val btnCancel = createActionButton("✖ İptal") {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        btnRow.addView(btnSave)
        btnRow.addView(btnCancel)
        container.addView(btnRow)

        dialog.show()
        LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.76).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showItemOptionsDialog(item: YoutubePlaylistItem) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(18))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#F5111522"))
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }
        container.addView(TextView(this).apply {
            text = "🎵 ${item.name}"
            setTextColor(themeFocusColor)
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(14))
        })

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnDelete = createActionButton("🗑️ Bu Listeyi Sil") {
            dialog.dismiss()
            userPlaylists.removeAll { it.id == item.id }
            savePlaylists()
            if (activeItem?.id == item.id) {
                cancelPendingHealthCheck()
                trackFetchJob?.cancel()
                activeItem = null
                currentTracks.clear()
                currentTrackIndex = -1
                txtNowPlaying.text = "🎵 Liste silindi"
                txtPlayerHint.visibility = View.VISIBLE
                webView.loadUrl("about:blank")
            }
            updateLeftTabStyles()
            renderLeftPanel()
            Toast.makeText(this, "✅ Liste silindi", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val btnClose = createActionButton("✖ Kapat") { dialog.dismiss() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        container.addView(btnDelete)
        container.addView(btnClose)
        dialog.show()
        LangHelper.attachAutoTranslate(this, dialog.window?.decorView)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.50).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun renderLeftPanel() {
        listContainer.removeAllViews()
        if (showTracksTab) {
            renderTracksSection()
        } else {
            renderUserPlaylistsSection()
        }
    }

    private fun addSectionSubHeader(textStr: String) {
        listContainer.addView(TextView(this).apply {
            text = textStr
            setTextColor(themeFocusColor)
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(6), dp(4), dp(6))
        })
    }

    private fun renderUserPlaylistsSection() {
        txtLeftHint.text = "İpucu: Listeyi silmek için uzun basın; şarkıları tek tek seçmek için listeye tıklayın."

        if (userPlaylists.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Henüz kendi YouTube listenizi eklemediniz.\n\nSağ üstteki '➕ Liste Ekle' veya '📱 QR ile Ekle' butonuna basarak kendi YouTube oynatma listenizi ekleyebilirsiniz."
                setTextColor(Color.parseColor("#9BA6BA"))
                textSize = 12.5f
                setPadding(dp(8), dp(16), dp(8), dp(16))
            })
            return
        }

        userPlaylists.forEach { item ->
            val isSelected = activeItem?.id == item.id
            val typeTag = if (item.playlistId.isNotBlank()) "YouTube Oynatma Listesi" else "Video / Müzik"

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(7) }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                isLongClickable = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
            }

            val tvName = TextView(this).apply {
                text = "${if (isSelected) "▶ " else "🎵 "}${item.name}"
                setTextColor(if (isSelected) themeFocusColor else Color.WHITE)
                textSize = 13.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val tvSub = TextView(this).apply {
                text = typeTag
                setTextColor(Color.parseColor("#9AA6BC"))
                textSize = 10.5f
                setPadding(0, dp(2), 0, 0)
            }
            row.addView(tvName)
            row.addView(tvSub)

            fun styleRow(focused: Boolean) {
                row.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    if (focused) {
                        setColor(Color.argb(135, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)))
                        setStroke(themeStrokeWidth, Color.WHITE)
                    } else if (isSelected) {
                        setColor(Color.parseColor("#221E2D45"))
                        setStroke(dp(2), themeFocusColor)
                    } else {
                        setColor(Color.parseColor("#CC161A28"))
                        setStroke(dp(1), Color.parseColor("#33FFFFFF"))
                    }
                }
                tvName.setTextColor(if (focused) Color.WHITE else if (isSelected) themeFocusColor else Color.WHITE)
            }
            styleRow(false)
            row.setOnFocusChangeListener { _, hasFocus -> styleRow(hasFocus) }
            row.setOnClickListener { selectAndPlayItem(item, switchToTracks = true) }
            row.setOnLongClickListener {
                showItemOptionsDialog(item)
                true
            }
            row.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (event.repeatCount == 5) {
                            showItemOptionsDialog(item)
                            return@setOnKeyListener true
                        }
                        if (event.repeatCount == 0) return@setOnKeyListener true
                    } else if (event.action == KeyEvent.ACTION_UP) {
                        if (event.repeatCount < 5) selectAndPlayItem(item, switchToTracks = true)
                        return@setOnKeyListener true
                    }
                }
                false
            }
            listContainer.addView(row)
        }
    }

    private fun renderTracksSection() {
        val active = activeItem
        txtLeftHint.text = "İstediğiniz parçaya tıklayıp anında çalabilirsiniz. Başka liste için '📋 Listelerim' sekmesine geçin."

        if (active == null) {
            listContainer.addView(TextView(this).apply {
                text = "Önce '📋 Listelerim' sekmesinden kendi oynatma listenizi seçin veya sağ üstten ekleyin."
                setTextColor(Color.parseColor("#9BA6BA"))
                textSize = 12.5f
                setPadding(dp(8), dp(16), dp(8), dp(16))
            })
            return
        }

        addSectionSubHeader("📂 ${active.name}")

        if (isTracksLoading) {
            listContainer.addView(TextView(this).apply {
                text = "⏳ Listenin içindeki şarkılar yükleniyor..."
                setTextColor(Color.parseColor("#B8C2D4"))
                textSize = 13f
                setPadding(dp(8), dp(18), dp(8), dp(18))
            })
            return
        }

        if (currentTracks.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Bu listenin şarkı başlıkları alınamadı, ancak sağdaki oynatıcı üzerinden doğrudan çalabilirsiniz.\n\nAlttaki '⏮ Önceki' ve '⏭ Sonraki' butonlarıyla parçalar arasında geçiş yapabilirsiniz."
                setTextColor(Color.parseColor("#9BA6BA"))
                textSize = 12f
                setPadding(dp(8), dp(12), dp(8), dp(12))
            })
            return
        }

        currentTracks.forEachIndexed { idx, track ->
            val isPlayingThis = (idx == currentTrackIndex)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
            }

            val tvTitle = TextView(this).apply {
                text = "${if (isPlayingThis) "▶ " else "${idx + 1}. "}${track.title}"
                setTextColor(if (isPlayingThis) themeFocusColor else Color.WHITE)
                textSize = 12.5f
                setTypeface(null, if (isPlayingThis) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(tvTitle)

            val metaParts = listOfNotNull(
                track.author.takeIf { it.isNotBlank() },
                track.duration.takeIf { it.isNotBlank() }
            )
            if (metaParts.isNotEmpty()) {
                row.addView(TextView(this).apply {
                    text = metaParts.joinToString("  •  ")
                    setTextColor(Color.parseColor("#9AA6BC"))
                    textSize = 10.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
            }

            fun styleTrackRow(focused: Boolean) {
                row.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    if (focused) {
                        setColor(Color.argb(135, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)))
                        setStroke(themeStrokeWidth, Color.WHITE)
                    } else if (isPlayingThis) {
                        setColor(Color.parseColor("#241E2D45"))
                        setStroke(dp(2), themeFocusColor)
                    } else {
                        setColor(Color.parseColor("#CC161A28"))
                        setStroke(dp(1), Color.parseColor("#2EFFFFFF"))
                    }
                }
                tvTitle.setTextColor(if (focused) Color.WHITE else if (isPlayingThis) themeFocusColor else Color.WHITE)
            }
            styleTrackRow(false)
            row.setOnFocusChangeListener { _, hasFocus -> styleTrackRow(hasFocus) }
            row.setOnClickListener { playTrackAt(idx, showToast = false) }
            row.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    playTrackAt(idx, showToast = false)
                    true
                } else false
            }
            listContainer.addView(row)
        }
    }

    private fun createActionButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
            applyButtonStyle(this, false)
            setOnFocusChangeListener { v, hasFocus -> applyButtonStyle(v as TextView, hasFocus) }
            setOnClickListener { onClick() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick(); true
                } else false
            }
        }
    }

    private fun createControlButton(label: String, onClick: () -> Unit): TextView {
        return createActionButton(label, onClick).apply {
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6), dp(10), dp(6), dp(10))
        }
    }

    private fun applyButtonStyle(btn: TextView, focused: Boolean) {
        val isLightBtn = WallpaperThemeManager.isLightThemeActive(this)
        if (focused) {
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(themeFocusColor)
                setStroke(dp(2), if (isLightBtn) themeFocusColor else Color.WHITE)
            }
            btn.setTextColor(readableOn(themeFocusColor))
        } else {
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(if (isLightBtn) Color.WHITE else Color.parseColor("#CC181D2C"))
                setStroke(dp(1), if (isLightBtn) Color.parseColor("#330F172A") else Color.argb(120, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)))
            }
            btn.setTextColor(if (isLightBtn) Color.parseColor("#0F172A") else Color.WHITE)
        }
    }

    private fun loadSavedPlaylists() {
        userPlaylists.clear()
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString(PREFS_KEY, "") ?: ""
        if (raw.isBlank()) return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                userPlaylists.add(
                    YoutubePlaylistItem(
                        id = obj.optString("id", i.toString()),
                        name = obj.optString("name", "YouTube Listesi"),
                        rawUrl = obj.optString("rawUrl", ""),
                        playlistId = obj.optString("playlistId", ""),
                        videoId = obj.optString("videoId", "")
                    )
                )
            }
        } catch (_: Exception) {}
    }

    private fun savePlaylists() {
        val arr = JSONArray()
        userPlaylists.forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("rawUrl", item.rawUrl)
                put("playlistId", item.playlistId)
                put("videoId", item.videoId)
            })
        }
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .edit().putString(PREFS_KEY, arr.toString()).apply()
    }

    override fun onPause() {
        super.onPause()
        pauseYoutubePlaybackNow()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        WallpaperThemeManager.applyBackground(this)
        webView.onResume()
    }

    override fun onDestroy() {
        cancelPendingHealthCheck()
        panelMusicJob?.cancel()
        trackFetchJob?.cancel()
        ioScope.cancel()
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        } catch (_: Exception) {}
        super.onDestroy()
    }
}
