package com.example.proje2

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale

class StalkerApiClient {

    var lastError: String = ""
        private set

    data class StalkerCredentials(
        val mac: String,
        val portalUrl: String,
        val apiEndpoint: String
    )

    data class StalkerGenre(
        val id: String,
        val title: String
    )

    private fun isTurkishCategoryTitle(title: String?): Boolean {
        if (title.isNullOrBlank()) return false
        val upper = title.uppercase(Locale("tr", "TR"))
        return upper.startsWith("TR") ||
                upper.contains("TR:") ||
                upper.contains("TR |") ||
                upper.contains("| TR") ||
                upper.contains("[TR]") ||
                upper.contains("(TR)") ||
                upper.contains("TÜRK") ||
                upper.contains("TURK") ||
                upper.contains("YERLİ") ||
                upper.contains("YERLI") ||
                upper.contains("ULUSAL")
    }

    fun parseCredentials(rawUrlOrCredential: String): StalkerCredentials? {
        val trimmed = rawUrlOrCredential.trim()
        if (!trimmed.startsWith("stalker://", ignoreCase = true)) return null
        val body = trimmed.removePrefix("stalker://").removePrefix("STALKER://")
        val parts = body.split("|", limit = 2)
        if (parts.size < 2) return null

        val mac = parts[0].trim().uppercase(Locale.US)
        val portalRaw = parts[1].trim()
        if (mac.isEmpty() || portalRaw.isEmpty()) return null

        val endpoint = resolveCandidateEndpoints(portalRaw).firstOrNull() ?: return null
        return StalkerCredentials(mac = mac, portalUrl = portalRaw, apiEndpoint = endpoint)
    }

    fun getPlaybackHeaders(rawUrlOrCredential: String): Map<String, String> {
        val creds = parseCredentials(rawUrlOrCredential)
        val headers = mutableMapOf(
            "User-Agent" to "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3",
            "X-User-Agent" to "Model: MAG250; Link: WiFi"
        )
        if (creds != null) {
            headers["Cookie"] = "mac=${creds.mac}; stb_lang=en; timezone=Europe/Istanbul"
            headers["Referer"] = "${creds.portalUrl.trimEnd('/')}/c/"
        }
        return headers
    }

    private fun resolveCandidateEndpoints(portalRaw: String): List<String> {
        val clean = portalRaw.trim().trimEnd('/')
        if (clean.endsWith("portal.php", ignoreCase = true) || clean.endsWith("load.php", ignoreCase = true)) {
            return listOf(clean)
        }

        val uri = Uri.parse(clean)
        val scheme = uri.scheme?.takeIf { it.isNotBlank() } ?: "http"
        val host = uri.host
        if (host.isNullOrBlank()) {
            return listOf("$clean/portal.php", "$clean/server/load.php")
        }
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        val origin = "$scheme://$host$portPart"
        val path = (uri.encodedPath ?: "").trimEnd('/')

        val basePath = when {
            path.endsWith("/c", ignoreCase = true) -> path.dropLast(2)
            path.contains("/stalker_portal", ignoreCase = true) -> {
                val idx = path.indexOf("/stalker_portal", ignoreCase = true)
                path.substring(0, idx + "/stalker_portal".length)
            }
            else -> path
        }

        val candidates = linkedSetOf<String>()
        if (basePath.isNotEmpty()) {
            candidates.add("$origin$basePath/portal.php")
            candidates.add("$origin$basePath/server/load.php")
        }
        candidates.add("$origin/portal.php")
        candidates.add("$origin/server/load.php")
        candidates.add("$origin/stalker_portal/server/load.php")
        return candidates.toList()
    }

    private fun extractOrigin(urlStr: String): String {
        return try {
            val uri = Uri.parse(urlStr)
            val scheme = uri.scheme ?: "http"
            val host = uri.host ?: return ""
            val portPart = if (uri.port != -1) ":${uri.port}" else ""
            "$scheme://$host$portPart"
        } catch (_: Exception) {
            ""
        }
    }

