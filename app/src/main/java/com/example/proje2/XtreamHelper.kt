package com.example.proje2

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object XtreamHelper {
    fun fetchUserInfo(urlStr: String): Pair<String, String>? {
        try {
            val uri = URL(urlStr)
            val query = uri.query ?: return null

            var username = ""
            var password = ""

            val params = query.split("&")
            for (param in params) {
                val pair = param.split("=")
                if (pair.size == 2) {
                    if (pair[0].equals("username", true)) username = pair[1]
                    if (pair[0].equals("password", true)) password = pair[1]
                }
            }

            if (username.isEmpty() || password.isEmpty()) return null

            val baseUrl = "${uri.protocol}://${uri.host}${if (uri.port != -1) ":${uri.port}" else ""}"
            val apiUrl = "$baseUrl/player_api.php?username=$username&password=$password"

            val conn = URL(apiUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 8000

            if (conn.responseCode == 200) {
                val response = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(response)
                val userInfo = json.getJSONObject("user_info")

                val status = userInfo.optString("status", "Bilinmiyor")
                val expTimestamp = userInfo.optString("exp_date", "0").toLongOrNull() ?: 0L

                val expDateStr = if (expTimestamp > 0) {
                    val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
                    val date = Date(expTimestamp * 1000L) // Milisaniyeye çeviriyoruz
                    sdf.format(date)
                } else {
                    "Sınırsız / Tarih Yok"
                }

                return Pair(status, expDateStr)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }
}