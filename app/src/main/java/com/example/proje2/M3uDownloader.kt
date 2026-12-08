package com.example.proje2

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

object M3uDownloader {

    suspend fun fetchAndParseM3u(urlString: String): List<Channel> = withContext(Dispatchers.IO) {
        val channelList = mutableListOf<Channel>()
        try {
            val url = URL(urlString)
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 20000
            connection.readTimeout = 20000
            connection.connect()

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val inputStream = connection.inputStream
                val reader = BufferedReader(InputStreamReader(inputStream, "UTF-8"))

                var line: String? = reader.readLine()
                var currentTitle = ""
                var currentLogo = ""
                var currentGroup = "Genel"
                var streamUrl = ""

                val trLocale = Locale("tr", "TR")

                while (line != null) {
                    line = line.trim()
                    if (line.startsWith("#EXTINF:")) {
                        currentTitle = extractTitle(line)
                        currentLogo = extractAttribute(line, "tvg-logo") ?: ""
                        currentGroup = extractAttribute(line, "group-title")
                            ?: extractAttribute(line, "tvg-group")
                                    ?: "Genel"
                    } else if (line.isNotEmpty() && !line.startsWith("#")) {
                        streamUrl = line
                        if (streamUrl.isNotEmpty() && currentTitle.isNotEmpty()) {

                            val lowerUrl = streamUrl.lowercase(trLocale)
                            val lowerGroup = currentGroup.lowercase(trLocale)
                            val lowerTitle = currentTitle.lowercase(trLocale)

                            // KESİN VE AKILLI AYRIŞTIRMA MANTIĞI
                            val contentType = when {
                                // 1. Dizi / Series Kontrolü (Grup adında, URL'de veya başlıktaki dizi ifadeleri)
                                lowerUrl.contains("/series/") ||
                                        lowerGroup.contains("dizi") ||
                                        lowerGroup.contains("series") ||
                                        lowerGroup.contains("sezon") ||
                                        lowerGroup.contains("season") ||
                                        Regex("(?i)\\bs\\d+\\s*e\\d+\\b").containsMatchIn(currentTitle) -> ContentType.SERIES

                                // 2. Film / VOD / Sinema Kontrolü (URL, grup adı veya başlıkta film/sinema geçiyorsa)
                                lowerUrl.contains("/movie/") ||
                                        lowerUrl.endsWith(".mp4") ||
                                        lowerUrl.endsWith(".mkv") ||
                                        lowerUrl.endsWith(".avi") ||
                                        lowerGroup.contains("film") ||
                                        lowerGroup.contains("movie") ||
                                        lowerGroup.contains("vod") ||
                                        lowerGroup.contains("sinema") ||
                                        lowerGroup.contains("boxoffice") ||
                                        lowerTitle.contains("film") ||
                                        lowerTitle.contains("movie") ||
                                        lowerTitle.contains("sinema") -> ContentType.MOVIE

                                // 3. Geri kalan gerçek canlı kanallar Canlı TV (Live)
                                else -> ContentType.LIVE
                            }

                            channelList.add(
                                Channel(
                                    title = currentTitle,
                                    streamUrl = streamUrl,
                                    groupTitle = currentGroup.ifEmpty { "Genel" },
                                    logo = currentLogo,
                                    contentType = contentType,
                                    logoUrl = currentLogo,
                                    seriesName = if (contentType == ContentType.SERIES) currentTitle else null
                                )
                            )
                        }
                        currentTitle = ""
                        currentGroup = "Genel"
                        currentLogo = ""
                    }
                    line = reader.readLine()
                }
                reader.close()
                inputStream.close()
            }
        } catch (e: Exception) {
            Log.e("M3uDownloader", "Sunucudan veri çekme hatası: ${e.message}")
        }
        return@withContext channelList
    }

    private fun extractTitle(extinf: String): String {
        val lastComma = extinf.lastIndexOf(',')
        return if (lastComma != -1 && lastComma < extinf.length - 1) {
            extinf.substring(lastComma + 1).trim()
        } else {
            "Bilinmeyen İçerik"
        }
    }

    private fun extractAttribute(extinf: String, attr: String): String? {
        val patterns = listOf(
            "$attr=\"([^\"]*)\"",
            "$attr='([^']*)'"
        )
        for (pattern in patterns) {
            val regex = pattern.toRegex(RegexOption.IGNORE_CASE)
            val matchResult = regex.find(extinf)
            if (matchResult != null) {
                return matchResult.groups.get(1)?.value
            }
        }
        return null
    }
}