    private fun httpGet(
        urlStr: String,
        mac: String,
        portalUrl: String,
        token: String = "",
        timeoutMs: Int = 8000
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                val effectiveTimeout = SystemSettingsManager.getEffectiveTimeoutMs(timeoutMs)
                connectTimeout = effectiveTimeout
                readTimeout = effectiveTimeout
                instanceFollowRedirects = true
                setRequestProperty("Connection", "keep-alive")
                setRequestProperty("User-Agent", "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3")
                setRequestProperty("X-User-Agent", "Model: MAG250; Link: WiFi")
                setRequestProperty("Referer", "${portalUrl.trimEnd('/')}/c/")
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Cookie", "mac=$mac; stb_lang=en; timezone=Europe/Istanbul")
                if (token.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                lastError = "HTTP $code"
                Log.w("StalkerApiClient", "HTTP $code for $urlStr")
                return null
            }
            val stream = conn.inputStream ?: return null
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 16384).use { it.readText() }
        } catch (e: Exception) {
            lastError = "Bağlantı hatası: ${e.localizedMessage ?: "Bilinmeyen hata"}"
            Log.e("StalkerApiClient", lastError, e)
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun handshake(endpoint: String, mac: String, portalUrl: String): Pair<Boolean, String> {
        val sep = if (endpoint.contains("?")) "&" else "?"
        val url = "$endpoint${sep}type=stb&action=handshake&token=&prehash=0&JsHttpRequest=1-xml"
        val body = httpGet(url, mac, portalUrl, timeoutMs = 8000) ?: return false to ""
        return try {
            val json = JSONObject(extractJsonObjectString(body))
            val token = json.optJSONObject("js")?.optString("token", "") ?: ""
            true to token
        } catch (_: Exception) {
            lastError = "Handshake JSON hatası"
            false to ""
        }
    }

    private fun fetchProfile(endpoint: String, mac: String, portalUrl: String, token: String) {
        val sep = if (endpoint.contains("?")) "&" else "?"
        val encodedMac = URLEncoder.encode(mac, "UTF-8")
        val url = "$endpoint${sep}type=stb&action=get_profile&hd=1&ver=ImageDescription:%200.2.18-r14-pub-250;&num_banks=2&sn=0000000000000&stb_type=MAG250&client_type=STB&image_version=218&video_out=hdmi&device_id=&device_id2=&signature=&auth_second_step=1&hw_version=1.7-BD-00&not_valid_token=0&metrics=%7B%22mac%22%3A%22$encodedMac%22%7D&JsHttpRequest=1-xml"
        httpGet(url, mac, portalUrl, token, timeoutMs = 7000)
    }

    private fun resolveWorkingSession(creds: StalkerCredentials): Pair<String, String>? {
        val candidates = resolveCandidateEndpoints(creds.portalUrl)
        var fallbackEndpoint: String? = null

        for (ep in candidates) {
            val (ok, token) = handshake(ep, creds.mac, creds.portalUrl)
            if (ok && token.isNotEmpty()) {
                fetchProfile(ep, creds.mac, creds.portalUrl, token)
                return ep to token
            }
            if (ok && fallbackEndpoint == null) {
                fallbackEndpoint = ep
            }
        }

        if (fallbackEndpoint != null) {
            fetchProfile(fallbackEndpoint, creds.mac, creds.portalUrl, "")
            return fallbackEndpoint to ""
        }

        lastError = "Portal ucuna ulaşılamadı"
        return null
    }

    private fun extractJsonObjectString(raw: String): String {
        val trimmed = raw.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start != -1 && end != -1 && end >= start) {
            trimmed.substring(start, end + 1)
        } else {
            trimmed
        }
    }

    private fun cleanStreamCmd(rawCmd: String, portalOrigin: String = "", fallbackId: String = ""): String {
        val withoutTag = rawCmd.substringBefore("||STALKER_ID=").substringBefore("||STALKER_EP=").trim()
        val trimmed = withoutTag.replace("\\/", "/")
        val urlMatch = Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(trimmed)
        var extracted = if (urlMatch != null) {
            urlMatch.value.trimEnd('"', '\'', ',', ';')
        } else {
            val lower = trimmed.lowercase(Locale.US)
            when {
                lower.startsWith("ffmpeg ") -> trimmed.substring(7).trim()
                lower.startsWith("ffrt ") -> trimmed.substring(5).trim()
                lower.startsWith("ffrt2 ") -> trimmed.substring(6).trim()
                lower.startsWith("ffrt3 ") -> trimmed.substring(6).trim()
                lower.startsWith("ffrt4 ") -> trimmed.substring(6).trim()
                lower.startsWith("auto ") -> trimmed.substring(5).trim()
                else -> trimmed
            }
        }

        if (portalOrigin.isNotEmpty()) {
            extracted = extracted
                .replace(Regex("^https?://localhost(:\\d+)?", RegexOption.IGNORE_CASE), portalOrigin)
                .replace(Regex("^https?://127\\.0\\.0\\.1(:\\d+)?", RegexOption.IGNORE_CASE), portalOrigin)
        }

        if (fallbackId.isNotEmpty() && extracted.contains("stream=&", ignoreCase = true)) {
            extracted = extracted.replace("stream=&", "stream=$fallbackId&", ignoreCase = true)
        }
        return extracted
    }

    private fun parseGenresArray(rawResponse: String?): List<StalkerGenre> {
        if (rawResponse.isNullOrBlank()) return emptyList()
        val result = mutableListOf<StalkerGenre>()
        try {
            val root = JSONObject(extractJsonObjectString(rawResponse))
            val jsArr: JSONArray? = root.optJSONArray("js")
            if (jsArr != null) {
                for (i in 0 until jsArr.length()) {
                    val obj = jsArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    val title = obj.optString("title", obj.optString("name", obj.optString("category_name", ""))).trim()
                    if (title.isNotEmpty() && id != "*" && !title.equals("All", ignoreCase = true)) {
                        result.add(StalkerGenre(id, title))
                    }
                }
                if (result.isNotEmpty()) return result.distinctBy { "${it.id}_${it.title}" }
            }

            val jsObj = root.optJSONObject("js")
            if (jsObj != null) {
                val keys = jsObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val itemObj = jsObj.optJSONObject(key)
                    if (itemObj != null) {
                        val id = itemObj.optString("id", key).trim()
                        val title = itemObj.optString("title", itemObj.optString("name", itemObj.optString("category_name", ""))).trim()
                        if (title.isNotEmpty() && id != "*" && !title.equals("All", ignoreCase = true)) {
                            result.add(StalkerGenre(id, title))
                        }
                    } else {
                        val title = jsObj.optString(key, "").trim()
                        if (title.isNotEmpty() && key != "*" && !title.equals("All", ignoreCase = true)) {
                            result.add(StalkerGenre(key, title))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            lastError = "Kategori ayrıştırma hatası: ${e.localizedMessage}"
        }
        return result.distinctBy { "${it.id}_${it.title}" }
    }

    private fun getTypeAliases(stalkerType: String): List<String> {
        return when (stalkerType) {
            "itv" -> listOf("itv", "tv")
            "series" -> listOf("series", "serials", "vod")
            else -> listOf("vod", "vclub", "video")
        }
    }

    private fun fetchCategoriesByType(
        endpoint: String,
        creds: StalkerCredentials,
        token: String,
        stalkerType: String
    ): List<StalkerGenre> {
        val sep = if (endpoint.contains("?")) "&" else "?"
        val actions = if (stalkerType == "itv") {
            listOf("get_genres", "get_categories")
        } else {
            listOf("get_categories", "get_genres")
        }
        val merged = mutableListOf<StalkerGenre>()
        for (typeAlias in getTypeAliases(stalkerType)) {
            for (act in actions) {
                val url = "$endpoint${sep}type=$typeAlias&action=$act&JsHttpRequest=1-xml"
                val parsed = parseGenresArray(httpGet(url, creds.mac, creds.portalUrl, token, timeoutMs = 7000))
                if (parsed.isNotEmpty()) {
                    merged.addAll(parsed)
                    break
                }
            }
            if (merged.isNotEmpty()) break
        }
        // Türkiye kategorileri her zaman en başta çekilsin
        return merged
            .distinctBy { "${it.id}_${it.title}" }
            .sortedBy { DatabaseHelper.getGroupPriorityRank(it.title) }
    }

    private fun resolveFullLogo(endpoint: String, rawLogo: String): String {
        val logo = rawLogo.trim()
        if (logo.isEmpty()) return ""
        if (logo.startsWith("http://", ignoreCase = true) || logo.startsWith("https://", ignoreCase = true)) {
            return logo
        }
        val base = endpoint.substringBefore("/server/load.php").substringBefore("/portal.php")
        return "$base/${logo.trimStart('/')}"
    }

    private fun extractJsonObjectsList(rawResp: String): List<JSONObject> {
        val items = mutableListOf<JSONObject>()
        try {
            val root = JSONObject(extractJsonObjectString(rawResp))
            val jsObj = root.optJSONObject("js")
            val dataArray: JSONArray? = jsObj?.optJSONArray("data")
                ?: jsObj?.optJSONArray("items")
                ?: jsObj?.optJSONArray("movies")
                ?: root.optJSONArray("js")

            if (dataArray != null) {
                for (i in 0 until dataArray.length()) {
                    dataArray.optJSONObject(i)?.let { items.add(it) }
                }
                return items
            }

            // Bazı Stalker portalları "data" alanını JSONArray yerine JSONObject olarak döndürür
            val dataObj = jsObj?.optJSONObject("data")
                ?: jsObj?.optJSONObject("items")
                ?: jsObj?.optJSONObject("movies")
            if (dataObj != null) {
                val keys = dataObj.keys()
                while (keys.hasNext()) {
                    dataObj.optJSONObject(keys.next())?.let { items.add(it) }
                }
            }
        } catch (_: Exception) {}
        return items
    }

    private fun parseStalkerTimestampSeconds(item: JSONObject): Long {
        val keys = arrayOf("last_modified", "added", "updated", "time", "date")
        val formats = arrayOf(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd",
            "dd.MM.yyyy HH:mm:ss",
            "dd.MM.yyyy"
        )
        for (key in keys) {
            if (!item.has(key)) continue
            val raw = item.optString(key, "").trim()
            if (raw.isEmpty() || raw.equals("null", ignoreCase = true) || raw == "0" || raw.startsWith("0000-00-00")) continue
            raw.toLongOrNull()?.let { num ->
                if (num > 0L) return if (num > 10_000_000_000L) num / 1000L else num
            }
            for (pattern in formats) {
                try {
                    val d = java.text.SimpleDateFormat(pattern, Locale.US).parse(raw)
                    if (d != null && d.time > 0L) return d.time / 1000L
                } catch (_: Exception) {}
            }
        }
        return 0L
    }

    private fun parseItemsFromJson(
        rawResp: String,
        playlistId: Long,
        endpoint: String,
        genreMap: Map<String, String>,
        contentType: ContentType,
        defaultGroup: String = "Genel"
    ): List<Channel> {
        val channels = mutableListOf<Channel>()
        val safeDefaultGroup = defaultGroup.ifBlank { "Genel" }
        try {
            val objects = extractJsonObjectsList(rawResp)
            for (item in objects) {
                val name = item.optString(
                    "name",
                    item.optString(
                        "o_name",
                        item.optString(
                            "title",
                            item.optString("movie_name", item.optString("series_name", ""))
                        )
                    )
                ).trim()
                if (name.isEmpty()) continue

                val isSeriesFlag = item.optInt("is_series", 0) == 1 ||
                        item.optString("is_series", "0") == "1" ||
                        (item.has("series") && (item.optJSONArray("series")?.length() ?: 0) > 0)
                val resolvedType = if (contentType == ContentType.MOVIE && isSeriesFlag) {
                    ContentType.SERIES
                } else {
                    contentType
                }

                val cmd = item.optString("cmd", "").trim()
                val itemId = item.optString(
                    "id",
                    item.optString("video_id", item.optString("movie_id", item.optString("series_id", "")))
                ).trim()
                val fixedCmd = if (itemId.isNotEmpty() && cmd.contains("stream=&", ignoreCase = true)) {
                    cmd.replace("stream=&", "stream=$itemId&", ignoreCase = true)
                } else {
                    cmd
                }
                val baseStreamVal = when {
                    fixedCmd.isNotEmpty() -> fixedCmd
                    resolvedType == ContentType.MOVIE && itemId.isNotEmpty() -> "/media/file_$itemId.mpg"
                    resolvedType == ContentType.SERIES && itemId.isNotEmpty() -> "/media/series_$itemId"
                    else -> itemId
                }
                val streamVal = if (itemId.isNotEmpty() && !baseStreamVal.contains("||STALKER_ID=")) {
                    "$baseStreamVal||STALKER_ID=$itemId"
                } else {
                    baseStreamVal
                }

                val genreId = item.optString(
                    "category_id",
                    item.optString("tv_genre_id", item.optString("genre_id", ""))
                ).trim()
                val groupTitle = genreMap[genreId]?.takeIf { it.isNotBlank() } ?: safeDefaultGroup
                val rawLogo = item.optString("logo", item.optString("screenshot_uri", item.optString("poster", "")))
                val fullLogo = resolveFullLogo(endpoint, rawLogo)
                val lastModTs = parseStalkerTimestampSeconds(item)

                channels.add(
                    Channel(
                        id = 0L,
                        playlistId = playlistId,
                        title = name,
                        groupTitle = groupTitle,
                        logoUrl = fullLogo,
                        logo = fullLogo,
                        streamUrl = streamVal,
                        contentType = resolvedType,
                        isFavorite = false,
                        lastModified = lastModTs
                    )
                )
            }
        } catch (_: Exception) {}
        return channels
    }

    private fun extractNumberFromText(text: String, fallback: Int): String {
        val match = Regex("\\d+").find(text)
        return match?.value ?: fallback.toString()
    }

    private fun parseSeasonsAndEpisodesFromResponse(
        rawResp: String,
        playlistId: Long,
        endpoint: String,
        creds: StalkerCredentials,
        token: String,
        seriesChannel: Channel,
        seriesId: String,
        stalkerType: String
    ): List<Channel> {
        val episodes = mutableListOf<Channel>()
        val sep = if (endpoint.contains("?")) "&" else "?"
        val encodedSeriesId = URLEncoder.encode(seriesId, "UTF-8")

        try {
            val root = JSONObject(extractJsonObjectString(rawResp))
            val jsObj = root.optJSONObject("js")
            val dataArray: JSONArray? = jsObj?.optJSONArray("data")
                ?: jsObj?.optJSONArray("items")
                ?: jsObj?.optJSONArray("episodes")
                ?: root.optJSONArray("js")

            if (dataArray == null || dataArray.length() == 0) return emptyList()

            for (i in 0 until dataArray.length()) {
                val obj = dataArray.optJSONObject(i) ?: continue
                val objName = obj.optString("name", obj.optString("title", "")).trim()
                val objCmd = obj.optString("cmd", "").trim()
                val objId = obj.optString("id", "").trim()
                val rawLogo = obj.optString("logo", obj.optString("screenshot_uri", ""))
                val fullLogo = resolveFullLogo(endpoint, rawLogo).ifBlank { seriesChannel.logoUrl }

                val seriesNumsArr = obj.optJSONArray("series")
                if (seriesNumsArr != null && seriesNumsArr.length() > 0) {
                    val seasonNum = obj.optString("season_number", "").trim()
                        .ifEmpty { extractNumberFromText(objName, i + 1) }
                    val baseCmd = objCmd.ifBlank {
                        seriesChannel.streamUrl.substringBefore("||STALKER_ID=").substringBefore("||STALKER_EP=").trim()
                    }

                    for (eIdx in 0 until seriesNumsArr.length()) {
                        val epNumStr = seriesNumsArr.optString(eIdx, (eIdx + 1).toString()).trim()
                            .ifEmpty { (eIdx + 1).toString() }
                        val epTitle = "${seriesChannel.title} - S${seasonNum}E${epNumStr}"
                        val streamVal = "$baseCmd||STALKER_ID=$seriesId||STALKER_EP=$epNumStr"
                        episodes.add(
                            Channel(
                                id = 0L,
                                playlistId = playlistId,
                                title = epTitle,
                                groupTitle = seriesChannel.groupTitle,
                                logoUrl = fullLogo,
                                logo = fullLogo,
                                streamUrl = streamVal,
                                contentType = ContentType.SERIES,
                                isFavorite = false
                            )
                        )
                    }
                    continue
                }

                val isSeasonObj = obj.optInt("is_season", 0) == 1 ||
                        obj.optString("is_season", "0") == "1" ||
                        objName.contains("season", ignoreCase = true) ||
                        objName.contains("sezon", ignoreCase = true)

                if (isSeasonObj && objId.isNotEmpty()) {
                    val seasonNum = obj.optString("season_number", "").trim()
                        .ifEmpty { extractNumberFromText(objName, i + 1) }
                    val encodedSeasonId = URLEncoder.encode(objId, "UTF-8")
                    val seasonUrl1 = "$endpoint${sep}type=$stalkerType&action=get_ordered_list&movie_id=$encodedSeriesId&season_id=$encodedSeasonId&episode_id=0&p=1&JsHttpRequest=1-xml"
                    val seasonResp1 = httpGet(seasonUrl1, creds.mac, creds.portalUrl, token, timeoutMs = 7000)

                    if (!seasonResp1.isNullOrBlank()) {
                        val subEps = mutableListOf<Channel>()
                        subEps.addAll(
                            parseDirectEpisodesArray(
                                rawResp = seasonResp1,
                                playlistId = playlistId,
                                endpoint = endpoint,
                                seriesChannel = seriesChannel,
                                seriesId = seriesId,
                                seasonHint = seasonNum
                            )
                        )
                        val totalSeasonPages = computeMaxPages(seasonResp1, 15)
                        for (pNum in 2..totalSeasonPages) {
                            val pUrl = "$endpoint${sep}type=$stalkerType&action=get_ordered_list&movie_id=$encodedSeriesId&season_id=$encodedSeasonId&episode_id=0&p=$pNum&JsHttpRequest=1-xml"
                            val pResp = httpGet(pUrl, creds.mac, creds.portalUrl, token, timeoutMs = 7000) ?: break
                            val pageEps = parseDirectEpisodesArray(
                                rawResp = pResp,
                                playlistId = playlistId,
                                endpoint = endpoint,
                                seriesChannel = seriesChannel,
                                seriesId = seriesId,
                                seasonHint = seasonNum
                            )
                            if (pageEps.isEmpty()) break
                            subEps.addAll(pageEps)
                        }
                        if (subEps.isNotEmpty()) {
                            episodes.addAll(subEps)
                            continue
                        }
                    }
                }

                val epNumRaw = obj.optString("series_number", obj.optString("episode_num", obj.optString("number", ""))).trim()
                val epNum = epNumRaw.toIntOrNull() ?: (i + 1)
                val seasonNum = obj.optString("season_number", "1").trim().ifEmpty { "1" }
                val epTitle = when {
                    objName.isNotEmpty() && objName.contains(seriesChannel.title, ignoreCase = true) -> objName
                    objName.isNotEmpty() -> "${seriesChannel.title} - S${seasonNum}E${epNum} ($objName)"
                    else -> "${seriesChannel.title} - S${seasonNum}E${epNum}"
                }
                val baseCmd = objCmd.ifBlank {
                    seriesChannel.streamUrl.substringBefore("||STALKER_ID=").substringBefore("||STALKER_EP=").trim()
                        .ifBlank { "/media/file_${objId.ifEmpty { epNum.toString() }}.mpg" }
                }
                val streamVal = "$baseCmd||STALKER_ID=$seriesId||STALKER_EP=$epNum"
                episodes.add(
                    Channel(
                        id = 0L,
                        playlistId = playlistId,
                        title = epTitle,
                        groupTitle = seriesChannel.groupTitle,
                        logoUrl = fullLogo,
                        logo = fullLogo,
                        streamUrl = streamVal,
                        contentType = ContentType.SERIES,
                        isFavorite = false
                    )
                )
            }
        } catch (_: Exception) {}
        return episodes
    }

    private fun parseDirectEpisodesArray(
        rawResp: String,
        playlistId: Long,
        endpoint: String,
        seriesChannel: Channel,
        seriesId: String,
        seasonHint: String
    ): List<Channel> {
        val episodes = mutableListOf<Channel>()
        try {
            val root = JSONObject(extractJsonObjectString(rawResp))
            val jsObj = root.optJSONObject("js")
            val dataArray: JSONArray? = jsObj?.optJSONArray("data")
                ?: jsObj?.optJSONArray("items")
                ?: jsObj?.optJSONArray("episodes")
                ?: root.optJSONArray("js")

            if (dataArray != null) {
                for (i in 0 until dataArray.length()) {
                    val epObj = dataArray.optJSONObject(i) ?: continue
                    val epNumRaw = epObj.optString("series_number", epObj.optString("episode_num", epObj.optString("number", ""))).trim()
                    val epNum = epNumRaw.toIntOrNull() ?: (i + 1)
                    val seasonNum = epObj.optString("season_number", seasonHint).trim().ifEmpty { "1" }
                    val rawTitle = epObj.optString("name", epObj.optString("title", "")).trim()

                    val epTitle = when {
                        rawTitle.isNotEmpty() && rawTitle.contains(seriesChannel.title, ignoreCase = true) -> rawTitle
                        rawTitle.isNotEmpty() -> "${seriesChannel.title} - S${seasonNum}E${epNum} ($rawTitle)"
                        else -> "${seriesChannel.title} - S${seasonNum}E${epNum}"
                    }

                    val epCmd = epObj.optString("cmd", "").trim()
                    val epId = epObj.optString("id", epNum.toString()).trim()
                    val baseCmd = epCmd.ifBlank {
                        seriesChannel.streamUrl.substringBefore("||STALKER_ID=").substringBefore("||STALKER_EP=").trim()
                            .ifBlank { "/media/file_${epId}.mpg" }
                    }
                    val streamVal = "$baseCmd||STALKER_ID=$seriesId||STALKER_EP=$epNum"
                    val rawLogo = epObj.optString("logo", epObj.optString("screenshot_uri", ""))
                    val fullLogo = resolveFullLogo(endpoint, rawLogo).ifBlank { seriesChannel.logoUrl }

                    episodes.add(
                        Channel(
                            id = 0L,
                            playlistId = playlistId,
                            title = epTitle,
                            groupTitle = seriesChannel.groupTitle,
                            logoUrl = fullLogo,
                            logo = fullLogo,
                            streamUrl = streamVal,
                            contentType = ContentType.SERIES,
                            isFavorite = false
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return episodes
    }

    suspend fun fetchEpisodesForSeries(
        rawUrlOrCredential: String,
        playlistId: Long,
        seriesChannel: Channel
    ): List<Channel> = withContext(Dispatchers.IO) {
        val seriesId = if (seriesChannel.streamUrl.contains("||STALKER_ID=")) {
            seriesChannel.streamUrl.substringAfter("||STALKER_ID=").substringBefore("||").trim()
        } else ""
        if (seriesId.isEmpty()) return@withContext listOf(seriesChannel)

        val creds = parseCredentials(rawUrlOrCredential) ?: return@withContext listOf(seriesChannel)
        val session = resolveWorkingSession(creds) ?: return@withContext listOf(seriesChannel)
        val endpoint = session.first
        val token = session.second
        val sep = if (endpoint.contains("?")) "&" else "?"
        val encodedId = URLEncoder.encode(seriesId, "UTF-8")

        val candidateAttempts = listOf(
            "series" to "$endpoint${sep}type=series&action=get_ordered_list&movie_id=$encodedId&season_id=0&episode_id=0&p=1&JsHttpRequest=1-xml",
            "series" to "$endpoint${sep}type=series&action=get_ordered_list&movie_id=$encodedId&p=1&JsHttpRequest=1-xml",
            "vod" to "$endpoint${sep}type=vod&action=get_ordered_list&movie_id=$encodedId&season_id=0&episode_id=0&p=1&JsHttpRequest=1-xml"
        )

        val foundEpisodes = mutableListOf<Channel>()
        for ((typeUsed, url) in candidateAttempts) {
            val resp = httpGet(url, creds.mac, creds.portalUrl, token, timeoutMs = 7000) ?: continue
            val parsed = parseSeasonsAndEpisodesFromResponse(
                rawResp = resp,
                playlistId = playlistId,
                endpoint = endpoint,
                creds = creds,
                token = token,
                seriesChannel = seriesChannel,
                seriesId = seriesId,
                stalkerType = typeUsed
            )
            if (parsed.isNotEmpty()) {
                foundEpisodes.addAll(parsed)
                val totalPages = computeMaxPages(resp, 15)
                for (pNum in 2..totalPages) {
                    val pUrl = url.replace(Regex("[?&]p=\\d+"), "").let { base ->
                        val pSep = if (base.contains("?")) "&" else "?"
                        "$base${pSep}p=$pNum"
                    }
                    val pResp = httpGet(pUrl, creds.mac, creds.portalUrl, token, timeoutMs = 7000) ?: break
                    val pageParsed = parseSeasonsAndEpisodesFromResponse(
                        rawResp = pResp,
                        playlistId = playlistId,
                        endpoint = endpoint,
                        creds = creds,
                        token = token,
                        seriesChannel = seriesChannel,
                        seriesId = seriesId,
                        stalkerType = typeUsed
                    )
                    if (pageParsed.isEmpty()) break
                    foundEpisodes.addAll(pageParsed)
                }
                break
            }
        }

        if (foundEpisodes.isNotEmpty()) {
            foundEpisodes.distinctBy { "${it.title}_${it.streamUrl}" }
        } else {
            listOf(seriesChannel)
        }
    }

    private fun buildOrderedUrlCandidates(
        endpoint: String,
        typeAlias: String,
        stalkerType: String,
        catId: String,
        page: Int
    ): List<String> {
        val sep = if (endpoint.contains("?")) "&" else "?"
        val encodedCat = URLEncoder.encode(catId, "UTF-8")
        return when (stalkerType) {
            "itv" -> listOf(
                "$endpoint${sep}type=$typeAlias&action=get_ordered_list&genre=$encodedCat&fav=0&abc=*&p=$page&JsHttpRequest=1-xml",
                "$endpoint${sep}type=$typeAlias&action=get_ordered_list&category=$encodedCat&p=$page&JsHttpRequest=1-xml"
            )
            "series" -> listOf(
                "$endpoint${sep}type=$typeAlias&action=get_ordered_list&category=$encodedCat&fav=0&abc=*&sortby=added&p=$page&JsHttpRequest=1-xml",
                "$endpoint${sep}type=$typeAlias&action=get_ordered_list&category=$encodedCat&movie_id=0&season_id=0&episode_id=0&p=$page&JsHttpRequest=1-xml",
                "$endpoint${sep}type=$typeAlias&action=get_ordered_list&category=$encodedCat&p=$page&JsHttpRequest=1-xml",
                "$endpoint${sep}type=$typeAlias&action=get_series_list&category=$encodedCat&p=$page&JsHttpRequest=1-xml"
            )
            else -> listOf(
                "$endpoint${sep}type=$typeAlias&action=get_ordered_list&category=$encodedCat&fav=0&abc=*&sortby=added&p=$page&JsHttpRequest=1-xml",
                "$endpoint${sep}type=$typeAlias&action=get_ordered_list&category=$encodedCat&p=$page&JsHttpRequest=1-xml",
                "$endpoint${sep}type=$typeAlias&action=get_ordered_list&genre=$encodedCat&p=$page&JsHttpRequest=1-xml",
                "$endpoint${sep}type=$typeAlias&action=get_vod_list&category=$encodedCat&p=$page&JsHttpRequest=1-xml"
            )
        }
    }

    private fun computeMaxPages(resp: String, fallbackLimit: Int): Int {
        return try {
            val jsObj = JSONObject(extractJsonObjectString(resp)).optJSONObject("js")
            val totalItems = jsObj?.optInt("total_items", 0) ?: 0
            val maxPageItems = jsObj?.optInt("max_page_items", 14) ?: 14
            if (totalItems > 0 && maxPageItems > 0) {
                ((totalItems + maxPageItems - 1) / maxPageItems).coerceIn(1, fallbackLimit)
            } else {
                fallbackLimit
            }
        } catch (_: Exception) {
            fallbackLimit
        }
    }

    private suspend fun fetchVodOrSeriesComplete(
        endpoint: String,
        creds: StalkerCredentials,
        token: String,
        playlistId: Long,
        stalkerType: String,
        contentType: ContentType,
        categories: List<StalkerGenre>,
        maxPagesPerCategory: Int = 45,
        maxCategories: Int = 80
    ): List<Channel> = withContext(Dispatchers.IO) {
        val genreMap = categories.associate { it.id to it.title }
        // Zaman aşımı olsa bile o ana kadar toplanan film/diziler ASLA kaybolmasın diye dışarıda tutulur
        val collected = Collections.synchronizedList(mutableListOf<Channel>())
        val aliases = getTypeAliases(stalkerType)

        withTimeoutOrNull(75000L) {
            if (categories.isNotEmpty()) {
                val targetCats = categories.take(maxCategories)
                for (alias in aliases) {
                    var aliasFoundAny = false
                    for (catBatch in targetCats.chunked(6)) {
                        val batchItems = catBatch.map { cat ->
                            async {
                                val catItems = mutableListOf<Channel>()
                                val p1Urls = buildOrderedUrlCandidates(endpoint, alias, stalkerType, cat.id, 1)
                                var matchedIdx = -1
                                var firstResp: String? = null

                                for ((idx, url) in p1Urls.withIndex()) {
                                    val resp = httpGet(url, creds.mac, creds.portalUrl, token, timeoutMs = 6000) ?: continue
                                    val parsed = parseItemsFromJson(resp, playlistId, endpoint, genreMap, contentType, cat.title)
                                    if (parsed.isNotEmpty()) {
                                        matchedIdx = idx
                                        firstResp = resp
                                        catItems.addAll(parsed)
                                        break
                                    }
                                }

                                if (matchedIdx != -1) {
                                    val snapFirstResp = firstResp
                                    val totalCatPages = if (snapFirstResp != null) {
                                        computeMaxPages(snapFirstResp, maxPagesPerCategory)
                                    } else {
                                        maxPagesPerCategory
                                    }

                                    var page = 2
                                    while (page <= totalCatPages) {
                                        val pageSlice = (page until (page + 5).coerceAtMost(totalCatPages + 1)).toList()
                                        val subPages = pageSlice.map { pNum ->
                                            async {
                                                val pUrl = buildOrderedUrlCandidates(endpoint, alias, stalkerType, cat.id, pNum)[matchedIdx]
                                                val pResp = httpGet(pUrl, creds.mac, creds.portalUrl, token, timeoutMs = 6000)
                                                if (pResp != null) {
                                                    parseItemsFromJson(pResp, playlistId, endpoint, genreMap, contentType, cat.title)
                                                } else {
                                                    emptyList()
                                                }
                                            }
                                        }.awaitAll()

                                        var nonEmptyCount = 0
                                        for (items in subPages) {
                                            if (items.isNotEmpty()) {
                                                nonEmptyCount++
                                                catItems.addAll(items)
                                            }
                                        }
                                        if (nonEmptyCount == 0) break
                                        page += 5
                                    }
                                }
                                catItems
                            }
                        }.awaitAll().flatten()

                        if (batchItems.isNotEmpty()) {
                            aliasFoundAny = true
                            collected.addAll(batchItems)
                        }
                    }
                    if (aliasFoundAny) break
                }
            }

            if (collected.isEmpty()) {
                val wildcardKeys = listOf("*", "0")
                for (alias in aliases) {
                    var foundWildcard = false
                    for (wildKey in wildcardKeys) {
                        val p1Urls = buildOrderedUrlCandidates(endpoint, alias, stalkerType, wildKey, 1)
                        var matchedIdx = -1
                        var firstResp: String? = null

                        for ((idx, url) in p1Urls.withIndex()) {
                            val resp = httpGet(url, creds.mac, creds.portalUrl, token, timeoutMs = 6000) ?: continue
                            val parsed = parseItemsFromJson(resp, playlistId, endpoint, genreMap, contentType, "Genel")
                            if (parsed.isNotEmpty()) {
                                matchedIdx = idx
                                firstResp = resp
                                collected.addAll(parsed)
                                break
                            }
                        }

                        if (matchedIdx != -1) {
                            foundWildcard = true
                            val snapWildFirstResp = firstResp
                            val totalPages = if (snapWildFirstResp != null) {
                                computeMaxPages(snapWildFirstResp, maxPagesPerCategory)
                            } else {
                                maxPagesPerCategory
                            }

                            var page = 2
                            while (page <= totalPages) {
                                val pageSlice = (page until (page + 6).coerceAtMost(totalPages + 1)).toList()
                                val subPages = pageSlice.map { pNum ->
                                    async {
                                        val pUrl = buildOrderedUrlCandidates(endpoint, alias, stalkerType, wildKey, pNum)[matchedIdx]
                                        val pResp = httpGet(pUrl, creds.mac, creds.portalUrl, token, timeoutMs = 6000)
                                        if (pResp != null) {
                                            parseItemsFromJson(pResp, playlistId, endpoint, genreMap, contentType, "Genel")
                                        } else {
                                            emptyList()
                                        }
                                    }
                                }.awaitAll()

                                var anyNonEmpty = false
                                for (items in subPages) {
                                    if (items.isNotEmpty()) {
                                        anyNonEmpty = true
                                        collected.addAll(items)
                                    }
                                }
                                if (!anyNonEmpty) break
                                page += 6
                            }
                            break
                        }
                    }
                    if (foundWildcard) break
                }
            }
        }

        val snapshot = synchronized(collected) { collected.toList() }
        snapshot.distinctBy { "${it.contentType}_${it.groupTitle}_${it.title}_${it.streamUrl}" }
    }

    suspend fun resolvePlayableUrl(
        rawUrlOrCredential: String,
        rawCmd: String,
        contentType: ContentType = ContentType.LIVE
    ): String = withContext(Dispatchers.IO) {
        val fallbackId = if (rawCmd.contains("||STALKER_ID=")) {
            rawCmd.substringAfter("||STALKER_ID=").substringBefore("||").trim()
        } else ""
        val episodeNum = if (rawCmd.contains("||STALKER_EP=")) {
            rawCmd.substringAfter("||STALKER_EP=").substringBefore("||").trim()
        } else ""
        val trimmedCmd = rawCmd.substringBefore("||STALKER_ID=").substringBefore("||STALKER_EP=").trim()
        if (trimmedCmd.isEmpty()) return@withContext ""

        val creds = parseCredentials(rawUrlOrCredential)
        if (creds == null) {
            return@withContext cleanStreamCmd(trimmedCmd, "", fallbackId)
        }

        val session = resolveWorkingSession(creds)
            ?: return@withContext cleanStreamCmd(trimmedCmd, extractOrigin(creds.portalUrl), fallbackId)
        val endpoint = session.first
        val token = session.second
        val origin = extractOrigin(endpoint).ifBlank { extractOrigin(creds.portalUrl) }
        val sep = if (endpoint.contains("?")) "&" else "?"
        val stalkerType = when (contentType) {
            ContentType.LIVE -> "itv"
            ContentType.MOVIE -> "vod"
            ContentType.SERIES -> "series"
        }

        val cmdVariants = linkedSetOf<String>()
        if (fallbackId.isNotEmpty() && trimmedCmd.contains("stream=&", ignoreCase = true)) {
            cmdVariants.add(trimmedCmd.replace("stream=&", "stream=$fallbackId&", ignoreCase = true))
        }
        cmdVariants.add(trimmedCmd)
        if (contentType == ContentType.LIVE && fallbackId.isNotEmpty()) {
            cmdVariants.add("ffrt http://localhost/ch/$fallbackId")
        }
        val cleanedInput = cleanStreamCmd(trimmedCmd, origin, fallbackId)
        if (cleanedInput.isNotEmpty()) cmdVariants.add(cleanedInput)
        if (contentType == ContentType.MOVIE && fallbackId.isNotEmpty()) {
            cmdVariants.add("/media/file_$fallbackId.mpg")
        }

        val encodedEp = URLEncoder.encode(episodeNum, "UTF-8")

        for (candidateCmd in cmdVariants) {
            val encodedCmd = URLEncoder.encode(candidateCmd, "UTF-8")
            val attemptUrls = listOf(
                "$endpoint${sep}type=$stalkerType&action=create_link&cmd=$encodedCmd&series=$encodedEp&forced_storage=0&disable_ad=0&download=0&force_ch_link_check=0&JsHttpRequest=1-xml",
                "$endpoint${sep}type=$stalkerType&action=create_link&cmd=$encodedCmd&series=$encodedEp&JsHttpRequest=1-xml"
            )

            for (createUrl in attemptUrls) {
                val resp = httpGet(createUrl, creds.mac, creds.portalUrl, token, timeoutMs = 8000)
                if (!resp.isNullOrBlank()) {
                    try {
                        val root = JSONObject(extractJsonObjectString(resp))
                        val resolvedCmd = root.optJSONObject("js")?.optString("cmd", "")
                            ?: root.optString("js", "")
                        val cleaned = cleanStreamCmd(resolvedCmd, origin, fallbackId)
                        if (cleaned.startsWith("http://", ignoreCase = true) || cleaned.startsWith("https://", ignoreCase = true)) {
                            return@withContext cleaned
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        cleanStreamCmd(trimmedCmd, origin, fallbackId)
    }

    suspend fun fetchLiveGenres(rawUrlOrCredential: String): List<StalkerGenre> = withContext(Dispatchers.IO) {
        val creds = parseCredentials(rawUrlOrCredential) ?: return@withContext emptyList()
        val session = resolveWorkingSession(creds) ?: return@withContext emptyList()
        fetchCategoriesByType(session.first, creds, session.second, "itv")
    }

    suspend fun fetchChannelsWithCategories(
        rawUrlOrCredential: String,
        playlistId: Long,
        onProgress: ((percent: Int, liveCount: Int) -> Unit)? = null
    ): List<Channel> = withContext(Dispatchers.IO) {
        lastError = ""
        val creds = parseCredentials(rawUrlOrCredential) ?: return@withContext emptyList()
        val session = resolveWorkingSession(creds) ?: return@withContext emptyList()
        val endpoint = session.first
        val token = session.second

        // Canlı, Film ve Dizi kategorilerini paralel çek
        val (liveGenres, vodCategories, seriesCategories) = coroutineScope {
            val liveCatDef = async { fetchCategoriesByType(endpoint, creds, token, "itv") }
            val vodCatDef = async { fetchCategoriesByType(endpoint, creds, token, "vod") }
            val serCatDef = async { fetchCategoriesByType(endpoint, creds, token, "series") }
            Triple(liveCatDef.await(), vodCatDef.await(), serCatDef.await())
        }

        val liveGenreMap = liveGenres.associate { it.id to it.title }

        withContext(Dispatchers.Main) {
            onProgress?.invoke(42, 0)
        }

        // Canlı TV, Filmler ve Dizileri paralel olarak çek (3 kat daha hızlı)
        val (liveChannels, vodItems, seriesItems) = coroutineScope {
            val liveDeferred = async {
                val sep = if (endpoint.contains("?")) "&" else "?"
                val allChannelsUrl = "$endpoint${sep}type=itv&action=get_all_channels&JsHttpRequest=1-xml"
                val rawResp = httpGet(allChannelsUrl, creds.mac, creds.portalUrl, token, timeoutMs = 14000)
                val liveList = mutableListOf<Channel>()
                if (!rawResp.isNullOrBlank()) {
                    liveList.addAll(parseItemsFromJson(rawResp, playlistId, endpoint, liveGenreMap, ContentType.LIVE))
                }
                if (liveList.isEmpty()) {
                    liveList.addAll(
                        fetchVodOrSeriesComplete(
                            endpoint = endpoint,
                            creds = creds,
                            token = token,
                            playlistId = playlistId,
                            stalkerType = "itv",
                            contentType = ContentType.LIVE,
                            categories = liveGenres,
                            maxPagesPerCategory = 35,
                            maxCategories = 60
                        )
                    )
                }
                withContext(Dispatchers.Main) {
                    onProgress?.invoke(62, liveList.size)
                }
                liveList
            }

            val vodDeferred = async {
                fetchVodOrSeriesComplete(
                    endpoint = endpoint,
                    creds = creds,
                    token = token,
                    playlistId = playlistId,
                    stalkerType = "vod",
                    contentType = ContentType.MOVIE,
                    categories = vodCategories,
                    maxPagesPerCategory = 45,
                    maxCategories = 80
                )
            }

            val seriesDeferred = async {
                fetchVodOrSeriesComplete(
                    endpoint = endpoint,
                    creds = creds,
                    token = token,
                    playlistId = playlistId,
                    stalkerType = "series",
                    contentType = ContentType.SERIES,
                    categories = seriesCategories,
                    maxPagesPerCategory = 45,
                    maxCategories = 80
                )
            }

            Triple(liveDeferred.await(), vodDeferred.await(), seriesDeferred.await())
        }

        val allItems = ArrayList<Channel>(liveChannels.size + vodItems.size + seriesItems.size)
        allItems.addAll(liveChannels)
        allItems.addAll(vodItems)
        allItems.addAll(seriesItems)

        lastError = "Canlı:${liveChannels.size} | Film:${vodItems.size} | Dizi:${seriesItems.size}"

        withContext(Dispatchers.Main) {
            onProgress?.invoke(84, liveChannels.size)
        }

        allItems
    }

    // ─────────────────────────────────────────────────────────────
    // EPG (yayın akışı)
    // ─────────────────────────────────────────────────────────────
    data class StalkerEpgItem(
        val title: String,
        val startText: String,
        val startSec: Long,
        val stopSec: Long
    )

    private val epgSessionCache = mutableMapOf<String, Pair<String, String>>()

    suspend fun fetchShortEpg(rawUrlOrCredential: String, rawStreamVal: String): List<StalkerEpgItem> =
        withContext(Dispatchers.IO) {
            val channelId = when {
                rawStreamVal.contains("||STALKER_ID=") ->
                    rawStreamVal.substringAfter("||STALKER_ID=").substringBefore("||").trim()
                else ->
                    Regex("/ch/(\\d+)").find(rawStreamVal)?.groupValues?.get(1) ?: ""
            }
            if (channelId.isBlank()) return@withContext emptyList<StalkerEpgItem>()

            val creds = parseCredentials(rawUrlOrCredential) ?: return@withContext emptyList<StalkerEpgItem>()
            val cacheKey = creds.mac + "|" + creds.portalUrl

            val cachedSession = synchronized(epgSessionCache) { epgSessionCache[cacheKey] }
            val session: Pair<String, String> = cachedSession
                ?: (resolveWorkingSession(creds) ?: return@withContext emptyList<StalkerEpgItem>()).also { fresh ->
                    synchronized(epgSessionCache) { epgSessionCache[cacheKey] = fresh }
                }

            fun buildUrl(endpoint: String): String {
                val sep = if (endpoint.contains("?")) "&" else "?"
                return "$endpoint${sep}type=itv&action=get_short_epg&ch_id=${URLEncoder.encode(channelId, "UTF-8")}&size=8&JsHttpRequest=1-xml"
            }

            var body = httpGet(buildUrl(session.first), creds.mac, creds.portalUrl, session.second)
            if (body == null) {
                synchronized(epgSessionCache) { epgSessionCache.remove(cacheKey) }
                val fresh = resolveWorkingSession(creds) ?: return@withContext emptyList<StalkerEpgItem>()
                synchronized(epgSessionCache) { epgSessionCache[cacheKey] = fresh }
                body = httpGet(buildUrl(fresh.first), creds.mac, creds.portalUrl, fresh.second)
            }
            if (body == null) return@withContext emptyList<StalkerEpgItem>()

            val result = mutableListOf<StalkerEpgItem>()
            try {
                val root = JSONObject(extractJsonObjectString(body))
                val arr: JSONArray = root.optJSONArray("js")
                    ?: root.optJSONObject("js")?.optJSONArray("data")
                    ?: return@withContext emptyList<StalkerEpgItem>()
                val showFmt = java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
                val portalFmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("name", "").trim()
                    if (title.isEmpty()) continue
                    var start = o.optLong("start_timestamp", 0L)
                    var stop = o.optLong("stop_timestamp", 0L)
                    if (start <= 0L) {
                        start = try { (portalFmt.parse(o.optString("time", ""))?.time ?: 0L) / 1000L } catch (_: Exception) { 0L }
                    }
                    if (stop <= 0L) {
                        stop = try { (portalFmt.parse(o.optString("time_to", ""))?.time ?: 0L) / 1000L } catch (_: Exception) { 0L }
                    }
                    val startText = if (start > 0L) showFmt.format(java.util.Date(start * 1000L)) else ""
                    result.add(StalkerEpgItem(title, startText, start, stop))
                }
            } catch (_: Exception) {
            }
            result
        }

    fun fetchShortEpgBlocking(
        rawUrlOrCredential: String,
        rawStreamVal: String,
        timeShiftHours: Int = 0
    ): List<EpgProgram> {
        val channelId = when {
            rawStreamVal.contains("||STALKER_ID=") ->
                rawStreamVal.substringAfter("||STALKER_ID=").substringBefore("||").trim()
            else ->
                Regex("/ch/(\\d+)").find(rawStreamVal)?.groupValues?.get(1) ?: ""
        }
        if (channelId.isBlank()) return emptyList()

        val creds = parseCredentials(rawUrlOrCredential) ?: return emptyList()
        val cacheKey = creds.mac + "|" + creds.portalUrl

        val cachedSession = synchronized(epgSessionCache) { epgSessionCache[cacheKey] }
        val session: Pair<String, String> = cachedSession
            ?: (resolveWorkingSession(creds) ?: return emptyList()).also { fresh ->
                synchronized(epgSessionCache) { epgSessionCache[cacheKey] = fresh }
            }

        fun buildUrl(endpoint: String): String {
            val sep = if (endpoint.contains("?")) "&" else "?"
            return "$endpoint${sep}type=itv&action=get_short_epg&ch_id=${URLEncoder.encode(channelId, "UTF-8")}&size=10&JsHttpRequest=1-xml"
        }

        var body = httpGet(buildUrl(session.first), creds.mac, creds.portalUrl, session.second, timeoutMs = 6000)
        if (body == null) {
            synchronized(epgSessionCache) { epgSessionCache.remove(cacheKey) }
            val fresh = resolveWorkingSession(creds) ?: return emptyList()
            synchronized(epgSessionCache) { epgSessionCache[cacheKey] = fresh }
            body = httpGet(buildUrl(fresh.first), creds.mac, creds.portalUrl, fresh.second, timeoutMs = 6000)
        }
        if (body == null) return emptyList()

        val result = mutableListOf<EpgProgram>()
        try {
            val root = JSONObject(extractJsonObjectString(body))
            val arr: JSONArray = root.optJSONArray("js")
                ?: root.optJSONObject("js")?.optJSONArray("data")
                ?: return emptyList()
            val showFmt = java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
            val portalFmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val shiftSec = timeShiftHours * 3600L

            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("name", "").trim()
                if (title.isEmpty()) continue
                val desc = o.optString("descr", o.optString("description", "")).trim()
                var rawStart = o.optLong("start_timestamp", 0L)
                var rawStop = o.optLong("stop_timestamp", 0L)
                if (rawStart <= 0L) {
                    rawStart = try { (portalFmt.parse(o.optString("time", ""))?.time ?: 0L) / 1000L } catch (_: Exception) { 0L }
                }
                if (rawStop <= 0L) {
                    rawStop = try { (portalFmt.parse(o.optString("time_to", ""))?.time ?: 0L) / 1000L } catch (_: Exception) { 0L }
                }
                val startTs = if (rawStart > 0L) rawStart + shiftSec else 0L
                val stopTs = if (rawStop > 0L) rawStop + shiftSec else 0L
                val startText = if (startTs > 0L) showFmt.format(java.util.Date(startTs * 1000L)) else ""
                val endText = if (stopTs > 0L) showFmt.format(java.util.Date(stopTs * 1000L)) else ""
                val hasArch = o.optInt("mark_archive", 0) == 1 || o.optInt("has_archive", 0) == 1

                result.add(
                    EpgProgram(
                        title = title,
                        startTime = startText,
                        endTime = endText,
                        description = desc,
                        startTimestampSec = startTs,
                        stopTimestampSec = stopTs,
                        hasArchive = hasArch
                    )
                )
            }
        } catch (_: Exception) {
        }
        return result
    }

    // ─────────────────────────────────────────────────────────────
    // HESAP BİTİŞ TARİHİ (Stalker)
    // ─────────────────────────────────────────────────────────────
    suspend fun fetchAccountExpiryDate(rawUrlOrCredential: String): String? =
        withContext(Dispatchers.IO) {
            val creds = parseCredentials(rawUrlOrCredential) ?: return@withContext null
            val session = resolveWorkingSession(creds) ?: return@withContext null
            val endpoint = session.first
            val token = session.second
            val sep = if (endpoint.contains("?")) "&" else "?"

            val candidateKeys = listOf(
                "phone",
                "end_date",
                "expire_billing_date",
                "tariff_expired_date",
                "exp_date",
                "expire_date"
            )

            fun extractDateFromJson(rawBody: String?): String? {
                if (rawBody.isNullOrBlank()) return null
                return try {
                    val js = JSONObject(extractJsonObjectString(rawBody)).optJSONObject("js") ?: return null
                    for (key in candidateKeys) {
                        val value = js.optString(key, "").trim()
                        if (value.isNotEmpty() &&
                            !value.equals("null", ignoreCase = true) &&
                            !value.equals("false", ignoreCase = true) &&
                            value != "0" &&
                            value != "0000-00-00" &&
                            value != "0000-00-00 00:00:00"
                        ) {
                            return value
                        }
                    }
                    null
                } catch (_: Exception) {
                    null
                }
            }

            val infoUrl = "$endpoint${sep}type=account_info&action=get_main_info&JsHttpRequest=1-xml"
            val infoDate = extractDateFromJson(httpGet(infoUrl, creds.mac, creds.portalUrl, token))
            if (!infoDate.isNullOrBlank()) return@withContext infoDate

            val profileUrl = "$endpoint${sep}type=stb&action=get_profile&JsHttpRequest=1-xml"
            extractDateFromJson(httpGet(profileUrl, creds.mac, creds.portalUrl, token))
        }
}
