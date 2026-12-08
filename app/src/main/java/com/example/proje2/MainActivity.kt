package com.example.proje2

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.speech.RecognizerIntent
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import android.widget.ImageView
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import android.graphics.drawable.Drawable
import android.graphics.drawable.ColorDrawable
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

// Odaklanmayı ekranın ortasında sabit tutarak kanalları ve grupları yağ gibi akıtan LayoutManager'lar
private class CenterLinearLayoutManager(context: Context) :
    LinearLayoutManager(context, VERTICAL, false) {

    private val isLowPerfMode: Boolean =
        context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getBoolean("low_perf_mode", false)
    private val extraSpacePx: Int =
        (context.resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast(320)
    private var lastScrollUptimeMs: Long = 0L

    init {
        initialPrefetchItemCount = 16
        isItemPrefetchEnabled = true
    }

    // Hızlı basılı tutma ve açılır grup genişletmede RecyclerView tutarsızlık çökmesini engeller
    override fun supportsPredictiveItemAnimations(): Boolean = false

    override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
        extraLayoutSpace[0] = extraSpacePx
        extraLayoutSpace[1] = extraSpacePx
    }

    override fun requestChildRectangleOnScreen(
        parent: RecyclerView,
        child: View,
        rect: Rect,
        immediate: Boolean,
        focusedChildVisible: Boolean
    ): Boolean {
        val parentCenter = parent.height / 2
        val childCenter = child.top + (child.height / 2)
        val dy = childCenter - parentCenter

        if (abs(dy) <= 4) return false
        if (!parent.canScrollVertically(if (dy > 0) 1 else -1)) return false

        // Tuş basılı tutulurken (320 ms içinde art arda geçişlerde) sıfır gecikmeli anlık kaydırma
        val nowMs = android.os.SystemClock.uptimeMillis()
        val isFastNavigation = isLowPerfMode || (nowMs - lastScrollUptimeMs) < 320L
        lastScrollUptimeMs = nowMs

        if (immediate || isFastNavigation || abs(dy) > parent.height) {
            parent.scrollBy(0, dy)
        } else {
            parent.smoothScrollBy(0, dy)
        }
        return true
    }
}

// Gruplar için sade ve kararlı LayoutManager (ortada sabitleme dispatchKeyEvent ile yönetilir)
private class SmartGroupLinearLayoutManager(context: Context) :
    LinearLayoutManager(context, VERTICAL, false) {

    init {
        initialPrefetchItemCount = 12
        isItemPrefetchEnabled = true
    }

    override fun supportsPredictiveItemAnimations(): Boolean = false

    override fun requestChildRectangleOnScreen(
        parent: RecyclerView,
        child: View,
        rect: Rect,
        immediate: Boolean,
        focusedChildVisible: Boolean
    ): Boolean {
        // Odak kaydırmasını kendimiz yönettiğimiz için Android'in rastgele zıplatmasını engelle
        return false
    }
}

private class CenterGridLayoutManager(context: Context, spanCount: Int) :
    GridLayoutManager(context, spanCount) {

    private val isLowPerfMode: Boolean =
        context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getBoolean("low_perf_mode", false)
    private val extraSpacePx: Int =
        (context.resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast(320)
    private var lastScrollUptimeMs: Long = 0L

    init {
        initialPrefetchItemCount = spanCount * 4
        isItemPrefetchEnabled = true
    }

    override fun supportsPredictiveItemAnimations(): Boolean = false

    override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
        extraLayoutSpace[0] = extraSpacePx
        extraLayoutSpace[1] = extraSpacePx
    }

    override fun requestChildRectangleOnScreen(
        parent: RecyclerView,
        child: View,
        rect: Rect,
        immediate: Boolean,
        focusedChildVisible: Boolean
    ): Boolean {
        val parentCenter = parent.height / 2
        val childCenter = child.top + (child.height / 2)
        val dy = childCenter - parentCenter

        if (abs(dy) <= 4) return false
        if (!parent.canScrollVertically(if (dy > 0) 1 else -1)) return false

        val nowMs = android.os.SystemClock.uptimeMillis()
        val isFastNavigation = isLowPerfMode || (nowMs - lastScrollUptimeMs) < 320L
        lastScrollUptimeMs = nowMs

        if (immediate || isFastNavigation || abs(dy) > parent.height) {
            parent.scrollBy(0, dy)
        } else {
            parent.smoothScrollBy(0, dy)
        }
        return true
    }
}


class MainActivity : BaseActivity() {

    companion object {
        private val quickBulkUpdateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        // Sayfa geçişlerinde anında açılış için RAM önbelleği
        private val cachedPanelItems = ConcurrentHashMap<String, List<PanelItem>>()
        private val cachedCategoryChannels = ConcurrentHashMap<String, List<Channel>>()
        private val cachedDefaultCategory = ConcurrentHashMap<String, String>()
        private val cachedCategoryNames = ConcurrentHashMap<String, List<String>>()
        private val cachedFirstLiveGroup = ConcurrentHashMap<String, String>()

        fun clearMemoryCache() {
            cachedFirstLiveGroup.clear()
            cachedCategoryNames.clear()
            cachedPanelItems.clear()
            cachedCategoryChannels.clear()
            cachedDefaultCategory.clear()
        }

        private fun isTurkishPriorityText(text: String?): Boolean {
            if (text.isNullOrBlank()) return false
            val upper = text.uppercase(Locale("tr", "TR"))
            return upper.startsWith("TR") ||
                    upper.contains("TR:") ||
                    upper.contains("TR |") ||
                    upper.contains("| TR") ||
                    upper.contains("[TR]") ||
                    upper.contains("(TR)") ||
                    upper.contains("TÜRK") ||
                    upper.contains("TURK") ||
                    upper.contains("YERLİ") ||
                    upper.contains("YERLI") ||
                    upper.contains("ULUSAL")
        }
    }

    private lateinit var recyclerViewChannels: RecyclerView
    private lateinit var recyclerViewCategories: RecyclerView
    private lateinit var layoutRightPanel: LinearLayout

    private lateinit var miniPlayerView: PlayerView
    private var miniExoPlayer: ExoPlayer? = null
    private var btnMiniPlayPause: TextView? = null
    private var isMiniPausedByUser: Boolean = false
    private lateinit var txtMainTitle: TextView
    private var layoutHeaderClockWeather: LinearLayout? = null
    private var txtHeaderWeather: TextView? = null
    private var txtHeaderClockSep: TextView? = null
    private var txtHeaderClock: TextView? = null
    private var headerClockRunnable: Runnable? = null
    private var weatherFetchJob: kotlinx.coroutines.Job? = null

    private var epgContainer: LinearLayout? = null
    private var epgSideContainer: android.widget.FrameLayout? = null
    private var txtSideStatus: TextView? = null
    private var txtSideQuality: TextView? = null
    private var btnSideFavorite: TextView? = null
    private var btnSideMute: TextView? = null
    private var btnSidePlayPause: TextView? = null
    private var btnSideKids: TextView? = null
    private var sideTickRunnable: Runnable? = null
    private var sideBufferingSinceMs: Long = 0L
    private var txtEpgNow: TextView? = null
    private var epgNowProgress: ProgressBar? = null
    private val txtEpgNextList = mutableListOf<TextView>()

    private val panelItems = mutableListOf<PanelItem>()
    private lateinit var panelAdapter: PanelAdapter
    private var currentPlaylistId: Long = -1L
    private var currentContentType: ContentType = ContentType.LIVE
    private var currentFocusedChannel: Channel? = null
    private var currentSelectedCategory: String? = null
    private val expandedHeadersMap = mutableMapOf<Long, Boolean>()

    private var rawLoadedChannels: List<Channel> = listOf()
    private var currentLoadedChannels: List<Channel> = listOf()
    private var lastFocusedCategoryPosition: Int = -1
    private var hasAppliedInitialVodFocus: Boolean = false
    private var hasTriggeredInitialLoad: Boolean = false
    private var returningFromPlayerUrl: String? = null
    private var lastFocusedHeaderPlaylistId: Long = -1L
    private var isOpeningPlayer: Boolean = false

    private var currentMiniStreamUrl: String = ""
    private var cachedMainPlaylistUrl: String = ""
    private val playlistUrlById = ConcurrentHashMap<Long, String>()
    private val mainEpgClient = XtreamApiClient()

    private fun makeBoldPrefixText(boldPart: String, normalPart: String): CharSequence {
        val ssb = SpannableStringBuilder(boldPart)
        ssb.setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, boldPart.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        ssb.append(" ").append(normalPart)
        return ssb
    }
    private val miniPlayerHandler = Handler(Looper.getMainLooper())
    private var miniReconnectRunnable: Runnable? = null
    private var miniStallCheckRunnable: Runnable? = null
    private var miniPreviewRunnable: Runnable? = null
    private var lastObservedPositionMs: Long = -1L
    private var stallTicks: Int = 0
    private val activityIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var epgFetchJob: kotlinx.coroutines.Job? = null

