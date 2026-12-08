package com.example.proje2

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

data class SportEpgEntry(
    val title: String,
    val startText: String,
    val startSec: Long,
    val stopSec: Long,
    val description: String = ""
)

object SportsEpgProvider {

    private val stalkerClient = StalkerApiClient()
    private val xtreamClient = XtreamApiClient()

    private class XmltvData(
        val nameToId: Map<String, String>,
        val programs: Map<String, List<SportEpgEntry>>
    )

    private class CacheEntry(val data: XmltvData?, val loadedAt: Long)

    private val xmltvCache = mutableMapOf<String, CacheEntry>()
    private val xmltvMutex = Mutex()

    private val xtreamEmptyCount = mutableMapOf<String, Int>()
    private val xtreamOk = mutableSetOf<String>()

    fun clearCache() {
        synchronized(xtreamEmptyCount) {
            xtreamEmptyCount.clear()
            xtreamOk.clear()
        }
        xmltvCache.clear()
        LiveFootballFixtureProvider.clearCache()
        LeagueStandingsProvider.clearCache()
    }

    suspend fun load(
        playlistUrl: String,
        channel: Channel,
        timeShiftHours: Int,
        context: Context? = null,
        playlistId: Long = channel.playlistId,
        allowHeavyXmltvFallback: Boolean = false
    ): List<SportEpgEntry> = withTimeoutOrNull(4500L) {
        val url = playlistUrl.trim()

        if (context != null && playlistId > 0L) {
            val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val hasCustomPanelEpg = !prefs.getString("panel_epg_file_$playlistId", "").isNullOrBlank() ||
                    !prefs.getString("panel_epg_url_$playlistId", "").isNullOrBlank()
            if (hasCustomPanelEpg) {
                val customProgs = try {
                    xtreamClient.getPanelEpgForChannel(
                        context = context,
                        playlistId = playlistId,
                        playlistUrl = url,
                        channelTitle = channel.title,
                        streamUrl = channel.streamUrl,
                        timeShiftHours = timeShiftHours,
                        fullWithArchive = true
                    ).map { p ->
                        SportEpgEntry(p.title, p.startTime, p.startTimestampSec, p.stopTimestampSec, p.description)
                    }
                } catch (_: Exception) {
                    emptyList()
                }
                if (customProgs.isNotEmpty()) return@withTimeoutOrNull customProgs
            }
        }

        if (url.isBlank()) return@withTimeoutOrNull emptyList()

        if (url.startsWith("stalker://", ignoreCase = true)) {
            return@withTimeoutOrNull loadStalker(url, channel, timeShiftHours)
        }

        val fromXtream = loadXtream(url, channel, timeShiftHours)
        if (fromXtream.isNotEmpty()) return@withTimeoutOrNull fromXtream

        if (allowHeavyXmltvFallback) {
            return@withTimeoutOrNull loadXmltv(url, channel, timeShiftHours)
        }
        emptyList()
    } ?: emptyList()

