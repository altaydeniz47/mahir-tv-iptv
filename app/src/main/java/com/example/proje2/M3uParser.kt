package com.example.proje2

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class M3uParser {

    fun parse(inputStream: InputStream): List<Channel> {
        return parseReader(BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8), 65536))
    }

    companion object {
        private val TR_LOCALE = Locale("tr", "TR")
        private val RX_MEDIA_EXT = Regex(".*\\.(ts|mp4|mkv|avi|m3u8)$", RegexOption.IGNORE_CASE)
        private val RX_BINARY_CTRL = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")
        private val RX_NON_ALNUM_TR = Regex("[^a-z0-9ğüşıöç]")
        private val RX_724 = Regex("7\\s*[/\\\\.\\-]?\\s*24")
        private val RX_247 = Regex("24\\s*[/\\\\.\\-]?\\s*7")

        private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
            @Volatile
            var bytesRead: Long = 0L
                private set

            override fun read(): Int {
                val b = super.read()
                if (b != -1) bytesRead++
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n > 0) bytesRead += n
                return n
            }
        }

        private fun cleanEncoding(input: String?): String {
            if (input.isNullOrBlank()) return ""
            // Bozuk UTF-8 karakteri yoksa gereksiz replace/String tahsisi yapma
            if (input.indexOf('Ã') == -1 && input.indexOf('Å') == -1 && input.indexOf('Ä') == -1 && input.indexOf('â') == -1) {
                return input
            }
            return try {
                input
                    .replace("â€™", "'")
                    .replace("â€œ", "\"")
                    .replace("â€", "\"")
                    .replace("Ãœ", "Ü")
                    .replace("Ã¼", "ü")
                    .replace("ÅŸ", "ş")
                    .replace("Åž", "Ş")
                    .replace("Ä°", "İ")
                    .replace("Ä±", "ı")
                    .replace("Ã–", "Ö")
                    .replace("Ã¶", "ö")
                    .replace("Ã‡", "Ç")
                    .replace("Ã§", "ç")
                    .replace("ÄŸ", "ğ")
                    .replace("Äž", "Ğ")
            } catch (_: Exception) {
                input
            }
        }

        private fun openConnectionSafely(urlString: String): HttpURLConnection {
            val url = URL(urlString)
            val conn = url.openConnection()

            if (conn is HttpsURLConnection) {
                try {
                    val trustAllCerts = arrayOf<TrustManager>(object : X509TrustManager {
                        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                    })
                    val sc = SSLContext.getInstance("SSL")
                    sc.init(null, trustAllCerts, java.security.SecureRandom())
                    conn.sslSocketFactory = sc.socketFactory
                    conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            val httpConn = conn as HttpURLConnection
            // Bot korumasını aşmak için uygulama kimliği
            httpConn.setRequestProperty("User-Agent", "IPTVSmartersPro")
            httpConn.setRequestProperty("Accept", "*/*")
            httpConn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            httpConn.setRequestProperty("Accept-Encoding", "gzip")
            httpConn.setRequestProperty("Connection", "keep-alive")
            httpConn.setRequestProperty("Upgrade-Insecure-Requests", "1")

            httpConn.instanceFollowRedirects = true
            httpConn.connectTimeout = 120000
            httpConn.readTimeout = 120000
            httpConn.requestMethod = "GET"

            return httpConn
        }

        fun parseFromUrl(
            urlString: String,
            onProgress: (percent: Int, live: Int, movies: Int, series: Int) -> Unit
        ): List<Channel> {
            var currentUrl = urlString.trim()

            val urlWithoutQuery = currentUrl.substringBefore("?")
            if (urlWithoutQuery.matches(RX_MEDIA_EXT) && !currentUrl.contains("get.php", ignoreCase = true)) {
                val parts = urlWithoutQuery.split("/")
                if (parts.size >= 5) {
                    val pass = parts[parts.size - 2]
                    val user = parts[parts.size - 3]
                    val searchStr = "/$user/$pass/"
                    val baseUrlEndIndex = currentUrl.indexOf(searchStr)

                    if (baseUrlEndIndex != -1) {
                        val baseUrl = currentUrl.substring(0, baseUrlEndIndex)
                        currentUrl = "$baseUrl/get.php?username=$user&password=$pass&type=m3u_plus&output=ts"
                    }
                }
            }

            if (currentUrl.contains("get.php", ignoreCase = true)) {
                if (!currentUrl.contains("type=m3u", ignoreCase = true) && !currentUrl.contains("output=m3u", ignoreCase = true)) {
                    currentUrl += if (currentUrl.contains("?")) "&type=m3u" else "?type=m3u"
                }
                if (!currentUrl.contains("output=")) {
                    currentUrl += "&output=ts"
                }
            }

            val channels = ArrayList<Channel>(1024)
            var conn: HttpURLConnection? = null

            try {
                onProgress(5, 0, 0, 0)
                conn = openConnectionSafely(currentUrl)

                var responseCode = conn.responseCode

                if (responseCode == HttpURLConnection.HTTP_MOVED_TEMP ||
                    responseCode == HttpURLConnection.HTTP_MOVED_PERM ||
                    responseCode == HttpURLConnection.HTTP_SEE_OTHER
                ) {
                    val newUrl = conn.getHeaderField("Location")
                    if (newUrl != null) {
                        conn.disconnect()
                        conn = openConnectionSafely(newUrl)
                        responseCode = conn.responseCode
                    }
                }

                if (responseCode != HttpURLConnection.HTTP_OK) {
                    throw Exception("Sunucu isteği reddetti veya hata kodu döndürdü: $responseCode")
                }

                onProgress(15, 0, 0, 0)

                val totalBytes = conn.contentLengthLong
                val rawStream = try {
                    conn.inputStream
                } catch (e: Exception) {
                    conn.errorStream ?: throw Exception("Akış alınamadı: ${e.message}")
                }

                val countingStream = CountingInputStream(BufferedInputStream(rawStream, 65536))
                val encoding = conn.contentEncoding
                val decodedStream: InputStream = if (encoding != null && encoding.contains("gzip", ignoreCase = true)) {
                    GZIPInputStream(countingStream, 65536)
                } else {
                    countingStream
                }

                // Tüm dosyayı RAM'e yüklemeden satır satır okuyarak OutOfMemoryError hatasını önler
                BufferedReader(InputStreamReader(decodedStream, Charsets.UTF_8), 65536).use { reader ->
                    var currentTitle = ""
                    var currentGroup = "Genel"
                    var currentLogo = ""

                    var liveCount = 0
                    var movieCount = 0
                    var seriesCount = 0
                    var lineIndex = 0
                    var checkedHeaderBinary = false

                    var line = reader.readLine()
                    while (line != null) {
                        val trimmed = line.trim()

                        if (!checkedHeaderBinary && trimmed.isNotEmpty()) {
                            checkedHeaderBinary = true
                            if (trimmed.take(50).contains(RX_BINARY_CTRL)) {
                                throw Exception("Bu adres bir oynatma listesi değil, tekil bir video yayını içeriyor. Lütfen geçerli bir panel bilgisi girin.")
                            }
                        }

                        if (trimmed.startsWith("#EXTGRP:", ignoreCase = true)) {
                            currentGroup = cleanEncoding(trimmed.substringAfter("#EXTGRP:").trim())
                        } else if (trimmed.startsWith("#EXTINF:", ignoreCase = true)) {
                            val rawTitle = if (trimmed.contains(",")) {
                                trimmed.substringAfterLast(",").trim()
                            } else {
                                "İsimsiz İçerik"
                            }
                            currentTitle = cleanEncoding(rawTitle)

                            val rawGroup = when {
                                trimmed.contains("group-title=\"", ignoreCase = true) ->
                                    trimmed.substringAfter("group-title=\"").substringBefore("\"")
                                trimmed.contains("group-title=", ignoreCase = true) ->
                                    trimmed.substringAfter("group-title=").substringBefore(" ")
                                trimmed.contains("tvg-group=\"", ignoreCase = true) ->
                                    trimmed.substringAfter("tvg-group=\"").substringBefore("\"")
                                trimmed.contains("group=\"", ignoreCase = true) ->
                                    trimmed.substringAfter("group=\"").substringBefore("\"")
                                else -> ""
                            }

                            currentGroup = if (rawGroup.isNotBlank()) {
                                cleanEncoding(rawGroup)
                            } else {
                                "Genel"
                            }

                            currentLogo = if (trimmed.contains("tvg-logo=\"", ignoreCase = true)) {
                                trimmed.substringAfter("tvg-logo=\"").substringBefore("\"")
                            } else {
                                ""
                            }
                        } else if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                            val lowerUrl = trimmed.lowercase(Locale.US)
                            var finalGroup = currentGroup

                            if (finalGroup.equals("Genel", ignoreCase = true)) {
                                val lowerTitleFallback = currentTitle.lowercase(TR_LOCALE)
                                finalGroup = when {
                                    lowerTitleFallback.contains("aksiyon") -> "Aksiyon Filmleri"
                                    lowerTitleFallback.contains("komedi") -> "Komedi Filmleri"
                                    lowerTitleFallback.contains("korku") || lowerTitleFallback.contains("gerilim") -> "Korku & Gerilim"
                                    lowerTitleFallback.contains("animasyon") -> "Animasyon"
                                    lowerTitleFallback.contains("dram") -> "Dram Filmleri"
                                    lowerUrl.contains("/movie/") -> "VOD Filmler"
                                    lowerUrl.contains("/series/") -> "Diziler"
                                    else -> "Genel"
                                }
                            }

                            val combinedText = "$currentTitle $finalGroup $currentGroup".lowercase(TR_LOCALE)
                            val paddedText = " " + RX_NON_ALNUM_TR.replace(combinedText, " ") + " "

                            val isLiveUrl = lowerUrl.contains("/live/")
                            val isExplicitLiveKeyword = paddedText.contains(" bot ") ||
                                    paddedText.contains(" botlar ") ||
                                    paddedText.contains(" live ") ||
                                    paddedText.contains(" canli ") ||
                                    paddedText.contains(" canlı ") ||
                                    paddedText.contains(" surekli ") ||
                                    combinedText.contains("maxim") ||
                                    combinedText.contains("animus") ||
                                    combinedText.contains("724") ||
                                    combinedText.contains("247") ||
                                    RX_724.containsMatchIn(combinedText) ||
                                    RX_247.containsMatchIn(combinedText)

                            val isMovieUrl = lowerUrl.contains("/movie/") || lowerUrl.contains("/vod/") ||
                                    lowerUrl.endsWith(".mp4") || lowerUrl.endsWith(".mkv") ||
                                    lowerUrl.endsWith(".avi") || lowerUrl.endsWith(".m4v")

                            val isSeriesUrl = lowerUrl.contains("/series/")
                            val isSeriesKeyword = paddedText.contains(" dizi ") || paddedText.contains(" diziler ") ||
                                    paddedText.contains(" series ") || paddedText.contains(" sezon ") ||
                                    paddedText.contains(" season ") || paddedText.contains(" bolum ") ||
                                    paddedText.contains(" bölüm ") || finalGroup == "Diziler"

                            val currentType = when {
                                isLiveUrl -> {
                                    liveCount++
                                    ContentType.LIVE
                                }
                                isExplicitLiveKeyword -> {
                                    liveCount++
                                    ContentType.LIVE
                                }
                                isSeriesUrl -> {
                                    seriesCount++
                                    ContentType.SERIES
                                }
                                isMovieUrl -> {
                                    movieCount++
                                    ContentType.MOVIE
                                }
                                isSeriesKeyword -> {
                                    seriesCount++
                                    ContentType.SERIES
                                }
                                else -> {
                                    liveCount++
                                    ContentType.LIVE
                                }
                            }

                            if (currentTitle.isNotEmpty()) {
                                channels.add(
                                    Channel(
                                        title = currentTitle,
                                        streamUrl = trimmed,
                                        groupTitle = finalGroup,
                                        logo = currentLogo,
                                        contentType = currentType,
                                        logoUrl = currentLogo
                                    )
                                )
                            }
                            currentTitle = ""
                        }

                        lineIndex++
                        if (lineIndex % 250 == 0) {
                            val pct = if (totalBytes > 0L) {
                                (15 + ((countingStream.bytesRead * 84L) / totalBytes).toInt()).coerceIn(15, 99)
                            } else {
                                (15 + (lineIndex / 400)).coerceIn(15, 95)
                            }
                            onProgress(pct, liveCount, movieCount, seriesCount)
                        }

                        line = reader.readLine()
                    }
                }

                onProgress(100, channels.count { it.contentType == ContentType.LIVE },
                    channels.count { it.contentType == ContentType.MOVIE },
                    channels.count { it.contentType == ContentType.SERIES })

            } catch (e: Exception) {
                e.printStackTrace()
                throw Exception("Bağlantı Hatası: ${e.localizedMessage ?: e.toString()}")
            } finally {
                conn?.disconnect()
            }

            return channels
        }

        private fun parseReader(reader: BufferedReader): List<Channel> {
            val channels = ArrayList<Channel>(512)
            try {
                var line: String? = reader.readLine()
                var currentTitle = ""
                var currentGroup = "Genel"
                var currentLogo = ""

                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("#EXTGRP:", ignoreCase = true)) {
                        currentGroup = cleanEncoding(trimmed.substringAfter("#EXTGRP:").trim())
                    } else if (trimmed.startsWith("#EXTINF:", ignoreCase = true)) {
                        val rawTitle = if (trimmed.contains(",")) trimmed.substringAfterLast(",").trim() else "İsimsiz İçerik"
                        currentTitle = cleanEncoding(rawTitle)
                        val rawGroup = when {
                            trimmed.contains("group-title=\"", ignoreCase = true) ->
                                trimmed.substringAfter("group-title=\"").substringBefore("\"")
                            trimmed.contains("tvg-group=\"", ignoreCase = true) ->
                                trimmed.substringAfter("tvg-group=\"").substringBefore("\"")
                            else -> currentGroup
                        }
                        currentGroup = cleanEncoding(rawGroup)
                        currentLogo = if (trimmed.contains("tvg-logo=\"", ignoreCase = true))
                            trimmed.substringAfter("tvg-logo=\"").substringBefore("\"") else ""
                    } else if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                        val lowerUrl = trimmed.lowercase(Locale.US)
                        var finalGroup = currentGroup

                        if (finalGroup.equals("Genel", ignoreCase = true)) {
                            val lowerTitleFallback = currentTitle.lowercase(TR_LOCALE)
                            when {
                                lowerTitleFallback.contains("aksiyon") -> finalGroup = "Aksiyon Filmleri"
                                lowerTitleFallback.contains("komedi") -> finalGroup = "Komedi Filmleri"
                                lowerUrl.contains("/movie/") -> finalGroup = "VOD Filmler"
                                lowerUrl.contains("/series/") -> finalGroup = "Diziler"
                            }
                        }

                        val combinedText = "$currentTitle $finalGroup $currentGroup".lowercase(TR_LOCALE)
                        val paddedText = " " + RX_NON_ALNUM_TR.replace(combinedText, " ") + " "

                        val isLiveUrl = lowerUrl.contains("/live/")
                        val isExplicitLiveKeyword = paddedText.contains(" bot ") ||
                                paddedText.contains(" botlar ") ||
                                paddedText.contains(" live ") ||
                                paddedText.contains(" canli ") ||
                                paddedText.contains(" canlı ") ||
                                paddedText.contains(" surekli ") ||
                                combinedText.contains("maxim") ||
                                combinedText.contains("animus") ||
                                combinedText.contains("724") ||
                                combinedText.contains("247") ||
                                RX_724.containsMatchIn(combinedText) ||
                                RX_247.containsMatchIn(combinedText)

                        val isMovieUrl = lowerUrl.contains("/movie/") || lowerUrl.contains("/vod/") ||
                                lowerUrl.endsWith(".mp4") || lowerUrl.endsWith(".mkv") ||
                                lowerUrl.endsWith(".avi") || lowerUrl.endsWith(".m4v")

                        val isSeriesUrl = lowerUrl.contains("/series/")
                        val isSeriesKeyword = paddedText.contains(" dizi ") || paddedText.contains(" diziler ") ||
                                paddedText.contains(" series ") || paddedText.contains(" sezon ") ||
                                paddedText.contains(" season ") || paddedText.contains(" bolum ") ||
                                paddedText.contains(" bölüm ") || finalGroup == "Diziler"

                        val currentType = when {
                            isLiveUrl -> ContentType.LIVE
                            isExplicitLiveKeyword -> ContentType.LIVE
                            isSeriesUrl -> ContentType.SERIES
                            isMovieUrl -> ContentType.MOVIE
                            isSeriesKeyword -> ContentType.SERIES
                            else -> ContentType.LIVE
                        }

                        if (currentTitle.isNotEmpty()) {
                            channels.add(
                                Channel(
                                    title = currentTitle,
                                    streamUrl = trimmed,
                                    groupTitle = finalGroup.ifEmpty { "Genel" },
                                    logo = currentLogo,
                                    contentType = currentType,
                                    logoUrl = currentLogo
                                )
                            )
                        }
                        currentTitle = ""
                    }
                    line = reader.readLine()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            return channels
        }
    }
}