    private fun applyThemedDialogBg(view: View) {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val focusColor = try { Color.parseColor(getThemeFocusColor()) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        val strokeW = when (getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E"))
            setStroke(strokeW, focusColor)
        }
    }

    private fun dialogPrimaryTxt(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#0F172A") else Color.WHITE

    private fun dialogSubTxt(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#334155") else Color.LTGRAY

    private fun dialogMutedTxt(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.parseColor("#475569") else Color.parseColor("#B0BAC9")

    private fun dialogInputBg(): Int =
        if (WallpaperThemeManager.isLightThemeActive(this)) Color.WHITE else Color.parseColor("#1E1E2F")
    private var miniStreamResolveJob: kotlinx.coroutines.Job? = null
    private var dataLoadJob: kotlinx.coroutines.Job? = null
    private var categoryLoadJob: kotlinx.coroutines.Job? = null
    private var progressiveRenderJob: kotlinx.coroutines.Job? = null

    // Genişleyen sol dikey menü (TiviMate tarzı)
    private var sidebarContainer: LinearLayout? = null
    private var isSidebarExpanded: Boolean = false
    private var allowSidebarExpandByUser: Boolean = false
    private var sidebarWidthAnimator: ValueAnimator? = null
    private val sidebarLabelViews = mutableListOf<TextView>()
    private var sidebarKidsRowView: LinearLayout? = null
    private var sidebarKidsIconView: ImageView? = null
    private var sidebarKidsLabelView: TextView? = null
    private var sidebarKidsRestyle: (() -> Unit)? = null
    private var activeVoiceSearchInput: EditText? = null

    private var activeVoiceSearchDialog: AlertDialog? = null
    private val numZapBuffer = StringBuilder()
    private var numZapOverlay: TextView? = null
    private var numZapCommitRunnable: Runnable? = null

    private fun handleMainNumericZapDigit(digit: Int) {
        if (currentContentType != ContentType.LIVE || currentLoadedChannels.isEmpty()) return
        if (numZapBuffer.length >= 4) numZapBuffer.clear()
        numZapBuffer.append(digit)
        val num = numZapBuffer.toString().toIntOrNull() ?: return
        val preview = currentLoadedChannels.getOrNull(num - 1)?.let { TitleCleaner.clean(this, it.title) } ?: "Bulunamadı"
        val root = findViewById<ViewGroup>(android.R.id.content) ?: return
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(this)
        val overlay = numZapOverlay ?: TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 22f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dpToPx(16), dpToPx(8), dpToPx(16), dpToPx(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(14).toFloat()
                setColor(Color.parseColor("#E60D111C"))
                setStroke(dpToPx(2), focusColor)
            }
            elevation = dpToPx(40).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dpToPx(18)
                marginEnd = dpToPx(24)
            }
            root.addView(this)
            numZapOverlay = this
        }
        overlay.visibility = View.VISIBLE
        overlay.text = "📺 $numZapBuffer  •  $preview"

        numZapCommitRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        numZapCommitRunnable = Runnable { commitMainNumericZap() }
        miniPlayerHandler.postDelayed(numZapCommitRunnable!!, 1300L)
    }

    private fun commitMainNumericZap() {
        numZapCommitRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        numZapCommitRunnable = null
        val typed = numZapBuffer.toString()
        numZapBuffer.clear()
        numZapOverlay?.visibility = View.GONE
        val num = typed.toIntOrNull() ?: return
        val targetIdx = num - 1
        if (targetIdx in currentLoadedChannels.indices) {
            val ch = currentLoadedChannels[targetIdx]
            recyclerViewChannels.scrollToPosition(targetIdx)
            recyclerViewChannels.post {
                recyclerViewChannels.findViewHolderForAdapterPosition(targetIdx)?.itemView?.requestFocus()
            }
            updateRightPanelPreview(ch)
        } else {
            Toast.makeText(this, "⚠️ $num numaralı kanal bulunamadı (1 – ${currentLoadedChannels.size})", Toast.LENGTH_SHORT).show()
        }
    }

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
                stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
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
                Toast.makeText(this, "🎙️ Bu cihazda sesli arama servisi (Google Asistan) bulunamadı. QR ile telefondan arayabilirsiniz.", Toast.LENGTH_LONG).show()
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
        val prompt = "Kanal, film veya dizi adını söyleyin..."
        pendingVoicePrompt = prompt
        if (VoiceCommandHelper.hasAudioPermission(this)) {
            VoiceCommandHelper.showInAppVoiceDialog(
                activity = this,
                promptText = prompt,
                onSpokenResult = { handleSpokenText(it) },
                onFallbackSystemIntent = { launchSystemVoiceIntent(prompt) }
            )
        } else {
            audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    private val imdbRegex = Regex("""\b([0-9]\.[0-9])\b""")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        WallpaperThemeManager.applyBackground(this)
        enforceNormalColorAndBrightness()

        layoutRightPanel = findViewById(R.id.layoutRightPanel)
        layoutRightPanel.alpha = 1.0f
        layoutRightPanel.orientation = LinearLayout.VERTICAL

        try { startService(Intent(this, TransferBackgroundService::class.java)) } catch (e: Exception) {}

        recyclerViewChannels = findViewById(R.id.recyclerViewChannels)
        recyclerViewCategories = findViewById(R.id.recyclerViewCategories)
        recyclerViewChannels.setHasFixedSize(true)
        recyclerViewChannels.setItemViewCacheSize(40)
        recyclerViewChannels.itemAnimator = null
        recyclerViewCategories.setHasFixedSize(true)
        recyclerViewCategories.setItemViewCacheSize(30)
        recyclerViewCategories.itemAnimator = null
        recyclerViewChannels.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        recyclerViewCategories.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS

        miniPlayerView = findViewById(R.id.miniPlayerView)
        txtMainTitle = findViewById(R.id.txtPageTitle) ?: findViewById(R.id.txtSelectedChannelName)

        currentContentType = try { ContentType.valueOf(intent.getStringExtra("SELECTED_TYPE") ?: "LIVE") } catch (e: Exception) { ContentType.LIVE }
        val dmMain = resources.displayMetrics
        val isCompactPhone = dmMain.heightPixels > dmMain.widthPixels || (dmMain.widthPixels / dmMain.density) < 600f
        txtMainTitle.text = when (currentContentType) { ContentType.LIVE -> "Canlı TV"; ContentType.MOVIE -> "Filmler (VOD)"; else -> "Diziler" }
        txtMainTitle.textSize = if (isCompactPhone) 16.5f else 21f
        txtMainTitle.setTextColor(WallpaperThemeManager.getPrimaryTextColor(this))
        setupExpandableVerticalSidebar()

        val catParent = recyclerViewCategories.parent as LinearLayout
        val catParams = catParent.layoutParams as LinearLayout.LayoutParams
        val channelParent = recyclerViewChannels.parent as LinearLayout
        val channelParams = channelParent.layoutParams as LinearLayout.LayoutParams
        applyColumnFrameBackground(catParent)
        applyColumnFrameBackground(channelParent)
        applyColumnFrameBackground(layoutRightPanel)

        val btnSortContent = findViewById<ImageButton>(R.id.btnSortContent)

        if (currentContentType == ContentType.LIVE) {
            // Canlı TV'de EPG butonu zaten Mini Player altında olduğu için üst çubuk sadeleştirildi
            btnSortContent?.visibility = View.GONE
            catParams.weight = 0.9f; channelParams.weight = 1.0f
            catParent.layoutParams = catParams; channelParent.layoutParams = channelParams
            recyclerViewChannels.layoutManager = CenterLinearLayoutManager(this)
            layoutRightPanel.visibility = View.VISIBLE
            setupMiniPlayer()
            setupEpgBox()
        } else {
            btnSortContent?.visibility = View.VISIBLE
            btnSortContent?.setImageResource(android.R.drawable.ic_menu_sort_by_size)
            btnSortContent?.let { setupHeaderActionButton(it) { showSortDialog() } }
            catParams.weight = 0.55f; channelParams.weight = 1.45f
            catParent.layoutParams = catParams; channelParent.layoutParams = channelParams
            val columnCount = when (prefs.getInt("vod_grid_columns", 1)) { 0 -> 4; 1 -> 5; 2 -> 6; else -> 5 }
            recyclerViewChannels.layoutManager = CenterGridLayoutManager(this, columnCount)
            layoutRightPanel.visibility = View.GONE
        }

        recyclerViewCategories.layoutManager = SmartGroupLinearLayoutManager(this)
        val intentPlId = intent.getLongExtra("PLAYLIST_ID", -1L)
        val savedActivePlId = prefs.getLong("last_active_playlist_id", -1L)
        currentPlaylistId = if (intentPlId > 0L) intentPlId else savedActivePlId
        if (currentPlaylistId > 0L) {
            prefs.edit().putLong("last_active_playlist_id", currentPlaylistId).apply()
        }

        // Panel Ekle ve Ayarlar sol dikey menüde yer aldığı için sağ üst çubuk sade tutuldu
        findViewById<ImageButton>(R.id.btnAddPlaylistHeader)?.visibility = View.GONE
        findViewById<ImageButton>(R.id.btnSettings)?.visibility = View.GONE
        findViewById<ImageButton>(R.id.btnSearch)?.let { setupHeaderActionButton(it) { showSearchDialog() } }

        setupHeaderClockAndWeather()
        if (isCompactPhone) {
            // Telefon ekranında başlık satırını kompakt tutarak liste ve içerik alanını yukarı taşır
            txtHeaderWeather?.textSize = 11f
            txtHeaderClockSep?.textSize = 11f
            txtHeaderClock?.textSize = 11.5f
            layoutHeaderClockWeather?.let { badge ->
                badge.layoutParams = (badge.layoutParams as? LinearLayout.LayoutParams)?.apply {
                    height = dpToPx(28)
                    marginEnd = dpToPx(4)
                }
                badge.setPadding(dpToPx(7), 0, dpToPx(7), 0)
            }
            findViewById<View>(R.id.layoutTopHeaderBar)?.let { topBar ->
                topBar.minimumHeight = dpToPx(28)
                topBar.layoutParams = (topBar.layoutParams as? LinearLayout.LayoutParams)?.apply {
                    bottomMargin = dpToPx(2)
                }
            }
            if (currentContentType == ContentType.LIVE) {
                catParams.weight = 0.72f
                channelParams.weight = 1.18f
                catParent.layoutParams = catParams
                channelParent.layoutParams = channelParams
            }
        }

        setupPanelAdapter()

        // Önbellekte veri varsa aktivite açıldığı an 0 ms'de ekrana bas
        applyCachedSnapshotImmediately()
        hasTriggeredInitialLoad = true
        loadData()
    }

    private fun getPanelCacheKey(): String {
        val kidsActive = DashboardActivity.isKidsModeEnabled(this)
        return "${currentContentType.name}_${currentPlaylistId}_$kidsActive"
    }

    private fun getCategoryCacheKey(playlistId: Long, categoryName: String): String {
        val kidsActive = DashboardActivity.isKidsModeEnabled(this)
        return "${currentContentType.name}_${playlistId}_${categoryName}_$kidsActive"
    }

    private fun applyCachedSnapshotImmediately() {
        val panelKey = getPanelCacheKey()
        val cachedPanels = cachedPanelItems[panelKey]
        if (!cachedPanels.isNullOrEmpty()) {
            panelItems.clear()
            panelItems.addAll(cachedPanels)
            panelAdapter.notifyDataSetChanged()

            val defaultCat = currentSelectedCategory ?: cachedDefaultCategory[panelKey]
            if (defaultCat != null) {
                currentSelectedCategory = defaultCat
                val firstPlId = if (currentPlaylistId > 0L) currentPlaylistId
                else (cachedPanels.firstOrNull { it is PanelItem.Header } as? PanelItem.Header)?.playlistId ?: -1L
                if (firstPlId > 0L) {
                    val cachedCh = cachedCategoryChannels[getCategoryCacheKey(firstPlId, defaultCat)]
                    if (!cachedCh.isNullOrEmpty()) {
                        applyChannelAdapterFast(cachedCh, cachedCh)
                    }
                }
            }
        }
    }

    private fun buildMiniMediaItem(url: String): MediaItem {
        val builder = MediaItem.Builder().setUri(Uri.parse(url))
        if (url.contains(".m3u8", ignoreCase = true) || url.contains("m3u8", ignoreCase = true)) {
            builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        return builder.build()
    }

    @OptIn(UnstableApi::class)
    private fun createMiniMediaSource(url: String): MediaSource {
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setKeepPostFor302Redirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)

        if (cachedMainPlaylistUrl.startsWith("stalker://", ignoreCase = true)) {
            val stalkerHeaders = StalkerApiClient().getPlaybackHeaders(cachedMainPlaylistUrl)
            httpDataSourceFactory.setDefaultRequestProperties(stalkerHeaders)
            stalkerHeaders["User-Agent"]?.let { httpDataSourceFactory.setUserAgent(it) }
        }

        return DefaultMediaSourceFactory(httpDataSourceFactory).createMediaSource(buildMiniMediaItem(url))
    }

    private fun prepareMiniStreamUrl(rawUrl: String, onResolved: (String) -> Unit) {
        miniStreamResolveJob?.cancel()
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            onResolved("")
            return
        }

        val needsStalkerResolve = cachedMainPlaylistUrl.startsWith("stalker://", ignoreCase = true) ||
                trimmed.contains("||STALKER_ID=") ||
                trimmed.startsWith("ffrt", ignoreCase = true) ||
                trimmed.startsWith("ffmpeg", ignoreCase = true) ||
                !trimmed.startsWith("http", ignoreCase = true)

        if (!needsStalkerResolve) {
            onResolved(trimmed)
            return
        }

        miniStreamResolveJob = activityIoScope.launch {
            if (cachedMainPlaylistUrl.isBlank() && currentPlaylistId > 0L) {
                cachedMainPlaylistUrl = DatabaseHelper.getInstance(this@MainActivity)
                    .getAllPlaylists()
                    .firstOrNull { it.id == currentPlaylistId }?.urlOrPath ?: ""
            }
            val resolved = StalkerApiClient().resolvePlayableUrl(cachedMainPlaylistUrl, trimmed, ContentType.LIVE)
            val finalUrl = resolved.ifBlank { trimmed }
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed || currentMiniStreamUrl != trimmed) return@withContext
                onResolved(finalUrl)
            }
        }
    }

    private fun stopMiniPlayerCompletely(clearSurface: Boolean = true, releasePlayer: Boolean = false) {
        stopMiniStallMonitor()
        miniPreviewRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        miniPreviewRunnable = null
        miniReconnectRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        miniReconnectRunnable = null
        miniStreamResolveJob?.cancel()
        miniStreamResolveJob = null
        epgFetchJob?.cancel()
        epgFetchJob = null
        miniExoPlayer?.let { player ->
            try {
                player.volume = 0f
                player.playWhenReady = false
                player.stop()
                player.clearMediaItems()
                if (releasePlayer) {
                    player.release()
                }
            } catch (_: Exception) {}
        }
        if (releasePlayer) {
            miniExoPlayer = null
        }
        if (clearSurface) {
            try {
                miniPlayerView.player = null
            } catch (_: Exception) {}
        }
        updateMiniPlayPauseButtonState()
    }

    private fun startActivityWithFade(intent: Intent) {
        stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
        startActivity(intent)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun openEpgGuide() {
        startActivityWithFade(Intent(this, EpgGuideActivity::class.java).apply {
            putExtra("PLAYLIST_ID", currentPlaylistId)
            putExtra("GROUP_NAME", currentSelectedCategory ?: "Tüm Kanallar")
        })
    }

    private fun showMyListDialog() {
        stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
        val kidsActive = DashboardActivity.isKidsModeEnabled(this)
        CustomFolderManager.showMyListAndFoldersDialog(
            context = this,
            kidsActive = kidsActive,
            activePlaylistId = currentPlaylistId
        ) { item, plId ->
            val targetPlId = if (plId > 0L) plId else currentPlaylistId
            when (item.contentType) {
                ContentType.SERIES -> {
                    startActivityWithFade(Intent(this@MainActivity, SeriesDetailActivity::class.java).apply {
                        putExtra("SERIES_NAME", item.title)
                        putExtra("SERIES_ID", item.streamUrl?.substringAfterLast("/") ?: "")
                        putExtra("PLAYLIST_ID", targetPlId)
                    })
                }
                ContentType.MOVIE -> {
                    startActivityWithFade(Intent(this@MainActivity, PlayerActivity::class.java).apply {
                        putExtra("url", item.streamUrl)
                        putExtra("VIDEO_ID", item.title)
                        putExtra("PLAYLIST_ID", targetPlId)
                        putExtra("GROUP_NAME", item.groupTitle ?: "Listem")
                        putExtra("CONTENT_TYPE", "MOVIE")
                    })
                }
                ContentType.LIVE -> {
                    startActivityWithFade(Intent(this@MainActivity, PlayerActivity::class.java).apply {
                        putExtra("url", item.streamUrl)
                        putExtra("VIDEO_ID", item.title)
                        putExtra("PLAYLIST_ID", targetPlId)
                        putExtra("GROUP_NAME", item.groupTitle ?: "Listem")
                        putExtra("CONTENT_TYPE", "LIVE")
                    })
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (currentContentType == ContentType.LIVE && (activeVoiceSearchDialog == null || activeVoiceSearchDialog?.isShowing != true)) {
                val digit = when (event.keyCode) {
                    KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> 0
                    KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> 1
                    KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> 2
                    KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> 3
                    KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> 4
                    KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> 5
                    KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> 6
                    KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> 7
                    KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> 8
                    KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> 9
                    else -> -1
                }
                if (digit in 0..9) {
                    if (event.repeatCount == 0) handleMainNumericZapDigit(digit)
                    return true
                }
                if (numZapBuffer.isNotEmpty() && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)) {
                    commitMainNumericZap()
                    return true
                }
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
                return super.dispatchKeyEvent(event)
            }

            val focusedView = currentFocus
            val sideBar = sidebarContainer
            if (focusedView != null && sideBar != null && isDescendantOf(focusedView, sideBar)) {
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || event.keyCode == KeyEvent.KEYCODE_BACK) {
                    allowSidebarExpandByUser = false
                    setSidebarExpanded(false)
                    if (focusActiveCategory()) return true
                }
            } else if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && focusedView != null && isDescendantOf(focusedView, recyclerViewCategories)) {
                // Basılı tutarken yanlışlıkla sol menüye kaçmasın; sadece tek basışta açılmasına izin ver
                if (event.repeatCount > 0) return true
                allowSidebarExpandByUser = true
            }
            // Gruplar listesinde (recyclerViewCategories) yukarı/aşağı tuşlarını kesin ve akıcı ortada sabitle
            if ((event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode == KeyEvent.KEYCODE_DPAD_UP) &&
                focusedView != null && isDescendantOf(focusedView, recyclerViewCategories)) {
                val total = recyclerViewCategories.adapter?.itemCount ?: 0
                val curPos = recyclerViewCategories.findContainingViewHolder(focusedView)?.bindingAdapterPosition
                    ?: RecyclerView.NO_POSITION
                if (curPos != RecyclerView.NO_POSITION && total > 0) {
                    val delta = if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1
                    val nextPos = (curPos + delta).coerceIn(0, total - 1)
                    if (nextPos != curPos) {
                        lastFocusedCategoryPosition = nextPos
                        val lm = recyclerViewCategories.layoutManager as? LinearLayoutManager
                        val itemH = focusedView.height.takeIf { it > 0 } ?: dpToPx(46)
                        val centerOffset = ((recyclerViewCategories.height - itemH) / 2).coerceAtLeast(0)
                        lm?.scrollToPositionWithOffset(nextPos, centerOffset)
                            ?: recyclerViewCategories.scrollToPosition(nextPos)

                        val existingTarget = recyclerViewCategories.findViewHolderForAdapterPosition(nextPos)?.itemView
                        if (existingTarget != null) {
                            existingTarget.requestFocus()
                        } else {
                            recyclerViewCategories.post {
                                recyclerViewCategories.findViewHolderForAdapterPosition(nextPos)?.itemView?.requestFocus()
                            }
                        }
                    }
                    return true
                }
            }

            // Yön tuşu basılı tutulurken liste/grup sonuna gelince odak diğer butonlara kaçmasın
            if ((event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode == KeyEvent.KEYCODE_DPAD_UP) &&
                event.repeatCount > 0 && focusedView != null) {
                val listView = when {
                    isDescendantOf(focusedView, recyclerViewChannels) -> recyclerViewChannels
                    isDescendantOf(focusedView, recyclerViewCategories) -> recyclerViewCategories
                    else -> null
                }
                if (listView != null) {
                    val pos = listView.findContainingViewHolder(focusedView)?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
                    val total = listView.adapter?.itemCount ?: 0
                    val span = (listView.layoutManager as? GridLayoutManager)?.spanCount ?: 1
                    if (pos != RecyclerView.NO_POSITION && total > 0) {
                        val atEnd = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && pos + span >= total
                        val atStart = event.keyCode == KeyEvent.KEYCODE_DPAD_UP && pos < span
                        if (atEnd || atStart) return true
                    }
                }
            }
            if (focusedView != null && isDescendantOf(focusedView, recyclerViewChannels)) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        val lm = recyclerViewChannels.layoutManager
                        val shouldReturnToCategory = if (lm is GridLayoutManager) {
                            val holder = recyclerViewChannels.findContainingViewHolder(focusedView)
                            val pos = holder?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
                            pos != RecyclerView.NO_POSITION && pos % lm.spanCount == 0
                        } else {
                            true
                        }
                        if (shouldReturnToCategory) {
                            // Sol tuş basılı tutulurken afişlerin sol kenarında dur; sadece tek basışta gruba geç
                            if (event.repeatCount > 0) return true
                            if (focusActiveCategory()) return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val lm = recyclerViewChannels.layoutManager
                        if (lm is GridLayoutManager && event.repeatCount > 0) {
                            val pos = recyclerViewChannels.findContainingViewHolder(focusedView)?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
                            val total = recyclerViewChannels.adapter?.itemCount ?: 0
                            if (pos != RecyclerView.NO_POSITION && ((pos + 1) % lm.spanCount == 0 || pos == total - 1)) {
                                return true
                            }
                        }
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        if (focusActiveCategory()) {
                            return true
                        }
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isDescendantOf(child: View?, parent: View): Boolean {
        var current = child
        while (current != null) {
            if (current == parent) return true
            current = current.parent as? View
        }
        return false
    }

    private fun focusActiveCategory(): Boolean {
        if (panelItems.isEmpty()) return false

        var targetPos = lastFocusedCategoryPosition
        if (targetPos !in panelItems.indices) {
            targetPos = panelItems.indexOfFirst { item ->
                item is PanelItem.Header && item.playlistId == currentPlaylistId
            }
        }
        if (targetPos !in panelItems.indices) {
            targetPos = 0
        }

        lastFocusedCategoryPosition = targetPos
        val centerOffset = (recyclerViewCategories.height / 2 - dpToPx(24)).coerceAtLeast(0)
        (recyclerViewCategories.layoutManager as? LinearLayoutManager)
            ?.scrollToPositionWithOffset(targetPos, centerOffset)
            ?: recyclerViewCategories.scrollToPosition(targetPos)

        val existingView = recyclerViewCategories.layoutManager?.findViewByPosition(targetPos)
        if (existingView != null) {
            existingView.requestFocus()
        } else {
            recyclerViewCategories.post {
                recyclerViewCategories.layoutManager?.findViewByPosition(targetPos)?.requestFocus()
                    ?: recyclerViewCategories.requestFocus()
            }
        }
        return true
    }

    private fun showSortDialog() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val currentSortMode = prefs.getInt("vod_sort_mode", 0)
        val sortOptions = arrayOf(
            "Varsayılan (Sunucu Sırası)",
            "Yeniden Eskiye",
            "Eskiden Yeniye",
            "A'dan Z'ye",
            "Z'den A'ya",
            "IMDb Puanına Göre (Yüksekten Düşüğe)",
            "Yıla Göre (Yeni → Eski)",
            "Yıla Göre (Eski → Yeni)"
        )

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 40, 40, 40)
        }

        val txtTitle = TextView(this).apply {
            text = "↕️ Sıralama Düzeni"
            setTextColor(Color.parseColor(getThemeFocusColor()))
            textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 24)
        }
        container.addView(txtTitle)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dpToPx(10), dpToPx(6), dpToPx(10), dpToPx(6))
        }
        scrollView.clipChildren = true
        scrollView.clipToPadding = true
        container.clipChildren = false
        container.clipToPadding = false

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))

        sortOptions.forEachIndexed { index, optionText ->
            val btnOption = TextView(this).apply {
                text = if (index == currentSortMode) "✅ $optionText" else "      $optionText"
                textSize = 15f
                setPadding(24, 24, 24, 24)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 12
                }
            }
            setupSidebarButton(btnOption) {
                prefs.edit().putInt("vod_sort_mode", index).apply()
                clearMemoryCache()
                Toast.makeText(this, "Sıralama: $optionText", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                activityIoScope.launch {
                    val sorted = sortChannelsInBackground(rawLoadedChannels)
                    withContext(Dispatchers.Main) {
                        applyChannelAdapterFast(rawLoadedChannels, sorted)
                        recyclerViewChannels.scrollToPosition(0)
                    }
                }
            }
            listContainer.addView(btnOption)
        }

        scrollView.addView(listContainer)
        container.addView(scrollView)
        dialog.show()
    }

    // Başlıktan yapım yılını bulur: önce "(2021)" biçimi, yoksa 1930 ile gelecek yıl arasındaki son dört haneli sayı
    private fun extractYear(title: String): Int {
        val maxYear = Calendar.getInstance().get(Calendar.YEAR) + 1
        Regex("""\(((?:19|20)\d{2})\)""").findAll(title).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let {
            if (it in 1930..maxYear) return it
        }
        return Regex("""(?<!\d)((?:19|20)\d{2})(?!\d)""").findAll(title)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .lastOrNull { it in 1930..maxYear } ?: 0
    }

    private fun extractImdbRating(title: String): Double {
        val match = imdbRegex.find(title)
        return match?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
    }

    private fun updateMiniPlayPauseButtonState() {
        val paused = isMiniPausedByUser || (miniExoPlayer?.isPlaying != true)
        btnMiniPlayPause?.text = if (paused) "▶" else "⏸"
        btnSidePlayPause?.text = if (paused) "▶ Devam Et" else "⏸ Duraklat"
    }

    @OptIn(UnstableApi::class)
    private fun toggleMiniPlayerPause() {
        if (miniExoPlayer == null && currentContentType == ContentType.LIVE) {
            setupMiniPlayer()
        }
        val player = miniExoPlayer ?: return
        if (isMiniPausedByUser || !player.isPlaying) {
            isMiniPausedByUser = false
            player.volume = miniPreviewVolume()
            player.playWhenReady = true
            if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) {
                if (currentMiniStreamUrl.isNotEmpty()) {
                    prepareMiniStreamUrl(currentMiniStreamUrl) { resolvedUrl ->
                        if (resolvedUrl.isNotBlank() && miniExoPlayer === player && !isMiniPausedByUser) {
                            player.setMediaSource(createMiniMediaSource(resolvedUrl))
                            player.prepare()
                            player.playWhenReady = true
                        }
                    }
                }
            } else {
                player.play()
            }
            startMiniStallMonitor()
            btnMiniPlayPause?.text = "⏸"
        } else {
            isMiniPausedByUser = true
            stopMiniStallMonitor()
            miniReconnectRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
            player.volume = 0f
            player.pause()
            player.playWhenReady = false
            btnMiniPlayPause?.text = "▶"
        }
    }

    private fun startMiniStallMonitor() {
        stopMiniStallMonitor()
        lastObservedPositionMs = miniExoPlayer?.currentPosition ?: -1L
        stallTicks = 0
        miniStallCheckRunnable = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed || isMiniPausedByUser || currentContentType != ContentType.LIVE) return
                val p = miniExoPlayer
                if (p != null && currentMiniStreamUrl.isNotEmpty()) {
                    val curPos = p.currentPosition
                    if (p.playbackState == Player.STATE_READY) {
                        if (p.playWhenReady && curPos == lastObservedPositionMs) {
                            stallTicks++
                            if (stallTicks >= 3) {
                                stallTicks = 0
                                refreshMiniStreamNow()
                            }
                        } else {
                            stallTicks = 0
                            lastObservedPositionMs = curPos
                        }
                    } else if (p.playbackState == Player.STATE_BUFFERING && p.playWhenReady) {
                        stallTicks++
                        if (stallTicks >= 5) {
                            stallTicks = 0
                            refreshMiniStreamNow()
                        }
                    }
                }
                miniPlayerHandler.postDelayed(this, 1500)
            }
        }
        miniPlayerHandler.postDelayed(miniStallCheckRunnable!!, 2500)
    }

    private fun stopMiniStallMonitor() {
        miniStallCheckRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        miniStallCheckRunnable = null
        stallTicks = 0
    }

    @OptIn(UnstableApi::class)
    private fun refreshMiniStreamNow() {
        if (isMiniPausedByUser || currentMiniStreamUrl.isEmpty() || isFinishing || isDestroyed) return
        if (miniExoPlayer == null && currentContentType == ContentType.LIVE) {
            setupMiniPlayer()
        }
        val player = miniExoPlayer ?: return
        prepareMiniStreamUrl(currentMiniStreamUrl) { resolvedUrl ->
            if (resolvedUrl.isBlank() || miniExoPlayer !== player || isMiniPausedByUser) return@prepareMiniStreamUrl
            player.stop()
            player.clearMediaItems()
            player.setMediaSource(createMiniMediaSource(resolvedUrl))
            player.prepare()
            player.volume = miniPreviewVolume()
            player.playWhenReady = true
            lastObservedPositionMs = -1L
        }
    }

    private fun attachMiniPlayPauseControl(focusColor: Int) {
        if (btnMiniPlayPause != null) return
        val parent = miniPlayerView.parent as? ViewGroup ?: return
        val idx = parent.indexOfChild(miniPlayerView)
        if (idx < 0) return

        val wrapper = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (185 * resources.displayMetrics.density).toInt()
            )
            setBackgroundColor(Color.parseColor("#000000"))
            clipToOutline = false
        }

        parent.removeView(miniPlayerView)
        miniPlayerView.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        wrapper.addView(miniPlayerView)

        val btn = TextView(this).apply {
            text = "⏸"
            textSize = 14f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            val sizePx = (34 * resources.displayMetrics.density).toInt()
            layoutParams = FrameLayout.LayoutParams(sizePx, sizePx, Gravity.TOP or Gravity.END).apply {
                val m = (6 * resources.displayMetrics.density).toInt()
                setMargins(m, m, m, m)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f
                setColor(Color.parseColor("#B8101018"))
                setStroke(2, focusColor)
            }
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.scaleX = 1.12f
                    v.scaleY = 1.12f
                    v.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 18f
                        setColor(focusColor)
                        setStroke(2, Color.WHITE)
                    }
                    (v as TextView).setTextColor(Color.parseColor("#101018"))
                } else {
                    v.scaleX = 1.0f
                    v.scaleY = 1.0f
                    v.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 18f
                        setColor(Color.parseColor("#B8101018"))
                        setStroke(2, focusColor)
                    }
                    (v as TextView).setTextColor(Color.WHITE)
                }
            }
            setOnClickListener { toggleMiniPlayerPause() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    toggleMiniPlayerPause()
                    true
                } else false
            }
        }

        wrapper.addView(btn)
        parent.addView(wrapper, idx)
        btnMiniPlayPause = btn
    }

    // Android TV'de SurfaceView/HDR renk uzayı kaymasından doğan aşırı beyazlık ve sarı tonu engeller (PlayerActivity ile birebir)
    private fun enforceNormalColorAndBrightness() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
            }
            val lp = window.attributes
            if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = lp
            }
        } catch (_: Exception) {}
    }

    @OptIn(UnstableApi::class)
    private fun setupMiniPlayer() {
        enforceNormalColorAndBrightness()
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        if (miniExoPlayer == null) {
            miniPlayerView.setBackgroundColor(Color.parseColor("#000000"))
            miniPlayerView.setShutterBackgroundColor(Color.parseColor("#000000"))
            miniPlayerView.clipToOutline = false
            miniPlayerView.alpha = 1.0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try { miniPlayerView.setRenderEffect(null) } catch (_: Exception) {}
            }
            miniPlayerView.setLayerType(View.LAYER_TYPE_NONE, null)
            miniPlayerView.setPadding(0, 0, 0, 0)

            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    15000,
                    40000,
                    1000,
                    2500
                )
                .setBackBuffer(15000, true)
                .build()

            val hwAccelMode = prefs.getInt("player_hw_acceleration", 0)
            val renderersFactory = DefaultRenderersFactory(this)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(
                    when (hwAccelMode) {
                        1 -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                        2 -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                        else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                    }
                )

            miniExoPlayer = ExoPlayer.Builder(this, renderersFactory)
                .setLoadControl(loadControl)
                .setReleaseTimeoutMs(120)
                .setDetachSurfaceTimeoutMs(300)
                .setHandleAudioBecomingNoisy(true)
                .build().apply {
                    playWhenReady = !isMiniPausedByUser
                    volume = if (isMiniPausedByUser) 0f else miniPreviewVolume()
                    addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            updateMiniPlayPauseButtonState()
                            if (isPlaying) {
                                stallTicks = 0
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            if (!isMiniPausedByUser) {
                                scheduleMiniPlayerReconnect()
                            }
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            updateMiniPlayPauseButtonState()
                            if (playbackState == Player.STATE_ENDED && currentMiniStreamUrl.isNotEmpty() && !isMiniPausedByUser) {
                                scheduleMiniPlayerReconnect()
                            }
                        }
                    })
                }
            miniPlayerView.player = miniExoPlayer
            miniPlayerView.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
            miniPlayerView.useController = false

            attachMiniPlayPauseControl(focusColor)

            val targetContainer = (btnMiniPlayPause?.parent as? View) ?: miniPlayerView
            targetContainer.post {
                val width = targetContainer.width
                val parentHeight = layoutRightPanel.height
                if (width > 0) {
                    val rectangularHeight = (width * 9) / 16
                    val maxAllowedHeight = if (parentHeight > 0) (parentHeight * 0.52f).toInt() else rectangularHeight
                    val desiredHeight = minOf(rectangularHeight, maxAllowedHeight).coerceAtLeast((150 * resources.displayMetrics.density).toInt())
                    val lp = targetContainer.layoutParams
                    lp.height = desiredHeight
                    targetContainer.layoutParams = lp
                    targetContainer.requestLayout()
                }
            }
        }
    }

    private fun scheduleMiniPlayerReconnect() {
        if (isMiniPausedByUser) return
        miniReconnectRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        if (currentMiniStreamUrl.isEmpty() || isFinishing || isDestroyed) return

        miniReconnectRunnable = Runnable {
            if (!isFinishing && !isDestroyed && !isMiniPausedByUser && currentMiniStreamUrl.isNotEmpty()) {
                refreshMiniStreamNow()
            }
        }
        miniPlayerHandler.postDelayed(miniReconnectRunnable!!, 1200)
    }

    private fun parseTimeToMinutes(hhmm: String): Int? {
        val parts = hhmm.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return h * 60 + m
    }

    private fun calculateEpgProgress(startTime: String, endTime: String): Int {
        val startMin = parseTimeToMinutes(startTime) ?: return 0
        var endMin = parseTimeToMinutes(endTime) ?: return 0
        val cal = Calendar.getInstance()
        var nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        if (endMin < startMin) {
            endMin += 24 * 60
            if (nowMin < startMin) nowMin += 24 * 60
        }
        val total = endMin - startMin
        if (total <= 0) return 0
        val elapsed = nowMin - startMin
        return ((elapsed.toFloat() / total.toFloat()) * 100f).toInt().coerceIn(0, 100)
    }

    private fun setupEpgBox() {
        findViewById<TextView>(R.id.txtSelectedChannelName)?.visibility = View.GONE
        findViewById<TextView>(R.id.txtSelectedCurrentProgram)?.visibility = View.GONE

        val focusColor = try { Color.parseColor(getThemeFocusColor()) } catch (e: Exception) { Color.parseColor("#00E5FF") }
        val sideMarginPx = (14 * resources.displayMetrics.density).toInt()

        val scrollView = ScrollView(this).apply {
            // Yayın akışı kutusu artık satırın sol tarafında, daha dar (ağırlık 1.5)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.5f)
            isFillViewport = true
        }

        epgContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 12, 14, 12)
        }
        applyColumnFrameBackground(epgContainer)

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 6 }
        }

        val txtEpgTitle = TextView(this).apply {
            text = "📅 Yayın Akışı"
            setTextColor(focusColor)
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnFullGuide = TextView(this).apply {
            text = "Tam Rehber ➔"
            textSize = 11.5f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(14, 6, 14, 6)
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(Color.parseColor("#24293D"))
                setStroke(1, focusColor)
            }
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 12f
                        setColor(focusColor)
                    }
                    (v as TextView).setTextColor(Color.parseColor("#101018"))
                } else {
                    v.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 12f
                        setColor(Color.parseColor("#24293D"))
                        setStroke(1, focusColor)
                    }
                    (v as TextView).setTextColor(Color.WHITE)
                }
            }
            setOnClickListener { openEpgGuide() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    openEpgGuide()
                    true
                } else false
            }
        }

        headerRow.addView(txtEpgTitle)
        headerRow.addView(btnFullGuide)
        epgContainer?.addView(headerRow)

        txtEpgNow = TextView(this).apply {
            setTextColor(WallpaperThemeManager.getPrimaryTextColor(this@MainActivity))
            textSize = 12f
            setPadding(0, 0, 0, 4)
        }
        epgContainer?.addView(txtEpgNow)

        epgNowProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (4 * resources.displayMetrics.density).toInt()
            ).apply {
                bottomMargin = (8 * resources.displayMetrics.density).toInt()
            }
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(focusColor)
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#33FFFFFF"))
            visibility = View.GONE
        }
        epgContainer?.addView(epgNowProgress)

        for (i in 1..4) {
            val tvNext = TextView(this).apply {
                setTextColor(WallpaperThemeManager.getSecondaryTextColor(this@MainActivity))
                textSize = 11.5f
                setPadding(0, 0, 0, 5)
            }
            txtEpgNextList.add(tvNext)
            epgContainer?.addView(tvNext)
        }

        scrollView.addView(epgContainer)

        val density = resources.displayMetrics.density
        val epgRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = (8 * density).toInt()
                leftMargin = sideMarginPx
                rightMargin = sideMarginPx
                bottomMargin = 2
            }
        }

        // Sağ alt köşe: ileride eklenecek içerik için boş alan
        epgSideContainer = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                leftMargin = (8 * density).toInt()
            }
        }

        epgRow.addView(scrollView)
        epgRow.addView(epgSideContainer)
        layoutRightPanel.addView(epgRow)

        epgSideContainer?.let { buildEpgSidePanel(it, density) }
        startSideTick()
    }

    // ── Sağ alt köşe: yayın durumu ve özelleştirilebilir hızlı kısayollar ──
    private fun getEnabledLiveSideShortcuts(): List<String> {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val defaultOrder = "favorite,info,fullscreen,mute,refresh,play_pause,epg,search,mylist,sports,movies,series,quick_update,kids,add_panel,transfer,home,settings"
        val defaultVisible = setOf("favorite", "info", "fullscreen", "mute", "refresh")
        val allKeys = defaultOrder.split(",")
        val savedOrder = (prefs.getString("live_side_shortcuts_order", defaultOrder) ?: defaultOrder)
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        allKeys.forEach { k -> if (!savedOrder.contains(k)) savedOrder.add(k) }
        return savedOrder.filter { key ->
            prefs.getBoolean("live_side_shortcut_visible_$key", defaultVisible.contains(key))
        }
    }

    private fun refreshSideMuteButton() {
        val muted = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getBoolean("live_preview_muted", false)
        btnSideMute?.text = if (muted) "🔊 Sesi Aç" else "🔇 Sesi Kapat"
    }

    private fun toggleMiniPreviewMute() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val nowMuted = !prefs.getBoolean("live_preview_muted", false)
        prefs.edit().putBoolean("live_preview_muted", nowMuted).apply()
        miniExoPlayer?.volume = if (isMiniPausedByUser) 0f else miniPreviewVolume()
        refreshSideMuteButton()
        Toast.makeText(
            this,
            if (nowMuted) "🔇 Ön izleme sesi kapatıldı" else "🔊 Ön izleme sesi açıldı",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun buildEpgSidePanel(host: android.widget.FrameLayout, density: Float) {
        host.removeAllViews()
        btnSideFavorite = null
        btnSideMute = null
        btnSidePlayPause = null
        btnSideKids = null

        val panelScroll = ScrollView(this).apply {
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        applyColumnFrameBackground(panelScroll)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
        }
        panelScroll.addView(panel)

        // Üstte renkli yayın durumu ve çözünürlük bilgisi
        txtSideStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#B8C0D0"))
            textSize = 12.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, (2 * density).toInt(), 0, 0)
        }
        txtSideQuality = TextView(this).apply {
            setTextColor(Color.parseColor("#B8C0D0"))
            textSize = 11f
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        val statusDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (1 * density).toInt().coerceAtLeast(1)
            ).apply {
                topMargin = (6 * density).toInt()
                bottomMargin = (4 * density).toInt()
            }
            setBackgroundColor(Color.parseColor("#33FFFFFF"))
        }

        panel.addView(txtSideStatus)
        panel.addView(txtSideQuality)
        panel.addView(statusDivider)

        val enabledShortcuts = getEnabledLiveSideShortcuts()

        if (enabledShortcuts.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "Kısayol seçilmedi"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11.5f
                gravity = Gravity.CENTER
                setPadding(0, (6 * density).toInt(), 0, (4 * density).toInt())
            })
            val btnOpenSettings = makeEpgShortcutButton("⚙️ Kısayol Ekle") {
                try { startActivityWithFade(Intent(this, SettingsActivity::class.java)) } catch (_: Exception) {}
            }
            btnOpenSettings.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (4 * density).toInt() }
            panel.addView(btnOpenSettings)
        } else {
            enabledShortcuts.forEach { key ->
                val btn: TextView? = when (key) {
                    "favorite" -> makeEpgShortcutButton("⭐ Favoriye Ekle") {
                        toggleFocusedChannelFavorite()
                    }.also { btnSideFavorite = it }
                    "info" -> makeEpgShortcutButton("ℹ️ Kanal Bilgisi") {
                        showFocusedChannelInfo()
                    }
                    "fullscreen" -> makeEpgShortcutButton("📺 Tam Ekran İzle") {
                        val ch = currentFocusedChannel
                        if (ch != null) openLiveChannelFullscreen(ch)
                        else Toast.makeText(this, "Önce bir kanal seçin", Toast.LENGTH_SHORT).show()
                    }
                    "mute" -> makeEpgShortcutButton("🔇 Sesi Kapat") {
                        toggleMiniPreviewMute()
                    }.also { btnSideMute = it }
                    "refresh" -> makeEpgShortcutButton("🔄 Yayını Yenile") {
                        if (currentMiniStreamUrl.isNotEmpty()) {
                            isMiniPausedByUser = false
                            refreshMiniStreamNow()
                            Toast.makeText(this, "🔄 Yayın yenileniyor...", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "Yenilenecek yayın yok", Toast.LENGTH_SHORT).show()
                        }
                    }
                    "play_pause" -> makeEpgShortcutButton("⏸ Duraklat") {
                        toggleMiniPlayerPause()
                    }.also { btnSidePlayPause = it }
                    "epg" -> makeEpgShortcutButton("📅 Tam TV Rehberi") {
                        openEpgGuide()
                    }
                    "search" -> makeEpgShortcutButton("🔍 Kanal Ara") {
                        showSearchDialog()
                    }
                    "mylist" -> makeEpgShortcutButton("📋 Favori Listem") {
                        showMyListDialog()
                    }
                    "sports" -> makeEpgShortcutButton("⚽ Spor / Maçlar") {
                        startActivityWithFade(Intent(this, SportsActivity::class.java))
                    }
                    "movies" -> makeEpgShortcutButton("🎬 Filmlere Git") {
                        navigateToMain("MOVIE")
                    }
                    "series" -> makeEpgShortcutButton("🍿 Dizilere Git") {
                        navigateToMain("SERIES")
                    }
                    "quick_update" -> makeEpgShortcutButton("⚡ Hızlı Güncelle") {
                        showQuickUpdatePanelsDialog()
                    }
                    "kids" -> makeEpgShortcutButton(
                        if (DashboardActivity.isKidsModeEnabled(this)) "🧸 Çocuk: AÇIK" else "🧸 Çocuk Modu"
                    ) {
                        toggleKidsModeFromSidebar()
                    }.also { btnSideKids = it }
                    "add_panel" -> makeEpgShortcutButton("➕ Panel Ekle") {
                        stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
                        AddPlaylistDialog(this) {
                            clearMemoryCache()
                            loadData()
                        }.show()
                    }
                    "transfer" -> makeEpgShortcutButton("📤 Paylaş / Aktar") {
                        if (DashboardActivity.isKidsModeEnabled(this)) {
                            verifyKidsMasterPin("Paylaşım menüsü Çocuk Modunda kilitlidir.") {
                                startActivityWithFade(Intent(this, TransferActivity::class.java))
                            }
                        } else {
                            startActivityWithFade(Intent(this, TransferActivity::class.java))
                        }
                    }
                    "home" -> makeEpgShortcutButton("🏠 Ana Sayfa") {
                        navigateHome()
                    }
                    "settings" -> makeEpgShortcutButton("⚙️ Ayarlar") {
                        if (DashboardActivity.isKidsModeEnabled(this)) {
                            verifyKidsMasterPin("Ayarlar Çocuk Modunda kilitlidir.") {
                                try { startActivityWithFade(Intent(this, SettingsActivity::class.java)) } catch (_: Exception) {}
                            }
                        } else {
                            try { startActivityWithFade(Intent(this, SettingsActivity::class.java)) } catch (_: Exception) {}
                        }
                    }
                    else -> null
                }
                if (btn != null) {
                    btn.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (6 * density).toInt() }
                    panel.addView(btn)
                }
            }
        }

        host.addView(panelScroll)
        refreshSideFavoriteButton()
        refreshSideMuteButton()
        updateMiniPlayPauseButtonState()
        updateSidePanel()
    }

    private fun makeEpgShortcutButton(label: String, onClick: () -> Unit): TextView {
        val isLightBtn = WallpaperThemeManager.isLightThemeActive(this)
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(this)
        val normalTxt = if (isLightBtn) Color.parseColor("#0F172A") else Color.WHITE
        fun normalBg() = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f
            setColor(if (isLightBtn) Color.parseColor("#E6FFFFFF") else Color.parseColor("#24293D"))
            setStroke(1, focusColor)
        }
        return TextView(this).apply {
            text = label
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(normalTxt)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(14, 10, 14, 10)
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            background = normalBg()
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 12f
                        setColor(focusColor)
                    }
                    (v as TextView).setTextColor(if (isLightBtn) Color.WHITE else Color.parseColor("#101018"))
                } else {
                    v.background = normalBg()
                    (v as TextView).setTextColor(normalTxt)
                }
            }
            setOnClickListener { onClick() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick()
                    true
                } else false
            }
        }
    }

    private fun channelPinKey(channel: Channel): String =
        "channel_pinned_${channel.playlistId}_${channel.title}"

    private fun refreshSideFavoriteButton() {
        val btn = btnSideFavorite ?: return
        val ch = currentFocusedChannel
        val isFav = ch != null && getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .getBoolean(channelPinKey(ch), false)
        btn.text = if (isFav) "★ Favoriden Çıkar" else "⭐ Favoriye Ekle"
    }

    private fun toggleFocusedChannelFavorite() {
        val ch = currentFocusedChannel
        if (ch == null) {
            Toast.makeText(this, "Önce bir kanal seçin", Toast.LENGTH_SHORT).show()
            return
        }
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val key = channelPinKey(ch)
        val nowFav = !prefs.getBoolean(key, false)
        prefs.edit().putBoolean(key, nowFav).apply()
        Toast.makeText(
            this,
            if (nowFav) "⭐ Favorilere eklendi" else "☆ Favorilerden çıkarıldı",
            Toast.LENGTH_SHORT
        ).show()
        refreshSideFavoriteButton()
        recyclerViewChannels.adapter?.notifyDataSetChanged()
    }

    private fun startSideTick() {
        sideTickRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        sideTickRunnable = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                updateSidePanel()
                miniPlayerHandler.postDelayed(this, 1000)
            }
        }
        miniPlayerHandler.post(sideTickRunnable!!)
    }

    private fun stopSideTick() {
        sideTickRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        sideTickRunnable = null
    }

    private fun updateSidePanel() {
        val nowMs = System.currentTimeMillis()

        val green = Color.parseColor("#69F0AE")
        val amber = Color.parseColor("#FFD54F")
        val red = Color.parseColor("#FF5252")
        val gray = Color.parseColor("#B8C0D0")

        val p = miniExoPlayer
        var statusText: String
        var statusColor: Int
        var qualityText = ""

        if (p == null || currentMiniStreamUrl.isEmpty()) {
            sideBufferingSinceMs = 0L
            statusText = "● Yayın yok"; statusColor = gray
        } else if (isMiniPausedByUser) {
            sideBufferingSinceMs = 0L
            statusText = "II Duraklatıldı"; statusColor = gray
        } else if (p.playbackState == Player.STATE_BUFFERING) {
            if (sideBufferingSinceMs == 0L) sideBufferingSinceMs = nowMs
            if (nowMs - sideBufferingSinceMs > 4000) {
                statusText = "● Zayıf bağlantı"; statusColor = red
            } else {
                statusText = "● Yükleniyor…"; statusColor = amber
            }
        } else if (p.playbackState == Player.STATE_READY) {
            sideBufferingSinceMs = 0L
            if (stallTicks >= 2) {
                statusText = "● Bağlantı dalgalı"; statusColor = amber
            } else {
                statusText = "● Yayın iyi"; statusColor = green
            }
            val h = p.videoSize.height
            if (h > 0) {
                val tag = when {
                    h >= 2160 -> "4K"
                    h >= 1080 -> "FHD"
                    h >= 720 -> "HD"
                    else -> "SD"
                }
                qualityText = "$tag • ${h}p"
            }
        } else {
            sideBufferingSinceMs = 0L
            statusText = "● Bekleniyor"; statusColor = gray
        }

        txtSideStatus?.text = statusText
        txtSideStatus?.setTextColor(statusColor)
        txtSideQuality?.text = qualityText
        txtSideQuality?.visibility = if (qualityText.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun showFocusedChannelInfo() {
        val channel = currentFocusedChannel
        if (channel == null) {
            Toast.makeText(this, "Önce bir kanal seçin", Toast.LENGTH_SHORT).show()
            return
        }
        val density = resources.displayMetrics.density
        val focusColor = try { Color.parseColor(getThemeFocusColor()) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        val p = miniExoPlayer
        val isPlayingThis = p != null && currentMiniStreamUrl == channel.streamUrl
        val h = if (isPlayingThis) (p?.videoSize?.height ?: 0) else 0
        val resText = if (h > 0) "${p?.videoSize?.width}x$h" else "Bilinmiyor (yayın açık değil)"

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 36, 40, 36)
            minimumWidth = (380 * density).toInt()
        }
        container.addView(TextView(this).apply {
            text = "ℹ️ Kanal Bilgisi"
            setTextColor(focusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        container.addView(TextView(this).apply {
            text = "Kanal: ${channel.title}\nGrup: ${channel.groupTitle ?: "Genel"}\nÇözünürlük: $resText"
            setTextColor(dialogPrimaryTxt())
            textSize = 14f
            setLineSpacing(0f, 1.3f)
            setPadding(0, (14 * density).toInt(), 0, (14 * density).toInt())
        })
        val btnClose = TextView(this).apply {
            text = "❌ Kapat"
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(24, 20, 24, 20)
        }
        container.addView(btnClose)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        setupSidebarButton(btnClose) { dialog.dismiss() }
        dialog.show()
        btnClose.requestFocus()
    }

    private fun updateRightPanelPreview(channel: Channel) {
        currentFocusedChannel = channel
        refreshSideFavoriteButton()
        txtEpgNow?.text = makeBoldPrefixText("▶ Şu An:", channel.title)
        epgNowProgress?.visibility = View.GONE

        // Hızlı yön tuşu kaydırmasında mini oynatıcının takılmaması için 220 ms gecikmeli başlatma
        miniPreviewRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        if (isManualPreview()) {
            // OK ile ön izleme modu: başka kanala geçince eski yayın durur, yeni yayın OK'a basınca başlar
            if (currentMiniStreamUrl != channel.streamUrl) {
                stopMiniPlayerCompletely(clearSurface = false, releasePlayer = false)
            }
        } else {
            miniPreviewRunnable = Runnable {
                if (!isFinishing && !isDestroyed && currentFocusedChannel?.streamUrl == channel.streamUrl) {
                    playMiniPreview(channel.streamUrl)
                }
            }
            miniPlayerHandler.postDelayed(miniPreviewRunnable!!, miniPreviewDelayMs())
        }

        epgFetchJob?.cancel()
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val isEpgEnabled = prefs.getBoolean("epg_enabled", true)

        if (!isEpgEnabled) {
            epgNowProgress?.visibility = View.GONE
            txtEpgNextList.forEachIndexed { index, tv ->
                tv.text = if (index == 0) "EPG ayarlardan kapatıldı." else ""
            }
            return
        }

        txtEpgNextList.forEachIndexed { index, tv ->
            tv.text = if (index == 0) "⏳ Yayın akışı yükleniyor..." else ""
        }

        val targetPlaylistId = if (channel.playlistId > 0) channel.playlistId else currentPlaylistId
        if (targetPlaylistId > 0L && currentPlaylistId != targetPlaylistId) {
            currentPlaylistId = targetPlaylistId
            prefs.edit().putLong("last_active_playlist_id", targetPlaylistId).apply()
        }
        val timeShift = NotificationCenterManager.getPanelTimeShift(this, targetPlaylistId)

        epgFetchJob = activityIoScope.launch {
            delay(240)
            val playlistUrl = playlistUrlById[targetPlaylistId] ?: run {
                val u = DatabaseHelper.getInstance(this@MainActivity).getAllPlaylists()
                    .firstOrNull { it.id == targetPlaylistId }?.urlOrPath ?: ""
                if (u.isNotBlank()) playlistUrlById[targetPlaylistId] = u
                u
            }
            val programs = mainEpgClient.getPanelEpgForChannel(
                context = this@MainActivity,
                playlistId = targetPlaylistId,
                playlistUrl = playlistUrl,
                channelTitle = channel.title,
                streamUrl = channel.streamUrl,
                timeShiftHours = timeShift,
                fullWithArchive = false
            )

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed || currentFocusedChannel?.streamUrl != channel.streamUrl) return@withContext

                if (programs.isNotEmpty()) {
                    val nowProg = programs[0]
                    val timeRange = if (nowProg.startTime.isNotEmpty() && nowProg.endTime.isNotEmpty()) " (${nowProg.startTime} - ${nowProg.endTime})" else ""
                    txtEpgNow?.text = makeBoldPrefixText("▶ Şu An$timeRange:", nowProg.title)

                    if (nowProg.startTime.isNotEmpty() && nowProg.endTime.isNotEmpty()) {
                        epgNowProgress?.progress = calculateEpgProgress(nowProg.startTime, nowProg.endTime)
                        epgNowProgress?.visibility = View.VISIBLE
                    } else {
                        epgNowProgress?.visibility = View.GONE
                    }

                    val nextPrograms = programs.drop(1)
                    txtEpgNextList.forEachIndexed { index, tv ->
                        if (index < nextPrograms.size) {
                            val p = nextPrograms[index]
                            val range = if (p.startTime.isNotEmpty() && p.endTime.isNotEmpty()) "${p.startTime} - ${p.endTime}  " else ""
                            tv.text = "• $range${p.title}"
                        } else {
                            tv.text = ""
                        }
                    }
                } else {
                    txtEpgNow?.text = makeBoldPrefixText("▶ Şu An:", channel.title)
                    epgNowProgress?.visibility = View.GONE
                    txtEpgNextList.forEachIndexed { index, tv ->
                        tv.text = if (index == 0) "Bu kanal için yayın akışı bilgisi bulunamadı." else ""
                    }
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun playMiniPreview(streamUrl: String?) {
        if (isOpeningPlayer) return
        val url = (streamUrl ?: "").trim()
        val sameUrlAlreadyRunning = (url == currentMiniStreamUrl)
        currentMiniStreamUrl = url
        lastObservedPositionMs = -1L
        stallTicks = 0
        miniReconnectRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        if (miniExoPlayer == null && currentContentType == ContentType.LIVE) {
            setupMiniPlayer()
        }
        val player = miniExoPlayer ?: return
        if (url.isNotEmpty()) {
            // Aynı yayın zaten açılıyor/oynuyorsa yeniden başlatma: gereksiz ikinci bağlantı donmaya yol açıyordu
            if (sameUrlAlreadyRunning && player.mediaItemCount > 0 &&
                (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY)
            ) {
                if (!isMiniPausedByUser) {
                    player.volume = miniPreviewVolume()
                    player.playWhenReady = true
                    startMiniStallMonitor()
                }
                updateMiniPlayPauseButtonState()
                return
            }
            player.stop()
            player.clearMediaItems()
            prepareMiniStreamUrl(url) { resolvedUrl ->
                if (resolvedUrl.isBlank() || miniExoPlayer !== player || currentMiniStreamUrl != url) return@prepareMiniStreamUrl
                player.setMediaSource(createMiniMediaSource(resolvedUrl))
                player.prepare()
                if (!isMiniPausedByUser) {
                    player.volume = miniPreviewVolume()
                    player.playWhenReady = true
                    startMiniStallMonitor()
                } else {
                    player.volume = 0f
                    player.playWhenReady = false
                    stopMiniStallMonitor()
                }
                updateMiniPlayPauseButtonState()
            }
        }
    }

    private fun getThemeFocusColor(): String = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"

    private fun showSearchDialog() {
        stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
        val kidsActive = DashboardActivity.isKidsModeEnabled(this)
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val focusColor = try { Color.parseColor(getThemeFocusColor()) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        val strokeW = when (getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        val dialogBg = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E")
        val primaryTxt = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val subTxt = if (isLight) Color.parseColor("#475569") else Color.parseColor("#A5B0C2")
        val inputBg = if (isLight) Color.WHITE else Color.parseColor("#1E1E2F")

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 32)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(dialogBg)
                setStroke(strokeW, focusColor)
            }
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val searchHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 }
        }
        val txtTitle = TextView(this).apply {
            text = if (kidsActive) "🧸 Çocuk Modu Arama" else "🔍 Tüm Panellerde İçerik Ara"
            setTextColor(focusColor)
            textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnVoiceSearch = TextView(this).apply {
            text = "🎙️ Sesli Ara"
            textSize = 13.5f
            setPadding(22, 14, 22, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 10 }
        }
        val btnQrSearch = TextView(this).apply {
            text = "📱 QR ile Telefondan Yaz"
            textSize = 13.5f
            setPadding(22, 14, 22, 14)
        }
        searchHeaderRow.addView(txtTitle)
        searchHeaderRow.addView(btnVoiceSearch)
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
                setStroke(3, focusColor)
            }
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            isSingleLine = true
            requestFocus()
        }
        container.addView(searchInput)
        setupSidebarButton(btnVoiceSearch) {
            startVoiceSearchForInput(searchInput)
        }
        setupSidebarButton(btnQrSearch) {
            QrRemoteHelper.showQrSearchDialog(this@MainActivity) { query ->
                searchInput.setText(query)
                searchInput.setSelection(query.length)
            }
        }

        val recyclerResults = RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0).apply {
                weight = 1f
                topMargin = 14
            }
            layoutManager = LinearLayoutManager(this@MainActivity)
            clipChildren = true
            clipToPadding = true
        }
        container.addView(recyclerResults)

        val btnClose = TextView(this).apply {
            text = "❌ Kapat"
            textSize = 15f
            setPadding(24, 18, 24, 18)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 14 }
        }
        container.addView(btnClose)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        activeVoiceSearchDialog = dialog
        dialog.setOnDismissListener { if (activeVoiceSearchDialog === dialog) activeVoiceSearchDialog = null }
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        setupSidebarButton(btnClose) { dialog.dismiss() }

        var indexedSearchItems = listOf<Pair<GlobalSearchItem, String>>()
        var searchReady = false
        var filterJob: kotlinx.coroutines.Job? = null

        fun buildMainSearchAdapter(items: List<GlobalSearchItem>): RecyclerView.Adapter<RecyclerView.ViewHolder> {
            return object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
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
                    }
                    val tTitle = TextView(parent.context).apply {
                        setTextColor(primaryTxt)
                        textSize = 15f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    val tMeta = TextView(parent.context).apply {
                        setTextColor(subTxt)
                        textSize = 12f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dpToPx(3), 0, 0)
                    }
                    row.addView(tTitle)
                    row.addView(tMeta)
                    return object : RecyclerView.ViewHolder(row) {}
                }

                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                    val item = items[position]
                    val row = holder.itemView as LinearLayout
                    val tTitle = row.getChildAt(0) as TextView
                    val tMeta = row.getChildAt(1) as TextView

                    val typeBadge = when (item.channel.contentType) {
                        ContentType.LIVE -> "📺 Canlı TV"
                        ContentType.MOVIE -> "🎬 Film"
                        ContentType.SERIES -> "🍿 Dizi"
                    }
                    val cleanTitle = TitleCleaner.clean(this@MainActivity, item.channel.title)
                    val groupName = item.channel.groupTitle?.takeIf { it.isNotBlank() } ?: "Genel"

                    tTitle.text = "$typeBadge  •  $cleanTitle"
                    tMeta.text = "📡 ${item.panelName}  •  📁 $groupName"

                    applyThemeFocusStyle(row, row.hasFocus())
                    row.setOnFocusChangeListener { v, hasFocus ->
                        applyThemeFocusStyle(v, hasFocus)
                        tMeta.setTextColor(if (hasFocus) (if (isLight) Color.parseColor("#0B1120") else Color.WHITE) else subTxt)
                    }
                    val openAction = {
                        dialog.dismiss()
                        when (item.channel.contentType) {
                            ContentType.SERIES -> {
                                startActivityWithFade(Intent(this@MainActivity, SeriesDetailActivity::class.java).apply {
                                    putExtra("SERIES_NAME", item.channel.title)
                                    putExtra("SERIES_ID", item.channel.streamUrl?.substringAfterLast("/") ?: "")
                                    putExtra("PLAYLIST_ID", item.playlistId)
                                })
                            }
                            ContentType.MOVIE -> {
                                startActivityWithFade(Intent(this@MainActivity, PlayerActivity::class.java).apply {
                                    putExtra("url", item.channel.streamUrl)
                                    putExtra("VIDEO_ID", item.channel.title)
                                    putExtra("PLAYLIST_ID", item.playlistId)
                                    putExtra("GROUP_NAME", groupName)
                                    putExtra("CONTENT_TYPE", "MOVIE")
                                })
                            }
                            ContentType.LIVE -> {
                                startActivityWithFade(Intent(this@MainActivity, PlayerActivity::class.java).apply {
                                    putExtra("url", item.channel.streamUrl)
                                    putExtra("VIDEO_ID", item.channel.title)
                                    putExtra("PLAYLIST_ID", item.playlistId)
                                    putExtra("GROUP_NAME", groupName)
                                    putExtra("CONTENT_TYPE", "LIVE")
                                })
                            }
                        }
                    }
                    row.setOnClickListener { openAction() }
                    row.setOnKeyListener { _, keyCode, event ->
                        if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                            openAction()
                            true
                        } else false
                    }
                }

                override fun getItemCount(): Int = items.size
            }
        }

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
                    recyclerResults.adapter = buildMainSearchAdapter(filtered)
                }
            }
        }

        activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(this@MainActivity)
            val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val visiblePlaylists = dbHelper.getAllPlaylists()
                .filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }

            val allPrefsSnap = prefs.all
            val collected = ArrayList<Pair<GlobalSearchItem, String>>(2048)
            for (pl in visiblePlaylists) {
                val panelName = prefs.getString("panel_alias_${pl.id}", pl.name) ?: pl.name
                val hiddenGroups = allPrefsSnap.keys
                    .filter { it.startsWith("group_visible_${pl.id}_") && allPrefsSnap[it] == false }
                    .map { it.removePrefix("group_visible_${pl.id}_") }
                    .toSet()

                val liveChannels = dbHelper.getFilteredChannelsByType(this@MainActivity, pl.id, ContentType.LIVE)
                val movies = dbHelper.getFilteredChannelsByType(this@MainActivity, pl.id, ContentType.MOVIE)
                val series = dbHelper.getFilteredChannelsByType(this@MainActivity, pl.id, ContentType.SERIES)

                for (channel in (liveChannels + movies + series)) {
                    val grp = channel.groupTitle ?: "Genel"
                    val allowedByKids = !kidsActive || DashboardActivity.matchesKidsContent(this@MainActivity, grp, channel.title)
                    if (allowedByKids && !hiddenGroups.contains(grp) && allPrefsSnap["channel_visible_${pl.id}_${channel.title}"] != false) {
                        val normKey = normalizeSearchText(channel.title) + " | " + normalizeSearchText(grp)
                        collected.add(GlobalSearchItem(channel, pl.id, panelName) to normKey)
                    }
                }
            }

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

        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                runFilter(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), (resources.displayMetrics.heightPixels * 0.88).toInt())
        searchInput.post {
            searchInput.requestFocus()
            try {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Exception) {}
        }
    }

    private fun applyThemeFocusStyle(view: View, isHighlighted: Boolean) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = try { Color.parseColor(getThemeFocusColor()) } catch (e: Exception) { Color.parseColor("#00E5FF") }
        val strokeWidth = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }

        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        if (isHighlighted) {
            val startColor = Color.argb(if (isLight) 115 else 150, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
            val endColor = Color.argb(if (isLight) 35 else 45, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
            val bgShape = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(startColor, endColor)).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setStroke(strokeWidth, focusColor)
            }
            view.background = bgShape
            val hiTxt = if (isLight) Color.parseColor("#0B1120") else Color.WHITE
            if (view is ImageButton) view.setColorFilter(hiTxt) else if (view is TextView) view.setTextColor(hiTxt)
        } else {
            val subtleBorder = Color.argb(95, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
            val bgShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(WallpaperThemeManager.getCardFillColor(this@MainActivity, false))
                setStroke(2, subtleBorder)
            }
            view.background = bgShape
            val normTxt = if (isLight) Color.parseColor("#0F172A") else softTextTint(focusColor)
            if (view is ImageButton) view.setColorFilter(focusColor) else if (view is TextView) view.setTextColor(normTxt)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun applyColumnFrameBackground(view: View?) {
        if (view == null) return
        if (WallpaperThemeManager.isLightThemeActive(this)) {
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(16).toFloat()
                setColor(Color.parseColor("#CCF1F5F9"))
                setStroke(dpToPx(1).coerceAtLeast(2), Color.parseColor("#330F172A"))
            }
        } else {
            view.setBackgroundResource(R.drawable.bg_column_frame)
        }
    }

    // Beyaz yerine tema renginin açık tonu: yazılar artık her yerde düz beyaz değil
    private fun softTextTint(base: Int): Int {
        val t = 0.55f
        return Color.rgb(
            (Color.red(base) + (255 - Color.red(base)) * t).toInt(),
            (Color.green(base) + (255 - Color.green(base)) * t).toInt(),
            (Color.blue(base) + (255 - Color.blue(base)) * t).toInt()
        )
    }

    // ── Menü ikonları: Material tarzı vektör yollar, kodla çizilir (ekstra dosya gerekmez) ──
    private object SidebarIconPaths {
        const val HOME = "M10,20v-6h4v6h5v-8h3L12,3 2,12h3v8z"
        const val LIVE = "M21,6h-7.59l3.29,-3.29L16,2l-4,4 -4,-4 -0.71,0.71L10.59,6L3,6c-1.1,0 -2,0.89 -2,2v12c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2L23,8c0,-1.11 -0.9,-2 -2,-2zM21,20L3,20L3,8h18v12zM9,10v8l7,-4z"
        const val MOVIE = "M18,4l2,4h-3l-2,-4h-2l2,4h-3l-2,-4H8l2,4H7L5,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V4h-4z"
        const val SERIES = "M4,6H2v14c0,1.1 0.9,2 2,2h14v-2H4V6zM20,2H8c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM12,14.5v-9l6,4.5 -6,4.5z"
        const val SPORT = "M19,5h-2V3H7v2H5c-1.1,0 -2,0.9 -2,2v1c0,2.55 1.92,4.63 4.39,4.94 0.63,1.5 1.98,2.63 3.61,2.96V19H7v2h10v-2h-4v-3.1c1.63,-0.33 2.98,-1.46 3.61,-2.96C19.08,12.63 21,10.55 21,8V7c0,-1.1 -0.9,-2 -2,-2zM5,8V7h2v3.82C5.84,10.4 5,9.3 5,8zM19,8c0,1.3 -0.84,2.4 -2,2.82V7h2v1z"
        const val LIST = "M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z"
        const val SHARE = "M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 -0.09,-0.7l7.05,-4.11c0.54,0.5 1.25,0.81 2.04,0.81 1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3 -3,1.34 -3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.61 1.31,2.92 2.92,2.92 1.61,0 2.92,-1.31 2.92,-2.92s-1.31,-2.92 -2.92,-2.92z"
        const val KIDS = "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM15.5,11c0.83,0 1.5,-0.67 1.5,-1.5S16.33,8 15.5,8 14,8.67 14,9.5s0.67,1.5 1.5,1.5zM8.5,11c0.83,0 1.5,-0.67 1.5,-1.5S9.33,8 8.5,8 7,8.67 7,9.5 7.67,11 8.5,11zM12,17.5c2.33,0 4.31,-1.46 5.11,-3.5H6.89c0.8,2.04 2.78,3.5 5.11,3.5z"
        const val SYNC = "M12,4V1L8,5l4,4V6c3.31,0 6,2.69 6,6 0,1.01 -0.25,1.97 -0.7,2.8l1.46,1.46C19.54,15.03 20,13.57 20,12c0,-4.42 -3.58,-8 -8,-8zM12,18c-3.31,0 -6,-2.69 -6,-6 0,-1.01 0.25,-1.97 0.7,-2.8L5.24,7.74C4.46,8.97 4,10.43 4,12c0,4.42 3.58,8 8,8v3l4,-4 -4,-4v3z"
        const val ADD_PANEL = "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z"
        const val SETTINGS = "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94 0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6 3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z"
    }

    private fun createMenuIcon(pathData: String): Drawable {
        val path = androidx.core.graphics.PathParser.createPathFromPathData(pathData)
        val shape = android.graphics.drawable.shapes.PathShape(path, 24f, 24f)
        return android.graphics.drawable.ShapeDrawable(shape).apply {
            paint.color = Color.WHITE
            paint.isAntiAlias = true
            intrinsicWidth = dpToPx(24)
            intrinsicHeight = dpToPx(24)
        }
    }

    // ── Sağ üst köşe: Canlı Saat ve Hava Durumu (API anahtarsız, konum izinsiz, 30 dk önbellekli) ──
    private fun setupHeaderClockAndWeather() {
        layoutHeaderClockWeather = findViewById(R.id.layoutHeaderClockWeather)
        txtHeaderWeather = findViewById(R.id.txtHeaderWeather)
        txtHeaderClockSep = findViewById(R.id.txtHeaderClockSep)
        txtHeaderClock = findViewById(R.id.txtHeaderClock)

        styleHeaderClockWeatherBadge()
        updateHeaderClockNow()
        applyCachedWeatherIfAvailable()
        loadHeaderWeatherIfNeeded()
    }

    private fun styleHeaderClockWeatherBadge() {
        val badge = layoutHeaderClockWeather ?: return
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val focusColor = try { Color.parseColor(getThemeFocusColor()) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        val borderCol = if (isLight) Color.parseColor("#330F172A") else Color.argb(95, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
        val fillCol = if (isLight) Color.parseColor("#E6FFFFFF") else Color.parseColor("#CC161B2A")

        badge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(14).toFloat()
            setColor(fillCol)
            setStroke(dpToPx(1).coerceAtLeast(2), borderCol)
        }
        txtHeaderClock?.setTextColor(if (isLight) Color.parseColor("#0F172A") else Color.WHITE)
        txtHeaderWeather?.setTextColor(if (isLight) Color.parseColor("#1E293B") else softTextTint(focusColor))
        txtHeaderClockSep?.setTextColor(if (isLight) Color.parseColor("#64748B") else Color.parseColor("#80FFFFFF"))
    }

    private fun updateHeaderClockNow() {
        val clockView = txtHeaderClock ?: return
        val timeMode = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("time_format_mode", 0)
        val pattern = if (timeMode == 1) "hh:mm a" else "HH:mm"
        val formatted = SimpleDateFormat(pattern, Locale("tr", "TR")).format(Date())
        clockView.text = "🕒 $formatted"
    }

    private fun startHeaderClock() {
        stopHeaderClock()
        headerClockRunnable = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                updateHeaderClockNow()
                miniPlayerHandler.postDelayed(this, 15_000L)
            }
        }
        miniPlayerHandler.post(headerClockRunnable!!)
    }

    private fun stopHeaderClock() {
        headerClockRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
        headerClockRunnable = null
    }

    private fun showHeaderWeatherText(weatherLabel: String) {
        if (weatherLabel.isBlank()) {
            txtHeaderWeather?.visibility = View.GONE
            txtHeaderClockSep?.visibility = View.GONE
        } else {
            txtHeaderWeather?.text = weatherLabel
            txtHeaderWeather?.visibility = View.VISIBLE
            txtHeaderClockSep?.visibility = View.VISIBLE
        }
    }

    private fun applyCachedWeatherIfAvailable() {
        val cached = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .getString("header_weather_text", "")?.trim().orEmpty()
        if (cached.isNotEmpty()) {
            showHeaderWeatherText(cached)
        }
    }

    private fun mapWeatherCodeToEmoji(code: Int): String = when (code) {
        0 -> "☀️"
        1, 2 -> "⛅"
        3 -> "☁️"
        45, 48 -> "🌫️"
        in 51..67, in 80..82 -> "🌧️"
        in 71..77, 85, 86 -> "❄️"
        in 95..99 -> "⛈️"
        else -> "🌤️"
    }

    private fun fetchUrlTextQuick(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 4500
                setRequestProperty("User-Agent", "MahirIPTV/1.0")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun loadHeaderWeatherIfNeeded() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val lastMs = prefs.getLong("header_weather_ts_ms", 0L)
        val cached = prefs.getString("header_weather_text", "")?.trim().orEmpty()
        if (cached.isNotEmpty() && (System.currentTimeMillis() - lastMs) < 30L * 60L * 1000L) {
            showHeaderWeatherText(cached)
            return
        }
        if (weatherFetchJob?.isActive == true) return

        weatherFetchJob = activityIoScope.launch {
            try {
                // 1) IP üzerinden yaklaşık şehir ve koordinat al (izin gerekmez, TV'de sorunsuz çalışır)
                var lat = 41.0082
                var lon = 28.9784
                var city = "İstanbul"

                val geoJsonStr = fetchUrlTextQuick("https://get.geojs.io/v1/ip/geo.json")
                    ?: fetchUrlTextQuick("https://ipwho.is/")
                if (!geoJsonStr.isNullOrBlank()) {
                    try {
                        val geo = JSONObject(geoJsonStr)
                        val parsedLat = geo.optString("latitude", "").toDoubleOrNull() ?: geo.optDouble("latitude", Double.NaN)
                        val parsedLon = geo.optString("longitude", "").toDoubleOrNull() ?: geo.optDouble("longitude", Double.NaN)
                        val parsedCity = geo.optString("city", "").trim()
                        if (!parsedLat.isNaN() && !parsedLon.isNaN()) {
                            lat = parsedLat
                            lon = parsedLon
                        }
                        if (parsedCity.isNotEmpty()) {
                            city = parsedCity
                        }
                    } catch (_: Exception) {}
                }

                // 2) Open-Meteo üzerinden anlık sıcaklık ve hava durumu kodunu çek
                val meteoUrl = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current_weather=true",
                    lat,
                    lon
                )
                val meteoStr = fetchUrlTextQuick(meteoUrl) ?: return@launch
                val currentWeather = JSONObject(meteoStr).optJSONObject("current_weather") ?: return@launch
                val tempC = currentWeather.optDouble("temperature", Double.NaN)
                val code = currentWeather.optInt("weathercode", 0)
                if (tempC.isNaN()) return@launch

                val emoji = mapWeatherCodeToEmoji(code)
                val label = "$emoji ${tempC.roundToInt()}°C $city"

                prefs.edit()
                    .putString("header_weather_text", label)
                    .putLong("header_weather_ts_ms", System.currentTimeMillis())
                    .apply()

                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        showHeaderWeatherText(label)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun setupExpandableVerticalSidebar() {
        val btnHome = findViewById<ImageButton>(R.id.btnSideHome)
        val btnLive = findViewById<ImageButton>(R.id.btnSideLive)

        val container = (btnHome?.parent as? LinearLayout)
            ?: (btnLive?.parent as? LinearLayout)
            ?: return

        sidebarContainer = container
        sidebarLabelViews.clear()
        isSidebarExpanded = false

        container.orientation = LinearLayout.VERTICAL
        container.clipChildren = true
        container.clipToPadding = true
        container.clipToOutline = true
        container.elevation = dpToPx(12).toFloat()

        val isPhoneSide = resources.displayMetrics.heightPixels > resources.displayMetrics.widthPixels ||
                (resources.displayMetrics.widthPixels / resources.displayMetrics.density) < 600f
        val collapsedW = dpToPx(if (isPhoneSide) 44 else 56)
        container.layoutParams = (container.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
            width = collapsedW
            topMargin = dpToPx(2)
            bottomMargin = dpToPx(2)
            marginStart = dpToPx(2)
        } ?: LinearLayout.LayoutParams(collapsedW, ViewGroup.LayoutParams.MATCH_PARENT)

        fun themeColor(): Int =
            try { Color.parseColor(getThemeFocusColor()) } catch (_: Exception) { Color.parseColor("#00E5FF") }

        fun darken(c: Int, f: Float): Int =
            Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())

        val focusColor = themeColor()

        val isLightSidebar = WallpaperThemeManager.isLightThemeActive(this)
        if (isLightSidebar) {
            container.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#F2F8FAFC"), Color.parseColor("#EBE2E8F0"))
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(20).toFloat()
            }
        } else {
            val panelBg: Drawable? = listOf<View?>(
                recyclerViewChannels,
                recyclerViewChannels.parent as? View,
                recyclerViewCategories,
                recyclerViewCategories.parent as? View
            ).firstNotNullOfOrNull { v ->
                val bg = v?.background
                if (bg != null && bg !is android.graphics.drawable.BitmapDrawable) {
                    bg.constantState?.newDrawable()?.mutate() ?: bg
                } else null
            }
            container.background = panelBg ?: GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#F2161C30"), Color.parseColor("#F20A0E1A"))
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(20).toFloat()
            }
        }
        // Yuvarlak köşeler + ince tema renkli çerçeve (zeminin üstüne çizilir)
        container.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dpToPx(20).toFloat())
            }
        }
        container.foreground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(20).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(dpToPx(1), Color.argb(90, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
        }
        container.setPadding(dpToPx(5), dpToPx(8), dpToPx(5), dpToPx(8))

        container.removeAllViews()

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipChildren = true
            clipToPadding = true
        }

        val itemsColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            clipChildren = true
            clipToPadding = true
        }

        // ── Üst marka alanı: kapalıyken sadece "M" rozeti, açılınca yanında yazı ──
        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpToPx(44)
            )
            setPadding(dpToPx(9), 0, dpToPx(6), 0)
        }
        val brandBadge = TextView(this).apply {
            text = "M"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(dpToPx(30), dpToPx(30))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(focusColor, darken(focusColor, 0.55f))
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
            }
        }
        val sidebarBrandHeader = TextView(this).apply {
            text = "MAHİR IPTV"
            setTextColor(focusColor)
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            letterSpacing = 0.1f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dpToPx(10)
            }
            visibility = View.GONE
        }
        sidebarLabelViews.add(sidebarBrandHeader)
        brandRow.addView(brandBadge)
        brandRow.addView(sidebarBrandHeader)

        val sidebarRows = mutableListOf<LinearLayout>()

        fun addDivider() {
            itemsColumn.addView(View(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dpToPx(1)
                ).apply {
                    topMargin = dpToPx(5)
                    bottomMargin = dpToPx(7)
                    marginStart = dpToPx(8)
                    marginEnd = dpToPx(8)
                }
                setBackgroundColor(Color.argb(40, 255, 255, 255))
            })
        }

        fun addMenuRow(
            label: String,
            iconPath: String,
            isActivePage: Boolean = false,
            isKidsToggle: Boolean = false,
            onClick: () -> Unit
        ): LinearLayout {
            val idleIconColor = Color.parseColor("#94A3B8")
            val kidsGreen = Color.parseColor("#69F0AE")

            val row = LinearLayout(this).apply {
                id = View.generateViewId()
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dpToPx(44)
                ).apply {
                    bottomMargin = dpToPx(4)
                }
                setPadding(dpToPx(4), dpToPx(4), dpToPx(8), dpToPx(4))
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
            }

            // Sol kenardaki ince dikey çizgi: odakta beyaz, aktif sayfada tema renginde
            val indicatorDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(2).toFloat()
                setColor(Color.TRANSPARENT)
            }
            val activeIndicator = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dpToPx(3), dpToPx(22)).apply {
                    marginEnd = dpToPx(4)
                }
                background = indicatorDrawable
            }

            // Tüm ikonlar aynı çizgi tarzında ve tek renk
            val iconView = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dpToPx(24), dpToPx(24))
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(createMenuIcon(iconPath))
                setColorFilter(idleIconColor)
            }

            val labelView = TextView(this).apply {
                text = label
                textSize = 13.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dpToPx(12)
                }
                visibility = View.GONE
            }
            sidebarLabelViews.add(labelView)

            row.addView(activeIndicator)
            row.addView(iconView)
            row.addView(labelView)

            if (isKidsToggle) {
                sidebarKidsRowView = row
                sidebarKidsIconView = iconView
                sidebarKidsLabelView = labelView
            }

            fun styleRow(hasFocus: Boolean) {
                val themeCol = themeColor()
                val kidsOn = isKidsToggle && DashboardActivity.isKidsModeEnabled(this@MainActivity)
                val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                val strokeW = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 3; 2 -> 4; else -> 3 }

                if (hasFocus) {
                    val startC = Color.argb(200, Color.red(themeCol), Color.green(themeCol), Color.blue(themeCol))
                    val endC = Color.argb(70, Color.red(themeCol), Color.green(themeCol), Color.blue(themeCol))
                    row.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(startC, endC)).apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dpToPx(14).toFloat()
                        setStroke(strokeW, Color.argb(235, 255, 255, 255))
                    }
                    indicatorDrawable.setColor(Color.WHITE)
                    iconView.setColorFilter(Color.WHITE)
                    labelView.setTextColor(Color.WHITE)
                    labelView.setTypeface(null, android.graphics.Typeface.BOLD)
                    labelView.setShadowLayer(5f, 0f, 0f, Color.BLACK)
                    iconView.animate().cancel()
                    iconView.animate().scaleX(1.12f).scaleY(1.12f).setDuration(120L).start()
                } else if (isActivePage || kidsOn) {
                    val accent = if (kidsOn) kidsGreen else themeCol
                    row.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dpToPx(14).toFloat()
                        setColor(Color.argb(45, Color.red(accent), Color.green(accent), Color.blue(accent)))
                    }
                    indicatorDrawable.setColor(accent)
                    iconView.setColorFilter(accent)
                    labelView.setTextColor(accent)
                    labelView.setTypeface(null, android.graphics.Typeface.BOLD)
                    labelView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    iconView.animate().cancel()
                    iconView.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                } else {
                    // Boştaki satırlarda kutu/çerçeve yok: sade görünüm
                    val isLightRow = WallpaperThemeManager.isLightThemeActive(this@MainActivity)
                    row.background = ColorDrawable(Color.TRANSPARENT)
                    indicatorDrawable.setColor(Color.TRANSPARENT)
                    iconView.setColorFilter(if (isLightRow) Color.parseColor("#334155") else idleIconColor)
                    labelView.setTextColor(if (isLightRow) Color.parseColor("#0F172A") else softTextTint(themeCol))
                    labelView.setTypeface(null, android.graphics.Typeface.NORMAL)
                    labelView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    iconView.animate().cancel()
                    iconView.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                }
            }

            styleRow(false)
            if (isKidsToggle) {
                sidebarKidsRestyle = { styleRow(row.hasFocus()) }
            }

            row.setOnFocusChangeListener { _, hasFocus ->
                styleRow(hasFocus)
                if (hasFocus) {
                    if (allowSidebarExpandByUser || isSidebarExpanded) {
                        setSidebarExpanded(true)
                    } else {
                        setSidebarExpanded(false, immediate = true)
                        container.post {
                            if (!allowSidebarExpandByUser) {
                                if (currentContentType == ContentType.LIVE && recyclerViewChannels.childCount > 0) {
                                    recyclerViewChannels.requestFocus()
                                } else {
                                    focusActiveCategory()
                                }
                            }
                        }
                    }
                } else {
                    container.postDelayed({
                        val cur = currentFocus
                        if (cur == null || !isDescendantOf(cur, container)) {
                            allowSidebarExpandByUser = false
                            setSidebarExpanded(false)
                        }
                    }, 90L)
                }
            }

            row.setOnClickListener { onClick() }
            row.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick()
                    true
                } else false
            }

            itemsColumn.addView(row)
            sidebarRows.add(row)
            return row
        }

        // ── Grup 1: Keşfet ──
        addMenuRow("Ana Sayfa", SidebarIconPaths.HOME) { navigateHome() }
        addMenuRow("Canlı TV", SidebarIconPaths.LIVE, isActivePage = currentContentType == ContentType.LIVE) {
            if (currentContentType != ContentType.LIVE) navigateToMain("LIVE") else setSidebarExpanded(false)
        }
        addMenuRow("Filmler", SidebarIconPaths.MOVIE, isActivePage = currentContentType == ContentType.MOVIE) {
            if (currentContentType != ContentType.MOVIE) navigateToMain("MOVIE") else setSidebarExpanded(false)
        }
        addMenuRow("Diziler", SidebarIconPaths.SERIES, isActivePage = currentContentType == ContentType.SERIES) {
            if (currentContentType != ContentType.SERIES) navigateToMain("SERIES") else setSidebarExpanded(false)
        }
        addMenuRow("Spor", SidebarIconPaths.SPORT) {
            startActivityWithFade(Intent(this, SportsActivity::class.java))
        }

        addDivider()

        // ── Grup 2: Kişisel ──
        addMenuRow("Listem", SidebarIconPaths.LIST) { showMyListDialog() }
        addMenuRow("Paylaş", SidebarIconPaths.SHARE) {
            if (DashboardActivity.isKidsModeEnabled(this)) {
                verifyKidsMasterPin("Paylaşım menüsü Çocuk Modunda kilitlidir.") {
                    startActivityWithFade(Intent(this, TransferActivity::class.java))
                }
            } else {
                startActivityWithFade(Intent(this, TransferActivity::class.java))
            }
        }

        addDivider()

        // ── Grup 3: Araçlar ──
        addMenuRow(
            label = if (DashboardActivity.isKidsModeEnabled(this)) "Çocuk: AÇIK" else "Çocuk Modu",
            iconPath = SidebarIconPaths.KIDS,
            isKidsToggle = true
        ) {
            toggleKidsModeFromSidebar()
        }
        addMenuRow("Hızlı Güncelle", SidebarIconPaths.SYNC) {
            showQuickUpdatePanelsDialog()
        }
        addMenuRow("Panel Ekle", SidebarIconPaths.ADD_PANEL) {
            if (DashboardActivity.isKidsModeEnabled(this)) {
                verifyKidsMasterPin("Panel ekleme Çocuk Modunda kilitlidir.") {
                    stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
                    AddPlaylistDialog(this) {
                        clearMemoryCache()
                        loadData()
                    }.show()
                }
            } else {
                stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
                AddPlaylistDialog(this) {
                    clearMemoryCache()
                    loadData()
                }.show()
            }
        }

        // Boşluk: Ayarlar'ı menünün en altına iter
        itemsColumn.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            minimumHeight = dpToPx(6)
        })

        addDivider()

        addMenuRow("Ayarlar", SidebarIconPaths.SETTINGS) {
            if (DashboardActivity.isKidsModeEnabled(this)) {
                verifyKidsMasterPin("Ayarlar Çocuk Modunda kilitlidir.") {
                    try { startActivityWithFade(Intent(this, SettingsActivity::class.java)) } catch (_: Exception) {}
                }
            } else {
                try { startActivityWithFade(Intent(this, SettingsActivity::class.java)) } catch (_: Exception) {}
            }
        }

        // Yukarı/Aşağı odak zincirini kilitle: aşağı inerken asla Canlı TV gruplarına kaçmasın
        for (i in sidebarRows.indices) {
            val row = sidebarRows[i]
            row.nextFocusUpId = if (i > 0) sidebarRows[i - 1].id else row.id
            row.nextFocusDownId = if (i < sidebarRows.lastIndex) sidebarRows[i + 1].id else row.id
            row.nextFocusLeftId = row.id
        }

        // Sabit başlık: "M" rozeti kaymaz, liste onun altında kırpılır
        val headerDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpToPx(1)
            ).apply {
                topMargin = dpToPx(2)
                bottomMargin = dpToPx(4)
                marginStart = dpToPx(8)
                marginEnd = dpToPx(8)
            }
            setBackgroundColor(Color.argb(40, 255, 255, 255))
        }

        scrollView.addView(itemsColumn)
        container.addView(brandRow)
        container.addView(headerDivider)
        container.addView(scrollView)
    }

    private fun setSidebarExpanded(expand: Boolean, immediate: Boolean = false) {
        val container = sidebarContainer ?: return
        val collapsedPx = dpToPx(58)
        val expandedPx = dpToPx(192)

        if (immediate) {
            sidebarWidthAnimator?.cancel()
            isSidebarExpanded = expand
            sidebarLabelViews.forEach {
                it.alpha = 1f
                it.visibility = if (expand) View.VISIBLE else View.GONE
            }
            val lp = container.layoutParams
            if (lp != null && lp.width != (if (expand) expandedPx else collapsedPx)) {
                lp.width = if (expand) expandedPx else collapsedPx
                container.layoutParams = lp
            }
            return
        }

        if (isSidebarExpanded == expand) return
        isSidebarExpanded = expand

        val targetWidth = if (expand) expandedPx else collapsedPx
        val startWidth = container.layoutParams?.width?.takeIf { it > 0 } ?: collapsedPx

        sidebarWidthAnimator?.cancel()
        if (expand) {
            // Yazılar menü genişlerken yavaşça belirir (sıkışık görünüm olmaz)
            sidebarLabelViews.forEach {
                if (it.visibility != View.VISIBLE) it.alpha = 0f
                it.visibility = View.VISIBLE
            }
        }

        sidebarWidthAnimator = ValueAnimator.ofInt(startWidth, targetWidth).apply {
            duration = 160L
            addUpdateListener { anim ->
                val value = anim.animatedValue as Int
                val lp = container.layoutParams
                if (lp != null) {
                    lp.width = value
                    container.layoutParams = lp
                }
                val f = anim.animatedFraction
                val a = if (expand) ((f - 0.35f) / 0.65f).coerceIn(0f, 1f) else (1f - f * 1.8f).coerceIn(0f, 1f)
                sidebarLabelViews.forEach { it.alpha = a }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!isSidebarExpanded) {
                        sidebarLabelViews.forEach { it.visibility = View.GONE }
                    }
                    sidebarLabelViews.forEach { it.alpha = 1f }
                }
            })
            start()
        }
    }

    private fun refreshSidebarKidsVisual() {
        val kidsOn = DashboardActivity.isKidsModeEnabled(this)
        sidebarKidsLabelView?.text = if (kidsOn) "Çocuk: AÇIK" else "Çocuk Modu"
        btnSideKids?.text = if (kidsOn) "🧸 Çocuk: AÇIK" else "🧸 Çocuk Modu"
        sidebarKidsRestyle?.invoke()
    }

    private fun toggleKidsModeFromSidebar() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val currentlyEnabled = prefs.getBoolean("kids_mode_enabled", false)
        val savedPin = prefs.getString("parental_master_pin", "") ?: ""

        fun applyKidsMode(enable: Boolean) {
            prefs.edit().putBoolean("kids_mode_enabled", enable).apply()
            clearMemoryCache()
            DashboardActivity.clearDashboardCache()
            refreshSidebarKidsVisual()
            loadData()
            Toast.makeText(
                this,
                if (enable) "🧸 Çocuk Modu AÇILDI" else "✅ Çocuk Modu KAPATILDI",
                Toast.LENGTH_SHORT
            ).show()
        }

        if (!currentlyEnabled) {
            if (savedPin.isEmpty()) {
                showCreateKidsPinDialog { applyKidsMode(true) }
            } else {
                verifyKidsMasterPin("Çocuk Modunu açmak için PIN girin.") { applyKidsMode(true) }
            }
        } else {
            verifyKidsMasterPin("Çocuk Modunu kapatmak için PIN girin.") { applyKidsMode(false) }
        }
    }

    // PIN henüz belirlenmemişse: 4 haneli PIN iki kez girilir ve kaydedilir
    private fun showCreateKidsPinDialog(onCreated: () -> Unit) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = try { Color.parseColor(getThemeFocusColor()) } catch (_: Exception) { Color.parseColor("#00E5FF") }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 36, 40, 36)
        }
        container.addView(TextView(this).apply {
            text = "🔒 Ebeveyn PIN Belirle"
            setTextColor(focusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })
        container.addView(TextView(this).apply {
            text = "Çocuk Modunu açmak ve sonra kapatmak için 4 haneli bir PIN belirleyin."
            setTextColor(dialogMutedTxt())
            textSize = 13.5f
            setPadding(0, 0, 0, 16)
        })

        fun makePinField(hintText: String): EditText = EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.GRAY)
            setTextColor(dialogPrimaryTxt())
            textSize = 16f
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(4))
            setPadding(24, 18, 24, 18)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(dialogInputBg())
                setStroke(2, focusColor)
            }
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
        }
        val pinInput = makePinField("Yeni PIN (4 hane)")
        val pinConfirm = makePinField("PIN'i tekrar girin")
        container.addView(pinInput)
        container.addView(pinConfirm)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnSave = TextView(this).apply {
            text = "✔ Kaydet ve Çocuk Modunu Aç"
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(24, 18, 24, 18)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 8 }
        }
        container.addView(btnSave)
        setupSidebarButton(btnSave) {
            val a = pinInput.text.toString().trim()
            val b = pinConfirm.text.toString().trim()
            when {
                a.length != 4 || !a.all { it.isDigit() } ->
                    Toast.makeText(this, "PIN 4 haneli bir sayı olmalı", Toast.LENGTH_SHORT).show()
                a != b ->
                    Toast.makeText(this, "❌ PIN'ler aynı değil", Toast.LENGTH_SHORT).show()
                else -> {
                    prefs.edit().putString("parental_master_pin", a).apply()
                    dialog.dismiss()
                    Toast.makeText(this, "🔒 PIN kaydedildi", Toast.LENGTH_SHORT).show()
                    onCreated()
                }
            }
        }
        dialog.show()
    }

    private fun verifyKidsMasterPin(reasonText: String, onSuccess: () -> Unit) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val savedPin = prefs.getString("parental_master_pin", "") ?: ""
        if (savedPin.isEmpty()) {
            onSuccess()
            return
        }

        val focusColor = try { Color.parseColor(getThemeFocusColor()) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 36, 40, 36)
        }

        container.addView(TextView(this).apply {
            text = "🔒 Ebeveyn PIN Doğrulama"
            setTextColor(focusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })

        container.addView(TextView(this).apply {
            text = reasonText
            setTextColor(dialogSubTxt())
            textSize = 13.5f
            setPadding(0, 0, 0, 16)
        })

        val pinInput = EditText(this).apply {
            hint = "4 haneli PIN"
            setHintTextColor(Color.GRAY)
            setTextColor(dialogPrimaryTxt())
            textSize = 16f
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(24, 18, 24, 18)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(dialogInputBg())
                setStroke(2, focusColor)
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
            gravity = Gravity.CENTER
            setPadding(24, 18, 24, 18)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16 }
        }
        setupSidebarButton(btnOk) {
            if (pinInput.text.toString().trim() == savedPin) {
                dialog.dismiss()
                onSuccess()
            } else {
                Toast.makeText(this, "❌ Hatalı PIN!", Toast.LENGTH_SHORT).show()
            }
        }
        container.addView(btnOk)
        dialog.show()
    }

    private fun showQuickUpdatePanelsDialog() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = try { Color.parseColor(getThemeFocusColor()) } catch (_: Exception) { Color.parseColor("#00E5FF") }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            applyThemedDialogBg(this)
            setPadding(40, 36, 40, 36)
        }

        container.addView(TextView(this).apply {
            text = "🔄 Hızlı Güncelle / Yenile"
            setTextColor(focusColor)
            textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })

        container.addView(TextView(this).apply {
            text = "Tüm panelleri tek seferde arka planda güncelleyebilir veya aşağıdan istediğiniz paneli seçebilirsiniz."
            setTextColor(dialogMutedTxt())
            textSize = 13f
            setPadding(0, 0, 0, 18)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.56).toInt()
            )
            clipChildren = true
            clipToPadding = true
        }
        // Kenarlarda boşluk: odaktaki satır büyürken çerçeve ve zemin kırpılmaz
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dpToPx(18), dpToPx(8), dpToPx(18), dpToPx(8))
        }
        listContainer.addView(TextView(this).apply {
            text = "⏳ Paneller yükleniyor..."
            setTextColor(dialogSubTxt())
            textSize = 15f
            setPadding(16, 20, 16, 20)
        })
        scrollView.addView(listContainer)
        container.addView(scrollView)

        val btnClose = TextView(this).apply {
            text = "✖ Kapat"
            textSize = 15f
            setPadding(24, 18, 24, 18)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
        }
        container.addView(btnClose)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setupSidebarButton(btnClose) { dialog.dismiss() }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.72).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(this@MainActivity)
            val playlists = dbHelper.getAllPlaylists()

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                listContainer.removeAllViews()

                if (playlists.isEmpty()) {
                    listContainer.addView(TextView(this@MainActivity).apply {
                        text = "Henüz kayıtlı bir panel bulunmuyor."
                        setTextColor(dialogSubTxt())
                        textSize = 15f
                        setPadding(16, 20, 16, 20)
                    })
                    return@withContext
                }

                // 1) Tüm Panelleri Tek Seferde Arka Planda Güncelle
                val btnUpdateAll = TextView(this@MainActivity).apply {
                    text = "🚀 Tüm Panelleri Güncelle (${playlists.size} Panel - Arka Planda)"
                    textSize = 15.5f
                    setPadding(24, 22, 24, 22)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 14 }
                }
                setupSidebarButton(btnUpdateAll, focusScale = 1.04f) {
                    dialog.dismiss()
                    startBulkPanelsBackgroundUpdate(playlists)
                }
                listContainer.addView(btnUpdateAll)

                // 2) Tek Tek Panel Seçimi
                playlists.forEach { pl ->
                    val alias = prefs.getString("panel_alias_${pl.id}", pl.name) ?: pl.name
                    val typeTag = pl.type.ifBlank { "PANEL" }.uppercase(Locale.US)
                    val activeMark = if (pl.id == currentPlaylistId) "✅ " else "🔄 "
                    val rowBtn = TextView(this@MainActivity).apply {
                        text = "$activeMark $alias  •  [$typeTag]"
                        textSize = 15f
                        setPadding(24, 20, 24, 20)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 10 }
                    }
                    setupSidebarButton(rowBtn, focusScale = 1.04f) {
                        dialog.dismiss()
                        try {
                            startActivityWithFade(Intent(this@MainActivity, PanelUpdateActivity::class.java).apply {
                                putExtra("PLAYLIST_ID", pl.id)
                                putExtra("PLAYLIST_NAME", alias)
                            })
                        } catch (_: Exception) {
                            Toast.makeText(this@MainActivity, "Güncelleme ekranı açılamadı", Toast.LENGTH_SHORT).show()
                        }
                    }
                    listContainer.addView(rowBtn)
                }

                btnUpdateAll.post { btnUpdateAll.requestFocus() }
            }
        }
    }

    private fun startBulkPanelsBackgroundUpdate(playlists: List<Playlist>) {
        val appContext = applicationContext
        val prefs = appContext.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        Toast.makeText(
            appContext,
            "🔄 ${playlists.size} panel arka planda güncelleniyor...",
            Toast.LENGTH_LONG
        ).show()

        DashboardActivity.setBackgroundSyncState(true, "Tüm paneller güncelleniyor (1/${playlists.size})")

        quickBulkUpdateScope.launch {
            val dbHelper = DatabaseHelper.getInstance(appContext)
            var successCount = 0

            playlists.forEachIndexed { index, playlist ->
                val alias = prefs.getString("panel_alias_${playlist.id}", playlist.name) ?: playlist.name
                val stepLabel = "(${index + 1}/${playlists.size})"
                DashboardActivity.setBackgroundSyncState(true, "$alias güncelleniyor $stepLabel")

                try {
                    val urlToFetch = playlist.urlOrPath
                    if (urlToFetch.isBlank()) return@forEachIndexed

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

                    val fetchedChannels: List<Channel> = when {
                        isStalker -> StalkerApiClient().fetchChannelsWithCategories(urlToFetch, playlist.id)
                        isXtream -> {
                            val xt = XtreamApiClient().getDataFromXtream(urlToFetch)
                            if (xt.isNotEmpty()) xt else M3uParser.parseFromUrl(urlToFetch) { _, _, _, _ -> }
                        }
                        else -> M3uParser.parseFromUrl(urlToFetch) { _, _, _, _ -> }
                    }

                    if (fetchedChannels.isNotEmpty()) {
                        dbHelper.insertChannels(playlist.id, fetchedChannels)
                        prefs.edit()
                            .remove("custom_group_order_${playlist.id}")
                            .putLong("panel_last_updated_${playlist.id}", System.currentTimeMillis())
                            .apply()
                        successCount++
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            clearMemoryCache()
            DashboardActivity.clearDashboardCache()
            DashboardActivity.setBackgroundSyncState(false)

            withContext(Dispatchers.Main) {
                Toast.makeText(
                    appContext,
                    "✅ Toplu güncelleme tamamlandı ($successCount/${playlists.size} panel güncel).",
                    Toast.LENGTH_LONG
                ).show()
                if (!isFinishing && !isDestroyed) {
                    loadData()
                }
            }
        }
    }

    private fun disableParentClipping(view: View, levels: Int = 3) {
        var currentParent = view.parent
        var depth = 0
        while (currentParent is ViewGroup && depth < levels) {
            currentParent.clipChildren = false
            currentParent.clipToPadding = false
            currentParent = currentParent.parent
            depth++
        }
    }

    private fun setupHeaderActionButton(view: View, onClick: () -> Unit) {
        disableParentClipping(view, levels = 4)
        val density = resources.displayMetrics.density
        val minPadV = (5 * density).toInt()
        (view.parent as? ViewGroup)?.let { bar ->
            if (bar.paddingTop < minPadV || bar.paddingBottom < minPadV) {
                bar.setPadding(
                    bar.paddingLeft,
                    maxOf(bar.paddingTop, minPadV),
                    bar.paddingRight,
                    maxOf(bar.paddingBottom, minPadV)
                )
            }
        }
        (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            val minMarginV = (2 * density).toInt()
            if (lp.topMargin < minMarginV || lp.bottomMargin < minMarginV) {
                lp.topMargin = maxOf(lp.topMargin, minMarginV)
                lp.bottomMargin = maxOf(lp.bottomMargin, minMarginV)
                view.layoutParams = lp
            }
        }
        setupSidebarButton(view, focusScale = 1.06f, onClick = onClick)
    }

    private fun setupSidebarButton(view: View, focusScale: Float = 1.08f, onClick: () -> Unit) {
        disableParentClipping(view, levels = 3)
        view.isFocusable = true; view.isFocusableInTouchMode = false; view.isClickable = true
        applyThemeFocusStyle(view, false)

        view.setOnClickListener { onClick() }
        view.setOnFocusChangeListener { v, hasFocus ->
            v.animate().cancel()
            if (hasFocus) {
                v.elevation = 16f
                v.translationZ = 16f
                v.animate().scaleX(focusScale).scaleY(focusScale).setDuration(130).start()
            } else {
                v.elevation = 0f
                v.translationZ = 0f
                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(130).start()
            }
            applyThemeFocusStyle(v, hasFocus)
        }
        view.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) { onClick(); true } else false
        }
    }

    private fun navigateHome() {
        startActivityWithFade(Intent(this, DashboardActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_CLEAR_TOP })
        finish()
    }

    private fun navigateToMain(contentType: String) {
        if (currentPlaylistId > 0L) {
            getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                .edit().putLong("last_active_playlist_id", currentPlaylistId).apply()
        }
        startActivityWithFade(Intent(this, MainActivity::class.java).apply {
            putExtra("SELECTED_TYPE", contentType)
            if (currentPlaylistId > 0L) putExtra("PLAYLIST_ID", currentPlaylistId)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
        })
        finish()
    }

    override fun onResume() {
        super.onResume()
        WallpaperThemeManager.applyBackground(this)
        enforceNormalColorAndBrightness()
        txtMainTitle.setTextColor(WallpaperThemeManager.getPrimaryTextColor(this))
        styleHeaderClockWeatherBadge()
        updateHeaderClockNow()
        loadHeaderWeatherIfNeeded()
        allowSidebarExpandByUser = false
        setSidebarExpanded(false, immediate = true)
        if (currentContentType == ContentType.LIVE) {
            miniPlayerView.visibility = View.VISIBLE
            epgSideContainer?.let { buildEpgSidePanel(it, resources.displayMetrics.density) }
            if (miniExoPlayer == null) {
                setupMiniPlayer()
            } else {
                miniPlayerView.player = miniExoPlayer
            }
            val resumeUrl = currentFocusedChannel?.streamUrl ?: currentMiniStreamUrl
            if (!isMiniPausedByUser && resumeUrl.isNotEmpty() && !isManualPreview()) {
                if (returningFromPlayerUrl != null) {
                    // Tam ekrandan dönüş: önce ekran açılsın, tam ekran bağlantısı kapansın; sonra mini başlasın
                    miniPreviewRunnable?.let { miniPlayerHandler.removeCallbacks(it) }
                    miniPreviewRunnable = Runnable {
                        if (!isFinishing && !isDestroyed && !isOpeningPlayer) playMiniPreview(resumeUrl)
                    }
                    miniPlayerHandler.postDelayed(miniPreviewRunnable!!, 350)
                } else {
                    playMiniPreview(resumeUrl)
                }
            } else {
                miniExoPlayer?.playWhenReady = false
                updateMiniPlayPauseButtonState()
            }
        }
        isOpeningPlayer = false
        val returnedUrl = returningFromPlayerUrl
        returningFromPlayerUrl = null
        if (hasTriggeredInitialLoad) {
            hasTriggeredInitialLoad = false
        } else if (returnedUrl != null && currentContentType == ContentType.LIVE && currentLoadedChannels.isNotEmpty()) {
            // Tam ekrandan döndük: listeyi yeniden yükleme, kaldığın kanalda kal
            restoreFocusAfterPlayer(returnedUrl)
        } else {
            loadData()
        }
    }

    private fun restoreFocusAfterPlayer(clickedUrl: String) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val lastWatched = prefs.getString("last_watched_channel_url", "") ?: ""
        prefs.edit().remove("last_watched_channel_url").apply()
        val targetUrl = if (lastWatched.isNotEmpty()) lastWatched else clickedUrl
        var idx = currentLoadedChannels.indexOfFirst { it.streamUrl == targetUrl }
        if (idx == -1) idx = currentLoadedChannels.indexOfFirst { it.streamUrl == clickedUrl }
        if (idx == -1) return

        updateRightPanelPreview(currentLoadedChannels[idx])
        val lm = recyclerViewChannels.layoutManager as? LinearLayoutManager
        recyclerViewChannels.post {
            lm?.scrollToPositionWithOffset(idx, (recyclerViewChannels.height / 2) - 60)
                ?: recyclerViewChannels.scrollToPosition(idx)
            recyclerViewChannels.postDelayed({
                recyclerViewChannels.findViewHolderForAdapterPosition(idx)?.itemView?.requestFocus()
            }, 60)
        }
    }

    // 0 = kanalda gezinirken ön izleme otomatik oynar, 1 = ön izleme yalnızca OK tuşuyla başlar
    private fun miniPreviewVolume(): Float {
        return if (getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getBoolean("live_preview_muted", false)) 0f else 1f
    }

    private fun miniPreviewDelayMs(): Long {
        return when (getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("live_preview_delay_index", 1)) {
            0 -> 0L
            2 -> 600L
            3 -> 1200L
            else -> 220L
        }
    }

    private fun isManualPreview(): Boolean {
        return getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("live_preview_mode", 0) == 1
    }

    private fun openLiveChannelFullscreen(clickedChannel: Channel) {
        if (isOpeningPlayer) return
        isOpeningPlayer = true
        val targetUrl = clickedChannel.streamUrl ?: ""
        returningFromPlayerUrl = targetUrl
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .edit().putString("last_watched_channel_url", targetUrl).apply()

        // Mini oynatıcıyı tamamen sustur, durdur, serbest bırak ve yüzeyini gizle
        stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
        try {
            miniPlayerView.visibility = View.INVISIBLE
        } catch (_: Exception) {}

        val playerIntent = Intent(this@MainActivity, PlayerActivity::class.java).apply {
            putExtra("url", targetUrl)
            putExtra("VIDEO_ID", clickedChannel.title)
            putExtra("PLAYLIST_ID", if (clickedChannel.playlistId > 0L) clickedChannel.playlistId else currentPlaylistId)
            putExtra("GROUP_NAME", clickedChannel.groupTitle ?: currentSelectedCategory ?: "Genel")
            putExtra("CONTENT_TYPE", "LIVE")
        }

        // Donanım çözücüsünün tamamen serbest kalması için 220 ms sonra tam ekran oynatıcıyı aç
        miniPlayerHandler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            startActivity(playerIntent)
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }, 220L)
    }

    override fun onPause() {
        super.onPause()
        stopMiniPlayerCompletely(clearSurface = true, releasePlayer = false)
    }

    override fun onStart() {
        super.onStart()
        startHeaderClock()
        if (txtSideStatus != null) startSideTick()
    }

    override fun onStop() {
        super.onStop()
        stopHeaderClock()
        stopSideTick()
        stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopHeaderClock()
        weatherFetchJob?.cancel()
        stopSideTick()
        dataLoadJob?.cancel()
        categoryLoadJob?.cancel()
        progressiveRenderJob?.cancel()
        sidebarWidthAnimator?.cancel()
        activityIoScope.cancel()
        stopMiniPlayerCompletely(clearSurface = true, releasePlayer = true)
    }

    // ── Canlı TV: panele odaklanınca/tıklayınca "Tüm Kanallar" yerine KULLANICININ SIRALADIĞI İLK GRUP açılır ──
    // Kapatmak için IPTV_Prefs içindeki "live_panel_open_first_group" değeri false yapılır (varsayılan: açık).
    private fun liveDefaultKey(playlistId: Long): String =
        "${playlistId}_${DashboardActivity.isKidsModeEnabled(this)}"

    private fun computeFirstVisibleLiveGroup(playlistId: Long): String? {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("live_panel_open_first_group", true)) return null
        val allPrefs = prefs.all
        val kidsActive = DashboardActivity.isKidsModeEnabled(this)
        val hidden = allPrefs.keys
            .filter { it.startsWith("group_visible_${playlistId}_") && allPrefs[it] == false }
            .map { it.removePrefix("group_visible_${playlistId}_") }
            .toSet()
        val catOrderStr = prefs.getString("custom_group_order_$playlistId", "") ?: ""
        val catOrderMap = if (catOrderStr.isNotEmpty()) {
            catOrderStr.split(",").withIndex().associate { it.value to it.index }
        } else emptyMap()
        val rawCats = DatabaseHelper.getInstance(this)
            .getFilteredCategoriesByType(this, playlistId, ContentType.LIVE).toList()
        return rawCats
            .filter { !hidden.contains(it) && (!kidsActive || DashboardActivity.matchesKidsContent(this, it, null)) }
            .sortedWith(
                compareBy(
                    { allPrefs["group_pinned_${playlistId}_$it"] != true },
                    { catOrderMap[it] ?: Int.MAX_VALUE },
                    { DatabaseHelper.getGroupPriorityRank(it) }
                )
            )
            .firstOrNull()
    }

    private fun applyPanelDefaultCategory(playlistId: Long, group: String) {
        if (currentContentType != ContentType.LIVE) return
        val alreadyShowing = playlistId == currentPlaylistId &&
                currentSelectedCategory == group &&
                currentLoadedChannels.isNotEmpty()
        if (alreadyShowing) return
        currentPlaylistId = playlistId
        currentSelectedCategory = group
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .edit().putLong("last_active_playlist_id", playlistId).apply()
        loadChannelsForCategory(playlistId, group)
    }

    private fun showPanelDefaultChannels(playlistId: Long) {
        val key = liveDefaultKey(playlistId)
        val cachedGroup = cachedFirstLiveGroup[key]
        if (cachedGroup != null) {
            applyPanelDefaultCategory(playlistId, cachedGroup)
            return
        }
        activityIoScope.launch {
            val group = try { computeFirstVisibleLiveGroup(playlistId) } catch (_: Exception) { null } ?: "Tüm Kanallar"
            cachedFirstLiveGroup[key] = group
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed || lastFocusedHeaderPlaylistId != playlistId) return@withContext
                applyPanelDefaultCategory(playlistId, group)
            }
        }
    }

    private fun setupPanelAdapter() {
        panelAdapter = PanelAdapter(
            items = panelItems,
            onHeaderClick = { position, header ->
                val previousPlaylistForToggle = currentPlaylistId
                lastFocusedCategoryPosition = position
                currentPlaylistId = header.playlistId
                getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .edit().putLong("last_active_playlist_id", header.playlistId).apply()
                val liveDefaultCategory = cachedFirstLiveGroup[liveDefaultKey(header.playlistId)] ?: "Tüm Kanallar"
                val channelsAlreadyShown = currentContentType == ContentType.LIVE &&
                        previousPlaylistForToggle == header.playlistId &&
                        currentSelectedCategory == liveDefaultCategory &&
                        currentLoadedChannels.isNotEmpty()
                currentSelectedCategory = if (currentContentType == ContentType.LIVE) liveDefaultCategory else "⭐ Favoriler"
                val willExpand = !(expandedHeadersMap[header.playlistId] ?: false)
                expandedHeadersMap.clear()
                expandedHeadersMap[header.playlistId] = willExpand
                header.isExpanded = willExpand
                // Kanallar zaten ekrandaysa yalnızca grup listesini yenile: panel anında açılır ve odak başlıkta kalır
                loadDataWithFocus(header.playlistId, reloadChannels = !channelsAlreadyShown)
            },
            onCategoryClick = { position, playlistId, categoryName ->
                lastFocusedCategoryPosition = position
                currentPlaylistId = playlistId
                getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .edit().putLong("last_active_playlist_id", playlistId).apply()
                currentSelectedCategory = categoryName
                loadChannelsForCategory(playlistId, categoryName)
            },
            onPanelActionChanged = { updatedPlaylistId ->
                clearMemoryCache()
                loadDataWithFocus(updatedPlaylistId)
            },
            onHeaderFocus = { position, header ->
                if (currentContentType == ContentType.LIVE) {
                    lastFocusedCategoryPosition = position
                    lastFocusedHeaderPlaylistId = header.playlistId
                    showPanelDefaultChannels(header.playlistId)
                }
            }
        )
        recyclerViewCategories.adapter = panelAdapter
    }

    private fun loadData() { loadDataWithFocus(null) }

    private fun loadDataWithFocus(focusPlaylistId: Long?, reloadChannels: Boolean = true) {
        dataLoadJob?.cancel()
        dataLoadJob = activityIoScope.launch {
            try {
                val dbHelper = DatabaseHelper.getInstance(this@MainActivity)
                val playlists = dbHelper.getAllPlaylists()
                if (playlists.isEmpty()) return@launch
                playlists.forEach { if (it.urlOrPath.isNotBlank()) playlistUrlById[it.id] = it.urlOrPath }

                val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                val allPrefs = prefs.all
                val kidsActive = DashboardActivity.isKidsModeEnabled(this@MainActivity)
                val customOrderStr = prefs.getString("custom_panel_order", "") ?: ""
                val orderMap = if (customOrderStr.isNotEmpty()) {
                    customOrderStr.split(",").mapNotNull { it.toLongOrNull() }.withIndex().associate { it.value to it.index }
                } else emptyMap()

                val filteredPlaylists = playlists.filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }
                    .sortedWith(compareBy({ !prefs.getBoolean("panel_pinned_${it.id}", false) }, { orderMap[it.id] ?: Int.MAX_VALUE }))

                if (filteredPlaylists.isEmpty()) return@launch

                val savedActivePl = prefs.getLong("last_active_playlist_id", -1L)
                if (currentPlaylistId == -1L || filteredPlaylists.none { it.id == currentPlaylistId }) {
                    currentPlaylistId = filteredPlaylists.firstOrNull { it.id == savedActivePl }?.id
                        ?: filteredPlaylists.firstOrNull { it.isActive == 1 }?.id
                                ?: filteredPlaylists.first().id
                }
                prefs.edit().putLong("last_active_playlist_id", currentPlaylistId).apply()
                cachedMainPlaylistUrl = filteredPlaylists.firstOrNull { it.id == currentPlaylistId }?.urlOrPath ?: ""

                if (expandedHeadersMap.isEmpty()) {
                    expandedHeadersMap[currentPlaylistId] = true
                }

                val hiddenGroups = allPrefs.keys.filter { it.startsWith("group_visible_${currentPlaylistId}_") && allPrefs[it] == false }.map { it.removePrefix("group_visible_${currentPlaylistId}_") }.toSet()

                val newPanelItems = mutableListOf<PanelItem>()
                var targetPosition = -1
                var activeHeaderPos = -1
                var matchedSelectedPos = -1
                var firstVisibleVodCategory: String? = null
                var firstVisibleVodCategoryPos = -1

                filteredPlaylists.forEach { playlist ->
                    val customName = prefs.getString("panel_alias_${playlist.id}", playlist.name) ?: playlist.name
                    val isExpanded = expandedHeadersMap[playlist.id] ?: false
                    if (playlist.id == currentPlaylistId) activeHeaderPos = newPanelItems.size
                    if (focusPlaylistId != null && playlist.id == focusPlaylistId) targetPosition = newPanelItems.size

                    newPanelItems.add(
                        PanelItem.Header(
                            playlist.id,
                            customName,
                            isExpanded,
                            isHighlighted = isExpanded || (focusPlaylistId != null && playlist.id == focusPlaylistId)
                        )
                    )
                }

                filteredPlaylists.forEach { playlist ->
                    val isExpanded = expandedHeadersMap[playlist.id] ?: false
                    if (isExpanded) {
                        val plHiddenGroups = allPrefs.keys
                            .filter { it.startsWith("group_visible_${playlist.id}_") && allPrefs[it] == false }
                            .map { it.removePrefix("group_visible_${playlist.id}_") }
                            .toSet()

                        val allPlChannels = dbHelper.getFilteredChannelsByType(this@MainActivity, playlist.id, currentContentType)
                            .filter {
                                val grp = it.groupTitle ?: "Genel"
                                !plHiddenGroups.contains(grp) && (!kidsActive || DashboardActivity.matchesKidsContent(this@MainActivity, grp, it.title))
                            }
                        val groupCounts = allPlChannels.groupingBy { it.groupTitle ?: "Genel" }.eachCount()

                        if (!prefs.getBoolean("favorites_hidden_${playlist.id}", false)) {
                            val pinnedTitles = allPrefs.keys
                                .filter { it.startsWith("channel_pinned_${playlist.id}_") && allPrefs[it] == true }
                                .map { it.removePrefix("channel_pinned_${playlist.id}_") }
                                .toSet()
                            val favCount = allPlChannels.count { pinnedTitles.contains(it.title) || it.isFavorite }
                            newPanelItems.add(PanelItem.Category(playlist.id, "⭐ Favoriler", favCount))
                            if (playlist.id == currentPlaylistId && currentSelectedCategory == "⭐ Favoriler") {
                                matchedSelectedPos = newPanelItems.size - 1
                            }
                        }
                        val catOrderStr = prefs.getString("custom_group_order_${playlist.id}", "") ?: ""
                        val catOrderMap = if (catOrderStr.isNotEmpty()) {
                            catOrderStr.split(",").withIndex().associate { it.value to it.index }
                        } else emptyMap()

                        // Akıllı grup önceliği: TR Ulusal -> TR 4K/UHD/RAW -> Pazartesi..Pazar -> Diğer TR -> Yabancı
                        val catsCacheKey = "${currentContentType.name}_${playlist.id}_$kidsActive"
                        val rawCats = (if (!reloadChannels) cachedCategoryNames[catsCacheKey] else null)
                            ?: dbHelper.getFilteredCategoriesByType(this@MainActivity, playlist.id, currentContentType).toList()
                        cachedCategoryNames[catsCacheKey] = rawCats
                        val sortedCats = rawCats
                            .filter { !plHiddenGroups.contains(it) && (!kidsActive || DashboardActivity.matchesKidsContent(this@MainActivity, it, null)) }
                            .sortedWith(
                                compareBy(
                                    { allPrefs["group_pinned_${playlist.id}_$it"] != true },
                                    { catOrderMap[it] ?: Int.MAX_VALUE },
                                    { DatabaseHelper.getGroupPriorityRank(it) }
                                )
                            )

                        sortedCats.forEach { cat ->
                            if (playlist.id == currentPlaylistId && firstVisibleVodCategory == null) {
                                firstVisibleVodCategory = cat
                                firstVisibleVodCategoryPos = newPanelItems.size
                            }
                            newPanelItems.add(PanelItem.Category(playlist.id, cat, groupCounts[cat] ?: 0))
                            if (playlist.id == currentPlaylistId && currentSelectedCategory == cat) {
                                matchedSelectedPos = newPanelItems.size - 1
                            }
                        }
                    }
                }

                if (currentContentType != ContentType.LIVE && currentSelectedCategory == null && firstVisibleVodCategory != null) {
                    currentSelectedCategory = firstVisibleVodCategory
                    matchedSelectedPos = firstVisibleVodCategoryPos
                } else if (currentContentType == ContentType.LIVE && currentSelectedCategory == null &&
                    firstVisibleVodCategory != null && prefs.getBoolean("live_panel_open_first_group", true)
                ) {
                    // Canlı TV ilk açılış: kullanıcının sıraladığı ilk grubu sağda göster
                    currentSelectedCategory = firstVisibleVodCategory
                    matchedSelectedPos = firstVisibleVodCategoryPos
                    cachedFirstLiveGroup[liveDefaultKey(currentPlaylistId)] = firstVisibleVodCategory!!
                }

                val panelKey = getPanelCacheKey()
                cachedPanelItems[panelKey] = newPanelItems.toList()
                currentSelectedCategory?.let { cachedDefaultCategory[panelKey] = it }

                // 1. aşama: grupları kanallar yüklenmeden hemen ekrana getir
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    panelItems.clear()
                    panelItems.addAll(newPanelItems)
                    if (matchedSelectedPos != -1) {
                        lastFocusedCategoryPosition = matchedSelectedPos
                    }
                    panelAdapter.notifyDataSetChanged()
                    if (targetPosition != -1) {
                        val centerOffset = (recyclerViewCategories.height / 2 - dpToPx(24)).coerceAtLeast(0)
                        (recyclerViewCategories.layoutManager as? LinearLayoutManager)
                            ?.scrollToPositionWithOffset(targetPosition, centerOffset)
                            ?: recyclerViewCategories.scrollToPosition(targetPosition)
                        recyclerViewCategories.post {
                            recyclerViewCategories.layoutManager?.findViewByPosition(targetPosition)?.requestFocus()
                                ?: recyclerViewCategories.findViewHolderForAdapterPosition(targetPosition)?.itemView?.requestFocus()
                        }
                    }
                }

                if (!reloadChannels) return@launch

                val targetCategory = currentSelectedCategory ?: "Tüm Kanallar"
                val cacheKey = getCategoryCacheKey(currentPlaylistId, targetCategory)

                var channels: List<Channel> = when {
                    currentSelectedCategory != null && currentSelectedCategory != "Tüm Kanallar" -> {
                        if (currentSelectedCategory == "⭐ Favoriler") {
                            val pinnedTitles = allPrefs.keys.filter { it.startsWith("channel_pinned_${currentPlaylistId}_") && allPrefs[it] == true }.map { it.removePrefix("channel_pinned_${currentPlaylistId}_") }.toSet()
                            dbHelper.getFavoriteChannels(currentPlaylistId, pinnedTitles, 200)
                                .filter { it.contentType == currentContentType && (pinnedTitles.contains(it.title) || it.isFavorite) }
                        } else {
                            dbHelper.getChannelsByGroup(currentPlaylistId, currentContentType, currentSelectedCategory!!)
                        }
                    }
                    else -> dbHelper.getFilteredChannelsByType(this@MainActivity, currentPlaylistId, currentContentType)
                }

                channels = channels.filter {
                    val grp = it.groupTitle ?: "Genel"
                    !hiddenGroups.contains(grp) && (!kidsActive || DashboardActivity.matchesKidsContent(this@MainActivity, grp, it.title))
                }
                val sortedChannels = sortChannelsInBackground(channels)
                cachedCategoryChannels[cacheKey] = sortedChannels

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    applyChannelAdapterFast(channels, sortedChannels)

                    val lastWatchedUrl = prefs.getString("last_watched_channel_url", "")
                    if (currentContentType == ContentType.LIVE && sortedChannels.isNotEmpty()) {
                        val idx = if (lastWatchedUrl!!.isNotEmpty()) sortedChannels.indexOfFirst { it.streamUrl == lastWatchedUrl } else 0
                        val finalIdx = if (idx != -1) idx else 0
                        updateRightPanelPreview(sortedChannels[finalIdx])
                        recyclerViewChannels.scrollToPosition(finalIdx)
                        Handler(Looper.getMainLooper()).postDelayed({
                            recyclerViewChannels.findViewHolderForAdapterPosition(finalIdx)?.itemView?.requestFocus()
                        }, 200)
                        prefs.edit().remove("last_watched_channel_url").apply()
                    } else if (currentContentType != ContentType.LIVE && !hasAppliedInitialVodFocus && panelItems.isNotEmpty()) {
                        hasAppliedInitialVodFocus = true
                        val focusPos = when {
                            activeHeaderPos in panelItems.indices -> activeHeaderPos
                            matchedSelectedPos in panelItems.indices -> matchedSelectedPos
                            else -> 0
                        }
                        lastFocusedCategoryPosition = focusPos
                        recyclerViewCategories.scrollToPosition(focusPos)
                        recyclerViewCategories.postDelayed({
                            recyclerViewCategories.layoutManager?.findViewByPosition(focusPos)?.requestFocus()
                                ?: recyclerViewCategories.findViewHolderForAdapterPosition(focusPos)?.itemView?.requestFocus()
                                ?: recyclerViewCategories.requestFocus()
                        }, 120)
                    }
                }
            } catch (e: Exception) { e.printStackTrace() }
        }
    }

    private fun loadChannelsForCategory(playlistId: Long, categoryName: String) {
        categoryLoadJob?.cancel()

        // Önbellekte bu kategori varsa anında ekrana bas
        val cacheKey = getCategoryCacheKey(playlistId, categoryName)
        val cached = cachedCategoryChannels[cacheKey]
        if (!cached.isNullOrEmpty()) {
            applyChannelAdapterFast(cached, cached)
            if (currentContentType == ContentType.LIVE) {
                updateRightPanelPreview(cached.first())
                recyclerViewChannels.scrollToPosition(0)
            }
        }

        categoryLoadJob = activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(this@MainActivity)
            val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val allPrefs = prefs.all
            val kidsActive = DashboardActivity.isKidsModeEnabled(this@MainActivity)
            val plUrl = playlistUrlById[playlistId] ?: (dbHelper.getAllPlaylists().firstOrNull { it.id == playlistId }?.urlOrPath ?: "").also {
                if (it.isNotBlank()) playlistUrlById[playlistId] = it
            }
            val hiddenGroups = allPrefs.keys.filter { it.startsWith("group_visible_${playlistId}_") && allPrefs[it] == false }.map { it.removePrefix("group_visible_${playlistId}_") }.toSet()

            val rawChannels = if (categoryName == "⭐ Favoriler") {
                val pinnedTitles = allPrefs.keys.filter { it.startsWith("channel_pinned_${playlistId}_") && allPrefs[it] == true }.map { it.removePrefix("channel_pinned_${playlistId}_") }.toSet()
                dbHelper.getFavoriteChannels(playlistId, pinnedTitles, 200)
                    .filter { it.contentType == currentContentType && (pinnedTitles.contains(it.title) || it.isFavorite) }
            } else if (categoryName == "Tüm Kanallar") {
                dbHelper.getFilteredChannelsByType(this@MainActivity, playlistId, currentContentType)
            } else {
                dbHelper.getChannelsByGroup(playlistId, currentContentType, categoryName)
            }

            val channels = rawChannels.filter {
                val grp = it.groupTitle ?: "Genel"
                !hiddenGroups.contains(grp) && (!kidsActive || DashboardActivity.matchesKidsContent(this@MainActivity, grp, it.title))
            }
            val sortedChannels = sortChannelsInBackground(channels)
            cachedCategoryChannels[cacheKey] = sortedChannels

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (plUrl.isNotBlank()) cachedMainPlaylistUrl = plUrl
                if (cached == null || cached.size != sortedChannels.size) {
                    applyChannelAdapterFast(channels, sortedChannels)
                    if (currentContentType == ContentType.LIVE && sortedChannels.isNotEmpty()) {
                        updateRightPanelPreview(sortedChannels.first())
                        recyclerViewChannels.scrollToPosition(0)
                    }
                }
            }
        }
    }

    private fun getLiveTurkishPriorityRank(channel: Channel, groupRankCache: HashMap<String, Int>): Int {
        val groupName = channel.groupTitle ?: "Genel"
        val baseRank = groupRankCache.getOrPut(groupName) {
            DatabaseHelper.getGroupPriorityRank(groupName)
        }
        if (baseRank < 60) return baseRank
        val title = channel.title
        if (isTurkishPriorityText(title)) return 26
        val upper = title.uppercase(Locale("tr", "TR"))
        if (upper.startsWith("TRT ") || upper.startsWith("ATV") || upper.startsWith("KANAL D") ||
            upper.startsWith("SHOW TV") || upper.startsWith("STAR TV") || upper.startsWith("NOW ") ||
            upper.startsWith("TV8") || upper.startsWith("TV 8") || upper.startsWith("KANAL 7") ||
            upper.startsWith("BEYAZ TV") || upper.startsWith("CNN TURK") || upper.startsWith("CNN TÜRK") ||
            upper.startsWith("HABERTURK") || upper.startsWith("HABERTÜRK") || upper.startsWith("NTV") ||
            upper.startsWith("A HABER") || upper.startsWith("HALK TV") || upper.startsWith("SOZCU") ||
            upper.startsWith("SÖZCÜ") || upper.startsWith("TEVE2") || upper.startsWith("TV100")
        ) {
            return 26
        }
        return baseRank
    }

    private fun sortChannelsInBackground(channelList: List<Channel>): List<Channel> {
        if (channelList.size <= 1) return channelList
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val orderMapCache = HashMap<String, Map<String, Int>>()
        var hasAnyCustomOrder = false

        for (channel in channelList) {
            val groupName = channel.groupTitle ?: "Genel"
            if (!orderMapCache.containsKey(groupName)) {
                val str = prefs.getString("custom_channel_order_${channel.playlistId}_$groupName", "") ?: ""
                val map = if (str.isNotEmpty()) {
                    hasAnyCustomOrder = true
                    str.split(",").withIndex().associate { it.value to it.index }
                } else emptyMap()
                orderMapCache[groupName] = map
            }
        }

        val isPanelWideLiveView = (currentContentType == ContentType.LIVE &&
                (currentSelectedCategory == null || currentSelectedCategory == "Tüm Kanallar"))

        var sortedChannelList = if (isPanelWideLiveView) {
            val groupRankCache = HashMap<String, Int>(128)
            channelList.sortedWith(
                compareBy<Channel> { getLiveTurkishPriorityRank(it, groupRankCache) }
                    .thenBy { channel ->
                        val groupName = channel.groupTitle ?: "Genel"
                        orderMapCache[groupName]?.get(channel.title) ?: Int.MAX_VALUE
                    }
            )
        } else if (hasAnyCustomOrder) {
            channelList.sortedBy { channel ->
                val groupName = channel.groupTitle ?: "Genel"
                orderMapCache[groupName]?.get(channel.title) ?: Int.MAX_VALUE
            }
        } else {
            channelList
        }

        if (currentContentType != ContentType.LIVE) {
            val sortMode = prefs.getInt("vod_sort_mode", 0)
            if (sortMode != 0) {
                val trLocale = Locale("tr", "TR")
                sortedChannelList = when (sortMode) {
                    1 -> sortedChannelList.sortedByDescending { it.id }
                    2 -> sortedChannelList.sortedBy { it.id }
                    3 -> sortedChannelList.sortedBy { it.title.lowercase(trLocale) }
                    4 -> sortedChannelList.sortedByDescending { it.title.lowercase(trLocale) }
                    5 -> sortedChannelList.sortedByDescending { extractImdbRating(it.title) }
                    // Yılı olmayanlar her iki sıralamada da en sonda kalır
                    6 -> sortedChannelList.sortedWith(compareBy<Channel> { extractYear(it.title) == 0 }.thenByDescending { extractYear(it.title) })
                    7 -> sortedChannelList.sortedWith(compareBy<Channel> { extractYear(it.title) == 0 }.thenBy { extractYear(it.title) })
                    else -> sortedChannelList
                }
            }
        }

        return sortedChannelList
    }

    private fun applyChannelAdapterFast(rawList: List<Channel>, sortedChannelList: List<Channel>) {
        progressiveRenderJob?.cancel()
        // RecyclerView yalnızca ekrandaki kartları çizdiği için tek seferde tam listeyi vermek
        // çift adaptör kurulumundan ve odak sıçramasından kurtarır
        applyChannelAdapter(rawList, sortedChannelList)
    }

    private fun applyChannelAdapter(rawList: List<Channel>, sortedChannelList: List<Channel>) {
        // Odak listede ise konumu hatırlayıp yeni liste hazır olunca geri veriyoruz.
        val prevFocus = currentFocus
        val focusedPosInList = if (currentContentType != ContentType.LIVE && prevFocus != null &&
            isDescendantOf(prevFocus, recyclerViewChannels)
        ) {
            recyclerViewChannels.findContainingViewHolder(prevFocus)?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
        } else RecyclerView.NO_POSITION

        // Odak afişlerden gruba/menüye kaçarken ara geçişte tetiklenen odakları bastır
        if (focusedPosInList != RecyclerView.NO_POSITION) {
            recyclerViewCategories.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            sidebarContainer?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }

        rawLoadedChannels = rawList
        currentLoadedChannels = sortedChannelList
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)

        if (currentContentType == ContentType.LIVE) {
            if (recyclerViewChannels.layoutManager !is CenterLinearLayoutManager) {
                recyclerViewChannels.layoutManager = CenterLinearLayoutManager(this)
            }
            layoutRightPanel.visibility = View.VISIBLE

            recyclerViewChannels.adapter = LiveChannelAdapter(
                channelList = sortedChannelList,
                onChannelClick = { clickedChannel ->
                    val alreadyPreviewing = currentMiniStreamUrl == clickedChannel.streamUrl &&
                            miniExoPlayer?.playWhenReady == true
                    if (isManualPreview() && !alreadyPreviewing) {
                        // İlk OK: ön izlemeyi başlat. Aynı kanalda ikinci OK: tam ekran
                        isMiniPausedByUser = false
                        playMiniPreview(clickedChannel.streamUrl)
                    } else {
                        openLiveChannelFullscreen(clickedChannel)
                    }
                },
                onChannelFocus = { focusedChannel ->
                    currentFocusedChannel = focusedChannel
                    updateRightPanelPreview(focusedChannel)
                },
                playlistUrl = cachedMainPlaylistUrl,
                timeShiftHours = NotificationCenterManager.getPanelTimeShift(this, currentPlaylistId),
                epgEnabled = prefs.getBoolean("epg_enabled", true)
            )
            recyclerViewCategories.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            sidebarContainer?.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        } else {
            val columnCount = when (prefs.getInt("vod_grid_columns", 1)) { 0 -> 4; 1 -> 5; 2 -> 6; else -> 5 }
            val currentLm = recyclerViewChannels.layoutManager
            if (currentLm !is CenterGridLayoutManager || currentLm.spanCount != columnCount) {
                recyclerViewChannels.layoutManager = CenterGridLayoutManager(this, columnCount)
            }
            layoutRightPanel.visibility = View.GONE

            recyclerViewChannels.adapter = VodAdapter(
                sortedChannelList,
                { clickedVod ->
                    if (currentContentType == ContentType.SERIES) {
                        startActivityWithFade(Intent(this@MainActivity, SeriesDetailActivity::class.java).apply {
                            putExtra("SERIES_NAME", clickedVod.title)
                            putExtra("SERIES_ID", clickedVod.streamUrl?.substringAfterLast("/") ?: "")
                            putExtra("PLAYLIST_ID", currentPlaylistId)
                        })
                    } else {
                        startActivityWithFade(Intent(this@MainActivity, PlayerActivity::class.java).apply {
                            putExtra("url", clickedVod.streamUrl)
                            putExtra("VIDEO_ID", clickedVod.title)
                            putExtra("PLAYLIST_ID", currentPlaylistId)
                            putExtra("GROUP_NAME", clickedVod.groupTitle ?: currentSelectedCategory ?: "Genel")
                            putExtra("CONTENT_TYPE", "MOVIE")
                        })
                    }
                },
                { focusedVod ->
                },
                defaultPlaylistId = currentPlaylistId
            )
            recyclerViewCategories.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            sidebarContainer?.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            if (focusedPosInList != RecyclerView.NO_POSITION && focusedPosInList < sortedChannelList.size) {
                recyclerViewChannels.post {
                    recyclerViewChannels.scrollToPosition(focusedPosInList)
                    recyclerViewChannels.post {
                        recyclerViewChannels.findViewHolderForAdapterPosition(focusedPosInList)?.itemView?.requestFocus()
                    }
                }
            }
        }
    }
}