    private suspend fun loadStalker(url: String, channel: Channel, timeShiftHours: Int): List<SportEpgEntry> {
        return try {
            val shiftSec = timeShiftHours * 3600L
            val fmtShow = SimpleDateFormat("HH:mm", Locale.getDefault())
            stalkerClient.fetchShortEpg(url, channel.streamUrl).map {
                val adjStart = if (it.startSec > 0L) it.startSec + shiftSec else 0L
                val adjStop = if (it.stopSec > 0L) it.stopSec + shiftSec else 0L
                val startTxt = if (adjStart > 0L) fmtShow.format(Date(adjStart * 1000L)) else it.startText
                SportEpgEntry(it.title, startTxt, adjStart, adjStop, "")
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun toSec(v: Any?): Long = (v as? Number)?.toLong() ?: 0L

    private suspend fun loadXtream(url: String, channel: Channel, timeShiftHours: Int): List<SportEpgEntry> {
        val skip = synchronized(xtreamEmptyCount) {
            !xtreamOk.contains(url) && (xtreamEmptyCount[url] ?: 0) >= 3
        }
        if (skip) return emptyList()

        val result: List<SportEpgEntry> = try {
            xtreamClient.getShortEpg(url, channel.streamUrl, timeShiftHours).map { p ->
                SportEpgEntry(
                    p.title,
                    p.startTime,
                    toSec(p.startTimestampSec),
                    toSec(p.stopTimestampSec),
                    p.description
                )
            }
        } catch (_: Exception) {
            emptyList()
        }

        synchronized(xtreamEmptyCount) {
            if (result.isNotEmpty()) {
                xtreamOk.add(url)
            } else {
                xtreamEmptyCount[url] = (xtreamEmptyCount[url] ?: 0) + 1
            }
        }
        return result
    }

    private suspend fun loadXmltv(playlistUrl: String, channel: Channel, timeShiftHours: Int): List<SportEpgEntry> {
        val data = getXmltv(playlistUrl, timeShiftHours) ?: return emptyList()
        val id = data.nameToId[normName(channel.title)] ?: return emptyList()
        return data.programs[id] ?: emptyList()
    }

    private suspend fun getXmltv(playlistUrl: String, timeShiftHours: Int): XmltvData? = xmltvMutex.withLock {
        val cacheKey = "${playlistUrl}|$timeShiftHours"
        val now = System.currentTimeMillis()
        val cached = xmltvCache[cacheKey]
        if (cached != null && now - cached.loadedAt < 30 * 60 * 1000L) {
            return@withLock cached.data
        }
        val data = try {
            downloadAndParse(playlistUrl, timeShiftHours)
        } catch (_: Exception) {
            null
        }
        xmltvCache[cacheKey] = CacheEntry(data, now)
        data
    }

    private fun openConn(urlStr: String): HttpURLConnection {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "IPTVSmartersPro")
        conn.setRequestProperty("Accept", "*/*")
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 6000
        conn.readTimeout = 12000
        conn.requestMethod = "GET"
        return conn
    }

    private fun readHead(urlStr: String): String {
        val conn = openConn(urlStr)
        return try {
            if (conn.responseCode !in 200..299) return ""
            conn.inputStream.use { ins ->
                val buf = ByteArray(8192)
                val n = ins.read(buf)
                if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun resolveXmltvUrl(playlistUrl: String): String? {
        val u = playlistUrl.trim()
        if (!u.startsWith("http", ignoreCase = true)) return null

        if (u.contains("get.php", ignoreCase = true) && u.contains("username=", ignoreCase = true)) {
            val base = u.substringBefore("get.php")
            val user = Regex("username=([^&]+)", RegexOption.IGNORE_CASE).find(u)?.groupValues?.get(1)
            val pass = Regex("password=([^&]+)", RegexOption.IGNORE_CASE).find(u)?.groupValues?.get(1)
            if (user != null && pass != null) {
                return "${base}xmltv.php?username=$user&password=$pass"
            }
        }

        val head = readHead(u)
        val m = Regex("(?:url-tvg|x-tvg-url|tvg-url)=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(head)
        return m?.groupValues?.get(1)
            ?.split(",")
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("http", ignoreCase = true) }
    }

    private fun downloadAndParse(playlistUrl: String, timeShiftHours: Int): XmltvData? {
        val xmltvUrl = resolveXmltvUrl(playlistUrl) ?: return null
        val conn = openConn(xmltvUrl)
        try {
            if (conn.responseCode !in 200..299) return null
            val raw = BufferedInputStream(conn.inputStream, 65536)
            raw.mark(4)
            val b1 = raw.read()
            val b2 = raw.read()
            raw.reset()
            val stream: InputStream =
                if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(raw, 65536) else raw
            try {
                return parseXmltv(stream, timeShiftHours)
            } finally {
                try { stream.close() } catch (_: Exception) {}
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseXmltv(stream: InputStream, timeShiftHours: Int): XmltvData {
        val nowSec = System.currentTimeMillis() / 1000L
        val winStart = nowSec - 3 * 3600L
        val winEnd = nowSec + 4 * 3600L
        val longEnd = nowSec + 48 * 3600L
        val shiftSec = timeShiftHours * 3600L

        val nameToId = HashMap<String, String>()
        val programs = HashMap<String, MutableList<SportEpgEntry>>()

        val fmtTz = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        val fmtUtc = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val fmtShow = SimpleDateFormat("HH:mm", Locale.getDefault())

        fun parseTime(s: String?): Long {
            if (s.isNullOrBlank()) return 0L
            var t = s.trim()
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
                            nameToId[normName(curChannelId)] = curChannelId
                        }
                    }
                    "display-name" -> {
                        if (!inProgramme) {
                            val t = parser.nextText().trim()
                            val id = curChannelId
                            if (id != null && t.isNotEmpty()) nameToId[normName(t)] = id
                        }
                    }
                    "programme" -> {
                        inProgramme = true
                        progTitle = ""
                        progDesc = ""
                        progChannel = parser.getAttributeValue(null, "channel") ?: ""
                        progStart = parseTime(parser.getAttributeValue(null, "start"))
                        progStop = parseTime(parser.getAttributeValue(null, "stop"))
                        if (progStart > 0L) progStart += shiftSec
                        if (progStop > 0L) progStop += shiftSec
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
                        if (progTitle.isNotEmpty() && progChannel.isNotEmpty() &&
                            progStart > 0L && progStop >= winStart && progStart <= longEnd &&
                            (progStart <= winEnd || isEventTitle(progTitle))
                        ) {
                            programs.getOrPut(progChannel) { mutableListOf() }.add(
                                SportEpgEntry(
                                    progTitle,
                                    fmtShow.format(Date(progStart * 1000L)),
                                    progStart,
                                    progStop,
                                    progDesc
                                )
                            )
                        }
                        inProgramme = false
                    }
                }
            }
            event = parser.next()
        }

        programs.values.forEach { list -> list.sortBy { it.startSec } }
        return XmltvData(nameToId, programs)
    }

    private fun letters(s: String): String =
        s.lowercase(Locale("tr", "TR"))
            .replace('ı', 'i').replace('ç', 'c').replace('ş', 's')
            .replace('ğ', 'g').replace('ö', 'o').replace('ü', 'u')

    private val eventTokens = listOf(
        "mac", "match", "lig", "league", "kupa", "cup", "turnuva", "grand prix", "uefa", "nba",
        "derbi", "final", "sampiyonlar", "champions", "formula", "euroleague", "basketbol",
        "voleybol", "tenis", "tennis", "rugby", "boks", "ufc", "olimpiyat", "dunya kupasi", "avrupa"
    )
    private val notEventTokens = listOf(
        "haber", "ozet", "tekrar", "replay", "bant", "banttan", "magazin", "studyo", "yorum", "analiz", "klip", "belgesel"
    )

    fun isEventTitle(raw: String): Boolean {
        val lower = letters(raw)
        val spaced = " " + lower.replace(Regex("[^a-z0-9]+"), " ").trim() + " "
        if (notEventTokens.any { spaced.contains(" $it") }) return false
        if (Regex("\\S\\s[-–—]\\s\\S").containsMatchIn(lower)) return true
        if (Regex("\\svs\\.?\\s|\\sv\\s").containsMatchIn(lower)) return true
        return eventTokens.any { spaced.contains(" $it") }
    }

    private fun normName(s: String): String {
        var t = s.lowercase(Locale("tr", "TR"))
            .replace('ı', 'i').replace('ç', 'c').replace('ş', 's')
            .replace('ğ', 'g').replace('ö', 'o').replace('ü', 'u')
        t = t.replace(Regex("[^a-z0-9]+"), " ").trim()
        t = t.replace(Regex("^(tr|tur|turkey|turkiye) "), "")
        t = t.replace(Regex("\\b(hd|fhd|uhd|sd|4k|hevc|h265|raw)\\b"), " ")
        return t.replace(" ", "")
    }
}

data class LiveFootballFixture(
    val leagueCode: String,
    val leagueName: String,
    val homeTeam: String,
    val awayTeam: String,
    val homeScore: String,
    val awayScore: String,
    val startSec: Long,
    val stopSec: Long,
    val state: String, // "pre", "in", "post"
    val displayClock: String,
    val preferredChannelKeywords: List<String>
)

object LiveFootballFixtureProvider {
    private const val CACHE_TTL_MS = 2 * 60 * 1000L
    @Volatile private var cachedAtMs: Long = 0L
    @Volatile private var cachedFixtures: List<LiveFootballFixture> = emptyList()
    @Volatile var lastDebugInfo: String = ""

    private val leagues = listOf(
        Triple("tur.1", "Trendyol Süper Lig", listOf("bein sports 1", "bein sports 2", "bein sports 3", "bein sports 4", "bein sports")),
        Triple("tur.2", "Trendyol 1. Lig", listOf("trt spor", "bein sports max 1", "bein sports max 2", "bein sports")),
        Triple("uefa.champions", "UEFA Şampiyonlar Ligi", listOf("trt 1", "trt spor", "tabii spor", "exxen spor")),
        Triple("uefa.europa", "UEFA Avrupa Ligi", listOf("trt 1", "trt spor", "tabii spor", "exxen spor")),
        Triple("uefa.europa.conf", "UEFA Konferans Ligi", listOf("trt spor", "tabii spor", "exxen spor")),
        Triple("eng.1", "Premier Lig", listOf("bein sports 3", "bein sports 4", "bein sports max", "bein sports")),
        Triple("esp.1", "La Liga", listOf("s sport 1", "s sport 2", "s sport", "tivibu spor")),
        Triple("ita.1", "Serie A", listOf("s sport 2", "s sport 1", "s sport", "tivibu spor")),
        Triple("ger.1", "Bundesliga", listOf("tivibu spor 1", "tivibu spor 2", "tivibu spor", "bein sports"))
    )

    fun leaguePriorityRank(code: String, name: String = ""): Int {
        return when {
            code == "tur.1" || name.contains("Süper Lig", ignoreCase = true) -> 0
            code == "tur.2" || name.contains("1. Lig", ignoreCase = true) -> 1
            code.startsWith("uefa.") -> 2
            code == "eng.1" -> 3
            code == "esp.1" -> 4
            code == "ita.1" -> 5
            code == "ger.1" -> 6
            else -> 10
        }
    }

    fun clearCache() {
        cachedAtMs = 0L
        cachedFixtures = emptyList()
        lastDebugInfo = ""
    }

    private val inFlightLock = Any()
    private val sharedExecutor = java.util.concurrent.Executors.newFixedThreadPool(6) { r ->
        Thread(r, "SportsFixtureWorker").apply { isDaemon = true }
    }

    fun getCachedFixturesNow(): List<LiveFootballFixture> = cachedFixtures

    private fun httpGetJson(apiUrl: String): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2200
                readTimeout = 2800
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val body = if (code in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else ""
            code to body
        } catch (e: Exception) {
            -1 to (e.javaClass.simpleName + ": " + (e.message ?: ""))
        } finally {
            conn?.disconnect()
        }
    }

    fun fetchLiveAndUpcoming2Days(forceRefresh: Boolean = false): List<LiveFootballFixture> {
        val nowMs = System.currentTimeMillis()
        if (!forceRefresh && cachedFixtures.isNotEmpty() && (nowMs - cachedAtMs) < CACHE_TTL_MS) {
            return cachedFixtures
        }

        // Aynı anda hem Ana Sayfa hem Spor Sayfası çağırırsa çift ağ isteği atılmasın
        synchronized(inFlightLock) {
            val recheckMs = System.currentTimeMillis()
            if (!forceRefresh && cachedFixtures.isNotEmpty() && (recheckMs - cachedAtMs) < CACHE_TTL_MS) {
                return cachedFixtures
            }

            val tzTr = TimeZone.getTimeZone("Europe/Istanbul")
            val calTr = java.util.Calendar.getInstance(tzTr)
            val dayOfMonth = calTr.get(java.util.Calendar.DAY_OF_MONTH)
            val dateFmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = tzTr }
            val monthFmt = SimpleDateFormat("yyyyMM", Locale.US).apply { timeZone = tzTr }

            val yesterdayDate = dateFmt.format(Date(recheckMs - 24L * 3600L * 1000L))
            val thisMonth = monthFmt.format(Date(recheckMs))
            val nextMonth = monthFmt.format(Date(recheckMs + 10L * 24L * 3600L * 1000L))

            val nowSec = recheckMs / 1000L
            val minPostSec = nowSec - 48L * 3600L
            val maxSec = nowSec + 10L * 24L * 3600L

            val collected = java.util.Collections.synchronizedList(mutableListOf<LiveFootballFixture>())
            val errors = java.util.Collections.synchronizedList(mutableListOf<String>())
            val okCount = java.util.concurrent.atomic.AtomicInteger(0)

            val futures = leagues.map { (code, leagueName, chHints) ->
                sharedExecutor.submit {
                    try {
                        val isoFmt1 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", Locale.US).apply {
                            timeZone = TimeZone.getTimeZone("UTC")
                        }
                        val isoFmt2 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                            timeZone = TimeZone.getTimeZone("UTC")
                        }

                        val bodiesToParse = ArrayList<String>(3)

                        // 1) Bugunun canli + biten + baslayacak maclari (en hizli istek)
                        val todayRes = httpGetJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$code/scoreboard")
                        if (todayRes.first in 200..299 && todayRes.second.isNotBlank()) {
                            bodiesToParse.add(todayRes.second)
                        }

                        // 2) Bu ayin fiksturu (dun + bu hafta + gelecek hafta tek istekte)
                        val monthRes = httpGetJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$code/scoreboard?dates=$thisMonth&limit=150")
                        if (monthRes.first in 200..299 && monthRes.second.isNotBlank()) {
                            bodiesToParse.add(monthRes.second)
                        }

                        // 3) Sadece ay basinda dunu, ay sonunda gelecek ayi cek
                        if (dayOfMonth <= 2) {
                            val yestRes = httpGetJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$code/scoreboard?dates=$yesterdayDate")
                            if (yestRes.first in 200..299 && yestRes.second.isNotBlank()) {
                                bodiesToParse.add(yestRes.second)
                            }
                        } else if (nextMonth != thisMonth) {
                            val nextMonthRes = httpGetJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$code/scoreboard?dates=$nextMonth&limit=120")
                            if (nextMonthRes.first in 200..299 && nextMonthRes.second.isNotBlank()) {
                                bodiesToParse.add(nextMonthRes.second)
                            }
                        }

                        if (bodiesToParse.isEmpty()) {
                            errors.add("$code(${todayRes.first})")
                            return@submit
                        }
                        okCount.incrementAndGet()

                        val seenEventIds = HashSet<String>()
                        for (body in bodiesToParse) {
                            val root = org.json.JSONObject(body)
                            val evArr = root.optJSONArray("events") ?: continue
                            for (i in 0 until evArr.length()) {
                                val ev = evArr.optJSONObject(i) ?: continue
                                val rawDate = ev.optString("date", "").trim()
                                val startMs = try {
                                    isoFmt1.parse(rawDate)?.time ?: isoFmt2.parse(rawDate)?.time ?: 0L
                                } catch (_: Exception) {
                                    try { isoFmt2.parse(rawDate)?.time ?: 0L } catch (_: Exception) { 0L }
                                }
                                if (startMs <= 0L) continue
                                val startSec = startMs / 1000L
                                val stopSec = startSec + 115L * 60L

                                val comps = ev.optJSONArray("competitions")
                                val comp = comps?.optJSONObject(0) ?: continue
                                val statusObj = comp.optJSONObject("status") ?: ev.optJSONObject("status")
                                val typeObj = statusObj?.optJSONObject("type")
                                val state = typeObj?.optString("state", "pre")?.lowercase(Locale.US) ?: "pre"
                                if (state == "post") {
                                    if (startSec < minPostSec) continue
                                } else if (state != "in") {
                                    if (startSec > maxSec || stopSec <= nowSec) continue
                                }

                                val displayClock = statusObj?.optString("displayClock", "")?.trim().orEmpty()
                                val competitors = comp.optJSONArray("competitors") ?: continue
                                var homeName = ""
                                var awayName = ""
                                var homeScore = "0"
                                var awayScore = "0"
                                for (cIdx in 0 until competitors.length()) {
                                    val cObj = competitors.optJSONObject(cIdx) ?: continue
                                    val side = cObj.optString("homeAway", "")
                                    val tName = cObj.optJSONObject("team")?.optString("displayName", "")?.trim().orEmpty()
                                    val sc = cObj.optString("score", "0").trim().ifEmpty { "0" }
                                    if (side.equals("home", true)) {
                                        homeName = tName
                                        homeScore = sc
                                    } else if (side.equals("away", true)) {
                                        awayName = tName
                                        awayScore = sc
                                    }
                                }
                                if (homeName.isBlank() || awayName.isBlank()) continue

                                val evId = ev.optString("id", "${homeName}_${awayName}_$startSec")
                                if (seenEventIds.add(evId)) {
                                    collected.add(
                                        LiveFootballFixture(
                                            leagueCode = code,
                                            leagueName = leagueName,
                                            homeTeam = homeName,
                                            awayTeam = awayName,
                                            homeScore = homeScore,
                                            awayScore = awayScore,
                                            startSec = startSec,
                                            stopSec = stopSec,
                                            state = state,
                                            displayClock = displayClock,
                                            preferredChannelKeywords = chHints
                                        )
                                    )
                                }
                            }
                        }
                    } catch (e: Exception) {
                        errors.add("$code(${e.javaClass.simpleName})")
                    }
                }
            }

            // Toplam bekleme süresi sert 3.8 sn ile sınırlı — takılıp kalmayı tamamen engeller
            val deadlineMs = System.currentTimeMillis() + 3800L
            for (f in futures) {
                val remain = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(1L)
                try {
                    f.get(remain, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: Exception) {
                    f.cancel(true)
                }
            }

            val sorted = synchronized(collected) {
                collected.sortedWith(
                    compareBy<LiveFootballFixture> { leaguePriorityRank(it.leagueCode, it.leagueName) }
                        .thenBy { it.startSec }
                )
            }
            lastDebugInfo = "API OK:${okCount.get()}/${leagues.size}, Maç:${sorted.size}" +
                    if (errors.isNotEmpty()) " | Hata:${errors.take(2).joinToString(",")}" else ""
            if (sorted.isNotEmpty()) {
                cachedFixtures = sorted
                cachedAtMs = System.currentTimeMillis()
            }
            return if (sorted.isNotEmpty()) sorted else cachedFixtures
        }
    }
}

data class LeagueStandingRow(
    val rank: Int,
    val teamName: String,
    val played: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int,
    val goalDiff: Int,
    val points: Int
)

object LeagueStandingsProvider {
    private const val CACHE_TTL_MS = 5 * 60 * 1000L
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<LeagueStandingRow>>>()

