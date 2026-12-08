package com.example.proje2

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

class TransferActivity : BaseActivity() {

    private lateinit var txtMyIpAddress: TextView
    private lateinit var txtServerStatus: TextView
    private lateinit var editTargetIp: EditText
    private lateinit var btnSendPanels: Button

    private lateinit var recyclerViewTransferPanels: RecyclerView
    private lateinit var checkSelectAll: CheckBox

    private val selectablePanels = mutableListOf<SelectablePanel>()
    private lateinit var panelAdapter: PanelSelectionAdapter
    private val TRANSFER_PORT = TransferBackgroundService.PORT_PANEL
    private val FILE_TRANSFER_PORT = TransferBackgroundService.PORT_FILE

    private val pickFileToSendLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val targetIp = editTargetIp.text.toString().trim()
            if (targetIp.isEmpty()) {
                Toast.makeText(this, "Lütfen önce alıcı cihazın IP adresini girin!", Toast.LENGTH_SHORT).show()
            } else {
                getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).edit().putString("last_transfer_target_ip", targetIp).apply()
                startFileTransferWithDialog(targetIp, uri)
            }
        }
    }

    private val fileReceivedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == TransferBackgroundService.ACTION_FILE_RECEIVED) {
                val path = intent.getStringExtra(TransferBackgroundService.EXTRA_FILE_PATH) ?: return
                val name = intent.getStringExtra(TransferBackgroundService.EXTRA_FILE_NAME) ?: "Dosya"
                val file = File(path)
                if (!file.exists()) return
                if (name.endsWith(".apk", ignoreCase = true)) {
                    showApkInstallPromptDialog(file)
                } else {
                    Toast.makeText(this@TransferActivity, "📦 Yeni dosya geldi: $name", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_transfer)
        enableImmersiveFullscreen()

        // Alıcı servisin bu cihazda kesin olarak ayakta olmasını sağla
        try {
            startService(Intent(this, TransferBackgroundService::class.java))
        } catch (_: Exception) {}

        txtMyIpAddress = findViewById(R.id.txtMyIpAddress)
        txtServerStatus = findViewById(R.id.txtServerStatus)
        editTargetIp = findViewById(R.id.editTargetIp)
        val savedTargetIp = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .getString("last_transfer_target_ip", "") ?: ""
        if (savedTargetIp.isNotBlank()) {
            editTargetIp.setText(savedTargetIp)
        }
        btnSendPanels = findViewById(R.id.btnSendPanels)
        recyclerViewTransferPanels = findViewById(R.id.recyclerViewTransferPanels)
        checkSelectAll = findViewById(R.id.checkSelectAll)

        val myIp = getLocalIpAddress()
        if (myIp != null) {
            txtMyIpAddress.text = myIp
            txtServerStatus.text = "🟢 Panel, APK ve Dosya Aktarımına Hazır"
            txtServerStatus.setTextColor(Color.parseColor("#4CAF50"))
        } else {
            txtMyIpAddress.text = "Ağa Bağlı Değil!"
            txtServerStatus.text = "🔴 Ağ bağlantısı yok"
            txtServerStatus.setTextColor(Color.RED)
        }

        recyclerViewTransferPanels.layoutManager = LinearLayoutManager(this)
        panelAdapter = PanelSelectionAdapter(selectablePanels) { updateSelectAllCheckboxStatus() }
        recyclerViewTransferPanels.adapter = panelAdapter

        loadPanelsFromDatabase()

        checkSelectAll.setOnClickListener {
            val isChecked = checkSelectAll.isChecked
            selectablePanels.forEach { it.isSelected = isChecked }
            panelAdapter.notifyDataSetChanged()
        }

        btnSendPanels.setOnClickListener {
            val targetIp = editTargetIp.text.toString().trim()
            val selectedPanels = selectablePanels.filter { it.isSelected }

            if (targetIp.isEmpty()) {
                Toast.makeText(this, "Lütfen alıcı cihazın IP adresini girin!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (selectedPanels.isEmpty()) {
                Toast.makeText(this, "Lütfen göndermek için en az bir panel seçin!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).edit().putString("last_transfer_target_ip", targetIp).apply()
            startTransferProcessWithDialog(targetIp, selectedPanels)
        }

        injectFileAndApkTransferButtons()
        applyDistinctTransferButtonColors()
        applyTransferTheme()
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

    private fun applyTransferTheme() {
        WallpaperThemeManager.applyBackground(this)
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(this)
        val rootLayout = findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) as? ViewGroup ?: return
        rootLayout.setBackgroundColor(Color.TRANSPARENT)

        if (!isLight) return

        fun lightBoxBg() = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(16).toFloat()
            setColor(Color.parseColor("#E6F8FAFC"))
            setStroke(dpToPx(1).coerceAtLeast(2), Color.parseColor("#330F172A"))
        }

        // Sol kutu (Panel Seçim Listesi)
        val leftBox = recyclerViewTransferPanels.parent as? LinearLayout
        leftBox?.let { box ->
            box.background = lightBoxBg()
            for (i in 0 until box.childCount) {
                val child = box.getChildAt(i)
                if (child is TextView && child !is CheckBox) {
                    child.setTextColor(Color.parseColor("#B45309"))
                }
            }
        }

        checkSelectAll.setTextColor(Color.parseColor("#0F172A"))
        checkSelectAll.buttonTintList = android.content.res.ColorStateList.valueOf(focusColor)
        checkSelectAll.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(10).toFloat()
            setColor(Color.parseColor("#F2FFFFFF"))
            setStroke(1, Color.parseColor("#330F172A"))
        }

        // Sağ Kutu 1 (Bu Cihazın Bilgileri)
        val ipBox = txtMyIpAddress.parent as? LinearLayout
        ipBox?.let { box ->
            box.background = lightBoxBg()
            for (i in 0 until box.childCount) {
                val child = box.getChildAt(i)
                if (child is TextView && child.id != R.id.txtMyIpAddress && child.id != R.id.txtServerStatus) {
                    child.setTextColor(Color.parseColor("#475569"))
                }
            }
        }
        txtMyIpAddress.setTextColor(focusColor)

        // Sağ Kutu 2 (Gönderici ve APK/Dosya Alanı)
        val sendBox = editTargetIp.parent as? LinearLayout
        sendBox?.let { box ->
            box.background = lightBoxBg()
            for (i in 0 until box.childCount) {
                val child = box.getChildAt(i)
                if (child is TextView && child !is EditText && child !is Button) {
                    child.setTextColor(Color.parseColor("#475569"))
                }
            }
        }

        editTargetIp.setTextColor(Color.parseColor("#0F172A"))
        editTargetIp.setHintTextColor(Color.parseColor("#64748B"))
        editTargetIp.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(12).toFloat()
            setColor(Color.WHITE)
            setStroke(dpToPx(2), focusColor)
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(TransferBackgroundService.ACTION_FILE_RECEIVED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(fileReceivedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(fileReceivedReceiver, filter)
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(fileReceivedReceiver)
        } catch (_: Exception) {}
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun getThemeFocusColor(): Int {
        return WallpaperThemeManager.getEffectiveFocusColor(this)
    }

    private fun styleActionButton(btn: TextView, isFocused: Boolean) {
        val focusColor = getThemeFocusColor()
        if (isFocused) {
            btn.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.argb(175, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)),
                    Color.argb(55, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
                )
            ).apply {
                cornerRadius = dpToPx(12).toFloat()
                setStroke(dpToPx(2), Color.WHITE)
            }
            btn.setTextColor(Color.WHITE)
        } else {
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(Color.parseColor("#CC181C2C"))
                setStroke(dpToPx(1).coerceAtLeast(2), Color.argb(120, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
            }
            btn.setTextColor(Color.parseColor("#E6EAF2"))
        }
    }

    private fun makeFocusableActionBtn(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dpToPx(14), dpToPx(12), dpToPx(14), dpToPx(12))
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
            styleActionButton(this, false)
            setOnFocusChangeListener { v, hasFocus -> styleActionButton(v as TextView, hasFocus) }
            setOnClickListener { onClick() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick()
                    true
                } else false
            }
        }
    }

    // ── Paylaşım sayfasındaki üç butonun her birine ayrı renk ver (karışıklık olmasın) ──
    private fun hueDistance(a: Int, b: Int): Float {
        val ha = FloatArray(3); val hb = FloatArray(3)
        Color.colorToHSV(a, ha); Color.colorToHSV(b, hb)
        val d = Math.abs(ha[0] - hb[0])
        return if (d > 180f) 360f - d else d
    }

    private fun styleTransferButton(btn: Button, accent: Int) {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val r = Color.red(accent); val g = Color.green(accent); val b = Color.blue(accent)
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(12).toFloat()
            setColor(if (isLight) Color.parseColor("#F2FFFFFF") else Color.parseColor("#CC181C2C"))
            setStroke(dpToPx(2), accent)
        }
        val focused = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.argb(210, r, g, b), Color.argb(95, r, g, b))
        ).apply {
            cornerRadius = dpToPx(12).toFloat()
            setStroke(dpToPx(3), if (isLight) accent else Color.WHITE)
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_pressed), focused)
            addState(intArrayOf(), normal)
        }
        btn.backgroundTintList = null
        btn.background = states
        btn.setTextColor(if (isLight) Color.parseColor("#0F172A") else Color.WHITE)
    }

    private fun applyDistinctTransferButtonColors() {
        val themeColor = getThemeFocusColor()
        val palette = listOf("#FFB300", "#B388FF", "#FF4081", "#69F0AE", "#FF7043").map { Color.parseColor(it) }

        // Panel gönder: tema renginden en uzak renk
        val panelAccent = palette.maxByOrNull { hueDistance(it, themeColor) } ?: Color.parseColor("#FFB300")
        // Alınan dosyalar: hem temadan hem panel renginden uzak renk
        val receivedAccent = palette
            .filter { it != panelAccent }
            .maxByOrNull { minOf(hueDistance(it, themeColor), hueDistance(it, panelAccent)) }
            ?: Color.parseColor("#B388FF")

        styleTransferButton(btnSendPanels, panelAccent)                                   // Seçili Paneli Gönder
        findViewById<Button>(R.id.btnSendFile)?.let { styleTransferButton(it, themeColor) } // APK / Dosya Gönder
        findViewById<Button>(R.id.btnReceivedFiles)?.let { styleTransferButton(it, receivedAccent) } // Alınan Dosyalar
    }

    private fun injectFileAndApkTransferButtons() {
        findViewById<Button>(R.id.btnSendFile)?.setOnClickListener {
            val targetIp = editTargetIp.text.toString().trim()
            if (targetIp.isEmpty()) {
                Toast.makeText(this, "Önce alıcı cihazın IP adresini girin!", Toast.LENGTH_SHORT).show()
                editTargetIp.requestFocus()
                return@setOnClickListener
            }
            try {
                pickFileToSendLauncher.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                Toast.makeText(this, "Bu cihazda dosya seçici açılamadı.", Toast.LENGTH_LONG).show()
            }
        }

        findViewById<Button>(R.id.btnReceivedFiles)?.setOnClickListener {
            showReceivedFilesDialog()
        }
    }

    private fun getReceivedFilesDir(): File {
        val baseDir = getExternalFilesDir(null) ?: filesDir
        val dir = File(baseDir, "received_files")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun resolveFileNameAndSize(uri: Uri): Pair<String, Long> {
        var name = "dosya_${System.currentTimeMillis()}"
        var size = -1L
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {}
        return name to size
    }

    private fun startFileTransferWithDialog(targetIp: String, fileUri: Uri) {
        val (fileName, initialSize) = resolveFileNameAndSize(fileUri)
        val focusColor = getThemeFocusColor()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 40, 44, 40)
            setBackgroundResource(R.drawable.bg_dialog_frame)
        }

        val txtTitle = TextView(this).apply {
            text = "📦 Dosya Gönderiliyor..."
            setTextColor(focusColor)
            textSize = 19f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 16)
        }
        val txtFile = TextView(this).apply {
            text = "Dosya: $fileName"
            setTextColor(Color.WHITE)
            textSize = 14.5f
            setPadding(0, 0, 0, 14)
        }
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpToPx(8)
            ).apply { bottomMargin = 14 }
            max = 100
            progress = 0
        }
        val txtStatus = TextView(this).apply {
            text = "Durum: $targetIp adresine bağlanılıyor..."
            setTextColor(Color.parseColor("#FF9800"))
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }

        val btnClose = makeFocusableActionBtn("✔ Kapat") {}.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 28 }
        }

        container.addView(txtTitle)
        container.addView(txtFile)
        container.addView(progressBar)
        container.addView(txtStatus)
        container.addView(btnClose)

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setCancelable(false)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        btnClose.setOnClickListener { dialog.dismiss() }
        dialog.show()

        CoroutineScope(Dispatchers.IO).launch {
            var socket: Socket? = null
            try {
                // Boyut bilinmiyorsa geçici olarak kopyalayıp kesin boyutunu bul
                val tempBytesSize: Long
                val inputStreamProvider: () -> java.io.InputStream?
                var tempFile: File? = null

                if (initialSize > 0L) {
                    tempBytesSize = initialSize
                    inputStreamProvider = { contentResolver.openInputStream(fileUri) }
                } else {
                    val tmp = File(cacheDir, "send_tmp_${System.currentTimeMillis()}")
                    contentResolver.openInputStream(fileUri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out, 65536) }
                    } ?: throw Exception("Dosya okunamadı.")
                    tempFile = tmp
                    tempBytesSize = tmp.length()
                    inputStreamProvider = { tmp.inputStream() }
                }

                socket = Socket()
                socket.connect(InetSocketAddress(targetIp.trim(), FILE_TRANSFER_PORT), 10000)
                socket.soTimeout = 120000

                val dos = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                val dis = DataInputStream(BufferedInputStream(socket.getInputStream()))

                dos.writeUTF(fileName)
                dos.writeLong(tempBytesSize)

                val buffer = ByteArray(65536)
                var sent = 0L
                var lastUiUpdate = 0L

                inputStreamProvider()?.use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        dos.write(buffer, 0, read)
                        sent += read
                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdate > 120L || sent == tempBytesSize) {
                            lastUiUpdate = now
                            val pct = if (tempBytesSize > 0L) ((sent * 100L) / tempBytesSize).toInt().coerceIn(0, 100) else 0
                            val sentMb = String.format(Locale.US, "%.1f", sent / (1024.0 * 1024.0))
                            val totalMb = String.format(Locale.US, "%.1f", tempBytesSize / (1024.0 * 1024.0))
                            withContext(Dispatchers.Main) {
                                progressBar.progress = pct
                                txtStatus.text = "Gönderiliyor: %$pct  ($sentMb / $totalMb MB)"
                            }
                        }
                    }
                } ?: throw Exception("Dosya akışı açılamadı.")

                dos.flush()
                val response = dis.readUTF()
                try { tempFile?.delete() } catch (_: Exception) {}

                withContext(Dispatchers.Main) {
                    if (response == "OK") {
                        progressBar.progress = 100
                        txtTitle.text = "✅ Dosya Gönderildi"
                        txtTitle.setTextColor(Color.parseColor("#4CAF50"))
                        txtStatus.text = if (fileName.endsWith(".apk", true)) {
                            "APK karşı cihaza ulaştı! Karşı ekranda Kur penceresi açıldı."
                        } else {
                            "Dosya karşı cihaza başarıyla kaydedildi."
                        }
                        txtStatus.setTextColor(Color.parseColor("#4CAF50"))
                    } else {
                        throw Exception("Karşı cihaz onay vermedi.")
                    }
                    btnClose.visibility = View.VISIBLE
                    btnClose.requestFocus()
                }
            } catch (e: Exception) {
                e.printStackTrace()
                val detailedError = when (e) {
                    is SocketTimeoutException, is NoRouteToHostException ->
                        "Cihaza ulaşılamadı. Aynı Wi-Fi ağında olduğunuzdan ve IP adresinin doğru olduğundan emin olun."
                    is ConnectException ->
                        "Bağlantı reddedildi. Karşı cihazda uygulamanın (Paylaş ekranının) açık olduğundan emin olun."
                    else ->
                        "Hata: ${e.localizedMessage ?: e.javaClass.simpleName}"
                }
                withContext(Dispatchers.Main) {
                    txtTitle.text = "❌ Gönderim Başarısız"
                    txtTitle.setTextColor(Color.parseColor("#FF5252"))
                    txtStatus.text = detailedError
                    txtStatus.setTextColor(Color.parseColor("#FF5252"))
                    btnClose.visibility = View.VISIBLE
                    btnClose.requestFocus()
                }
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun showApkInstallPromptDialog(apkFile: File) {
        val focusColor = getThemeFocusColor()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 36)
            setBackgroundResource(R.drawable.bg_dialog_frame)
        }
        container.addView(TextView(this).apply {
            text = "📦 Yeni APK Geldi"
            setTextColor(focusColor)
            textSize = 19f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 12)
        })
        val sizeMb = String.format(Locale.US, "%.1f MB", apkFile.length() / (1024.0 * 1024.0))
        container.addView(TextView(this).apply {
            text = "${apkFile.name} ($sizeMb)\n\nBu uygulamayı şimdi kurmak ister misiniz?"
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(0, 0, 0, 24)
        })

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnInstall = makeFocusableActionBtn("🚀 Şimdi Kur") {
            dialog.dismiss()
            installApkFile(apkFile)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dpToPx(8) }
        }
        val btnLater = makeFocusableActionBtn("Sonra") {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dpToPx(8) }
        }
        btnRow.addView(btnInstall)
        btnRow.addView(btnLater)
        container.addView(btnRow)
        dialog.show()
        btnInstall.post { btnInstall.requestFocus() }
    }

    private fun showReceivedFilesDialog() {
        val focusColor = getThemeFocusColor()
        val files = getReceivedFilesDir().listFiles { f -> f.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 36)
            setBackgroundResource(R.drawable.bg_dialog_frame)
            clipChildren = false
            clipToPadding = false
        }
        container.addView(TextView(this).apply {
            text = "📂 Gelen Dosyalar ve APK'lar (${files.size})"
            setTextColor(focusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 14)
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.52).toInt()
            )
            clipChildren = false
            clipToPadding = false
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 8, 12, 8)
            clipChildren = false
            clipToPadding = false
        }

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        if (files.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Henüz gelen bir dosya veya APK bulunmuyor.\n\nTelefonunuzdan bu cihazın IP adresini yazıp 'APK / Dosya Gönder' butonuna basarak anında gönderebilirsiniz."
                setTextColor(Color.LTGRAY)
                textSize = 14.5f
                setPadding(12, 20, 12, 20)
            })
        } else {
            val dateFmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
            files.forEach { file ->
                val isApk = file.name.endsWith(".apk", ignoreCase = true)
                val icon = if (isApk) "📦" else "📄"
                val sizeStr = if (file.length() >= 1024L * 1024L) {
                    String.format(Locale.US, "%.1f MB", file.length() / (1024.0 * 1024.0))
                } else {
                    "${(file.length() / 1024L).coerceAtLeast(1L)} KB"
                }
                val actionHint = if (isApk) "Kurmak için tıkla" else "Açmak için tıkla"
                val rowBtn = makeFocusableActionBtn(
                    "$icon ${file.name}\n     🕒 ${dateFmt.format(Date(file.lastModified()))}  •  $sizeStr  •  $actionHint"
                ) {
                    dialog.dismiss()
                    if (isApk) {
                        installApkFile(file)
                    } else {
                        openGenericFile(file)
                    }
                }.apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dpToPx(10) }
                }
                listContainer.addView(rowBtn)
            }
        }

        scrollView.addView(listContainer)
        container.addView(scrollView)

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 0)
        }
        if (files.isNotEmpty()) {
            val btnClearAll = makeFocusableActionBtn("🗑️ Tümünü Sil") {
                files.forEach { try { it.delete() } catch (_: Exception) {} }
                Toast.makeText(this, "✅ Gelen dosyalar temizlendi", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dpToPx(8) }
            }
            bottomRow.addView(btnClearAll)
        }
        val btnClose = makeFocusableActionBtn("✔ Kapat") { dialog.dismiss() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        bottomRow.addView(btnClose)
        container.addView(bottomRow)

        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.78).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun installApkFile(apkFile: File) {
        if (!apkFile.exists()) {
            Toast.makeText(this, "APK dosyası bulunamadı.", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "⚠️ Lütfen 'Bilinmeyen uygulamalara izin ver' ayarını açın ve tekrar deneyin.", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (_: Exception) {}
            return
        }
        try {
            val apkUri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(installIntent)
        } catch (e: Exception) {
            Toast.makeText(this, "❌ APK kurulumu başlatılamadı: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private fun openGenericFile(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "*/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Bu dosya türünü açacak uygulama bulunamadı.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startTransferProcessWithDialog(targetIp: String, selectedPanels: List<SelectablePanel>) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(50, 50, 50, 50)
            setBackgroundResource(R.drawable.bg_dialog_frame)
        }

        val txtTitle = TextView(this).apply {
            text = "⏳ Veriler Paketleniyor..."
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 32)
            gravity = Gravity.CENTER
        }
        container.addView(txtTitle)

        val createInfoRow = { label: String ->
            TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 15f
                setPadding(0, 10, 0, 10)
            }
        }

        val txtLive = createInfoRow("📺 Canlı TV: Hesaplanıyor...")
        val txtMovie = createInfoRow("🎬 Filmler: Hesaplanıyor...")
        val txtSeries = createInfoRow("🎞️ Diziler: Hesaplanıyor...")

        val txtStatus = createInfoRow("Durum: Hazırlanıyor...")
        txtStatus.setTextColor(Color.parseColor("#FF9800"))
        txtStatus.setPadding(0, 32, 0, 0)
        txtStatus.setTypeface(null, android.graphics.Typeface.BOLD)

        container.addView(txtLive)
        container.addView(txtMovie)
        container.addView(txtSeries)
        container.addView(txtStatus)

        val btnClose = TextView(this).apply {
            text = "✔ Kapat"
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(24, 20, 24, 20)
            gravity = Gravity.CENTER
            background = getDrawable(R.drawable.bg_category_item_selector)
            visibility = View.GONE
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 40 }
            layoutParams = params
        }
        container.addView(btnClose)

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setCancelable(false)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()

        btnClose.setOnClickListener { dialog.dismiss() }

        CoroutineScope(Dispatchers.IO).launch {
            var socket: Socket? = null
            try {
                val dbHelper = DatabaseHelper.getInstance(this@TransferActivity)
                val allPlaylists = dbHelper.getAllPlaylists()

                // Önce bağlan: IP/ağ sorunu varsa uzun paketleme beklemeden hemen haber ver
                withContext(Dispatchers.Main) { txtStatus.text = "Durum: $targetIp adresine bağlanılıyor..." }
                socket = Socket()
                socket.connect(InetSocketAddress(targetIp.trim(), TRANSFER_PORT), 10000)
                socket.soTimeout = 120000

                withContext(Dispatchers.Main) {
                    txtTitle.text = "📤 Veriler Gönderiliyor..."
                    txtStatus.text = "Durum: Paketlenip karşı cihaza aktarılıyor..."
                }

                var totalLive = 0
                var totalMovie = 0
                var totalSeries = 0

                // Veri RAM'de dev bir metin olarak biriktirilmez; kanal kanal yazılıp doğrudan ağa akıtılır
                val bufferedOut = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8), 65536)
                val jw = android.util.JsonWriter(bufferedOut)
                jw.beginArray()

                var panelIndex = 0
                for (panel in selectedPanels) {
                    val fullPlaylist = allPlaylists.find { it.id == panel.id } ?: continue
                    panelIndex++
                    withContext(Dispatchers.Main) {
                        txtStatus.text = "Durum: Panel $panelIndex/${selectedPanels.size} gönderiliyor: ${fullPlaylist.name}"
                    }

                    jw.beginObject()
                    jw.name("name").value(fullPlaylist.name)
                    jw.name("type").value(fullPlaylist.type)
                    jw.name("url").value(fullPlaylist.urlOrPath)
                    jw.name("is_active").value(fullPlaylist.isActive.toLong())
                    jw.name("channels")
                    jw.beginArray()

                    for (type in listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES)) {
                        val list = dbHelper.getFilteredChannelsByType(this@TransferActivity, panel.id, type)
                        for (ch in list) {
                            jw.beginObject()
                            jw.name("title").value(ch.title ?: "")
                            jw.name("streamUrl").value(ch.streamUrl ?: "")
                            jw.name("logoUrl").value(ch.logoUrl ?: "")
                            jw.name("groupTitle").value(ch.groupTitle ?: "Genel")
                            jw.name("contentType").value(ch.contentType.name)
                            jw.endObject()
                        }
                        when (type) {
                            ContentType.LIVE -> totalLive += list.size
                            ContentType.MOVIE -> totalMovie += list.size
                            else -> totalSeries += list.size
                        }
                        withContext(Dispatchers.Main) {
                            when (type) {
                                ContentType.LIVE -> txtLive.text = "📺 Canlı TV: $totalLive kanal gönderildi"
                                ContentType.MOVIE -> txtMovie.text = "🎬 Filmler: $totalMovie film gönderildi"
                                else -> txtSeries.text = "🎞️ Diziler: $totalSeries dizi gönderildi"
                            }
                        }
                    }

                    jw.endArray()
                    jw.endObject()
                }

                jw.endArray()
                jw.flush()
                bufferedOut.write("\n---END_OF_TRANSFER---\n")
                bufferedOut.flush()
                withContext(Dispatchers.Main) { txtStatus.text = "Durum: Karşı cihazın kaydetmesi bekleniyor..." }
                socket.shutdownOutput()

                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val response = reader.readLine()

                withContext(Dispatchers.Main) {
                    if (response == "OK") {
                        txtTitle.text = "✅ Aktarım Başarılı"
                        txtTitle.setTextColor(Color.parseColor("#4CAF50"))
                        txtStatus.text = "Durum: Tüm kanallar karşı cihaza kaydedildi!"
                        txtStatus.setTextColor(Color.parseColor("#4CAF50"))
                    } else {
                        throw Exception("Karşı cihaz geçersiz yanıt verdi veya kaydetmedi.")
                    }
                    btnClose.visibility = View.VISIBLE
                }

            } catch (e: Exception) {
                e.printStackTrace()
                val detailedError = when (e) {
                    is SocketTimeoutException, is NoRouteToHostException ->
                        "Cihaza ulaşılamadı (Zaman Aşımı). Modemde 2.4/5 GHz İstemci İzolasyonu açık olabilir veya IP adresi hatalı."
                    is ConnectException ->
                        "Bağlantı reddedildi. Karşı cihazda uygulamanın (Paylaş ekranının) açık olduğundan emin olun."
                    else ->
                        "Hata: ${e.localizedMessage ?: e.javaClass.simpleName}"
                }
                withContext(Dispatchers.Main) {
                    txtTitle.text = "❌ Aktarım Başarısız"
                    txtTitle.setTextColor(Color.parseColor("#FF5252"))
                    txtStatus.text = "Durum: $detailedError"
                    txtStatus.setTextColor(Color.parseColor("#FF5252"))
                    btnClose.visibility = View.VISIBLE
                }
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun loadPanelsFromDatabase() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dbHelper = DatabaseHelper.getInstance(this@TransferActivity)
                val playlists = dbHelper.getAllPlaylists()

                withContext(Dispatchers.Main) {
                    selectablePanels.clear()
                    playlists.forEach { playlist ->
                        selectablePanels.add(SelectablePanel(playlist.id, playlist.name, false))
                    }
                    panelAdapter.notifyDataSetChanged()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun updateSelectAllCheckboxStatus() {
        checkSelectAll.isChecked = selectablePanels.isNotEmpty() && selectablePanels.all { it.isSelected }
    }

    private fun getLocalIpAddress(): String? {
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = Collections.list(intf.inetAddresses)
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress
                        if (!ip.isNullOrBlank() && !ip.startsWith("127.")) {
                            return ip
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val wifiInfo = wifiManager.connectionInfo
            val ipInt = wifiInfo.ipAddress
            if (ipInt != 0) {
                return String.format(
                    "%d.%d.%d.%d",
                    ipInt and 0xff,
                    ipInt shr 8 and 0xff,
                    ipInt shr 16 and 0xff,
                    ipInt shr 24 and 0xff
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    data class SelectablePanel(val id: Long, val name: String, var isSelected: Boolean)

    inner class PanelSelectionAdapter(
        private val list: List<SelectablePanel>,
        private val onItemSelectionChanged: () -> Unit
    ) : RecyclerView.Adapter<PanelSelectionAdapter.ViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_transfer_panel, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = list[position]
            val isLight = WallpaperThemeManager.isLightThemeActive(holder.itemView.context)
            holder.txtPanelName.text = item.name
            holder.txtPanelName.setTextColor(WallpaperThemeManager.getPrimaryTextColor(holder.itemView.context))
            holder.checkPanel.isChecked = item.isSelected
            if (isLight) {
                holder.checkPanel.buttonTintList = android.content.res.ColorStateList.valueOf(getThemeFocusColor())
                holder.itemView.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(10).toFloat()
                    setColor(Color.parseColor("#E6FFFFFF"))
                    setStroke(1, Color.parseColor("#260F172A"))
                }
            }

            holder.itemView.setOnClickListener {
                item.isSelected = !item.isSelected
                holder.checkPanel.isChecked = item.isSelected
                onItemSelectionChanged()
            }
        }

        override fun getItemCount(): Int = list.size

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val checkPanel: CheckBox = view.findViewById(R.id.checkPanel)
            val txtPanelName: TextView = view.findViewById(R.id.txtPanelName)
        }
    }
}