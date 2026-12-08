package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class PanelAdapter(
    private val items: List<PanelItem>,
    private val onHeaderClick: (Int, PanelItem.Header) -> Unit,
    private val onCategoryClick: (Int, Long, String) -> Unit,
    private val onPanelActionChanged: (Long) -> Unit,
    private val onHeaderFocus: ((Int, PanelItem.Header) -> Unit)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var selectedCategoryPosition = -1
    private var actionedCategoryName: String? = null
    private var actionedPlaylistId: Long? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var focusLoadRunnable: Runnable? = null
    private var activeLongPressRunnable: Runnable? = null
    private var attachedRecyclerView: RecyclerView? = null

    // Tema, renk ve performans ayarları her satırda/tuşta değil adaptör başına 1 kez okunur
    private var themeInitialized = false
    private var cachedIsLight = false
    private var cachedFocusColor = Color.parseColor("#00E5FF")
    private var cachedLighterTone = Color.parseColor("#40F0FF")
    private var cachedDarkerTone = Color.parseColor("#0099AA")
    private var cachedBaseStroke = 5
    private var cachedFocusScale = 1.03f

    fun getSelectedPosition(): Int = selectedCategoryPosition

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_CATEGORY = 1
        private const val PAYLOAD_COLOR_UPDATE = "COLOR_UPDATE"
        private const val POPUP_GUARD_MS = 650L
        private val PREFIX_REGEX_1 = Regex("([A-Za-z0-9ÇĞİÖŞÜçğıöşü]{2,10})")
        private val PREFIX_REGEX_2 = Regex("([A-Za-z0-9ÇĞİÖŞÜçğıöşü]+)")
    }

    private fun ensureThemeLoaded(context: Context) {
        if (themeInitialized) return
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        cachedIsLight = WallpaperThemeManager.isLightThemeActive(context)
        cachedFocusColor = WallpaperThemeManager.getEffectiveFocusColor(context)
        cachedBaseStroke = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 5; 2 -> 9; else -> 5 }
        cachedLighterTone = shiftColorTone(cachedFocusColor, 1.25f)
        cachedDarkerTone = shiftColorTone(cachedFocusColor, 0.65f)
        cachedFocusScale = if (prefs.getBoolean("low_perf_mode", false)) 1.0f else 1.03f
        themeInitialized = true
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedRecyclerView = recyclerView
        ensureThemeLoaded(recyclerView.context)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        focusLoadRunnable?.let { mainHandler.removeCallbacks(it) }
        activeLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
        focusLoadRunnable = null
        activeLongPressRunnable = null
        if (attachedRecyclerView === recyclerView) attachedRecyclerView = null
    }

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is PanelItem.Header -> TYPE_HEADER
            is PanelItem.Category -> TYPE_CATEGORY
        }
    }

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long {
        return when (val item = items[position]) {
            is PanelItem.Header -> (item.playlistId * 1000003L) xor 0x5A5A5A5AL
            is PanelItem.Category -> (item.playlistId * 31L + item.name.hashCode().toLong())
        }
    }

    private fun buildHeaderDrawables(): Triple<GradientDrawable, GradientDrawable, GradientDrawable> {
        val activeStroke = (cachedBaseStroke + 2).coerceAtMost(12)
        val focused = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.argb(225, Color.red(cachedLighterTone), Color.green(cachedLighterTone), Color.blue(cachedLighterTone)),
                Color.argb(120, Color.red(cachedDarkerTone), Color.green(cachedDarkerTone), Color.blue(cachedDarkerTone))
            )
        ).apply {
            cornerRadius = 14f
            setStroke(activeStroke, if (cachedIsLight) cachedFocusColor else Color.WHITE)
        }
        val selected = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.argb(if (cachedIsLight) 55 else 145, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)),
                Color.argb(if (cachedIsLight) 20 else 55, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor))
            )
        ).apply {
            cornerRadius = 14f
            setStroke(3, if (cachedIsLight) cachedFocusColor else cachedLighterTone)
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f
            setColor(if (cachedIsLight) Color.parseColor("#E6FFFFFF") else Color.argb(55, Color.red(cachedDarkerTone), Color.green(cachedDarkerTone), Color.blue(cachedDarkerTone)))
            setStroke(2, Color.argb(145, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)))
        }
        return Triple(focused, selected, normal)
    }

    private fun buildCategoryDrawables(): Triple<GradientDrawable, GradientDrawable, GradientDrawable?> {
        val activeStroke = (cachedBaseStroke + 2).coerceAtMost(12)
        val focused = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.argb(205, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)),
                Color.argb(75, Color.red(cachedDarkerTone), Color.green(cachedDarkerTone), Color.blue(cachedDarkerTone))
            )
        ).apply {
            cornerRadius = 12f
            setStroke(activeStroke, if (cachedIsLight) cachedFocusColor else Color.WHITE)
        }
        val selected = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.argb(if (cachedIsLight) 45 else 95, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor)),
                Color.argb(if (cachedIsLight) 15 else 30, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor))
            )
        ).apply {
            cornerRadius = 12f
            setStroke(3, cachedFocusColor)
        }
        val normalLight = if (cachedIsLight) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(Color.parseColor("#D9FFFFFF"))
                setStroke(1, Color.parseColor("#260F172A"))
            }
        } else null
        return Triple(focused, selected, normalLight)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        ensureThemeLoaded(parent.context)
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            val view = inflater.inflate(R.layout.item_panel_header, parent, false)
            view.isFocusable = true
            view.isFocusableInTouchMode = false
            view.isClickable = true
            view.isLongClickable = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) view.defaultFocusHighlightEnabled = false
            val (fBg, sBg, nBg) = buildHeaderDrawables()
            val holder = HeaderViewHolder(view, fBg, sBg, nBg)
            holder.txtHeader.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            holder.txtHeader.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            holder.txtHeader.isSingleLine = false
            holder.txtHeader.maxLines = 2
            holder.txtHeader.ellipsize = TextUtils.TruncateAt.END
            holder
        } else {
            val view = inflater.inflate(R.layout.item_category, parent, false)
            view.isFocusable = true
            view.isFocusableInTouchMode = false
            view.isClickable = true
            view.isLongClickable = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) view.defaultFocusHighlightEnabled = false
            view.layoutParams = view.layoutParams?.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
            val (fBg, sBg, nLightBg) = buildCategoryDrawables()
            val holder = CategoryViewHolder(view, fBg, sBg, nLightBg)
            holder.txtCategory.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            holder.txtCategory.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            holder.txtCategory.isSingleLine = false
            holder.txtCategory.maxLines = 2
            holder.txtCategory.ellipsize = TextUtils.TruncateAt.END
            holder
        }
    }

    private fun shiftColorTone(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    // Gözü yormayan, arka plandaki grup kartlarıyla uyumlu açık gri-mavi çerçeve
    private fun applySoftDialogBackground(view: View) {
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(Color.parseColor("#FF141926"))
            setStroke(3, Color.parseColor("#FF64748B"))
        }
    }

    private fun extractGroupPrefix(rawName: String): String {
        val match = PREFIX_REGEX_1.find(rawName) ?: PREFIX_REGEX_2.find(rawName)
        return match?.groupValues?.get(1)?.uppercase(Locale.US) ?: ""
    }

    private fun getQualityRank(groupName: String): Int {
        val upper = groupName.uppercase(Locale.US)
        return when {
            upper.contains("4K") || upper.contains("UHD") || upper.contains("2160") -> 0
            upper.contains("HEVC") || upper.contains("H265") || upper.contains("H.265") -> 1
            upper.contains("FHD") || upper.contains("1080") -> 2
            upper.contains("HD") || upper.contains("720") -> 3
            else -> 4
        }
    }

    private fun isTurkishGroup(groupName: String): Boolean {
        val upper = groupName.uppercase(Locale("tr", "TR"))
        return upper.contains("TR") || upper.contains("TÜRK") || upper.contains("TURK") || upper.contains("TÜRKİYE") || upper.contains("TURKEY")
    }

    private fun applyHeaderStyle(holder: HeaderViewHolder, isFocused: Boolean, isSelected: Boolean) {
        val view = holder.itemView
        val textView = holder.txtHeader
        if (isFocused) {
            view.background = holder.focusedBg
            textView.setTextColor(Color.WHITE)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
            view.scaleX = cachedFocusScale
            view.scaleY = cachedFocusScale
        } else if (isSelected) {
            view.background = holder.selectedBg
            textView.setTextColor(if (cachedIsLight) Color.parseColor("#0F172A") else Color.WHITE)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
            view.scaleX = 1.0f
            view.scaleY = 1.0f
        } else {
            view.background = holder.normalBg
            textView.setTextColor(if (cachedIsLight) cachedFocusColor else cachedLighterTone)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
            view.scaleX = 1.0f
            view.scaleY = 1.0f
        }
    }

    private fun applyCategoryStyle(holder: CategoryViewHolder, isFocused: Boolean, isSelected: Boolean) {
        val view = holder.itemView
        val textView = holder.txtCategory
        val countView = holder.txtCategoryCount
        if (isFocused) {
            view.background = holder.focusedBg
            textView.setTextColor(Color.WHITE)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
            countView?.setTextColor(Color.WHITE)
            view.scaleX = cachedFocusScale
            view.scaleY = cachedFocusScale
        } else if (isSelected) {
            view.background = holder.selectedBg
            textView.setTextColor(if (cachedIsLight) Color.parseColor("#0F172A") else Color.WHITE)
            textView.setTypeface(null, android.graphics.Typeface.BOLD)
            countView?.setTextColor(if (cachedIsLight) Color.parseColor("#0F172A") else Color.parseColor("#CBD5E1"))
            view.scaleX = 1.0f
            view.scaleY = 1.0f
        } else {
            if (cachedIsLight && holder.normalLightBg != null) {
                view.background = holder.normalLightBg
                textView.setTextColor(Color.parseColor("#0F172A"))
                countView?.setTextColor(Color.parseColor("#64748B"))
            } else {
                view.setBackgroundResource(R.drawable.bg_category_item_selector)
                textView.setTextColor(Color.parseColor("#DCDFE6"))
                countView?.setTextColor(Color.parseColor("#94A3B8"))
            }
            textView.setTypeface(null, android.graphics.Typeface.NORMAL)
            view.scaleX = 1.0f
            view.scaleY = 1.0f
        }
    }

    private fun clearPreviousSelectedStyleDirectly(parentRecycler: RecyclerView?, previousPos: Int) {
        val rv = parentRecycler ?: attachedRecyclerView ?: return
        if (previousPos < 0) return
        val prevHolder = rv.findViewHolderForAdapterPosition(previousPos)
        if (prevHolder is CategoryViewHolder) {
            prevHolder.itemView.isSelected = false
            applyCategoryStyle(prevHolder, false, false)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_COLOR_UPDATE)) {
            if (holder is CategoryViewHolder) {
                val isSelected = (position == selectedCategoryPosition)
                holder.itemView.isSelected = isSelected
                applyCategoryStyle(holder, holder.itemView.hasFocus(), isSelected)
            } else if (holder is HeaderViewHolder) {
                val item = items[position] as PanelItem.Header
                applyHeaderStyle(holder, holder.itemView.hasFocus(), item.isHighlighted)
            }
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items[position]
        var isLongPressExecuted = false

        holder.itemView.scaleX = 1.0f
        holder.itemView.scaleY = 1.0f

        if (holder is HeaderViewHolder && item is PanelItem.Header) {
            val context = holder.itemView.context
            ensureThemeLoaded(context)
            val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)

            val customName = prefs.getString("panel_alias_${item.playlistId}", item.name) ?: item.name
            val pinCode = prefs.getString("panel_pin_${item.playlistId}", "")
            val isPinned = prefs.getBoolean("panel_pinned_${item.playlistId}", false)

            val prefix = StringBuilder("🗂️ ")
            if (item.isHighlighted) prefix.append("➔ ")
            if (isPinned) prefix.append("⭐ ")
            if (!pinCode.isNullOrEmpty()) prefix.append("🔒 ")

            holder.txtHeader.text = prefix.append(customName.trim()).toString()
            applyHeaderStyle(holder, holder.itemView.hasFocus(), item.isHighlighted)
            if (item.isExpanded) holder.imgArrow.setImageResource(android.R.drawable.arrow_up_float) else holder.imgArrow.setImageResource(android.R.drawable.arrow_down_float)

            holder.itemView.setOnFocusChangeListener { view, hasFocus ->
                applyHeaderStyle(holder, hasFocus, item.isHighlighted)
                if (hasFocus) {
                    val currentPos = holder.bindingAdapterPosition
                    if (currentPos != RecyclerView.NO_POSITION && pinCode.isNullOrEmpty() && onHeaderFocus != null) {
                        focusLoadRunnable?.let { mainHandler.removeCallbacks(it) }
                        focusLoadRunnable = Runnable {
                            if (view.hasFocus() && currentPos in items.indices) {
                                val targetHeader = items[currentPos] as? PanelItem.Header ?: return@Runnable
                                onHeaderFocus.invoke(currentPos, targetHeader)
                            }
                        }
                        mainHandler.postDelayed(focusLoadRunnable!!, 150)
                    }
                }
            }

            val clickAction = {
                val boundPosition = holder.bindingAdapterPosition
                if (boundPosition != RecyclerView.NO_POSITION) {
                    focusLoadRunnable?.let { mainHandler.removeCallbacks(it) }
                    if (!pinCode.isNullOrEmpty()) {
                        ThemeHelper.showThemedInputDialog(context, "🔒 Ebeveyn Kilidi", "PIN Şifresini Girin", isPassword = true) { enteredPin ->
                            if (enteredPin == pinCode) onHeaderClick(boundPosition, item)
                            else Toast.makeText(context, "❌ Hatalı PIN şifresi!", Toast.LENGTH_SHORT).show()
                        }
                    } else onHeaderClick(boundPosition, item)
                }
            }

            holder.itemView.setOnKeyListener { view, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (event.repeatCount > 0) return@setOnKeyListener true
                    val recyclerViewChannels = view.rootView.findViewById<RecyclerView>(R.id.recyclerViewChannels)
                    if (recyclerViewChannels != null) {
                        val firstChild = recyclerViewChannels.layoutManager?.findViewByPosition(0)
                        if (firstChild != null) firstChild.requestFocus() else recyclerViewChannels.requestFocus()
                    }
                    return@setOnKeyListener true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (event.repeatCount == 0) {
                            isLongPressExecuted = false
                            activeLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
                            activeLongPressRunnable = Runnable {
                                isLongPressExecuted = true
                                val boundPos = holder.bindingAdapterPosition
                                if (boundPos != RecyclerView.NO_POSITION) {
                                    showPanelOptionsPopup(context, item.playlistId, customName, view, boundPos)
                                }
                            }
                            mainHandler.postDelayed(activeLongPressRunnable!!, 1000)
                        }
                        return@setOnKeyListener true
                    } else if (event.action == KeyEvent.ACTION_UP) {
                        activeLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
                        if (!isLongPressExecuted) clickAction()
                        return@setOnKeyListener true
                    }
                }
                false
            }
            holder.itemView.setOnClickListener { clickAction() }
            holder.itemView.setOnLongClickListener { view ->
                isLongPressExecuted = true
                activeLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
                val boundPos = holder.bindingAdapterPosition
                if (boundPos != RecyclerView.NO_POSITION) {
                    showPanelOptionsPopup(context, item.playlistId, customName, view, boundPos)
                }
                true
            }

        } else if (holder is CategoryViewHolder && item is PanelItem.Category) {
            val context = holder.itemView.context
            ensureThemeLoaded(context)
            val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val isFavoriteGroup = (item.name == "⭐ Favoriler")
            val customCatName = if (isFavoriteGroup) "⭐ Favoriler" else (prefs.getString("group_alias_${item.playlistId}_${item.name}", item.name) ?: item.name).trim()

            val groupPinCode = prefs.getString("group_pin_${item.playlistId}_${item.name}", "")
            val isGroupPinned = prefs.getBoolean("group_pinned_${item.playlistId}_${item.name}", false)
            val isActioned = (item.name == actionedCategoryName && item.playlistId == actionedPlaylistId)

            if (isActioned) {
                val ssb = SpannableStringBuilder()
                val pStart = ssb.length
                ssb.append("▶ ➔ ")
                ssb.setSpan(ForegroundColorSpan(cachedFocusColor), pStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(StyleSpan(android.graphics.Typeface.BOLD), pStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (isGroupPinned && !isFavoriteGroup) ssb.append("⭐ ")
                if (!groupPinCode.isNullOrEmpty()) ssb.append("🔒 ")
                ssb.append(customCatName)
                holder.txtCategory.text = ssb
            } else if ((isGroupPinned && !isFavoriteGroup) || !groupPinCode.isNullOrEmpty()) {
                val sb = StringBuilder()
                if (isGroupPinned && !isFavoriteGroup) sb.append("⭐ ")
                if (!groupPinCode.isNullOrEmpty()) sb.append("🔒 ")
                sb.append(customCatName)
                holder.txtCategory.text = sb.toString()
            } else {
                holder.txtCategory.text = customCatName
            }

            if (item.count >= 0) {
                holder.txtCategoryCount?.text = item.count.toString()
                holder.txtCategoryCount?.visibility = View.VISIBLE
            } else {
                holder.txtCategoryCount?.visibility = View.GONE
            }

            val isSelected = (position == selectedCategoryPosition)
            holder.itemView.isSelected = isSelected
            applyCategoryStyle(holder, holder.itemView.hasFocus(), isSelected)

            holder.itemView.setOnFocusChangeListener { view, hasFocus ->
                val currentPos = holder.bindingAdapterPosition
                if (currentPos == RecyclerView.NO_POSITION) return@setOnFocusChangeListener

                if (hasFocus) {
                    val prev = selectedCategoryPosition
                    selectedCategoryPosition = currentPos
                    view.isSelected = true
                    applyCategoryStyle(holder, true, true)

                    if (prev != -1 && prev != currentPos) {
                        clearPreviousSelectedStyleDirectly(view.parent as? RecyclerView, prev)
                    }

                    focusLoadRunnable?.let { mainHandler.removeCallbacks(it) }
                    if (groupPinCode.isNullOrEmpty()) {
                        focusLoadRunnable = Runnable {
                            if (selectedCategoryPosition == currentPos && currentPos in items.indices) {
                                val targetItem = items[currentPos] as? PanelItem.Category ?: return@Runnable
                                onCategoryClick(currentPos, targetItem.playlistId, targetItem.name)
                            }
                        }
                        mainHandler.postDelayed(focusLoadRunnable!!, 160)
                    }
                } else {
                    val stillSelected = (selectedCategoryPosition == currentPos)
                    view.isSelected = stillSelected
                    applyCategoryStyle(holder, false, stillSelected)
                }
            }

            val clickAction = {
                val currentPos = holder.bindingAdapterPosition
                if (currentPos != RecyclerView.NO_POSITION) {
                    focusLoadRunnable?.let { mainHandler.removeCallbacks(it) }
                    val prev = selectedCategoryPosition
                    selectedCategoryPosition = currentPos
                    if (prev != -1 && prev != selectedCategoryPosition) {
                        clearPreviousSelectedStyleDirectly(holder.itemView.parent as? RecyclerView, prev)
                    }
                    holder.itemView.isSelected = true
                    applyCategoryStyle(holder, holder.itemView.hasFocus(), true)

                    if (!groupPinCode.isNullOrEmpty()) {
                        ThemeHelper.showThemedInputDialog(context, "🔒 Ebeveyn Kilidi", "PIN Şifresini Girin", isPassword = true) { enteredPin ->
                            if (enteredPin == groupPinCode) onCategoryClick(currentPos, item.playlistId, item.name)
                            else Toast.makeText(context, "❌ Hatalı PIN şifresi!", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        onCategoryClick(currentPos, item.playlistId, item.name)
                    }
                }
            }

            val longPressAction = { view: View ->
                val boundPos = holder.bindingAdapterPosition
                if (boundPos != RecyclerView.NO_POSITION) {
                    if (isFavoriteGroup) showFavoriteOptionsPopup(context, item.playlistId, view)
                    else showCategoryOptionsPopup(context, item.playlistId, item.name, customCatName, view, boundPos)
                }
            }

            holder.itemView.setOnKeyListener { view, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (event.repeatCount > 0) return@setOnKeyListener true
                    val recyclerViewChannels = view.rootView.findViewById<RecyclerView>(R.id.recyclerViewChannels)
                    if (recyclerViewChannels != null) {
                        val firstChild = recyclerViewChannels.layoutManager?.findViewByPosition(0)
                        if (firstChild != null) firstChild.requestFocus() else recyclerViewChannels.requestFocus()
                    }
                    return@setOnKeyListener true
                }

                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (event.repeatCount == 0) {
                            isLongPressExecuted = false
                            activeLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
                            activeLongPressRunnable = Runnable {
                                isLongPressExecuted = true
                                longPressAction(view)
                            }
                            mainHandler.postDelayed(activeLongPressRunnable!!, 1000)
                        }
                        return@setOnKeyListener true
                    } else if (event.action == KeyEvent.ACTION_UP) {
                        activeLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
                        if (!isLongPressExecuted) clickAction()
                        return@setOnKeyListener true
                    }
                }
                false
            }
            holder.itemView.setOnClickListener { clickAction() }
            holder.itemView.setOnLongClickListener { view ->
                isLongPressExecuted = true
                activeLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
                longPressAction(view)
                true
            }
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.scaleX = 1.0f
        holder.itemView.scaleY = 1.0f
    }

    private fun showFavoriteOptionsPopup(context: Context, playlistId: Long, anchorView: View) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val hideKey = "favorites_hidden_$playlistId"
        val isHidden = prefs.getBoolean(hideKey, false)
        val popupOpenedAt = SystemClock.elapsedRealtime()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 40, 48, 40)
            clipChildren = false
            clipToPadding = false
        }
        applySoftDialogBackground(container)

        val txtTitle = TextView(context).apply {
            text = "⭐ Favoriler Grubu Ayarları"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(8, 0, 8, 24)
        }
        container.addView(txtTitle)

        var popupWindow: PopupWindow? = null
        val btnToggleHide = TextView(context).apply {
            text = if (isHidden) "👁️ Favorileri Göster" else "👁️‍🗨️ Favorileri Gizle"
            textSize = 15f
            setPadding(32, 24, 32, 24)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 16 }
        }
        ThemeHelper.setupFocusableButton(btnToggleHide, context) {
            if (SystemClock.elapsedRealtime() - popupOpenedAt < POPUP_GUARD_MS) return@setupFocusableButton
            prefs.edit().putBoolean(hideKey, !isHidden).apply()
            Toast.makeText(context, if (!isHidden) "👁️‍🗨️ Favoriler grubu gizlendi" else "👁️ Favoriler grubu gösterildi", Toast.LENGTH_SHORT).show()
            popupWindow?.dismiss()
            onPanelActionChanged(playlistId)
        }
        container.addView(btnToggleHide)

        val btnCancel = TextView(context).apply { text = "✔ Kapat"; textSize = 15f; setPadding(32, 24, 32, 24); gravity = Gravity.CENTER }
        ThemeHelper.setupFocusableButton(btnCancel, context) {
            if (SystemClock.elapsedRealtime() - popupOpenedAt < POPUP_GUARD_MS) return@setupFocusableButton
            popupWindow?.dismiss()
        }
        container.addView(btnCancel)

        popupWindow = PopupWindow(container, 950, LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = 30f
            isOutsideTouchable = false
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            showAtLocation(anchorView, Gravity.CENTER, 0, 0)
        }
    }

    private fun showGroupSortPopup(context: Context, playlistId: Long, anchorView: View) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val popupOpenedAt = SystemClock.elapsedRealtime()
        val trLocale = Locale("tr", "TR")

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 40, 48, 40)
            clipChildren = false
            clipToPadding = false
        }
        applySoftDialogBackground(container)

        val txtTitle = TextView(context).apply {
            text = "⇅ Grupları Sırala"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(8, 0, 8, 24)
        }
        container.addView(txtTitle)

        var sortPopup: PopupWindow? = null

        val currentCats = items.filterIsInstance<PanelItem.Category>()
            .filter { it.playlistId == playlistId && it.name != "⭐ Favoriler" }
            .map { it.name }

        val sortOptions = listOf(
            "📋 Yayıncı Sırası (Varsayılan)" to {
                prefs.edit().remove("custom_group_order_$playlistId").apply()
                Toast.makeText(context, "📋 Gruplar yayıncı sırasına döndürüldü", Toast.LENGTH_SHORT).show()
                sortPopup?.dismiss()
                onPanelActionChanged(playlistId)
            },
            "🔤 Alfabetik Sırala (A → Z)" to {
                val sorted = currentCats.sortedBy { it.lowercase(trLocale) }
                prefs.edit().putString("custom_group_order_$playlistId", sorted.joinToString(",")).apply()
                Toast.makeText(context, "🔤 Gruplar A → Z sıralandı", Toast.LENGTH_SHORT).show()
                sortPopup?.dismiss()
                onPanelActionChanged(playlistId)
            },
            "🔤 Alfabetik Sırala (Z → A)" to {
                val sorted = currentCats.sortedByDescending { it.lowercase(trLocale) }
                prefs.edit().putString("custom_group_order_$playlistId", sorted.joinToString(",")).apply()
                Toast.makeText(context, "🔤 Gruplar Z → A sıralandı", Toast.LENGTH_SHORT).show()
                sortPopup?.dismiss()
                onPanelActionChanged(playlistId)
            },
            "📺 Kalite Öncelikli (4K → FHD → HD)" to {
                val sorted = currentCats.sortedWith(
                    compareBy<String> { getQualityRank(it) }.thenBy { it.lowercase(trLocale) }
                )
                prefs.edit().putString("custom_group_order_$playlistId", sorted.joinToString(",")).apply()
                Toast.makeText(context, "📺 Gruplar kaliteye göre (4K → FHD → HD) sıralandı", Toast.LENGTH_SHORT).show()
                sortPopup?.dismiss()
                onPanelActionChanged(playlistId)
            },
            "🇹🇷 TR Öncelikli (TR Grupları Üstte)" to {
                val sorted = currentCats.sortedWith(
                    compareBy<String> { if (isTurkishGroup(it)) 0 else 1 }.thenBy { it.lowercase(trLocale) }
                )
                prefs.edit().putString("custom_group_order_$playlistId", sorted.joinToString(",")).apply()
                Toast.makeText(context, "🇹🇷 TR grupları en üste alındı", Toast.LENGTH_SHORT).show()
                sortPopup?.dismiss()
                onPanelActionChanged(playlistId)
            }
        )

        sortOptions.forEach { (title, action) ->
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
            container.addView(btnOption)
        }

        val btnCancel = TextView(context).apply {
            text = "✔ Kapat"
            textSize = 15f
            setPadding(32, 24, 32, 24)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        ThemeHelper.setupFocusableButton(btnCancel, context) {
            if (SystemClock.elapsedRealtime() - popupOpenedAt < POPUP_GUARD_MS) return@setupFocusableButton
            sortPopup?.dismiss()
        }
        container.addView(btnCancel)

        sortPopup = PopupWindow(container, 1000, LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = 32f
            isOutsideTouchable = false
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            showAtLocation(anchorView, Gravity.CENTER, 0, 0)
        }
    }

    private fun showCategoryOptionsPopup(context: Context, playlistId: Long, originalCategoryName: String, displayCategoryName: String, anchorView: View, currentPosition: Int) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val popupOpenedAt = SystemClock.elapsedRealtime()
        actionedCategoryName = originalCategoryName
        actionedPlaylistId = playlistId
        notifyItemChanged(currentPosition, PAYLOAD_COLOR_UPDATE)

        val maxPopupH = (context.resources.displayMetrics.heightPixels * 0.84f).toInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 28, 36, 28)
            clipChildren = true
            clipToPadding = true
            clipToOutline = true
        }
        applySoftDialogBackground(container)

        val txtTitle = TextView(context).apply {
            text = "📁 Grup İşlemleri: $displayCategoryName"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(24, 4, 24, 14)
            setBackgroundColor(Color.parseColor("#FF141926"))
            elevation = 24f
            translationZ = 24f
        }
        container.addView(txtTitle)

        val catHeaderSep = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2).apply {
                leftMargin = 24
                rightMargin = 24
                bottomMargin = 8
            }
            setBackgroundColor(Color.parseColor("#4494A3B8"))
            elevation = 24f
            translationZ = 24f
        }
        container.addView(catHeaderSep)

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            clipChildren = true
            clipToPadding = true
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            isVerticalScrollBarEnabled = true
            elevation = 0f
            translationZ = 0f
        }
        val optionsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 14, 36, 14)
            clipChildren = true
            clipToPadding = false
        }
        var popupWindow: PopupWindow? = null
        val recyclerView = anchorView.parent as? RecyclerView
        val options = mutableListOf<Pair<String, () -> Unit>>()

        options.add("⭐ Üste Sabitle / Favoriye Al" to {
            val pinKey = "group_pinned_${playlistId}_$originalCategoryName"
            val isPinned = prefs.getBoolean(pinKey, false)
            prefs.edit().putBoolean(pinKey, !isPinned).apply()
            Toast.makeText(context, if (!isPinned) "⭐ Grup üste sabitlendi" else "☆ Sabitleme kaldırıldı", Toast.LENGTH_SHORT).show()
            popupWindow?.dismiss()
            onPanelActionChanged(playlistId)
        })

        options.add("⇅ Grupları Sırala (A-Z / 4K / TR / Varsayılan)" to {
            popupWindow?.dismiss()
            showGroupSortPopup(context, playlistId, anchorView)
        })

        options.add("▲ Grubu Yukarı Taşı" to { moveCategoryOrder(context, playlistId, originalCategoryName, true, recyclerView); onPanelActionChanged(playlistId) })
        options.add("▼ Grubu Aşağı Taşı" to { moveCategoryOrder(context, playlistId, originalCategoryName, false, recyclerView); onPanelActionChanged(playlistId) })

        options.add("✏️ Grubu Yeniden Adlandır" to {
            popupWindow?.dismiss()
            ThemeHelper.showThemedInputDialog(context, "Grubu Yeniden Adlandır", "Yeni İsim", displayCategoryName) { newName ->
                if (newName.isNotEmpty()) {
                    prefs.edit().putString("group_alias_${playlistId}_$originalCategoryName", newName).apply()
                    Toast.makeText(context, "✅ Ad güncellendi", Toast.LENGTH_SHORT).show()
                    onPanelActionChanged(playlistId)
                }
            }
        })

        options.add("👁️ Bu Grubu Gizle" to {
            val visibleKey = "group_visible_${playlistId}_$originalCategoryName"
            val isCurrentlyVisible = prefs.getBoolean(visibleKey, true)
            prefs.edit().putBoolean(visibleKey, !isCurrentlyVisible).apply()
            Toast.makeText(context, if (isCurrentlyVisible) "👁️ Grup gizlendi" else "👁️ Görünür yapıldı", Toast.LENGTH_SHORT).show()
            popupWindow?.dismiss()
            onPanelActionChanged(playlistId)
        })

        val sourcePrefix = extractGroupPrefix(originalCategoryName)
        if (sourcePrefix.isNotEmpty()) {
            options.add("👁️ '$sourcePrefix' İle Başlayan Tüm Grupları Gizle" to {
                val editor = prefs.edit()
                var count = 0
                items.filterIsInstance<PanelItem.Category>().filter {
                    it.playlistId == playlistId && extractGroupPrefix(it.name) == sourcePrefix
                }.forEach { cat ->
                    editor.putBoolean("group_visible_${playlistId}_${cat.name}", false)
                    count++
                }
                editor.apply()
                Toast.makeText(context, "👁️ $count adet '$sourcePrefix' grubu gizlendi!", Toast.LENGTH_SHORT).show()
                popupWindow?.dismiss()
                onPanelActionChanged(playlistId)
            })
        }

        options.add("🇹🇷 Sadece TR Kanallarını Göster / Diğerlerini Gizle" to {
            val editor = prefs.edit()
            var hiddenCount = 0
            items.filterIsInstance<PanelItem.Category>().filter { it.playlistId == playlistId }.forEach { cat ->
                val isTurkish = isTurkishGroup(cat.name)
                editor.putBoolean("group_visible_${playlistId}_${cat.name}", isTurkish)
                if (!isTurkish) hiddenCount++
            }
            editor.apply()
            Toast.makeText(context, "🇹🇷 İşlem tamam! $hiddenCount yabancı grup gizlendi, sadece TR bırakıldı.", Toast.LENGTH_LONG).show()
            popupWindow?.dismiss()
            onPanelActionChanged(playlistId)
        })

        options.add("🩺 Bu Grupta Bozuk Kanalları Tara" to {
            popupWindow?.dismiss()
            ChannelHealthScanner.scanGroupOrPanel(context, playlistId, originalCategoryName) {
                onPanelActionChanged(playlistId)
            }
        })

        options.add("🛠️ Gizlenen Grupları Yönet (Geri Getir)" to { popupWindow?.dismiss(); showModernHiddenGroupsDialog(context, playlistId) })

        options.add("🔒 Ebeveyn Kilidi (Aç / Kapat)" to {
            popupWindow?.dismiss()
            val currentPin = prefs.getString("group_pin_${playlistId}_$originalCategoryName", "")
            if (!currentPin.isNullOrEmpty()) {
                ThemeHelper.showThemedInputDialog(context, "🔓 Grup Kilidini Kaldır", "Mevcut PIN Şifresini Girin", isPassword = true) { enteredPin ->
                    if (enteredPin == currentPin) {
                        prefs.edit().remove("group_pin_${playlistId}_$originalCategoryName").apply()
                        Toast.makeText(context, "🔓 Kilit kaldırıldı", Toast.LENGTH_SHORT).show()
                        onPanelActionChanged(playlistId)
                    } else Toast.makeText(context, "❌ Hatalı şifre", Toast.LENGTH_SHORT).show()
                }
            } else {
                ThemeHelper.showThemedInputDialog(context, "🔒 Gruba Kilit Koy", "Yeni 4 Haneli PIN Girin", isPassword = true) { newPin ->
                    if (newPin.length >= 4) {
                        prefs.edit().putString("group_pin_${playlistId}_$originalCategoryName", newPin).apply()
                        Toast.makeText(context, "🔒 Grup Kilitlendi", Toast.LENGTH_SHORT).show()
                        onPanelActionChanged(playlistId)
                    } else Toast.makeText(context, "En az 4 hane olmalı", Toast.LENGTH_SHORT).show()
                }
            }
        })

        // Kullanıcının kaydettiği ayar sırasını uygula + en üste "Ayarları Sırala" butonu koy
        val orderedOptions = OptionOrderHelper.applyOrder(context, "group_options_popup_order", options) { it.first }
        val btnReorder = OptionOrderHelper.createReorderButton(context) {
            popupWindow?.dismiss()
            OptionOrderHelper.showOrderPopup(
                context, anchorView, "↕️ Grup İşlemleri Sıralaması", "group_options_popup_order",
                orderedOptions.map { it.first }
            ) {
                showCategoryOptionsPopup(context, playlistId, originalCategoryName, displayCategoryName, anchorView, currentPosition)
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

        popupWindow = PopupWindow(container, minOf(1080, (context.resources.displayMetrics.widthPixels * 0.94f).toInt()), maxPopupH, true).apply {
            elevation = 30f
            isOutsideTouchable = false
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener {
                val oldId = actionedPlaylistId; actionedCategoryName = null; actionedPlaylistId = null
                container.post {
                    val idx = items.indexOfFirst { it is PanelItem.Category && it.playlistId == oldId }
                    if (idx != -1) notifyItemChanged(currentPosition, PAYLOAD_COLOR_UPDATE)
                }
            }
            showAtLocation(anchorView, Gravity.CENTER, 0, 0)
        }
    }

    private fun showModernHiddenGroupsDialog(context: Context, playlistId: Long) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val dbHelper = DatabaseHelper.getInstance(context)

        CoroutineScope(Dispatchers.IO).launch {
            val allCategories = dbHelper.getFilteredCategoriesByType(context, playlistId, ContentType.LIVE)
            val hiddenCategories = allCategories.filter { cat -> !prefs.getBoolean("group_visible_${playlistId}_$cat", true) }

            withContext(Dispatchers.Main) {
                if (hiddenCategories.isEmpty()) {
                    ThemeHelper.showThemedConfirmDialog(context, "✨ Temiz!", "Bu panelde gizlenmiş hiçbir grup yok.", "Tamam")
                    return@withContext
                }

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
                    text = "👁️ Gizlenen Gruplar"
                    setTextColor(Color.parseColor("#E2E8F0"))
                    textSize = 18f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setPadding(24, 0, 24, 20)
                }
                container.addView(txtTitle)

                val scrollView = ScrollView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 600).apply { bottomMargin = 20 }
                    clipChildren = true
                    clipToPadding = true
                    isVerticalScrollBarEnabled = true
                }
                val listContainer = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(24, 12, 24, 12)
                    clipChildren = false
                    clipToPadding = false
                }

                val checkedState = BooleanArray(hiddenCategories.size) { false }

                hiddenCategories.forEachIndexed { index, catName ->
                    val row = TextView(context).apply {
                        text = "🔳 $catName"
                        setTextColor(Color.WHITE)
                        textSize = 16f
                        setPadding(32, 24, 32, 24)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
                    }
                    ThemeHelper.setupFocusableButton(row, context) {
                        checkedState[index] = !checkedState[index]
                        row.text = if (checkedState[index]) "✅ $catName" else "🔳 $catName"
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

                val btnAll = TextView(context).apply { text = "Hepsini Geri Getir"; setPadding(32, 20, 32, 20); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = 16 } }
                ThemeHelper.setupFocusableButton(btnAll, context) {
                    val editor = prefs.edit()
                    hiddenCategories.forEach { catName -> editor.putBoolean("group_visible_${playlistId}_$catName", true) }
                    editor.apply()
                    Toast.makeText(context, "✅ Gizlenen tüm gruplar geri getirildi!", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onPanelActionChanged(playlistId)
                }
                btnLayout.addView(btnAll)

                val btnSelected = TextView(context).apply { text = "Seçilenleri Getir"; setPadding(32, 20, 32, 20) }
                ThemeHelper.setupFocusableButton(btnSelected, context) {
                    val editor = prefs.edit()
                    var count = 0
                    hiddenCategories.forEachIndexed { idx, name -> if (checkedState[idx]) { editor.putBoolean("group_visible_${playlistId}_$name", true); count++ } }
                    editor.apply()
                    if (count > 0) { Toast.makeText(context, "✅ $count grup görünür yapıldı!", Toast.LENGTH_SHORT).show(); onPanelActionChanged(playlistId) }
                    dialog.dismiss()
                }
                btnLayout.addView(btnSelected)

                container.addView(btnLayout)
                dialog.setContentView(container)
                val width = if (context.resources.displayMetrics.widthPixels > 1000) 850 else (context.resources.displayMetrics.widthPixels * 0.85).toInt()
                dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
                dialog.show()
            }
        }
    }

    private data class PanelPopupOption(
        val key: String,
        val title: String,
        val action: () -> Unit
    )

    private fun showPanelTimeShiftPopup(
        context: Context,
        playlistId: Long,
        playlistName: String,
        anchorView: View,
        onDone: () -> Unit
    ) {
        val currentShift = NotificationCenterManager.getPanelTimeShift(context, playlistId)
        val shiftValues = (-12..12).toList()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 32, 36, 32)
        }
        applySoftDialogBackground(container)

        container.addView(TextView(context).apply {
            text = "🕒 EPG Saat Kaydırması: $playlistName"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(16, 0, 16, 16)
        })

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 620)
        }
        val listLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 8, 12, 8)
        }
        var shiftPopup: PopupWindow? = null

        shiftValues.forEach { hours ->
            val label = NotificationCenterManager.formatTimeShiftLabel(hours)
            val btn = TextView(context).apply {
                text = if (hours == currentShift) "✅ $label" else "      $label"
                textSize = 15f
                setPadding(28, 20, 28, 20)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
            }
            ThemeHelper.setupFocusableButton(btn, context) {
                NotificationCenterManager.setPanelTimeShift(context, playlistId, hours)
                Toast.makeText(context, "✅ '$playlistName' saat kaydırması: $label", Toast.LENGTH_SHORT).show()
                shiftPopup?.dismiss()
                onDone()
            }
            listLayout.addView(btn)
            if (hours == currentShift) {
                btn.post { btn.requestFocus() }
            }
        }
        scrollView.addView(listLayout)
        container.addView(scrollView)

        val btnClose = TextView(context).apply {
            text = "✔ Kapat"
            textSize = 15f
            setPadding(28, 20, 28, 20)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 12 }
        }
        ThemeHelper.setupFocusableButton(btnClose, context) { shiftPopup?.dismiss() }
        container.addView(btnClose)

        shiftPopup = PopupWindow(container, 920, LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = 35f
            isOutsideTouchable = false
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            showAtLocation(anchorView, Gravity.CENTER, 0, 0)
        }
    }

    private fun showPanelOptionsOrderPopup(
        context: Context,
        currentOptions: List<PanelPopupOption>,
        anchorView: View,
        onSaved: () -> Unit
    ) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        val orderList = currentOptions.toMutableList()
        var selectedPos = 0

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(32, 28, 32, 28)
        }
        applySoftDialogBackground(root)

        val leftCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.55f).apply { marginEnd = 20 }
        }
        leftCol.addView(TextView(context).apply {
            text = "↕️ Panel İşlemleri Sıralaması"
            setTextColor(focusColor)
            textSize = 16.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(8, 0, 8, 14)
        })

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 600)
        }
        val listLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listLayout)
        leftCol.addView(scroll)

        val rightCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.85f)
        }
        rightCol.addView(TextView(context).apply {
            text = "🛠️ Taşıma"
            setTextColor(focusColor)
            textSize = 16.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(8, 0, 8, 14)
        })

        var orderPopup: PopupWindow? = null
        val rowViews = mutableListOf<TextView>()

        fun saveOrder() {
            prefs.edit().putString("panel_options_popup_order", orderList.joinToString(",") { it.key }).apply()
        }

        fun updateRowVisuals() {
            rowViews.forEachIndexed { idx, tv ->
                val isFocused = tv.hasFocus()
                val isSelected = idx == selectedPos
                when {
                    isFocused -> {
                        tv.background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                Color.argb(160, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                                Color.argb(40, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                            )
                        ).apply { cornerRadius = 14f; setStroke(4, Color.WHITE) }
                        tv.setTextColor(Color.WHITE)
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
                        tv.setTextColor(Color.WHITE)
                        tv.setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    else -> {
                        tv.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 14f
                            setColor(Color.parseColor("#181B29"))
                            setStroke(2, Color.argb(70, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
                        }
                        tv.setTextColor(Color.parseColor("#CBD5E1"))
                        tv.setTypeface(null, android.graphics.Typeface.NORMAL)
                    }
                }
            }
        }

        fun renderRows(requestFocus: Boolean = false) {
            listLayout.removeAllViews()
            rowViews.clear()
            orderList.forEachIndexed { idx, opt ->
                val shortTitle = opt.title.substringBefore(":").trim()
                val tv = TextView(context).apply {
                    text = "${idx + 1}.  $shortTitle"
                    textSize = 14f
                    setPadding(22, 18, 22, 18)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 10 }
                    isFocusable = true
                    isFocusableInTouchMode = false
                    isClickable = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                }
                rowViews.add(tv)
                tv.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) selectedPos = idx
                    updateRowVisuals()
                }
                tv.setOnClickListener {
                    selectedPos = idx
                    updateRowVisuals()
                }
                tv.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        selectedPos = idx
                        updateRowVisuals()
                        true
                    } else false
                }
                listLayout.addView(tv)
                if (requestFocus && idx == selectedPos) tv.post { tv.requestFocus() }
            }
            updateRowVisuals()
        }

        fun addActionBtn(label: String, onClick: () -> Unit) {
            val btn = TextView(context).apply {
                text = label
                textSize = 14.5f
                setPadding(22, 20, 22, 20)
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
            }
            ThemeHelper.setupFocusableButton(btn, context) { onClick() }
            rightCol.addView(btn)
        }

        addActionBtn("▲ Yukarı Taşı") {
            if (selectedPos > 0) {
                val item = orderList.removeAt(selectedPos)
                selectedPos -= 1
                orderList.add(selectedPos, item)
                saveOrder()
                renderRows(false)
            }
        }
        addActionBtn("▼ Aşağı Taşı") {
            if (selectedPos < orderList.lastIndex) {
                val item = orderList.removeAt(selectedPos)
                selectedPos += 1
                orderList.add(selectedPos, item)
                saveOrder()
                renderRows(false)
            }
        }
        addActionBtn("🔄 Varsayılan Sıra") {
            prefs.edit().remove("panel_options_popup_order").apply()
            Toast.makeText(context, "✅ Varsayılan sıraya döndürüldü", Toast.LENGTH_SHORT).show()
            orderPopup?.dismiss()
            onSaved()
        }
        addActionBtn("✔ Kaydet ve Dön") {
            saveOrder()
            orderPopup?.dismiss()
            onSaved()
        }

        root.addView(leftCol)
        root.addView(rightCol)
        renderRows(true)

        orderPopup = PopupWindow(root, 1140, LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = 36f
            isOutsideTouchable = false
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            showAtLocation(anchorView, Gravity.CENTER, 0, 0)
        }
    }

    private fun showPanelOptionsPopup(context: Context, playlistId: Long, playlistName: String, anchorView: View, currentPosition: Int) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val popupOpenedAt = SystemClock.elapsedRealtime()
        notifyItemChanged(currentPosition, PAYLOAD_COLOR_UPDATE)

        val maxPanelPopupH = (context.resources.displayMetrics.heightPixels * 0.84f).toInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 28, 36, 28)
            clipChildren = true
            clipToPadding = true
            clipToOutline = true
        }
        applySoftDialogBackground(container)

        val txtTitle = TextView(context).apply {
            text = "📌 Panel İşlemleri: $playlistName"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(24, 4, 24, 14)
            setBackgroundColor(Color.parseColor("#FF141926"))
            elevation = 24f
            translationZ = 24f
        }
        container.addView(txtTitle)

        var popupWindow: PopupWindow? = null
        val recyclerView = anchorView.parent as? RecyclerView

        val isFavoritesHidden = prefs.getBoolean("favorites_hidden_$playlistId", false)
        val currentShift = NotificationCenterManager.getPanelTimeShift(context, playlistId)
        val shiftLabel = NotificationCenterManager.formatTimeShiftLabel(currentShift)

        val rawOptions = mutableListOf<PanelPopupOption>()

        rawOptions.add(PanelPopupOption("epg_update", "🔄 Bu Panel İçin EPG'yi Güncelle") {
            popupWindow?.dismiss()
            Toast.makeText(context, "⏳ '$playlistName' EPG güncelleniyor...", Toast.LENGTH_SHORT).show()
            NotificationCenterManager.refreshPanelEpgAsync(context, playlistId) { ok, count ->
                val msg = if (ok) {
                    if (count > 0) "✅ '$playlistName' EPG güncellendi ($count program)"
                    else "✅ '$playlistName' EPG önbelleği yenilendi"
                } else {
                    "⚠️ '$playlistName' EPG güncellenemedi"
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                onPanelActionChanged(playlistId)
            }
        })

        rawOptions.add(PanelPopupOption("epg_shift", "🕒 EPG Saat Kaydırması: $shiftLabel") {
            popupWindow?.dismiss()
            showPanelTimeShiftPopup(context, playlistId, playlistName, anchorView) {
                onPanelActionChanged(playlistId)
            }
        })

        rawOptions.add(PanelPopupOption("fav_toggle", if (isFavoritesHidden) "⭐ Panel Favorilerini Göster" else "⭐ Panel Favorilerini Gizle") {
            prefs.edit().putBoolean("favorites_hidden_$playlistId", !isFavoritesHidden).apply()
            Toast.makeText(context, if (!isFavoritesHidden) "👁️‍🗨️ Favoriler gizlendi" else "👁️ Favoriler tekrar gösterildi", Toast.LENGTH_SHORT).show()
            popupWindow?.dismiss()
            onPanelActionChanged(playlistId)
        })

        rawOptions.add(PanelPopupOption("pin", "⭐ Üste Sabitle / Favoriye Al") {
            val pinKey = "panel_pinned_$playlistId"
            val isPinned = prefs.getBoolean(pinKey, false)
            prefs.edit().putBoolean(pinKey, !isPinned).apply()
            Toast.makeText(context, if (!isPinned) "⭐ Üste sabitlendi" else "☆ Sabitleme kaldırıldı", Toast.LENGTH_SHORT).show()
            popupWindow?.dismiss()
            onPanelActionChanged(playlistId)
        })

        rawOptions.add(PanelPopupOption("move_up", "▲ Paneli Yukarı Taşı") { movePanelOrder(context, playlistId, true, recyclerView); onPanelActionChanged(playlistId) })
        rawOptions.add(PanelPopupOption("move_down", "▼ Paneli Aşağı Taşı") { movePanelOrder(context, playlistId, false, recyclerView); onPanelActionChanged(playlistId) })

        rawOptions.add(PanelPopupOption("rename", "✏️ Paneli Yeniden Adlandır") {
            popupWindow?.dismiss()
            ThemeHelper.showThemedInputDialog(context, "Paneli Yeniden Adlandır", "Yeni İsim", playlistName) { newName ->
                if (newName.isNotEmpty()) {
                    prefs.edit().putString("panel_alias_$playlistId", newName).apply()
                    Toast.makeText(context, "✅ Ad güncellendi", Toast.LENGTH_SHORT).show()
                    onPanelActionChanged(playlistId)
                }
            }
        })

        rawOptions.add(PanelPopupOption("hide", "👁️ Paneli Gizle / Göster") {
            val hideKey = "panel_hidden_$playlistId"
            val isHidden = prefs.getBoolean(hideKey, false)
            prefs.edit().putBoolean(hideKey, !isHidden).apply()
            Toast.makeText(context, if (!isHidden) "👁️ Gizlendi" else "👁️ Görünür yapıldı", Toast.LENGTH_SHORT).show()
            popupWindow?.dismiss()
            onPanelActionChanged(playlistId)
        })

        rawOptions.add(PanelPopupOption("pin_lock", "🔒 Ebeveyn Kilidi (Aç / Kapat)") {
            popupWindow?.dismiss()
            val currentPin = prefs.getString("panel_pin_$playlistId", "")
            if (!currentPin.isNullOrEmpty()) {
                ThemeHelper.showThemedInputDialog(context, "🔓 Kilidi Kaldır", "Mevcut PIN Şifresini Girin", isPassword = true) { enteredPin ->
                    if (enteredPin == currentPin) {
                        prefs.edit().remove("panel_pin_$playlistId").apply()
                        Toast.makeText(context, "🔓 Kilit kaldırıldı", Toast.LENGTH_SHORT).show()
                        onPanelActionChanged(playlistId)
                    } else Toast.makeText(context, "❌ Hatalı şifre", Toast.LENGTH_SHORT).show()
                }
            } else {
                ThemeHelper.showThemedInputDialog(context, "🔒 Ebeveyn Kilidi Koy", "Yeni 4 Haneli PIN Girin", isPassword = true) { newPin ->
                    if (newPin.length >= 4) {
                        prefs.edit().putString("panel_pin_$playlistId", newPin).apply()
                        Toast.makeText(context, "🔒 Kilitlendi", Toast.LENGTH_SHORT).show()
                        onPanelActionChanged(playlistId)
                    } else Toast.makeText(context, "En az 4 hane olmalı", Toast.LENGTH_SHORT).show()
                }
            }
        })

        rawOptions.add(PanelPopupOption("update_panel", "🔄 Bu Paneli Şimdi Güncelle") {
            popupWindow?.dismiss()
            try {
                val intent = Intent(context, PanelUpdateActivity::class.java).apply { putExtra("PLAYLIST_ID", playlistId); putExtra("PLAYLIST_NAME", playlistName); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(intent)
            } catch (e: Exception) { Toast.makeText(context, "Hata: ${e.localizedMessage}", Toast.LENGTH_LONG).show() }
        })

        rawOptions.add(PanelPopupOption("delete", "🗑️ Bu Paneli Sil") {
            popupWindow?.dismiss()
            ThemeHelper.showThemedConfirmDialog(context, "⚠️ Paneli Sil", "Bu paneli ve içindeki tüm kanalları kalıcı olarak silmek istediğinize emin misiniz?\n\nBu işlem geri alınamaz!", "Evet, Tamamen Sil", isDangerous = true) {
                val db = DatabaseHelper.getInstance(context)
                CoroutineScope(Dispatchers.IO).launch {
                    db.deletePlaylist(playlistId)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "🗑️ Panel ve tüm içerikleri silindi", Toast.LENGTH_LONG).show()
                        onPanelActionChanged(playlistId)
                    }
                }
            }
        })

        rawOptions.add(PanelPopupOption("info", "ℹ️ Sunucu ve Üyelik Detayları") {
            popupWindow?.dismiss()
            ThemeHelper.showThemedConfirmDialog(context, "Sunucu Bilgileri", "Panel Adı: $playlistName\nDurum: Aktif\nBağlantı Türü: IPTV / Portal", "Tamam")
        })

        val savedOrderStr = prefs.getString("panel_options_popup_order", "") ?: ""
        val orderedOptions = if (savedOrderStr.isBlank()) {
            rawOptions
        } else {
            val savedKeys = savedOrderStr.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val byKey = rawOptions.associateBy { it.key }
            val sorted = mutableListOf<PanelPopupOption>()
            savedKeys.forEach { k -> byKey[k]?.let { sorted.add(it) } }
            rawOptions.forEach { opt -> if (sorted.none { it.key == opt.key }) sorted.add(opt) }
            sorted
        }

        // Üstte "Ayarları Sırala" butonu
        val btnReorder = TextView(context).apply {
            text = "↕️ Ayarları Sırala"
            textSize = 14.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(24, 18, 24, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = 24
                rightMargin = 24
                bottomMargin = 14
            }
        }
        ThemeHelper.setupFocusableButton(btnReorder, context) {
            if (SystemClock.elapsedRealtime() - popupOpenedAt < POPUP_GUARD_MS) return@setupFocusableButton
            popupWindow?.dismiss()
            OptionOrderHelper.showOrderPopup(
                context, anchorView, "↕️ Panel İşlemleri Sıralaması", "panel_options_popup_order",
                orderedOptions.map { it.title }
            ) {
                showPanelOptionsPopup(context, playlistId, playlistName, anchorView, currentPosition)
            }
        }
        container.addView(btnReorder)

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            clipChildren = true
            clipToPadding = true
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            isVerticalScrollBarEnabled = true
            elevation = 0f
            translationZ = 0f
        }
        val optionsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 36, 14)
            clipChildren = true
            clipToPadding = false
        }

        orderedOptions.forEach { opt ->
            val btnOption = TextView(context).apply {
                text = opt.title
                textSize = 15f
                setPadding(32, 22, 32, 22)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 }
            }
            ThemeHelper.setupFocusableButton(btnOption, context) {
                if (SystemClock.elapsedRealtime() - popupOpenedAt < POPUP_GUARD_MS) return@setupFocusableButton
                opt.action()
            }
            optionsContainer.addView(btnOption)
        }
        scrollView.addView(optionsContainer)
        container.addView(scrollView)

        val btnCancel = TextView(context).apply {
            text = "✔ Kapat"
            textSize = 15f
            setPadding(32, 22, 32, 22)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 14
                leftMargin = 24
                rightMargin = 24
            }
        }
        ThemeHelper.setupFocusableButton(btnCancel, context) {
            if (SystemClock.elapsedRealtime() - popupOpenedAt < POPUP_GUARD_MS) return@setupFocusableButton
            popupWindow?.dismiss()
        }
        container.addView(btnCancel)

        popupWindow = PopupWindow(container, minOf(1080, (context.resources.displayMetrics.widthPixels * 0.94f).toInt()), maxPanelPopupH, true).apply {
            elevation = 30f
            isOutsideTouchable = false
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { container.post { notifyItemChanged(currentPosition, PAYLOAD_COLOR_UPDATE) } }
            showAtLocation(anchorView, Gravity.CENTER, 0, 0)
        }
    }

    private fun moveCategoryOrder(context: Context, playlistId: Long, categoryName: String, moveUp: Boolean, recyclerView: RecyclerView?) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)

        val currentOrderStr = prefs.getString("custom_group_order_$playlistId", "") ?: ""
        val orderList = currentOrderStr.split(",").filter { it.isNotEmpty() }.toMutableList()

        if (!orderList.contains(categoryName)) {
            val currentCats = items.filterIsInstance<PanelItem.Category>().filter { it.playlistId == playlistId }.map { it.name }
            currentCats.forEach { if (!orderList.contains(it)) orderList.add(it) }
        }

        val index = orderList.indexOf(categoryName)
        if (index != -1) {
            if (moveUp && index > 0) {
                val temp = orderList[index]; orderList[index] = orderList[index - 1]; orderList[index - 1] = temp
            } else if (!moveUp && index < orderList.size - 1) {
                val temp = orderList[index]; orderList[index] = orderList[index + 1]; orderList[index + 1] = temp
            }
            prefs.edit().putString("custom_group_order_$playlistId", orderList.joinToString(",")).apply()

            val newIndex = items.indexOfFirst { it is PanelItem.Category && it.name == categoryName && it.playlistId == playlistId }
            if (newIndex != -1) {
                selectedCategoryPosition = newIndex
                recyclerView?.smoothScrollToPosition(newIndex)
            }
        }
    }

    private fun movePanelOrder(context: Context, playlistId: Long, moveUp: Boolean, recyclerView: RecyclerView?) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val dbHelper = DatabaseHelper.getInstance(context)

        CoroutineScope(Dispatchers.IO).launch {
            val allPlaylists = dbHelper.getAllPlaylists()
            val allIds = allPlaylists.map { it.id }.toMutableList()

            withContext(Dispatchers.Main) {
                val currentOrderStr = prefs.getString("custom_panel_order", "") ?: ""
                val orderList = if (currentOrderStr.isNotEmpty()) currentOrderStr.split(",").map { it.toLong() }.toMutableList() else allIds

                allIds.forEach { id -> if (!orderList.contains(id)) orderList.add(id) }

                val index = orderList.indexOf(playlistId)
                if (index != -1) {
                    if (moveUp && index > 0) {
                        val temp = orderList[index]; orderList[index] = orderList[index - 1]; orderList[index - 1] = temp
                    } else if (!moveUp && index < orderList.size - 1) {
                        val temp = orderList[index]; orderList[index] = orderList[index + 1]; orderList[index + 1] = temp
                    }
                    prefs.edit().putString("custom_panel_order", orderList.joinToString(",")).apply()
                    val newIndex = items.indexOfFirst { it is PanelItem.Header && it.playlistId == playlistId }
                    if (newIndex != -1) recyclerView?.smoothScrollToPosition(newIndex)
                }
            }
        }
    }

    override fun getItemCount(): Int = items.size
    class HeaderViewHolder(
        itemView: View,
        val focusedBg: GradientDrawable,
        val selectedBg: GradientDrawable,
        val normalBg: GradientDrawable
    ) : RecyclerView.ViewHolder(itemView) {
        val txtHeader: TextView = itemView.findViewById(R.id.txtHeaderName)
        val imgArrow: ImageView = itemView.findViewById(R.id.imgHeaderArrow)
    }
    class CategoryViewHolder(
        itemView: View,
        val focusedBg: GradientDrawable,
        val selectedBg: GradientDrawable,
        val normalLightBg: GradientDrawable?
    ) : RecyclerView.ViewHolder(itemView) {
        val txtCategory: TextView = itemView.findViewById(R.id.txtCategoryName)
        val txtCategoryCount: TextView? = itemView.findViewById(R.id.txtCategoryCount)
    }
}