    val supportedLeagues = listOf(
        "tur.1" to "Trendyol Süper Lig",
        "tur.2" to "Trendyol 1. Lig",
        "uefa.champions" to "Şampiyonlar Ligi"
    )

    fun clearCache() {
        cache.clear()
    }

    private fun httpGetText(apiUrl: String, defaultCharset: java.nio.charset.Charset = Charsets.UTF_8): String {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 6000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                setRequestProperty("Accept", "application/json,text/html,*/*")
            }
            if (conn.responseCode !in 200..299) return ""
            val contentType = conn.contentType ?: ""
            val cs = when {
                contentType.contains("1254", ignoreCase = true) -> java.nio.charset.Charset.forName("windows-1254")
                contentType.contains("iso-8859-9", ignoreCase = true) -> java.nio.charset.Charset.forName("ISO-8859-9")
                else -> defaultCharset
            }
            conn.inputStream.bufferedReader(cs).use { it.readText() }
        } catch (_: Exception) {
            ""
        } finally {
            conn?.disconnect()
        }
    }

    private fun collectAllStandingsEntries(node: org.json.JSONObject?, out: MutableList<org.json.JSONArray>) {
        if (node == null) return
        node.optJSONObject("standings")?.optJSONArray("entries")?.let { arr ->
            if (arr.length() > 0) out.add(arr)
        }
        val children = node.optJSONArray("children") ?: return
        for (i in 0 until children.length()) {
            collectAllStandingsEntries(children.optJSONObject(i), out)
        }
    }

    private fun parseEspnStandingsJson(body: String): List<LeagueStandingRow> {
        if (body.isBlank()) return emptyList()
        return try {
            val root = org.json.JSONObject(body)
            val allEntryArrays = mutableListOf<org.json.JSONArray>()
            collectAllStandingsEntries(root, allEntryArrays)
            val entries = allEntryArrays.maxByOrNull { it.length() } ?: return emptyList()

            val rows = mutableListOf<LeagueStandingRow>()
            for (i in 0 until entries.length()) {
                val entry = entries.optJSONObject(i) ?: continue
                val teamObj = entry.optJSONObject("team")
                val teamName = teamObj?.optString("displayName", "")?.trim()
                    ?.ifEmpty { teamObj.optString("name", "").trim() }
                    .orEmpty()
                if (teamName.isBlank()) continue
                val statsArr = entry.optJSONArray("stats") ?: continue
                var rank = entry.optJSONObject("note")?.optInt("rank", 0)?.takeIf { it > 0 } ?: (i + 1)
                var played = 0
                var wins = 0
                var draws = 0
                var losses = 0
                var gd = 0
                var pts = 0
                for (sIdx in 0 until statsArr.length()) {
                    val st = statsArr.optJSONObject(sIdx) ?: continue
                    val name = st.optString("name", "")
                    val rawVal = st.optDouble("value", Double.NaN)
                    val value = if (!rawVal.isNaN()) {
                        rawVal.toInt()
                    } else {
                        st.optString("displayValue", "").trim().replace("+", "").toIntOrNull() ?: 0
                    }
                    when (name) {
                        "rank" -> if (value > 0) rank = value
                        "gamesPlayed", "gp" -> played = value
                        "wins", "w" -> wins = value
                        "ties", "draws", "d" -> draws = value
                        "losses", "l" -> losses = value
                        "pointDifferential", "gd", "goalDifference" -> gd = value
                        "points", "pts" -> pts = value
                    }
                }
                rows.add(LeagueStandingRow(rank, teamName, played, wins, draws, losses, gd, pts))
            }
            rows.sortBy { it.rank }
            rows
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun decodeHtmlEntities(raw: String): String {
        return raw
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&#39;", "'")
            .replace("&quot;", "\"")
            .replace("&#199;", "Ç").replace("&#231;", "ç")
            .replace("&#286;", "Ğ").replace("&#287;", "ğ")
            .replace("&#304;", "İ").replace("&#305;", "ı")
            .replace("&#214;", "Ö").replace("&#246;", "ö")
            .replace("&#220;", "Ü").replace("&#252;", "ü")
            .replace("&#350;", "Ş").replace("&#351;", "ş")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    // TFF Resmi Trendyol 1. Lig Puan Cetveli (pageID=142)
    private fun fetchTffFirstLeagueStandings(): List<LeagueStandingRow> {
        val html = httpGetText(
            "https://www.tff.org/default.aspx?pageID=142",
            java.nio.charset.Charset.forName("windows-1254")
        )
        if (html.isBlank()) return emptyList()
        return try {
            val rows = mutableListOf<LeagueStandingRow>()
            val trRegex = Regex("(?is)<tr[^>]*>(.*?)</tr>")
            val tdRegex = Regex("(?is)<t[dh][^>]*>(.*?)</t[dh]>")
            for (trMatch in trRegex.findAll(html)) {
                val trInner = trMatch.groupValues[1]
                val cells = tdRegex.findAll(trInner)
                    .map { decodeHtmlEntities(it.groupValues[1]) }
                    .filter { it.isNotEmpty() }
                    .toList()
                // TFF Puan Cetveli satırı: [Takım (veya Sıra.Takım), O, G, B, M, A, Y, AV, P]
                if (cells.size >= 9) {
                    val nums = cells.takeLast(8).map { it.replace("+", "").toIntOrNull() }
                    if (nums.all { it != null }) {
                        val played = nums[0]!!
                        val wins = nums[1]!!
                        val draws = nums[2]!!
                        val losses = nums[3]!!
                        val gd = nums[6]!!
                        val pts = nums[7]!!
                        val rawTeamCell = cells[cells.size - 9]
                        val rankAndName = Regex("^(\\d+)\\s*\\.\\s*(.+)$").find(rawTeamCell)
                        val rank = rankAndName?.groupValues?.get(1)?.toIntOrNull()
                            ?: (if (cells.size >= 10) cells[cells.size - 10].replace(".", "").toIntOrNull() else null)
                            ?: (rows.size + 1)
                        val teamName = (rankAndName?.groupValues?.get(2) ?: rawTeamCell).trim()
                        if (teamName.length >= 2 && played in 0..50 && pts in 0..150) {
                            rows.add(LeagueStandingRow(rank, teamName, played, wins, draws, losses, gd, pts))
                        }
                    }
                }
            }
            if (rows.size >= 10) rows.sortedBy { it.rank } else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    // Yedek 2: ESPN tur.2 sezon maçlarından (Ağustos -> Bugün) puan durumunu hesapla
    private fun computeEspnSeasonStandings(leagueCode: String): List<LeagueStandingRow> {
        return try {
            val tzTr = TimeZone.getTimeZone("Europe/Istanbul")
            val cal = java.util.Calendar.getInstance(tzTr)
            val curYear = cal.get(java.util.Calendar.YEAR)
            val curMonth = cal.get(java.util.Calendar.MONTH) + 1 // 1..12
            val startYear = if (curMonth >= 7) curYear else curYear - 1

            val months = mutableListOf<String>()
            var y = startYear
            var m = 8 // Sezon Ağustos ayında başlar
            while (y < curYear || (y == curYear && m <= curMonth)) {
                months.add(String.format(Locale.US, "%04d%02d", y, m))
                m++
                if (m > 12) {
                    m = 1
                    y++
                }
            }
            if (months.isEmpty()) return emptyList()

            class TeamAgg(
                val name: String,
                var p: Int = 0,
                var w: Int = 0,
                var d: Int = 0,
                var l: Int = 0,
                var gf: Int = 0,
                var ga: Int = 0,
                var pts: Int = 0
            )

            val teams = java.util.concurrent.ConcurrentHashMap<String, TeamAgg>()
            val seenEvents = java.util.Collections.synchronizedSet(HashSet<String>())
            val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(6, months.size))
            try {
                val tasks = months.map { ym ->
                    pool.submit {
                        val jsonStr = httpGetText(
                            "https://site.api.espn.com/apis/site/v2/sports/soccer/$leagueCode/scoreboard?dates=$ym&limit=300"
                        )
                        if (jsonStr.isBlank()) return@submit
                        val root = org.json.JSONObject(jsonStr)
                        val evArr = root.optJSONArray("events") ?: return@submit
                        for (i in 0 until evArr.length()) {
                            val ev = evArr.optJSONObject(i) ?: continue
                            val evId = ev.optString("id", "")
                            if (evId.isNotEmpty() && !seenEvents.add(evId)) continue
                            val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                            val state = comp.optJSONObject("status")?.optJSONObject("type")
                                ?.optString("state", "")?.lowercase(Locale.US) ?: ""
                            if (state != "post") continue

                            val competitors = comp.optJSONArray("competitors") ?: continue
                            var homeName = ""
                            var awayName = ""
                            var homeGoals = -1
                            var awayGoals = -1
                            for (cIdx in 0 until competitors.length()) {
                                val cObj = competitors.optJSONObject(cIdx) ?: continue
                                val side = cObj.optString("homeAway", "")
                                val tName = cObj.optJSONObject("team")?.optString("displayName", "")?.trim().orEmpty()
                                val sc = cObj.optString("score", "").trim().toIntOrNull() ?: -1
                                if (side.equals("home", true)) {
                                    homeName = tName
                                    homeGoals = sc
                                } else if (side.equals("away", true)) {
                                    awayName = tName
                                    awayGoals = sc
                                }
                            }
                            if (homeName.isBlank() || awayName.isBlank() || homeGoals < 0 || awayGoals < 0) continue

                            val homeAgg = teams.computeIfAbsent(homeName) { TeamAgg(homeName) }
                            val awayAgg = teams.computeIfAbsent(awayName) { TeamAgg(awayName) }
                            synchronized(teams) {
                                homeAgg.p++; awayAgg.p++
                                homeAgg.gf += homeGoals; homeAgg.ga += awayGoals
                                awayAgg.gf += awayGoals; awayAgg.ga += homeGoals
                                when {
                                    homeGoals > awayGoals -> {
                                        homeAgg.w++; homeAgg.pts += 3
                                        awayAgg.l++
                                    }
                                    homeGoals < awayGoals -> {
                                        awayAgg.w++; awayAgg.pts += 3
                                        homeAgg.l++
                                    }
                                    else -> {
                                        homeAgg.d++; homeAgg.pts += 1
                                        awayAgg.d++; awayAgg.pts += 1
                                    }
                                }
                            }
                        }
                    }
                }
                tasks.forEach { try { it.get() } catch (_: Exception) {} }
            } finally {
                pool.shutdown()
            }

            if (teams.isEmpty()) return emptyList()
            val sorted = teams.values.sortedWith(
                compareByDescending<TeamAgg> { it.pts }
                    .thenByDescending { it.gf - it.ga }
                    .thenByDescending { it.gf }
                    .thenBy { it.name }
            )
            sorted.mapIndexed { idx, t ->
                LeagueStandingRow(
                    rank = idx + 1,
                    teamName = t.name,
                    played = t.p,
                    wins = t.w,
                    draws = t.d,
                    losses = t.l,
                    goalDiff = t.gf - t.ga,
                    points = t.pts
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun fetchStandings(leagueCode: String, forceRefresh: Boolean = false): List<LeagueStandingRow> {
        val nowMs = System.currentTimeMillis()
        if (!forceRefresh) {
            cache[leagueCode]?.let { (savedAt, list) ->
                if (list.isNotEmpty() && (nowMs - savedAt) < CACHE_TTL_MS) return list
            }
        }

        var rows: List<LeagueStandingRow> = emptyList()

        // Trendyol 1. Lig için doğrudan TFF resmi 1. Lig puan cetvelini (pageID=142) öncelikli çek
        if (leagueCode == "tur.2") {
            rows = fetchTffFirstLeagueStandings()
        }

        if (rows.isEmpty()) {
            val curYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val urls = listOf(
                "https://site.api.espn.com/apis/v2/sports/soccer/$leagueCode/standings",
                "https://site.web.api.espn.com/apis/v2/sports/soccer/$leagueCode/standings?region=us&lang=en&contentorigin=espn",
                "https://site.api.espn.com/apis/v2/sports/soccer/$leagueCode/standings?season=$curYear"
            )
            for (url in urls) {
                val body = httpGetText(url)
                val parsed = parseEspnStandingsJson(body)
                if (parsed.isNotEmpty()) {
                    rows = parsed
                    break
                }
            }
        }

        if (rows.isEmpty() && leagueCode == "tur.2") {
            rows = computeEspnSeasonStandings(leagueCode)
        }

        if (rows.isNotEmpty()) {
            cache[leagueCode] = nowMs to rows
        }
        return rows
    }
}
