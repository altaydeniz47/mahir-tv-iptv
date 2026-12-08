package com.example.proje2

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

class GroupAdapter(
    private val rawGroups: List<String>,
    private val playlistId: Long,
    private val onGroupClick: (String) -> Unit,
    private val onGroupFocus: (String) -> Unit
) : RecyclerView.Adapter<GroupAdapter.GroupViewHolder>() {

    companion object {
        private val PREFIX_REGEX = Regex("^([A-Za-z0-9ÇĞİÖŞÜçğıöşü]{2,6})(?=[\\s:|\\-/_•]+)")
    }

    private val favoriteGroupName = "⭐ Favoriler"

    private val displayGroups: List<String> = buildList {
        addAll(rawGroups.filter { it != favoriteGroupName })
        add(favoriteGroupName)
    }

    private var selectedPosition = 0
    private var attachedRecyclerView: RecyclerView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var focusDebounceRunnable: Runnable? = null

    private var themeLoaded = false
    private var cachedFocusColor: Int = Color.parseColor("#00E5FF")

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long {
        return displayGroups[position].hashCode().toLong()
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedRecyclerView = recyclerView
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        focusDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
        focusDebounceRunnable = null
        if (attachedRecyclerView === recyclerView) attachedRecyclerView = null
    }

    private fun ensureThemeLoaded(context: Context) {
        if (themeLoaded) return
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        cachedFocusColor = try { Color.parseColor(focusColorStr) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        themeLoaded = true
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GroupViewHolder {
        ensureThemeLoaded(parent.context)
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_group, parent, false)
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        view.isClickable = true
        view.isLongClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }
        val focusedBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f
            setColor(cachedFocusColor)
        }
        val selectedBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f
            setColor(Color.TRANSPARENT)
            setStroke(4, cachedFocusColor)
        }
        return GroupViewHolder(view, focusedBg, selectedBg)
    }

    private fun applyFocusStyle(holder: GroupViewHolder, isFocused: Boolean, isSelected: Boolean) {
        if (isFocused) {
            holder.itemView.background = holder.focusedBg
            holder.txtGroupName.setTextColor(Color.parseColor("#121212"))
            holder.txtGroupName.setTypeface(null, android.graphics.Typeface.BOLD)
        } else if (isSelected) {
            holder.itemView.background = holder.selectedBg
            holder.txtGroupName.setTextColor(cachedFocusColor)
            holder.txtGroupName.setTypeface(null, android.graphics.Typeface.BOLD)
        } else {
            holder.itemView.setBackgroundResource(R.drawable.bg_category_item_selector)
            holder.txtGroupName.setTextColor(Color.WHITE)
            holder.txtGroupName.setTypeface(null, android.graphics.Typeface.NORMAL)
        }
    }

    private fun restylePositionDirectly(position: Int) {
        if (position !in displayGroups.indices) return
        val rv = attachedRecyclerView ?: return
        val holder = rv.findViewHolderForAdapterPosition(position) as? GroupViewHolder
        if (holder != null) {
            applyFocusStyle(holder, holder.itemView.hasFocus(), position == selectedPosition)
        } else if (!rv.isComputingLayout) {
            notifyItemChanged(position)
        } else {
            rv.post {
                val h = rv.findViewHolderForAdapterPosition(position) as? GroupViewHolder
                if (h != null) applyFocusStyle(h, h.itemView.hasFocus(), position == selectedPosition)
            }
        }
    }

    private fun extractGroupPrefix(groupName: String): String {
        val trimmed = groupName.trim()
        if (trimmed.isEmpty() || trimmed == favoriteGroupName) return ""
        val match = PREFIX_REGEX.find(trimmed)
        return match?.groupValues?.get(1)?.uppercase(Locale.US) ?: ""
    }

    override fun onBindViewHolder(holder: GroupViewHolder, position: Int) {
        val groupName = displayGroups[position]
        val context = holder.itemView.context
        ensureThemeLoaded(context)

        val isSelected = (position == selectedPosition)
        holder.txtGroupName.text = groupName

        applyFocusStyle(holder, holder.itemView.hasFocus(), isSelected)

        // --- KISA TIKLAMA İŞLEMİ ---
        holder.itemView.setOnClickListener {
            val boundPosition = holder.bindingAdapterPosition
            if (boundPosition != RecyclerView.NO_POSITION) {
                focusDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
                val oldPosition = selectedPosition
                selectedPosition = boundPosition
                if (oldPosition != selectedPosition) restylePositionDirectly(oldPosition)
                applyFocusStyle(holder, holder.itemView.hasFocus(), true)
                onGroupClick(groupName)
            }
        }

        // --- UZUN TIKLAMA (DİYALOG MENÜSÜ + KUMANDA KORUMASI + ÖN EKLE TOPLU GİZLEME) ---
        holder.itemView.setOnLongClickListener {
            val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val isPinned = prefs.getBoolean("group_pinned_${playlistId}_$groupName", false)
            val prefix = extractGroupPrefix(groupName)
            val matchingPrefixGroups = if (prefix.isNotEmpty()) {
                displayGroups.filter { it != favoriteGroupName && extractGroupPrefix(it) == prefix }
            } else {
                emptyList()
            }

            val optionsList = mutableListOf(
                if (isPinned) "📌 Sabitlemeyi Kaldır" else "📌 Başa Sabitle",
                "👁️ Grubu Gizle"
            )
            val hasBulkPrefixOption = matchingPrefixGroups.size > 1
            if (hasBulkPrefixOption) {
                optionsList.add("🗑️ '$prefix' ile Başlayan Tüm Grupları Gizle (${matchingPrefixGroups.size})")
            }
            optionsList.add("❌ İptal")

            val openedAt = SystemClock.elapsedRealtime()
            val dialog = AlertDialog.Builder(context)
                .setTitle("$groupName İşlemleri")
                .setItems(optionsList.toTypedArray()) { dlg, which ->
                    if (SystemClock.elapsedRealtime() - openedAt < 450L) {
                        return@setItems
                    }
                    when {
                        which == 0 -> {
                            prefs.edit().putBoolean("group_pinned_${playlistId}_$groupName", !isPinned).apply()
                            Toast.makeText(context, "Ayar kaydedildi. Uygulanması için sayfayı yenileyin.", Toast.LENGTH_SHORT).show()
                            dlg.dismiss()
                        }
                        which == 1 -> {
                            prefs.edit().putBoolean("group_visible_${playlistId}_$groupName", false).apply()
                            Toast.makeText(context, "Grup gizlendi. Ayarlardan geri getirebilirsiniz.", Toast.LENGTH_LONG).show()
                            dlg.dismiss()
                        }
                        hasBulkPrefixOption && which == 2 -> {
                            val editor = prefs.edit()
                            matchingPrefixGroups.forEach { g ->
                                editor.putBoolean("group_visible_${playlistId}_$g", false)
                            }
                            editor.apply()
                            Toast.makeText(
                                context,
                                "'$prefix' ile başlayan ${matchingPrefixGroups.size} grup gizlendi. Sayfayı yenileyin.",
                                Toast.LENGTH_LONG
                            ).show()
                            dlg.dismiss()
                        }
                        else -> dlg.dismiss()
                    }
                }
                .create()

            dialog.setOnKeyListener { _, keyCode, event ->
                if (SystemClock.elapsedRealtime() - openedAt < 450L &&
                    (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                ) {
                    true
                } else {
                    false
                }
            }

            dialog.show()
            true
        }

        // --- SAĞ YÖN TUŞU İLE KANALLARA DİREKT GEÇİŞ ---
        holder.itemView.setOnKeyListener { v, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.repeatCount > 0) return@setOnKeyListener true
                val recyclerViewChannels = v.rootView.findViewById<RecyclerView>(R.id.recyclerViewChannels)
                if (recyclerViewChannels != null) {
                    val firstChild = recyclerViewChannels.layoutManager?.findViewByPosition(0)
                    if (firstChild != null) {
                        firstChild.requestFocus()
                    } else {
                        recyclerViewChannels.requestFocus()
                    }
                }
                return@setOnKeyListener true
            }
            false
        }

        // --- KUMANDA İLE ÜZERİNE GELİNCE YAĞ GİBİ KAYDIRMA (CRASH-FREE + DEBOUNCE) ---
        holder.itemView.setOnFocusChangeListener { _, hasFocus ->
            val boundPosition = holder.bindingAdapterPosition
            if (boundPosition == RecyclerView.NO_POSITION) return@setOnFocusChangeListener

            if (hasFocus) {
                val oldPosition = selectedPosition
                selectedPosition = boundPosition
                applyFocusStyle(holder, true, true)
                if (oldPosition != boundPosition) {
                    restylePositionDirectly(oldPosition)
                }
                focusDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
                focusDebounceRunnable = Runnable {
                    if (selectedPosition == boundPosition && boundPosition in displayGroups.indices) {
                        onGroupFocus(displayGroups[boundPosition])
                    }
                }
                mainHandler.postDelayed(focusDebounceRunnable!!, 140L)
            } else {
                applyFocusStyle(holder, false, selectedPosition == boundPosition)
            }
        }
    }

    override fun getItemCount(): Int = displayGroups.size

    class GroupViewHolder(
        itemView: View,
        val focusedBg: GradientDrawable,
        val selectedBg: GradientDrawable
    ) : RecyclerView.ViewHolder(itemView) {
        val txtGroupName: TextView = itemView.findViewById(R.id.txtGroupName)
    }
}
