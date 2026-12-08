package com.example.proje2

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

object LegalConsentHelper {

    private const val PREF_CONSENT_KEY = "legal_consent_accepted_v1"

    fun isAccepted(context: Context): Boolean {
        return context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .getBoolean(PREF_CONSENT_KEY, false)
    }

    fun showIfNeeded(activity: Activity, onAccepted: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (isAccepted(activity)) {
            onAccepted()
            return
        }

        val prefs = activity.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val isLight = WallpaperThemeManager.isLightThemeActive(activity)
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(activity)
        val strokeW = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        val primaryTxt = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
        val subTxt = if (isLight) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")
        val bgCol = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F5121522")
        val headerBgCol = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#FF121522")

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 34, 44, 34)
            clipChildren = true
            clipToPadding = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(bgCol)
                setStroke(strokeW, focusColor)
            }
        }

        // Üst başlık sabit kalır; kaydırılan metin altından geçerken başlığın üzerine taşmaz
        val headerBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(headerBgCol)
            elevation = 24f
            translationZ = 24f
            setPadding(0, 4, 0, 12)
        }
        headerBox.addView(TextView(activity).apply {
            text = "⚖️ Kullanıcı Sözleşmesi ve Gizlilik Politikası"
            setTextColor(focusColor)
            textSize = 19f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })
        headerBox.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                2
            )
            setBackgroundColor(Color.argb(90, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
        })
        container.addView(headerBox)

        val scrollView = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.48).toInt()
            ).apply { bottomMargin = 20 }
            isVerticalScrollBarEnabled = true
            clipChildren = true
            clipToPadding = true
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            elevation = 0f
            translationZ = 0f
        }

        val sectionsColumn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 8, 8, 12)
            clipChildren = true
            clipToPadding = true
        }

        fun addSectionBlock(sectionTitle: String, sectionText: String, isLast: Boolean = false) {
            val block = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = true
                clipToPadding = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (!isLast) bottomMargin = 16
                }
            }
            block.addView(TextView(activity).apply {
                text = sectionTitle
                setTextColor(focusColor)
                textSize = 14.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, 6)
            })
            block.addView(TextView(activity).apply {
                text = sectionText
                setTextColor(subTxt)
                textSize = 13.5f
                setLineSpacing(4f, 1.15f)
            })
            if (!isLast) {
                block.addView(View(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1
                    ).apply { topMargin = 14 }
                    setBackgroundColor(Color.argb(45, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
                })
            }
            sectionsColumn.addView(block)
        }

        addSectionBlock(
            "Giriş",
            "Mahir IPTV Player uygulamasını kullanmadan önce lütfen aşağıdaki koşulları okuyup onaylayınız."
        )
        addSectionBlock(
            "1. Yalnızca Medya Oynatıcıdır",
            "• Mahir IPTV Player, kullanıcıların kendi sahip oldukları yasal M3U, Xtream Codes veya Stalker Portal oynatma listelerini oynatmaları için geliştirilmiş bir medya oynatıcıdır.\n" +
                    "• Uygulama içerisinde hiçbir canlı TV kanalı, film, dizi veya telif hakkıyla korunan yayın içeriği bulunmaz.\n" +
                    "• Uygulama herhangi bir yayın satışı, abonelik veya içerik sağlayıcılığı yapmaz."
        )
        addSectionBlock(
            "2. Kullanıcı Sorumluluğu",
            "• Uygulamaya eklediğiniz tüm oynatma listelerinin, bağlantılarının ve içeriklerinin yasal sorumluluğu tamamen kullanıcıya aittir.\n" +
                    "• Telif haklarını ihlal eden izinsiz yayınların eklenmesi ve izlenmesi yasaktır."
        )
        addSectionBlock(
            "3. Gizlilik ve Veri Güvenliği",
            "• Eklediğiniz oynatma listeleri, favorileriniz, özel klasörleriniz, izleme geçmişiniz ve tema ayarlarınız yalnızca kendi cihazınızın yerel belleğinde saklanır.\n" +
                    "• Kişisel verileriniz veya panel bilgileriniz hiçbir üçüncü taraf sunucuya gönderilmez, satılmaz veya paylaşılmaz.\n" +
                    "• İsteğe bağlı olarak kullanılan bulut yedekleme (WebDAV) özelliği yalnızca sizin tanımladığınız kendi bulut hesabınızla doğrudan iletişim kurar."
        )
        addSectionBlock(
            "Onay",
            "\"Okudum, Kabul Ediyorum\" butonuna basarak bu şartları ve gizlilik politikasını kabul etmiş sayılırsınız.",
            isLast = true
        )

        scrollView.addView(sectionsColumn)
        container.addView(scrollView)

        val dialog = AlertDialog.Builder(activity)
            .setView(container)
            .setCancelable(false)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnKeyListener { _, keyCode, event ->
            keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN
        }

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
        }

        val btnAccept = TextView(activity).apply {
            text = "✅ Okudum, Kabul Ediyorum"
            textSize = 15f
            setTextColor(primaryTxt)
            gravity = Gravity.CENTER
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f).apply {
                marginEnd = 12
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
        }

        val btnDecline = TextView(activity).apply {
            text = "❌ Reddet ve Çık"
            textSize = 14.5f
            setTextColor(primaryTxt)
            gravity = Gravity.CENTER
            setPadding(20, 20, 20, 20)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.75f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
        }

        ThemeHelper.setupFocusableButton(btnAccept, activity) {
            prefs.edit().putBoolean(PREF_CONSENT_KEY, true).apply()
            dialog.dismiss()
            onAccepted()
        }

        ThemeHelper.setupFocusableButton(btnDecline, activity) {
            dialog.dismiss()
            activity.finishAffinity()
        }

        btnRow.addView(btnAccept)
        btnRow.addView(btnDecline)
        container.addView(btnRow)

        dialog.show()
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.84).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        btnAccept.post { btnAccept.requestFocus() }
    }
}
