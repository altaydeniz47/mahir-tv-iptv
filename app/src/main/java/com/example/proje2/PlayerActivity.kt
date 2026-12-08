package com.example.proje2

import android.app.Dialog
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Rational
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.animation.AlphaAnimation
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.Timer
import java.util.TimerTask
import kotlin.math.abs
import kotlin.math.roundToInt

class PlayerActivity : BaseActivity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private var videoId: String = ""
    private var currentUrl: String = ""
    private var activePlayableUrl: String = ""
    private var playlistId: Long = -1L
    private var groupName: String = ""
    private var seriesBaseName: String = ""
    private var contentType: ContentType = ContentType.LIVE
    private val activityIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var backupInfoBanner: TextView? = null
    private var backupBannerHideRunnable: Runnable? = null

    private var previousUrl: String = ""
    private var previousVideoId: String = ""
    private var previousChannel: Channel? = null
    private var previousChannelIndex: Int = -1

    private var isResumeEnabled: Boolean = true
    private var isAutoNextEnabled: Boolean = false
    private var currentPlaybackSpeed: Float = 1.0f
    private var subtitleSyncOffsetMs: Long = 0L

    private lateinit var zappingOverlay: TextView
    private var pictureFilterOverlay: View? = null
    private var zapSnapshotOverlay: ImageView? = null
    private var zapSnapshotBitmap: Bitmap? = null
    private var pendingZapReveal: Boolean = false
    private var zapFallbackRunnable: Runnable? = null
    private var channelList: MutableList<Channel> = mutableListOf()
    private var currentChannelIndex: Int = 0

    // 🔢 TV Kumandası Rakam Tuşlarıyla Hızlı Kanal Atlama (Zapping)
    private val numZapBuffer = StringBuilder()
    private var numZapOverlay: TextView? = null
    private val numZapHandler = Handler(Looper.getMainLooper())
    private var numZapCommitRunnable: Runnable? = null

    private fun handleNumericZapDigit(digit: Int) {
        if (contentType != ContentType.LIVE || channelList.isEmpty()) return
        if (numZapBuffer.length >= 4) numZapBuffer.clear()
        numZapBuffer.append(digit)
        val num = numZapBuffer.toString().toIntOrNull() ?: return
        val previewName = channelList.getOrNull(num - 1)?.let { TitleCleaner.clean(this, it.title) } ?: "Bulunamadı"
        showNumericZapOverlay(numZapBuffer.toString(), previewName)

        numZapCommitRunnable?.let { numZapHandler.removeCallbacks(it) }
        numZapCommitRunnable = Runnable { commitNumericZap() }
        numZapHandler.postDelayed(numZapCommitRunnable!!, 1400L)
    }

    private fun showNumericZapOverlay(digits: String, channelPreview: String) {
        val root = findViewById<ViewGroup>(android.R.id.content) ?: return
        val density = resources.displayMetrics.density
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(this)
        val overlay = numZapOverlay ?: TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 24f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.END
            setPadding((18 * density).toInt(), (10 * density).toInt(), (18 * density).toInt(), (10 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(Color.parseColor("#E60D111C"))
                setStroke((2 * density).toInt().coerceAtLeast(2), focusColor)
            }
            elevation = 40f * density
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = (24 * density).toInt()
                marginEnd = (28 * density).toInt()
            }
            root.addView(this)
            numZapOverlay = this
        }
        overlay.visibility = View.VISIBLE
        overlay.text = "📺 $digits  •  $channelPreview"
    }

    private fun commitNumericZap() {
        numZapCommitRunnable?.let { numZapHandler.removeCallbacks(it) }
        numZapCommitRunnable = null
        val typed = numZapBuffer.toString()
        numZapBuffer.clear()
        numZapOverlay?.visibility = View.GONE
        val num = typed.toIntOrNull() ?: return
        val targetIdx = num - 1
        if (targetIdx in channelList.indices) {
            val targetChannel = channelList[targetIdx]
            if (targetChannel.streamUrl.isNotEmpty() && targetIdx != currentChannelIndex) {
                saveCurrentAsPrevious()
                zapDirection = if (targetIdx > currentChannelIndex) 1 else -1
                currentChannelIndex = targetIdx
                currentUrl = targetChannel.streamUrl
                videoId = targetChannel.title
                triggerZappingSwitch(currentUrl, targetChannel)
            }
        } else {
            Toast.makeText(this, "⚠️ $num numaralı kanal bulunamadı (1 – ${channelList.size})", Toast.LENGTH_SHORT).show()
        }
    }
    private var currentAspectRatioIndex = 0

    private var sleepTimer: Timer? = null
    private var isPipModeActive = false
    private var isMuted = false
    private var externalPlayerDialog: Dialog? = null

    private var audioManager: android.media.AudioManager? = null
    private var maxVolume = 15
    private var currentBrightness = -1f

    private var btnPlayPause: ImageButton? = null

    private var osdContainer: LinearLayout? = null
    private var osdLogoView: ImageView? = null
    private var osdChannelTitle: TextView? = null
    private var osdEpgNow: TextView? = null
    private var osdEpgProgress: ProgressBar? = null
    private var osdEpgNext: TextView? = null
    private var osdClock: TextView? = null
    private var osdQualityBadge: TextView? = null

    private var detectedResBadge: String = "LIVE"
    private var detectedFpsBadge: String = ""
    private var detectedAudioBadge: String = ""
    private var detectedBitrateBadge: String = ""
    private var lastUserInteractionMs: Long = System.currentTimeMillis()

    private var leftChannelDrawer: LinearLayout? = null
    private var isChannelDrawerOpen: Boolean = false
    private var drawerEpgJob: Job? = null

    private var ignoreNextOkUp: Boolean = false
    private var isOkDownOnPlayer: Boolean = false

    private val osdHandler = Handler(Looper.getMainLooper())
    private var zapDelayRunnable: Runnable? = null
    private var osdHideRunnable: Runnable? = null
    private var osdEpgJob: Job? = null
    private var streamResolveJob: Job? = null
    private var cachedPlaylistUrl: String = ""
    private val liveWatchdogHandler = Handler(Looper.getMainLooper())
    private var liveWatchdogRunnable: Runnable? = null
    private var liveStallTicks: Int = 0
    private var lastLivePositionMs: Long = -1L
    private val backupTriedUrls = mutableSetOf<String>()

    private fun getSeekStepMs(): Long {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        return prefs.getInt("player_seek_seconds", 10).coerceIn(1, 300) * 1000L
    }

    @OptIn(UnstableApi::class)
    private fun applyTimeBarSeekIncrement() {
        val seekMs = getSeekStepMs()
        playerView.findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)
            ?.setKeyTimeIncrement(seekMs)
    }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)
        // BaseActivity / WallpaperThemeManager arka planı SurfaceView video yüzeyini kapatmasın
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        findViewById<ViewGroup>(android.R.id.content)?.background = null
        enforceNormalColorAndBrightness()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        maxVolume = audioManager?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) ?: 15

        playerView = findViewById(R.id.playerView)
        playerView.keepScreenOn = true

        currentUrl = intent.getStringExtra("url") ?: intent.getStringExtra("CHANNEL_URL") ?: return
        videoId = intent.getStringExtra("VIDEO_ID") ?: currentUrl
        playlistId = intent.getLongExtra("PLAYLIST_ID", -1L)
        groupName = intent.getStringExtra("GROUP_NAME") ?: ""
        seriesBaseName = intent.getStringExtra("SERIES_NAME")?.takeIf { it.isNotBlank() } ?: groupName

        val typeStr = intent.getStringExtra("CONTENT_TYPE") ?: ""
        contentType = when {
            typeStr.contains("MOVIE", true) || typeStr.contains("FILM", true) -> ContentType.MOVIE
            typeStr.contains("SERIES", true) || typeStr.contains("DIZI", true) -> ContentType.SERIES
            currentUrl.contains("movie", true) -> ContentType.MOVIE
            currentUrl.contains("series", true) -> ContentType.SERIES
            else -> ContentType.LIVE
        }

        if (contentType == ContentType.LIVE) {
            // Canlı TV'de dönen yükleme halkasını ve siyah ekran sıfırlamasını kaldır
            playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            playerView.setKeepContentOnPlayerReset(true)
        } else {
            playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            playerView.setKeepContentOnPlayerReset(false)
        }

        applyPlayerPreferences()
        applySubtitlePreferences()
        setupUIControls()
        loadPlaylistForBackgroundZapping()
        initializeExoPlayer(currentUrl)
    }

    private fun buildMediaItem(url: String): MediaItem {
        val builder = MediaItem.Builder().setUri(Uri.parse(url))
        if (url.contains(".m3u8", ignoreCase = true) || url.contains("m3u8", ignoreCase = true)) {
            builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        return builder.build()
    }

    private fun applyPreferredStreamFormat(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (contentType != ContentType.LIVE || trimmed.isBlank()) return trimmed
        if (trimmed.startsWith("stalker://", ignoreCase = true) || trimmed.contains("||STALKER_ID=")) return trimmed
        val fmtPref = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .getInt("player_live_stream_format", 0)
        if (fmtPref == 0) return trimmed

        val base = trimmed.substringBefore("?")
        val suffix = if (trimmed.contains("?")) "?" + trimmed.substringAfter("?") else ""
        return when (fmtPref) {
            1 -> if (base.endsWith(".ts", ignoreCase = true)) base.dropLast(3) + ".m3u8" + suffix else trimmed
            2 -> if (base.endsWith(".m3u8", ignoreCase = true)) base.dropLast(5) + ".ts" + suffix else trimmed
            else -> trimmed
        }
    }

    @OptIn(UnstableApi::class)
    private fun createMediaSource(url: String): MediaSource {
        val effectiveUrl = applyPreferredStreamFormat(url)
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val customUserAgent = prefs.getString("player_custom_user_agent", "")?.trim().orEmpty()
        val defaultPlayerTimeoutMs = prefs.getInt("player_network_timeout_sec", 10).coerceIn(4, 30) * 1000
        val timeoutMs = SystemSettingsManager.getEffectiveTimeoutMs(defaultPlayerTimeoutMs)

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setKeepPostFor302Redirects(true)
            .setConnectTimeoutMs(timeoutMs)
            .setReadTimeoutMs(timeoutMs)

        if (cachedPlaylistUrl.startsWith("stalker://", ignoreCase = true)) {
            val stalkerHeaders = StalkerApiClient().getPlaybackHeaders(cachedPlaylistUrl)
            httpFactory.setDefaultRequestProperties(stalkerHeaders)
            stalkerHeaders["User-Agent"]?.let { httpFactory.setUserAgent(it) }
        } else {
            val defaultUa = "IPTVSmartersPro"
            val effectiveUserAgent = if (customUserAgent.isNotEmpty()) customUserAgent else defaultUa
            httpFactory.setUserAgent(effectiveUserAgent)
            httpFactory.setDefaultRequestProperties(mapOf("Accept" to "*/*"))
        }

        return DefaultMediaSourceFactory(httpFactory).createMediaSource(buildMediaItem(effectiveUrl))
    }

    private fun prepareStreamUrl(rawUrl: String, initialHandoverDelayMs: Long = 0L, onResolved: (String) -> Unit) {
        streamResolveJob?.cancel()
        var trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            onResolved("")
            return
        }

        if (trimmed.endsWith(".null", ignoreCase = true)) {
            trimmed = trimmed.dropLast(5) + ".mp4"
        }

        val needsCheck = cachedPlaylistUrl.startsWith("stalker://", ignoreCase = true) ||
                trimmed.startsWith("ffrt", ignoreCase = true) ||
                trimmed.startsWith("ffmpeg", ignoreCase = true) ||
                !trimmed.startsWith("http", ignoreCase = true) ||
                (cachedPlaylistUrl.isBlank() && playlistId > 0L)

        if (!needsCheck && initialHandoverDelayMs <= 0L) {
            activePlayableUrl = trimmed
            onResolved(trimmed)
            return
        }

        streamResolveJob = activityIoScope.launch {
            if (initialHandoverDelayMs > 0L) {
                delay(initialHandoverDelayMs)
            }
            if (cachedPlaylistUrl.isBlank() && playlistId > 0L) {
                cachedPlaylistUrl = DatabaseHelper.getInstance(this@PlayerActivity)
                    .getAllPlaylists()
                    .firstOrNull { it.id == playlistId }?.urlOrPath ?: ""
            }

            val resolved = if (cachedPlaylistUrl.startsWith("stalker://", ignoreCase = true) ||
                trimmed.startsWith("ffrt", ignoreCase = true) ||
                trimmed.startsWith("ffmpeg", ignoreCase = true) ||
                !trimmed.startsWith("http", ignoreCase = true)
            ) {
                StalkerApiClient().resolvePlayableUrl(cachedPlaylistUrl, trimmed, contentType)
            } else {
                trimmed
            }

            val finalUrl = resolved.ifBlank { trimmed }
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                activePlayableUrl = finalUrl
                onResolved(finalUrl)
            }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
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

    private fun saveSeriesEpisodePointer(epUrl: String, epTitle: String, plId: Long) {
        if (contentType != ContentType.SERIES || epUrl.isBlank()) return
        val baseSeries = seriesBaseName.ifBlank { groupName }.ifBlank { epTitle }
        if (baseSeries.isBlank()) return
        val sKey = seriesPrefKey(baseSeries)
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).edit()
            .putString("series_last_ep_url_$sKey", epUrl)
            .putString("series_last_ep_title_$sKey", epTitle)
            .putLong("series_last_ep_pl_$sKey", plId)
            .apply()
    }

    private fun saveNextSeriesEpisodeOnFinish() {
        if (contentType != ContentType.SERIES) return
        val nextIdx = currentChannelIndex + 1
        if (nextIdx in channelList.indices) {
            val nextEp = channelList[nextIdx]
            if (nextEp.streamUrl.isNotBlank()) {
                saveSeriesEpisodePointer(nextEp.streamUrl, nextEp.title, playlistId)
            }
        }
    }

    private fun showBackupInfoBanner(panelName: String, channelTitle: String, isAuto: Boolean) {
        val banner = backupInfoBanner ?: return
        backupBannerHideRunnable?.let { osdHandler.removeCallbacks(it) }
        val cleanTitle = TitleCleaner.clean(this, channelTitle)
        val header = if (isAuto) "🛡️ Yedek panele geçildi ($panelName)" else "🛡️ Yedek yayın açıldı ($panelName)"
        banner.text = "$header\n📺 $cleanTitle"
        banner.animate().cancel()
        banner.alpha = 0f
        banner.visibility = View.VISIBLE
        banner.animate().alpha(1f).setDuration(220L).start()

        val hideTask = Runnable {
            if (!isFinishing && !isDestroyed) {
                banner.animate().alpha(0f).setDuration(350L).withEndAction {
                    banner.visibility = View.GONE
                }.start()
            }
        }
        backupBannerHideRunnable = hideTask
        osdHandler.postDelayed(hideTask, 3500L)
    }

    private fun recordRecentLiveChannel(url: String) {
        if (contentType != ContentType.LIVE || url.isBlank()) return
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val existing = (prefs.getString("recent_live_urls", "") ?: "")
            .split("|||")
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != url }
            .toMutableList()
        existing.add(0, url)
        val limited = existing.take(15)
        prefs.edit().putString("recent_live_urls", limited.joinToString("|||")).apply()
    }

    private fun updateOsdTechBadge() {
        val parts = mutableListOf<String>()
        parts.add(detectedResBadge.ifBlank { "LIVE" })
        if (detectedFpsBadge.isNotBlank()) parts.add(detectedFpsBadge)
        if (detectedAudioBadge.isNotBlank()) parts.add(detectedAudioBadge)
        val showBitrate = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .getBoolean("player_osd_show_bitrate", false)
        if (showBitrate && detectedBitrateBadge.isNotBlank()) parts.add(detectedBitrateBadge)
        osdQualityBadge?.text = parts.joinToString(" • ")
    }

    private fun applyPlayerPreferences() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        currentAspectRatioIndex = prefs.getInt("player_aspect_ratio", 0)
        applyAspectRatio()
        isResumeEnabled = prefs.getBoolean("player_resume_playback", true)
        isAutoNextEnabled = prefs.getBoolean("player_auto_next", false)
        currentPlaybackSpeed = if (contentType != ContentType.LIVE) {
            prefs.getFloat("vod_playback_speed", 1.0f).coerceIn(0.5f, 2.0f)
        } else {
            1.0f
        }
        subtitleSyncOffsetMs = if (contentType != ContentType.LIVE) {
            prefs.getLong("vod_subtitle_sync_ms", 0L).coerceIn(-5000L, 5000L)
        } else {
            0L
        }
    }

    private fun applyPlaybackSpeedToPlayer() {
        val targetSpeed = if (contentType != ContentType.LIVE) currentPlaybackSpeed else 1.0f
        player?.setPlaybackSpeed(targetSpeed)
    }

    private fun formatSyncOffset(offsetMs: Long): String {
        val sec = offsetMs / 1000.0
        return if (offsetMs > 0L) "+${String.format(Locale.US, "%.1f", sec)} sn"
        else "${String.format(Locale.US, "%.1f", sec)} sn"
    }

    private fun showPlaybackSpeedDialog() {
        val speeds = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val labels = arrayOf(
            "0.5x (Yavaş)",
            "0.75x",
            "1.0x (Normal)",
            "1.25x",
            "1.5x (Hızlı)",
            "2.0x (Çok Hızlı)"
        )

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
        }
        container.clipChildren = false; container.clipToPadding = false; ThemeHelper.applyDialogBackground(container, this)

        container.addView(TextView(this).apply {
            text = "⏩ Oynatma Hızı"
            setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 24)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            ; clipChildren = false; clipToPadding = false }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 10, 20, 10); clipChildren = false; clipToPadding = false }

        speeds.forEachIndexed { idx, spd ->
            val isCurrent = abs(currentPlaybackSpeed - spd) < 0.01f
            val btn = TextView(this).apply {
                text = if (isCurrent) "✔️ ${labels[idx]}" else labels[idx]
                textSize = 15f
                setPadding(32, 22, 32, 22)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
            }
            ThemeHelper.setupFocusableButton(btn, this) {
                currentPlaybackSpeed = spd
                getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .edit().putFloat("vod_playback_speed", spd).apply()
                applyPlaybackSpeedToPlayer()
                showZappingOverlay("⏩ Hız: ${spd}x")
                dialog.dismiss()
            }
            listContainer.addView(btn)
        }

        scrollView.addView(listContainer)
        container.addView(scrollView)
        dialog.setContentView(container)
        dialog.window?.setLayout(
            if (resources.displayMetrics.widthPixels > 1000) 800 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun showSubtitleSyncDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
        }
        container.clipChildren = false; container.clipToPadding = false; ThemeHelper.applyDialogBackground(container, this)

        val txtTitle = TextView(this).apply {
            text = "⏱️ Altyazı Senkronu"
            setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 12)
        }
        container.addView(txtTitle)

        val txtCurrent = TextView(this).apply {
            text = "Mevcut Kaydırma: ${formatSyncOffset(subtitleSyncOffsetMs)}"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 20)
        }
        container.addView(txtCurrent)

        fun updateOffset(newOffset: Long) {
            subtitleSyncOffsetMs = newOffset.coerceIn(-5000L, 5000L)
            getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                .edit().putLong("vod_subtitle_sync_ms", subtitleSyncOffsetMs).apply()
            val formatted = formatSyncOffset(subtitleSyncOffsetMs)
            txtCurrent.text = "Mevcut Kaydırma: $formatted"
            showZappingOverlay("⏱️ Altyazı Senkronu: $formatted")
        }

        val actions = listOf(
            "⏪ -0.5 sn (Altyazıyı Geri Al)" to { updateOffset(subtitleSyncOffsetMs - 500L) },
            "⏩ +0.5 sn (Altyazıyı İleri Al)" to { updateOffset(subtitleSyncOffsetMs + 500L) },
            "🔄 Sıfırla (0.0 sn)" to { updateOffset(0L) },
            "✔ Tamam" to { dialog.dismiss() }
        )

        actions.forEach { (label, action) ->
            val btn = TextView(this).apply {
                text = label
                textSize = 15f
                setPadding(32, 22, 32, 22)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
            }
            ThemeHelper.setupFocusableButton(btn, this) { action() }
            container.addView(btn)
        }

        dialog.setContentView(container)
        dialog.window?.setLayout(
            if (resources.displayMetrics.widthPixels > 1000) 800 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    @OptIn(UnstableApi::class)
    private fun applySubtitlePreferences() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val sizeIndex = prefs.getInt("subtitle_size_index", 1)
        val colorIndex = prefs.getInt("subtitle_color_index", 0)

        val textSizeSp = when (sizeIndex) {
            0 -> 15f
            1 -> 20f
            2 -> 26f
            3 -> 32f
            else -> 20f
        }

        val textColor = when (colorIndex) {
            0 -> Color.WHITE
            1 -> Color.parseColor("#FFEB3B")
            2 -> Color.parseColor("#00E5FF")
            3 -> Color.parseColor("#4CAF50")
            else -> Color.WHITE
        }

        val subBgStyle = prefs.getInt("subtitle_bg_style", 0)
        val subBgColor = when (subBgStyle) {
            1 -> Color.TRANSPARENT
            2 -> Color.parseColor("#E6000000")
            else -> Color.parseColor("#88000000")
        }

        playerView.subtitleView?.apply {
            setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            setStyle(
                CaptionStyleCompat(
                    textColor,
                    subBgColor,
                    Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                    Color.BLACK,
                    null
                )
            )
        }
    }

    // Android TV'de SurfaceView/HDR renk uzayı kaymasından doğan aşırı parlaklık ve sarı tonu engeller
    private fun enforceNormalColorAndBrightness() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
            }
            if (currentBrightness < 0f) {
                val lp = window.attributes
                if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    window.attributes = lp
                }
            }
        } catch (_: Exception) {}
    }

    private fun applyPictureSettings() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        var dimPct = prefs.getInt("player_picture_dim", 0).coerceIn(0, 60)
        var warmthPct = prefs.getInt("player_picture_warmth", 0).coerceIn(0, 40)
        if (prefs.getBoolean("player_auto_night_mode", false)) {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (hour >= 22 || hour < 7) {
                dimPct = maxOf(dimPct, 25)
                warmthPct = maxOf(warmthPct, 20)
            }
        }
        val contrastPct = prefs.getInt("player_picture_contrast", 100).coerceIn(70, 140)
        val satPct = prefs.getInt("player_picture_saturation", 100).coerceIn(60, 140)

        // 1) Karartma ve Göz Koruma (Sıcak Ton) — sıfır işlemci yüküyle her cihazda çalışır
        val overlay = pictureFilterOverlay
        if (overlay != null) {
            if (dimPct == 0 && warmthPct == 0) {
                overlay.visibility = View.GONE
            } else {
                val blackA = (dimPct / 100f).coerceIn(0f, 0.65f)
                val warmA = (warmthPct / 100f * 0.45f).coerceIn(0f, 0.25f)
                val totalA = (blackA + warmA * (1f - blackA)).coerceIn(0f, 0.75f)
                if (totalA <= 0.005f) {
                    overlay.visibility = View.GONE
                } else {
                    val warmWeight = (warmA / totalA).coerceIn(0f, 1f)
                    val r = (255 * warmWeight).toInt().coerceIn(0, 255)
                    val g = (148 * warmWeight).toInt().coerceIn(0, 255)
                    val b = (28 * warmWeight).toInt().coerceIn(0, 255)
                    val a = (totalA * 255).toInt().coerceIn(0, 210)
                    overlay.setBackgroundColor(Color.argb(a, r, g, b))
                    overlay.visibility = View.VISIBLE
                }
            }
        }

        // 2) SurfaceView kullanan PlayerView üzerinde setRenderEffect / setLayerType
        // Android 12+ (API 31+) cihazlarda videoyu tamamen siyaha çevirdiği için yalnızca
        // TextureView aktifse uygulanır; SurfaceView'da her zaman sıfırlanır.
        try {
            val isTextureSurface = playerView.videoSurfaceView is TextureView
            if (!isTextureSurface || (contrastPct == 100 && satPct == 100)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    playerView.setRenderEffect(null)
                }
                playerView.setLayerType(View.LAYER_TYPE_NONE, null)
            } else {
                val c = contrastPct / 100f
                val t = (1f - c) * 128f
                val contrastMatrix = ColorMatrix(
                    floatArrayOf(
                        c, 0f, 0f, 0f, t,
                        0f, c, 0f, 0f, t,
                        0f, 0f, c, 0f, t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                val satMatrix = ColorMatrix().apply { setSaturation(satPct / 100f) }
                contrastMatrix.postConcat(satMatrix)
                val filter = ColorMatrixColorFilter(contrastMatrix)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    playerView.setRenderEffect(RenderEffect.createColorFilterEffect(filter))
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun applyPicturePresetValues(presetIndex: Int) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val (dim, warmth, contrast, sat) = when (presetIndex) {
            1 -> intArrayOf(25, 0, 110, 100)   // Sinema (Koyu)
            2 -> intArrayOf(30, 25, 95, 90)    // Gece Modu (Sıcak)
            3 -> intArrayOf(15, 10, 90, 95)    // Yumuşak
            4 -> intArrayOf(0, 0, 120, 120)    // Canlı
            else -> intArrayOf(0, 0, 100, 100) // Orijinal
        }
        prefs.edit()
            .putInt("player_picture_preset", presetIndex)
            .putInt("player_picture_dim", dim)
            .putInt("player_picture_warmth", warmth)
            .putInt("player_picture_contrast", contrast)
            .putInt("player_picture_saturation", sat)
            .apply()
        applyPictureSettings()
    }

    private fun showPictureSettingsDialog() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = ThemeHelper.getThemeColor(this)
        val presetNames = arrayOf("Orijinal", "Sinema (Koyu)", "Gece Modu (Sıcak)", "Yumuşak", "Canlı", "Özel")

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(34, 30, 34, 30)
            clipChildren = false
            clipToPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(Color.parseColor("#CC101420"))
                setStroke(3, focusColor)
            }
        }

        container.addView(TextView(this).apply {
            text = "🎨 Görüntü Ayarları (Canlı Önizleme)"
            setTextColor(focusColor)
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(4, 0, 4, 14)
        })

        val btnPreset = TextView(this)
        val btnDim = TextView(this)
        val btnWarmth = TextView(this)
        val btnContrast = TextView(this)
        val btnSat = TextView(this)
        val btnReset = TextView(this)
        val btnClose = TextView(this)

        fun refreshLabels() {
            val pIdx = prefs.getInt("player_picture_preset", 0).coerceIn(0, presetNames.lastIndex)
            val dim = prefs.getInt("player_picture_dim", 0)
            val warm = prefs.getInt("player_picture_warmth", 0)
            val con = prefs.getInt("player_picture_contrast", 100)
            val sat = prefs.getInt("player_picture_saturation", 100)

            btnPreset.text = "🎬 Hazır Mod:  ${presetNames[pIdx]}  (Değiştir ➔)"
            btnDim.text = "🌑 Karartma (Parlaklık Kısma):  %$dim"
            btnWarmth.text = "🌙 Göz Koruma (Sıcak Ton):  %$warm"
            btnContrast.text = "🎛️ Kontrast:  %$con"
            btnSat.text = "🌈 Renk Canlılığı:  %$sat"
        }

        fun styleRow(tv: TextView, onClick: () -> Unit) {
            tv.textSize = 14.5f
            tv.setPadding(24, 18, 24, 18)
            tv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
            ThemeHelper.setupFocusableButton(tv, this) { onClick() }
        }

        fun openPictureChoiceDialog(titleStr: String, labels: Array<String>, currentIdx: Int, onPick: (Int) -> Unit) {
            val subDialog = Dialog(this)
            subDialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            subDialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            subDialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)

            val subContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(34, 30, 34, 30)
                clipChildren = false
                clipToPadding = false
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 24f
                    setColor(Color.parseColor("#E6101420"))
                    setStroke(3, focusColor)
                }
            }
            subContainer.addView(TextView(this).apply {
                text = titleStr
                setTextColor(focusColor)
                textSize = 17f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(4, 0, 4, 16)
            })

            val subScroll = ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                clipChildren = false
                clipToPadding = false
            }
            val subList = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(8, 4, 8, 4)
                clipChildren = false
                clipToPadding = false
            }

            var subFocusTarget: View? = null
            labels.forEachIndexed { idx, lbl ->
                val optBtn = TextView(this).apply {
                    text = if (idx == currentIdx) "✔️ $lbl" else lbl
                    textSize = 14.5f
                    setPadding(24, 18, 24, 18)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
                }
                if (idx == currentIdx) subFocusTarget = optBtn
                ThemeHelper.setupFocusableButton(optBtn, this) {
                    onPick(idx)
                    subDialog.dismiss()
                }
                subList.addView(optBtn)
            }

            subScroll.addView(subList)
            subContainer.addView(subScroll)
            subDialog.setContentView(subContainer)
            subDialog.window?.apply {
                setGravity(Gravity.END or Gravity.CENTER_VERTICAL)
                setLayout(
                    if (resources.displayMetrics.widthPixels > 1000) 600 else (resources.displayMetrics.widthPixels * 0.82).toInt(),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            subDialog.show()
            (subFocusTarget ?: subList.getChildAt(0))?.requestFocus()
        }

        styleRow(btnPreset) {
            val opts = arrayOf("Orijinal", "Sinema (Koyu)", "Gece Modu (Sıcak)", "Yumuşak", "Canlı")
            val cur = prefs.getInt("player_picture_preset", 0).coerceIn(0, opts.lastIndex)
            openPictureChoiceDialog("🎬 Hazır Görüntü Modu", opts, cur) { sel ->
                applyPicturePresetValues(sel)
                refreshLabels()
                showZappingOverlay("🎨 Görüntü Modu: ${opts[sel]}")
            }
        }

        styleRow(btnDim) {
            val opts = arrayOf("Kapalı (%0)", "Hafif (%10)", "Orta (%20)", "Koyu (%30)", "Çok Koyu (%40)", "Sinema (%50)", "Maksimum (%60)")
            val vals = intArrayOf(0, 10, 20, 30, 40, 50, 60)
            val curIdx = vals.indexOf(prefs.getInt("player_picture_dim", 0)).let { if (it == -1) 0 else it }
            openPictureChoiceDialog("🌑 Karartma (Parlaklık Kısma)", opts, curIdx) { sel ->
                prefs.edit().putInt("player_picture_dim", vals[sel]).putInt("player_picture_preset", 5).apply()
                applyPictureSettings()
                refreshLabels()
            }
        }

        styleRow(btnWarmth) {
            val opts = arrayOf("Kapalı (%0)", "Hafif (%10)", "Orta (%20)", "Güçlü (%30)", "Maksimum (%40)")
            val vals = intArrayOf(0, 10, 20, 30, 40)
            val curIdx = vals.indexOf(prefs.getInt("player_picture_warmth", 0)).let { if (it == -1) 0 else it }
            openPictureChoiceDialog("🌙 Göz Koruma (Sıcak Ton)", opts, curIdx) { sel ->
                prefs.edit().putInt("player_picture_warmth", vals[sel]).putInt("player_picture_preset", 5).apply()
                applyPictureSettings()
                refreshLabels()
            }
        }

        styleRow(btnContrast) {
            val opts = arrayOf("Düşük (%80)", "Hafif Düşük (%90)", "Orijinal (%100)", "Canlı (%110)", "Yüksek (%120)", "Çok Yüksek (%130)")
            val vals = intArrayOf(80, 90, 100, 110, 120, 130)
            val curIdx = vals.indexOf(prefs.getInt("player_picture_contrast", 100)).let { if (it == -1) 2 else it }
            openPictureChoiceDialog("🎛️ Kontrast", opts, curIdx) { sel ->
                prefs.edit().putInt("player_picture_contrast", vals[sel]).putInt("player_picture_preset", 5).apply()
                applyPictureSettings()
                refreshLabels()
            }
        }

        styleRow(btnSat) {
            val opts = arrayOf("Soluk (%70)", "Doğal (%85)", "Orijinal (%100)", "Canlı (%115)", "Çok Canlı (%130)")
            val vals = intArrayOf(70, 85, 100, 115, 130)
            val curIdx = vals.indexOf(prefs.getInt("player_picture_saturation", 100)).let { if (it == -1) 2 else it }
            openPictureChoiceDialog("🌈 Renk Canlılığı", opts, curIdx) { sel ->
                prefs.edit().putInt("player_picture_saturation", vals[sel]).putInt("player_picture_preset", 5).apply()
                applyPictureSettings()
                refreshLabels()
            }
        }

        btnReset.text = "🔄 Orijinale Sıfırla"
        styleRow(btnReset) {
            applyPicturePresetValues(0)
            refreshLabels()
            showZappingOverlay("🔄 Görüntü ayarları sıfırlandı")
        }

        btnClose.text = "✔ Kapat"
        btnClose.gravity = Gravity.CENTER
        styleRow(btnClose) { dialog.dismiss() }

        listOf(btnPreset, btnDim, btnWarmth, btnContrast, btnSat, btnReset, btnClose).forEach {
            container.addView(it)
        }

        refreshLabels()
        dialog.setContentView(container)
        dialog.window?.apply {
            setGravity(Gravity.END or Gravity.CENTER_VERTICAL)
            setLayout(
                if (resources.displayMetrics.widthPixels > 1000) 640 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        dialog.show()
        btnPreset.requestFocus()
    }

    private fun applyAspectRatio() {
        when (currentAspectRatioIndex) {
            0 -> playerView.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            1 -> playerView.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            2 -> playerView.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
            3 -> playerView.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
        }
    }

    private fun recallPreviousChannel() {
        if (contentType != ContentType.LIVE) return
        if (previousUrl.isBlank() || previousUrl == currentUrl) {
            showZappingOverlay("🔁 Önceki kanal yok")
            return
        }

        val targetUrl = previousUrl
        val targetTitle = previousVideoId
        val targetChannel = previousChannel
        val targetIdx = previousChannelIndex

        saveCurrentAsPrevious()

        currentUrl = targetUrl
        videoId = targetTitle
        if (targetIdx in channelList.indices) {
            currentChannelIndex = targetIdx
        }
        switchStream(currentUrl, targetChannel ?: channelList.getOrNull(currentChannelIndex))
    }

    private fun saveCurrentAsPrevious() {
        if (currentUrl.isNotBlank()) {
            previousUrl = currentUrl
            previousVideoId = videoId
            previousChannel = channelList.getOrNull(currentChannelIndex)
            previousChannelIndex = currentChannelIndex
        }
    }

    private fun openEpgGuideFromPlayer() {
        startActivity(Intent(this, EpgGuideActivity::class.java).apply {
            putExtra("PLAYLIST_ID", playlistId)
            putExtra("GROUP_NAME", groupName.ifBlank { "Tüm Kanallar" })
        })
    }

    private fun executeRemoteLongPressAction(actionCode: Int) {
        when (actionCode) {
            1 -> showPlayerLongPressMenu()
            2 -> openLeftChannelDrawer()
            3 -> showBottomOsd(channelList.getOrNull(currentChannelIndex))
            4 -> openEpgGuideFromPlayer()
            5 -> recallPreviousChannel()
            6 -> showAudioTrackDialog()
            7 -> showSubtitleTrackDialog()
            8 -> showAspectRatioDialog()
            9 -> {
                isMuted = !isMuted
                player?.volume = if (isMuted) 0f else 1f
                showZappingOverlay(if (isMuted) "🔇 Ses Kapatıldı" else "🔊 Ses Açıldı")
            }
            10 -> showSleepTimerDialog()
            11 -> showRecentChannelsStrip()
            12 -> showBackupChannelsDialog()
            13 -> switchToNextBackupChannel(isAutoFallback = false)
            14 -> {
                val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                val pinKey = "channel_pinned_${playlistId}_$videoId"
                val isPinned = prefs.getBoolean(pinKey, false)
                prefs.edit().putBoolean(pinKey, !isPinned).apply()
                showZappingOverlay(if (!isPinned) "⭐ Favorilere eklendi" else "☆ Favorilerden çıkarıldı")
            }
            15 -> {
                startActivity(Intent(this, MultiViewActivity::class.java).apply {
                    putExtra("INITIAL_URL", activePlayableUrl.ifBlank { currentUrl })
                    putExtra("INITIAL_TITLE", videoId)
                    putExtra("PLAYLIST_ID", playlistId)
                })
            }
            16 -> launchExternalPlayer(activePlayableUrl.ifBlank { currentUrl })
            17 -> tryEnterPipMode(showUnsupportedToast = true)
            18 -> startActivity(Intent(this, SettingsActivity::class.java))
            19 -> {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    putExtra("SELECTED_TYPE", "MOVIE")
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
                })
                finish()
            }
            20 -> {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    putExtra("SELECTED_TYPE", "SERIES")
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
                })
                finish()
            }
        }
    }

    private fun showAudioTrackDialog() {
        val exo = player ?: return
        val audioGroups = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
        }
        container.clipChildren = false; container.clipToPadding = false; ThemeHelper.applyDialogBackground(container, this)

        container.addView(TextView(this).apply {
            text = "🗣️ Ses Kanalı Seçimi"
            setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 24)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            ; clipChildren = false; clipToPadding = false }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 10, 20, 10); clipChildren = false; clipToPadding = false }

        val btnAuto = TextView(this).apply {
            text = "🔄 Otomatik (Varsayılan)"
            textSize = 15f
            setPadding(32, 22, 32, 22)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
        }
        ThemeHelper.setupFocusableButton(btnAuto, this) {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .build()
            showZappingOverlay("🗣️ Ses: Otomatik")
            dialog.dismiss()
        }
        listContainer.addView(btnAuto)

        if (audioGroups.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Bu yayında alternatif ses kanalı bulunamadı."
                setTextColor(Color.LTGRAY)
                textSize = 14f
                setPadding(16, 16, 16, 16)
            })
        } else {
            var trackNumber = 1
            audioGroups.forEach { group ->
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    val isSelected = group.isTrackSelected(i)
                    val lang = format.language?.uppercase(Locale.getDefault()) ?: "Bilinmeyen"
                    val label = format.label?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                    val channels = if (format.channelCount > 0) " • ${format.channelCount}ch" else ""
                    val displayTitle = "${if (isSelected) "✔️ " else ""}Ses $trackNumber: $lang$label$channels"
                    trackNumber++

                    val btnTrack = TextView(this).apply {
                        text = displayTitle
                        textSize = 15f
                        setPadding(32, 22, 32, 22)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 10 }
                    }
                    ThemeHelper.setupFocusableButton(btnTrack, this) {
                        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                            .build()
                        showZappingOverlay("🗣️ $lang$label")
                        dialog.dismiss()
                    }
                    listContainer.addView(btnTrack)
                }
            }
        }

        scrollView.addView(listContainer)
        container.addView(scrollView)

        dialog.setContentView(container)
        dialog.window?.setLayout(
            if (resources.displayMetrics.widthPixels > 1000) 800 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun showSubtitleTrackDialog() {
        val exo = player ?: return
        val textGroups = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val isDisabled = exo.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
        }
        container.clipChildren = false; container.clipToPadding = false; ThemeHelper.applyDialogBackground(container, this)

        container.addView(TextView(this).apply {
            text = "💬 Altyazı Seçimi"
            setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 24)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            ; clipChildren = false; clipToPadding = false }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 10, 20, 10); clipChildren = false; clipToPadding = false }

        val btnOff = TextView(this).apply {
            text = "${if (isDisabled) "✔️ " else ""}🚫 Altyazıyı Kapat"
            textSize = 15f
            setPadding(32, 22, 32, 22)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
        }
        ThemeHelper.setupFocusableButton(btnOff, this) {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            showZappingOverlay("💬 Altyazı: Kapalı")
            dialog.dismiss()
        }
        listContainer.addView(btnOff)

        if (textGroups.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Bu yayında gömülü altyazı bulunamadı."
                setTextColor(Color.LTGRAY)
                textSize = 14f
                setPadding(16, 16, 16, 16)
            })
        } else {
            var trackNumber = 1
            textGroups.forEach { group ->
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    val isSelected = !isDisabled && group.isTrackSelected(i)
                    val lang = format.language?.uppercase(Locale.getDefault()) ?: "Altyazı"
                    val label = format.label?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                    val displayTitle = "${if (isSelected) "✔️ " else ""}Altyazı $trackNumber: $lang$label"
                    trackNumber++

                    val btnTrack = TextView(this).apply {
                        text = displayTitle
                        textSize = 15f
                        setPadding(32, 22, 32, 22)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 10 }
                    }
                    ThemeHelper.setupFocusableButton(btnTrack, this) {
                        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                            .build()
                        applySubtitlePreferences()
                        showZappingOverlay("💬 Altyazı: $lang$label")
                        dialog.dismiss()
                    }
                    listContainer.addView(btnTrack)
                }
            }
        }

        scrollView.addView(listContainer)
        container.addView(scrollView)

        dialog.setContentView(container)
        dialog.window?.setLayout(
            if (resources.displayMetrics.widthPixels > 1000) 800 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun setupLeftChannelDrawer(focusColor: Int) {
        if (contentType != ContentType.LIVE) return
        val rootContentView = findViewById<ViewGroup>(android.R.id.content) ?: return

        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dpToPx(12), dpToPx(16), dpToPx(12), dpToPx(16))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(14).toFloat()
                setColor(Color.parseColor("#F20C0C16"))
                setStroke(dpToPx(2), focusColor)
            }
            layoutParams = FrameLayout.LayoutParams(
                dpToPx(330),
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START
            ).apply {
                topMargin = dpToPx(16)
                bottomMargin = dpToPx(16)
                marginStart = dpToPx(10)
            }
        }

        val header = TextView(this).apply {
            text = "📺 Canlı Kanallar"
            textSize = 16f
            setTextColor(focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dpToPx(8), 0, dpToPx(8), dpToPx(10))
        }
        drawer.addView(header)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
            ; clipChildren = false; clipToPadding = false }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollView.addView(listContainer)
        drawer.addView(scrollView)

        rootContentView.addView(drawer)
        leftChannelDrawer = drawer
    }

    private fun openLeftChannelDrawer() {
        if (contentType != ContentType.LIVE) return
        val drawer = leftChannelDrawer ?: return
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        val scrollView = drawer.getChildAt(1) as? ScrollView ?: return
        val listContainer = scrollView.getChildAt(0) as? LinearLayout ?: return
        listContainer.removeAllViews()
        drawerEpgJob?.cancel()

        if (channelList.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Kanal listesi yükleniyor..."
                setTextColor(Color.LTGRAY)
                textSize = 14f
                setPadding(dpToPx(10), dpToPx(12), dpToPx(10), dpToPx(12))
            })
        } else {
            var activeRow: LinearLayout? = null
            val epgSubtitleMap = mutableMapOf<Int, TextView>()

            channelList.forEachIndexed { idx, ch ->
                val isCurrent = (idx == currentChannelIndex) || (ch.streamUrl == currentUrl)
                val cleanTitle = TitleCleaner.clean(this, ch.title)

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dpToPx(6) }
                    isFocusable = true
                    isFocusableInTouchMode = false
                    isClickable = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        defaultFocusHighlightEnabled = false
                    }
                }

                val tvTitle = TextView(this).apply {
                    text = if (isCurrent) "▶ ${idx + 1}. $cleanTitle" else "${idx + 1}. $cleanTitle"
                    textSize = 14f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }

                val tvEpg = TextView(this).apply {
                    text = "🕒 Yayın akışı yükleniyor..."
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dpToPx(3), 0, 0)
                }
                epgSubtitleMap[idx] = tvEpg

                row.addView(tvTitle)
                row.addView(tvEpg)

                fun applyRowStyle(highlighted: Boolean) {
                    if (highlighted) {
                        row.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dpToPx(10).toFloat()
                            setColor(Color.argb(120, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
                            setStroke(dpToPx(2), focusColor)
                        }
                        tvTitle.setTextColor(Color.WHITE)
                        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD)
                        tvEpg.setTextColor(Color.parseColor("#F5F5F5"))
                    } else {
                        row.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dpToPx(10).toFloat()
                            setColor(if (isCurrent) Color.parseColor("#24243B") else Color.parseColor("#161624"))
                        }
                        tvTitle.setTextColor(if (isCurrent) focusColor else Color.parseColor("#E0E0E0"))
                        tvTitle.setTypeface(null, if (isCurrent) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                        tvEpg.setTextColor(if (isCurrent) Color.parseColor("#D8F8FF") else Color.parseColor("#9AA0B4"))
                    }
                }

                applyRowStyle(isCurrent)
                if (isCurrent) activeRow = row

                val selectChannel = {
                    ignoreNextOkUp = true
                    isOkDownOnPlayer = false
                    if (ch.streamUrl != currentUrl) {
                        saveCurrentAsPrevious()
                    }
                    currentChannelIndex = idx
                    currentUrl = ch.streamUrl
                    videoId = ch.title
                    closeLeftChannelDrawer(keepPlayerFocus = true)
                    switchStream(currentUrl, ch)
                }

                row.setOnFocusChangeListener { _, hasFocus -> applyRowStyle(hasFocus) }
                row.setOnClickListener { selectChannel() }
                row.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                                selectChannel()
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BACK -> {
                                closeLeftChannelDrawer(keepPlayerFocus = true)
                                true
                            }
                            else -> false
                        }
                    } else if (event.action == KeyEvent.ACTION_UP &&
                        (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                    ) {
                        true
                    } else {
                        false
                    }
                }

                listContainer.addView(row)
            }

            if (prefs.getBoolean("epg_enabled", true)) {
                drawerEpgJob = activityIoScope.launch {
                    if (cachedPlaylistUrl.isBlank() && playlistId > 0L) {
                        cachedPlaylistUrl = DatabaseHelper.getInstance(this@PlayerActivity)
                            .getAllPlaylists()
                            .firstOrNull { it.id == playlistId }?.urlOrPath ?: ""
                    }
                    if (cachedPlaylistUrl.isBlank()) {
                        withContext(Dispatchers.Main) {
                            epgSubtitleMap.values.forEach { it.text = "▶ Canlı Yayın" }
                        }
                        return@launch
                    }

                    val client = XtreamApiClient()
                    val snapshot = channelList.toList()
                    val prioritizedIndices = snapshot.indices.sortedBy { abs(it - currentChannelIndex) }

                    for (index in prioritizedIndices) {
                        if (!isChannelDrawerOpen || isFinishing || isDestroyed) return@launch
                        val ch = snapshot[index]
                        val targetPlId = if (ch.playlistId > 0L) ch.playlistId else playlistId
                        val programs = try {
                            client.getPanelEpgForChannel(
                                context = this@PlayerActivity,
                                playlistId = targetPlId,
                                playlistUrl = cachedPlaylistUrl,
                                channelTitle = ch.title,
                                streamUrl = ch.streamUrl,
                                timeShiftHours = NotificationCenterManager.getPanelTimeShift(this@PlayerActivity, targetPlId),
                                fullWithArchive = false
                            )
                        } catch (_: Exception) {
                            emptyList()
                        }
                        val epgText = if (programs.isNotEmpty()) {
                            val nowP = programs[0]
                            val range = if (nowP.startTime.isNotEmpty() && nowP.endTime.isNotEmpty()) "${nowP.startTime}-${nowP.endTime} " else ""
                            val nextHint = if (programs.size > 1) " • Sonra: ${programs[1].title}" else ""
                            "▶ $range${nowP.title}$nextHint"
                        } else {
                            "▶ Canlı Yayın"
                        }
                        withContext(Dispatchers.Main) {
                            if (isChannelDrawerOpen && !isFinishing && !isDestroyed) {
                                epgSubtitleMap[index]?.text = epgText
                            }
                        }
                    }
                }
            } else {
                epgSubtitleMap.values.forEach { it.text = "▶ Canlı Yayın" }
            }

            drawer.visibility = View.VISIBLE
            isChannelDrawerOpen = true
            activeRow?.let { target ->
                scrollView.post {
                    scrollView.smoothScrollTo(0, (target.top - dpToPx(60)).coerceAtLeast(0))
                    target.requestFocus()
                }
            } ?: run {
                drawer.requestFocus()
            }
            return
        }

        drawer.visibility = View.VISIBLE
        isChannelDrawerOpen = true
    }

    private fun closeLeftChannelDrawer(keepPlayerFocus: Boolean = true) {
        drawerEpgJob?.cancel()
        leftChannelDrawer?.visibility = View.GONE
        isChannelDrawerOpen = false
        if (keepPlayerFocus) {
            playerView.isFocusable = true
            playerView.requestFocus()
        }
    }

    @OptIn(UnstableApi::class)
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        lastUserInteractionMs = System.currentTimeMillis()
        if (isChannelDrawerOpen && event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_BACK) {
            closeLeftChannelDrawer(keepPlayerFocus = true)
            return true
        }

        // 🔢 TV Kumandası Rakam Tuşlarıyla Hızlı Kanal Atlama (0-9)
        if (contentType == ContentType.LIVE && !isChannelDrawerOpen && event.action == KeyEvent.ACTION_DOWN) {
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
                if (event.repeatCount == 0) handleNumericZapDigit(digit)
                return true
            }
            if (numZapBuffer.isNotEmpty() && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)) {
                commitNumericZap()
                return true
            }
        }

        // 🔴🟢🟡🔵 Kumanda Renkli Tuşları (Kırmızı, Yeşil, Sarı, Mavi)
        if (!isChannelDrawerOpen && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val colorActionCode = when (event.keyCode) {
                KeyEvent.KEYCODE_PROG_RED -> getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("remote_color_red_action", 12)
                KeyEvent.KEYCODE_PROG_GREEN -> getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("remote_color_green_action", 11)
                KeyEvent.KEYCODE_PROG_YELLOW -> getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("remote_color_yellow_action", 4)
                KeyEvent.KEYCODE_PROG_BLUE -> getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("remote_color_blue_action", 14)
                else -> -1
            }
            if (colorActionCode > 0) {
                executeRemoteLongPressAction(colorActionCode)
                return true
            }
        }

        // Film ve Dizilerde sağ/sol ve ileri/geri sarma tuşlarını kesinlikle Ayarlar'daki saniyeye kilitle
        if (contentType != ContentType.LIVE && !isChannelDrawerOpen && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    seekBy(getSeekStepMs())
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    seekBy(-getSeekStepMs())
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT -> {
                    val focused = currentFocus
                    val isOnTimeBarOrPlayer = !playerView.isControllerFullyVisible ||
                            focused == null ||
                            focused === playerView ||
                            focused is DefaultTimeBar
                    if (isOnTimeBarOrPlayer) {
                        val step = getSeekStepMs()
                        seekBy(if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) step else -step)
                        return true
                    }
                }
            }
        }

        return super.dispatchKeyEvent(event)
    }

    private fun setupBottomOsdBar(focusColor: Int) {
        if (contentType != ContentType.LIVE) return

        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val osdPosIndex = prefs.getInt("osd_position_index", 0)
        if (osdPosIndex == 3) {
            osdContainer = null
            return
        }

        val rootContentView = findViewById<ViewGroup>(android.R.id.content) ?: return

        val gravityMode = when (osdPosIndex) {
            1 -> Gravity.TOP
            2 -> Gravity.CENTER_VERTICAL
            else -> Gravity.BOTTOM
        }

        val rootOsd = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = when (osdPosIndex) {
                1 -> GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#F00A0A12"),
                        Color.parseColor("#CC0E0E1A"),
                        Color.parseColor("#00000000")
                    )
                )
                2 -> GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(16).toFloat()
                    setColor(Color.parseColor("#E60D0D18"))
                    setStroke(dpToPx(2), focusColor)
                }
                else -> GradientDrawable(
                    GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(
                        Color.parseColor("#F00A0A12"),
                        Color.parseColor("#CC0E0E1A"),
                        Color.parseColor("#00000000")
                    )
                )
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                gravityMode
            ).apply {
                if (osdPosIndex == 2) {
                    marginStart = dpToPx(28)
                    marginEnd = dpToPx(28)
                }
            }
        }

        val neonLine = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpToPx(2))
            setBackgroundColor(focusColor)
            alpha = 0.85f
        }

        if (osdPosIndex == 0) {
            rootOsd.addView(neonLine)
        }

        val contentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpToPx(22), dpToPx(14), dpToPx(22), dpToPx(16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val logoFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dpToPx(64), dpToPx(48)).apply {
                marginEnd = dpToPx(16)
            }
            setPadding(dpToPx(6), dpToPx(6), dpToPx(6), dpToPx(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(Color.parseColor("#AA1C1C2B"))
                setStroke(2, Color.argb(140, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
            }
        }
        osdLogoView = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        logoFrame.addView(osdLogoView)
        contentRow.addView(logoFrame)

        val middleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpToPx(16)
            }
        }

        osdChannelTitle = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
        }
        middleCol.addView(osdChannelTitle)

        osdEpgNow = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#EAEAEA"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dpToPx(3), 0, dpToPx(4))
        }
        middleCol.addView(osdEpgNow)

        osdEpgProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpToPx(4)).apply {
                bottomMargin = dpToPx(4)
            }
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(focusColor)
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#44FFFFFF"))
            visibility = View.GONE
        }
        middleCol.addView(osdEpgProgress)

        osdEpgNext = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#A5A5B5"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        middleCol.addView(osdEpgNext)

        contentRow.addView(middleCol)

        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        osdClock = TextView(this).apply {
            textSize = 19f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.END
        }
        rightCol.addView(osdClock)

        osdQualityBadge = TextView(this).apply {
            text = "LIVE"
            textSize = 11f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dpToPx(8), dpToPx(2), dpToPx(8), dpToPx(2))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpToPx(4)
                gravity = Gravity.END
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(6).toFloat()
                setColor(Color.argb(180, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
            }
        }
        rightCol.addView(osdQualityBadge)

        contentRow.addView(rightCol)
        rootOsd.addView(contentRow)

        if (osdPosIndex == 1) {
            rootOsd.addView(neonLine)
        }

        rootContentView.addView(rootOsd)
        osdContainer = rootOsd
    }

    private fun detectQualityFromTitle(title: String): String {
        val upper = title.uppercase(Locale.getDefault())
        return when {
            upper.contains("4K") || upper.contains("UHD") -> "4K"
            upper.contains("FHD") || upper.contains("1080") -> "FHD"
            upper.contains("HD") || upper.contains("720") -> "HD"
            upper.contains("SD") -> "SD"
            else -> "LIVE"
        }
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

    private fun showBottomOsd(channel: Channel? = null) {
        if (contentType != ContentType.LIVE) return
        val osd = osdContainer ?: return
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)

        val displayTitle = TitleCleaner.clean(this, channel?.title ?: videoId)
        val numPrefix = if (channelList.isNotEmpty() && currentChannelIndex in channelList.indices) {
            "${currentChannelIndex + 1} • "
        } else ""

        osdChannelTitle?.text = "$numPrefix$displayTitle"
        osdClock?.text = LangHelper.formatTime(this, Date())
        detectedResBadge = detectQualityFromTitle(channel?.title ?: videoId)
        detectedFpsBadge = ""
        detectedAudioBadge = ""
        detectedBitrateBadge = ""
        updateOsdTechBadge()

        val logoUrl = (channel?.logo?.takeIf { it.isNotBlank() } ?: channel?.logoUrl)?.trim()?.replace(" ", "%20")
        osdLogoView?.let { img ->
            if (!logoUrl.isNullOrEmpty()) {
                Glide.with(this)
                    .load(logoUrl)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .placeholder(android.R.drawable.ic_menu_gallery)
                    .error(android.R.drawable.ic_menu_gallery)
                    .into(img)
            } else {
                img.setImageResource(android.R.drawable.ic_menu_gallery)
            }
        }

        zapFallbackRunnable?.let { osdHandler.removeCallbacks(it) }
        zapSnapshotBitmap?.recycle()
        zapSnapshotBitmap = null
        osdHideRunnable?.let { osdHandler.removeCallbacks(it) }
        zapDelayRunnable?.let { osdHandler.removeCallbacks(it) }
        osd.clearAnimation()
        if (osd.visibility != View.VISIBLE) {
            osd.alpha = 0f
            osd.visibility = View.VISIBLE
            osd.animate().alpha(1f).setDuration(200).start()
        }

        val isEpgEnabled = prefs.getBoolean("epg_enabled", true)
        osdEpgJob?.cancel()

        if (!isEpgEnabled) {
            osdEpgNow?.text = "▶ Canlı Yayın"
            osdEpgProgress?.visibility = View.GONE
            osdEpgNext?.text = ""
        } else {
            osdEpgNow?.text = "⏳ Yayın akışı yükleniyor..."
            osdEpgProgress?.visibility = View.GONE
            osdEpgNext?.text = ""

            val streamForEpg = channel?.streamUrl ?: currentUrl
            val targetPlId = if ((channel?.playlistId ?: 0L) > 0L) channel!!.playlistId else playlistId
            val timeShift = NotificationCenterManager.getPanelTimeShift(this, targetPlId)

            osdEpgJob = activityIoScope.launch {
                delay(180)
                if (cachedPlaylistUrl.isBlank() && targetPlId > 0L) {
                    cachedPlaylistUrl = DatabaseHelper.getInstance(this@PlayerActivity)
                        .getAllPlaylists()
                        .firstOrNull { it.id == targetPlId }?.urlOrPath ?: ""
                }
                val programs = XtreamApiClient().getPanelEpgForChannel(
                    context = this@PlayerActivity,
                    playlistId = targetPlId,
                    playlistUrl = cachedPlaylistUrl,
                    channelTitle = channel?.title ?: videoId,
                    streamUrl = streamForEpg,
                    timeShiftHours = timeShift,
                    fullWithArchive = false
                )

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed || currentUrl != streamForEpg) return@withContext
                    if (programs.isNotEmpty()) {
                        val nowP = programs[0]
                        val range = if (nowP.startTime.isNotEmpty() && nowP.endTime.isNotEmpty()) "${nowP.startTime} - ${nowP.endTime}  " else ""
                        osdEpgNow?.text = "▶ $range${nowP.title}"

                        val progStyle = prefs.getInt("epg_progress_bar_style", 0)
                        val progPercent = calculateEpgProgress(nowP.startTime, nowP.endTime)
                        if (progStyle != 2 && nowP.startTime.isNotEmpty() && nowP.endTime.isNotEmpty()) {
                            osdEpgProgress?.layoutParams = (osdEpgProgress?.layoutParams as? LinearLayout.LayoutParams)?.apply {
                                height = dpToPx(if (progStyle == 1) 9 else 4)
                            }
                            osdEpgProgress?.progress = progPercent
                            osdEpgProgress?.visibility = View.VISIBLE
                        } else {
                            osdEpgProgress?.visibility = View.GONE
                        }

                        if (programs.size > 1) {
                            val nextP = programs[1]
                            val nextRange = if (nextP.startTime.isNotEmpty()) "${nextP.startTime}  " else ""
                            osdEpgNext?.text = "Sonraki: $nextRange${nextP.title}"
                        } else {
                            osdEpgNext?.text = ""
                        }
                    } else {
                        osdEpgNow?.text = "▶ Canlı Yayın"
                        osdEpgProgress?.visibility = View.GONE
                        osdEpgNext?.text = "Yayın akışı bilgisi bulunamadı"
                    }
                }
            }
        }

        val timeoutMs = if (prefs.contains("player_osd_timeout")) {
            prefs.getInt("player_osd_timeout", 2000).toLong()
        } else {
            when (prefs.getInt("osd_timeout_index", 1)) {
                0 -> 2000L
                1 -> 4000L
                2 -> 6000L
                3 -> -1L
                else -> 4000L
            }
        }

        if (timeoutMs > 0L) {
            osdHideRunnable = Runnable {
                osd.animate().alpha(0f).setDuration(300).withEndAction {
                    osd.visibility = View.GONE
                }.start()
            }
            osdHandler.postDelayed(osdHideRunnable!!, timeoutMs)
        }
    }

    private fun setupUIControls() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        zappingOverlay = TextView(this).apply {
            textSize = 20f; setTextColor(Color.WHITE); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(40, 24, 40, 24); visibility = View.GONE
            background = GradientDrawable().apply { cornerRadius = 20f; setColor(Color.parseColor("#D9121212")); setStroke(4, focusColor) }
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val overlayContainer = LinearLayout(this).apply {
            gravity = Gravity.TOP or Gravity.START
            setPadding(40, 40, 0, 0)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addView(zappingOverlay)
        }
        val filterOverlay = View(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.TRANSPARENT)
            visibility = View.GONE
            isFocusable = false
            isClickable = false
        }
        (playerView.parent as? ViewGroup)?.addView(filterOverlay)
        pictureFilterOverlay = filterOverlay
        applyPictureSettings()

        val snapView = ImageView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_XY
            setBackgroundColor(Color.TRANSPARENT)
            alpha = 1f
            visibility = View.GONE
            isFocusable = false
            isClickable = false
        }
        (playerView.parent as? ViewGroup)?.addView(snapView)
        zapSnapshotOverlay = snapView
        (playerView.parent as? ViewGroup)?.addView(overlayContainer)

        val backupBanner = TextView(this).apply {
            textSize = 14.5f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dpToPx(18), dpToPx(12), dpToPx(18), dpToPx(12))
            setLineSpacing(dpToPx(3).toFloat(), 1f)
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(14).toFloat()
                setColor(Color.parseColor("#E6101828"))
                setStroke(dpToPx(2), focusColor)
            }
            elevation = dpToPx(24).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dpToPx(24)
                marginEnd = dpToPx(28)
            }
        }
        (findViewById<ViewGroup>(android.R.id.content))?.addView(backupBanner)
        backupInfoBanner = backupBanner

        setupBottomOsdBar(focusColor)
        setupLeftChannelDrawer(focusColor)

        val isTv = !packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)

        if (contentType == ContentType.LIVE) {
            playerView.useController = false
        } else {
            playerView.useController = true
            val timeoutMs = prefs.getInt("player_controller_timeout", 4000)
            playerView.controllerShowTimeoutMs = timeoutMs
            applyTimeBarSeekIncrement()

            val btnExternal = playerView.findViewById<TextView>(R.id.btnCustomExternal)
            val btnPrev = playerView.findViewById<ImageButton>(R.id.custom_prev)
            val btnNext = playerView.findViewById<ImageButton>(R.id.custom_next)
            btnPlayPause = playerView.findViewById<ImageButton>(R.id.custom_play_pause)

            btnExternal?.let {
                it.background = GradientDrawable().apply { cornerRadius = 16f; setColor(Color.parseColor("#333333")) }
                ThemeHelper.setupFocusableButton(it, this) { launchExternalPlayer(activePlayableUrl.ifBlank { currentUrl }) }
            }

            fun setupIconFocus(view: ImageButton) {
                view.isFocusable = true
                view.isClickable = true
                view.setOnFocusChangeListener { v, hasFocus ->
                    if (hasFocus) {
                        v.background = GradientDrawable().apply { cornerRadius = 16f; setColor(Color.parseColor("#44FFFFFF")); setStroke(2, focusColor) }
                        v.animate().scaleX(1.15f).scaleY(1.15f).setDuration(150).start()
                    } else {
                        v.background = null
                        v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start()
                    }
                }
            }

            btnPrev?.let {
                setupIconFocus(it)
                it.setOnClickListener { playPreviousChannel() }
            }

            btnNext?.let {
                setupIconFocus(it)
                it.setOnClickListener { playNextChannel() }
            }

            btnPlayPause?.let {
                setupIconFocus(it)
                it.setOnClickListener {
                    player?.let { p ->
                        if (p.isPlaying) p.pause() else p.play()
                    }
                }
            }
        }

        setupInteraction(isTv)
    }

    private fun setupInteraction(isTv: Boolean) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val handler = Handler(Looper.getMainLooper())
        var isPlayerLongPressExecuted = false
        var playerLongPressRunnable: Runnable? = null

        var isDirLongPressExecuted = false
        var dirLongPressRunnable: Runnable? = null
        var activeDirKeyCode = -1

        playerView.isFocusable = true
        playerView.requestFocus()

        playerView.setOnKeyListener { _, keyCode, event ->
            val invertDir = prefs.getBoolean("remote_invert_channel_buttons", false)
            val longPressMs = prefs.getInt("remote_long_press_ms", 800).toLong()
            val seekStepMs = getSeekStepMs()

            val longUpAction = prefs.getInt("remote_long_press_up_action", 0)
            val longDownAction = prefs.getInt("remote_long_press_down_action", 0)
            val longLeftAction = prefs.getInt("remote_long_press_left_action", 0)
            val longRightAction = prefs.getInt("remote_long_press_right_action", 0)

            fun triggerShortUp() {
                if (contentType == ContentType.LIVE) {
                    if (prefs.getInt("player_zapping_mode", 0) == 1) {
                        openLeftChannelDrawer()
                    } else {
                        if (invertDir) playPreviousChannel() else playNextChannel()
                    }
                }
            }

            fun triggerShortDown() {
                if (contentType == ContentType.LIVE) {
                    if (prefs.getInt("player_zapping_mode", 0) == 1) {
                        openLeftChannelDrawer()
                    } else {
                        if (invertDir) playNextChannel() else playPreviousChannel()
                    }
                }
            }

            fun triggerShortRight() {
                if (contentType == ContentType.LIVE) {
                    when (prefs.getInt("remote_live_right_action", 0)) {
                        1 -> showBottomOsd(channelList.getOrNull(currentChannelIndex))
                        2 -> openEpgGuideFromPlayer()
                        else -> recallPreviousChannel()
                    }
                } else {
                    seekBy(seekStepMs)
                }
            }

            fun triggerShortLeft() {
                if (contentType == ContentType.LIVE) {
                    when (prefs.getInt("remote_live_left_action", 0)) {
                        1 -> openEpgGuideFromPlayer()
                        2 -> recallPreviousChannel()
                        else -> openLeftChannelDrawer()
                    }
                } else {
                    seekBy(-seekStepMs)
                }
            }

            if (event.action == KeyEvent.ACTION_DOWN) {
                if (isChannelDrawerOpen) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_BACK) {
                        closeLeftChannelDrawer(keepPlayerFocus = true)
                        return@setOnKeyListener true
                    }
                    return@setOnKeyListener false
                }

                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                        if (contentType == ContentType.LIVE) {
                            if (keyCode == KeyEvent.KEYCODE_DPAD_UP && longUpAction != 0) {
                                if (event.repeatCount == 0) {
                                    isDirLongPressExecuted = false
                                    activeDirKeyCode = keyCode
                                    dirLongPressRunnable = Runnable {
                                        isDirLongPressExecuted = true
                                        executeRemoteLongPressAction(longUpAction)
                                    }
                                    handler.postDelayed(dirLongPressRunnable!!, longPressMs)
                                }
                            } else {
                                triggerShortUp()
                            }
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        if (contentType == ContentType.LIVE) {
                            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && longDownAction != 0) {
                                if (event.repeatCount == 0) {
                                    isDirLongPressExecuted = false
                                    activeDirKeyCode = keyCode
                                    dirLongPressRunnable = Runnable {
                                        isDirLongPressExecuted = true
                                        executeRemoteLongPressAction(longDownAction)
                                    }
                                    handler.postDelayed(dirLongPressRunnable!!, longPressMs)
                                }
                            } else {
                                triggerShortDown()
                            }
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (event.repeatCount == 0) {
                            isOkDownOnPlayer = true
                            ignoreNextOkUp = false
                            isPlayerLongPressExecuted = false
                            playerLongPressRunnable = Runnable {
                                isPlayerLongPressExecuted = true
                                showPlayerLongPressMenu()
                            }
                            handler.postDelayed(playerLongPressRunnable!!, longPressMs)
                        }
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (contentType == ContentType.LIVE && longRightAction != 0) {
                            if (event.repeatCount == 0) {
                                isDirLongPressExecuted = false
                                activeDirKeyCode = keyCode
                                dirLongPressRunnable = Runnable {
                                    isDirLongPressExecuted = true
                                    executeRemoteLongPressAction(longRightAction)
                                }
                                handler.postDelayed(dirLongPressRunnable!!, longPressMs)
                            }
                        } else {
                            triggerShortRight()
                        }
                        return@setOnKeyListener true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (contentType == ContentType.LIVE && longLeftAction != 0) {
                            if (event.repeatCount == 0) {
                                isDirLongPressExecuted = false
                                activeDirKeyCode = keyCode
                                dirLongPressRunnable = Runnable {
                                    isDirLongPressExecuted = true
                                    executeRemoteLongPressAction(longLeftAction)
                                }
                                handler.postDelayed(dirLongPressRunnable!!, longPressMs)
                            }
                        } else {
                            triggerShortLeft()
                        }
                        return@setOnKeyListener true
                    }
                }
            } else if (event.action == KeyEvent.ACTION_UP) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (activeDirKeyCode == keyCode) {
                            dirLongPressRunnable?.let { handler.removeCallbacks(it) }
                            activeDirKeyCode = -1
                            if (!isDirLongPressExecuted) triggerShortUp()
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (activeDirKeyCode == keyCode) {
                            dirLongPressRunnable?.let { handler.removeCallbacks(it) }
                            activeDirKeyCode = -1
                            if (!isDirLongPressExecuted) triggerShortDown()
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (activeDirKeyCode == keyCode) {
                            dirLongPressRunnable?.let { handler.removeCallbacks(it) }
                            activeDirKeyCode = -1
                            if (!isDirLongPressExecuted) triggerShortRight()
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (activeDirKeyCode == keyCode) {
                            dirLongPressRunnable?.let { handler.removeCallbacks(it) }
                            activeDirKeyCode = -1
                            if (!isDirLongPressExecuted) triggerShortLeft()
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        playerLongPressRunnable?.let { handler.removeCallbacks(it) }
                        if (ignoreNextOkUp || !isOkDownOnPlayer) {
                            ignoreNextOkUp = false
                            isOkDownOnPlayer = false
                            return@setOnKeyListener true
                        }
                        isOkDownOnPlayer = false
                        if (!isPlayerLongPressExecuted) {
                            if (contentType == ContentType.LIVE) {
                                when (prefs.getInt("remote_live_ok_action", 0)) {
                                    1 -> showBottomOsd(channelList.getOrNull(currentChannelIndex))
                                    2 -> showPlayerLongPressMenu()
                                    else -> {
                                        prefs.edit().putString("last_watched_channel_url", currentUrl).apply()
                                        finish()
                                    }
                                }
                            } else {
                                if (playerView.isControllerFullyVisible) {
                                    playerView.hideController()
                                } else {
                                    playerView.showController()
                                }
                            }
                        }
                        return@setOnKeyListener true
                    }
                }
            }
            false
        }

        var startX = 0f; var startY = 0f
        var isSwiping = false

        playerView.setOnTouchListener { _, event ->
            val longPressMs = prefs.getInt("remote_long_press_ms", 800).toLong()
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    if (isChannelDrawerOpen) {
                        closeLeftChannelDrawer(keepPlayerFocus = true)
                        return@setOnTouchListener true
                    }
                    startX = event.x; startY = event.y
                    isSwiping = false
                    isPlayerLongPressExecuted = false
                    playerLongPressRunnable = Runnable {
                        isPlayerLongPressExecuted = true
                        showPlayerLongPressMenu()
                    }
                    handler.postDelayed(playerLongPressRunnable!!, longPressMs)
                    contentType == ContentType.LIVE
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val deltaX = event.x - startX
                    val deltaY = event.y - startY
                    if (Math.abs(deltaX) > 50 || Math.abs(deltaY) > 50) {
                        isSwiping = true
                        playerLongPressRunnable?.let { handler.removeCallbacks(it) }

                        if (!isTv && Math.abs(deltaY) > Math.abs(deltaX)) {
                            if (startX > resources.displayMetrics.widthPixels / 2) {
                                audioManager?.let { am ->
                                    val currentVol = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                                    val newVol = Math.max(0, Math.min(maxVolume, currentVol + if (deltaY < 0) 1 else -1))
                                    am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, newVol, 0)
                                    showZappingOverlay("🔊 Ses: $newVol / $maxVolume")
                                    startY = event.y
                                }
                            } else {
                                val lp = window.attributes
                                if (currentBrightness == -1f) currentBrightness = lp.screenBrightness
                                if (currentBrightness < 0) currentBrightness = 0.5f
                                currentBrightness = Math.max(0.01f, Math.min(1f, currentBrightness + if (deltaY < 0) 0.05f else -0.05f))
                                lp.screenBrightness = currentBrightness
                                window.attributes = lp
                                showZappingOverlay("☀️ Parlaklık: ${(currentBrightness * 100).toInt()}%")
                                startY = event.y
                            }
                        }
                    }
                    contentType == ContentType.LIVE
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    playerLongPressRunnable?.let { handler.removeCallbacks(it) }

                    if (!isSwiping && !isPlayerLongPressExecuted) {
                        if (contentType == ContentType.LIVE) {
                            prefs.edit().putString("last_watched_channel_url", currentUrl).apply()
                            finish()
                        }
                    }
                    contentType == ContentType.LIVE
                }
                else -> false
            }
        }
    }

    private fun seekBy(offsetMs: Long) {
        player?.let { exo ->
            val pos = exo.currentPosition.coerceAtLeast(0L)
            val dur = exo.duration
            val rawTarget = pos + offsetMs
            val target = if (dur > 0L && dur != C.TIME_UNSET) {
                rawTarget.coerceIn(0L, dur)
            } else {
                rawTarget.coerceAtLeast(0L)
            }
            exo.seekTo(target)
            val sec = (Math.abs(offsetMs) / 1000L).coerceAtLeast(1L)
            val msg = if (offsetMs > 0) "⏩ İleri ${sec} sn" else "⏪ Geri ${sec} sn"
            showZappingOverlay(msg)
        }
    }

    private fun showZappingOverlay(message: String) {
        zappingOverlay.text = message
        zappingOverlay.visibility = View.VISIBLE
        zappingOverlay.clearAnimation(); zappingOverlay.alpha = 1.0f
        Handler(Looper.getMainLooper()).postDelayed({
            val fadeOut = AlphaAnimation(1.0f, 0.0f).apply { duration = 500 }
            zappingOverlay.startAnimation(fadeOut); zappingOverlay.visibility = View.GONE
        }, 2000)
    }

    // Başlıktan yapım yılını bulur (MainActivity'deki sıralama ile aynı kural)
    private fun extractYear(title: String): Int {
        val maxYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1
        Regex("""\(((?:19|20)\d{2})\)""").findAll(title).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let {
            if (it in 1930..maxYear) return it
        }
        return Regex("""(?<!\d)((?:19|20)\d{2})(?!\d)""").findAll(title)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .lastOrNull { it in 1930..maxYear } ?: 0
    }

    private fun extractImdbRating(title: String): Double {
        val match = Regex("""\b([0-9]\.[0-9])\b""").find(title)
        return match?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
    }

    private fun loadPlaylistForBackgroundZapping() {
        if (contentType == ContentType.SERIES) {
            val episodeUrls = intent.getStringArrayListExtra("EPISODE_URLS")
            val episodeTitles = intent.getStringArrayListExtra("EPISODE_TITLES")
            if (!episodeUrls.isNullOrEmpty()) {
                val epChannels = mutableListOf<Channel>()
                for (i in episodeUrls.indices) {
                    val epUrl = episodeUrls[i]
                    val epTitle = if (episodeTitles != null && i < episodeTitles.size) episodeTitles[i] else "Bölüm ${i + 1}"
                    epChannels.add(
                        Channel(
                            title = epTitle,
                            streamUrl = epUrl,
                            groupTitle = groupName,
                            contentType = ContentType.SERIES
                        )
                    )
                }
                channelList = epChannels
                val passedIndex = intent.getIntExtra("EPISODE_INDEX", -1)
                currentChannelIndex = if (passedIndex in channelList.indices) {
                    passedIndex
                } else {
                    channelList.indexOfFirst { it.streamUrl == currentUrl }.coerceAtLeast(0)
                }
                return
            }
        }

        activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(this@PlayerActivity)
            val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val allPlaylists = dbHelper.getAllPlaylists().filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }

            if (playlistId == -1L || groupName.isEmpty()) {
                if (allPlaylists.isNotEmpty()) {
                    playlistId = allPlaylists[0].id
                    val visibleCategories = dbHelper.getFilteredCategoriesByType(this@PlayerActivity, playlistId, contentType).filter { prefs.getBoolean("group_visible_${playlistId}_$it", true) }
                    if (visibleCategories.isNotEmpty()) groupName = visibleCategories[0]
                }
            }

            cachedPlaylistUrl = allPlaylists.firstOrNull { it.id == playlistId }?.urlOrPath ?: ""

            var channels = if (playlistId != -1L && groupName.isNotEmpty()) dbHelper.getChannelsByGroup(playlistId, contentType, groupName) else emptyList()
            channels = channels.filter { prefs.getBoolean("channel_visible_${playlistId}_${it.title}", true) }

            if (contentType != ContentType.LIVE) {
                val trLocale = Locale("tr", "TR")
                channels = when (prefs.getInt("vod_sort_mode", 0)) {
                    1 -> channels.sortedByDescending { it.id }
                    2 -> channels.sortedBy { it.id }
                    3 -> channels.sortedBy { it.title.lowercase(trLocale) }
                    4 -> channels.sortedByDescending { it.title.lowercase(trLocale) }
                    5 -> channels.sortedByDescending { extractImdbRating(it.title) }
                    6 -> channels.sortedWith(compareBy<Channel> { extractYear(it.title) == 0 }.thenByDescending { extractYear(it.title) })
                    7 -> channels.sortedWith(compareBy<Channel> { extractYear(it.title) == 0 }.thenBy { extractYear(it.title) })
                    else -> channels
                }
            }

            withContext(Dispatchers.Main) {
                channelList = channels.toMutableList()
                currentChannelIndex = channelList.indexOfFirst { (if (!it.streamUrl.isNullOrEmpty()) it.streamUrl else "") == currentUrl }
                if (currentChannelIndex == -1 && channelList.isNotEmpty()) currentChannelIndex = 0

                if (contentType == ContentType.LIVE && currentChannelIndex in channelList.indices) {
                    showBottomOsd(channelList[currentChannelIndex])
                }
            }
        }
    }

    // Kanal geçiş animasyonu: 0 Kapalı, 1 Solma, 2 Yatay Kayma, 3 Dikey Kayma, 4 Yakınlaşma, 5 Uzaklaşma, 6 Rastgele
    private var zapDirection: Int = 1

    private fun zapAnimationLabel(mode: Int): String = when (mode) {
        1 -> "Solma (Fade)"
        2 -> "Yatay Kayma"
        3 -> "Dikey Kayma"
        4 -> "Yakınlaşma (Zoom In)"
        5 -> "Uzaklaşma (Zoom Out)"
        6 -> "Rastgele"
        else -> "Kapalı"
    }

    private fun zapSpeedLabel(speedMode: Int): String = when (speedMode) {
        0 -> "Çok Hızlı"
        1 -> "Hızlı"
        3 -> "Yavaş"
        4 -> "Çok Yavaş"
        else -> "Normal"
    }

    private fun zapDurationMs(speedMode: Int): Long = when (speedMode) {
        0 -> 180L
        1 -> 260L
        3 -> 520L
        4 -> 720L
        else -> 360L
    }

    private fun resetZapViewTransform() {
        zapFallbackRunnable?.let { osdHandler.removeCallbacks(it) }
        zapFallbackRunnable = null
        val v: View = playerView
        v.animate().cancel()
        v.alpha = 1f
        v.translationX = 0f
        v.translationY = 0f
        v.scaleX = 1f
        v.scaleY = 1f
        zapSnapshotOverlay?.let { s ->
            s.animate().cancel()
            s.alpha = 1f
            s.translationX = 0f
            s.translationY = 0f
            s.scaleX = 1f
            s.scaleY = 1f
            s.visibility = View.GONE
        }
    }

    // Eski kanalın son karesini anlık yakalayıp ekranda tutar -> siyah ekranı sıfırlar
    @OptIn(UnstableApi::class)
    private fun captureOutgoingFrameForTransition(onReady: () -> Unit) {
        if (contentType != ContentType.LIVE || isPipModeActive) {
            onReady()
            return
        }
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val rawMode = prefs.getInt("zapping_animation", 0)
        val snapView = zapSnapshotOverlay
        val surfaceView = playerView.videoSurfaceView
        if (rawMode == 0 || snapView == null || surfaceView == null) {
            pendingZapReveal = false
            resetZapViewTransform()
            onReady()
            return
        }

        // Eski kanal karesini hızlı ve düşük RAM'li (640x360) olarak yakala
        val capW = 640
        val capH = 360
        try {
            if (surfaceView is TextureView && surfaceView.isAvailable) {
                val bmp = surfaceView.getBitmap(capW, capH)
                if (bmp != null) {
                    zapSnapshotBitmap?.recycle()
                    zapSnapshotBitmap = bmp
                    showFrozenSnapshot(snapView, bmp)
                }
                onReady()
            } else if (surfaceView is SurfaceView && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && surfaceView.holder.surface.isValid) {
                val bmp = Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888)
                var callbackDone = false
                PixelCopy.request(surfaceView, bmp, { result ->
                    if (callbackDone) return@request
                    callbackDone = true
                    if (result == PixelCopy.SUCCESS && !isFinishing && !isDestroyed) {
                        zapSnapshotBitmap?.recycle()
                        zapSnapshotBitmap = bmp
                        showFrozenSnapshot(snapView, bmp)
                    } else {
                        bmp.recycle()
                    }
                    onReady()
                }, osdHandler)
            } else {
                onReady()
            }
        } catch (_: Exception) {
            onReady()
        }
    }

    private fun showFrozenSnapshot(snapView: ImageView, bmp: Bitmap) {
        snapView.animate().cancel()
        snapView.setImageBitmap(bmp)
        snapView.alpha = 1f
        snapView.translationX = 0f
        snapView.translationY = 0f
        snapView.scaleX = 1f
        snapView.scaleY = 1f
        snapView.visibility = View.VISIBLE
        pendingZapReveal = true

        // Güvenlik zaman aşımı: yeni kanal 3.5 sn içinde kare çizemezse eski kareyi temizle
        zapFallbackRunnable?.let { osdHandler.removeCallbacks(it) }
        val fallback = Runnable {
            if (pendingZapReveal && !isFinishing && !isDestroyed) {
                pendingZapReveal = false
                resetZapViewTransform()
            }
        }
        zapFallbackRunnable = fallback
        osdHandler.postDelayed(fallback, 3500L)
    }

    // Yeni kanalın ilk gerçek karesi geldiğinde eski kanalı kaydırıp/zoomlayıp yeni kanalı oynatır
    private fun revealNewChannelWithAnimation() {
        if (!pendingZapReveal) return
        pendingZapReveal = false
        zapFallbackRunnable?.let { osdHandler.removeCallbacks(it) }
        zapFallbackRunnable = null

        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val rawMode = prefs.getInt("zapping_animation", 0)
        val mode = if (rawMode == 6) (1..5).random() else rawMode
        val snapView = zapSnapshotOverlay
        if (mode == 0 || snapView == null || snapView.visibility != View.VISIBLE) {
            resetZapViewTransform()
            return
        }

        val durMs = zapDurationMs(prefs.getInt("zapping_animation_speed", 1))
        val interp = DecelerateInterpolator(1.6f)
        val v: View = playerView
        val w = v.width.coerceAtLeast(resources.displayMetrics.widthPixels).toFloat()
        val h = v.height.coerceAtLeast(resources.displayMetrics.heightPixels).toFloat()

        v.animate().cancel()
        snapView.animate().cancel()

        val cleanupEnd = Runnable {
            snapView.visibility = View.GONE
            snapView.alpha = 1f
            snapView.translationX = 0f
            snapView.translationY = 0f
            snapView.scaleX = 1f
            snapView.scaleY = 1f
        }

        when (mode) {
            1 -> {
                // Yumuşak Geçiş (Cross-Fade)
                v.alpha = 1f
                snapView.alpha = 1f
                snapView.animate().alpha(0f).setDuration(durMs).setInterpolator(interp).withEndAction(cleanupEnd).start()
            }
            2 -> {
                // Yatay Kayma (Eski kanal sola/sağa kayarken yeni kanal hemen ardından gelir)
                v.translationX = w * 0.35f * zapDirection
                v.alpha = 1f
                v.animate().translationX(0f).setDuration(durMs).setInterpolator(interp).start()
                snapView.animate().translationX(-w * zapDirection).alpha(0.3f).setDuration(durMs).setInterpolator(interp).withEndAction(cleanupEnd).start()
            }
            3 -> {
                // Dikey Kayma (Eski kanal yukarı/aşağı kayarken yeni kanal yerine oturur)
                v.translationY = h * 0.35f * zapDirection
                v.alpha = 1f
                v.animate().translationY(0f).setDuration(durMs).setInterpolator(interp).start()
                snapView.animate().translationY(-h * zapDirection).alpha(0.3f).setDuration(durMs).setInterpolator(interp).withEndAction(cleanupEnd).start()
            }
            4 -> {
                // Yakınlaşarak Geçiş (Zoom In: Eski kanal dışa doğru büyüyüp kaybolurken yeni kanal içten dışa açılır)
                v.scaleX = 0.82f
                v.scaleY = 0.82f
                v.alpha = 1f
                v.animate().scaleX(1f).scaleY(1f).setDuration(durMs).setInterpolator(interp).start()
                snapView.animate().scaleX(1.28f).scaleY(1.28f).alpha(0f).setDuration(durMs).setInterpolator(interp).withEndAction(cleanupEnd).start()
            }
            5 -> {
                // Uzaklaşarak Geçiş (Zoom Out: Eski kanal küçülüp giderken yeni kanal üstüne oturur)
                v.scaleX = 1.18f
                v.scaleY = 1.18f
                v.alpha = 1f
                v.animate().scaleX(1f).scaleY(1f).setDuration(durMs).setInterpolator(interp).start()
                snapView.animate().scaleX(0.75f).scaleY(0.75f).alpha(0f).setDuration(durMs).setInterpolator(interp).withEndAction(cleanupEnd).start()
            }
            else -> cleanupEnd.run()
        }
    }

    @OptIn(UnstableApi::class)
    private fun switchStream(newUrl: String, channel: Channel? = null) {
        recordRecentLiveChannel(newUrl)
        if (contentType == ContentType.SERIES) {
            saveSeriesEpisodePointer(newUrl, channel?.title ?: videoId, playlistId)
        }
        if (contentType == ContentType.LIVE) {
            showBottomOsd(channel)
        } else {
            showZappingOverlay("▶ $videoId")
        }
        captureOutgoingFrameForTransition {
            prepareStreamUrl(newUrl, 0L) { resolvedUrl ->
                if (resolvedUrl.isBlank()) return@prepareStreamUrl
                player?.let { exoPlayer ->
                    playerView.player = exoPlayer
                    exoPlayer.setMediaSource(createMediaSource(resolvedUrl), true)
                    exoPlayer.prepare()
                    applyPlaybackSpeedToPlayer()
                    exoPlayer.playWhenReady = true
                }
            }
        }
    }

    private fun triggerZappingSwitch(targetUrl: String, targetChannel: Channel) {
        zapDelayRunnable?.let { osdHandler.removeCallbacks(it) }
        val delayMs = if (contentType == ContentType.LIVE) {
            getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).getInt("player_zapping_delay_ms", 0).toLong()
        } else 0L
        if (delayMs > 0L) {
            showBottomOsd(targetChannel)
            val task = Runnable {
                if (!isFinishing && !isDestroyed && currentUrl == targetUrl) {
                    switchStream(targetUrl, targetChannel)
                }
            }
            zapDelayRunnable = task
            osdHandler.postDelayed(task, delayMs)
        } else {
            switchStream(targetUrl, targetChannel)
        }
    }

    private fun playNextChannel() {
        if (channelList.isNotEmpty()) {
            saveCurrentAsPrevious()
            currentChannelIndex = (currentChannelIndex + 1) % channelList.size
            zapDirection = 1
            val nextChannel = channelList[currentChannelIndex]
            val nextUrl = nextChannel.streamUrl
            if (nextUrl.isNotEmpty()) {
                currentUrl = nextUrl
                videoId = nextChannel.title
                triggerZappingSwitch(currentUrl, nextChannel)
            }
        }
    }

    private fun playPreviousChannel() {
        if (channelList.isNotEmpty()) {
            saveCurrentAsPrevious()
            currentChannelIndex = if (currentChannelIndex - 1 < 0) channelList.size - 1 else currentChannelIndex - 1
            zapDirection = -1
            val prevChannel = channelList[currentChannelIndex]
            val prevUrl = prevChannel.streamUrl
            if (prevUrl.isNotEmpty()) {
                currentUrl = prevUrl
                videoId = prevChannel.title
                triggerZappingSwitch(currentUrl, prevChannel)
            }
        }
    }

    private fun launchExternalPlayer(url: String?) {
        if (isFinishing || isDestroyed) return
        if (url.isNullOrEmpty()) {
            Toast.makeText(this, "Geçersiz yayın adresi", Toast.LENGTH_SHORT).show()
            return
        }
        if (externalPlayerDialog?.isShowing == true) return

        try {
            val uri = Uri.parse(url)
            val pm = packageManager
            val foundPlayers = LinkedHashMap<String, String>()

            val knownPackages = listOf(
                "org.videolan.vlc",
                "com.mxtech.videoplayer.ad",
                "com.mxtech.videoplayer.pro",
                "org.courville.nova",
                "com.brouken.player",
                "org.xbmc.kodi",
                "is.xyz.mpv"
            )
            for (pkg in knownPackages) {
                try {
                    val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getApplicationInfo(pkg, 0)
                    }
                    foundPlayers[pkg] = pm.getApplicationLabel(appInfo).toString()
                } catch (_: Exception) {
                }
            }

            val baseIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/*")
            }
            val resolveInfos = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(baseIntent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(baseIntent, 0)
                }
            } catch (_: Exception) {
                emptyList()
            }

            val browserKeywords = listOf("chrome", "browser", "firefox", "opera", "edge", "yandex", "ucmobile", "miui.globalbrowser")
            for (info in resolveInfos) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == packageName || foundPlayers.containsKey(pkg)) continue
                if (browserKeywords.any { pkg.contains(it, ignoreCase = true) }) continue
                foundPlayers[pkg] = info.loadLabel(pm).toString()
            }

            if (foundPlayers.isEmpty()) {
                Toast.makeText(this, "Cihazda harici video oynatıcı (VLC / MX Player vb.) bulunamadı.", Toast.LENGTH_LONG).show()
                return
            }

            val dialog = Dialog(this)
            externalPlayerDialog = dialog
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            dialog.setOnDismissListener { externalPlayerDialog = null }

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(40, 40, 40, 40)
            }
            container.clipChildren = false; container.clipToPadding = false; ThemeHelper.applyDialogBackground(container, this)

            container.addView(TextView(this).apply {
                text = "🚀 Harici Oynatıcı Seçin"
                setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity))
                textSize = 18f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, 20)
            })

            val scrollView = ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                ; clipChildren = false; clipToPadding = false }
            val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 10, 20, 10); clipChildren = false; clipToPadding = false }

            foundPlayers.forEach { (pkgName, appName) ->
                val btnPlayer = TextView(this).apply {
                    text = "▶ $appName"
                    textSize = 15f
                    setPadding(32, 22, 32, 22)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 10 }
                }
                ThemeHelper.setupFocusableButton(btnPlayer, this) {
                    dialog.dismiss()
                    try {
                        player?.pause()
                        val playIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndTypeAndNormalize(uri, "video/*")
                            setPackage(pkgName)
                            putExtra("title", videoId)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(playIntent)
                    } catch (e: Exception) {
                        Toast.makeText(this, "$appName başlatılamadı", Toast.LENGTH_SHORT).show()
                    }
                }
                listContainer.addView(btnPlayer)
            }

            scrollView.addView(listContainer)
            container.addView(scrollView)

            dialog.setContentView(container)
            dialog.window?.setLayout(
                if (resources.displayMetrics.widthPixels > 1000) 800 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            if (!isFinishing && !isDestroyed) {
                dialog.show()
                listContainer.getChildAt(0)?.requestFocus()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Harici oynatıcı başlatılamadı: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    @OptIn(UnstableApi::class)
    private fun initializeExoPlayer(url: String) {
        recordRecentLiveChannel(url)
        if (contentType == ContentType.SERIES) {
            saveSeriesEpisodePointer(url, videoId, playlistId)
        }
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val appLang = LangHelper.getCurrentLanguage(this)
        val seekStepMs = getSeekStepMs()

        val bufferMode = prefs.getInt("player_buffer_size", 1)
        val (minBuf, maxBuf, startBuf, rebuf) = when (bufferMode) {
            0 -> arrayOf(10_000, 25_000, 1_500, 3_000)   // Hızlı Zapping
            2 -> arrayOf(30_000, 60_000, 4_000, 8_000)   // Stabil Mod
            3 -> arrayOf(45_000, 90_000, 6_000, 10_000)  // Ultra Stabil (Geniş Tampon)
            else -> arrayOf(15_000, 40_000, 2_500, 5_000) // Standart (Dengeli RAM)
        }
        val isLiteMode = SystemSettingsManager.isLiteModeEnabled(this)
        val backBufMs = if (isLiteMode) 2_000 else if (bufferMode >= 2) 15_000 else 5_000
        // Canlı yayında ilk görüntü çok hızlı gelsin (hızlı zapping için 700 ms, standartta 1000 ms)
        val startBufMs = if (contentType == ContentType.LIVE) {
            when (bufferMode) {
                0 -> 700
                1 -> 1_000
                else -> minOf(startBuf, 1_800)
            }
        } else minOf(startBuf, 1_500)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minBuf, maxBuf, startBufMs, rebuf)
            .setBackBuffer(backBufMs, false)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val hwAccelMode = prefs.getInt("player_hw_acceleration", 0) // 0: Tam GPU, 1: Yazılım, 2: Otomatik
        val renderersFactory = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(
                when (hwAccelMode) {
                    1 -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                    2 -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                    else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                }
            )

        val trackSelector = DefaultTrackSelector(this).apply {
            if (prefs.getBoolean("player_tunneled_playback", false) && playerView.videoSurfaceView is SurfaceView) {
                setParameters(buildUponParameters().setTunnelingEnabled(true))
            }
        }

        val exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setReleaseTimeoutMs(150)
            .setDetachSurfaceTimeoutMs(300)
            .setSeekBackIncrementMs(seekStepMs)
            .setSeekForwardIncrementMs(seekStepMs)
            .setHandleAudioBecomingNoisy(true)
            .build()
        // Android TV bekleme/uyku modunu ve Wi-Fi kopmasını engellemek için WAKE_MODE_NETWORK zorunlu
        exoPlayer.setWakeMode(C.WAKE_MODE_NETWORK)
        player = exoPlayer

        val trackBuilder = exoPlayer.trackSelectionParameters.buildUpon()
        when (prefs.getInt("player_default_audio_lang", 0)) {
            1 -> trackBuilder.setPreferredAudioLanguages("tur", "tr")
            2 -> trackBuilder.setPreferredAudioLanguages("eng", "en")
            3 -> { /* Orijinal / Otomatik */ }
            else -> trackBuilder.setPreferredAudioLanguages(appLang.iso639, appLang.code)
        }
        when (prefs.getInt("player_default_subtitle_lang", 0)) {
            1 -> trackBuilder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            2 -> trackBuilder.setPreferredTextLanguages("tur", "tr")
            3 -> trackBuilder.setPreferredTextLanguages("eng", "en")
            else -> trackBuilder.setPreferredTextLanguages(appLang.iso639, appLang.code)
        }
        when (prefs.getInt("player_max_resolution", 0)) {
            1 -> trackBuilder.setMaxVideoSize(1920, 1080)
            2 -> trackBuilder.setMaxVideoSize(1280, 720)
        }
        exoPlayer.trackSelectionParameters = trackBuilder.build()

        playerView.player = exoPlayer
        exoPlayer.repeatMode = Player.REPEAT_MODE_OFF

        val isAutoReconnect = prefs.getBoolean("player_auto_reconnect", true)
        var reconnectAttempts = 0

        exoPlayer.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (pendingZapReveal) {
                    revealNewChannelWithAnimation()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (contentType == ContentType.LIVE && videoSize.height > 0) {
                    detectedResBadge = when {
                        videoSize.height >= 2000 -> "4K"
                        videoSize.height >= 1000 -> "FHD"
                        videoSize.height >= 700 -> "HD"
                        else -> "SD"
                    }
                    updateOsdTechBadge()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (contentType != ContentType.LIVE) return
                var fpsStr = ""
                var audioStr = ""

                for (group in tracks.groups) {
                    if (!group.isSelected) continue
                    for (i in 0 until group.length) {
                        if (!group.isTrackSelected(i)) continue
                        val fmt = group.getTrackFormat(i)
                        if (group.type == C.TRACK_TYPE_VIDEO) {
                            if (fmt.frameRate > 0f) {
                                fpsStr = "${fmt.frameRate.roundToInt()} FPS"
                                SystemSettingsManager.applyAutoFrameRate(this@PlayerActivity, fmt.frameRate)
                            }
                            if (fmt.bitrate > 0) {
                                val mbps = fmt.bitrate / 1_000_000.0
                                detectedBitrateBadge = String.format(Locale.US, "%.1f Mbps", mbps)
                            }
                        } else if (group.type == C.TRACK_TYPE_AUDIO) {
                            val mime = fmt.sampleMimeType?.lowercase(Locale.getDefault()) ?: ""
                            val codecName = when {
                                mime.contains("eac3") -> "EAC3"
                                mime.contains("ac3") -> "AC3"
                                mime.contains("mp4a") || mime.contains("aac") -> "AAC"
                                mime.contains("mpeg") -> "MP2"
                                mime.contains("opus") -> "OPUS"
                                else -> ""
                            }
                            val chStr = if (fmt.channelCount >= 6) " 5.1" else ""
                            if (codecName.isNotEmpty()) {
                                audioStr = "$codecName$chStr"
                            }
                        }
                    }
                }

                if (fpsStr.isNotEmpty()) detectedFpsBadge = fpsStr
                if (audioStr.isNotEmpty()) detectedAudioBadge = audioStr
                updateOsdTechBadge()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                btnPlayPause?.setImageResource(if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    reconnectAttempts = 0
                }
                if (playbackState == Player.STATE_ENDED) {
                    if (contentType == ContentType.LIVE) {
                        exoPlayer.seekToDefaultPosition()
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    } else {
                        saveNextSeriesEpisodeOnFinish()
                        if (isAutoNextEnabled) {
                            playNextChannel()
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    exoPlayer.seekToDefaultPosition()
                    exoPlayer.prepare()
                    exoPlayer.playWhenReady = true
                    return
                }
                val sysRetries = SystemSettingsManager.getReconnectAttempts(this@PlayerActivity)
                val maxRetries = if (contentType == ContentType.LIVE) {
                    if (isAutoReconnect) maxOf(15, sysRetries) else sysRetries
                } else {
                    if (isAutoReconnect) maxOf(5, sysRetries) else sysRetries
                }
                if (reconnectAttempts < maxRetries) {
                    reconnectAttempts++
                    val retryDelay = when {
                        reconnectAttempts == 1 -> 1000L
                        reconnectAttempts <= 4 -> 2500L
                        else -> 4000L
                    }
                    if (contentType == ContentType.LIVE && reconnectAttempts == 3 && prefs.getBoolean("player_auto_backup_switch", true)) {
                        switchToNextBackupChannel(isAutoFallback = true)
                        return
                    }
                    if (reconnectAttempts >= 1) {
                        showZappingOverlay("⚠️ Bağlantı yenileniyor ($reconnectAttempts/$maxRetries)")
                    }
                    liveWatchdogHandler.postDelayed({
                        if (isFinishing || isDestroyed) return@postDelayed
                        prepareStreamUrl(currentUrl, 0L) { resolvedUrl ->
                            if (resolvedUrl.isNotBlank() && player === exoPlayer && !isFinishing && !isDestroyed) {
                                exoPlayer.stop()
                                exoPlayer.clearMediaItems()
                                exoPlayer.setMediaSource(createMediaSource(resolvedUrl), true)
                                exoPlayer.prepare()
                                exoPlayer.playWhenReady = true
                            }
                        }
                    }, retryDelay)
                } else {
                    val autoExt = prefs.getBoolean("player_auto_external_on_error", false)
                    if (autoExt) {
                        Toast.makeText(this@PlayerActivity, "🚀 Harici oynatıcıya aktarılıyor...", Toast.LENGTH_SHORT).show()
                        launchExternalPlayer(applyPreferredStreamFormat(activePlayableUrl.ifBlank { currentUrl }))
                    } else {
                        Toast.makeText(this@PlayerActivity, "❌ Yayın oynatılamıyor (${error.errorCodeName})", Toast.LENGTH_LONG).show()
                    }
                }
            }
        })
        exoPlayer.volume = if (isMuted) 0f else 1f

        val handoverDelay = 0L
        prepareStreamUrl(url, handoverDelay) { resolvedUrl ->
            if (resolvedUrl.isBlank() || player !== exoPlayer) return@prepareStreamUrl
            exoPlayer.setMediaSource(createMediaSource(resolvedUrl), true)
            exoPlayer.prepare()
            applyPlaybackSpeedToPlayer()

            if (isResumeEnabled && contentType != ContentType.LIVE) {
                val savedPosition = prefs.getLong("resume_pos_$videoId", 0L)
                if (savedPosition > 5000L) exoPlayer.seekTo(savedPosition)
            }
            exoPlayer.playWhenReady = true
            if (contentType == ContentType.LIVE) {
                startLivePlaybackWatchdog()
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun startLivePlaybackWatchdog() {
        stopLivePlaybackWatchdog()
        liveStallTicks = 0
        lastLivePositionMs = -1L
        liveWatchdogRunnable = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed || contentType != ContentType.LIVE) return
                val inactHours = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .getInt("system_inactivity_shutdown_hours", 0)
                if (inactHours > 0 && (System.currentTimeMillis() - lastUserInteractionMs) >= inactHours * 3_600_000L) {
                    finish()
                    return
                }
                // Ekranın ve TV'nin uykuya geçmesini kesin olarak engelle
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                playerView.keepScreenOn = true
                val exo = player
                if (exo != null && exo.playWhenReady) {
                    val state = exo.playbackState
                    val pos = exo.currentPosition
                    val isStuck = (state == Player.STATE_BUFFERING || state == Player.STATE_IDLE || state == Player.STATE_ENDED) ||
                            (state == Player.STATE_READY && pos == lastLivePositionMs)
                    if (isStuck) {
                        liveStallTicks++
                        // ~25 saniye boyunca yayın ilerlemezse akışı otomatik tazele
                        if (liveStallTicks >= 3) {
                            liveStallTicks = 0
                            prepareStreamUrl(currentUrl, 0L) { resolvedUrl ->
                                if (resolvedUrl.isNotBlank() && player === exo && !isFinishing && !isDestroyed) {
                                    exo.stop()
                                    exo.clearMediaItems()
                                    exo.setMediaSource(createMediaSource(resolvedUrl), true)
                                    exo.prepare()
                                    exo.playWhenReady = true
                                }
                            }
                        }
                    } else {
                        liveStallTicks = 0
                        lastLivePositionMs = pos
                    }
                }
                liveWatchdogHandler.postDelayed(this, 8_000L)
            }
        }
        liveWatchdogHandler.postDelayed(liveWatchdogRunnable!!, 10_000L)
    }

    private fun stopLivePlaybackWatchdog() {
        liveWatchdogRunnable?.let { liveWatchdogHandler.removeCallbacks(it) }
        liveWatchdogRunnable = null
        liveStallTicks = 0
    }


    // =========================================================================
    // 🛡️ AKILLI YEDEK KANAL GEÇİŞİ (MAÇLARDA DONMA KURTARICISI)
    // =========================================================================
    private fun normalizeChannelNameForBackup(rawTitle: String): String {
        var t = rawTitle.lowercase(Locale("tr", "TR"))
            .replace('ı', 'i').replace('ç', 'c').replace('ş', 's')
            .replace('ğ', 'g').replace('ö', 'o').replace('ü', 'u')
        t = t.replace(Regex("\\[[^\\]]*\\]|\\([^\\)]*\\)"), " ")
        t = t.replace(Regex("[^a-z0-9]+"), " ").trim()
        t = t.replace(Regex("\\b(tr|tur|turkey|turkiye|hd|fhd|uhd|qhd|sd|4k|8k|hevc|h265|raw|vip|rec|res|orjinal|orijinal|backup|yedek|new|yeni|live|canli|tv|channel)\\b"), " ")
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private fun toSqlWildcardToken(normToken: String): String {
        val sb = StringBuilder(normToken.length)
        for (ch in normToken) {
            when (ch) {
                'i', 'c', 'g', 'o', 's', 'u' -> sb.append('_')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun findBackupChannelsForCurrent(onResult: (List<Pair<Channel, String>>) -> Unit) {
        val targetNorm = normalizeChannelNameForBackup(videoId)
        if (targetNorm.length < 2) {
            onResult(emptyList())
            return
        }
        val activeUrlSnap = currentUrl
        val sqlTokens = targetNorm.split(" ")
            .filter { it.isNotBlank() }
            .map { toSqlWildcardToken(it) }
            .filter { token -> token.any { it != '_' } }
            .take(4)

        activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(this@PlayerActivity)
            val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val playlists = dbHelper.getAllPlaylists().filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }
            val panelNameMap = playlists.associate { pl ->
                pl.id to (prefs.getString("panel_alias_${pl.id}", pl.name) ?: pl.name)
            }
            val playlistIds = playlists.map { it.id }
            val matches = mutableListOf<Pair<Channel, String>>()
            val seenUrls = hashSetOf(activeUrlSnap)

            val candidates = if (sqlTokens.isNotEmpty()) {
                dbHelper.searchLiveCandidatesForBackup(playlistIds, sqlTokens, limit = 200)
            } else {
                emptyList()
            }

            for (ch in candidates) {
                if (ch.streamUrl.isBlank() || !seenUrls.add(ch.streamUrl)) continue
                val norm = normalizeChannelNameForBackup(ch.title)
                if (norm == targetNorm) {
                    val pName = panelNameMap[ch.playlistId] ?: "Panel"
                    matches.add(ch to pName)
                }
            }
            withContext(Dispatchers.Main) {
                if (!isFinishing && !isDestroyed) onResult(matches)
            }
        }
    }

    private fun switchToNextBackupChannel(isAutoFallback: Boolean) {
        backupTriedUrls.add(currentUrl)
        findBackupChannelsForCurrent { backups ->
            val nextBackup = backups.firstOrNull { !backupTriedUrls.contains(it.first.streamUrl) }
                ?: backups.firstOrNull()
            if (nextBackup == null) {
                if (!isAutoFallback) {
                    showZappingOverlay("🛡️ Bu kanal için başka yedek yayın bulunamadı")
                }
                return@findBackupChannelsForCurrent
            }
            val (ch, panelName) = nextBackup
            backupTriedUrls.add(ch.streamUrl)
            saveCurrentAsPrevious()
            currentUrl = ch.streamUrl
            videoId = ch.title
            if (ch.playlistId > 0L && ch.playlistId != playlistId) {
                playlistId = ch.playlistId
                cachedPlaylistUrl = ""
            }
            showBackupInfoBanner(panelName, ch.title, isAutoFallback)
            switchStream(ch.streamUrl, ch)
        }
    }

    private fun showBackupChannelsDialog() {
        showZappingOverlay("🛡️ Yedek yayınlar taranıyor...")
        findBackupChannelsForCurrent { backups ->
            if (backups.isEmpty()) {
                Toast.makeText(this, "🛡️ Bu kanalın başka kalite veya panelde yedeği bulunamadı.", Toast.LENGTH_LONG).show()
                return@findBackupChannelsForCurrent
            }

            val dialog = Dialog(this)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(40, 36, 40, 36)
            }
            container.clipChildren = false; container.clipToPadding = false; ThemeHelper.applyDialogBackground(container, this)

            container.addView(TextView(this).apply {
                text = "🛡️ Yedek Yayınlar (${backups.size} Alternatif)"
                setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity))
                textSize = 18f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, 18)
            })

            val scrollView = ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (resources.displayMetrics.heightPixels * 0.55).toInt()
                )
                ; clipChildren = false; clipToPadding = false }
            val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 10, 20, 10); clipChildren = false; clipToPadding = false }

            backups.take(25).forEach { (ch, panelName) ->
                val cleanTitle = TitleCleaner.clean(this, ch.title)
                val btn = TextView(this).apply {
                    text = "▶ $cleanTitle   •   [$panelName]"
                    textSize = 14.5f
                    setPadding(28, 20, 28, 20)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 10 }
                }
                ThemeHelper.setupFocusableButton(btn, this) {
                    dialog.dismiss()
                    saveCurrentAsPrevious()
                    currentUrl = ch.streamUrl
                    videoId = ch.title
                    if (ch.playlistId > 0L && ch.playlistId != playlistId) {
                        playlistId = ch.playlistId
                        cachedPlaylistUrl = ""
                    }
                    showBackupInfoBanner(panelName, ch.title, isAuto = false)
                    switchStream(ch.streamUrl, ch)
                }
                listContainer.addView(btn)
            }

            scrollView.addView(listContainer)
            container.addView(scrollView)

            dialog.setContentView(container)
            dialog.window?.setLayout(
                if (resources.displayMetrics.widthPixels > 1000) 860 else (resources.displayMetrics.widthPixels * 0.88).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            dialog.show()
            listContainer.getChildAt(0)?.requestFocus()
        }
    }

    // =========================================================================
    // 🕒 YAYIN ÜSTÜNDE "SON 5-6 KANAL" HIZLI GEÇİŞ ŞERİDİ
    // =========================================================================
    private fun showRecentChannelsStrip() {
        if (contentType != ContentType.LIVE) return
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (_: Exception) { Color.parseColor("#00E5FF") }

        val recentUrls = (prefs.getString("recent_live_urls", "") ?: "")
            .split("|||")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(6)

        if (recentUrls.isEmpty()) {
            showZappingOverlay("🕒 Son izlenen kanal bulunamadı")
            return
        }

        activityIoScope.launch {
            val dbHelper = DatabaseHelper.getInstance(this@PlayerActivity)
            val resolvedChannels = mutableListOf<Channel>()
            if (playlistId > 0L) {
                resolvedChannels.addAll(dbHelper.getChannelsByUrls(playlistId, recentUrls))
            }
            if (resolvedChannels.size < recentUrls.size) {
                val foundUrls = resolvedChannels.map { it.streamUrl }.toSet()
                val missing = recentUrls.filter { !foundUrls.contains(it) }
                if (missing.isNotEmpty()) {
                    for (pl in dbHelper.getAllPlaylists()) {
                        if (pl.id == playlistId) continue
                        resolvedChannels.addAll(dbHelper.getChannelsByUrls(pl.id, missing))
                    }
                }
            }
            val ordered = recentUrls.mapNotNull { u -> resolvedChannels.firstOrNull { it.streamUrl == u } }.take(6)

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed || ordered.isEmpty()) {
                    if (!isFinishing && !isDestroyed) showZappingOverlay("🕒 Son izlenen kanal bulunamadı")
                    return@withContext
                }

                var stripPopup: android.widget.PopupWindow? = null

                val container = LinearLayout(this@PlayerActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable(
                        GradientDrawable.Orientation.BOTTOM_TOP,
                        intArrayOf(Color.parseColor("#F5080A12"), Color.parseColor("#CC0D101C"), Color.TRANSPARENT)
                    )
                    setPadding(dpToPx(20), dpToPx(24), dpToPx(20), dpToPx(20))
                }

                container.addView(TextView(this@PlayerActivity).apply {
                    text = "🕒 Son İzlenen Kanallar (Hızlı Geçiş)"
                    setTextColor(focusColor)
                    textSize = 14f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setPadding(dpToPx(6), 0, 0, dpToPx(10))
                })

                val hScroll = HorizontalScrollView(this@PlayerActivity).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }

                val row = LinearLayout(this@PlayerActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                ordered.forEachIndexed { idx, ch ->
                    val isNow = ch.streamUrl == currentUrl
                    val card = LinearLayout(this@PlayerActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8))
                        layoutParams = LinearLayout.LayoutParams(dpToPx(130), dpToPx(86)).apply {
                            marginEnd = dpToPx(10)
                        }
                        isFocusable = true
                        isFocusableInTouchMode = false
                        isClickable = true
                    }

                    val img = ImageView(this@PlayerActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(dpToPx(64), dpToPx(38))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    }
                    val logo = (ch.logo?.takeIf { it.isNotBlank() } ?: ch.logoUrl)?.trim()?.replace(" ", "%20")
                    if (!logo.isNullOrEmpty()) {
                        Glide.with(this@PlayerActivity).load(logo).diskCacheStrategy(DiskCacheStrategy.ALL).into(img)
                    } else {
                        img.setImageResource(android.R.drawable.ic_menu_slideshow)
                    }

                    val tvName = TextView(this@PlayerActivity).apply {
                        text = (if (isNow) "▶ " else "") + TitleCleaner.clean(this@PlayerActivity, ch.title)
                        setTextColor(if (isNow) focusColor else Color.WHITE)
                        textSize = 11.5f
                        setTypeface(null, if (isNow) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        setPadding(0, dpToPx(6), 0, 0)
                    }

                    card.addView(img)
                    card.addView(tvName)

                    fun styleCard(focused: Boolean) {
                        card.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dpToPx(12).toFloat()
                            setColor(if (focused) Color.argb(145, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)) else Color.parseColor("#CC181C2C"))
                            setStroke(if (focused) dpToPx(3) else dpToPx(1), if (focused) Color.WHITE else if (isNow) focusColor else Color.parseColor("#44FFFFFF"))
                        }
                        card.scaleX = if (focused) 1.06f else 1.0f
                        card.scaleY = if (focused) 1.06f else 1.0f
                    }
                    styleCard(false)
                    card.setOnFocusChangeListener { _, hasFocus -> styleCard(hasFocus) }

                    val selectRecent = {
                        stripPopup?.dismiss()
                        if (ch.streamUrl != currentUrl) {
                            saveCurrentAsPrevious()
                            currentUrl = ch.streamUrl
                            videoId = ch.title
                            if (ch.playlistId > 0L && ch.playlistId != playlistId) {
                                playlistId = ch.playlistId
                                cachedPlaylistUrl = ""
                            }
                            switchStream(ch.streamUrl, ch)
                        }
                    }
                    card.setOnClickListener { selectRecent() }
                    card.setOnKeyListener { _, keyCode, event ->
                        if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                            selectRecent()
                            true
                        } else if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_BACK) {
                            stripPopup?.dismiss()
                            true
                        } else false
                    }

                    row.addView(card)
                }

                hScroll.addView(row)
                container.addView(hScroll)

                stripPopup = android.widget.PopupWindow(
                    container,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    true
                ).apply {
                    elevation = 50f
                    setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                    showAtLocation(playerView, Gravity.BOTTOM, 0, 0)
                }
                row.post { (row.getChildAt(1) ?: row.getChildAt(0))?.requestFocus() }
            }
        }
    }

    private fun showPlayerLongPressMenu() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Color.parseColor("#F2000000"), Color.parseColor("#99000000"), Color.TRANSPARENT))
            setPadding(0, 60, 0, 40)
        }

        val neonLine = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 4).apply { bottomMargin = 24 }
            setBackgroundColor(focusColor)
            alpha = 0.7f
        }
        container.addView(neonLine)

        val scrollView = HorizontalScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); isHorizontalScrollBarEnabled = false; isFillViewport = true; setPadding(32, 0, 32, 0) ; clipChildren = false; clipToPadding = false }
        val optionsContainer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        var popupWindow: android.widget.PopupWindow? = null

        val pinKey = "channel_pinned_${playlistId}_$videoId"
        val isPinned = prefs.getBoolean(pinKey, false)

        val availableActions = mutableMapOf<String, Pair<String, () -> Unit>>(
            "btn_settings" to ("⚙️ Ayarlar (Genel)" to { startActivity(Intent(this, SettingsActivity::class.java)) }),
            "btn_epg_guide" to ("📅 TV Rehberi" to { openEpgGuideFromPlayer() }),
            "btn_recall" to ("🔁 Önceki Kanal" to { recallPreviousChannel() }),
            "btn_recent_strip" to ("🕒 Son Kanallar" to { popupWindow?.dismiss(); showRecentChannelsStrip() }),
            "btn_backup_channel" to ("🛡️ Yedek Kanal" to { popupWindow?.dismiss(); showBackupChannelsDialog() }),
            "btn_audio_track" to ("🗣️ Ses Kanalı" to { showAudioTrackDialog(); popupWindow?.dismiss() }),
            "btn_subtitle" to ("💬 Altyazı" to { showSubtitleTrackDialog(); popupWindow?.dismiss() }),
            "btn_external" to ("🚀 Harici Oynatıcıda (VLC vb.) Aç" to { launchExternalPlayer(activePlayableUrl.ifBlank { currentUrl }) }),
            "btn_fav" to ((if (isPinned) "☆ Favoriden Çıkar" else "⭐ Favoriye Ekle") to { prefs.edit().putBoolean(pinKey, !isPinned).apply(); showZappingOverlay(if (!isPinned) "⭐ Favorilere eklendi" else "☆ Favorilerden çıkarıldı") }),
            "btn_audio" to ((if (isMuted) "🔊 Sesi Aç" else "🔇 Sesi Kapat") to { isMuted = !isMuted; player?.volume = if (isMuted) 0f else 1f; showZappingOverlay(if (isMuted) "🔇 Ses Kapatıldı" else "🔊 Ses Açıldı") }),
            "btn_ratio" to ("📐 Görüntü Oranı" to { showAspectRatioDialog(); popupWindow?.dismiss() }),
            "btn_picture" to ("🎨 Görüntü Ayarı" to { showPictureSettingsDialog(); popupWindow?.dismiss() }),
            "btn_pip" to ("🔲 PiP Modu" to { tryEnterPipMode(showUnsupportedToast = true) }),
            "btn_multiview" to ("📺 Çoklu Ekran" to {
                startActivity(Intent(this, MultiViewActivity::class.java).apply {
                    putExtra("INITIAL_URL", activePlayableUrl.ifBlank { currentUrl })
                    putExtra("INITIAL_TITLE", videoId)
                    putExtra("PLAYLIST_ID", playlistId)
                })
            }),
            "btn_sleep" to ("⏱️ Uyku" to { showSleepTimerDialog(); popupWindow?.dismiss() }),
            "btn_vod" to ("🎬 Filmler" to { startActivity(Intent(this, MainActivity::class.java).apply { putExtra("SELECTED_TYPE", "MOVIE"); flags = Intent.FLAG_ACTIVITY_CLEAR_TOP }); finish() }),
            "btn_series" to ("🍿 Diziler" to { startActivity(Intent(this, MainActivity::class.java).apply { putExtra("SELECTED_TYPE", "SERIES"); flags = Intent.FLAG_ACTIVITY_CLEAR_TOP }); finish() })
        )

        if (contentType == ContentType.LIVE) {
            val zapMode = prefs.getInt("zapping_animation", 0)
            availableActions["btn_zap_anim"] = ("🎞️ Kanal Geçişi: ${zapAnimationLabel(zapMode)}" to {
                showZapAnimationDialog()
                popupWindow?.dismiss()
            })
            val zapSpeed = prefs.getInt("zapping_animation_speed", 2)
            availableActions["btn_zap_speed"] = ("⚡ Geçiş Hızı: ${zapSpeedLabel(zapSpeed)}" to {
                showZapSpeedDialog()
                popupWindow?.dismiss()
            })
        }

        if (contentType != ContentType.LIVE) {
            availableActions["btn_playback_speed"] = ("⏩ Hız (${currentPlaybackSpeed}x)" to {
                showPlaybackSpeedDialog()
                popupWindow?.dismiss()
            })
            availableActions["btn_subtitle_sync"] = ("⏱️ Altyazı Senkronu (${formatSyncOffset(subtitleSyncOffsetMs)})" to {
                showSubtitleSyncDialog()
                popupWindow?.dismiss()
            })
        }

        val currentOrderStr = prefs.getString("quick_menu_order", availableActions.keys.joinToString(",")) ?: availableActions.keys.joinToString(",")
        val orderedKeys = currentOrderStr.split(",").toMutableList()
        if (contentType != ContentType.LIVE) {
            if (!orderedKeys.contains("btn_playback_speed")) orderedKeys.add(1.coerceAtMost(orderedKeys.size), "btn_playback_speed")
            if (!orderedKeys.contains("btn_subtitle_sync")) orderedKeys.add(2.coerceAtMost(orderedKeys.size), "btn_subtitle_sync")
        }
        if (contentType == ContentType.LIVE) {
            if (!orderedKeys.contains("btn_recent_strip")) orderedKeys.add(1.coerceAtMost(orderedKeys.size), "btn_recent_strip")
            if (!orderedKeys.contains("btn_backup_channel")) orderedKeys.add(2.coerceAtMost(orderedKeys.size), "btn_backup_channel")
            if (!orderedKeys.contains("btn_epg_guide")) orderedKeys.add(3.coerceAtMost(orderedKeys.size), "btn_epg_guide")
            if (!orderedKeys.contains("btn_recall")) orderedKeys.add(4.coerceAtMost(orderedKeys.size), "btn_recall")
        }
        if (contentType == ContentType.LIVE && !orderedKeys.contains("btn_zap_anim")) orderedKeys.add("btn_zap_anim")
        if (contentType == ContentType.LIVE && !orderedKeys.contains("btn_zap_speed")) {
            val zapIdx = orderedKeys.indexOf("btn_zap_anim")
            if (zapIdx != -1) orderedKeys.add(zapIdx + 1, "btn_zap_speed") else orderedKeys.add("btn_zap_speed")
        }
        if (!orderedKeys.contains("btn_audio_track")) orderedKeys.add(3.coerceAtMost(orderedKeys.size), "btn_audio_track")
        if (!orderedKeys.contains("btn_subtitle")) orderedKeys.add(4.coerceAtMost(orderedKeys.size), "btn_subtitle")
        if (!orderedKeys.contains("btn_picture")) {
            val ratioIdx = orderedKeys.indexOf("btn_ratio")
            if (ratioIdx != -1) orderedKeys.add(ratioIdx + 1, "btn_picture") else orderedKeys.add("btn_picture")
        }
        if (!orderedKeys.contains("btn_multiview")) {
            val pipIdx = orderedKeys.indexOf("btn_pip")
            if (pipIdx != -1) orderedKeys.add(pipIdx + 1, "btn_multiview") else orderedKeys.add("btn_multiview")
        }

        val keepOpenKeys = setOf("btn_ratio", "btn_picture", "btn_zap_anim", "btn_zap_speed", "btn_sleep", "btn_audio_track", "btn_subtitle", "btn_playback_speed", "btn_subtitle_sync", "btn_recent_strip", "btn_backup_channel")

        orderedKeys.filter { availableActions.containsKey(it) && prefs.getBoolean("show_$it", true) }.forEach { key ->
            val action = availableActions[key]!!
            val btnOption = TextView(this).apply {
                text = action.first; textSize = 15f; setTextColor(Color.parseColor("#EAEAEA")); gravity = Gravity.CENTER; setPadding(48, 24, 48, 24)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = 16; leftMargin = 8 }
                isFocusable = true; isClickable = true; isFocusableInTouchMode = false
            }
            btnOption.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.background = GradientDrawable().apply { cornerRadius = 24f; setColor(Color.parseColor("#33FFFFFF")); setStroke(3, focusColor) }
                    (v as TextView).setTextColor(Color.WHITE); v.setTypeface(null, android.graphics.Typeface.BOLD)
                    v.animate().scaleX(1.05f).scaleY(1.05f).setDuration(150).start()
                } else {
                    v.background = null; (v as TextView).setTextColor(Color.parseColor("#EAEAEA")); v.setTypeface(null, android.graphics.Typeface.NORMAL)
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start()
                }
            }
            val clickAction = { action.second(); if (!keepOpenKeys.contains(key)) popupWindow?.dismiss() }
            btnOption.setOnClickListener { clickAction() }
            btnOption.setOnKeyListener { _, keyCode, event -> if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) { clickAction(); true } else false }
            optionsContainer.addView(btnOption)
        }

        scrollView.addView(optionsContainer)
        container.addView(scrollView)
        popupWindow = android.widget.PopupWindow(container, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = 50f; setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); animationStyle = android.R.style.Animation_InputMethod
            showAtLocation(playerView, Gravity.BOTTOM, 0, 0)
        }
    }

    private fun showAspectRatioDialog() {
        val options = arrayOf("Sığdır (Orijinal)", "Yakınlaştır (Zoom)", "Ekranı Doldur (Fill)", "Geniş Ekran")
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
        }
        container.clipChildren = false; container.clipToPadding = false; ThemeHelper.applyDialogBackground(container, this)

        val txtTitle = TextView(this).apply {
            text = "📐 Görüntü Oranı"
            setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 24)
        }
        container.addView(txtTitle)

        options.forEachIndexed { index, title ->
            val displayTitle = if (index == currentAspectRatioIndex) "✔️ $title" else title
            val btnOption = TextView(this).apply {
                text = displayTitle
                textSize = 15f
                setPadding(32, 24, 32, 24)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
            }
            ThemeHelper.setupFocusableButton(btnOption, this) {
                currentAspectRatioIndex = index
                applyAspectRatio()
                getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .edit().putInt("player_aspect_ratio", currentAspectRatioIndex).apply()
                showZappingOverlay("📐 Oran: $title")
                dialog.dismiss()
            }
            container.addView(btnOption)
        }

        dialog.setContentView(container)
        dialog.window?.setLayout(
            if (resources.displayMetrics.widthPixels > 1000) 800 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun showZapAnimationDialog() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val currentMode = prefs.getInt("zapping_animation", 0).coerceIn(0, 6)
        val options = arrayOf(
            "Kapalı (Anında Geçiş)",
            "Yumuşak Geçiş (Solma / Fade)",
            "Yatay Kayma (Sağ / Sol)",
            "Dikey Kayma (Yukarı / Aşağı)",
            "Yakınlaşarak Geçiş (Zoom In)",
            "Uzaklaşarak Geçiş (Zoom Out)",
            "Rastgele (Karışık)"
        )

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
            clipChildren = false
            clipToPadding = false
        }
        ThemeHelper.applyDialogBackground(container, this)

        container.addView(TextView(this).apply {
            text = "🎞️ Kanal Geçiş Animasyonu"
            setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 24)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            clipChildren = false
            clipToPadding = false
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 10, 20, 10)
            clipChildren = false
            clipToPadding = false
        }

        var focusTarget: View? = null
        options.forEachIndexed { index, title ->
            val btnOption = TextView(this).apply {
                text = if (index == currentMode) "✔️ $title" else title
                textSize = 15f
                setPadding(32, 22, 32, 22)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
            }
            if (index == currentMode) focusTarget = btnOption
            ThemeHelper.setupFocusableButton(btnOption, this) {
                prefs.edit().putInt("zapping_animation", index).apply()
                showZappingOverlay("🎞️ Kanal Geçişi: ${zapAnimationLabel(index)}")
                dialog.dismiss()
            }
            listContainer.addView(btnOption)
        }

        scrollView.addView(listContainer)
        container.addView(scrollView)
        dialog.setContentView(container)
        dialog.window?.setLayout(
            if (resources.displayMetrics.widthPixels > 1000) 800 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
        (focusTarget ?: listContainer.getChildAt(0))?.requestFocus()
    }

    private fun showZapSpeedDialog() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val currentSpeed = prefs.getInt("zapping_animation_speed", 2).coerceIn(0, 4)
        val options = arrayOf(
            "Çok Hızlı (180 ms)",
            "Hızlı (260 ms)",
            "Normal (360 ms — Varsayılan)",
            "Yavaş (520 ms)",
            "Çok Yavaş (720 ms)"
        )

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
            clipChildren = false
            clipToPadding = false
        }
        ThemeHelper.applyDialogBackground(container, this)

        container.addView(TextView(this).apply {
            text = "⚡ Kanal Geçiş Hızı"
            setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 24)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            clipChildren = false
            clipToPadding = false
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 10, 20, 10)
            clipChildren = false
            clipToPadding = false
        }

        var focusTarget: View? = null
        options.forEachIndexed { index, title ->
            val btnOption = TextView(this).apply {
                text = if (index == currentSpeed) "✔️ $title" else title
                textSize = 15f
                setPadding(32, 22, 32, 22)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
            }
            if (index == currentSpeed) focusTarget = btnOption
            ThemeHelper.setupFocusableButton(btnOption, this) {
                prefs.edit().putInt("zapping_animation_speed", index).apply()
                showZappingOverlay("⚡ Geçiş Hızı: ${zapSpeedLabel(index)} (${zapDurationMs(index)} ms)")
                dialog.dismiss()
            }
            listContainer.addView(btnOption)
        }

        scrollView.addView(listContainer)
        container.addView(scrollView)
        dialog.setContentView(container)
        dialog.window?.setLayout(
            if (resources.displayMetrics.widthPixels > 1000) 800 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
        (focusTarget ?: listContainer.getChildAt(0))?.requestFocus()
    }

    private fun showSleepTimerDialog() {
        val options = arrayOf("Kapalı", "15 Dakika", "30 Dakika", "60 Dakika", "120 Dakika")
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40) }
        container.clipChildren = false; container.clipToPadding = false; ThemeHelper.applyDialogBackground(container, this)
        val txtTitle = TextView(this).apply { text = "⏱️ Uyku Zamanlayıcısı"; setTextColor(ThemeHelper.getThemeColor(this@PlayerActivity)); textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) }
        container.addView(txtTitle)
        options.forEachIndexed { index, title ->
            val btnOption = TextView(this).apply { text = title; textSize = 15f; setPadding(32, 24, 32, 24); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 } }
            ThemeHelper.setupFocusableButton(btnOption, this) {
                sleepTimer?.cancel()
                val minutes = when (index) { 1 -> 15; 2 -> 30; 3 -> 60; 4 -> 120; else -> 0 }
                if (minutes > 0) {
                    sleepTimer = Timer()
                    sleepTimer?.schedule(object : TimerTask() { override fun run() { runOnUiThread { finishAffinity() } } }, minutes * 60 * 1000L)
                    showZappingOverlay("Uyku Modu: $minutes Dk.")
                } else showZappingOverlay("Uyku Modu: Kapalı")
                dialog.dismiss()
            }
            container.addView(btnOption)
        }
        dialog.setContentView(container)
        dialog.window?.setLayout(if (resources.displayMetrics.widthPixels > 1000) 800 else (resources.displayMetrics.widthPixels * 0.85).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun tryEnterPipMode(showUnsupportedToast: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            try {
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
                )
            } catch (_: Exception) {
                if (showUnsupportedToast) {
                    Toast.makeText(this, "Bu cihazda veya ekranda PiP desteklenmiyor", Toast.LENGTH_SHORT).show()
                }
            }
        } else if (showUnsupportedToast) {
            Toast.makeText(this, "Cihazınız PiP desteklemiyor", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (externalPlayerDialog?.isShowing == true) return
        tryEnterPipMode(showUnsupportedToast = false)
    }
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isPipModeActive = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            playerView.useController = false
            osdContainer?.visibility = View.GONE
            backupInfoBanner?.visibility = View.GONE
            closeLeftChannelDrawer(keepPlayerFocus = false)
        } else {
            if (contentType != ContentType.LIVE) playerView.useController = true
        }
    }

    private fun saveCurrentPosition() {
        player?.let {
            if (contentType == ContentType.LIVE) return
            val editor = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).edit()
            if (isResumeEnabled && videoId.isNotEmpty() && it.duration > 0 && it.currentPosition > 5000L && it.currentPosition < it.duration - 10000L) {
                editor.putLong("resume_pos_$videoId", it.currentPosition)
                if (contentType == ContentType.SERIES && groupName.isNotEmpty()) {
                    editor.putLong("resume_pos_$groupName", it.currentPosition)
                }
            } else {
                editor.remove("resume_pos_$videoId")
                if (contentType == ContentType.SERIES && groupName.isNotEmpty()) {
                    editor.remove("resume_pos_$groupName")
                }
                if (contentType == ContentType.SERIES && it.duration > 60_000L && it.currentPosition >= it.duration - 60_000L) {
                    saveNextSeriesEpisodeOnFinish()
                }
            }
            editor.apply()
        }
    }

    override fun onResume() {
        super.onResume()
        // BaseActivity tercihinden bağımsız olarak oynatıcı açıkken TV asla uyku/bekleme moduna geçmesin
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        findViewById<ViewGroup>(android.R.id.content)?.background = null
        enforceNormalColorAndBrightness()
        playerView.keepScreenOn = true
        applyPictureSettings()
        if (player == null && currentUrl.isNotBlank()) {
            initializeExoPlayer(currentUrl)
        } else {
            player?.playWhenReady = true
            if (contentType == ContentType.LIVE) {
                startLivePlaybackWatchdog()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (!isPipModeActive) {
            stopLivePlaybackWatchdog()
            saveCurrentPosition()
            player?.pause()
        }
    }

    override fun onStop() {
        super.onStop()
        stopLivePlaybackWatchdog()
        streamResolveJob?.cancel()
        if (!isPipModeActive) {
            saveCurrentPosition()
            player?.release()
            player = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLivePlaybackWatchdog()
        liveWatchdogHandler.removeCallbacksAndMessages(null)
        externalPlayerDialog?.dismiss()
        externalPlayerDialog = null
        streamResolveJob?.cancel()
        drawerEpgJob?.cancel()
        backupBannerHideRunnable?.let { osdHandler.removeCallbacks(it) }
        osdHideRunnable?.let { osdHandler.removeCallbacks(it) }
        osdEpgJob?.cancel()
        activityIoScope.cancel()
        sleepTimer?.cancel()
        player?.release()
        player = null
    }

}