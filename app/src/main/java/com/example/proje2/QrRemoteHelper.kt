package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

data class QrPanelSubmission(
    val tab: String, // "M3U", "XTREAM", "STALKER"
    val name: String,
    val url: String,
    val username: String = "",
    val password: String = "",
    val mac: String = ""
)

object QrRemoteHelper {

    private const val QR_PORT = 8899

    fun getLocalIpAddress(context: Context): String? {
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = Collections.list(intf.inetAddresses)
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress
                        if (!ip.isNullOrBlank() && !ip.startsWith("127.")) return ip
                    }
                }
            }
        } catch (_: Exception) {}

        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val ipInt = wm.connectionInfo.ipAddress
            if (ipInt != 0) {
                return String.format(
                    "%d.%d.%d.%d",
                    ipInt and 0xff,
                    ipInt shr 8 and 0xff,
                    ipInt shr 16 and 0xff,
                    ipInt shr 24 and 0xff
                )
            }
        } catch (_: Exception) {}
        return null
    }

    fun showQrPanelDialog(
        context: Context,
        onPanelReceived: (QrPanelSubmission) -> Unit
    ) {
        showQrDialogInternal(
            context = context,
            mode = "PANEL",
            title = "📱 QR Kod ile Telefondan Panel Ekle",
            subtitle = "Telefon kameranızı QR koda tutun (uygulama gerekmez). Açılan sayfadan M3U, Xtream veya Stalker bilgilerinizi yapıştırıp TV'ye gönderin.",
            onPanelReceived = onPanelReceived,
            onSearchReceived = null
        )
    }

    fun showQrSearchDialog(
        context: Context,
        onSearchReceived: (String) -> Unit
    ) {
        showQrDialogInternal(
            context = context,
            mode = "SEARCH",
            title = "📱 QR Kod ile Telefondan Ara",
            subtitle = "Telefon kameranızı QR koda tutun, aramak istediğiniz kanal, film veya dizi adını telefon klavyesiyle yazıp tek tuşla TV'ye gönderin.",
            onPanelReceived = null,
            onSearchReceived = onSearchReceived,
            onYoutubeReceived = null
        )
    }

    fun showQrYoutubeDialog(
        context: Context,
        onYoutubeReceived: (String, String) -> Unit
    ) {
        showQrDialogInternal(
            context = context,
            mode = "YOUTUBE",
            title = "🎵 QR ile YouTube Oynatma Listesi Ekle",
            subtitle = "Telefon kameranızı QR koda tutun, YouTube oynatma listesi linkini telefonunuzdan yapıştırıp tek tuşla TV'ye gönderin.",
            onPanelReceived = null,
            onSearchReceived = null,
            onYoutubeReceived = onYoutubeReceived
        )
    }

    private fun showQrDialogInternal(
        context: Context,
        mode: String,
        title: String,
        subtitle: String,
        onPanelReceived: ((QrPanelSubmission) -> Unit)?,
        onSearchReceived: ((String) -> Unit)?,
        onYoutubeReceived: ((String, String) -> Unit)? = null
    ) {
        val ip = getLocalIpAddress(context)
        val urlStr = if (ip != null) "http://$ip:$QR_PORT" else ""
        val focusColor = ThemeHelper.getThemeColor(context)
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#F5111522"))
                setStroke(dp(3), focusColor)
            }
        }

        root.addView(TextView(context).apply {
            text = title
            setTextColor(focusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        })

        root.addView(TextView(context).apply {
            text = subtitle
            setTextColor(Color.parseColor("#D5DCE8"))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(16))
        })

        if (ip == null) {
            root.addView(TextView(context).apply {
                text = "🔴 Cihaz Wi-Fi veya Ethernet ağına bağlı değil."
                setTextColor(Color.parseColor("#FF5252"))
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(0, dp(16), 0, dp(16))
            })
        } else {
            val qrBmp = generateQrBitmap(urlStr, dp(210))
            val qrView = ImageView(context).apply {
                setImageBitmap(qrBmp)
                layoutParams = LinearLayout.LayoutParams(dp(210), dp(210)).apply {
                    bottomMargin = dp(12)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(12).toFloat()
                    setColor(Color.WHITE)
                }
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }
            root.addView(qrView)

            root.addView(TextView(context).apply {
                text = "🌐 $urlStr"
                setTextColor(focusColor)
                textSize = 16f
                setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(6))
            })

            root.addView(TextView(context).apply {
                text = "🟢 Telefon bağlantısı bekleniyor... (Aynı Wi-Fi/ağda olmalısınız)"
                setTextColor(Color.parseColor("#4CAF50"))
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(16))
            })
        }

        val btnClose = TextView(context).apply {
            text = "✖ Kapat"
            textSize = 14.5f
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(12), dp(20), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        ThemeHelper.setupFocusableButton(btnClose, context) { dialog.dismiss() }
        root.addView(btnClose)

        var serverSocket: ServerSocket? = null
        val isRunning = AtomicBoolean(true)

        dialog.setOnDismissListener {
            isRunning.set(false)
            try { serverSocket?.close() } catch (_: Exception) {}
        }

        dialog.setContentView(root)
        val w = (context.resources.displayMetrics.widthPixels * 0.62).toInt().coerceIn(dp(360), dp(680))
        dialog.window?.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
        btnClose.post { btnClose.requestFocus() }

        if (ip != null) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val ss = ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress("0.0.0.0", QR_PORT))
                    }
                    serverSocket = ss
                    while (isRunning.get()) {
                        val client = try { ss.accept() } catch (_: Exception) { break }
                        try {
                            client.soTimeout = 10_000
                            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                            val requestLine = reader.readLine() ?: ""
                            var contentLength = 0
                            var headerLine: String?
                            while (reader.readLine().also { headerLine = it } != null) {
                                if (headerLine.isNullOrEmpty()) break
                                if (headerLine!!.startsWith("Content-Length:", ignoreCase = true)) {
                                    contentLength = headerLine!!.substringAfter(":").trim().toIntOrNull() ?: 0
                                }
                            }

                            var body = ""
                            if (contentLength > 0 && contentLength < 65536) {
                                val chars = CharArray(contentLength)
                                var totalRead = 0
                                while (totalRead < contentLength) {
                                    val r = reader.read(chars, totalRead, contentLength - totalRead)
                                    if (r == -1) break
                                    totalRead += r
                                }
                                body = String(chars, 0, totalRead)
                            }

                            val out = client.getOutputStream()
                            if (requestLine.startsWith("POST /submit_search")) {
                                val params = parseFormBody(body)
                                val q = params["q"]?.trim().orEmpty()
                                writeHtmlResponse(out, buildSuccessHtml("Arama TV'ye gönderildi: $q"))
                                if (q.isNotEmpty() && onSearchReceived != null) {
                                    Handler(Looper.getMainLooper()).post {
                                        try { dialog.dismiss() } catch (_: Exception) {}
                                        onSearchReceived(q)
                                    }
                                }
                            } else if (requestLine.startsWith("POST /submit_panel")) {
                                val params = parseFormBody(body)
                                val sub = QrPanelSubmission(
                                    tab = params["tab"]?.uppercase() ?: "M3U",
                                    name = params["name"]?.trim().orEmpty(),
                                    url = params["url"]?.trim().orEmpty(),
                                    username = params["user"]?.trim().orEmpty(),
                                    password = params["pass"]?.trim().orEmpty(),
                                    mac = params["mac"]?.trim().orEmpty()
                                )
                                writeHtmlResponse(out, buildSuccessHtml("Panel bilgileri TV'ye aktarıldı!"))
                                if (onPanelReceived != null) {
                                    Handler(Looper.getMainLooper()).post {
                                        try { dialog.dismiss() } catch (_: Exception) {}
                                        onPanelReceived(sub)
                                    }
                                }
                            } else if (requestLine.startsWith("POST /submit_youtube")) {
                                val params = parseFormBody(body)
                                val ytName = params["name"]?.trim().orEmpty()
                                val ytUrl = params["url"]?.trim().orEmpty()
                                writeHtmlResponse(out, buildSuccessHtml("YouTube oynatma listesi TV'ye gönderildi!"))
                                if (ytUrl.isNotEmpty() && onYoutubeReceived != null) {
                                    Handler(Looper.getMainLooper()).post {
                                        try { dialog.dismiss() } catch (_: Exception) {}
                                        onYoutubeReceived(ytName, ytUrl)
                                    }
                                }
                            } else {
                                val html = when (mode) {
                                    "SEARCH" -> buildSearchPageHtml()
                                    "YOUTUBE" -> buildYoutubePageHtml()
                                    else -> buildPanelPageHtml()
                                }
                                writeHtmlResponse(out, html)
                            }
                        } catch (_: Exception) {
                        } finally {
                            try { client.close() } catch (_: Exception) {}
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    try { serverSocket?.close() } catch (_: Exception) {}
                }
            }
        }
    }

    private fun parseFormBody(body: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        if (body.isBlank()) return map
        for (pair in body.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = try { URLDecoder.decode(pair.substring(0, idx), "UTF-8") } catch (_: Exception) { pair.substring(0, idx) }
                val v = try { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") } catch (_: Exception) { pair.substring(idx + 1) }
                map[k] = v
            }
        }
        return map
    }

    private fun writeHtmlResponse(out: OutputStream, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/html; charset=UTF-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun buildSuccessHtml(msg: String): String = """
        <!DOCTYPE html><html lang="tr"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>Mahir IPTV Player</title>
        <style>body{background:#0D101A;color:#fff;font-family:sans-serif;text-align:center;padding:40px 20px}
        .box{max-width:420px;margin:auto;background:#161B2B;border:2px solid #4CAF50;border-radius:16px;padding:28px}
        h2{color:#4CAF50}</style></head><body><div class="box"><h2>✅ Gönderildi</h2><p>$msg</p>
        <p style="color:#9BA6BA;font-size:13px">Televizyon ekranınıza dönebilirsiniz.</p></div></body></html>
    """.trimIndent()

    private fun buildYoutubePageHtml(): String = """
        <!DOCTYPE html><html lang="tr"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>Mahir IPTV — YouTube Listesi Gönder</title>
        <style>body{background:#0D101A;color:#fff;font-family:sans-serif;padding:24px 16px}
        .card{max-width:440px;margin:auto;background:#161B2B;border:1px solid #00E5FF;border-radius:16px;padding:24px}
        h2{color:#00E5FF;margin-top:0;font-size:20px}
        input{width:100%;box-sizing:border-box;padding:14px;border-radius:10px;border:1px solid #353C54;background:#0F1320;color:#fff;font-size:15px;margin-bottom:12px}
        button{width:100%;padding:14px;border:none;border-radius:10px;background:#00E5FF;color:#0B0D14;font-weight:bold;font-size:16px;cursor:pointer}</style>
        </head><body><div class="card"><h2>🎵 YouTube Oynatma Listesi Ekle</h2>
        <form method="POST" action="/submit_youtube">
        <input name="name" placeholder="Liste Adı (Örn: Türkçe Pop, Rock)">
        <input name="url" placeholder="https://www.youtube.com/playlist?list=..." autofocus required>
        <button type="submit">🚀 TV'ye Gönder</button></form></div></body></html>
    """.trimIndent()

    private fun buildSearchPageHtml(): String = """
        <!DOCTYPE html><html lang="tr"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>Mahir IPTV — TV'de Ara</title>
        <style>body{background:#0D101A;color:#fff;font-family:sans-serif;padding:24px 16px}
        .card{max-width:440px;margin:auto;background:#161B2B;border:1px solid #00E5FF;border-radius:16px;padding:24px}
        h2{color:#00E5FF;margin-top:0;font-size:20px}
        input{width:100%;box-sizing:border-box;padding:14px;border-radius:10px;border:1px solid #353C54;background:#0F1320;color:#fff;font-size:16px;margin-bottom:14px}
        button{width:100%;padding:14px;border:none;border-radius:10px;background:#00E5FF;color:#0B0D14;font-weight:bold;font-size:16px;cursor:pointer}</style>
        </head><body><div class="card"><h2>🔍 Mahir IPTV — TV'de Ara</h2>
        <form method="POST" action="/submit_search">
        <input name="q" placeholder="Kanal, film veya dizi adı yazın..." autofocus required>
        <button type="submit">🚀 TV'ye Gönder</button></form></div></body></html>
    """.trimIndent()

    private fun buildPanelPageHtml(): String = """
        <!DOCTYPE html><html lang="tr"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>Mahir IPTV — Panel Gönder</title>
        <style>body{background:#0D101A;color:#fff;font-family:sans-serif;padding:20px 14px}
        .card{max-width:460px;margin:auto;background:#161B2B;border:1px solid #00E5FF;border-radius:16px;padding:22px}
        h2{color:#00E5FF;margin-top:0;font-size:20px}
        .tabs{display:flex;gap:8px;margin-bottom:14px}
        .tab{flex:1;padding:10px;text-align:center;border-radius:10px;background:#0F1320;border:1px solid #353C54;color:#ccc;font-weight:bold;cursor:pointer}
        .tab.act{background:#00E5FF;color:#0B0D14;border-color:#00E5FF}
        input{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #353C54;background:#0F1320;color:#fff;font-size:15px;margin-bottom:10px}
        button{width:100%;padding:14px;border:none;border-radius:10px;background:#00E5FF;color:#0B0D14;font-weight:bold;font-size:16px;cursor:pointer}
        .hid{display:none}</style></head><body><div class="card"><h2>📺 Mahir IPTV — Panel Ekle</h2>
        <div class="tabs"><div id="tM" class="tab act" onclick="sw('M3U')">M3U</div>
        <div id="tX" class="tab" onclick="sw('XTREAM')">Xtream</div>
        <div id="tS" class="tab" onclick="sw('STALKER')">Stalker</div></div>
        <form method="POST" action="/submit_panel">
        <input type="hidden" id="tab" name="tab" value="M3U">
        <input name="name" placeholder="Panel Adı (İsteğe bağlı)">
        <div id="fM"><input name="url" id="uM" placeholder="M3U veya Xtream URL (http://...)"></div>
        <div id="fX" class="hid"><input name="user" placeholder="Kullanıcı Adı"><input name="pass" placeholder="Şifre"></div>
        <div id="fS" class="hid"><input name="mac" placeholder="MAC Adresi (00:1A:79:XX:XX:XX)"></div>
        <button type="submit">🚀 TV'ye Gönder ve Ekle</button></form></div>
        <script>function sw(m){document.getElementById('tab').value=m;
        document.getElementById('tM').className='tab'+(m=='M3U'?' act':'');
        document.getElementById('tX').className='tab'+(m=='XTREAM'?' act':'');
        document.getElementById('tS').className='tab'+(m=='STALKER'?' act':'');
        document.getElementById('fM').className=(m=='XTREAM')?'hid':'';
        document.getElementById('uM').placeholder=(m=='STALKER')?'Portal URL (http://.../c)':'M3U / Xtream URL (http://...)';
        document.getElementById('fX').className=(m=='XTREAM')?'':'hid';
        document.getElementById('fS').className=(m=='STALKER')?'':'hid';}</script></body></html>
    """.trimIndent()

    // =========================================================================
    // SAF KOTLIN QR KOD ÜRETİCİ (Harici kütüphane gerektirmez, Version 2 & 3 ECC-L)
    // =========================================================================
    fun generateQrBitmap(text: String, pixelSize: Int = 520): Bitmap {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val version = if (bytes.size <= 32) 2 else 3
        val size = 17 + 4 * version // V2=25, V3=29
        val dataCw = if (version == 2) 34 else 55
        val ecCw = if (version == 2) 10 else 15

        val bits = ArrayList<Int>(dataCw * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add((value ushr i) and 1)
        }
        // Byte mode (0100) + length (8 bits) + payload
        pushBits(0b0100, 4)
        pushBits(bytes.size.coerceAtMost(dataCw - 2), 8)
        for (i in 0 until bytes.size.coerceAtMost(dataCw - 2)) {
            pushBits(bytes[i].toInt() and 0xFF, 8)
        }
        // Terminator
        val maxBits = dataCw * 8
        for (i in 0 until minOf(4, maxBits - bits.size)) bits.add(0)
        while (bits.size % 8 != 0) bits.add(0)

        val dataBytes = IntArray(dataCw)
        var byteIdx = 0
        while (byteIdx * 8 < bits.size && byteIdx < dataCw) {
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[byteIdx * 8 + b]
            dataBytes[byteIdx++] = v
        }
        val padBytes = intArrayOf(0xEC, 0x11)
        var padIdx = 0
        while (byteIdx < dataCw) {
            dataBytes[byteIdx++] = padBytes[padIdx and 1]
            padIdx++
        }

        val ecBytes = rsEncode(dataBytes, ecCw)
        val allCodewords = IntArray(dataCw + ecCw)
        System.arraycopy(dataBytes, 0, allCodewords, 0, dataCw)
        System.arraycopy(ecBytes, 0, allCodewords, dataCw, ecCw)

        val matrix = Array(size) { IntArray(size) { -1 } } // -1 empty, 0 white, 1 black
        val isFunc = Array(size) { BooleanArray(size) }

        fun setFunc(r: Int, c: Int, black: Boolean) {
            if (r in 0 until size && c in 0 until size) {
                matrix[r][c] = if (black) 1 else 0
                isFunc[r][c] = true
            }
        }

        fun drawFinder(row: Int, col: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = row + dr
                    val c = col + dc
                    if (r !in 0 until size || c !in 0 until size) continue
                    val black = (dr in 0..6 && dc in 0..6) && (
                            dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4)
                            )
                    setFunc(r, c, black)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, size - 7)
        drawFinder(size - 7, 0)

        // Alignment pattern (V2: center 18, V3: center 22)
        val alignCenter = if (version == 2) 18 else 22
        for (dr in -2..2) {
            for (dc in -2..2) {
                val black = kotlin.math.max(kotlin.math.abs(dr), kotlin.math.abs(dc)) != 1
                setFunc(alignCenter + dr, alignCenter + dc, black)
            }
        }

        // Timing patterns
        for (i in 8 until size - 8) {
            setFunc(6, i, i % 2 == 0)
            setFunc(i, 6, i % 2 == 0)
        }

        // Dark module
        setFunc(4 * version + 9, 8, true)

        // Reserve format info areas
        for (i in 0..8) {
            if (!isFunc[8][i]) isFunc[8][i] = true
            if (!isFunc[i][8]) isFunc[i][8] = true
        }
        for (i in 0..7) {
            isFunc[8][size - 1 - i] = true
            isFunc[size - 1 - i][8] = true
        }

        // Place data bits with Mask 0 ((r + c) % 2 == 0)
        var bitPos = 0
        val totalBits = allCodewords.size * 8
        var col = size - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col--
            for (step in 0 until size) {
                val r = if (upward) size - 1 - step else step
                for (dc in 0..1) {
                    val c = col - dc
                    if (!isFunc[r][c]) {
                        val bit = if (bitPos < totalBits) {
                            (allCodewords[bitPos ushr 3] ushr (7 - (bitPos and 7))) and 1
                        } else 0
                        bitPos++
                        val masked = if ((r + c) % 2 == 0) bit xor 1 else bit
                        matrix[r][c] = masked
                    }
                }
            }
            col -= 2
            upward = !upward
        }

        // Format info for ECC-L (01) + Mask 0 (000) = 0x77C4
        val fmt = 0x77C4
        for (i in 0..5) setFunc(8, i, ((fmt ushr (14 - i)) and 1) == 1)
        setFunc(8, 7, ((fmt ushr 8) and 1) == 1)
        setFunc(8, 8, ((fmt ushr 7) and 1) == 1)
        setFunc(7, 8, ((fmt ushr 6) and 1) == 1)
        for (i in 9..14) setFunc(14 - i, 8, ((fmt ushr (14 - i)) and 1) == 1)

        for (i in 0..7) setFunc(size - 1 - i, 8, ((fmt ushr (14 - i)) and 1) == 1)
        for (i in 8..14) setFunc(8, size - 15 + i, ((fmt ushr (14 - i)) and 1) == 1)

        val quiet = 4
        val totalModules = size + quiet * 2
        val scale = (pixelSize / totalModules).coerceAtLeast(4)
        val bmpSize = totalModules * scale
        val bmp = Bitmap.createBitmap(bmpSize, bmpSize, Bitmap.Config.RGB_565)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (matrix[r][c] == 1) {
                    val left = (c + quiet) * scale.toFloat()
                    val top = (r + quiet) * scale.toFloat()
                    canvas.drawRect(left, top, left + scale, top + scale, paint)
                }
            }
        }
        return bmp
    }

    private fun rsEncode(data: IntArray, ecCount: Int): IntArray {
        val exp = IntArray(512)
        val log = IntArray(256)
        var x = 1
        for (i in 0 until 255) {
            exp[i] = x
            log[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) exp[i] = exp[i - 255]

        fun mul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]

        var gen = intArrayOf(1)
        for (i in 0 until ecCount) {
            val next = IntArray(gen.size + 1)
            for (j in gen.indices) {
                next[j] = next[j] xor gen[j]
                next[j + 1] = next[j + 1] xor mul(gen[j], exp[i])
            }
            gen = next
        }

        val rem = IntArray(data.size + ecCount)
        System.arraycopy(data, 0, rem, 0, data.size)
        for (i in data.indices) {
            val coef = rem[i]
            if (coef != 0) {
                for (j in 1 until gen.size) {
                    rem[i + j] = rem[i + j] xor mul(gen[j], coef)
                }
            }
        }
        return rem.copyOfRange(data.size, rem.size)
    }
}