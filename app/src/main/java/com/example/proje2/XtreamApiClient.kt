package com.example.proje2

import android.content.Context
import android.util.Base64
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.TimeZone
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class EpgProgram(
    val title: String,
    val startTime: String,
    val endTime: String,
    val description: String = "",
    val startTimestampSec: Long = 0L,
    val stopTimestampSec: Long = 0L,
    val hasArchive: Boolean = false
)

data class SeriesDetailsResult(
    val episodes: List<Channel> = emptyList(),
    val plot: String = "",
    val rating: String = "",
    val genre: String = "",
    val releaseDate: String = "",
    val cover: String = ""
)

data class XtreamAccountInfo(
    val status: String,
    val expDate: String,
    val activeCons: Int,
    val maxConnections: Int,
    val isTrial: Boolean = false
)

class XtreamApiClient {

    companion object {
        private val seriesDetailsCache = mutableMapOf<String, SeriesDetailsResult>()
        private val seriesNameToIdCache = mutableMapOf<String, Map<String, String>>()
        private val epgCache = mutableMapOf<String, Pair<Long, List<EpgProgram>>>()
        private val fullEpgCache = mutableMapOf<String, Pair<Long, List<EpgProgram>>>()
        private val accountInfoCache = mutableMapOf<String, Pair<Long, XtreamAccountInfo>>()

        private val trustAllVerifier = HostnameVerifier { _, _ -> true }
        private val trustAllSocketFactory: SSLSocketFactory? by lazy {
            try {
                val trustAllCerts = arrayOf<TrustManager>(object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                })
                val sc = SSLContext.getInstance("SSL")
                sc.init(null, trustAllCerts, SecureRandom())
                sc.socketFactory
            } catch (_: Exception) {
                null
            }
        }

        private data class ParsedXmltv(
            val nameToId: Map<String, String>,
            val programs: Map<String, List<EpgProgram>>
        )

        private val xmltvPanelCache = mutableMapOf<String, Pair<Long, ParsedXmltv>>()
        private val xmltvCacheLock = Any()

        fun getEpgCacheTtlMs(context: Context): Long {
            val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            return when (prefs.getInt("epg_update_interval_index", 0)) {
                0 -> 2L * 3600L * 1000L           // 2 Saatte Bir
                1 -> 24L * 3600L * 1000L          // Günlük
                2 -> 7L * 24L * 3600L * 1000L     // Haftalık
                3 -> 30L * 24L * 3600L * 1000L    // Aylık
                else -> 2L * 3600L * 1000L
            }
        }

        fun clearEpgCache() {
            epgCache.clear()
            fullEpgCache.clear()
            synchronized(xmltvCacheLock) {
                xmltvPanelCache.clear()
            }
        }

