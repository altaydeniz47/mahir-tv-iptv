package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

object ThemeHelper {

    fun getThemeColor(context: Context): Int {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val colorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        return try { Color.parseColor(colorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }
    }

    fun applyDialogBackground(view: View, context: Context) {
        val focusColor = getThemeColor(context)
        val bgShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(Color.parseColor("#151520"))
            setStroke(4, focusColor)
        }
        view.background = bgShape
    }

    fun setupEditText(editText: EditText, context: Context) {
        val focusColor = getThemeColor(context)
        editText.setTextColor(Color.WHITE)
        editText.setHintTextColor(Color.GRAY)

        fun updateStyle(hasFocus: Boolean) {
            val bgShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                if (hasFocus) {
                    setColor(Color.parseColor("#1E1E2F"))
                    setStroke(4, focusColor)
                } else {
                    setColor(Color.parseColor("#101018"))
                    setStroke(2, Color.DKGRAY)
                }
            }
            editText.background = bgShape
        }

        updateStyle(false)
        editText.setOnFocusChangeListener { _, hasFocus -> updateStyle(hasFocus) }
    }

    fun setupFocusableButton(btn: TextView, context: Context, onClick: () -> Unit) {
        val focusColor = getThemeColor(context)

        fun updateStyle(isHighlighted: Boolean) {
            if (isHighlighted) {
                val startColor = Color.argb(120, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                val endColor = Color.argb(10, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                val bgShape = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(startColor, endColor)).apply {
                    cornerRadius = 16f
                    setStroke(3, focusColor)
                }
                btn.background = bgShape
                btn.setTextColor(Color.WHITE)
                btn.setTypeface(null, android.graphics.Typeface.BOLD)
                btn.setShadowLayer(5f, 0f, 0f, Color.BLACK)
                btn.animate().scaleX(1.05f).scaleY(1.05f).setDuration(150).start()
            } else {
                val bgShape = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f
                    setColor(Color.parseColor("#252535"))
                    setStroke(0, Color.TRANSPARENT)
                }
                btn.background = bgShape
                btn.setTextColor(Color.parseColor("#EAEAEA"))
                btn.setTypeface(null, android.graphics.Typeface.NORMAL)
                btn.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                btn.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start()
            }
        }

        updateStyle(false)
        btn.isFocusable = true
        btn.isClickable = true
        btn.isFocusableInTouchMode = false

        btn.setOnFocusChangeListener { _, hasFocus -> updateStyle(hasFocus) }
        btn.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> updateStyle(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> updateStyle(btn.hasFocus())
            }
            false
        }
        btn.setOnClickListener { onClick() }
        btn.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                onClick()
                true
            } else false
        }
    }

    // 🌟 YENİ: ORTAK GİRİŞ (INPUT) DİYALOG ÜRETİCİSİ (Yeniden Adlandır, Şifre Gir vs.)
    fun showThemedInputDialog(context: Context, title: String, hint: String, prefill: String = "", isPassword: Boolean = false, onConfirm: (String) -> Unit) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        applyDialogBackground(container, context)

        val txtTitle = TextView(context).apply {
            text = title
            setTextColor(getThemeColor(context))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 32)
        }
        container.addView(txtTitle)

        val inputEdit = EditText(context).apply {
            this.hint = hint
            setText(prefill)
            if (isPassword) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(32, 24, 32, 24)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 32 }
        }
        setupEditText(inputEdit, context)
        container.addView(inputEdit)

        val btnLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }

        val btnCancel = TextView(context).apply {
            text = "İptal"
            textSize = 15f
            setPadding(40, 20, 40, 20)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = 16 }
        }
        setupFocusableButton(btnCancel, context) { dialog.dismiss() }
        btnLayout.addView(btnCancel)

        val btnOk = TextView(context).apply {
            text = "Onayla"
            textSize = 15f
            setPadding(40, 20, 40, 20)
        }
        setupFocusableButton(btnOk, context) {
            onConfirm(inputEdit.text.toString().trim())
            dialog.dismiss()
        }
        btnLayout.addView(btnOk)

        container.addView(btnLayout)
        dialog.setContentView(container)

        val width = if (context.resources.displayMetrics.widthPixels > 1000) 800 else (context.resources.displayMetrics.widthPixels * 0.85).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    // 🌟 YENİ: ORTAK ONAY / BİLGİ DİYALOG ÜRETİCİSİ (Paneli Sil, Emin misin? vs.)
    fun showThemedConfirmDialog(context: Context, title: String, message: String, confirmText: String = "Evet", isDangerous: Boolean = false, onConfirm: (() -> Unit)? = null) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        applyDialogBackground(container, context)

        val txtTitle = TextView(context).apply {
            text = title
            setTextColor(if (isDangerous) Color.parseColor("#FF5252") else getThemeColor(context))
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 24)
        }
        container.addView(txtTitle)

        val txtMessage = TextView(context).apply {
            text = message
            setTextColor(Color.parseColor("#EAEAEA"))
            textSize = 15f
            setPadding(0, 0, 0, 32)
        }
        container.addView(txtMessage)

        val btnLayout = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }

        if (onConfirm != null) {
            val btnCancel = TextView(context).apply { text = "İptal"; setPadding(40, 20, 40, 20); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = 16 } }
            setupFocusableButton(btnCancel, context) { dialog.dismiss() }
            btnLayout.addView(btnCancel)
        }

        val btnOk = TextView(context).apply { text = confirmText; setPadding(40, 20, 40, 20) }
        setupFocusableButton(btnOk, context) {
            onConfirm?.invoke()
            dialog.dismiss()
        }
        btnLayout.addView(btnOk)

        container.addView(btnLayout)
        dialog.setContentView(container)

        val width = if (context.resources.displayMetrics.widthPixels > 1000) 800 else (context.resources.displayMetrics.widthPixels * 0.85).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }
}