package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DecodeFormat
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

class LiveChannelAdapter(
    private val channelList: List<Channel>,
    private val onChannelClick: (Channel) -> Unit,
    private val onChannelFocus: (Channel) -> Unit,
    private val playlistUrl: String = "",
    private val timeShiftHours: Int = 0,
    private val epgEnabled: Boolean = true
) : RecyclerView.Adapter<LiveChannelAdapter.LiveViewHolder>() {

    private val displayList: MutableList<Channel> = channelList.toMutableList()
    private var actionedChannelTitle: String? = null
    private var selectedPosition: Int = RecyclerView.NO_POSITION
    // Yayın akışı sonuçları bir kez alınır, tekrar kaydırmada anında gösterilir
    private class EpgSnapshot(val text: String?, val startTime: String, val endTime: String)
    private val epgCache = HashMap<String, EpgSnapshot>()
    private val epgClient = XtreamApiClient()

    // Tek adaptör ömrü boyunca yaşayan arka plan kapsamı (her satırda yeni CoroutineScope sızmasını önler)
    private var adapterIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var attachedRecyclerView: RecyclerView? = null

    // Tema, renk, yoğunluk ve EPG ayarları adaptör başına 1 kez önbelleğe alınır
    private var cachedPrefs: android.content.SharedPreferences? = null
    private var cachedFocusColor: Int? = null
    private var cachedStrokeWidth: Int? = null
    private var cachedLowPerf: Boolean? = null
    private var cachedIsLight: Boolean? = null
    private var cachedShowNumbers: Boolean? = null
    private var cachedDensityMode: Int? = null
    private var cachedLogoMode: Int? = null
    private var cachedEpgProgressStyle: Int? = null
    private var cachedRowMinHeightPx: Int = 0
    private val formattedTitleCache = HashMap<String, String>(128)
    private val panelCustomEpgCache = HashMap<Long, Boolean>()
    private val panelTimeShiftCache = HashMap<Long, Int>()

    private fun getPrefs(context: Context): android.content.SharedPreferences {
        return cachedPrefs ?: context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).also { cachedPrefs = it }
    }

    private fun isLowPerf(context: Context): Boolean {
        cachedLowPerf?.let { return it }
        val v = getPrefs(context).getBoolean("low_perf_mode", false)
        cachedLowPerf = v
        return v
    }

    private fun isLightTheme(context: Context): Boolean {
        cachedIsLight?.let { return it }
        val v = WallpaperThemeManager.isLightThemeActive(context)
        cachedIsLight = v
        return v
    }

    private fun getDensityMode(context: Context): Int {
        cachedDensityMode?.let { return it }
        val v = getPrefs(context).getInt("channel_list_density", 0)
        cachedDensityMode = v
        return v
    }

    private fun getLogoMode(context: Context): Int {
        cachedLogoMode?.let { return it }
        val v = getPrefs(context).getInt("channel_logo_mode", 0)
        cachedLogoMode = v
        return v
    }

    private fun getEpgProgressStyle(context: Context): Int {
        cachedEpgProgressStyle?.let { return it }
        val v = getPrefs(context).getInt("epg_progress_bar_style", 0)
        cachedEpgProgressStyle = v
        return v
    }

    private fun getShowNumbers(context: Context): Boolean {
        cachedShowNumbers?.let { return it }
        val v = getPrefs(context).getBoolean("channel_show_numbers", true)
        cachedShowNumbers = v
        return v
    }

    private var cachedIsPhone: Boolean? = null

    private fun isPhoneDevice(context: Context): Boolean {
        cachedIsPhone?.let { return it }
        val pm = context.packageManager
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager
        val isTvUiMode = uiModeManager?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        val isTvFeature = pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) ||
                pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEVISION) ||
                !pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
        val isLargeScreen = context.resources.configuration.smallestScreenWidthDp >= 540
        val result = !(isTvUiMode || isTvFeature || isLargeScreen)
        cachedIsPhone = result
        return result
    }

    private fun formatChannelTitleForDisplay(context: Context, rawTitle: String): String {
        formattedTitleCache[rawTitle]?.let { return it }
        val cleaned = try { TitleCleaner.clean(context, rawTitle) } catch (_: Exception) { rawTitle }
        val trimmed = cleaned.trim()
        if (trimmed.isEmpty()) return rawTitle

        var letterCount = 0
        var upperCount = 0
        for (ch in trimmed) {
            if (ch.isLetter()) {
                letterCount++
                if (ch.isUpperCase()) upperCount++
            }
        }
        val result = if (letterCount < 4 || (upperCount.toFloat() / letterCount.toFloat()) < 0.75f) {
            trimmed
        } else {
            val trLocale = TR_LOCALE
            trimmed.split(WHITESPACE_REGEX).joinToString(" ") { token ->
                val pureAlphaNum = NON_ALNUM_UNICODE_REGEX.replace(token, "")
                val upperPure = pureAlphaNum.uppercase(java.util.Locale.US)
                if (KEEP_UPPER_ACRONYMS.contains(upperPure) || (pureAlphaNum.length <= 2 && pureAlphaNum.all { it.isDigit() || it.isUpperCase() })) {
                    token
                } else {
                    val lower = token.lowercase(trLocale)
                    val firstLetterIdx = lower.indexOfFirst { it.isLetter() }
                    if (firstLetterIdx >= 0) {
                        val before = lower.substring(0, firstLetterIdx)
                        val firstChar = lower[firstLetterIdx].toString().uppercase(trLocale)
                        val after = lower.substring(firstLetterIdx + 1)
                        before + firstChar + after
                    } else {
                        lower
                    }
                }
            }
        }
        formattedTitleCache[rawTitle] = result
        return result
    }

    private fun getCachedFocusColor(context: Context): Int {
        cachedFocusColor?.let { return it }
        val color = WallpaperThemeManager.getEffectiveFocusColor(context)
        cachedFocusColor = color
        return color
    }

    private fun getCachedStrokeWidth(context: Context): Int {
        cachedStrokeWidth?.let { return it }
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val w = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 5; 2 -> 9; else -> 5 }
        cachedStrokeWidth = w
        return w
    }

    private val focusDebounceHandler = Handler(Looper.getMainLooper())
    private var focusDebounceRunnable: Runnable? = null

    companion object {
        private const val PAYLOAD_COLOR_UPDATE = "COLOR_UPDATE"
        private const val POPUP_GUARD_MS = 650L
        private val TR_LOCALE = java.util.Locale("tr", "TR")
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val NON_ALNUM_UNICODE_REGEX = Regex("[^\\p{L}\\p{N}]")
        private val HD_REGEX = Regex("\\bHD\\b")
        private val SD_REGEX = Regex("\\bSD\\b")
        private val KEEP_UPPER_ACRONYMS = setOf(
            "TV", "HD", "FHD", "UHD", "4K", "8K", "SD", "HEVC", "H265", "H264", "RAW", "VIP",
            "TR", "UK", "US", "USA", "DE", "FR", "IT", "ES", "NL", "RU", "AR", "AZ", "EU",
            "TRT", "ATV", "CNN", "NTV", "TLC", "DMAX", "NBA", "NFL", "NHL", "UFC", "WWE",
            "BBC", "HBO", "AMC", "AXN", "FX", "MTV", "VH1", "MGM", "TCM", "ESPN", "FOX",
            "NOW", "A2", "TGRT", "BJK", "FB", "GS", "TS", "PPV", "VOD", "IPTV", "II", "III", "IV"
        )
    }

    init {
        setHasStableIds(true)
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedRecyclerView = recyclerView
        recyclerView.clipToPadding = true
        recyclerView.clipChildren = true
        val density = recyclerView.context.resources.displayMetrics.density
        val hPad = (6 * density).toInt()
        if (recyclerView.paddingLeft < hPad || recyclerView.paddingRight < hPad) {
            recyclerView.setPadding(
                maxOf(recyclerView.paddingLeft, hPad),
                recyclerView.paddingTop,
                maxOf(recyclerView.paddingRight, hPad),
                recyclerView.paddingBottom
            )
        }
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        focusDebounceRunnable?.let { focusDebounceHandler.removeCallbacks(it) }
        focusDebounceRunnable = null
        adapterIoScope.cancel()
        adapterIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        if (attachedRecyclerView === recyclerView) attachedRecyclerView = null
    }

    private fun applySoftDialogBackground(view: View) {
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(Color.parseColor("#FF141926"))
            setStroke(3, Color.parseColor("#FF64748B"))
        }
    }

    override fun getItemId(position: Int): Long {
        val ch = displayList[position]
        return if (ch.id > 0L) ch.id else ((ch.playlistId * 31L + (ch.streamUrl?.hashCode() ?: 0)) * 31L + ch.title.hashCode())
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LiveViewHolder {
        val context = parent.context
        val view = LayoutInflater.from(context).inflate(R.layout.item_channel_list, parent, false)
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        view.isClickable = true
        view.isLongClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }
        val focusColor = getCachedFocusColor(context)
        val baseStroke = getCachedStrokeWidth(context)
        val isLight = isLightTheme(context)
        val activeStroke = (baseStroke + 2).coerceAtMost(12)
        val focusedBg = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.argb(205, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                Color.argb(65, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
            )
        ).apply {
            cornerRadius = 12f
            setStroke(activeStroke, if (isLight) focusColor else Color.WHITE)
        }
        val normalLightBg = if (isLight) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(Color.parseColor("#E6FFFFFF"))
                setStroke(1, Color.parseColor("#260F172A"))
            }
        } else null

        val density = context.resources.displayMetrics.density
        if (cachedRowMinHeightPx == 0) {
            val isPhone = isPhoneDevice(context)
            val rowMinHeightDp = when (getDensityMode(context)) {
                1 -> if (isPhone) 32 else 36
                2 -> if (isPhone) 48 else 54
                else -> if (isPhone) 38 else 44
            }
            cachedRowMinHeightPx = (rowMinHeightDp * density).toInt()
        }
        view.minimumHeight = cachedRowMinHeightPx

        val barWidthPx = (3.5f * density).toInt().coerceAtLeast(3)
        val selectedBaseBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f
            setColor(
                if (isLight) Color.argb(38, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                else Color.argb(55, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
            )
            setStroke(1, Color.argb(95, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
        }
        val leftAccentBar = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = barWidthPx.toFloat()
            setColor(focusColor)
        }
        val selectedPlayingBg = LayerDrawable(arrayOf(selectedBaseBg, leftAccentBar)).apply {
            setLayerGravity(1, Gravity.START or Gravity.CENTER_VERTICAL)
            setLayerWidth(1, barWidthPx)
            setLayerInset(1, (2 * density).toInt(), (5 * density).toInt(), 0, (5 * density).toInt())
        }

        val holder = LiveViewHolder(view, focusedBg, selectedPlayingBg, normalLightBg)
        ensureRowLayoutAndEpgViews(holder, focusColor)
        return holder
    }

    private fun ensureRowLayoutAndEpgViews(holder: LiveViewHolder, focusColor: Int) {
        val nameTv = holder.txtName ?: return
        val context = holder.itemView.context
        val density = context.resources.displayMetrics.density

        var textColumn = nameTv.parent as? LinearLayout
        if (textColumn != null && textColumn.orientation == LinearLayout.HORIZONTAL) {
            val oldIndex = textColumn.indexOfChild(nameTv)
            textColumn.removeView(nameTv)

            val verticalCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            nameTv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            verticalCol.addView(nameTv)
            if (oldIndex >= 0) {
                textColumn.addView(verticalCol, oldIndex)
            } else {
                textColumn.addView(verticalCol)
            }
            textColumn = verticalCol
        } else if (textColumn != null) {
            textColumn.orientation = LinearLayout.VERTICAL
            textColumn.gravity = Gravity.CENTER_VERTICAL
        }

        val isPhone = isPhoneDevice(context)
        // Sabit satır yüksekliği varsa WRAP_CONTENT yap ki alt program adı ve ilerleme çizgisi kesilmesin
        holder.itemView.layoutParams?.let { lp ->
            if (lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                holder.itemView.layoutParams = lp
            }
        }
        val vPad = ((if (isPhone) 2 else 3) * density).toInt()
        holder.itemView.setPadding(
            holder.itemView.paddingLeft,
            vPad,
            holder.itemView.paddingRight,
            vPad
        )
        nameTv.maxLines = if (isPhone) 2 else 1
        nameTv.ellipsize = TextUtils.TruncateAt.END
        nameTv.textSize = if (isPhone) 11.5f else 13f
        nameTv.includeFontPadding = false
        nameTv.visibility = View.VISIBLE

        if (holder.txtEpgSub == null && textColumn != null) {
            val subTv = TextView(context).apply {
                textSize = if (isPhone) 9.5f else 10.5f
                setTextColor(Color.parseColor("#B8C4D0"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, (1 * density).toInt(), 0, (1 * density).toInt())
                visibility = View.GONE
            }
            textColumn.addView(subTv)
            holder.txtEpgSub = subTv
        }

        if (holder.epgProgress == null && textColumn != null) {
            val progStyle = getEpgProgressStyle(context)
            val barHeightPx = ((if (progStyle == 1) 4f else 2.5f) * density).toInt().coerceAtLeast(2)
            val cornerPx = barHeightPx / 2f
            val isLight = isLightTheme(context)
            val trackDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
                setColor(if (isLight) Color.parseColor("#260F172A") else Color.parseColor("#38FFFFFF"))
            }
            val fillDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
                setColor(focusColor)
            }
            val clipFill = ClipDrawable(fillDrawable, Gravity.START, ClipDrawable.HORIZONTAL)
            val layerDrawable = LayerDrawable(arrayOf(trackDrawable, clipFill)).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            val prog = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    barHeightPx
                ).apply {
                    topMargin = (2 * density).toInt()
                    bottomMargin = (1 * density).toInt()
                }
                max = 100
                progress = 0
                progressDrawable = layerDrawable
                visibility = View.GONE
            }
            textColumn.addView(prog)
            holder.epgProgress = prog
            holder.epgTrackDrawable = trackDrawable
            holder.epgFillDrawable = fillDrawable
        } else {
            holder.epgFillDrawable?.setColor(focusColor)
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

    private fun applyHolderFocusStyle(
        holder: LiveViewHolder,
        isFocused: Boolean,
        isSelected: Boolean,
        isActioned: Boolean
    ) {
        val textView = holder.txtName ?: return
        val subTextView = holder.txtEpgSub
        val view = holder.itemView
        val context = view.context
        val focusColor = getCachedFocusColor(context)
        val focusScale = if (isLowPerf(context)) 1.0f else 1.015f
        val isLight = isLightTheme(context)

        if (isFocused || isActioned) {
            view.background = holder.focusedBg
            textView.setTextColor(Color.WHITE)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
            // Odaklanınca uzun kanal isimlerinde kayan yazı (Marquee)
            textView.isSingleLine = true
            textView.ellipsize = TextUtils.TruncateAt.MARQUEE
            textView.marqueeRepeatLimit = -1
            textView.isSelected = true
            subTextView?.setTextColor(Color.WHITE)
            holder.epgFillDrawable?.setColor(Color.WHITE)
            holder.epgTrackDrawable?.setColor(Color.parseColor("#4DFFFFFF"))
            view.scaleX = focusScale
            view.scaleY = focusScale
        } else if (isSelected) {
            // Oynayan kanalda odak dışarı çıkınca sol kenarda ince tema rengi çizgi kalır
            view.background = holder.selectedPlayingBg
            textView.isSelected = false
            textView.isSingleLine = false
            textView.maxLines = if (isPhoneDevice(context)) 2 else 1
            textView.ellipsize = TextUtils.TruncateAt.END
            textView.setTextColor(focusColor)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
            subTextView?.setTextColor(if (isLight) Color.parseColor("#334155") else Color.parseColor("#CBD5E1"))
            holder.epgTrackDrawable?.setColor(if (isLight) Color.parseColor("#260F172A") else Color.parseColor("#38FFFFFF"))
            holder.epgFillDrawable?.setColor(focusColor)
            view.scaleX = 1.0f
            view.scaleY = 1.0f
        } else {
            if (isLight && holder.normalLightBg != null) {
                view.background = holder.normalLightBg
                textView.setTextColor(Color.parseColor("#0F172A"))
                subTextView?.setTextColor(Color.parseColor("#475569"))
                holder.epgTrackDrawable?.setColor(Color.parseColor("#260F172A"))
            } else {
                view.setBackgroundResource(R.drawable.bg_category_item_selector)
                textView.setTextColor(Color.parseColor("#DCDFE6"))
                subTextView?.setTextColor(Color.parseColor("#9DA8B8"))
                holder.epgTrackDrawable?.setColor(Color.parseColor("#38FFFFFF"))
            }
            textView.isSelected = false
            textView.isSingleLine = false
            textView.maxLines = if (isPhoneDevice(context)) 2 else 1
            textView.ellipsize = TextUtils.TruncateAt.END
            holder.epgFillDrawable?.setColor(focusColor)
            textView.setTypeface(null, android.graphics.Typeface.NORMAL)
            view.scaleX = 1.0f
            view.scaleY = 1.0f
        }
    }

    private fun applyFocusStyle(
        view: View,
        textView: TextView?,
        subTextView: TextView?,
        isFocused: Boolean,
        isSelected: Boolean,
        isActioned: Boolean,
        context: Context
    ) {
        val holder = attachedRecyclerView?.findContainingViewHolder(view) as? LiveViewHolder
        if (holder != null) {
            applyHolderFocusStyle(holder, isFocused, isSelected, isActioned)
            return
        }
        if (textView == null) return
        val focusColor = getCachedFocusColor(context)
        val baseStrokeWidth = getCachedStrokeWidth(context)
        val isLight = isLightTheme(context)
        if (isFocused || isActioned) {
            val activeStroke = (baseStrokeWidth + 2).coerceAtMost(12)
            view.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.argb(205, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                    Color.argb(65, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                )
            ).apply {
                cornerRadius = 12f
                setStroke(activeStroke, if (isLight) focusColor else Color.WHITE)
            }
            textView.setTextColor(Color.WHITE)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
            subTextView?.setTextColor(Color.WHITE)
        } else {
            view.setBackgroundResource(R.drawable.bg_category_item_selector)
            textView.setTextColor(if (isSelected) focusColor else if (isLight) Color.parseColor("#0F172A") else Color.parseColor("#DCDFE6"))
            textView.setTypeface(null, android.graphics.Typeface.NORMAL)
            subTextView?.setTextColor(if (isLight) Color.parseColor("#475569") else Color.parseColor("#9DA8B8"))
        }
    }

    private fun applyEpgSnapshot(subTv: TextView, progBar: ProgressBar?, snap: EpgSnapshot) {
        if (snap.text == null) {
            subTv.visibility = View.GONE
            progBar?.visibility = View.GONE
            return
        }
        subTv.text = snap.text
        subTv.visibility = View.VISIBLE
        val hideBar = getEpgProgressStyle(subTv.context) == 2
        if (!hideBar && snap.startTime.isNotEmpty() && snap.endTime.isNotEmpty()) {
            val pct = calculateEpgProgress(snap.startTime, snap.endTime).coerceIn(2, 100)
            progBar?.progress = pct
            progBar?.visibility = View.VISIBLE
        } else {
            progBar?.visibility = View.GONE
        }
    }

    private fun bindChannelEpgSub(holder: LiveViewHolder, position: Int, channel: Channel) {
        val subTv = holder.txtEpgSub ?: return
        val progBar = holder.epgProgress
        holder.epgJob?.cancel()

        if (isLowPerf(holder.itemView.context)) {
            subTv.visibility = View.GONE
            progBar?.visibility = View.GONE
            return
        }

        val prefs = getPrefs(holder.itemView.context)
        val hasPanelCustomEpg = if (channel.playlistId > 0L) {
            panelCustomEpgCache.getOrPut(channel.playlistId) {
                !prefs.getString("panel_epg_file_${channel.playlistId}", "").isNullOrBlank() ||
                        !prefs.getString("panel_epg_url_${channel.playlistId}", "").isNullOrBlank()
            }
        } else false
        if (!epgEnabled || (!hasPanelCustomEpg && (playlistUrl.isBlank() || channel.streamUrl.isBlank()))) {
            subTv.visibility = View.GONE
            progBar?.visibility = View.GONE
            return
        }

        val cacheKey = "${channel.playlistId}|${channel.streamUrl}"
        val cached = epgCache[cacheKey]
        if (cached != null) {
            applyEpgSnapshot(subTv, progBar, cached)
            return
        }

        subTv.visibility = View.VISIBLE
        subTv.text = "▶ ..."
        progBar?.visibility = View.GONE

        val appContext = holder.itemView.context.applicationContext
        val shiftHours = panelTimeShiftCache.getOrPut(channel.playlistId) {
            NotificationCenterManager.getPanelTimeShift(appContext, channel.playlistId)
        }
        holder.epgJob = adapterIoScope.launch {
            // Hızlı kaydırmada satır hemen geri dönüştürülür; bu bekleme gereksiz ağ isteklerini engeller
            delay(380)
            val programs = epgClient.getPanelEpgForChannel(
                context = appContext,
                playlistId = channel.playlistId,
                playlistUrl = playlistUrl,
                channelTitle = channel.title,
                streamUrl = channel.streamUrl,
                timeShiftHours = shiftHours,
                fullWithArchive = false
            )
            val snap = if (programs.isNotEmpty()) {
                val nowProg = programs[0]
                val timePrefix = if (nowProg.startTime.isNotEmpty()) "${nowProg.startTime} " else ""
                EpgSnapshot("▶ $timePrefix${nowProg.title}", nowProg.startTime, nowProg.endTime)
            } else {
                EpgSnapshot(null, "", "")
            }
            withContext(Dispatchers.Main) {
                epgCache[cacheKey] = snap
                if (actionedChannelTitle != null) return@withContext
                val boundPos = holder.bindingAdapterPosition
                if (boundPos == RecyclerView.NO_POSITION || displayList.getOrNull(boundPos)?.streamUrl != channel.streamUrl) {
                    return@withContext
                }
                applyEpgSnapshot(subTv, progBar, snap)
            }
        }
    }

    // Detaylı görünüm (density == 2) için kalite etiketi (sıfır HTML parse maliyeti)
    private fun extractQualityBadge(rawTitle: String): Pair<String, Int>? {
        val u = rawTitle.uppercase(java.util.Locale.US)
        return when {
            u.contains("8K") -> " [8K]" to Color.parseColor("#E040FB")
            u.contains("4K") || u.contains("UHD") || u.contains("2160") -> " [4K]" to Color.parseColor("#FFD740")
            u.contains("RAW") || u.contains("HEVC") || u.contains("H265") -> " [HEVC]" to Color.parseColor("#00E5FF")
            u.contains("FHD") || u.contains("1080") -> " [FHD]" to Color.parseColor("#69F0AE")
            HD_REGEX.containsMatchIn(u) || u.contains("720") -> " [HD]" to Color.parseColor("#40C4FF")
            SD_REGEX.containsMatchIn(u) -> " [SD]" to Color.parseColor("#B0BEC5")
            else -> null
        }
    }

    // Html.fromHtml yerine 30 kat daha hızlı SpannableStringBuilder ile kanal başlığı oluşturur
    private fun buildChannelTitleSpannable(
        context: Context,
        position: Int,
        rawTitle: String,
        customName: String,
        isSelected: Boolean,
        isActioned: Boolean,
        hasPin: Boolean
    ): CharSequence {
        val ssb = SpannableStringBuilder()
        if (getShowNumbers(context)) {
            val numStart = ssb.length
            ssb.append("${position + 1}. ")
            val numColor = if (isLightTheme(context)) Color.parseColor("#475569") else Color.parseColor("#9FB3C8")
            ssb.setSpan(ForegroundColorSpan(numColor), numStart, ssb.length - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (isActioned) {
            val s = ssb.length
            ssb.append("▶ ➔ ")
            ssb.setSpan(ForegroundColorSpan(Color.WHITE), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(StyleSpan(android.graphics.Typeface.BOLD), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else if (isSelected) {
            val s = ssb.length
            ssb.append("▶ ")
            ssb.setSpan(ForegroundColorSpan(getCachedFocusColor(context)), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(StyleSpan(android.graphics.Typeface.BOLD), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (hasPin) ssb.append("🔒 ")
        ssb.append(customName)
        if (getDensityMode(context) == 2) {
            extractQualityBadge(rawTitle)?.let { (badgeText, badgeColor) ->
                val s = ssb.length
                ssb.append(badgeText)
                ssb.setSpan(ForegroundColorSpan(badgeColor), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(StyleSpan(android.graphics.Typeface.BOLD), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return ssb
    }

    override fun onBindViewHolder(holder: LiveViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_COLOR_UPDATE)) {
            val context = holder.itemView.context
            val prefs = getPrefs(context)
            val ch = displayList[position]
            val isSelected = (position == selectedPosition)
            val isActioned = (ch.title == actionedChannelTitle)
            applyHolderFocusStyle(holder, holder.itemView.hasFocus(), isSelected, isActioned)

            val rawCustomName = prefs.getString("channel_alias_${ch.playlistId}_${ch.title}", ch.title) ?: ch.title
            val customName = formatChannelTitleForDisplay(context, rawCustomName)
            val channelPin = prefs.getString("channel_pin_${ch.playlistId}_${ch.title}", "")
            holder.txtName?.text = buildChannelTitleSpannable(
                context, position, ch.title, customName, isSelected, isActioned, !channelPin.isNullOrEmpty()
            )
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onBindViewHolder(holder: LiveViewHolder, position: Int) {
        val channel = displayList[position]
        val context = holder.itemView.context
        val prefs = getPrefs(context)

        val handler = focusDebounceHandler
        var longPressRunnable: Runnable? = null
        var isLongPressExecuted = false
        var suppressNextClick = false

        val density = context.resources.displayMetrics.density
        val densityMode = getDensityMode(context)
        val logoMode = getLogoMode(context)

        holder.itemView.scaleX = 1.0f
        holder.itemView.scaleY = 1.0f

        val rawCustomName = prefs.getString("channel_alias_${channel.playlistId}_${channel.title}", channel.title) ?: channel.title
        val customName = formatChannelTitleForDisplay(context, rawCustomName)
        val channelPin = prefs.getString("channel_pin_${channel.playlistId}_${channel.title}", "")
        val isActioned = (channel.title == actionedChannelTitle)
        val isSelected = (position == selectedPosition)

        holder.txtName?.text = buildChannelTitleSpannable(
            context, position, channel.title, customName, isSelected, isActioned, !channelPin.isNullOrEmpty()
        )

        if (densityMode == 1) {
            holder.epgJob?.cancel()
            holder.txtEpgSub?.visibility = View.GONE
            holder.epgProgress?.visibility = View.GONE
        } else if (channelPin.isNullOrEmpty()) {
            bindChannelEpgSub(holder, position, channel)
        } else {
            holder.txtEpgSub?.visibility = View.GONE
            holder.epgProgress?.visibility = View.GONE
        }

        val finalLogoUrl = if (!channel.logo.isNullOrEmpty()) channel.logo else channel.logoUrl

        if (holder.imgLogo != null) {
            val hideLogo = (densityMode == 1) || (logoMode == 2) || finalLogoUrl.isNullOrEmpty() || isLowPerf(context)
            if (hideLogo) {
                holder.lastLoadedLogoUrl = null
                holder.imgLogo.visibility = View.GONE
            } else {
                holder.imgLogo.visibility = View.VISIBLE
                val isPhone = isPhoneDevice(context)
                val logoDp = if (isPhone) {
                    if (logoMode == 1) 20 else 26
                } else {
                    if (logoMode == 1) 24 else 32
                }
                val targetSizePx = (logoDp * density).toInt()
                val lp = holder.imgLogo.layoutParams
                if (lp != null && (lp.width != targetSizePx || lp.height != targetSizePx)) {
                    lp.width = targetSizePx
                    lp.height = targetSizePx
                    holder.imgLogo.layoutParams = lp
                }
                if (holder.lastLoadedLogoUrl != finalLogoUrl) {
                    holder.lastLoadedLogoUrl = finalLogoUrl
                    Glide.with(context)
                        .load(finalLogoUrl)
                        .override(targetSizePx, targetSizePx)
                        .format(DecodeFormat.PREFER_RGB_565)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .dontAnimate()
                        .placeholder(android.R.drawable.ic_menu_gallery)
                        .into(holder.imgLogo)
                }
            }
        }

        applyHolderFocusStyle(holder, holder.itemView.hasFocus(), isSelected, isActioned)

        holder.itemView.setOnFocusChangeListener { view, hasFocus ->
            val boundPos = holder.bindingAdapterPosition
            if (boundPos == RecyclerView.NO_POSITION) return@setOnFocusChangeListener
            val isCurrentlyActioned = actionedChannelTitle != null

            if (hasFocus) {
                selectedPosition = boundPos
                applyHolderFocusStyle(holder, true, true, channel.title == actionedChannelTitle)
                focusDebounceRunnable?.let { focusDebounceHandler.removeCallbacks(it) }
                if (!isCurrentlyActioned && channelPin.isNullOrEmpty()) {
                    focusDebounceRunnable = Runnable {
                        if (selectedPosition == boundPos && actionedChannelTitle == null) {
                            onChannelFocus(channel)
                        }
                    }
                    focusDebounceHandler.postDelayed(focusDebounceRunnable!!, 190)
                }
            } else {
                applyHolderFocusStyle(holder, false, selectedPosition == boundPos, channel.title == actionedChannelTitle)
            }
        }

        val clickAction = {
            val boundPos = holder.bindingAdapterPosition
            if (boundPos != RecyclerView.NO_POSITION) {
                if (selectedPosition == boundPos) {
                    if (!channelPin.isNullOrEmpty()) {
                        ThemeHelper.showThemedInputDialog(context, "🔒 Kilitli Kanal", "PIN Şifresini Girin", isPassword = true) { enteredPin ->
                            if (enteredPin == channelPin) onChannelClick(channel) else Toast.makeText(context, "❌ Hatalı şifre!", Toast.LENGTH_SHORT).show()
                        }
                    } else onChannelClick(channel)
                } else {
                    val prev = selectedPosition
                    selectedPosition = boundPos
                    if (prev != -1) notifyItemChanged(prev, PAYLOAD_COLOR_UPDATE)
                    notifyItemChanged(selectedPosition, PAYLOAD_COLOR_UPDATE)
                    if (channelPin.isNullOrEmpty()) onChannelFocus(channel)
                }
            }
        }

        holder.itemView.setOnKeyListener { view, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                longPressRunnable?.let { handler.removeCallbacks(it) }
                val recyclerCats = view.rootView.findViewById<RecyclerView>(R.id.recyclerViewCategories)
                if (recyclerCats != null) {
                    val panelAdapter = recyclerCats.adapter as? PanelAdapter
                    val groupSelectedPos = panelAdapter?.getSelectedPosition() ?: -1
                    if (groupSelectedPos != -1) {
                        recyclerCats.layoutManager?.findViewByPosition(groupSelectedPos)?.requestFocus() ?: run {
                            recyclerCats.scrollToPosition(groupSelectedPos)
                            recyclerCats.post {
                                recyclerCats.layoutManager?.findViewByPosition(groupSelectedPos)?.requestFocus()
                                    ?: recyclerCats.requestFocus()
                            }
                        }
                    } else recyclerCats.requestFocus()
                    return@setOnKeyListener true
                }
            }

            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) {
                        isLongPressExecuted = false
                        suppressNextClick = false
                        val boundPos = holder.bindingAdapterPosition
                        if (boundPos != RecyclerView.NO_POSITION) {
                            selectedPosition = boundPos
                        }
                        longPressRunnable = Runnable {
                            isLongPressExecuted = true
                            suppressNextClick = true
                            val posForMenu = if (boundPos != RecyclerView.NO_POSITION) boundPos else position
                            showChannelOptionsPopup(context, channel, customName, view, posForMenu)
                        }
                        handler.postDelayed(longPressRunnable!!, 700)
                    }
                    return@setOnKeyListener true
                } else if (event.action == KeyEvent.ACTION_UP) {
                    longPressRunnable?.let { handler.removeCallbacks(it) }
                    if (!isLongPressExecuted && !suppressNextClick) {
                        clickAction()
                    }
                    isLongPressExecuted = false
                    return@setOnKeyListener true
                }
            }
            false
        }

        holder.itemView.setOnClickListener {
            if (suppressNextClick || isLongPressExecuted) {
                suppressNextClick = false
                isLongPressExecuted = false
                return@setOnClickListener
            }
            clickAction()
        }

        holder.itemView.setOnLongClickListener { view ->
            isLongPressExecuted = true
            suppressNextClick = true
            longPressRunnable?.let { handler.removeCallbacks(it) }
            val posForMenu = holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: position
            selectedPosition = posForMenu
            showChannelOptionsPopup(context, channel, customName, view, posForMenu)
            true
        }
    }

    override fun onViewRecycled(holder: LiveViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.scaleX = 1.0f
        holder.itemView.scaleY = 1.0f
        holder.epgJob?.cancel()
        holder.epgJob = null
        holder.lastLoadedLogoUrl = null
        holder.imgLogo?.let { Glide.with(holder.itemView.context).clear(it) }
    }

    override fun getItemCount(): Int = displayList.size

    inner class LiveViewHolder(
        itemView: View,
        val focusedBg: GradientDrawable,
        val selectedPlayingBg: LayerDrawable,
        val normalLightBg: GradientDrawable?
    ) : RecyclerView.ViewHolder(itemView) {
        val txtName: TextView? = findViewByPossibleIds(itemView, listOf("txtChannelTitle", "txtTitle", "txtChannelName", "txtName")) as? TextView
        val imgLogo: ImageView? = findViewByPossibleIds(itemView, listOf("imgChannelLogo", "imgLogo", "imgPoster")) as? ImageView
        var txtEpgSub: TextView? = null
        var epgProgress: ProgressBar? = null
        var epgTrackDrawable: GradientDrawable? = null
        var epgFillDrawable: GradientDrawable? = null
        var epgJob: Job? = null
        var lastLoadedLogoUrl: String? = null

        private fun findViewByPossibleIds(view: View, possibleIds: List<String>): View? {
            val context = view.context
            for (idName in possibleIds) {
                val resId = context.resources.getIdentifier(idName, "id", context.packageName)
                if (resId != 0) {
                    val foundView = view.findViewById<View>(resId)
                    if (foundView != null) return foundView
                }
            }
            return null
        }
    }

    private fun showChannelOptionsPopup(context: Context, channel: Channel, displayChannelName: String, anchorView: View, currentPosition: Int) {
        if (!anchorView.isAttachedToWindow) return
        val tokenView = anchorView.rootView ?: anchorView
        if (tokenView.windowToken == null) return

        val popupOpenedAt = SystemClock.elapsedRealtime()
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        actionedChannelTitle = channel.title
        selectedPosition = currentPosition

        val tv = (anchorView.findViewById<View>(context.resources.getIdentifier("txtChannelTitle", "id", context.packageName)) ?:
        anchorView.findViewById<View>(context.resources.getIdentifier("txtTitle", "id", context.packageName))) as? TextView
        if (tv != null) applyFocusStyle(anchorView, tv, null, true, true, true, context)

        var popupWindow: PopupWindow? = null

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 32, 36, 32)
            clipChildren = false
            clipToPadding = false
        }
        applySoftDialogBackground(container)

        // Başlık üstte sabit kalır; altındaki ScrollView başlığın üstüne kesinlikle taşmaz
        val txtTitle = TextView(context).apply {
            text = "📺 Kanal İşlemleri: $displayChannelName"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(24, 0, 24, 16)
            setBackgroundColor(Color.parseColor("#FF141926"))
            elevation = 12f
            translationZ = 12f
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                defaultFocusHighlightEnabled = false
            }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_BACK) {
                    popupWindow?.dismiss()
                    true
                } else false
            }
        }
        container.addView(txtTitle)

        val headerSep = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2).apply {
                leftMargin = 24
                rightMargin = 24
                bottomMargin = 8
            }
            setBackgroundColor(Color.parseColor("#4494A3B8"))
            elevation = 10f
        }
        container.addView(headerSep)

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                minOf(660, (context.resources.displayMetrics.heightPixels * 0.58f).toInt())
            )
            clipChildren = false
            clipToPadding = false
            elevation = 0f
            translationZ = 0f
        }
        val optionsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 12, 40, 12)
            clipChildren = false
            clipToPadding = false
        }
        val recyclerView = anchorView.parent as? RecyclerView
        val options = mutableListOf<Pair<String, () -> Unit>>()

        options.add("⭐ Favorilere Ekle / Sabitle" to {
            val pinKey = "channel_pinned_${channel.playlistId}_${channel.title}"; val isPinned = prefs.getBoolean(pinKey, false)
            prefs.edit().putBoolean(pinKey, !isPinned).apply(); Toast.makeText(context, if (!isPinned) "⭐ Favorilere eklendi" else "☆ Favorilerden çıkarıldı", Toast.LENGTH_SHORT).show(); popupWindow?.dismiss()
        })

        options.add("📁 Özel Klasöre Ekle / Çıkar" to {
            popupWindow?.dismiss()
            CustomFolderManager.showAddToFolderDialog(context, channel)
        })

        options.add("🔃 Kanalları Toplu Sırala / Taşı" to { popupWindow?.dismiss(); showModernBulkSortDialog(context, channel.playlistId, channel.groupTitle ?: "Genel") })
        options.add("▲ Kanalı Yukarı Taşı" to { moveChannelOrder(context, channel, true, recyclerView) })
        options.add("▼ Kanalı Aşağı Taşı" to { moveChannelOrder(context, channel, false, recyclerView) })

        options.add("✏️ Kanalı Yeniden Adlandır" to {
            popupWindow?.dismiss()
            ThemeHelper.showThemedInputDialog(context, "Kanalı Yeniden Adlandır", "Yeni İsim", displayChannelName) { newName ->
                if (newName.isNotEmpty()) { prefs.edit().putString("channel_alias_${channel.playlistId}_${channel.title}", newName).apply(); Toast.makeText(context, "✅ Ad güncellendi", Toast.LENGTH_SHORT).show(); notifyItemChanged(currentPosition) }
            }
        })
        options.add("👁️ Kanalı Gizle" to {
            val visibleKey = "channel_visible_${channel.playlistId}_${channel.title}"; val isCurrentlyVisible = prefs.getBoolean(visibleKey, true)
            prefs.edit().putBoolean(visibleKey, !isCurrentlyVisible).apply(); Toast.makeText(context, if (isCurrentlyVisible) "👁️ Kanal gizlendi" else "👁️ Görünür yapıldı", Toast.LENGTH_SHORT).show(); popupWindow?.dismiss()
        })
        options.add("🔒 Ebeveyn Kilidi (Aç / Kapat)" to {
            popupWindow?.dismiss()
            val currentPin = prefs.getString("channel_pin_${channel.playlistId}_${channel.title}", "")
            if (!currentPin.isNullOrEmpty()) {
                ThemeHelper.showThemedInputDialog(context, "🔓 Kilidi Kaldır", "PIN Girin", isPassword = true) { enteredPin ->
                    if (enteredPin == currentPin) { prefs.edit().remove("channel_pin_${channel.playlistId}_${channel.title}").apply(); Toast.makeText(context, "🔓 Kaldırıldı", Toast.LENGTH_SHORT).show(); notifyItemChanged(currentPosition) } else Toast.makeText(context, "❌ Hata", Toast.LENGTH_SHORT).show()
                }
            } else {
                ThemeHelper.showThemedInputDialog(context, "🔒 Kilit Koy", "PIN Girin", isPassword = true) { newPin ->
                    if (newPin.length >= 4) { prefs.edit().putString("channel_pin_${channel.playlistId}_${channel.title}", newPin).apply(); Toast.makeText(context, "🔒 Kilitlendi", Toast.LENGTH_SHORT).show(); notifyItemChanged(currentPosition) } else Toast.makeText(context, "En az 4 hane", Toast.LENGTH_SHORT).show()
                }
            }
        })

        // Kullanıcının kaydettiği ayar sırasını uygula + en üste "Ayarları Sırala" butonu koy
        val orderedOptions = OptionOrderHelper.applyOrder(context, "channel_options_popup_order", options) { it.first }
        val btnReorder = OptionOrderHelper.createReorderButton(context) {
            popupWindow?.dismiss()
            OptionOrderHelper.showOrderPopup(
                context, anchorView, "↕️ Kanal İşlemleri Sıralaması", "channel_options_popup_order",
                orderedOptions.map { it.first }
            ) {
                showChannelOptionsPopup(context, channel, displayChannelName, anchorView, currentPosition)
            }
        }
        container.addView(btnReorder, 2)

        orderedOptions.forEach { (title, action) ->
            val btnOption = TextView(context).apply {
                text = title
                textSize = 15f
                setPadding(32, 24, 32, 24)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
            }
            ThemeHelper.setupFocusableButton(btnOption, context) {
                if (SystemClock.elapsedRealtime() - popupOpenedAt < POPUP_GUARD_MS) return@setupFocusableButton
                action()
            }
            optionsContainer.addView(btnOption)
        }
        scrollView.addView(optionsContainer)
        container.addView(scrollView)

        val btnCancel = TextView(context).apply {
            text = "✔ Kapat"
            textSize = 15f
            setPadding(32, 24, 32, 24)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 16
                leftMargin = 24
                rightMargin = 24
            }
        }
        ThemeHelper.setupFocusableButton(btnCancel, context) {
            if (SystemClock.elapsedRealtime() - popupOpenedAt < POPUP_GUARD_MS) return@setupFocusableButton
            popupWindow?.dismiss()
        }
        container.addView(btnCancel)

        popupWindow = PopupWindow(container, minOf(1020, (context.resources.displayMetrics.widthPixels * 0.94f).toInt()), LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = 30f
            isFocusable = true
            isTouchable = true
            isOutsideTouchable = false
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setTouchInterceptor { _, motionEvent ->
                motionEvent.action == android.view.MotionEvent.ACTION_OUTSIDE
            }
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener {
                actionedChannelTitle = null
                if (tv != null) applyFocusStyle(anchorView, tv, null, anchorView.hasFocus(), selectedPosition == currentPosition, false, context)
                anchorView.postDelayed({
                    if (anchorView.isAttachedToWindow) {
                        anchorView.requestFocus()
                    }
                }, 120)
            }
            showAtLocation(tokenView, Gravity.END or Gravity.CENTER_VERTICAL, 60, 0)
        }

        // İlk odak tıklanamayan başlıkta durur; Aşağı tuşuna basınca ilk seçeneğe geçer
        container.post {
            txtTitle.requestFocus()
        }
    }

    private fun showModernBulkSortDialog(context: Context, playlistId: Long, groupName: String) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
            clipChildren = false
            clipToPadding = false
        }
        applySoftDialogBackground(container)

        val txtTitle = TextView(context).apply {
            text = "🔃 Toplu Kanal Sıralama"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(24, 0, 24, 20)
        }
        container.addView(txtTitle)

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 600).apply { bottomMargin = 20 }
            clipChildren = false
            clipToPadding = false
        }
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 12, 24, 12)
            clipChildren = false
            clipToPadding = false
        }

        val checkedState = BooleanArray(displayList.size) { false }
        val selectedTitles = mutableListOf<String>()

        displayList.forEachIndexed { index, channel ->
            val row = TextView(context).apply {
                text = "🔳 ${channel.title}"
                setTextColor(Color.WHITE)
                textSize = 16f
                setPadding(32, 24, 32, 24)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
            }
            ThemeHelper.setupFocusableButton(row, context) {
                checkedState[index] = !checkedState[index]
                row.text = if (checkedState[index]) "✅ ${channel.title}" else "🔳 ${channel.title}"
                if (checkedState[index]) selectedTitles.add(channel.title) else selectedTitles.remove(channel.title)
            }
            listContainer.addView(row)
        }
        scrollView.addView(listContainer)
        container.addView(scrollView)

        val btnLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(24, 0, 24, 0)
            clipChildren = false
            clipToPadding = false
        }

        val btnToTop = TextView(context).apply { text = "En Üste Taşı"; setPadding(32, 20, 32, 20); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = 16 } }
        ThemeHelper.setupFocusableButton(btnToTop, context) {
            if (selectedTitles.isNotEmpty()) { applyBulkSort(context, playlistId, groupName, selectedTitles, true); dialog.dismiss() }
            else Toast.makeText(context, "Lütfen kanal seçin", Toast.LENGTH_SHORT).show()
        }
        btnLayout.addView(btnToTop)

        val btnToBottom = TextView(context).apply { text = "En Alta Taşı"; setPadding(32, 20, 32, 20); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = 16 } }
        ThemeHelper.setupFocusableButton(btnToBottom, context) {
            if (selectedTitles.isNotEmpty()) { applyBulkSort(context, playlistId, groupName, selectedTitles, false); dialog.dismiss() }
            else Toast.makeText(context, "Lütfen kanal seçin", Toast.LENGTH_SHORT).show()
        }
        btnLayout.addView(btnToBottom)

        val btnCancel = TextView(context).apply { text = "Kapat"; setPadding(32, 20, 32, 20) }
        ThemeHelper.setupFocusableButton(btnCancel, context) { dialog.dismiss() }
        btnLayout.addView(btnCancel)

        container.addView(btnLayout)
        dialog.setContentView(container)
        val width = if (context.resources.displayMetrics.widthPixels > 1000) 940 else (context.resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun applyBulkSort(context: Context, playlistId: Long, groupName: String, selectedTitles: List<String>, toTop: Boolean) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val orderKey = "custom_channel_order_${playlistId}_$groupName"
        val orderList = (prefs.getString(orderKey, "") ?: "").split(",").filter { it.isNotEmpty() }.toMutableList()
        displayList.forEach { if (!orderList.contains(it.title)) orderList.add(it.title) }
        orderList.removeAll(selectedTitles)
        if (toTop) orderList.addAll(0, selectedTitles) else orderList.addAll(selectedTitles)
        prefs.edit().putString(orderKey, orderList.joinToString(",")).apply()
        displayList.sortBy { orderList.indexOf(it.title) }
        notifyDataSetChanged()
    }

    private fun moveChannelOrder(context: Context, channel: Channel, moveUp: Boolean, recyclerView: RecyclerView?) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val orderKey = "custom_channel_order_${channel.playlistId}_${channel.groupTitle ?: "Genel"}"
        val orderList = (prefs.getString(orderKey, "") ?: "").split(",").filter { it.isNotEmpty() }.toMutableList()
        if (!orderList.contains(channel.title)) displayList.forEach { if (!orderList.contains(it.title)) orderList.add(it.title) }
        val index = orderList.indexOf(channel.title)
        if (index != -1) {
            if (moveUp && index > 0) { val temp = orderList[index]; orderList[index] = orderList[index - 1]; orderList[index - 1] = temp }
            else if (!moveUp && index < orderList.size - 1) { val temp = orderList[index]; orderList[index] = orderList[index + 1]; orderList[index + 1] = temp }
            prefs.edit().putString(orderKey, orderList.joinToString(",")).apply()
            val sourceIndex = displayList.indexOfFirst { it.title == channel.title }
            if (sourceIndex != -1) {
                val targetIndex = if (moveUp) sourceIndex - 1 else sourceIndex + 1
                if (targetIndex in 0 until displayList.size) {
                    val temp = displayList[sourceIndex]; displayList[sourceIndex] = displayList[targetIndex]; displayList[targetIndex] = temp
                    selectedPosition = targetIndex
                    notifyItemMoved(sourceIndex, targetIndex); notifyItemChanged(sourceIndex, PAYLOAD_COLOR_UPDATE); notifyItemChanged(targetIndex, PAYLOAD_COLOR_UPDATE)
                    recyclerView?.post {
                        val lm = recyclerView.layoutManager as? LinearLayoutManager
                        lm?.let {
                            val itemHeight = recyclerView.getChildAt(0)?.height ?: 150
                            if (!moveUp && targetIndex >= it.findLastCompletelyVisibleItemPosition()) recyclerView.scrollBy(0, itemHeight)
                            else if (moveUp && targetIndex <= it.findFirstCompletelyVisibleItemPosition()) recyclerView.scrollBy(0, -itemHeight)
                        }
                    }
                }
            }
        }
    }
}
