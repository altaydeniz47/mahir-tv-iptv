package com.example.proje2

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import org.json.JSONArray
import org.json.JSONObject

data class AppNotificationItem(
    val id: String,
    val type: String,          // "SERIES_NEW" veya "SPORT_MATCH"
    val title: String,
    val subtitle: String,
    val timestampMs: Long,
    val isRead: Boolean,
    val playlistId: Long = -1L,
    val streamUrl: String = "",
    val channelTitle: String = "",
    val groupName: String = "",
    val contentType: String = "LIVE"
)

data class ScheduledSportReminder(
    val key: String,
    val matchTitle: String,
    val channelTitle: String,
    val panelName: String,
    val streamUrl: String,
    val playlistId: Long,
    val groupName: String,
    val startSec: Long,
    val startText: String,
    val triggerAtMs: Long,
    val notifiedInApp: Boolean = false
)

object NotificationCenterManager {

    private const val PREFS_NAME = "IPTV_Prefs"
    private const val KEY_NOTIFICATIONS = "dashboard_notifications_json"
    private const val KEY_SPORT_REMINDERS_META = "sports_scheduled_reminders_json"
    private const val MAX_NOTIFICATIONS = 40
    // Daha önce bildirimi gösterilmiş her kimliğin kalıcı kaydı (panel güncellense, liste temizlense bile tekrar bildirim gelmez)
    private const val KEY_SEEN_IDS = "dashboard_notification_seen_ids"
    private const val MAX_SEEN_IDS = 3000

    // =========================================================================
    // PANELE ÖZEL EPG SAAT KAYDIRMA VE GÜNCELLEME TARİHİ YARDIMCILARI
    // =========================================================================

