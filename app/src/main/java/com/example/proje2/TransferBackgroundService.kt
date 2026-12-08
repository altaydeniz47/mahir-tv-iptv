package com.example.proje2

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class TransferBackgroundService : Service() {

    companion object {
        const val PORT_PANEL = 8888
        const val PORT_FILE = 8889
        const val ACTION_FILE_RECEIVED = "com.example.proje2.ACTION_FILE_RECEIVED"
        const val EXTRA_FILE_PATH = "file_path"
        const val EXTRA_FILE_NAME = "file_name"
    }

    private var serverSocket: ServerSocket? = null
    private var fileServerSocket: ServerSocket? = null
    private var isRunning = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isRunning) {
            isRunning = true
            startPanelServer()
            startFileServer()
        }
        return START_STICKY
    }

    private fun startPanelServer() {
        CoroutineScope(Dispatchers.IO).launch {
            while (isRunning) {
                try {
                    serverSocket?.close()
                    serverSocket = ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress("0.0.0.0", PORT_PANEL))
                    }
                    while (isRunning) {
                        val clientSocket = serverSocket!!.accept()
                        handlePanelTransfer(clientSocket)
                    }
                } catch (e: Exception) {
                    try {
                        Thread.sleep(3000)
                    } catch (ex: InterruptedException) {
                        break
                    }
                }
            }
        }
    }

    private fun startFileServer() {
        CoroutineScope(Dispatchers.IO).launch {
            while (isRunning) {
                try {
                    fileServerSocket?.close()
                    fileServerSocket = ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress("0.0.0.0", PORT_FILE))
                    }
                    while (isRunning) {
                        val clientSocket = fileServerSocket!!.accept()
                        handleIncomingFile(clientSocket)
                    }
                } catch (e: Exception) {
                    try {
                        Thread.sleep(3000)
                    } catch (ex: InterruptedException) {
                        break
                    }
                }
            }
        }
    }

    private fun handleIncomingFile(clientSocket: Socket) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                clientSocket.soTimeout = 120000
                val dis = DataInputStream(BufferedInputStream(clientSocket.getInputStream()))
                val dos = DataOutputStream(BufferedOutputStream(clientSocket.getOutputStream()))

                val rawName = dis.readUTF().ifBlank { "gelen_dosya_${System.currentTimeMillis()}" }
                val safeName = rawName.replace(Regex("[\\/:*?\"<>|]"), "_")
                val fileSize = dis.readLong()

                val baseDir = getExternalFilesDir(null) ?: filesDir
                val targetDir = File(baseDir, "received_files")
                if (!targetDir.exists()) targetDir.mkdirs()

                val outFile = File(targetDir, safeName)
                FileOutputStream(outFile).use { fos ->
                    val buffer = ByteArray(65536)
                    var remaining = fileSize
                    while (remaining > 0L) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = dis.read(buffer, 0, toRead)
                        if (read == -1) break
                        fos.write(buffer, 0, read)
                        remaining -= read
                    }
                    fos.flush()
                }

                dos.writeUTF("OK")
                dos.flush()
                clientSocket.close()

                val broadcastIntent = Intent(ACTION_FILE_RECEIVED).apply {
                    setPackage(packageName)
                    putExtra(EXTRA_FILE_PATH, outFile.absolutePath)
                    putExtra(EXTRA_FILE_NAME, safeName)
                }
                sendBroadcast(broadcastIntent)

                Handler(Looper.getMainLooper()).post {
                    showDarkToast("📦 Dosya alındı: $safeName")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                try { clientSocket.close() } catch (_: Exception) {}
                Handler(Looper.getMainLooper()).post {
                    showDarkToast("❌ Dosya alım hatası: ${e.localizedMessage ?: "Bağlantı koptu"}")
                }
            }
        }
    }

    private fun android.util.JsonReader.readStr(): String {
        if (peek() == android.util.JsonToken.NULL) { nextNull(); return "" }
        return nextString()
    }

    private fun android.util.JsonReader.readInt(): Int {
        if (peek() == android.util.JsonToken.NULL) { nextNull(); return 0 }
        return try { nextInt() } catch (_: Exception) { 0 }
    }

    // Gelen veri dev bir metin olarak RAM'e yüklenmez; JsonReader ile parça parça okunur
    private fun handlePanelTransfer(clientSocket: Socket) {
        CoroutineScope(Dispatchers.IO).launch {
            var started = false
            try {
                clientSocket.soTimeout = 120000
                val rawIn = BufferedInputStream(clientSocket.getInputStream(), 65536)
                val reader = android.util.JsonReader(InputStreamReader(rawIn, Charsets.UTF_8))
                val dbHelper = DatabaseHelper.getInstance(applicationContext)
                var panelCount = 0
                var totalChannelsCount = 0

                reader.beginArray()
                started = true
                while (reader.hasNext()) {
                    reader.beginObject()
                    var pName = ""
                    var pType = ""
                    var pUrl = ""
                    var pIsActive = 1
                    var insertedId = -1L
                    val channelList = ArrayList<Channel>()

                    fun ensurePlaylist(): Long {
                        if (insertedId <= 0L) {
                            insertedId = dbHelper.insertPlaylist(
                                Playlist(id = 0, name = pName, type = pType, urlOrPath = pUrl, isActive = pIsActive)
                            )
                        }
                        return insertedId
                    }

                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "name" -> pName = reader.readStr()
                            "type" -> pType = reader.readStr()
                            "url" -> pUrl = reader.readStr()
                            "is_active" -> pIsActive = reader.readInt()
                            "channels" -> {
                                val plId = ensurePlaylist()
                                reader.beginArray()
                                while (reader.hasNext()) {
                                    reader.beginObject()
                                    var title = ""
                                    var streamUrl = ""
                                    var logoUrl = ""
                                    var groupTitle = "Genel"
                                    var contentTypeName = "LIVE"
                                    while (reader.hasNext()) {
                                        when (reader.nextName()) {
                                            "title" -> title = reader.readStr()
                                            "streamUrl" -> streamUrl = reader.readStr()
                                            "logoUrl" -> logoUrl = reader.readStr()
                                            "groupTitle" -> groupTitle = reader.readStr()
                                            "contentType" -> contentTypeName = reader.readStr()
                                            else -> reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                    val cType = try { ContentType.valueOf(contentTypeName) } catch (_: Exception) { ContentType.LIVE }
                                    channelList.add(
                                        Channel(
                                            id = 0,
                                            playlistId = plId,
                                            title = title,
                                            streamUrl = streamUrl,
                                            logoUrl = logoUrl,
                                            groupTitle = groupTitle.ifBlank { "Genel" },
                                            contentType = cType
                                        )
                                    )
                                }
                                reader.endArray()
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()

                    val finalId = ensurePlaylist()
                    if (finalId > 0 && channelList.isNotEmpty()) {
                        dbHelper.insertChannels(finalId, channelList)
                        totalChannelsCount += channelList.size
                    }
                    channelList.clear()
                    panelCount++
                }
                reader.endArray()

                // Gönderenin kalan baytlarını (bitiş işareti) boşalt; aksi halde bağlantı "reset" ile kapanıp OK kaybolabilir
                try {
                    clientSocket.soTimeout = 5000
                    val drain = ByteArray(1024)
                    while (rawIn.read(drain) != -1) { /* boşalt */ }
                } catch (_: Exception) {}

                val writer = PrintWriter(clientSocket.getOutputStream(), true)
                writer.println("OK")
                writer.flush()
                clientSocket.close()

                Handler(Looper.getMainLooper()).post {
                    showDarkToast("🚀 Başarılı! $panelCount Panel ve $totalChannelsCount Kanal Yüklendi.")
                }

            } catch (e: Exception) {
                e.printStackTrace()
                try { clientSocket.close() } catch (_: Exception) {}
                // Boş bağlantı (veri hiç gelmedi) sessizce kapatılır
                if (started || e !is java.io.EOFException) {
                    Handler(Looper.getMainLooper()).post {
                        showDarkToast("❌ Aktarım Hatası: Gelen veri parçalanmış veya bozuk.")
                    }
                }
            }
        }
    }

    private fun showDarkToast(message: String) {
        try {
            val toast = Toast(applicationContext)
            toast.duration = Toast.LENGTH_LONG
            val textView = TextView(applicationContext).apply {
                text = message
                setTextColor(Color.parseColor("#00E5FF"))
                setBackgroundColor(Color.parseColor("#161925"))
                setPadding(40, 30, 40, 30)
                textSize = 16f
            }
            toast.view = textView
            toast.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 100)
            toast.show()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        try { serverSocket?.close() } catch (_: Exception) {}
        try { fileServerSocket?.close() } catch (_: Exception) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null
}