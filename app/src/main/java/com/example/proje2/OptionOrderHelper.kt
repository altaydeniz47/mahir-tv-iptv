package com.example.proje2

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Panel / Grup / Kanal işlemleri pencerelerindeki ayarların (seçeneklerin) sırasını
 * kullanıcının değiştirebilmesi için ortak yardımcı.
 *
 * Kullanım:
 *  1) Seçenekleri oluşturduktan sonra applyOrder(...) ile kayıtlı sıraya göre diz.
 *  2) Pencerenin en üstüne "↕️ Ayarları Sırala" butonu koy, tıklanınca showOrderPopup(...) çağır.
 */
object OptionOrderHelper {

    private const val GUARD_MS = 650L

    /** Başlıktan sabit bir anahtar üretir ('…' içindeki değişken kısımlar yıldıza çevrilir). */
    fun keyOf(title: String): String =
        title.replace(Regex("'[^']*'"), "'*'").replace(",", " ").trim()

    /** Seçenekleri kullanıcının kaydettiği sıraya göre dizer. Kayıt yoksa olduğu gibi döner. */
    fun <T> applyOrder(context: Context, prefKey: String, options: List<T>, titleOf: (T) -> String): List<T> {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val saved = prefs.getString(prefKey, "") ?: ""
        if (saved.isBlank()) return options

        val savedKeys = saved.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val byKey = LinkedHashMap<String, T>()
        options.forEach { byKey.putIfAbsent(keyOf(titleOf(it)), it) }

        val sorted = mutableListOf<T>()
        savedKeys.forEach { k -> byKey.remove(k)?.let { sorted.add(it) } }
        sorted.addAll(byKey.values) // kayıtta olmayan (yeni) seçenekler sona eklenir
        return sorted
    }

    fun showOrderPopup(
        context: Context,
        anchorView: View,
        titleText: String,
        prefKey: String,
        currentTitles: List<String>,
        onSaved: () -> Unit
    ) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        val openedAt = SystemClock.elapsedRealtime()

        val orderList = currentTitles.toMutableList()
        var selectedPos = 0

        val dm = context.resources.displayMetrics
        val popupWidth = minOf(1140, (dm.widthPixels * 0.94f).toInt())
        val listHeight = minOf(600, (dm.heightPixels * 0.55f).toInt())

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(40, 32, 40, 32)
            clipChildren = false
            clipToPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(Color.parseColor("#FF141926"))
                setStroke(3, Color.parseColor("#FF64748B"))
            }
        }

        val leftCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.5f).apply { marginEnd = 24 }
        }
        leftCol.addView(TextView(context).apply {
            text = titleText
            setTextColor(focusColor)
            textSize = 16.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(8, 0, 8, 14)
        })

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, listHeight)
            clipChildren = false
            clipToPadding = false
        }
        val listLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(10, 6, 10, 6)
        }
        scroll.addView(listLayout)
        leftCol.addView(scroll)

        val rightCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(12, 0, 12, 0)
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
            prefs.edit().putString(prefKey, orderList.joinToString(",") { keyOf(it) }).apply()
        }

        fun updateRowVisuals() {
            rowViews.forEachIndexed { idx, tv ->
                val isFocused = tv.hasFocus()
                val isSelected = idx == selectedPos
                val r = Color.red(focusColor); val g = Color.green(focusColor); val b = Color.blue(focusColor)
                when {
                    isFocused -> {
                        tv.background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(Color.argb(160, r, g, b), Color.argb(40, r, g, b))
                        ).apply { cornerRadius = 14f; setStroke(4, Color.WHITE) }
                        tv.setTextColor(Color.WHITE)
                        tv.setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    isSelected -> {
                        tv.background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(Color.argb(75, r, g, b), Color.argb(20, r, g, b))
                        ).apply { cornerRadius = 14f; setStroke(3, focusColor) }
                        tv.setTextColor(Color.WHITE)
                        tv.setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    else -> {
                        tv.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 14f
                            setColor(Color.parseColor("#181B29"))
                            setStroke(2, Color.argb(70, r, g, b))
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
            orderList.forEachIndexed { idx, title ->
                val shortTitle = title.substringBefore(":").trim()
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
                    if (event.action == KeyEvent.ACTION_DOWN &&
                        (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                    ) {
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
            ThemeHelper.setupFocusableButton(btn, context) {
                if (SystemClock.elapsedRealtime() - openedAt < GUARD_MS) return@setupFocusableButton
                onClick()
            }
            rightCol.addView(btn)
        }

        addActionBtn("⏫ En Üste Al") {
            if (selectedPos > 0) {
                val item = orderList.removeAt(selectedPos)
                orderList.add(0, item)
                selectedPos = 0
                saveOrder()
                renderRows(false)
            }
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
            prefs.edit().remove(prefKey).apply()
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

        orderPopup = PopupWindow(root, popupWidth, LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = 36f
            isOutsideTouchable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            showAtLocation(anchorView, Gravity.CENTER, 0, 0)
        }
    }

    /** Pencerelerin en üstüne konan "↕️ Ayarları Sırala" butonu (üç pencerede aynı görünüm). */
    fun createReorderButton(context: Context, onClick: () -> Unit): TextView {
        val openedAt = SystemClock.elapsedRealtime()
        val btn = TextView(context).apply {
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
                topMargin = 4
                bottomMargin = 14
            }
        }
        ThemeHelper.setupFocusableButton(btn, context) {
            if (SystemClock.elapsedRealtime() - openedAt < GUARD_MS) return@setupFocusableButton
            onClick()
        }
        return btn
    }
}