    fun getPanelTimeShift(context: Context, playlistId: Long): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (playlistId > 0L && prefs.contains("panel_epg_time_shift_$playlistId")) {
            return prefs.getInt("panel_epg_time_shift_$playlistId", 0)
        }
        return 0
    }

    fun setPanelTimeShift(context: Context, playlistId: Long, hours: Int) {
        if (playlistId <= 0L) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt("panel_epg_time_shift_$playlistId", hours.coerceIn(-12, 12)).apply()
        XtreamApiClient.clearPanelEpgCache(playlistId)
        SportsActivity.clearSportsEpgCache()
    }

    fun formatTimeShiftLabel(hours: Int): String = when {
        hours > 0 -> "+$hours Saat"
        hours == 0 -> "0 Saat (Varsayılan)"
        else -> "$hours Saat"
    }

    fun markPanelEpgUpdated(context: Context, playlistId: Long, timestampMs: Long = System.currentTimeMillis()) {
        if (playlistId <= 0L) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong("panel_epg_last_updated_$playlistId", timestampMs)
            .apply()
    }

    fun getPanelEpgLastUpdated(context: Context, playlistId: Long): Long {
        if (playlistId <= 0L) return 0L
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong("panel_epg_last_updated_$playlistId", 0L)
    }

    fun refreshPanelEpgAsync(
        context: Context,
        playlistId: Long,
        onComplete: (Boolean, Int) -> Unit
    ) {
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            var loadedCount = 0
            var success = false
            try {
                XtreamApiClient.clearPanelEpgCache(playlistId)
                SportsActivity.clearSportsEpgCache()

                val db = DatabaseHelper.getInstance(appCtx)
                val playlist = db.getAllPlaylists().firstOrNull { it.id == playlistId }
                val plUrl = playlist?.urlOrPath?.trim().orEmpty()
                val shift = getPanelTimeShift(appCtx, playlistId)
                val liveChannels = db.getChannelsByType(playlistId, ContentType.LIVE).take(12)

                val client = XtreamApiClient()
                if (liveChannels.isNotEmpty()) {
                    for (ch in liveChannels) {
                        val progs = try {
                            client.getPanelEpgForChannel(
                                context = appCtx,
                                playlistId = playlistId,
                                playlistUrl = plUrl,
                                channelTitle = ch.title,
                                streamUrl = ch.streamUrl,
                                timeShiftHours = shift,
                                fullWithArchive = false
                            )
                        } catch (_: Exception) {
                            emptyList()
                        }
                        if (progs.isNotEmpty()) {
                            loadedCount += progs.size
                            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            val hasXmltv = !prefs.getString("panel_epg_file_$playlistId", "").isNullOrBlank() ||
                                    !prefs.getString("panel_epg_url_$playlistId", "").isNullOrBlank()
                            if (hasXmltv) break
                        }
                    }
                }
                markPanelEpgUpdated(appCtx, playlistId)
                success = true
            } catch (_: Exception) {
                success = false
            }

            withContext(Dispatchers.Main) {
                onComplete(success, loadedCount)
            }
        }
    }

    // =========================================================================
    // ANA SAYFA BİLDİRİM MERKEZİ (DİZİ YENİ BÖLÜM + MAÇ HATIRLATICI)
    // =========================================================================

    @Synchronized
    fun getNotifications(context: Context): List<AppNotificationItem> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_NOTIFICATIONS, "") ?: ""
        if (raw.isBlank()) return emptyList()
        val list = mutableListOf<AppNotificationItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "")
                val title = obj.optString("title", "")
                if (id.isBlank() || title.isBlank()) continue
                list.add(
                    AppNotificationItem(
                        id = id,
                        type = obj.optString("type", "SPORT_MATCH"),
                        title = title,
                        subtitle = obj.optString("subtitle", ""),
                        timestampMs = obj.optLong("timestampMs", 0L),
                        isRead = obj.optBoolean("isRead", false),
                        playlistId = obj.optLong("playlistId", -1L),
                        streamUrl = obj.optString("streamUrl", ""),
                        channelTitle = obj.optString("channelTitle", ""),
                        groupName = obj.optString("groupName", "Genel"),
                        contentType = obj.optString("contentType", "LIVE")
                    )
                )
            }
        } catch (_: Exception) {}
        return list.sortedByDescending { it.timestampMs }
    }

    @Synchronized
    private fun saveNotifications(context: Context, list: List<AppNotificationItem>) {
        val arr = JSONArray()
        list.sortedByDescending { it.timestampMs }.take(MAX_NOTIFICATIONS).forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("type", item.type)
                put("title", item.title)
                put("subtitle", item.subtitle)
                put("timestampMs", item.timestampMs)
                put("isRead", item.isRead)
                put("playlistId", item.playlistId)
                put("streamUrl", item.streamUrl)
                put("channelTitle", item.channelTitle)
                put("groupName", item.groupName)
                put("contentType", item.contentType)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NOTIFICATIONS, arr.toString())
            .apply()
    }

    @Synchronized
    private fun getSeenIds(context: Context): LinkedHashSet<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SEEN_IDS, "") ?: ""
        val set = LinkedHashSet<String>()
        if (raw.isBlank()) return set
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotBlank()) set.add(v)
            }
        } catch (_: Exception) {}
        return set
    }

    @Synchronized
    private fun saveSeenIds(context: Context, ids: LinkedHashSet<String>) {
        // En eski kayıtlar listenin başında durur; sınırı aşarsa en eskiler atılır
        val trimmed = if (ids.size > MAX_SEEN_IDS) ids.toList().takeLast(MAX_SEEN_IDS) else ids.toList()
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SEEN_IDS, arr.toString())
            .apply()
    }

    @Synchronized
    fun addNotification(context: Context, item: AppNotificationItem): Boolean {
        val current = getNotifications(context).toMutableList()
        val seen = getSeenIds(context)
        // İlk çalıştırmada mevcut bildirimleri de "görüldü" say
        var seenChanged = false
        current.forEach { if (seen.add(it.id)) seenChanged = true }

        // Aynı bildirim daha önce hiç gösterildiyse (silinmiş ya da listeden düşmüş olsa bile) tekrar ekleme
        if (seen.contains(item.id)) {
            if (seenChanged) saveSeenIds(context, seen)
            return false
        }
        current.add(0, item)
        saveNotifications(context, current)
        seen.add(item.id)
        saveSeenIds(context, seen)
        return true
    }

    @Synchronized
    fun markRead(context: Context, notificationId: String) {
        val updated = getNotifications(context).map {
            if (it.id == notificationId) it.copy(isRead = true) else it
        }
        saveNotifications(context, updated)
    }

    @Synchronized
    fun markAllRead(context: Context) {
        val updated = getNotifications(context).map { it.copy(isRead = true) }
        saveNotifications(context, updated)
    }

    @Synchronized
    fun clearAll(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_NOTIFICATIONS)
            .apply()
    }

    fun getUnreadCount(context: Context): Int = getNotifications(context).count { !it.isRead }

    // =========================================================================
    // SPOR MAÇ HATIRLATICI TAKİBİ (MAÇTAN 5 DK ÖNCE ANA SAYFA BİLDİRİMİ)
    // =========================================================================

    @Synchronized
    fun saveScheduledSportReminder(context: Context, reminder: ScheduledSportReminder) {
        val list = getScheduledSportReminders(context).filterNot { it.key == reminder.key }.toMutableList()
        list.add(reminder)
        writeScheduledSportReminders(context, list)
    }

    @Synchronized
    fun removeScheduledSportReminder(context: Context, key: String) {
        val list = getScheduledSportReminders(context).filterNot { it.key == key }
        writeScheduledSportReminders(context, list)
    }

    @Synchronized
    fun getScheduledSportReminders(context: Context): List<ScheduledSportReminder> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SPORT_REMINDERS_META, "") ?: ""
        if (raw.isBlank()) return emptyList()
        val list = mutableListOf<ScheduledSportReminder>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("key", "")
                if (key.isBlank()) continue
                list.add(
                    ScheduledSportReminder(
                        key = key,
                        matchTitle = obj.optString("matchTitle", ""),
                        channelTitle = obj.optString("channelTitle", ""),
                        panelName = obj.optString("panelName", ""),
                        streamUrl = obj.optString("streamUrl", ""),
                        playlistId = obj.optLong("playlistId", -1L),
                        groupName = obj.optString("groupName", "Spor"),
                        startSec = obj.optLong("startSec", 0L),
                        startText = obj.optString("startText", ""),
                        triggerAtMs = obj.optLong("triggerAtMs", 0L),
                        notifiedInApp = obj.optBoolean("notifiedInApp", false)
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    @Synchronized
    private fun writeScheduledSportReminders(context: Context, list: List<ScheduledSportReminder>) {
        val nowMs = System.currentTimeMillis()
        val fresh = list.filter { it.startSec <= 0L || (it.startSec * 1000L) + 6 * 3600_000L > nowMs }
        val arr = JSONArray()
        fresh.forEach { r ->
            arr.put(JSONObject().apply {
                put("key", r.key)
                put("matchTitle", r.matchTitle)
                put("channelTitle", r.channelTitle)
                put("panelName", r.panelName)
                put("streamUrl", r.streamUrl)
                put("playlistId", r.playlistId)
                put("groupName", r.groupName)
                put("startSec", r.startSec)
                put("startText", r.startText)
                put("triggerAtMs", r.triggerAtMs)
                put("notifiedInApp", r.notifiedInApp)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SPORT_REMINDERS_META, arr.toString())
            .apply()
    }

    @Synchronized
    fun promoteDueSportReminders(context: Context): Boolean {
        val nowMs = System.currentTimeMillis()
        val list = getScheduledSportReminders(context)
        if (list.isEmpty()) return false
        var changed = false
        val updated = list.map { r ->
            if (!r.notifiedInApp && r.triggerAtMs > 0L && nowMs >= r.triggerAtMs) {
                val started = r.startSec > 0L && nowMs >= r.startSec * 1000L
                val prefix = if (started) "⚽ Maç Başladı:" else "⚽ Maça 5 Dk Kaldı:"
                val subParts = mutableListOf<String>()
                if (r.startText.isNotBlank()) subParts.add("Saat ${r.startText}")
                if (r.channelTitle.isNotBlank()) subParts.add("📺 ${r.channelTitle}")
                if (r.panelName.isNotBlank()) subParts.add("📡 ${r.panelName}")
                addNotification(
                    context,
                    AppNotificationItem(
                        id = "sport_${r.key}",
                        type = "SPORT_MATCH",
                        title = "$prefix ${r.matchTitle}",
                        subtitle = subParts.joinToString("  •  "),
                        timestampMs = nowMs,
                        isRead = false,
                        playlistId = r.playlistId,
                        streamUrl = r.streamUrl,
                        channelTitle = r.channelTitle,
                        groupName = r.groupName.ifBlank { "Spor" },
                        contentType = "LIVE"
                    )
                )
                changed = true
                r.copy(notifiedInApp = true)
            } else {
                r
            }
        }
        if (changed) {
            writeScheduledSportReminders(context, updated)
        }
        return changed
    }

    @Volatile
    private var hasCheckedStartupInProcess: Boolean = false
    @Volatile
    private var panelUpdateRunning: Boolean = false

    // Panel güncelleme sıklığının arka plan (WorkManager) periyodu (ms)
    // 0=Manuel, 1=Her Açılışta, 2=Haftada Bir, 3=15 Günde Bir, 4=6 Saatte Bir, 5=12 Saatte Bir, 6=Günlük (24 Saat)
    fun getPanelBackgroundIntervalMs(freq: Int): Long = when (freq) {
        4 -> 6L * 3600L * 1000L           // 6 Saatte Bir
        5 -> 12L * 3600L * 1000L          // 12 Saatte Bir
        6 -> 24L * 3600L * 1000L          // Günlük (24 Saat)
        2 -> 7L * 24L * 3600L * 1000L     // Haftada Bir
        3 -> 15L * 24L * 3600L * 1000L    // 15 Günde Bir
        else -> 0L
    }

    // Tüm görünür paneller arasında arka plan güncellemesi seçili olan en kısa periyodu döndürür (yoksa 0L)
    fun getShortestBackgroundPanelIntervalMs(context: Context): Long {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val playlists = try {
            DatabaseHelper.getInstance(appCtx).getAllPlaylists()
                .filter { !prefs.getBoolean("panel_hidden_${it.id}", false) && it.urlOrPath.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
        var shortest = 0L
        for (pl in playlists) {
            val freq = prefs.getInt("panel_update_freq_${pl.id}", 0)
            val ms = getPanelBackgroundIntervalMs(freq)
            if (ms > 0L && (shortest == 0L || ms < shortest)) {
                shortest = ms
            }
        }
        return shortest
    }

    fun runScheduledPanelUpdatesIfDue(
        context: Context,
        onAnyUpdated: (() -> Unit)? = null
    ) {
        // Arka plan görevini (6/12/24 saat vb.) güncel ayarlara göre planla
        PanelUpdateScheduler.schedule(context)

        // Uygulama oturumu boyunca yalnızca ilk açılışta bir kez çalışır;
        // ana sayfaya dönüşlerde veya paneller arası geçişlerde tekrar tetiklenmez.
        if (hasCheckedStartupInProcess) return
        hasCheckedStartupInProcess = true

        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            val updatedCount = updateDuePanelsInBackground(appCtx, isStartupCheck = true, dueFactor = 1.0)
            if (updatedCount > 0 && onAnyUpdated != null) {
                withContext(Dispatchers.Main) {
                    onAnyUpdated()
                }
            }
        }
    }

    // Hem uygulama açılışında hem de uygulama kapalıyken (PanelUpdateWorker) zamanı gelen panelleri sırayla günceller.
    suspend fun updateDuePanelsInBackground(
        appCtx: Context,
        isStartupCheck: Boolean,
        dueFactor: Double = 1.0
    ): Int {
        if (panelUpdateRunning) return 0
        panelUpdateRunning = true
        try {
            val nowMs = System.currentTimeMillis()
            val startupCooldownMs = 90L * 60L * 1000L // "Her Açılışta" için en az 1.5 saat ara
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val dbHelper = DatabaseHelper.getInstance(appCtx)

            val playlists = withContext(Dispatchers.IO) {
                try {
                    dbHelper.getAllPlaylists().filter {
                        !prefs.getBoolean("panel_hidden_${it.id}", false) && it.urlOrPath.isNotBlank()
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            }
            if (playlists.isEmpty()) return 0

            val duePlaylists = playlists.filter { pl ->
                val freq = prefs.getInt("panel_update_freq_${pl.id}", 0)
                if (freq == 0) return@filter false
                val lastUpdated = prefs.getLong("panel_last_updated_${pl.id}", 0L)
                val age = nowMs - lastUpdated
                if (freq == 1) {
                    isStartupCheck && (lastUpdated <= 0L || age >= startupCooldownMs)
                } else {
                    val intervalMs = getPanelBackgroundIntervalMs(freq)
                    intervalMs > 0L && (lastUpdated <= 0L || age >= (intervalMs * dueFactor).toLong())
                }
            }
            if (duePlaylists.isEmpty()) return 0

            var updatedCount = 0
            duePlaylists.forEachIndexed { idx, pl ->
                val alias = prefs.getString("panel_alias_${pl.id}", pl.name) ?: pl.name
                if (isStartupCheck) {
                    DashboardActivity.setBackgroundSyncState(true, "$alias güncelleniyor (${idx + 1}/${duePlaylists.size})")
                }
                try {
                    val urlToFetch = pl.urlOrPath
                    val isStalker = pl.type.equals("STALKER", ignoreCase = true) ||
                            urlToFetch.startsWith("stalker://", ignoreCase = true)
                    val hasXtreamCreds = urlToFetch.contains("username=", ignoreCase = true) &&
                            urlToFetch.contains("password=", ignoreCase = true)
                    val isXtream = !isStalker && (
                            pl.type.equals("XTREAM", ignoreCase = true) ||
                                    hasXtreamCreds ||
                                    urlToFetch.contains("get.php", ignoreCase = true) ||
                                    urlToFetch.contains("player_api.php", ignoreCase = true)
                            )

                    val fetchedChannels: List<Channel> = when {
                        isStalker -> StalkerApiClient().fetchChannelsWithCategories(urlToFetch, pl.id)
                        isXtream -> {
                            val xt = XtreamApiClient().getDataFromXtream(urlToFetch)
                            if (xt.isNotEmpty()) xt else M3uParser.parseFromUrl(urlToFetch) { _, _, _, _ -> }
                        }
                        else -> M3uParser.parseFromUrl(urlToFetch) { _, _, _, _ -> }
                    }

                    if (fetchedChannels.isNotEmpty()) {
                        dbHelper.insertChannels(pl.id, fetchedChannels)
                        prefs.edit()
                            .remove("custom_group_order_${pl.id}")
                            .putLong("panel_last_updated_${pl.id}", System.currentTimeMillis())
                            .apply()
                        updatedCount++
                    }
                } catch (_: Exception) {
                }
            }

            if (updatedCount > 0) {
                MainActivity.clearMemoryCache()
                DashboardActivity.clearDashboardCache()
            }
            if (isStartupCheck) {
                DashboardActivity.setBackgroundSyncState(false)
            }
            return updatedCount
        } finally {
            panelUpdateRunning = false
        }
    }


    // =========================================================================
    // OTOMATİK EPG GÜNCELLEME (Ayarlar > EPG > "EPG Güncelleme Aralığı" ve
    // "Uygulama Açılışında EPG Güncelle" ayarlarını gerçekten uygular)
    // Hem uygulama açıkken (ana sayfa) hem de arka planda (EpgUpdateWorker) çalışır.
    // =========================================================================
    @Volatile
    private var lastEpgCheckMs: Long = 0L
    @Volatile
    private var epgStartupHandled: Boolean = false
    @Volatile
    private var epgUpdateRunning: Boolean = false

    // Ayardaki aralık seçeneğinin milisaniye karşılığı
    fun getEpgIntervalMs(context: Context): Long {
        val idx = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt("epg_update_interval_index", 0)
        return when (idx) {
            0 -> 2L * 3600L * 1000L           // 2 saatte bir
            1 -> 24L * 3600L * 1000L          // Günlük
            2 -> 7L * 24L * 3600L * 1000L     // Haftalık
            else -> 30L * 24L * 3600L * 1000L // Aylık
        }
    }

    // Uygulama açıkken: ana sayfaya dönüşlerde çağrılır, en fazla 5 dakikada bir kontrol eder.
    fun runScheduledEpgUpdatesIfDue(context: Context) {
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastEpgCheckMs < 5L * 60L * 1000L) return
        lastEpgCheckMs = nowMs
        if (epgUpdateRunning) return

        val isStartupCheck = !epgStartupHandled
        epgStartupHandled = true
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            updateDueEpgPanels(appCtx, isStartupCheck, 1.0)
        }
    }

    // Zamanı gelmiş panellerin EPG'sini sırayla yeniler. Biten panel sayısını döndürür.
    // dueFactor: arka plan görevi planlanan saatinden biraz erken çalışabildiği için 0.85 gibi bir tolerans verir.
    suspend fun updateDueEpgPanels(appCtx: Context, isStartupCheck: Boolean, dueFactor: Double): Int {
        if (epgUpdateRunning) return 0
        epgUpdateRunning = true
        try {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val nowMs = System.currentTimeMillis()
            val intervalMs = (getEpgIntervalMs(appCtx) * dueFactor).toLong()
            val updateOnStartup = prefs.getBoolean("epg_update_on_startup", false)
            val startupCooldownMs = 30L * 60L * 1000L // Açılışta güncelle açık olsa da 30 dk içinde yenilenmişse tekrar yorma

            val playlists = withContext(Dispatchers.IO) {
                try {
                    DatabaseHelper.getInstance(appCtx).getAllPlaylists().filter {
                        !prefs.getBoolean("panel_hidden_${it.id}", false) && it.urlOrPath.isNotBlank()
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            }

            val due = playlists.filter { pl ->
                val last = getPanelEpgLastUpdated(appCtx, pl.id)
                val age = nowMs - last
                when {
                    last <= 0L -> true
                    age >= intervalMs -> true
                    isStartupCheck && updateOnStartup && age >= startupCooldownMs -> true
                    else -> false
                }
            }

            // Panelleri sırayla güncelle (aynı anda ağ trafiğini boğmasın)
            for (pl in due) {
                suspendCoroutine<Boolean> { cont ->
                    refreshPanelEpgAsync(appCtx, pl.id) { ok, _ -> cont.resume(ok) }
                }
            }
            return due.size
        } finally {
            epgUpdateRunning = false
        }
    }
}