        fun clearPanelEpgCache(playlistId: Long) {
            synchronized(xmltvCacheLock) {
                val keysToRemove = xmltvPanelCache.keys.filter { it.startsWith("panel_${playlistId}_") }
                keysToRemove.forEach { xmltvPanelCache.remove(it) }
            }
            epgCache.clear()
            fullEpgCache.clear()
        }
    }

    fun fetchAccountInfo(fullUrl: String, forceRefresh: Boolean = false): XtreamAccountInfo? {
        if (fullUrl.isBlank() || fullUrl.trim().startsWith("stalker://", ignoreCase = true)) return null
        val credentials = parseXtreamUrl(fullUrl) ?: return null
        val serverUrl = credentials.first
        val username = credentials.second
        val password = credentials.third
        if (serverUrl.isBlank() || username.isBlank() || password.isBlank()) return null

        val cacheKey = "${serverUrl}_$username"
        val nowMs = System.currentTimeMillis()
        if (!forceRefresh) {
            synchronized(accountInfoCache) {
                accountInfoCache[cacheKey]?.let { (savedAt, info) ->
                    if (nowMs - savedAt < 30_000L) return info
                }
            }
        }

        return try {
            val apiUrl = "$serverUrl/player_api.php?username=$username&password=$password"
            val response = executeGet(apiUrl, 0, 5000, 6000).removePrefix("\uFEFF").trim()
            if (response.isBlank() || !response.startsWith("{")) return null

            val root = JSONObject(response)
            val userInfo = root.optJSONObject("user_info") ?: return null
            val status = userInfo.optString("status", "").trim().ifBlank { "Active" }
            val rawExp = userInfo.optString("exp_date", "").trim()
            val expSec = parseTimestampSeconds(rawExp)
            val expFormatted = if (expSec > 0L) {
                SimpleDateFormat("dd.MM.yyyy", Locale("tr", "TR")).format(Date(expSec * 1000L))
            } else if (rawExp.isBlank() || rawExp.equals("null", true) || rawExp == "0") {
                "Süresiz"
            } else {
                rawExp
            }

            val activeCons = userInfo.optString("active_cons", "0").trim().toIntOrNull()
                ?: userInfo.optInt("active_cons", 0)
            val maxCons = userInfo.optString("max_connections", "1").trim().toIntOrNull()
                ?: userInfo.optInt("max_connections", 1)
            val isTrial = userInfo.optString("is_trial", "0").trim() == "1"

            val info = XtreamAccountInfo(
                status = status,
                expDate = expFormatted,
                activeCons = activeCons.coerceAtLeast(0),
                maxConnections = maxCons.coerceAtLeast(1),
                isTrial = isTrial
            )
            synchronized(accountInfoCache) {
                accountInfoCache[cacheKey] = Pair(nowMs, info)
            }
            info
        } catch (_: Exception) {
            null
        }
    }

    private fun parseTimestampSeconds(rawValue: String?): Long {
        val raw = rawValue?.trim() ?: return 0L
        if (raw.isEmpty() || raw.equals("null", ignoreCase = true) || raw == "0") return 0L

        raw.toLongOrNull()?.let { numeric ->
            if (numeric <= 0L) return 0L
            return if (numeric > 10_000_000_000L) numeric / 1000L else numeric
        }

        val formats = arrayOf(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd",
            "dd.MM.yyyy HH:mm:ss",
            "dd.MM.yyyy"
        )
        for (pattern in formats) {
            try {
                val parsed = SimpleDateFormat(pattern, Locale.US).parse(raw)
                if (parsed != null && parsed.time > 0L) {
                    return parsed.time / 1000L
                }
            } catch (_: Exception) {}
        }
        return 0L
    }

    private fun extractTimestampFromJson(obj: JSONObject?, vararg keys: String): Long {
        if (obj == null) return 0L
        for (key in keys) {
            if (!obj.has(key)) continue
            val ts = parseTimestampSeconds(obj.optString(key, ""))
            if (ts > 0L) return ts
        }
        return 0L
    }

    fun buildCatchUpUrl(fullUrl: String, streamUrl: String, startTimestampSec: Long, stopTimestampSec: Long): String? {
        if (startTimestampSec <= 0L) return null
        val credentials = parseXtreamUrl(fullUrl) ?: return null
        val serverUrl = credentials.first
        val username = credentials.second
        val password = credentials.third

        val streamId = streamUrl.substringAfterLast("/")
            .substringBefore(".")
            .substringBefore("?")
            .trim()
        if (streamId.isBlank() || !streamId.all { it.isDigit() }) return null

        val marginMin = SystemSettingsManager.getEffectiveCatchUpMarginMin().toLong()
        val adjustedStartSec = (startTimestampSec - marginMin * 60L).coerceAtLeast(1L)
        val durationMinutes = if (stopTimestampSec > adjustedStartSec) {
            ((stopTimestampSec - adjustedStartSec) / 60L).coerceIn(1L, 720L)
        } else {
            (60L + marginMin).coerceIn(1L, 720L)
        }

        val startFmt = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US).format(Date(adjustedStartSec * 1000L))
        return "$serverUrl/timeshift/$username/$password/$durationMinutes/$startFmt/$streamId.ts"
    }

    // Panel EPG'sinde now_playing=1 olan yayının saati cihaz saatiyle tutmuyorsa otomatik saat farkını (tam saat) hesaplar
    private fun detectAutoTimeShiftSec(listings: JSONArray, nowSec: Long, manualShiftHours: Int): Long {
        if (manualShiftHours != 0) return manualShiftHours * 3600L
        for (i in 0 until listings.length()) {
            val item = listings.optJSONObject(i) ?: continue
            val isNow = item.optInt("now_playing", 0) == 1 ||
                    item.optString("now_playing", "0").trim() == "1"
            if (!isNow) continue
            val rawStart = item.optLong("start_timestamp", 0L).let {
                if (it > 0L) it else parseTimestampSeconds(item.optString("start", ""))
            }
            val rawStop = item.optLong("stop_timestamp", 0L).let {
                if (it > 0L) it else parseTimestampSeconds(item.optString("end", ""))
            }
            if (rawStart <= 0L || rawStop <= rawStart) continue
            if (nowSec in rawStart..rawStop) return 0L
            val mid = (rawStart + rawStop) / 2L
            val diffHours = Math.round((nowSec - mid).toDouble() / 3600.0).toInt().coerceIn(-12, 12)
            return diffHours * 3600L
        }
        return 0L
    }

    fun getFullEpgWithArchive(fullUrl: String, streamUrl: String, timeShiftHours: Int = 0, cacheTtlMs: Long = 600_000L): List<EpgProgram> {
        val allPrograms = mutableListOf<EpgProgram>()
        try {
            val credentials = parseXtreamUrl(fullUrl) ?: return getShortEpg(fullUrl, streamUrl, timeShiftHours)
            val serverUrl = credentials.first
            val username = credentials.second
            val password = credentials.third

            val streamId = streamUrl.substringAfterLast("/").substringBefore(".").substringBefore("?").trim()
            if (streamId.isBlank() || !streamId.all { it.isDigit() }) return emptyList()

            val cacheKey = "full_${serverUrl}_${streamId}_$timeShiftHours"
            val nowMs = System.currentTimeMillis()
            fullEpgCache[cacheKey]?.let { (savedTime, cachedList) ->
                if (nowMs - savedTime < cacheTtlMs) {
                    return cachedList
                }
            }

            val apiUrl = "$serverUrl/player_api.php?username=$username&password=$password&action=get_simple_data_table&stream_id=$streamId"
            val response = executeGet(apiUrl).removePrefix("\uFEFF").trim()
            if (response.isBlank() || !response.startsWith("{")) {
                return getShortEpg(fullUrl, streamUrl, timeShiftHours)
            }

            val jsonObj = JSONObject(response)
            val listings = jsonObj.optJSONArray("epg_listings")
                ?: return getShortEpg(fullUrl, streamUrl, timeShiftHours)

            val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
            val dayFormat = SimpleDateFormat("dd.MM", Locale.getDefault())
            val todayStr = dayFormat.format(Date(nowMs))
            val shiftSec = detectAutoTimeShiftSec(listings, nowMs / 1000L, timeShiftHours)

            for (i in 0 until listings.length()) {
                val item = listings.optJSONObject(i) ?: continue
                val rawTitle = item.optString("title", "").trim()
                val title = decodeBase64Safe(rawTitle).ifBlank { rawTitle }
                if (title.isBlank()) continue

                val rawDesc = item.optString("description", "").trim()
                val desc = decodeBase64Safe(rawDesc)

                val rawStartTs = item.optLong("start_timestamp", 0L).let {
                    if (it > 0L) it else parseTimestampSeconds(item.optString("start", ""))
                }
                val rawStopTs = item.optLong("stop_timestamp", 0L).let {
                    if (it > 0L) it else parseTimestampSeconds(item.optString("end", ""))
                }
                val startTs = if (rawStartTs > 0L) rawStartTs + shiftSec else 0L
                val stopTs = if (rawStopTs > 0L) rawStopTs + shiftSec else 0L
                val hasArch = item.optInt("has_archive", 0) == 1 ||
                        item.optString("has_archive", "0").trim() == "1"

                val startStr = if (startTs > 0L) {
                    val d = Date(startTs * 1000L)
                    val dayPart = dayFormat.format(d)
                    val hmPart = timeFormat.format(d)
                    if (dayPart == todayStr) hmPart else "$dayPart $hmPart"
                } else {
                    item.optString("start", "").substringAfter(" ").take(5)
                }

                val endStr = if (stopTs > 0L) {
                    timeFormat.format(Date(stopTs * 1000L))
                } else {
                    item.optString("end", "").substringAfter(" ").take(5)
                }

                allPrograms.add(
                    EpgProgram(
                        title = title,
                        startTime = startStr,
                        endTime = endStr,
                        description = desc,
                        startTimestampSec = startTs,
                        stopTimestampSec = stopTs,
                        hasArchive = hasArch
                    )
                )
            }

            if (allPrograms.isEmpty()) {
                return getShortEpg(fullUrl, streamUrl, timeShiftHours)
            }

            val nowSec = nowMs / 1000L
            val pastList = allPrograms.filter { it.stopTimestampSec > 0L && it.stopTimestampSec <= nowSec }.takeLast(18)
            val currentAndFuture = allPrograms.filter { it.stopTimestampSec == 0L || it.stopTimestampSec > nowSec }.take(10)
            val combined = (pastList + currentAndFuture).ifEmpty { allPrograms.takeLast(20) }

            fullEpgCache[cacheKey] = Pair(nowMs, combined)
            return combined
        } catch (e: Exception) {
            e.printStackTrace()
            return getShortEpg(fullUrl, streamUrl, timeShiftHours)
        }
    }

    fun getShortEpg(fullUrl: String, streamUrl: String, timeShiftHours: Int = 0, cacheTtlMs: Long = 600_000L): List<EpgProgram> {
        val result = mutableListOf<EpgProgram>()
        try {
            val credentials = parseXtreamUrl(fullUrl) ?: return result
            val serverUrl = credentials.first
            val username = credentials.second
            val password = credentials.third

            val streamId = streamUrl.substringAfterLast("/").substringBefore(".").substringBefore("?").trim()
            if (streamId.isBlank() || !streamId.all { it.isDigit() }) return result

            val cacheKey = "${serverUrl}_${streamId}_$timeShiftHours"
            val nowMs = System.currentTimeMillis()
            epgCache[cacheKey]?.let { (savedTime, cachedList) ->
                if (nowMs - savedTime < cacheTtlMs) {
                    return cachedList
                }
            }

            val apiUrl = "$serverUrl/player_api.php?username=$username&password=$password&action=get_short_epg&stream_id=$streamId&limit=16"
            val response = executeGet(apiUrl, 0, 4500, 6000).removePrefix("\uFEFF").trim()
            if (response.isBlank() || !response.startsWith("{")) return result

            val jsonObj = JSONObject(response)
            val listings = jsonObj.optJSONArray("epg_listings") ?: return result
            val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
            val shiftSec = detectAutoTimeShiftSec(listings, nowMs / 1000L, timeShiftHours)

            for (i in 0 until listings.length()) {
                val item = listings.optJSONObject(i) ?: continue
                val rawTitle = item.optString("title", "").trim()
                val title = decodeBase64Safe(rawTitle).ifBlank { rawTitle }
                if (title.isBlank()) continue

                val rawDesc = item.optString("description", "").trim()
                val desc = decodeBase64Safe(rawDesc)

                val rawStartTs = item.optLong("start_timestamp", 0L).let {
                    if (it > 0L) it else parseTimestampSeconds(item.optString("start", ""))
                }
                val rawStopTs = item.optLong("stop_timestamp", 0L).let {
                    if (it > 0L) it else parseTimestampSeconds(item.optString("end", ""))
                }
                val startTs = if (rawStartTs > 0L) rawStartTs + shiftSec else 0L
                val stopTs = if (rawStopTs > 0L) rawStopTs + shiftSec else 0L
                val hasArch = item.optInt("has_archive", 0) == 1 ||
                        item.optString("has_archive", "0").trim() == "1"

                val startStr = if (startTs > 0L) {
                    timeFormat.format(Date(startTs * 1000L))
                } else {
                    item.optString("start", "").substringAfter(" ").take(5)
                }

                val endStr = if (stopTs > 0L) {
                    timeFormat.format(Date(stopTs * 1000L))
                } else {
                    item.optString("end", "").substringAfter(" ").take(5)
                }

                result.add(
                    EpgProgram(
                        title = title,
                        startTime = startStr,
                        endTime = endStr,
                        description = desc,
                        startTimestampSec = startTs,
                        stopTimestampSec = stopTs,
                        hasArchive = hasArch
                    )
                )
            }

            if (result.isNotEmpty()) {
                epgCache[cacheKey] = Pair(nowMs, result)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return result
    }


    /**
     * Her panelin kendi EPG sistemini bağımsız olarak çalıştırır:
     * 1) Panele özel cihazdan yüklenen XML/XML.GZ dosyası
     * 2) Panele özel XMLTV URL adresi
     * 3) Genel özel XMLTV URL (varsa)
     * 4) Panelin kendi yerleşik Xtream EPG sunucusu
     */
    fun getPanelEpgForChannel(
        context: Context,
        playlistId: Long,
        playlistUrl: String,
        channelTitle: String,
        streamUrl: String,
        timeShiftHours: Int = 0,
        fullWithArchive: Boolean = false
    ): List<EpgProgram> {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val ttlMs = getEpgCacheTtlMs(context)
        val pastDays = prefs.getInt("epg_past_days", 1).coerceIn(1, 7)
        val futureDays = prefs.getInt("epg_future_days", 2).coerceIn(1, 7)
        val smartMatch = prefs.getBoolean("epg_smart_matching", true)
        val effectiveShift = if (playlistId > 0L) {
            NotificationCenterManager.getPanelTimeShift(context, playlistId)
        } else {
            timeShiftHours
        }

        val panelEpgFile = if (playlistId > 0L) prefs.getString("panel_epg_file_$playlistId", "")?.trim().orEmpty() else ""
        if (panelEpgFile.isNotEmpty()) {
            val file = File(panelEpgFile)
            if (file.exists() && file.length() > 0L) {
                val xmltv = loadOrCachePanelXmltv("panel_${playlistId}_file_${file.lastModified()}", ttlMs, effectiveShift, pastDays, futureDays) {
                    FileInputStream(file)
                }
                val matched = lookupProgramsInXmltv(xmltv, channelTitle, fullWithArchive, smartMatch)
                if (matched.isNotEmpty()) {
                    if (NotificationCenterManager.getPanelEpgLastUpdated(context, playlistId) == 0L) {
                        NotificationCenterManager.markPanelEpgUpdated(context, playlistId)
                    }
                    return matched
                }
            }
        }

        val panelEpgUrl = if (playlistId > 0L) prefs.getString("panel_epg_url_$playlistId", "")?.trim().orEmpty() else ""
        if (panelEpgUrl.isNotEmpty()) {
            val xmltv = loadOrCachePanelXmltv("panel_${playlistId}_url_${panelEpgUrl.hashCode()}", ttlMs, effectiveShift, pastDays, futureDays) {
                openStreamForXmltv(panelEpgUrl)
            }
            val matched = lookupProgramsInXmltv(xmltv, channelTitle, fullWithArchive, smartMatch)
            if (matched.isNotEmpty()) {
                if (NotificationCenterManager.getPanelEpgLastUpdated(context, playlistId) == 0L) {
                    NotificationCenterManager.markPanelEpgUpdated(context, playlistId)
                }
                return matched
            }
        }

        val globalXmltvUrl = prefs.getString("epg_custom_xmltv_url", "")?.trim().orEmpty()

        if (playlistUrl.trim().startsWith("stalker://", ignoreCase = true)) {
            val stalkerCacheKey = "stalker_${playlistId}_${streamUrl.hashCode()}_$effectiveShift"
            val nowMs = System.currentTimeMillis()
            epgCache[stalkerCacheKey]?.let { (savedTime, cachedList) ->
                if (nowMs - savedTime < ttlMs) {
                    return cachedList
                }
            }
            val stalkerResult = StalkerApiClient().fetchShortEpgBlocking(playlistUrl, streamUrl, effectiveShift)
            if (stalkerResult.isNotEmpty()) {
                epgCache[stalkerCacheKey] = Pair(nowMs, stalkerResult)
                if (playlistId > 0L && NotificationCenterManager.getPanelEpgLastUpdated(context, playlistId) == 0L) {
                    NotificationCenterManager.markPanelEpgUpdated(context, playlistId)
                }
            }
            return stalkerResult
        }

        val result = if (fullWithArchive) {
            getFullEpgWithArchive(playlistUrl, streamUrl, effectiveShift, ttlMs)
        } else {
            getShortEpg(playlistUrl, streamUrl, effectiveShift, ttlMs)
        }
        if (result.isNotEmpty()) {
            if (playlistId > 0L && NotificationCenterManager.getPanelEpgLastUpdated(context, playlistId) == 0L) {
                NotificationCenterManager.markPanelEpgUpdated(context, playlistId)
            }
            return result
        }
        // Panelin kendi EPG'si boş döndüyse ve Genel Özel XMLTV adresi tanımlıysa yedek olarak onu dene
        if (globalXmltvUrl.isNotEmpty()) {
            val xmltv = loadOrCachePanelXmltv("global_url_${globalXmltvUrl.hashCode()}", ttlMs, effectiveShift, pastDays, futureDays) {
                openStreamForXmltv(globalXmltvUrl)
            }
            val matched = lookupProgramsInXmltv(xmltv, channelTitle, fullWithArchive, smartMatch)
            if (matched.isNotEmpty()) return matched
        }
        return emptyList()
    }

    private fun openStreamForXmltv(urlString: String): InputStream? {
        return try {
            val url = URL(urlString)
            val rawConn = url.openConnection()
            if (rawConn is HttpsURLConnection) {
                trustAllSocketFactory?.let { rawConn.sslSocketFactory = it }
                rawConn.hostnameVerifier = trustAllVerifier
            }
            val conn = rawConn as HttpURLConnection
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            conn.connectTimeout = SystemSettingsManager.getEffectiveTimeoutMs(20000)
            conn.readTimeout = 45000
            conn.setRequestProperty("User-Agent", "IPTVSmartersPro")
            conn.setRequestProperty("Accept", "*/*")
            if (conn.responseCode in 200..299) conn.inputStream else null
        } catch (_: Exception) {
            null
        }
    }

    private fun loadOrCachePanelXmltv(
        cacheKey: String,
        ttlMs: Long,
        timeShiftHours: Int,
        pastDays: Int = 1,
        futureDays: Int = 2,
        streamProvider: () -> InputStream?
    ): ParsedXmltv? {
        val fullKey = "${cacheKey}_${timeShiftHours}_${pastDays}_$futureDays"
        val nowMs = System.currentTimeMillis()
        synchronized(xmltvCacheLock) {
            xmltvPanelCache[fullKey]?.let { (savedTime, parsed) ->
                if (nowMs - savedTime < ttlMs) return parsed
            }
        }
        val rawStream = try { streamProvider() } catch (_: Exception) { null } ?: return null
        val parsed = try {
            val buffered = BufferedInputStream(rawStream, 65536)
            buffered.mark(4)
            val b1 = buffered.read()
            val b2 = buffered.read()
            buffered.reset()
            val input: InputStream = if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(buffered, 65536) else buffered
            input.use { parseXmltvStream(it, timeShiftHours, pastDays, futureDays) }
        } catch (_: Exception) {
            null
        }
        if (parsed != null) {
            synchronized(xmltvCacheLock) {
                xmltvPanelCache[fullKey] = Pair(nowMs, parsed)
            }
        }
        return parsed
    }

    private fun normalizeEpgChannelName(name: String): String {
        var t = name.lowercase(Locale("tr", "TR"))
            .replace('ı', 'i').replace('ç', 'c').replace('ş', 's')
            .replace('ğ', 'g').replace('ö', 'o').replace('ü', 'u')
        t = t.replace(Regex("\\[[^\\]]*\\]|\\([^\\)]*\\)"), " ")
        t = t.replace(Regex("[^a-z0-9]+"), " ").trim()
        t = t.replace(Regex("^(tr|tur|turkey|turkiye|uk|us|de|fr) "), "")
        t = t.replace(Regex("\\b(hd|fhd|uhd|qhd|sd|4k|8k|1080p|720p|2160p|hevc|h265|h264|raw|vip|backup|yedek|new|yeni|live|canli)\\b"), " ")
        return t.replace(" ", "")
    }

    private fun parseXmltvStream(
        stream: InputStream,
        timeShiftHours: Int,
        pastDays: Int = 1,
        futureDays: Int = 2
    ): ParsedXmltv {
        val nowSec = System.currentTimeMillis() / 1000L
        val winStart = nowSec - pastDays * 24L * 3600L
        val winEnd = nowSec + futureDays * 24L * 3600L
        val shiftMs = timeShiftHours * 3600L * 1000L

        val nameToId = HashMap<String, String>()
        val programs = HashMap<String, MutableList<EpgProgram>>()

        val fmtTz = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        val fmtUtc = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val fmtShow = SimpleDateFormat("HH:mm", Locale.getDefault())

        fun parseTimeSec(raw: String?): Long {
            if (raw.isNullOrBlank()) return 0L
            var t = raw.trim()
            return try {
                if (t.length > 14) {
                    if (t[14] != ' ') t = t.substring(0, 14) + " " + t.substring(14)
                    (fmtTz.parse(t)?.time ?: 0L) / 1000L
                } else {
                    (fmtUtc.parse(t)?.time ?: 0L) / 1000L
                }
            } catch (_: Exception) {
                0L
            }
        }

        val parser = Xml.newPullParser()
        parser.setInput(stream, null)

        var curChannelId: String? = null
        var inProgramme = false
        var progChannel = ""
        var progStart = 0L
        var progStop = 0L
        var progTitle = ""
        var progDesc = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "channel" -> {
                        curChannelId = parser.getAttributeValue(null, "id")
                        if (!curChannelId.isNullOrBlank()) {
                            nameToId[normalizeEpgChannelName(curChannelId)] = curChannelId
                        }
                    }
                    "display-name" -> {
                        if (!inProgramme) {
                            val dn = parser.nextText().trim()
                            val cid = curChannelId
                            if (cid != null && dn.isNotEmpty()) {
                                nameToId[normalizeEpgChannelName(dn)] = cid
                            }
                        }
                    }
                    "programme" -> {
                        inProgramme = true
                        progChannel = parser.getAttributeValue(null, "channel") ?: ""
                        progStart = parseTimeSec(parser.getAttributeValue(null, "start"))
                        progStop = parseTimeSec(parser.getAttributeValue(null, "stop"))
                        progTitle = ""
                        progDesc = ""
                    }
                    "title" -> {
                        if (inProgramme && progTitle.isEmpty()) {
                            progTitle = parser.nextText().trim()
                        }
                    }
                    "desc" -> {
                        if (inProgramme && progDesc.isEmpty()) {
                            progDesc = parser.nextText().trim()
                        }
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "channel" -> curChannelId = null
                    "programme" -> {
                        val shiftSec = timeShiftHours * 3600L
                        val adjStart = if (progStart > 0L) progStart + shiftSec else 0L
                        val adjStop = if (progStop > 0L) progStop + shiftSec else 0L
                        if (progTitle.isNotEmpty() && progChannel.isNotEmpty() &&
                            adjStart > 0L && (adjStop == 0L || adjStop >= winStart) && adjStart <= winEnd
                        ) {
                            val startStr = fmtShow.format(Date(adjStart * 1000L))
                            val endStr = if (adjStop > 0L) fmtShow.format(Date(adjStop * 1000L)) else ""
                            programs.getOrPut(progChannel) { mutableListOf() }.add(
                                EpgProgram(
                                    title = progTitle,
                                    startTime = startStr,
                                    endTime = endStr,
                                    description = progDesc,
                                    startTimestampSec = adjStart,
                                    stopTimestampSec = adjStop,
                                    hasArchive = false
                                )
                            )
                        }
                        inProgramme = false
                    }
                }
            }
            event = parser.next()
        }

        programs.values.forEach { it.sortBy { p -> p.startTimestampSec } }
        return ParsedXmltv(nameToId, programs)
    }

    private fun lookupProgramsInXmltv(
        xmltv: ParsedXmltv?,
        channelTitle: String,
        fullWithArchive: Boolean,
        smartMatch: Boolean = true
    ): List<EpgProgram> {
        if (xmltv == null || channelTitle.isBlank()) return emptyList()
        val norm = normalizeEpgChannelName(channelTitle)
        val chId = xmltv.nameToId[norm]
            ?: (if (smartMatch) {
                xmltv.nameToId.entries.firstOrNull { (k, _) ->
                    norm.length >= 4 && (k == norm || k.contains(norm) || norm.contains(k))
                }?.value
            } else null)
            ?: return emptyList()
        val all = xmltv.programs[chId] ?: return emptyList()
        val nowSec = System.currentTimeMillis() / 1000L
        return if (fullWithArchive) {
            val past = all.filter { it.stopTimestampSec > 0L && it.stopTimestampSec <= nowSec }.takeLast(18)
            val currentAndFuture = all.filter { it.stopTimestampSec == 0L || it.stopTimestampSec > nowSec }.take(10)
            (past + currentAndFuture).ifEmpty { all.takeLast(20) }
        } else {
            all.filter { it.stopTimestampSec == 0L || it.stopTimestampSec > nowSec }.take(10)
        }
    }

    private fun decodeBase64Safe(input: String): String {
        if (input.isBlank()) return ""
        return try {
            val decodedBytes = Base64.decode(input, Base64.DEFAULT)
            val decoded = String(decodedBytes, Charsets.UTF_8).trim()
            if (decoded.isNotEmpty() && !decoded.contains("\uFFFD")) decoded else input
        } catch (e: Exception) {
            input
        }
    }

    fun getDataFromXtream(fullUrl: String): List<Channel> {
        val allChannels = mutableListOf<Channel>()
        try {
            val credentials = parseXtreamUrl(fullUrl) ?: return allChannels
            val serverUrl = credentials.first
            val username = credentials.second
            val password = credentials.third

            if (serverUrl.isBlank() || username.isBlank() || password.isBlank()) {
                return allChannels
            }

            val executor = Executors.newFixedThreadPool(6)
            try {
                val liveCatFuture = executor.submit(Callable { fetchCategoryMap(serverUrl, username, password, "get_live_categories") })
                val vodCatFuture = executor.submit(Callable { fetchCategoryMap(serverUrl, username, password, "get_vod_categories") })
                val seriesCatFuture = executor.submit(Callable { fetchCategoryMap(serverUrl, username, password, "get_series_categories") })

                val liveRawFuture = executor.submit(Callable { executeGet("$serverUrl/player_api.php?username=$username&password=$password&action=get_live_streams") })
                val vodRawFuture = executor.submit(Callable { executeGet("$serverUrl/player_api.php?username=$username&password=$password&action=get_vod_streams") })
                val seriesRawFuture = executor.submit(Callable { executeGet("$serverUrl/player_api.php?username=$username&password=$password&action=get_series") })

                val liveCatMap = try { liveCatFuture.get() } catch (_: Exception) { emptyMap() }
                val vodCatMap = try { vodCatFuture.get() } catch (_: Exception) { emptyMap() }
                val seriesCatMap = try { seriesCatFuture.get() } catch (_: Exception) { emptyMap() }

                val liveParseFuture = executor.submit(Callable {
                    parseStreamsJson(liveRawFuture.get(), serverUrl, username, password, ContentType.LIVE, "Canlı Yayınlar", liveCatMap)
                })
                val vodParseFuture = executor.submit(Callable {
                    parseStreamsJson(vodRawFuture.get(), serverUrl, username, password, ContentType.MOVIE, "Sinema / Filmler", vodCatMap)
                })
                val seriesParseFuture = executor.submit(Callable {
                    parseSeriesJson(seriesRawFuture.get(), serverUrl, username, password, seriesCatMap)
                })

                try { allChannels.addAll(liveParseFuture.get()) } catch (e: Exception) { e.printStackTrace() }
                try { allChannels.addAll(vodParseFuture.get()) } catch (e: Exception) { e.printStackTrace() }
                try { allChannels.addAll(seriesParseFuture.get()) } catch (e: Exception) { e.printStackTrace() }
            } finally {
                executor.shutdown()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return allChannels
    }

    private fun extractRating(obj: JSONObject?): String {
        if (obj == null) return ""
        val rawRating = obj.optString("rating", "").trim().replace(",", ".")
        val parsed = rawRating.toDoubleOrNull()
        if (parsed != null && parsed > 0.0 && parsed <= 10.0) {
            return String.format(Locale.US, "%.1f", parsed)
        }
        val raw5 = obj.optString("rating_5based", "").trim().replace(",", ".")
        val parsed5 = raw5.toDoubleOrNull()
        if (parsed5 != null && parsed5 > 0.0 && parsed5 <= 5.0) {
            return String.format(Locale.US, "%.1f", parsed5 * 2.0)
        }
        return ""
    }

    private fun normalizeTitle(text: String): String {
        return text.lowercase()
            .replace(Regex("[^a-z0-9çğıöşü]+"), " ")
            .trim()
    }

    fun findSeriesIdByName(fullUrl: String, seriesTitle: String, fallbackRoot: String = ""): String? {
        try {
            val credentials = parseXtreamUrl(fullUrl) ?: return null
            val serverUrl = credentials.first
            val username = credentials.second
            val password = credentials.third
            if (serverUrl.isBlank() || username.isBlank() || password.isBlank()) return null

            val cacheKey = "${serverUrl}_$username"
            val nameMap = seriesNameToIdCache[cacheKey] ?: run {
                val map = mutableMapOf<String, String>()
                val apiUrl = "$serverUrl/player_api.php?username=$username&password=$password&action=get_series"
                val response = executeGet(apiUrl).removePrefix("\uFEFF").trim()
                if (response.isNotBlank() && response.startsWith("[")) {
                    val jsonArray = JSONArray(response)
                    for (i in 0 until jsonArray.length()) {
                        val obj = jsonArray.optJSONObject(i) ?: continue
                        val name = obj.optString("name", "").trim()
                        val id = obj.optString("series_id", obj.optString("id", "")).trim()
                        if (name.isNotEmpty() && id.isNotEmpty()) {
                            map[normalizeTitle(name)] = id
                        }
                    }
                }
                if (map.isNotEmpty()) {
                    seriesNameToIdCache[cacheKey] = map
                }
                map
            }

            if (nameMap.isEmpty()) return null

            val normTarget = normalizeTitle(seriesTitle)
            nameMap[normTarget]?.let { return it }

            val normRoot = normalizeTitle(fallbackRoot)
            if (normRoot.isNotEmpty()) {
                nameMap[normRoot]?.let { return it }
            }

            val exactContains = nameMap.entries.firstOrNull { (k, _) ->
                (normTarget.length >= 3 && (k.contains(normTarget) || normTarget.contains(k))) ||
                        (normRoot.length >= 3 && (k.contains(normRoot) || normRoot.contains(k)))
            }
            return exactContains?.value
        } catch (e: Exception) {
            e.printStackTrace()
            return null
        }
    }

    private fun extractValidUrl(obj: JSONObject?, vararg keys: String): String {
        if (obj == null) return ""
        for (key in keys) {
            val value = obj.optString(key, "").trim()
            if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                return value
            }
        }
        return ""
    }

    private fun extractValidText(obj: JSONObject?, vararg keys: String): String {
        if (obj == null) return ""
        for (key in keys) {
            val value = obj.optString(key, "").trim()
            if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                return value
            }
        }
        return ""
    }

    private fun parseEpisodeArray(
        seasonArray: JSONArray,
        defaultSeasonNum: Int,
        serverUrl: String,
        username: String,
        password: String,
        seriesTitle: String,
        mainCover: String,
        episodesList: MutableList<Channel>
    ) {
        for (j in 0 until seasonArray.length()) {
            val epObj = seasonArray.optJSONObject(j) ?: continue
            val epId = epObj.optString("id", "").trim()
            if (epId.isEmpty()) continue

            val seasonNum = epObj.optInt("season", defaultSeasonNum).let { if (it > 0) it else defaultSeasonNum }
            val epNum = epObj.optInt("episode_num", j + 1)
            val epTitle = epObj.optString("title", "$seasonNum. Sezon $epNum. Bölüm").ifBlank { "$seasonNum. Sezon $epNum. Bölüm" }
            val containerExt = epObj.optString("container_extension", "mp4").ifBlank { "mp4" }

            val epInfoObj = epObj.optJSONObject("info")
            val epCoverFromInfo = extractValidUrl(epInfoObj, "movie_image", "cover_big", "cover", "image")
            val epCoverDirect = extractValidUrl(epObj, "movie_image", "cover_big", "cover", "image")

            val finalCover = when {
                epCoverFromInfo.isNotEmpty() -> epCoverFromInfo
                epCoverDirect.isNotEmpty() -> epCoverDirect
                else -> mainCover
            }
            val streamUrl = "$serverUrl/series/$username/$password/$epId.$containerExt"
            val epAddedTs = extractTimestampFromJson(epObj, "added", "last_modified")

            episodesList.add(
                Channel(
                    title = epTitle,
                    streamUrl = streamUrl,
                    logoUrl = if (finalCover.isBlank()) null else finalCover,
                    groupTitle = "$seasonNum. Sezon",
                    contentType = ContentType.SERIES,
                    seriesName = seriesTitle,
                    seasonNumber = seasonNum,
                    episodeNumber = epNum,
                    logo = finalCover,
                    lastModified = epAddedTs
                )
            )
        }
    }

    fun getSeriesEpisodesById(fullUrl: String, seriesId: String, seriesTitle: String): List<Channel> {
        return getSeriesDetailsById(fullUrl, seriesId, seriesTitle).episodes
    }

    fun getSeriesDetailsById(fullUrl: String, seriesId: String, seriesTitle: String): SeriesDetailsResult {
        val episodesList = mutableListOf<Channel>()
        try {
            val cleanSeriesId = seriesId.trim().substringBefore(".").substringBefore("?")
            if (cleanSeriesId.isBlank()) return SeriesDetailsResult()

            val credentials = parseXtreamUrl(fullUrl) ?: return SeriesDetailsResult()
            val serverUrl = credentials.first
            val username = credentials.second
            val password = credentials.third

            val cacheKey = "${serverUrl}_$cleanSeriesId"
            seriesDetailsCache[cacheKey]?.let { return it }

            val infoUrl = "$serverUrl/player_api.php?username=$username&password=$password&action=get_series_info&series_id=$cleanSeriesId"
            val infoResponse = executeGet(infoUrl).removePrefix("\uFEFF").trim()

            var mainCover = ""
            var plot = ""
            var rating = ""
            var genre = ""
            var releaseDate = ""

            if (infoResponse.isNotBlank() && infoResponse.startsWith("{")) {
                val jsonObj = JSONObject(infoResponse)
                val infoObj = jsonObj.optJSONObject("info")
                mainCover = extractValidUrl(infoObj, "cover", "cover_big", "movie_image")
                plot = extractValidText(infoObj, "plot", "description")
                rating = extractRating(infoObj)
                genre = extractValidText(infoObj, "genre")
                releaseDate = extractValidText(infoObj, "releaseDate", "release_date", "year")

                val episodesObj = jsonObj.optJSONObject("episodes")
                val episodesArr = jsonObj.optJSONArray("episodes")

                if (episodesObj != null) {
                    val seasonKeys = episodesObj.keys()
                    while (seasonKeys.hasNext()) {
                        val seasonNumStr = seasonKeys.next()
                        val seasonArray = episodesObj.optJSONArray(seasonNumStr) ?: continue
                        val seasonNum = seasonNumStr.toIntOrNull() ?: 1
                        parseEpisodeArray(seasonArray, seasonNum, serverUrl, username, password, seriesTitle, mainCover, episodesList)
                    }
                } else if (episodesArr != null) {
                    for (i in 0 until episodesArr.length()) {
                        val seasonArray = episodesArr.optJSONArray(i)
                        if (seasonArray != null) {
                            parseEpisodeArray(seasonArray, i + 1, serverUrl, username, password, seriesTitle, mainCover, episodesList)
                        } else {
                            val singleEp = episodesArr.optJSONObject(i)
                            if (singleEp != null) {
                                val wrapper = JSONArray().put(singleEp)
                                parseEpisodeArray(wrapper, 1, serverUrl, username, password, seriesTitle, mainCover, episodesList)
                            }
                        }
                    }
                }
            }

            val result = SeriesDetailsResult(
                episodes = episodesList,
                plot = plot,
                rating = rating,
                genre = genre,
                releaseDate = releaseDate,
                cover = mainCover
            )

            if (episodesList.isNotEmpty()) {
                seriesDetailsCache[cacheKey] = result
            }
            return result
        } catch (e: Exception) {
            e.printStackTrace()
            return SeriesDetailsResult()
        }
    }

    private fun parseXtreamUrl(urlStr: String): Triple<String, String, String>? {
        try {
            val url = urlStr.trim()
            val uri = URL(url)
            val host = "${uri.protocol}://${uri.authority}"
            val query = uri.query ?: ""

            if (query.isNotBlank() && (query.contains("username=", true) || query.contains("password=", true))) {
                var username = ""
                var password = ""
                for (param in query.split("&")) {
                    val idx = param.indexOf("=")
                    if (idx > 0) {
                        val key = param.substring(0, idx).lowercase()
                        val value = param.substring(idx + 1)
                        when (key) {
                            "username" -> username = value
                            "password" -> password = value
                        }
                    }
                }
                if (username.isNotBlank() && password.isNotBlank()) {
                    return Triple(host, username, password)
                }
            }

            val pathSegments = uri.path.split("/").filter { it.isNotBlank() }
            if (pathSegments.size >= 3 && (pathSegments[0].equals("live", true) || pathSegments[0].equals("movie", true) || pathSegments[0].equals("series", true))) {
                return Triple(host, pathSegments[1], pathSegments[2])
            } else if (pathSegments.size >= 2) {
                return Triple(host, pathSegments[0], pathSegments[1])
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    private fun fetchCategoryMap(serverUrl: String, username: String, password: String, action: String): Map<String, String> {
        val map = HashMap<String, String>()
        try {
            val apiUrl = "$serverUrl/player_api.php?username=$username&password=$password&action=$action"
            val response = executeGet(apiUrl).removePrefix("\uFEFF").trim()
            if (response.isNotBlank() && response.startsWith("[")) {
                val jsonArray = JSONArray(response)
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.optJSONObject(i) ?: continue
                    val catId = obj.optString("category_id", "")
                    val catName = obj.optString("category_name", "")
                    if (catId.isNotBlank() && catName.isNotBlank()) {
                        map[catId] = catName
                    }
                }
            }
        } catch (_: Exception) {}
        return map
    }

    private fun parseStreamsJson(
        rawResponse: String,
        serverUrl: String,
        username: String,
        password: String,
        contentType: ContentType,
        defaultGroup: String,
        categoryMap: Map<String, String>
    ): List<Channel> {
        val response = rawResponse.removePrefix("\uFEFF").trim()
        if (response.isBlank() || !response.startsWith("[")) return emptyList()

        val jsonArray = JSONArray(response)
        val list = ArrayList<Channel>(jsonArray.length())
        val isMovie = contentType == ContentType.MOVIE
        val urlPrefix = if (isMovie) "$serverUrl/movie/$username/$password/" else "$serverUrl/live/$username/$password/"

        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i) ?: continue
            val title = obj.optString("name", "İsimsiz İçerik")
            val streamId = obj.optString("stream_id", obj.optString("id", ""))
            val logo = obj.optString("stream_icon", obj.optString("cover", ""))
            val catId = obj.optString("category_id", "")
            val category = categoryMap[catId] ?: obj.optString("category_name", defaultGroup)
            val rating = if (isMovie) extractRating(obj) else ""
            val addedTs = if (isMovie) extractTimestampFromJson(obj, "added", "last_modified") else 0L

            val streamUrl = if (isMovie) {
                val containerExt = obj.optString("container_extension", "mp4")
                "$urlPrefix$streamId.$containerExt"
            } else {
                "$urlPrefix$streamId.ts"
            }

            list.add(
                Channel(
                    title = title,
                    streamUrl = streamUrl,
                    logoUrl = if (logo.isBlank()) null else logo,
                    groupTitle = if (category.isBlank() || category == "null") defaultGroup else category,
                    contentType = contentType,
                    logo = logo,
                    rating = rating,
                    lastModified = addedTs
                )
            )
        }
        return list
    }

    private fun parseSeriesJson(
        rawResponse: String,
        serverUrl: String,
        username: String,
        password: String,
        categoryMap: Map<String, String>
    ): List<Channel> {
        val response = rawResponse.removePrefix("\uFEFF").trim()
        if (response.isBlank() || !response.startsWith("[")) return emptyList()

        val jsonArray = JSONArray(response)
        val list = ArrayList<Channel>(jsonArray.length())
        val urlPrefix = "$serverUrl/series/$username/$password/"

        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i) ?: continue
            val title = obj.optString("name", "İsimsiz Dizi")
            val seriesId = obj.optString("series_id", obj.optString("id", ""))
            if (seriesId.isBlank()) continue

            val cover = obj.optString("cover", "")
            val catId = obj.optString("category_id", "")
            val category = categoryMap[catId] ?: obj.optString("category_name", "Diziler")
            val rating = extractRating(obj)
            // Son bölüm eklenme tarihi (Xtream API'de last_modified alanı)
            val lastModTs = extractTimestampFromJson(obj, "last_modified", "added", "releaseDate", "release_date")

            list.add(
                Channel(
                    title = title,
                    streamUrl = "$urlPrefix$seriesId",
                    logoUrl = if (cover.isBlank()) null else cover,
                    groupTitle = if (category.isBlank() || category == "null") "Diziler" else category,
                    contentType = ContentType.SERIES,
                    seriesName = title,
                    logo = cover,
                    rating = rating,
                    lastModified = lastModTs
                )
            )
        }
        return list
    }

    private fun executeGet(
        urlString: String,
        redirectCount: Int = 0,
        connectTimeoutMs: Int = 15000,
        readTimeoutMs: Int = 25000
    ): String {
        if (redirectCount > 5) return ""
        var conn: HttpURLConnection? = null
        try {
            val url = URL(urlString)
            val rawConn = url.openConnection()

            if (rawConn is HttpsURLConnection) {
                trustAllSocketFactory?.let { rawConn.sslSocketFactory = it }
                rawConn.hostnameVerifier = trustAllVerifier
            }

            conn = rawConn as HttpURLConnection
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            conn.connectTimeout = SystemSettingsManager.getEffectiveTimeoutMs(connectTimeoutMs)
            conn.readTimeout = maxOf(readTimeoutMs, SystemSettingsManager.getEffectiveTimeoutMs(connectTimeoutMs))
            conn.setRequestProperty("User-Agent", "IPTVSmartersPro")
            conn.setRequestProperty("Accept", "*/*")
            conn.setRequestProperty("Accept-Encoding", "gzip")

            val status = conn.responseCode
            if (status == HttpURLConnection.HTTP_MOVED_TEMP ||
                status == HttpURLConnection.HTTP_MOVED_PERM ||
                status == HttpURLConnection.HTTP_SEE_OTHER ||
                status == 307 || status == 308
            ) {
                val newUrl = conn.getHeaderField("Location")
                if (!newUrl.isNullOrBlank()) {
                    conn.disconnect()
                    return executeGet(newUrl, redirectCount + 1, connectTimeoutMs, readTimeoutMs)
                }
            }

            val stream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
                GZIPInputStream(conn.inputStream, 65536)
            } else {
                conn.inputStream
            }

            val output = ByteArrayOutputStream(65536)
            val buffer = ByteArray(65536)
            stream.use { input ->
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } != -1) {
                    output.write(buffer, 0, bytesRead)
                }
            }
            return output.toString("UTF-8").trim()
        } catch (e: Exception) {
            return ""
        } finally {
            conn?.disconnect()
        }
    }
}
