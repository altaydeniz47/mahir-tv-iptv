package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DecodeFormat
import com.bumptech.glide.load.engine.DiskCacheStrategy

class ChannelAdapter(
    private val channelList: List<Channel>,
    private val isMovieOrSeries: Boolean,
    private val onChannelClick: (Channel) -> Unit,
    private val onChannelFocus: (Channel) -> Unit,
    private val isSearchMode: Boolean = false,
    private val panelNamesMap: Map<Long, String> = emptyMap()
) : RecyclerView.Adapter<ChannelAdapter.ChannelViewHolder>() {

    private val displayList: MutableList<Channel> = channelList.toMutableList()
    private var actionedChannelTitle: String? = null
    private var selectedPosition: Int = RecyclerView.NO_POSITION
    private var attachedRecyclerView: RecyclerView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var focusDebounceRunnable: Runnable? = null

    private var cachedPrefs: android.content.SharedPreferences? = null
    private var themeInitialized = false
    private var cachedFocusColor = Color.parseColor("#00E5FF")
    private var cachedBaseStroke = 5
    private var cachedFocusScale = 1.02f
    private var cachedDensityIndex = 0
    private var cachedLogoMode = 0

    companion object {
        private const val PAYLOAD_COLOR_UPDATE = "COLOR_UPDATE"
    }

    init {
        setHasStableIds(true)
    }

    private fun getPrefs(context: Context): android.content.SharedPreferences {
        return cachedPrefs ?: context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).also { cachedPrefs = it }
    }

    private fun ensureThemeLoaded(context: Context) {
        if (themeInitialized) return
        val prefs = getPrefs(context)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        cachedFocusColor = try { Color.parseColor(focusColorStr) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        cachedBaseStroke = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 5; 2 -> 9; else -> 5 }
        cachedFocusScale = if (prefs.getBoolean("low_perf_mode", false)) 1.0f else 1.02f
        cachedDensityIndex = prefs.getInt("channel_list_density", 0)
        cachedLogoMode = prefs.getInt("channel_logo_mode", 0)
        themeInitialized = true
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedRecyclerView = recyclerView
        ensureThemeLoaded(recyclerView.context)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        focusDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
        focusDebounceRunnable = null
        if (attachedRecyclerView === recyclerView) attachedRecyclerView = null
    }

    override fun getItemId(position: Int): Long {
        val ch = displayList[position]
        return if (ch.id > 0L) ch.id else ((ch.playlistId * 31L + (ch.streamUrl?.hashCode() ?: 0)) * 31L + ch.title.hashCode())
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        ensureThemeLoaded(parent.context)
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false)
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        view.isClickable = true
        view.isLongClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }
        val activeStroke = (cachedBaseStroke + 2).coerceAtMost(12)
        val focusedBg = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.argb(205, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)),
                Color.argb(65, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor))
            )
        ).apply {
            cornerRadius = 12f
            setStroke(activeStroke, Color.WHITE)
        }
        val selectedBg = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.argb(60, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)),
                Color.argb(10, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor))
            )
        ).apply {
            cornerRadius = 12f
            setStroke(2, Color.argb(130, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)))
        }
        return ChannelViewHolder(view, focusedBg, selectedBg)
    }

    private fun applyHolderFocusStyle(holder: ChannelViewHolder, isFocused: Boolean, isSelected: Boolean, isActioned: Boolean) {
        val view = holder.itemView
        val textView = holder.txtChannelName
        if (isFocused || isActioned) {
            view.background = holder.focusedBg
            textView.setTextColor(Color.WHITE)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
            view.scaleX = cachedFocusScale
            view.scaleY = cachedFocusScale
        } else if (isSelected) {
            view.background = holder.selectedBg
            textView.setTextColor(cachedFocusColor)
            textView.setTypeface(null, android.graphics.Typeface.NORMAL)
            view.scaleX = 1.0f
            view.scaleY = 1.0f
        } else {
            view.setBackgroundResource(R.drawable.bg_category_item_selector)
            textView.setTextColor(Color.parseColor("#DCDFE6"))
            textView.setTypeface(null, android.graphics.Typeface.NORMAL)
            view.scaleX = 1.0f
            view.scaleY = 1.0f
        }
    }

    private fun applyFocusStyle(view: View, textView: TextView, isFocused: Boolean, isSelected: Boolean, isActioned: Boolean, context: Context) {
        val holder = attachedRecyclerView?.findContainingViewHolder(view) as? ChannelViewHolder
        if (holder != null) {
            applyHolderFocusStyle(holder, isFocused, isSelected, isActioned)
            return
        }
        ensureThemeLoaded(context)
        if (isFocused || isActioned) {
            val activeStroke = (cachedBaseStroke + 2).coerceAtMost(12)
            view.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.argb(205, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)),
                    Color.argb(65, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor))
                )
            ).apply {
                cornerRadius = 12f
                setStroke(activeStroke, Color.WHITE)
            }
            textView.setTextColor(Color.WHITE)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
        } else if (isSelected) {
            view.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.argb(60, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)),
                    Color.argb(10, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor))
                )
            ).apply {
                cornerRadius = 12f
                setStroke(2, Color.argb(130, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)))
            }
            textView.setTextColor(cachedFocusColor)
            textView.setTypeface(null, android.graphics.Typeface.NORMAL)
        } else {
            view.setBackgroundResource(R.drawable.bg_category_item_selector)
            textView.setTextColor(Color.parseColor("#DCDFE6"))
            textView.setTypeface(null, android.graphics.Typeface.NORMAL)
        }
    }

    private fun buildChannelSpannable(
        customName: String,
        isSelected: Boolean,
        isActioned: Boolean,
        hasPin: Boolean,
        subLine: String? = null
    ): CharSequence {
        val ssb = SpannableStringBuilder()
        if (isActioned) {
            val s = ssb.length
            ssb.append("▶ ➔ ")
            ssb.setSpan(ForegroundColorSpan(Color.WHITE), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(StyleSpan(android.graphics.Typeface.BOLD), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else if (isSelected) {
            val s = ssb.length
            ssb.append("▶ ")
            ssb.setSpan(ForegroundColorSpan(cachedFocusColor), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(StyleSpan(android.graphics.Typeface.BOLD), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (hasPin) ssb.append("🔒 ")
        ssb.append(customName)
        if (!subLine.isNullOrEmpty()) {
            ssb.append("\n")
            val s = ssb.length
            ssb.append(subLine)
            ssb.setSpan(ForegroundColorSpan(Color.parseColor("#AAAAAA")), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(RelativeSizeSpan(0.82f), s, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return ssb
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_COLOR_UPDATE)) {
            val ch = displayList[position]
            val prefs = getPrefs(holder.itemView.context)
            val isSelected = (position == selectedPosition)
            val isActioned = (ch.title == actionedChannelTitle)
            applyHolderFocusStyle(holder, holder.itemView.hasFocus(), isSelected, isActioned)

            val customName = prefs.getString("channel_alias_${ch.playlistId}_${ch.title}", ch.title) ?: ch.title
            val channelPin = prefs.getString("channel_pin_${ch.playlistId}_${ch.title}", "")
            holder.txtChannelName.text = buildChannelSpannable(customName, isSelected, isActioned, !channelPin.isNullOrEmpty())
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        val channel = displayList[position]
        val context = holder.itemView.context
        ensureThemeLoaded(context)
        val prefs = getPrefs(context)

        val handler = mainHandler
        var longPressRunnable: Runnable? = null
        var isLongPressExecuted = false
        var suppressNextClick = false

        holder.itemView.scaleX = 1.0f
        holder.itemView.scaleY = 1.0f

        val customName = prefs.getString("channel_alias_${channel.playlistId}_${channel.title}", channel.title) ?: channel.title
        val channelPin = prefs.getString("channel_pin_${channel.playlistId}_${channel.title}", "")
        val isPinned = prefs.getBoolean("channel_pinned_${channel.playlistId}_${channel.title}", false)
        val isActioned = (channel.title == actionedChannelTitle)
        val isSelected = (position == selectedPosition)
        val hasPin = !channelPin.isNullOrEmpty()

        if (isSearchMode) {
            val groupInfo = channel.groupTitle ?: "Genel"
            val typeStr = if (channel.streamUrl?.contains("movie", true) == true) "🎬 Film" else if (channel.streamUrl?.contains("series", true) == true) "🍿 Dizi" else "📺 Canlı TV"
            holder.txtChannelName.text = buildChannelSpannable(customName, isSelected, isActioned, hasPin, "$typeStr | 📁 $groupInfo")
            holder.txtChannelName.textSize = 15f; holder.itemView.setPadding(16, 20, 16, 20); holder.imgChannelLogo.visibility = View.GONE
        } else {
            val densityIndex = cachedDensityIndex
            if (densityIndex == 2) {
                holder.txtChannelName.text = buildChannelSpannable(customName, isSelected, isActioned, hasPin, "📺 ${channel.groupTitle ?: "Genel Yayın"}")
                holder.txtChannelName.textSize = 16f; holder.itemView.setPadding(16, 24, 16, 24)
            } else {
                holder.txtChannelName.text = buildChannelSpannable(customName, isSelected, isActioned, hasPin)
                holder.txtChannelName.textSize = if (densityIndex == 1) 14f else 15f
                holder.itemView.setPadding(16, if (densityIndex == 1) 12 else 16, 16, if (densityIndex == 1) 12 else 16)
            }
            val logoMode = cachedLogoMode
            val finalLogoUrl = if (!channel.logo.isNullOrEmpty()) channel.logo else channel.logoUrl
            if (logoMode == 2 || finalLogoUrl.isNullOrEmpty()) {
                holder.lastLoadedLogoUrl = null
                holder.imgChannelLogo.visibility = View.GONE
            } else {
                holder.imgChannelLogo.visibility = View.VISIBLE
                val targetSize = if (logoMode == 1) 44 else 68
                val lp = holder.imgChannelLogo.layoutParams
                if (lp.width != targetSize || lp.height != targetSize) {
                    lp.width = targetSize; lp.height = targetSize; holder.imgChannelLogo.layoutParams = lp
                }
                if (holder.lastLoadedLogoUrl != finalLogoUrl) {
                    holder.lastLoadedLogoUrl = finalLogoUrl
                    Glide.with(context)
                        .load(finalLogoUrl)
                        .override(targetSize, targetSize)
                        .format(DecodeFormat.PREFER_RGB_565)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .dontAnimate()
                        .placeholder(android.R.drawable.ic_menu_gallery)
                        .into(holder.imgChannelLogo)
                }
            }
        }

        holder.imgChannelFavorite.visibility = if (isPinned) View.VISIBLE else View.GONE
        applyHolderFocusStyle(holder, holder.itemView.hasFocus(), isSelected, isActioned)

        holder.itemView.setOnFocusChangeListener { _, hasFocus ->
            val boundPos = holder.bindingAdapterPosition
            if (boundPos == RecyclerView.NO_POSITION) return@setOnFocusChangeListener
            val isCurrentlyActioned = actionedChannelTitle != null
            if (hasFocus) {
                val prev = selectedPosition
                selectedPosition = boundPos
                applyHolderFocusStyle(holder, true, true, channel.title == actionedChannelTitle)
                if (!isCurrentlyActioned && prev != -1 && prev != selectedPosition) {
                    val prevHolder = attachedRecyclerView?.findViewHolderForAdapterPosition(prev) as? ChannelViewHolder
                    if (prevHolder != null) {
                        applyHolderFocusStyle(prevHolder, false, false, displayList.getOrNull(prev)?.title == actionedChannelTitle)
                    }
                }
                focusDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
                if (!isCurrentlyActioned && channelPin.isNullOrEmpty()) {
                    focusDebounceRunnable = Runnable {
                        if (selectedPosition == boundPos && actionedChannelTitle == null) {
                            onChannelFocus(channel)
                        }
                    }
                    mainHandler.postDelayed(focusDebounceRunnable!!, 160)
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
                    val prev = selectedPosition; selectedPosition = boundPos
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
                    if (event.repeatCount == 0 && !isSearchMode) {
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
                        handler.postDelayed(longPressRunnable!!, 650)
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
            if (!isSearchMode) {
                val posForMenu = holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: position
                selectedPosition = posForMenu
                showChannelOptionsPopup(context, channel, customName, view, posForMenu)
            }
            true
        }
    }

    override fun onViewRecycled(holder: ChannelViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.scaleX = 1.0f
        holder.itemView.scaleY = 1.0f
        holder.lastLoadedLogoUrl = null
        Glide.with(holder.itemView.context).clear(holder.imgChannelLogo)
    }

    override fun getItemCount(): Int = displayList.size
    class ChannelViewHolder(
        itemView: View,
        val focusedBg: GradientDrawable,
        val selectedBg: GradientDrawable
    ) : RecyclerView.ViewHolder(itemView) {
        val txtChannelName: TextView = itemView.findViewById(R.id.txtChannelName)
        val imgChannelLogo: ImageView = itemView.findViewById(R.id.imgChannelLogo)
        val imgChannelFavorite: ImageView = itemView.findViewById(R.id.imgChannelFavorite)
        var lastLoadedLogoUrl: String? = null
    }

    private fun showChannelOptionsPopup(context: Context, channel: Channel, displayChannelName: String, anchorView: View, currentPosition: Int) {
        if (!anchorView.isAttachedToWindow) return
        val tokenView = anchorView.rootView ?: anchorView
        if (tokenView.windowToken == null) return

        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        actionedChannelTitle = channel.title
        selectedPosition = currentPosition

        val tv = anchorView.findViewById<TextView>(R.id.txtChannelName)
        if (tv != null) applyFocusStyle(anchorView, tv, true, true, true, context)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 36)
            clipChildren = false
            clipToPadding = false
            isFocusable = true
            isFocusableInTouchMode = true
        }
        ThemeHelper.applyDialogBackground(container, context)

        val txtTitle = TextView(context).apply {
            text = "📺 Kanal İşlemleri: $displayChannelName"
            setTextColor(ThemeHelper.getThemeColor(context))
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 16)
            setBackgroundColor(Color.parseColor("#FF151520"))
            elevation = 12f
            translationZ = 12f
        }
        container.addView(txtTitle)

        val caHeaderSep = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2).apply { bottomMargin = 8 }
            setBackgroundColor(Color.parseColor("#4494A3B8"))
            elevation = 10f
        }
        container.addView(caHeaderSep)

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, minOf(660, (context.resources.displayMetrics.heightPixels * 0.54f).toInt()))
            clipChildren = true
            clipToPadding = true
            isVerticalScrollBarEnabled = true
            elevation = 0f
            translationZ = 0f
        }
        val optionsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 36, 12)
            clipChildren = false
            clipToPadding = false
        }
        var popupWindow: PopupWindow? = null
        val recyclerView = anchorView.parent as? RecyclerView
        val options = mutableListOf<Pair<String, () -> Unit>>()
        var firstOptionView: TextView? = null

        options.add("⭐ Favorilere Ekle / Sabitle" to {
            val pinKey = "channel_pinned_${channel.playlistId}_${channel.title}"; val isPinned = prefs.getBoolean(pinKey, false)
            prefs.edit().putBoolean(pinKey, !isPinned).apply(); Toast.makeText(context, if (!isPinned) "⭐ Favorilere eklendi" else "☆ Favorilerden çıkarıldı", Toast.LENGTH_SHORT).show(); popupWindow?.dismiss()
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

        orderedOptions.forEachIndexed { idx, (title, action) ->
            val btnOption = TextView(context).apply { text = title; textSize = 15f; setPadding(32, 24, 32, 24); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 } }
            ThemeHelper.setupFocusableButton(btnOption, context) { action() }
            if (idx == 0) firstOptionView = btnOption
            optionsContainer.addView(btnOption)
        }
        scrollView.addView(optionsContainer)
        container.addView(scrollView)

        val btnCancel = TextView(context).apply { text = "✔ Kapat"; textSize = 15f; setPadding(32, 24, 32, 24); gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 16 } }
        ThemeHelper.setupFocusableButton(btnCancel, context) { popupWindow?.dismiss() }
        container.addView(btnCancel)

        popupWindow = PopupWindow(container, minOf(950, (context.resources.displayMetrics.widthPixels * 0.94f).toInt()), LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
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
                val textView = anchorView.findViewById<TextView>(R.id.txtChannelName)
                if (textView != null) applyFocusStyle(anchorView, textView, anchorView.hasFocus(), selectedPosition == currentPosition, false, context)
                anchorView.postDelayed({
                    if (anchorView.isAttachedToWindow) {
                        anchorView.requestFocus()
                    }
                }, 120)
            }
            showAtLocation(tokenView, Gravity.END or Gravity.CENTER_VERTICAL, 80, 0)
        }
        container.postDelayed({
            firstOptionView?.requestFocus() ?: container.requestFocus()
        }, 120)
    }

    private fun showModernBulkSortDialog(context: Context, playlistId: Long, groupName: String) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40); clipChildren = false; clipToPadding = false }
        ThemeHelper.applyDialogBackground(container, context)

        val txtTitle = TextView(context).apply { text = "🔃 Toplu Kanal Sıralama"; setTextColor(ThemeHelper.getThemeColor(context)); textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) }
        container.addView(txtTitle)

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 600).apply { bottomMargin = 24 }
            clipChildren = true
            clipToPadding = true
            isVerticalScrollBarEnabled = true
        }
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(30, 10, 30, 10)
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
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 }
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

        val btnLayout = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; clipChildren = false; clipToPadding = false }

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
        val width = if (context.resources.displayMetrics.widthPixels > 1000) 900 else (context.resources.displayMetrics.widthPixels * 0.90).toInt()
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