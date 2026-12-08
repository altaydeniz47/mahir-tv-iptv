package com.example.proje2

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SeriesDetailActivity : BaseActivity() {

    companion object {
        private val detailsCache = mutableMapOf<String, SeriesDetailsResult>()
    }

    private lateinit var imgBackgroundPoster: ImageView
    private lateinit var imgSmallPoster: ImageView
    private lateinit var txtSeriesTitle: TextView
    private lateinit var layoutSeriesMeta: LinearLayout
    private lateinit var txtSeriesImdb: TextView
    private lateinit var txtSeriesMeta: TextView
    private lateinit var txtSeriesPlot: TextView
    private lateinit var btnPlayNow: Button
    private lateinit var btnAddToList: Button
    private lateinit var btnExternalPlayer: Button
    private var btnFollowSeries: Button? = null
    private lateinit var scrollSeasonTabs: HorizontalScrollView
    private lateinit var layoutSeasonTabs: LinearLayout
    private lateinit var rvSeasons: RecyclerView
    private var selectedSeasonKey: String = ""
    private val seasonTabButtons = linkedMapOf<String, TextView>()

    private var loadingOverlay: FrameLayout? = null

    private var playlistId: Long = -1L
    private var seriesName: String? = null
    private var seriesId: String = ""
    private var firstEpisode: Channel? = null
    private var allLoadedEpisodes: List<Channel> = emptyList()

    private val activityIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var resolvedBaseSeriesName: String = ""
    private var themeFocusColor: Int = Color.parseColor("#00E5FF")
    private var themeStrokeWidth: Int = 5

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_series_detail)
        enableImmersiveFullscreen()

        applyAppTheme()

        playlistId = intent.getLongExtra("PLAYLIST_ID", -1L)
        seriesName = intent.getStringExtra("SERIES_NAME")
        seriesId = intent.getStringExtra("SERIES_ID") ?: ""

        imgBackgroundPoster = findViewById(R.id.imgBackgroundPoster)
        imgSmallPoster = findViewById(R.id.imgSmallPoster)
        txtSeriesTitle = findViewById(R.id.txtSeriesTitle)
        layoutSeriesMeta = findViewById(R.id.layoutSeriesMeta)
        txtSeriesImdb = findViewById(R.id.txtSeriesImdb)
        txtSeriesMeta = findViewById(R.id.txtSeriesMeta)
        txtSeriesPlot = findViewById(R.id.txtSeriesPlot)
        btnPlayNow = findViewById(R.id.btnPlayNow)
        btnAddToList = findViewById(R.id.btnAddToList)
        btnExternalPlayer = findViewById(R.id.btnExternalPlayer)
        scrollSeasonTabs = findViewById(R.id.scrollSeasonTabs)
        layoutSeasonTabs = findViewById(R.id.layoutSeasonTabs)
        rvSeasons = findViewById(R.id.rvSeasons)

        findViewById<ScrollView>(R.id.scrollLeftActions)?.apply {
            clipChildren = false
            clipToPadding = false
        }
        findViewById<LinearLayout>(R.id.layoutLeftActions)?.apply {
            clipChildren = false
            clipToPadding = false
        }

        setupCinematicBackdrop()

        imgSmallPoster.background = GradientDrawable().apply {
            cornerRadius = 16f
            setStroke(3, themeFocusColor)
            setColor(Color.parseColor("#12121A"))
        }
        imgSmallPoster.clipToOutline = true
        imgSmallPoster.setPadding(3, 3, 3, 3)
        imgSmallPoster.elevation = 16f

        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        txtSeriesTitle.setTextColor(WallpaperThemeManager.getPrimaryTextColor(this))
        if (isLight) {
            txtSeriesTitle.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        } else {
            txtSeriesTitle.setShadowLayer(8f, 0f, 3f, Color.BLACK)
        }
        txtSeriesMeta.setTextColor(WallpaperThemeManager.getSecondaryTextColor(this))
        txtSeriesPlot.setTextColor(WallpaperThemeManager.getSecondaryTextColor(this))

        txtSeriesImdb.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(6).toFloat()
            setColor(Color.parseColor("#F5C518"))
        }

        setupThemedButton(btnPlayNow)
        setupThemedButton(btnAddToList)
        setupThemedButton(btnExternalPlayer)

        // 🔔 Takip Et / Yeni Bölüm Bildirimi Butonu (Sol sütuna dinamik eklenir)
        (btnAddToList.parent as? LinearLayout)?.let { leftCol ->
            val followBtn = Button(this).apply {
                text = "🔔 Takip Et"
                textSize = 12f
                setPadding(dpToPx(6), 0, dpToPx(6), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dpToPx(36)
                ).apply { bottomMargin = dpToPx(7) }
            }
            setupThemedButton(followBtn)
            val addIdx = leftCol.indexOfChild(btnAddToList)
            if (addIdx >= 0) leftCol.addView(followBtn, addIdx + 1) else leftCol.addView(followBtn)
            btnFollowSeries = followBtn
        }

        rvSeasons.layoutManager = GridLayoutManager(this, 4)
        rvSeasons.setHasFixedSize(false)
        rvSeasons.setItemViewCacheSize(24)
        rvSeasons.clipToPadding = true
        rvSeasons.clipChildren = true
        rvSeasons.setPadding(dpToPx(4), dpToPx(4), dpToPx(6), dpToPx(16))
        txtSeriesTitle.text = seriesName ?: "Dizi Detayı"

        setupLoadingOverlay()
        loadSeriesDataInstantlyWithId()
        this.makeScreenTvFriendly()
        window.decorView.post { LangHelper.attachAutoTranslate(this, window.decorView) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveFullscreen()
        }
    }

    private fun enableImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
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

    private fun setupCinematicBackdrop() {
        imgBackgroundPoster.scaleType = ImageView.ScaleType.CENTER_CROP
        imgBackgroundPoster.alpha = 0f

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            imgBackgroundPoster.setRenderEffect(
                RenderEffect.createBlurEffect(20f, 20f, Shader.TileMode.CLAMP)
            )
        }

        val parent = imgBackgroundPoster.parent as? ViewGroup ?: return
        val bgIndex = parent.indexOfChild(imgBackgroundPoster)
        if (bgIndex != -1) {
            val scrimView = View(this).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                val isLightScrim = WallpaperThemeManager.isLightThemeActive(this@SeriesDetailActivity)
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    if (isLightScrim) {
                        intArrayOf(
                            Color.parseColor("#CCF8FAFC"),
                            Color.parseColor("#E6F1F5F9"),
                            Color.parseColor("#FAF8FAFC")
                        )
                    } else {
                        intArrayOf(
                            Color.parseColor("#66090B12"),
                            Color.parseColor("#CC090B12"),
                            Color.parseColor("#FA090B12")
                        )
                    }
                )
                isClickable = false
                isFocusable = false
            }
            parent.addView(scrimView, bgIndex + 1)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun setupLoadingOverlay() {
        val rootContent = findViewById<ViewGroup>(android.R.id.content) ?: return

        val isLightOverlay = WallpaperThemeManager.isLightThemeActive(this)
        val overlay = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(if (isLightOverlay) Color.parseColor("#B8F1F5F9") else Color.parseColor("#B8000000"))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = dpToPx(300)
            setPadding(dpToPx(28), dpToPx(20), dpToPx(32), dpToPx(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(16).toFloat()
                setColor(if (isLightOverlay) Color.parseColor("#F5FFFFFF") else Color.parseColor("#F0141422"))
                setStroke(themeStrokeWidth, themeFocusColor)
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val progressBar = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(themeFocusColor)
            layoutParams = LinearLayout.LayoutParams(dpToPx(42), dpToPx(42)).apply {
                marginEnd = dpToPx(20)
            }
        }

        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val txtLoadingTitle = TextView(this).apply {
            text = "Bölümler yükleniyor..."
            setTextColor(themeFocusColor)
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val txtLoadingSub = TextView(this).apply {
            text = "Lütfen bekleyiniz"
            setTextColor(WallpaperThemeManager.getSecondaryTextColor(this@SeriesDetailActivity))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(4)
            }
        }

        textColumn.addView(txtLoadingTitle)
        textColumn.addView(txtLoadingSub)

        card.addView(progressBar)
        card.addView(textColumn)
        overlay.addView(card)
        rootContent.addView(overlay)

        loadingOverlay = overlay
    }

    private fun showLoadingOverlay() {
        loadingOverlay?.apply {
            animate().cancel()
            alpha = 1f
            visibility = View.VISIBLE
        }
    }

    private fun hideLoadingOverlay() {
        loadingOverlay?.let { overlay ->
            if (overlay.visibility == View.VISIBLE) {
                overlay.animate()
                    .alpha(0f)
                    .setDuration(220)
                    .withEndAction {
                        overlay.visibility = View.GONE
                        overlay.alpha = 1f
                        btnPlayNow.requestFocus()
                    }
                    .start()
            } else {
                btnPlayNow.post { btnPlayNow.requestFocus() }
            }
        } ?: btnPlayNow.post { btnPlayNow.requestFocus() }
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
    }

    private fun applyThemedFocusDrawable(view: View, isFocused: Boolean, cornerRadiusPx: Float = 14f) {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        if (isFocused) {
            val startColor = Color.argb(if (isLight) 165 else 130, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            val endColor = Color.argb(if (isLight) 55 else 30, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
            view.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(startColor, endColor)).apply {
                cornerRadius = cornerRadiusPx
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        } else {
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(if (isLight) Color.parseColor("#E6FFFFFF") else Color.parseColor("#CC1E1E2F"))
                setStroke(2, if (isLight) Color.parseColor("#330F172A") else Color.parseColor("#33FFFFFF"))
            }
        }
    }

    private fun setupThemedButton(button: Button) {
        val normalTxtColor = WallpaperThemeManager.getPrimaryTextColor(this)
        val ovalRadius = dpToPx(20).toFloat()
        button.isFocusable = true
        button.isFocusableInTouchMode = false
        button.setTextColor(normalTxtColor)
        applyThemedFocusDrawable(button, false, ovalRadius)

        button.setOnFocusChangeListener { v, hasFocus ->
            applyThemedFocusDrawable(v, hasFocus, ovalRadius)
            (v as? Button)?.setTextColor(if (hasFocus) Color.WHITE else normalTxtColor)
            v.animate().cancel()
            if (hasFocus) {
                v.elevation = 10f
                v.animate().scaleX(1.02f).scaleY(1.02f).setDuration(110).start()
            } else {
                v.elevation = 0f
                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(110).start()
            }
        }
    }

    private fun extractBaseSeriesName(rawTitle: String): String {
        var name = rawTitle.trim()
        val cutPatterns = listOf(
            Regex("(?i)[\\s\\-–—|:.]*\\bS\\d{1,2}\\s*[\\-_.x]?\\s*E\\d{1,3}\\b.*$"),
            Regex("(?i)[\\s\\-–—|:.]*\\b\\d{1,2}x\\d{1,3}\\b.*$"),
            Regex("(?i)[\\s\\-–—|:.]*\\b\\d{1,2}\\.?\\s*(?:Sezon|Season)\\b.*$"),
            Regex("(?i)[\\s\\-–—|:.]*\\b(?:Sezon|Season)\\s*\\d{1,2}\\b.*$"),
            Regex("(?i)[\\s\\-–—|:.]*\\b\\d{1,3}\\.?\\s*(?:Bölüm|Bolum|Episode|Ep)\\b.*$"),
            Regex("(?i)[\\s\\-–—|:.]*\\b(?:Bölüm|Bolum|Episode|Ep)\\s*\\d{1,3}\\b.*$"),
            Regex("(?i)[\\s\\-–—|:.]*\\bE\\d{1,3}\\b.*$"),
            Regex("[\\s\\-–—|:.#]+\\d{1,3}$")
        )
        for (pattern in cutPatterns) {
            val cleaned = name.replace(pattern, "").trim()
            if (cleaned.length >= 2 && cleaned.length < name.length) {
                name = cleaned
            }
        }
        return name.trimEnd('-', '–', '—', '|', ':', '.', '#', ' ').ifBlank { rawTitle.trim() }
    }

    private fun extractSearchRoot(baseName: String): String {
        var root = baseName.trim()
        root = root.replace(Regex("\\s*\\(?\\b(?:19|20)\\d{2}\\b\\)?"), " ")
        root = root.replace(Regex("(?i)\\b(?:tr|en|eng|tur|dublaj|altyazi|altyazili|altyazılı|hd|fhd|4k|uhd|hevc|raw)\\b"), " ")
        root = root.replace(Regex("\\s+"), " ").trim()
        return root.trimEnd('-', '–', '—', '|', ':', '.', '#', ' ').ifBlank { baseName }
    }

    private fun extractSeasonNumber(channel: Channel): Int {
        if (channel.seasonNumber > 0) return channel.seasonNumber
        val title = channel.title.orEmpty()
        val match = Regex("(?i)(?:S|Sezon|Season)\\s*[-_.]*\\s*(\\d{1,2})").find(title)
            ?: Regex("(?i)(\\d{1,2})\\.?\\s*(?:Sezon|Season)").find(title)
            ?: Regex("(?i)(\\d{1,2})x\\d{1,3}").find(title)
        return match?.groupValues?.get(1)?.toIntOrNull() ?: 1
    }

    private fun extractEpisodeNumber(channel: Channel): Int {
        if (channel.episodeNumber > 0) return channel.episodeNumber
        val title = channel.title.orEmpty()
        val match = Regex("(?i)(?:E|Bölüm|Bolum|Episode|Ep)\\s*[-_.]*\\s*(\\d{1,3})").find(title)
            ?: Regex("(?i)(\\d{1,3})\\.?\\s*(?:Bölüm|Bolum|Episode|Ep)").find(title)
            ?: Regex("(?i)\\d{1,2}x(\\d{1,3})").find(title)
            ?: Regex("[\\s\\-–—|:.#]+(\\d{1,3})$").find(title.trim())
        return match?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun loadSeriesDataInstantlyWithId() {
        val sName = seriesName?.trim() ?: return
        val baseSeriesName = extractBaseSeriesName(sName)
        val searchRoot = extractSearchRoot(baseSeriesName)
        val cacheKey = "${playlistId}_${seriesId}_$baseSeriesName"

        val isCached = detailsCache[cacheKey]?.episodes?.isNotEmpty() == true
        if (!isCached) {
            showLoadingOverlay()
        }

        activityIoScope.launch {
            try {
                val cachedDetails = detailsCache[cacheKey]
                val details = if (cachedDetails != null && cachedDetails.episodes.isNotEmpty()) {
                    cachedDetails
                } else {
                    val dbHelper = DatabaseHelper.getInstance(this@SeriesDetailActivity)
                    val playlists = dbHelper.getAllPlaylists()
                    val currentPlaylist = playlists.firstOrNull { it.id == playlistId }
                    val playlistUrl = currentPlaylist?.urlOrPath ?: ""
                    val isStalker = currentPlaylist?.type.equals("STALKER", ignoreCase = true) ||
                            playlistUrl.startsWith("stalker://", ignoreCase = true)
                    val isXtream = !isStalker && (
                            currentPlaylist?.type.equals("XTREAM", ignoreCase = true) ||
                                    playlistUrl.contains("get.php", ignoreCase = true) ||
                                    playlistUrl.contains("player_api.php", ignoreCase = true)
                            )

                    var fetchedDetails = SeriesDetailsResult()

                    if (isStalker && playlistUrl.isNotBlank() && playlistId != -1L) {
                        val localMatches = dbHelper.getSeriesEpisodesByTitleLike(playlistId, baseSeriesName)
                            .ifEmpty { dbHelper.getSeriesEpisodesByTitleLike(playlistId, sName) }
                        val seedChannel = localMatches.firstOrNull()
                        if (seedChannel != null) {
                            val stalkerEpisodes = StalkerApiClient().fetchEpisodesForSeries(
                                rawUrlOrCredential = playlistUrl,
                                playlistId = playlistId,
                                seriesChannel = seedChannel
                            )
                            val finalEpisodes = if (stalkerEpisodes.isNotEmpty()) {
                                stalkerEpisodes.sortedWith(
                                    compareBy({ extractSeasonNumber(it) }, { extractEpisodeNumber(it) }, { it.title.orEmpty() })
                                )
                            } else {
                                localMatches
                            }
                            fetchedDetails = fetchedDetails.copy(
                                cover = seedChannel.logoUrl?.takeIf { it.isNotBlank() } ?: seedChannel.logo.orEmpty(),
                                episodes = finalEpisodes
                            )
                        }
                    } else if (isXtream && playlistUrl.isNotBlank()) {
                        val xtreamClient = XtreamApiClient()
                        val cleanSeriesId = seriesId.trim().substringBefore(".").substringBefore("?")

                        // 1) Önce gelen ID doğrudan series_id ise dene
                        if (cleanSeriesId.isNotBlank() && cleanSeriesId.all { it.isDigit() }) {
                            fetchedDetails = xtreamClient.getSeriesDetailsById(playlistUrl, cleanSeriesId, baseSeriesName)
                        }

                        // 2) Eğer gelen ID aslında tekil bölüm ID'si olduğu için boş döndüyse, isimden gerçek series_id'yi bul
                        if (fetchedDetails.episodes.isEmpty()) {
                            val foundId = xtreamClient.findSeriesIdByName(playlistUrl, baseSeriesName, searchRoot)
                                ?: xtreamClient.findSeriesIdByName(playlistUrl, sName, searchRoot)
                            if (!foundId.isNullOrBlank() && foundId != cleanSeriesId) {
                                fetchedDetails = xtreamClient.getSeriesDetailsById(playlistUrl, foundId, baseSeriesName)
                            }
                        }
                    }

                    // 3) Hâlâ boşsa (saf M3U paneli veya yedek) yerel veritabanında tüm bölümleri ara
                    if (fetchedDetails.episodes.isEmpty() && playlistId != -1L) {
                        var sqlMatches = dbHelper.getSeriesEpisodesByTitleLike(playlistId, baseSeriesName)
                        if (sqlMatches.size <= 1 && searchRoot.length >= 3 && !searchRoot.equals(baseSeriesName, ignoreCase = true)) {
                            val rootMatches = dbHelper.getSeriesEpisodesByTitleLike(playlistId, searchRoot)
                            if (rootMatches.size > sqlMatches.size) {
                                sqlMatches = rootMatches
                            }
                        }
                        val localEpisodes = if (sqlMatches.isNotEmpty()) {
                            sqlMatches.sortedWith(compareBy({ extractSeasonNumber(it) }, { extractEpisodeNumber(it) }, { it.title.orEmpty() }))
                        } else {
                            dbHelper.getSeriesEpisodesByTitleLike(playlistId, sName)
                        }
                        fetchedDetails = fetchedDetails.copy(episodes = localEpisodes)
                    }

                    if (fetchedDetails.episodes.isNotEmpty()) {
                        detailsCache[cacheKey] = fetchedDetails
                    }
                    fetchedDetails
                }

                val groupedBySeason = details.episodes.groupBy { channel ->
                    "${extractSeasonNumber(channel)}. Sezon"
                }.toSortedMap(compareBy { it.filter { char -> char.isDigit() }.toIntOrNull() ?: 0 })

                allLoadedEpisodes = groupedBySeason.values.flatten()
                firstEpisode = allLoadedEpisodes.firstOrNull()
                val posterUrl = (
                        details.cover.takeIf { it.isNotBlank() }
                            ?: firstEpisode?.logo?.takeIf { it.isNotBlank() }
                            ?: firstEpisode?.logoUrl
                        )?.trim()?.replace(" ", "%20")

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    resolvedBaseSeriesName = baseSeriesName
                    txtSeriesTitle.text = baseSeriesName

                    // IMDb + Tür / Yıl / Sezon bilgisi
                    val hasRating = details.rating.isNotBlank()
                    val metaParts = mutableListOf<String>()
                    if (details.releaseDate.isNotBlank()) metaParts.add(details.releaseDate.take(4))
                    if (details.genre.isNotBlank()) metaParts.add(details.genre)
                    if (groupedBySeason.isNotEmpty()) {
                        metaParts.add("${groupedBySeason.size} Sezon • ${allLoadedEpisodes.size} Bölüm")
                    }

                    if (hasRating || metaParts.isNotEmpty()) {
                        layoutSeriesMeta.visibility = View.VISIBLE
                        if (hasRating) {
                            txtSeriesImdb.text = "★ IMDb ${details.rating}"
                            txtSeriesImdb.visibility = View.VISIBLE
                        } else {
                            txtSeriesImdb.visibility = View.GONE
                        }
                        txtSeriesMeta.text = metaParts.joinToString("  •  ")
                    } else {
                        layoutSeriesMeta.visibility = View.GONE
                    }

                    // Dizi özeti (Plot)
                    if (details.plot.isNotBlank()) {
                        txtSeriesPlot.text = details.plot
                        txtSeriesPlot.visibility = View.VISIBLE
                    } else {
                        txtSeriesPlot.visibility = View.GONE
                    }

                    if (!posterUrl.isNullOrEmpty()) {
                        Glide.with(this@SeriesDetailActivity)
                            .load(posterUrl)
                            .diskCacheStrategy(DiskCacheStrategy.ALL)
                            .into(imgBackgroundPoster)
                        imgBackgroundPoster.animate().alpha(0.45f).setDuration(600).start()

                        Glide.with(this@SeriesDetailActivity)
                            .load(posterUrl)
                            .diskCacheStrategy(DiskCacheStrategy.ALL)
                            .into(imgSmallPoster)
                    }

                    updatePlayNowButtonForResume()

                    val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    val favKey = "channel_pinned_${playlistId}_${seriesName ?: baseSeriesName}"
                    fun refreshFavButton() {
                        val isFav = prefs.getBoolean(favKey, false)
                        btnAddToList.text = if (isFav) "⭐ Listemde" else "+ Listeme Ekle"
                    }
                    refreshFavButton()
                    btnAddToList.setOnClickListener {
                        val newState = !prefs.getBoolean(favKey, false)
                        prefs.edit().putBoolean(favKey, newState).apply()
                        refreshFavButton()
                        Toast.makeText(
                            this@SeriesDetailActivity,
                            if (newState) "⭐ Favori listenize eklendi" else "☆ Favori listenizden çıkarıldı",
                            Toast.LENGTH_SHORT
                        ).show()
                    }

                    // 🔔 Takip Et / Yeni Bölüm Kontrolü (hangi panelde takip edilirse edilsin aynı dizi takipte sayılır)
                    val followKey = "series_follow_${playlistId}_$baseSeriesName"
                    val followCountKey = "series_follow_ep_count_${playlistId}_$baseSeriesName"
                    val followSeenTsKey = "series_follow_seen_ts_${playlistId}_$baseSeriesName"
                    val latestEpTs = allLoadedEpisodes.maxOfOrNull { it.lastModified } ?: 0L
                    val currentEpCount = allLoadedEpisodes.size

                    fun followedPanelIdStrs(): List<String> = prefs.all.entries
                        .filter { it.value == true && it.key.startsWith("series_follow_") }
                        .mapNotNull { e ->
                            val rest = e.key.removePrefix("series_follow_")
                            val idStr = rest.substringBefore('_')
                            if (idStr.toLongOrNull() != null && rest.substringAfter('_', "") == baseSeriesName) idStr else null
                        }

                    val followedIdsOnOpen = followedPanelIdStrs()
                    if (followedIdsOnOpen.isNotEmpty()) {
                        // Kullanıcı diziyi açtığı için yeni bölüm rozetini güncel olarak işaretle (takip edilen tüm paneller için)
                        val seenValue = maxOf(latestEpTs, System.currentTimeMillis() / 1000L)
                        val edOpen = prefs.edit()
                        followedIdsOnOpen.forEach { id ->
                            edOpen.putLong("series_follow_seen_ts_${id}_$baseSeriesName", seenValue)
                            if (id == playlistId.toString()) edOpen.putInt(followCountKey, currentEpCount)
                        }
                        edOpen.apply()
                        DashboardActivity.clearDashboardCache()
                    }

                    fun refreshFollowButton() {
                        val isFollowing = followedPanelIdStrs().isNotEmpty()
                        btnFollowSeries?.text = if (isFollowing) "🔔 Takip Ediliyor" else "🔔 Takip Et"
                    }
                    refreshFollowButton()
                    btnFollowSeries?.setOnClickListener {
                        val currentIds = followedPanelIdStrs()
                        val newFollow = currentIds.isEmpty()
                        val ed = prefs.edit()
                        if (newFollow) {
                            ed.putBoolean(followKey, true)
                            ed.putInt(followCountKey, currentEpCount)
                            ed.putLong(followSeenTsKey, maxOf(latestEpTs, System.currentTimeMillis() / 1000L))
                        } else {
                            currentIds.forEach { id ->
                                ed.remove("series_follow_${id}_$baseSeriesName")
                                    .remove("series_follow_ep_count_${id}_$baseSeriesName")
                                    .remove("series_follow_seen_ts_${id}_$baseSeriesName")
                            }
                        }
                        ed.apply()
                        DashboardActivity.clearDashboardCache()
                        refreshFollowButton()
                        Toast.makeText(
                            this@SeriesDetailActivity,
                            if (newFollow) "🔔 Dizi takibe alındı! Yeni bölüm gelince ana sayfada bildirilecek." else "🔕 Dizi takipten çıkarıldı",
                            Toast.LENGTH_LONG
                        ).show()
                    }

                    btnExternalPlayer.setOnClickListener {
                        firstEpisode?.streamUrl?.let { url ->
                            try {
                                val intent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(Uri.parse(url), "video/*") }
                                startActivity(Intent.createChooser(intent, "Harici Oynatıcı Seçin"))
                            } catch (e: Exception) {
                                Toast.makeText(this@SeriesDetailActivity, "Harici oynatıcı bulunamadı", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    renderSideBySideSeasonTabs(groupedBySeason)

                    hideLoadingOverlay()
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        hideLoadingOverlay()
                    }
                }
            }
        }
    }

    private fun seriesPrefKey(rawTitle: String): String {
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
        t = t.replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]|\\{[^}]*\\}"), " ")
        t = t.replace(Regex("^\\s*[a-z]{2,3}\\s*[:|\\-]+\\s*"), "")
        t = t.replace(Regex("\\bs\\d{1,2}\\s*e\\d{1,3}\\b"), " ")
        t = t.replace(Regex("\\b\\d{1,2}\\s*\\.?\\s*(sezon|bolum)\\b"), " ")
        t = t.replace(Regex("\\b(sezon|bolum)\\s*\\d{1,3}\\b"), " ")
        t = t.replace(
            Regex("\\b(4k|uhd|fhd|hd|sd|hevc|h265|x264|x265|1080p|720p|2160p|dublaj|dublajli|altyazili|turkce|multi|sub)\\b"),
            " "
        )
        t = t.replace(Regex("\\b(19|20)\\d{2}\\b"), " ")
        val cleaned = t.replace(Regex("[^a-z0-9]"), "")
        return cleaned.ifEmpty { rawTitle.lowercase(Locale("tr", "TR")).trim() }
    }

    private fun findResumeOrFirstEpisode(): Channel? {
        if (allLoadedEpisodes.isEmpty()) return firstEpisode
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val rawName = seriesName?.takeIf { it.isNotBlank() } ?: resolvedBaseSeriesName
        val sKey = seriesPrefKey(rawName)
        val savedUrl = prefs.getString("series_last_ep_url_$sKey", "")?.trim().orEmpty()
        if (savedUrl.isNotEmpty()) {
            allLoadedEpisodes.firstOrNull { it.streamUrl == savedUrl }?.let { return it }
        }
        return firstEpisode ?: allLoadedEpisodes.firstOrNull()
    }

    private fun updatePlayNowButtonForResume() {
        val targetEp = findResumeOrFirstEpisode() ?: return
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val rawName = seriesName?.takeIf { it.isNotBlank() } ?: resolvedBaseSeriesName
        val sKey = seriesPrefKey(rawName)
        val savedUrl = prefs.getString("series_last_ep_url_$sKey", "")?.trim().orEmpty()
        if (savedUrl.isNotEmpty() && targetEp.streamUrl == savedUrl) {
            val sNum = extractSeasonNumber(targetEp)
            val eNum = extractEpisodeNumber(targetEp)
            btnPlayNow.text = if (eNum > 0) "▶ Devam Et (S${sNum}B${eNum})" else "▶ Kaldığın Bölümden Devam"
        } else {
            btnPlayNow.text = "▶ Şimdi İzle"
        }
        btnPlayNow.setOnClickListener {
            openPlayer(targetEp)
        }
    }

    override fun onResume() {
        super.onResume()
        if (allLoadedEpisodes.isNotEmpty()) {
            updatePlayNowButtonForResume()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        activityIoScope.cancel()
    }

    private fun openPlayer(episode: Channel) {
        val url = episode.streamUrl ?: return
        val episodeUrls = ArrayList<String>()
        val episodeTitles = ArrayList<String>()
        allLoadedEpisodes.forEach { ep ->
            val epUrl = ep.streamUrl
            if (!epUrl.isNullOrBlank()) {
                episodeUrls.add(epUrl)
                episodeTitles.add(ep.title ?: seriesName ?: "Bölüm")
            }
        }
        val clickedIndex = episodeUrls.indexOf(url).coerceAtLeast(0)

        val epTitle = episode.title ?: seriesName ?: "Bölüm"
        val rawSeries = seriesName?.takeIf { it.isNotBlank() } ?: resolvedBaseSeriesName.ifBlank { epTitle }
        val sKey = seriesPrefKey(rawSeries)
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).edit()
            .putString("series_last_ep_url_$sKey", url)
            .putString("series_last_ep_title_$sKey", epTitle)
            .putLong("series_last_ep_pl_$sKey", playlistId)
            .apply()

        startActivity(Intent(this@SeriesDetailActivity, PlayerActivity::class.java).apply {
            putExtra("url", url)
            putExtra("VIDEO_ID", epTitle)
            putExtra("PLAYLIST_ID", playlistId)
            putExtra("GROUP_NAME", seriesName ?: "Diziler")
            putExtra("SERIES_NAME", rawSeries)
            putExtra("CONTENT_TYPE", "SERIES")
            putStringArrayListExtra("EPISODE_URLS", episodeUrls)
            putStringArrayListExtra("EPISODE_TITLES", episodeTitles)
            putExtra("EPISODE_INDEX", clickedIndex)
        })
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun styleSeasonTabButton(tabView: TextView, isSelected: Boolean, isFocused: Boolean) {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val radius = dpToPx(20).toFloat()
        val normalTxt = WallpaperThemeManager.getPrimaryTextColor(this)

        when {
            isFocused -> {
                val startColor = Color.argb(if (isLight) 210 else 190, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
                val endColor = Color.argb(if (isLight) 110 else 90, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
                tabView.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(startColor, endColor)).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setStroke(themeStrokeWidth, if (isLight) Color.parseColor("#0F172A") else Color.WHITE)
                }
                tabView.setTextColor(Color.WHITE)
                tabView.setTypeface(null, android.graphics.Typeface.BOLD)
            }
            isSelected -> {
                val fillCol = Color.argb(if (isLight) 75 else 65, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor))
                tabView.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(fillCol)
                    setStroke(dpToPx(2).coerceAtLeast(3), themeFocusColor)
                }
                tabView.setTextColor(if (isLight) Color.parseColor("#0F172A") else themeFocusColor)
                tabView.setTypeface(null, android.graphics.Typeface.BOLD)
            }
            else -> {
                tabView.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(if (isLight) Color.parseColor("#E6FFFFFF") else Color.parseColor("#CC1E1E2F"))
                    setStroke(2, if (isLight) Color.parseColor("#330F172A") else Color.parseColor("#33FFFFFF"))
                }
                tabView.setTextColor(normalTxt)
                tabView.setTypeface(null, android.graphics.Typeface.NORMAL)
            }
        }
    }

    private fun selectSeasonTab(seasonKey: String, groupedBySeason: Map<String, List<Channel>>) {
        val episodes = groupedBySeason[seasonKey] ?: return
        selectedSeasonKey = seasonKey

        seasonTabButtons.forEach { (key, btn) ->
            styleSeasonTabButton(btn, isSelected = (key == seasonKey), isFocused = btn.hasFocus())
        }

        if (rvSeasons.layoutManager !is GridLayoutManager) {
            rvSeasons.layoutManager = GridLayoutManager(this, 4)
        }
        rvSeasons.adapter = EpisodeHorizontalAdapter(episodes) { clickedEpisode ->
            openPlayer(clickedEpisode)
        }
        rvSeasons.scrollToPosition(0)
    }

    private fun renderSideBySideSeasonTabs(groupedBySeason: Map<String, List<Channel>>) {
        layoutSeasonTabs.removeAllViews()
        seasonTabButtons.clear()

        val seasonKeys = groupedBySeason.keys.toList()
        if (seasonKeys.isEmpty()) {
            scrollSeasonTabs.visibility = View.GONE
            rvSeasons.adapter = null
            return
        }

        scrollSeasonTabs.visibility = View.VISIBLE

        // Kaldığı bölüm varsa o bölümün sezonunu otomatik seç, yoksa ilk sezonu aç
        val resumeEp = findResumeOrFirstEpisode()
        val resumeSeasonKey = if (resumeEp != null) {
            seasonKeys.firstOrNull { key ->
                groupedBySeason[key]?.any { it.streamUrl == resumeEp.streamUrl } == true
            }
        } else null
        val initialSeasonKey = resumeSeasonKey ?: seasonKeys.first()
        selectedSeasonKey = initialSeasonKey

        seasonKeys.forEachIndexed { index, seasonKey ->
            val epCount = groupedBySeason[seasonKey]?.size ?: 0
            val tabBtn = TextView(this).apply {
                id = View.generateViewId()
                text = if (epCount > 0) "$seasonKey ($epCount)" else seasonKey
                textSize = 13f
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dpToPx(16), dpToPx(8), dpToPx(16), dpToPx(8))
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dpToPx(10)
                }
            }

            styleSeasonTabButton(tabBtn, isSelected = (seasonKey == initialSeasonKey), isFocused = false)

            tabBtn.setOnFocusChangeListener { v, hasFocus ->
                val tv = v as TextView
                styleSeasonTabButton(tv, isSelected = (seasonKey == selectedSeasonKey), isFocused = hasFocus)
                tv.animate().cancel()
                if (hasFocus) {
                    tv.elevation = 8f
                    tv.animate().scaleX(1.03f).scaleY(1.03f).setDuration(100).start()
                    scrollSeasonTabs.post {
                        val targetScroll = (tv.left - (scrollSeasonTabs.width - tv.width) / 2).coerceAtLeast(0)
                        scrollSeasonTabs.smoothScrollTo(targetScroll, 0)
                    }
                } else {
                    tv.elevation = 0f
                    tv.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                }
            }

            tabBtn.setOnClickListener {
                selectSeasonTab(seasonKey, groupedBySeason)
            }

            tabBtn.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            selectSeasonTab(seasonKey, groupedBySeason)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (selectedSeasonKey != seasonKey) {
                                selectSeasonTab(seasonKey, groupedBySeason)
                            }
                            rvSeasons.post {
                                rvSeasons.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (index == 0) {
                                btnPlayNow.requestFocus()
                                true
                            } else false
                        }
                        else -> false
                    }
                } else false
            }

            seasonTabButtons[seasonKey] = tabBtn
            layoutSeasonTabs.addView(tabBtn)
        }

        selectSeasonTab(initialSeasonKey, groupedBySeason)
    }

    inner class SeasonAdapter(
        private val seasonMap: Map<String, List<Channel>>,
        private val onEpisodeClick: (Channel) -> Unit
    ) : RecyclerView.Adapter<SeasonAdapter.SeasonViewHolder>() {
        private val seasonKeys = seasonMap.keys.toList()

        inner class SeasonViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val txtSeasonName: TextView = view.findViewById(R.id.txtSeasonName)
            val rvEpisodesHorizontal: RecyclerView = view.findViewById(R.id.rvEpisodesHorizontal)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SeasonViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_season_row, parent, false)
            return SeasonViewHolder(view)
        }

        override fun onBindViewHolder(holder: SeasonViewHolder, position: Int) {
            val seasonName = seasonKeys[position]
            holder.txtSeasonName.text = seasonName
            holder.txtSeasonName.setTextColor(themeFocusColor)
            holder.txtSeasonName.setPadding(dpToPx(6), dpToPx(8), 0, dpToPx(8))

            val episodes = seasonMap[seasonName] ?: emptyList()

            holder.rvEpisodesHorizontal.layoutManager = GridLayoutManager(holder.itemView.context, 4)
            holder.rvEpisodesHorizontal.setHasFixedSize(true)
            holder.rvEpisodesHorizontal.setItemViewCacheSize(16)
            holder.rvEpisodesHorizontal.clipToPadding = false
            holder.rvEpisodesHorizontal.clipChildren = false
            holder.rvEpisodesHorizontal.setPadding(dpToPx(4), dpToPx(4), dpToPx(4), dpToPx(12))
            holder.rvEpisodesHorizontal.adapter = EpisodeHorizontalAdapter(episodes, onEpisodeClick)
        }

        override fun getItemCount(): Int = seasonKeys.size
    }

    inner class EpisodeHorizontalAdapter(
        private val episodes: List<Channel>,
        private val onClick: (Channel) -> Unit
    ) : RecyclerView.Adapter<EpisodeHorizontalAdapter.EpisodeViewHolder>() {

        inner class EpisodeViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val imgThumbnail: ImageView = view.findViewById(R.id.imgEpisodeThumbnail)
            val txtName: TextView = view.findViewById(R.id.txtEpisodeName)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EpisodeViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_episode_card, parent, false)
            return EpisodeViewHolder(view)
        }

        override fun onBindViewHolder(holder: EpisodeViewHolder, position: Int) {
            val episode = episodes[position]
            val epNum = extractEpisodeNumber(episode)
            val normalEpColor = WallpaperThemeManager.getPrimaryTextColor(holder.itemView.context)
            holder.txtName.text = if (epNum > 0) "Bölüm $epNum" else "Bölüm ${position + 1}"
            holder.txtName.setTextColor(normalEpColor)

            val hMargin = dpToPx(8)
            val vMargin = dpToPx(10)
            val lp = holder.itemView.layoutParams as? ViewGroup.MarginLayoutParams
                ?: RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.setMargins(hMargin, vMargin, hMargin, vMargin)
            holder.itemView.layoutParams = lp
            holder.itemView.setPadding(dpToPx(6), dpToPx(6), dpToPx(6), dpToPx(8))

            val imgUrl = (episode.logo?.takeIf { it.isNotBlank() } ?: episode.logoUrl)?.trim()?.replace(" ", "%20")
            if (!imgUrl.isNullOrEmpty()) {
                Glide.with(holder.itemView.context)
                    .load(imgUrl)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .override(360, 210)
                    .centerCrop()
                    .error(android.R.color.transparent)
                    .into(holder.imgThumbnail)
            } else {
                holder.imgThumbnail.setImageDrawable(null)
            }

            holder.itemView.isFocusable = true
            holder.itemView.isFocusableInTouchMode = false
            applyThemedFocusDrawable(holder.itemView, holder.itemView.hasFocus(), 14f)

            holder.itemView.setOnFocusChangeListener { v, hasFocus ->
                applyThemedFocusDrawable(v, hasFocus, 14f)
                if (hasFocus) {
                    v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(120).start()
                    holder.txtName.setTextColor(if (WallpaperThemeManager.isLightThemeActive(this@SeriesDetailActivity)) Color.WHITE else themeFocusColor)
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                    holder.txtName.setTextColor(normalEpColor)
                }
            }

            holder.itemView.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            onClick(episode)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            val pos = holder.bindingAdapterPosition
                            if (pos in 0..3 && scrollSeasonTabs.visibility == View.VISIBLE) {
                                val targetTab = seasonTabButtons[selectedSeasonKey] ?: seasonTabButtons.values.firstOrNull()
                                if (targetTab != null) {
                                    targetTab.requestFocus()
                                    return@setOnKeyListener true
                                }
                            }
                            false
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            val pos = holder.bindingAdapterPosition
                            if (pos >= 0 && pos % 4 == 0) {
                                btnPlayNow.requestFocus()
                                return@setOnKeyListener true
                            }
                            false
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }

            holder.itemView.setOnClickListener { onClick(episode) }
        }

        override fun getItemCount(): Int = episodes.size
    }
}