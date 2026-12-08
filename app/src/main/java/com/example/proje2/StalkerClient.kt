package com.example.proje2

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class StalkerClient {

    private var sessionCookie: String = ""

    fun getChannelsFromStalker(portalUrl: String, macAddress: String): List<Channel> {
        val allChannels = mutableListOf<Channel>()
        try {
            val formattedMac = macAddress.trim().uppercase()
            var cleanUrl = portalUrl.trim().trimEnd('/')
            if (cleanUrl.endsWith("/c")) {
                cleanUrl = cleanUrl.substring(0, cleanUrl.length - 2)
            }
            cleanUrl = cleanUrl.trimEnd('/')

            val portalRoots = listOf(
                "$cleanUrl/stalker_portal/server/load.php",
                "$cleanUrl/c/server/load.php",
                "$cleanUrl/server/load.php",
                "$cleanUrl/load.php"
            )

            var workingServerUrl = ""
            var token: String? = null
            val deviceId = generateMD5(formattedMac)
            val serialNumber = generateSerialNumber(formattedMac)

            for (rootUrl in portalRoots) {
                try {
                    initPortalSession(rootUrl.substring(0, rootUrl.lastIndexOf("/server")), formattedMac)

                    val handshakeUrl = "$rootUrl?type=stb&action=handshake&token=&mac=$formattedMac&stb_type=MAG250&sn=$serialNumber&device_id=$deviceId&device_id2=$deviceId&ver=ImageDescription:%200.2.18-r14-250;"
                    val response = executeRequest(handshakeUrl, formattedMac, null)

                    if (response.isNotBlank() && response.contains("token")) {
                        val json = JSONObject(response)
                        token = json.optJSONObject("js")?.optString("token", null)
                        if (!token.isNullOrEmpty()) {
                            workingServerUrl = rootUrl
                            break
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            if (workingServerUrl.isNotEmpty() && !token.isNullOrEmpty()) {
                val profileUrl = "$workingServerUrl?type=stb&action=get_profile&hd=1&mac=$formattedMac&token=$token&sn=$serialNumber&device_id=$deviceId"
                executeRequest(profileUrl, formattedMac, token)

                // Paralel ve Hızlı Çekim (Canlı, Film, Dizi)
                val executor = Executors.newFixedThreadPool(3)

                val liveTask = Callable { fetchGroupedData(workingServerUrl, token!!, formattedMac, deviceId, serialNumber, "itv", "Canlı Yayınlar") }
                val vodTask = Callable { fetchGroupedData(workingServerUrl, token!!, formattedMac, deviceId, serialNumber, "vod", "Sinema / Filmler") }
                val seriesTask = Callable { fetchGroupedData(workingServerUrl, token!!, formattedMac, deviceId, serialNumber, "series", "Diziler") }

                val futures = executor.invokeAll(listOf(liveTask, vodTask, seriesTask))
                executor.shutdown()

                for (future in futures) {
                    try {
                        allChannels.addAll(future.get())
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }

        } catch (e: Exception) {
            e.printStackTrace()
        }
        return allChannels
    }

    private fun fetchGroupedData(
        serverUrl: String,
        token: String,
        mac: String,
        deviceId: String,
        sn: String,
        actionType: String,
        defaultGroup: String
    ): List<Channel> {
        val list = mutableListOf<Channel>()
        try {
            val type = when(actionType) {
                "itv" -> ContentType.LIVE
                "vod" -> ContentType.MOVIE
                else -> ContentType.SERIES
            }

            // 1. ADIM: Kategorileri tek seferde çekip sözlük yapıyoruz (ID -> Kategori Adı)
            val categoryMap = mutableMapOf<String, String>()
            categoryMap["0"] = defaultGroup

            val catUrl = "$serverUrl?type=$actionType&action=get_categories&mac=$mac&token=$token&sn=$sn&device_id=$deviceId"
            val catResponse = executeRequest(catUrl, mac, token)

            if (catResponse.isNotBlank()) {
                try {
                    val trimmed = catResponse.trim()
                    val catArray = if (trimmed.startsWith("[")) {
                        JSONArray(trimmed)
                    } else {
                        val rootObj = JSONObject(trimmed)
                        rootObj.optJSONObject("js")?.optJSONArray("data")
                            ?: rootObj.optJSONObject("js")?.optJSONArray("rows")
                            ?: rootObj.optJSONArray("data")
                            ?: rootObj.optJSONArray("rows")
                            ?: JSONArray()
                    }

                    for (i in 0 until catArray.length()) {
                        val catItem = catArray.optJSONObject(i) ?: continue
                        val catId = catItem.optString("id", catItem.optString("alias", ""))
                        val catTitle = catItem.optString("title", catItem.optString("name", ""))
                        if (catId.isNotBlank() && catTitle.isNotBlank() && catTitle != "null") {
                            categoryMap[catId] = catTitle
                        }
                    }
                } catch (_: Exception) {}
            }

            // 2. ADIM: Sayfaları hızlıca tarayıp her içeriği sözlükten kategori adıyla eşleştiriyoruz
            var page = 1
            var keepFetching = true

            while (keepFetching && page <= 15) {
                val dataUrl = "$serverUrl?type=$actionType&action=get_ordered_list&mac=$mac&token=$token&p=$page&max_rows=100&category=0&sn=$sn&device_id=$deviceId"
                val response = executeRequest(dataUrl, mac, token)

                if (response.isBlank() || !response.contains("js")) break

                val json = JSONObject(response)
                val js = json.optJSONObject("js")
                val dataArray = js?.optJSONArray("data") ?: js?.optJSONArray("rows") ?: JSONArray()

                if (dataArray.length() == 0) {
                    keepFetching = false
                    break
                }

                for (i in 0 until dataArray.length()) {
                    val item = dataArray.getJSONObject(i)
                    val title = item.optString("name", item.optString("title", "İçerik"))
                    var cmd = item.optString("cmd", item.optString("path", ""))
                    val logo = item.optString("screenshot_uri", item.optString("logo", null))

                    // Kategori ID'sini sözlükte arıyoruz, bulamazsak içeriğin kendi alanına bakıyoruz
                    val catId = item.optString("category_id", item.optString("tv_genre_id", item.optString("cat_id", "0")))
                    val groupName = categoryMap[catId] ?: item.optString("category_name", defaultGroup)

                    if (cmd.startsWith("ffmpeg ")) cmd = cmd.replace("ffmpeg ", "")
                    if (cmd.startsWith("auto ")) cmd = cmd.replace("auto ", "")

                    list.add(
                        Channel(
                            title = title,
                            streamUrl = cmd,
                            logoUrl = if (logo.isNullOrBlank()) null else logo,
                            groupTitle = if (groupName.isBlank() || groupName == "null") defaultGroup else groupName,
                            contentType = type,
                            seriesName = if (type == ContentType.SERIES) title else null,
                            seasonNumber = 1,
                            episodeNumber = 1
                        )
                    )
                }

                if (dataArray.length() < 10) {
                    keepFetching = false
                }
                page++
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return list
    }

    private fun initPortalSession(baseUrl: String, mac: String) {
        var conn: HttpURLConnection? = null
        try {
            val url = URL("$baseUrl/portal.php?mac=$mac")
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3")
            conn.connectTimeout = 5000
            conn.connect()

            val cookies = conn.headerFields["Set-Cookie"]
            if (cookies != null) {
                for (cookie in cookies) {
                    if (cookie.contains("PHPSESSID")) {
                        sessionCookie = cookie.split(";")[0]
                        break
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
    }

    private fun generateMD5(input: String): String {
        return try {
            val md = MessageDigest.getInstance("MD5")
            val digest = md.digest(input.toByteArray())
            digest.joinToString("") { "%02x".format(it) }.uppercase()
        } catch (e: Exception) {
            "00000000000000000000000000000000"
        }
    }

    private fun generateSerialNumber(mac: String): String {
        val cleanMac = mac.replace(":", "")
        return if (cleanMac.length >= 12) "002${cleanMac.substring(cleanMac.length - 10)}" else "0021234567890"
    }

    private fun executeRequest(urlString: String, mac: String, token: String?): String {
        var conn: HttpURLConnection? = null
        try {
            val url = URL(urlString)
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true

            val cookieSb = StringBuilder("mac=$mac; stb_lang=en; timezone=Europe/Istanbul")
            if (!token.isNullOrEmpty()) cookieSb.append("; token=$token")
            if (sessionCookie.isNotBlank()) cookieSb.append("; $sessionCookie")

            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3")
            conn.setRequestProperty("X-User-Agent", "Model: MAG250; Link: WiFi")
            conn.setRequestProperty("Cookie", cookieSb.toString())
            conn.setRequestProperty("Accept", "*/*")
            conn.connectTimeout = 8000
            conn.readTimeout = 8000

            val inputStream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream ?: return ""
            val reader = BufferedReader(InputStreamReader(inputStream))
            val sb = StringBuilder()
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                sb.append(line).append("\n")
            }
            reader.close()
            return sb.toString()
        } catch (e: Exception) {
            return ""
        } finally {
            conn?.disconnect()
        }
    }
}