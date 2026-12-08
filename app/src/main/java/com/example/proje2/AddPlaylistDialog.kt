package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class AddPlaylistDialog(
    context: Context,
    private val isFirstRunSetup: Boolean = false,
    private val onPlaylistAdded: () -> Unit
) : Dialog(context) {

    companion object {
        // Kullanıcı sayfadan çıksa bile ekleme işleminin arka planda devam etmesi için uygulama çapında scope
        private val backgroundImportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(R.layout.dialog_add_playlist)

        val dm = context.resources.displayMetrics
        val isCompactOrPortrait = dm.heightPixels > dm.widthPixels || (dm.widthPixels / dm.density) < 620f
        val widthRatio = if (isCompactOrPortrait) 0.94f else 0.84f
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window?.setLayout(
            (dm.widthPixels * widthRatio).toInt(),
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        if (isFirstRunSetup) {
            setCanceledOnTouchOutside(false)
        }

        val focusColor = ThemeHelper.getThemeColor(context)
        val rootLayout = findViewById<View>(android.R.id.content)
        if (rootLayout != null) {
            ThemeHelper.applyDialogBackground(rootLayout, context)
            applyDarkThemeFixToDialog(rootLayout, focusColor)
        }

        val txtDialogTitle = findViewById<TextView>(R.id.txtAddPlaylistTitle)
        val txtDialogSubtitle = findViewById<TextView>(R.id.txtAddPlaylistSubtitle)
        val layoutContentSplit = findViewById<LinearLayout>(R.id.layoutContentSplit)
        val layoutInfoPanel = findViewById<LinearLayout>(R.id.layoutInfoPanel)
        val layoutFormPanel = findViewById<LinearLayout>(R.id.layoutFormPanel)
        val txtInfoPanelTitle = findViewById<TextView>(R.id.txtInfoPanelTitle)
        val txtTabGuide = findViewById<TextView>(R.id.txtTabGuide)
        val txtLegalDisclaimer = findViewById<TextView>(R.id.txtLegalDisclaimer)

        if (isCompactOrPortrait && layoutContentSplit != null && layoutInfoPanel != null && layoutFormPanel != null) {
            layoutContentSplit.orientation = LinearLayout.VERTICAL
            // Mobilde form alanları üstte, bilgilendirme kutusu altında olsun ki kullanıcı doğrudan yazabilsin
            layoutContentSplit.removeView(layoutInfoPanel)
            layoutContentSplit.removeView(layoutFormPanel)
            layoutFormPanel.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dm.density).toInt() }
            layoutInfoPanel.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            layoutContentSplit.addView(layoutFormPanel)
            layoutContentSplit.addView(layoutInfoPanel)
        }

        if (isFirstRunSetup) {
            txtDialogTitle?.text = "Hoş Geldiniz • İlk Kaynağınızı Ekleyin"
            txtDialogSubtitle?.text = "Uygulamayı kullanabilmek için önce kendi oynatma listenizi (M3U, Xtream veya Stalker) eklemelisiniz."
            txtInfoPanelTitle?.text = "🛡️ Hoş Geldiniz & Gizlilik Bildirimi"
        }
        txtLegalDisclaimer?.text =
            "Mahir IPTV Player yalnızca gelişmiş bir medya oynatıcıdır. Uygulama içerisinde hiçbir hazır kanal, film, dizi veya yasa dışı yayın kaynağı bulunmaz. Yalnızca kendi yasal yayın sağlayıcınızdan edindiğiniz oynatma listelerini ekleyerek izleyebilirsiniz. Gizlilik politikamız gereği panel bilgileriniz yalnızca cihazınızda güvenle saklanır ve üçüncü taraflarla paylaşılmaz."

        layoutInfoPanel?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f
            setColor(Color.parseColor("#D9161A29"))
            setStroke(2, Color.argb(120, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
        }
        txtInfoPanelTitle?.setTextColor(focusColor)
        txtTabGuide?.setTextColor(Color.parseColor("#E6EAF2"))
        txtLegalDisclaimer?.setTextColor(Color.parseColor("#9BA6BA"))

        val btnTabM3u = findViewById<TextView>(R.id.btnTabM3u)
        val btnTabXtream = findViewById<TextView>(R.id.btnTabXtream)
        val btnTabStalker = findViewById<TextView>(R.id.btnTabStalker)

        val layoutM3uFields = findViewById<LinearLayout>(R.id.layoutM3uFields)
        val layoutXtreamFields = findViewById<LinearLayout>(R.id.layoutXtreamFields)
        val layoutStalkerFields = findViewById<LinearLayout>(R.id.layoutStalkerFields)

        val inputUrl = findViewById<EditText>(R.id.inputPlaylistUrl)
        val inputName = findViewById<EditText>(R.id.inputPlaylistName)
        val inputXtreamUrl = findViewById<EditText>(R.id.inputXtreamUrl)
        val inputXtreamUser = findViewById<EditText>(R.id.inputXtreamUser)
        val inputXtreamPass = findViewById<EditText>(R.id.inputXtreamPass)
        val inputStalkerUrl = findViewById<EditText>(R.id.inputStalkerUrl)
        val inputStalkerMac = findViewById<EditText>(R.id.inputStalkerMac)

        val btnCancel = findViewById<TextView>(R.id.btnCancel)
        val btnAdd = findViewById<TextView>(R.id.btnAddPlaylist)
        if (isFirstRunSetup) {
            btnCancel?.text = "SONRA EKLE"
        }

        listOf(inputUrl, inputName, inputXtreamUrl, inputXtreamUser, inputXtreamPass, inputStalkerUrl, inputStalkerMac).forEach { editText ->
            if (editText != null) {
                try {
                    ThemeHelper.setupEditText(editText, context)
                } catch (_: Exception) {}
                applyDarkInputStyle(editText, focusColor, hasFocus = editText.hasFocus())
                editText.setOnFocusChangeListener { v, hasFocus ->
                    applyDarkInputStyle(v as EditText, ThemeHelper.getThemeColor(context), hasFocus = hasFocus)
                }
            }
        }

        var activeTab = "M3U"

        fun applyTabButtonStyle(tabBtn: TextView?, isActive: Boolean, accent: Int) {
            tabBtn ?: return
            tabBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(
                    if (isActive) Color.argb(80, Color.red(accent), Color.green(accent), Color.blue(accent))
                    else Color.parseColor("#181C2C")
                )
                setStroke(if (isActive) 2 else 1, if (isActive) accent else Color.parseColor("#353C54"))
            }
            tabBtn.setTextColor(if (isActive) Color.WHITE else Color.parseColor("#D5D9E2"))
            tabBtn.setTypeface(null, if (isActive) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }

        fun switchTab(selectedTab: String) {
            activeTab = selectedTab
            layoutM3uFields?.visibility = View.GONE
            layoutXtreamFields?.visibility = View.GONE
            layoutStalkerFields?.visibility = View.GONE

            val currentFocusColor = ThemeHelper.getThemeColor(context)
            applyTabButtonStyle(btnTabM3u, selectedTab == "M3U", currentFocusColor)
            applyTabButtonStyle(btnTabXtream, selectedTab == "XTREAM", currentFocusColor)
            applyTabButtonStyle(btnTabStalker, selectedTab == "STALKER", currentFocusColor)

            when (selectedTab) {
                "M3U" -> {
                    layoutM3uFields?.visibility = View.VISIBLE
                    btnTabM3u?.setTextColor(currentFocusColor)
                    txtTabGuide?.text = "M3U veya M3U8 oynatma listesi bağlantınızı girin."
                }
                "XTREAM" -> {
                    layoutXtreamFields?.visibility = View.VISIBLE
                    btnTabXtream?.setTextColor(currentFocusColor)
                    txtTabGuide?.text = "Xtream sunucu adresini (URL), kullanıcı adı ve şifre bilgilerinizi girin."
                }
                "STALKER" -> {
                    layoutStalkerFields?.visibility = View.VISIBLE
                    btnTabStalker?.setTextColor(currentFocusColor)
                    txtTabGuide?.text = "Stalker Portal URL adresini ve 00:1A:79:XX:XX:XX formatındaki MAC adresini girin."
                }
            }
        }

        switchTab("M3U")

        ThemeHelper.setupFocusableButton(btnTabM3u, context) { switchTab("M3U") }
        ThemeHelper.setupFocusableButton(btnTabXtream, context) { switchTab("XTREAM") }
        ThemeHelper.setupFocusableButton(btnTabStalker, context) { switchTab("STALKER") }

        btnCancel?.let { applyDarkActionButtonStyle(it, focusColor, isCancel = true) }
        ThemeHelper.setupFocusableButton(btnCancel, context) {
            applyDarkActionButtonStyle(btnCancel, ThemeHelper.getThemeColor(context), isCancel = true)
            if (isFirstRunSetup) {
                Toast.makeText(context, "İzlemeye başlamak için dilediğiniz zaman '➕ Panel Ekle' butonundan kaynak ekleyebilirsiniz.", Toast.LENGTH_LONG).show()
            }
            dismiss()
        }
        btnCancel?.setOnFocusChangeListener { v, hasFocus ->
            applyDarkActionButtonStyle(v as TextView, ThemeHelper.getThemeColor(context), isCancel = true, isFocused = hasFocus)
        }

        btnAdd?.let { applyDarkActionButtonStyle(it, focusColor, isCancel = false) }
        ThemeHelper.setupFocusableButton(btnAdd, context) {
            val typedName = inputName?.text.toString().trim()
            val urlOrCredential = when (activeTab) {
                "M3U" -> inputUrl?.text.toString().trim()
                "XTREAM" -> {
                    val rawServer = inputXtreamUrl?.text.toString().trim()
                    val user = inputXtreamUser?.text.toString().trim()
                    val pass = inputXtreamPass?.text.toString().trim()
                    if (rawServer.isEmpty() || (!rawServer.startsWith("http://", ignoreCase = true) && !rawServer.startsWith("https://", ignoreCase = true))) {
                        Toast.makeText(context, "Lütfen geçerli bir Xtream sunucu linki (http:// veya https://) girin!", Toast.LENGTH_SHORT).show()
                        return@setupFocusableButton
                    }
                    if (user.isEmpty() || pass.isEmpty()) {
                        Toast.makeText(context, "Lütfen kullanıcı adı ve şifreyi girin!", Toast.LENGTH_SHORT).show()
                        return@setupFocusableButton
                    }
                    val cleanServer = rawServer
                        .substringBefore("?")
                        .trimEnd('/')
                        .removeSuffix("/player_api.php")
                        .removeSuffix("/get.php")
                        .trimEnd('/')
                    "$cleanServer/get.php?username=${Uri.encode(user)}&password=${Uri.encode(pass)}&type=m3u_plus&output=ts"
                }
                "STALKER" -> {
                    val portalUrl = inputStalkerUrl?.text.toString().trim()
                    val mac = normalizeMacAddress(inputStalkerMac?.text.toString().trim() ?: "")
                    if (portalUrl.isEmpty() || (!portalUrl.startsWith("http://") && !portalUrl.startsWith("https://"))) {
                        Toast.makeText(context, "Lütfen geçerli bir Stalker Portal URL adresi girin!", Toast.LENGTH_SHORT).show()
                        return@setupFocusableButton
                    }
                    if (mac.isEmpty()) {
                        Toast.makeText(context, "Lütfen MAC adresini girin!", Toast.LENGTH_SHORT).show()
                        return@setupFocusableButton
                    }
                    "stalker://$mac|$portalUrl"
                }
                else -> inputUrl?.text.toString().trim()
            }

            if (activeTab == "M3U" && (urlOrCredential.isNullOrEmpty() || (!urlOrCredential.startsWith("http://") && !urlOrCredential.startsWith("https://")))) {
                Toast.makeText(context, "Lütfen geçerli bir M3U URL adresi girin!", Toast.LENGTH_SHORT).show()
                return@setupFocusableButton
            }

            val finalPlaylistName = if (typedName.isNotEmpty()) {
                typedName
            } else {
                when (activeTab) {
                    "XTREAM" -> {
                        val sUrl = inputXtreamUrl?.text.toString().trim()
                        try {
                            Uri.parse(sUrl).host ?: "Xtream Panel"
                        } catch (_: Exception) {
                            "Xtream Panel"
                        }
                    }
                    "STALKER" -> {
                        val pUrl = inputStalkerUrl?.text.toString().trim()
                        try {
                            Uri.parse(pUrl).host ?: "Stalker Portal"
                        } catch (_: Exception) {
                            "Stalker Portal"
                        }
                    }
                    else -> {
                        try {
                            val uri = Uri.parse(urlOrCredential)
                            uri.host ?: "M3U Oynatma Listesi"
                        } catch (e: Exception) {
                            "M3U Oynatma Listesi"
                        }
                    }
                }
            }

            if (activeTab == "M3U" && isCompatibleWithXtreamApi(urlOrCredential)) {
                showXtreamCompatibilityDialog(
                    rawUrl = urlOrCredential,
                    playlistName = finalPlaylistName,
                    onChooseXtream = { normalizedXtreamUrl ->
                        startImportProcess(
                            sourceTab = activeTab,
                            resolvedType = "XTREAM",
                            targetUrl = normalizedXtreamUrl,
                            finalPlaylistName = finalPlaylistName
                        )
                    },
                    onChooseM3u = {
                        startImportProcess(
                            sourceTab = activeTab,
                            resolvedType = "M3U",
                            targetUrl = urlOrCredential,
                            finalPlaylistName = finalPlaylistName
                        )
                    }
                )
            } else {
                startImportProcess(
                    sourceTab = activeTab,
                    resolvedType = activeTab,
                    targetUrl = urlOrCredential,
                    finalPlaylistName = finalPlaylistName
                )
            }
        }
        btnAdd?.setOnFocusChangeListener { v, hasFocus ->
            applyDarkActionButtonStyle(v as TextView, ThemeHelper.getThemeColor(context), isCancel = false, isFocused = hasFocus)
        }

        // 📱 QR Kod ile Telefondan Panel Ekleme Butonu (Alt sabit çubuğun sol köşesinde her zaman görünür)
        val btnQrAdd = findViewById<TextView>(R.id.btnQrAddPlaylist)
        if (btnQrAdd != null) {
            btnQrAdd.text = if (isCompactOrPortrait) "📱 QR ile Ekle" else "📱 QR ile Telefondan Ekle"
            applyDarkActionButtonStyle(btnQrAdd, focusColor, isCancel = false, isFocused = false)
            btnQrAdd.setOnFocusChangeListener { v, hasFocus ->
                applyDarkActionButtonStyle(v as TextView, ThemeHelper.getThemeColor(context), isCancel = false, isFocused = hasFocus)
            }
            ThemeHelper.setupFocusableButton(btnQrAdd, context) {
                QrRemoteHelper.showQrPanelDialog(context) { sub ->
                    val targetTab = when (sub.tab.uppercase(Locale.US)) {
                        "XTREAM" -> "XTREAM"
                        "STALKER" -> "STALKER"
                        else -> "M3U"
                    }
                    switchTab(targetTab)
                    if (sub.name.isNotBlank()) inputName?.setText(sub.name)
                    when (targetTab) {
                        "M3U" -> inputUrl?.setText(sub.url)
                        "XTREAM" -> {
                            if (sub.url.isNotBlank()) inputXtreamUrl?.setText(sub.url)
                            inputXtreamUser?.setText(sub.username)
                            inputXtreamPass?.setText(sub.password)
                        }
                        "STALKER" -> {
                            inputStalkerUrl?.setText(sub.url)
                            inputStalkerMac?.setText(sub.mac)
                        }
                    }
                    Toast.makeText(context, "📱 Bilgiler telefondan alındı, ekleniyor...", Toast.LENGTH_SHORT).show()
                    btnAdd?.performClick()
                }
            }
        }
    }

    private fun normalizeMacAddress(rawMac: String): String {
        val hexOnly = rawMac.replace(Regex("[^0-9a-fA-F]"), "").uppercase(Locale.US)
        if (hexOnly.length != 12) return rawMac.uppercase(Locale.US)
        return hexOnly.chunked(2).joinToString(":")
    }

    private fun applyDarkInputStyle(editText: EditText, focusColor: Int, hasFocus: Boolean) {
        editText.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f
            setColor(if (hasFocus) Color.parseColor("#1F253A") else Color.parseColor("#171B2B"))
            setStroke(if (hasFocus) 3 else 1, if (hasFocus) focusColor else Color.parseColor("#353C54"))
        }
        editText.setTextColor(Color.WHITE)
        editText.setHintTextColor(Color.parseColor("#7F8A9E"))
    }

    private fun applyDarkThemeFixToDialog(view: View, focusColor: Int) {
        if (view is TextView && view !is EditText) {
            val currentColor = view.currentTextColor
            val red = Color.red(currentColor)
            val green = Color.green(currentColor)
            val blue = Color.blue(currentColor)
            if (blue > red + 50 && blue > green + 30) {
                view.setTextColor(Color.parseColor("#EAEAEA"))
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                applyDarkThemeFixToDialog(view.getChildAt(i), focusColor)
            }
        }
    }

    private fun applyDarkActionButtonStyle(btn: TextView, focusColor: Int, isCancel: Boolean, isFocused: Boolean = false) {
        val strokeCol = if (isFocused) focusColor else Color.parseColor("#44485E")
        val bgCol = if (isFocused) {
            Color.argb(95, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
        } else if (isCancel) {
            Color.parseColor("#181924")
        } else {
            Color.parseColor("#1D2233")
        }

        btn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f
            setColor(bgCol)
            setStroke(if (isFocused) 3 else 2, strokeCol)
        }
        btn.setTextColor(if (isFocused) Color.WHITE else if (isCancel) Color.parseColor("#D5D9E2") else focusColor)
    }

    private fun isCompatibleWithXtreamApi(url: String): Boolean {
        val hasQueryCreds = url.contains("username=", ignoreCase = true) && url.contains("password=", ignoreCase = true)
        val isGetPhp = url.contains("get.php", ignoreCase = true) || url.contains("player_api.php", ignoreCase = true)
        val urlWithoutQuery = url.substringBefore("?")
        val hasPathCreds = urlWithoutQuery.matches(Regex(".*\\.(ts|mp4|mkv|avi|m3u8)$", RegexOption.IGNORE_CASE)) &&
                urlWithoutQuery.split("/").filter { it.isNotBlank() }.size >= 4
        return hasQueryCreds || isGetPhp || hasPathCreds
    }

    private fun normalizeToXtreamUrl(rawUrl: String): String {
        val urlWithoutQuery = rawUrl.substringBefore("?")
        if (urlWithoutQuery.matches(Regex(".*\\.(ts|mp4|mkv|avi|m3u8)$", RegexOption.IGNORE_CASE)) && !rawUrl.contains("get.php", ignoreCase = true)) {
            val parts = urlWithoutQuery.split("/")
            if (parts.size >= 5) {
                val pass = parts[parts.size - 2]
                val user = parts[parts.size - 3]
                val searchStr = "/$user/$pass/"
                val baseUrlEndIndex = rawUrl.indexOf(searchStr)
                if (baseUrlEndIndex != -1) {
                    val baseUrl = rawUrl.substring(0, baseUrlEndIndex)
                    return "$baseUrl/get.php?username=$user&password=$pass&type=m3u_plus&output=ts"
                }
            }
        }
        return rawUrl
    }

    private fun showXtreamCompatibilityDialog(
        rawUrl: String,
        playlistName: String,
        onChooseXtream: (String) -> Unit,
        onChooseM3u: () -> Unit
    ) {
        val focusColor = ThemeHelper.getThemeColor(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 32, 36, 32)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f
                setColor(Color.parseColor("#F511121C"))
                setStroke(3, focusColor)
            }
        }

        container.addView(TextView(context).apply {
            text = "⚡ Xtream API Formatı Algılandı"
            textSize = 18f
            setTextColor(focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 14)
        })

        container.addView(TextView(context).apply {
            text = "Girdiğiniz M3U bağlantısı Xtream API yapısına da uygundur. İsterseniz doğrudan Xtream API olarak ekleyebilir veya M3U listesi olarak sürdürebilirsiniz."
            textSize = 14f
            setTextColor(Color.parseColor("#E6EAF2"))
            setPadding(0, 0, 0, 24)
        })

        val dialog = AlertDialog.Builder(context).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnXtream = TextView(context).apply {
            text = "⚡ Xtream API Olarak Ekle (Önerilen)"
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
        }
        applyDarkActionButtonStyle(btnXtream, focusColor, isCancel = false, isFocused = true)
        ThemeHelper.setupFocusableButton(btnXtream, context) {
            dialog.dismiss()
            onChooseXtream(normalizeToXtreamUrl(rawUrl))
        }
        container.addView(btnXtream)

        val btnM3u = TextView(context).apply {
            text = "📄 M3U Bağlantısı Olarak Ekle"
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
        }
        applyDarkActionButtonStyle(btnM3u, focusColor, isCancel = true, isFocused = false)
        ThemeHelper.setupFocusableButton(btnM3u, context) {
            dialog.dismiss()
            onChooseM3u()
        }
        container.addView(btnM3u)

        val btnCancelDialog = TextView(context).apply {
            text = "İptal"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(20, 18, 20, 18)
        }
        applyDarkActionButtonStyle(btnCancelDialog, focusColor, isCancel = true, isFocused = false)
        ThemeHelper.setupFocusableButton(btnCancelDialog, context) {
            dialog.dismiss()
        }
        container.addView(btnCancelDialog)

        dialog.show()
        btnXtream.post { btnXtream.requestFocus() }
    }

    private fun startImportProcess(
        sourceTab: String,
        resolvedType: String,
        targetUrl: String,
        finalPlaylistName: String
    ) {
        val appContext = context.applicationContext
        val focusColor = ThemeHelper.getThemeColor(context)

        val progressDialog = Dialog(context)
        progressDialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        progressDialog.setContentView(R.layout.dialog_progress_modern)
        progressDialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        progressDialog.window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.85).toInt(),
            LinearLayout.LayoutParams.WRAP_CONTENT
        )

        val progressRoot = progressDialog.findViewById<View>(android.R.id.content)
        if (progressRoot != null) {
            ThemeHelper.applyDialogBackground(progressRoot, context)
            applyDarkThemeFixToDialog(progressRoot, focusColor)
        }

        // Kullanıcı geri tuşuna basıp veya butona tıklayıp arka planda devam ettirebilir
        progressDialog.setCancelable(true)
        progressDialog.setCanceledOnTouchOutside(false)

        val txtStatus = progressDialog.findViewById<TextView>(R.id.txtProgressStatus)
        val progressBar = progressDialog.findViewById<ProgressBar>(R.id.progressBarUpdate)
        val txtPercent = progressDialog.findViewById<TextView>(R.id.txtUpdatePercent)

        val txtCountLive = progressDialog.findViewById<TextView>(R.id.txtCountLive)
        val txtCountMovie = progressDialog.findViewById<TextView>(R.id.txtCountMovie)
        val txtCountSeries = progressDialog.findViewById<TextView>(R.id.txtCountSeries)

        // Mevcut XML'i bozmadan dinamik "Arka Planda Devam Et" butonu ekle
        val contentRoot = (progressDialog.findViewById<ViewGroup>(android.R.id.content))?.getChildAt(0) as? LinearLayout
        if (contentRoot != null) {
            val btnBackground = TextView(context).apply {
                text = "⏳ Arka Planda Devam Et (Sayfadan Çıkabilirsiniz)"
                textSize = 13.5f
                gravity = Gravity.CENTER
                setPadding(24, 16, 24, 16)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 18 }
            }
            applyDarkActionButtonStyle(btnBackground, focusColor, isCancel = false, isFocused = false)
            btnBackground.setOnFocusChangeListener { v, hasFocus ->
                applyDarkActionButtonStyle(v as TextView, focusColor, isCancel = false, isFocused = hasFocus)
            }
            ThemeHelper.setupFocusableButton(btnBackground, context) {
                try { progressDialog.dismiss() } catch (_: Exception) {}
                try { dismiss() } catch (_: Exception) {}
                Toast.makeText(appContext, "🔄 '$finalPlaylistName' arka planda eklenmeye devam ediyor...", Toast.LENGTH_SHORT).show()
            }
            contentRoot.addView(btnBackground)
        }

        progressDialog.setOnCancelListener {
            try { dismiss() } catch (_: Exception) {}
            Toast.makeText(appContext, "🔄 '$finalPlaylistName' arka planda eklenmeye devam ediyor...", Toast.LENGTH_SHORT).show()
        }

        progressDialog.show()

        // Ana sayfadaki saatin yanındaki durum çubuğunu aktifleştir
        DashboardActivity.setBackgroundSyncState(true, "Ekleniyor: $finalPlaylistName (%10)")

        backgroundImportScope.launch {
            try {
                withContext(Dispatchers.Main) {
                    if (progressDialog.isShowing) {
                        txtStatus?.text = "Sunucuyla bağlantı kuruluyor..."
                        progressBar?.progress = 10
                        txtPercent?.text = "%10"
                    }
                }

                val dbHelper = DatabaseHelper.getInstance(appContext)
                val processedChannels = mutableListOf<Channel>()
                var stalkerStatusNote = ""
                var xtreamAccountStatus = ""
                var xtreamExpDate = ""

                if ((sourceTab == "M3U" || sourceTab == "XTREAM" || sourceTab == "STALKER") && targetUrl.isNotEmpty()) {
                    try {
                        if (resolvedType == "STALKER") {
                            DashboardActivity.setBackgroundSyncState(true, "Stalker çekiliyor (%35)...")
                            withContext(Dispatchers.Main) {
                                if (progressDialog.isShowing) {
                                    txtStatus?.text = "Stalker portal içerikleri paralel çekiliyor..."
                                    progressBar?.progress = 35
                                    txtPercent?.text = "%35"
                                }
                            }

                            val stalkerClient = StalkerApiClient()
                            val stalkerChannels = stalkerClient.fetchChannelsWithCategories(
                                rawUrlOrCredential = targetUrl,
                                playlistId = 0L
                            ) { pct, liveTotal ->
                                DashboardActivity.setBackgroundSyncState(true, "Stalker ekleniyor (%$pct)...")
                                CoroutineScope(Dispatchers.Main).launch {
                                    if (progressDialog.isShowing) {
                                        txtStatus?.text = "Stalker kategorileri ve içerikleri alınıyor..."
                                        progressBar?.progress = pct
                                        txtPercent?.text = "%$pct"
                                        txtCountLive?.text = liveTotal.toString()
                                    }
                                }
                            }
                            processedChannels.addAll(stalkerChannels)
                            stalkerStatusNote = stalkerClient.lastError
                        } else if (resolvedType == "XTREAM") {
                            DashboardActivity.setBackgroundSyncState(true, "Xtream indiriliyor (%40)...")
                            withContext(Dispatchers.Main) {
                                if (progressDialog.isShowing) {
                                    txtStatus?.text = "Xtream API içerikleri paralel indiriliyor..."
                                    progressBar?.progress = 40
                                    txtPercent?.text = "%40"
                                }
                            }

                            val xtreamClient = XtreamApiClient()
                            val xtreamChannels = xtreamClient.getDataFromXtream(targetUrl)
                            if (xtreamChannels.isNotEmpty()) {
                                processedChannels.addAll(xtreamChannels)
                            } else if (targetUrl.startsWith("http", ignoreCase = true)) {
                                // Xtream API boş döndüyse hesap durumunu kontrol et; aktifse M3U yedeğini dene
                                val info = XtreamHelper.fetchUserInfo(targetUrl)
                                if (info != null) {
                                    xtreamAccountStatus = info.first
                                    xtreamExpDate = info.second
                                }
                                val isAccountClearlyDead = xtreamAccountStatus.isNotBlank() &&
                                        !xtreamAccountStatus.equals("Active", ignoreCase = true)
                                if (!isAccountClearlyDead) {
                                    val fallbackM3u = M3uParser.parseFromUrl(targetUrl) { _, _, _, _ -> }
                                    if (fallbackM3u.isNotEmpty()) {
                                        processedChannels.addAll(fallbackM3u)
                                    }
                                }
                            }
                        } else {
                            val rawChannels = M3uParser.parseFromUrl(targetUrl) { percent, live, movies, series ->
                                val mappedPercent = 25 + (percent * 55) / 100
                                DashboardActivity.setBackgroundSyncState(true, "M3U işleniyor (%$mappedPercent)...")
                                CoroutineScope(Dispatchers.Main).launch {
                                    if (progressDialog.isShowing) {
                                        txtStatus?.text = "İçerikler işleniyor..."
                                        progressBar?.progress = mappedPercent
                                        txtPercent?.text = "%$mappedPercent"
                                        txtCountLive?.text = live.toString()
                                        txtCountMovie?.text = movies.toString()
                                        txtCountSeries?.text = series.toString()
                                    }
                                }
                            }

                            if (rawChannels.isNotEmpty()) {
                                processedChannels.addAll(rawChannels)
                            } else if (targetUrl.contains("username=", ignoreCase = true) && targetUrl.contains("password=", ignoreCase = true)) {
                                val info = XtreamHelper.fetchUserInfo(targetUrl)
                                if (info != null) {
                                    xtreamAccountStatus = info.first
                                    xtreamExpDate = info.second
                                }
                            }
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

                // 🛑 SUNUCU YANIT VERMEDİYSE / PASİFSE (0 İÇERİK): VERİTABANINA EKLEME, CANLI TV'YE YANSITMA!
                if (processedChannels.isEmpty()) {
                    DashboardActivity.setBackgroundSyncState(false)

                    val failureDetail = when {
                        stalkerStatusNote.isNotBlank() -> stalkerStatusNote
                        xtreamAccountStatus.isNotBlank() && !xtreamAccountStatus.equals("Active", ignoreCase = true) ->
                            "Sunucu hesabı pasif veya süresi dolmuş (Durum: $xtreamAccountStatus)."
                        sourceTab == "XTREAM" && !targetUrl.startsWith("http", ignoreCase = true) ->
                            "Sunucu URL adresi olmadan içerik çekilemedi. Lütfen M3U sekmesinden tam sunucu linkini girin."
                        else ->
                            "Sunucu yanıt vermiyor, bağlantı adresi hatalı veya hesap pasif durumda."
                    }

                    withContext(Dispatchers.Main) {
                        try {
                            if (progressDialog.isShowing) progressDialog.dismiss()
                        } catch (_: Exception) {}

                        if (isShowing) {
                            // Ekleme ekranındaki bilgi notuna da kırmızı/turuncu uyarıyı yaz
                            findViewById<TextView>(R.id.txtTabGuide)?.apply {
                                text = "⚠️ Panel Eklenemedi: $failureDetail (Canlı: 0, Film: 0, Dizi: 0)"
                                setTextColor(Color.parseColor("#FF8A80"))
                            }
                            showEmptyServerWarningDialog(finalPlaylistName, failureDetail)
                        } else {
                            Toast.makeText(
                                appContext,
                                "⚠️ '$finalPlaylistName' eklenemedi: $failureDetail (0 içerik — boş panel oluşturulmadı)",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    return@launch
                }

                // ✅ Sadece gerçekten veri çekildiyse paneli ve kanalları veritabanına kaydet
                DashboardActivity.setBackgroundSyncState(true, "Kaydediliyor (%88)...")
                withContext(Dispatchers.Main) {
                    if (progressDialog.isShowing) {
                        txtStatus?.text = "Veritabanına kaydediliyor..."
                        progressBar?.progress = 88
                        txtPercent?.text = "%88"
                    }
                }

                val newPlaylist = Playlist(
                    id = 0L,
                    name = finalPlaylistName,
                    type = resolvedType,
                    urlOrPath = targetUrl,
                    isActive = 1,
                    expDate = xtreamExpDate,
                    accountStatus = xtreamAccountStatus
                )
                val playlistId = dbHelper.insertPlaylist(newPlaylist)
                dbHelper.insertChannels(playlistId, processedChannels)
                appContext.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putLong("panel_last_updated_$playlistId", System.currentTimeMillis())
                    .apply()

                var liveCount = 0
                var movieCount = 0
                var seriesCount = 0
                for (ch in processedChannels) {
                    when (ch.contentType) {
                        ContentType.LIVE -> liveCount++
                        ContentType.MOVIE -> movieCount++
                        ContentType.SERIES -> seriesCount++
                    }
                }

                MainActivity.clearMemoryCache()
                DashboardActivity.clearDashboardCache()
                DashboardActivity.setBackgroundSyncState(false)

                withContext(Dispatchers.Main) {
                    if (progressDialog.isShowing) {
                        txtStatus?.text = "Tamamlandı!"
                        progressBar?.progress = 100
                        txtPercent?.text = "%100"
                        txtCountLive?.text = liveCount.toString()
                        txtCountMovie?.text = movieCount.toString()
                        txtCountSeries?.text = seriesCount.toString()
                    }
                }

                kotlinx.coroutines.delay(300)

                withContext(Dispatchers.Main) {
                    try {
                        if (progressDialog.isShowing) progressDialog.dismiss()
                    } catch (_: Exception) {}
                    try {
                        if (isShowing) dismiss()
                    } catch (_: Exception) {}
                    Toast.makeText(
                        appContext,
                        "✅ '$finalPlaylistName' eklendi! (Canlı:$liveCount, Film:$movieCount, Dizi:$seriesCount)",
                        Toast.LENGTH_LONG
                    ).show()
                    try {
                        onPlaylistAdded()
                    } catch (_: Exception) {}
                }

            } catch (e: Exception) {
                e.printStackTrace()
                DashboardActivity.setBackgroundSyncState(false)
                withContext(Dispatchers.Main) {
                    try {
                        if (progressDialog.isShowing) progressDialog.dismiss()
                    } catch (_: Exception) {}
                    Toast.makeText(appContext, "❌ Hata: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showEmptyServerWarningDialog(panelName: String, reasonNote: String) {
        try {
            val focusColor = ThemeHelper.getThemeColor(context)
            val warnColor = Color.parseColor("#FF5252")

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(40, 34, 40, 34)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 22f
                    setColor(Color.parseColor("#F5141724"))
                    setStroke(3, warnColor)
                }
            }

            container.addView(TextView(context).apply {
                text = "⚠️ Sunucu Yanıt Vermiyor veya Pasif"
                setTextColor(Color.parseColor("#FF8A80"))
                textSize = 18f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, 12)
            })

            container.addView(TextView(context).apply {
                text = "'$panelName' kaynağından hiçbir içerik çekilemedi (Canlı: 0, Film: 0, Dizi: 0).\n\n" +
                        "📌 Not: $reasonNote\n\n" +
                        "Boş panel oluşmaması için bu kaynak Canlı TV ve panel listenize eklenmedi. Bilgileri kontrol edip tekrar deneyebilirsiniz."
                setTextColor(Color.parseColor("#E6EAF2"))
                textSize = 14f
                setLineSpacing(4f, 1f)
                setPadding(0, 0, 0, 22)
            })

            val dialog = AlertDialog.Builder(context).setView(container).create()
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

            val btnOk = TextView(context).apply {
                text = "✔ Tamam"
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(24, 18, 24, 18)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            applyDarkActionButtonStyle(btnOk, focusColor, isCancel = false, isFocused = true)
            btnOk.setOnFocusChangeListener { v, hasFocus ->
                applyDarkActionButtonStyle(v as TextView, focusColor, isCancel = false, isFocused = hasFocus)
            }
            ThemeHelper.setupFocusableButton(btnOk, context) {
                dialog.dismiss()
            }
            container.addView(btnOk)

            dialog.show()
            dialog.window?.setLayout(
                (context.resources.displayMetrics.widthPixels * 0.68).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            btnOk.post { btnOk.requestFocus() }
        } catch (_: Exception) {
            Toast.makeText(
                context.applicationContext,
                "⚠️ '$panelName' eklenemedi: $reasonNote (0 içerik — listeye eklenmedi)",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}