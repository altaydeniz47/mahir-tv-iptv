package com.example.proje2

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

class DatabaseHelper private constructor(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    private val appContext: Context = context.applicationContext

    companion object {
        private const val DATABASE_NAME = "iptv_player.db"
        private const val DATABASE_VERSION = 10

        private const val TABLE_PLAYLISTS = "playlists"
        private const val TABLE_CHANNELS = "channels"

        private const val COLUMN_ID = "id"
        private const val COLUMN_NAME = "name"
        private const val COLUMN_TYPE = "type"
        private const val COLUMN_URL = "url"
        private const val COLUMN_IS_ACTIVE = "is_active"

        @Volatile
        private var INSTANCE: DatabaseHelper? = null

        fun getInstance(context: Context): DatabaseHelper {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: DatabaseHelper(context.applicationContext).also { INSTANCE = it }
            }
        }

        private val TR_CODE_REGEX = Regex("""(?<![a-z])tr(?![a-z])""")
        private val SALI_REGEX = Regex("""(?<![a-z])sali(?![a-z])""")
        private val CUMA_REGEX = Regex("""(?<![a-z])cuma(?![a-z])""")
        private val PAZAR_REGEX = Regex("""(?<![a-z])pazar(?![a-z])""")
        private val QHD_REGEX = Regex("""(?<![a-z0-9])(qhd|2k)(?![a-z0-9])""")
        private val RAW_HEVC_REGEX = Regex("""(?<![a-z0-9])(rec|raw|hevc|h265|h\.265|res|orjinal|orijinal|vip)(?![a-z0-9])""")
        private val HD_SD_REGEX = Regex("""(?<![a-z0-9])(hd|sd)(?![a-z0-9])""")

        /**
         * Türkçe büyük/küçük harf farkını (I/İ/ı -> i, Ş/ş -> s, Ç/ç -> c, Ğ/ğ -> g, Ö/ö -> o, Ü/ü -> u)
         * tamamen normalize eder. Böylece "PAZARTESI", "PAZARTESİ", "REÇ", "QHD", "MUBI" gibi tüm yazımlar %100 eşleşir.
         */
        private fun normalizeForMatch(input: String?): String {
            if (input.isNullOrBlank()) return ""
            val sb = StringBuilder(input.length)
            for (ch in input) {
                when (ch) {
                    'İ', 'I', 'ı', 'i' -> sb.append('i')
                    'Ş', 'ş' -> sb.append('s')
                    'Ğ', 'ğ' -> sb.append('g')
                    'Ç', 'ç' -> sb.append('c')
                    'Ö', 'ö' -> sb.append('o')
                    'Ü', 'ü' -> sb.append('u')
                    else -> sb.append(ch.lowercaseChar())
                }
            }
            return sb.toString().trim()
        }

        fun isTurkishPriorityGroup(groupTitle: String?): Boolean {
            if (groupTitle.isNullOrBlank()) return false
            if (groupTitle.contains("🇹🇷")) return true
            val norm = normalizeForMatch(groupTitle)
            if (TR_CODE_REGEX.containsMatchIn(norm)) return true
            return norm.contains("turk") ||
                    norm.contains("yerli") ||
                    norm.contains("ulusal") ||
                    norm.contains("haber") ||
                    norm.contains("dublaj") ||
                    norm.contains("altyaz") ||
                    norm.contains("blutv") ||
                    norm.contains("blu tv") ||
                    norm.contains("exxen") ||
                    norm.contains("tabii") ||
                    norm.contains("gain") ||
                    norm.contains("puhutv") ||
                    norm.contains("pazartesi") ||
                    norm.contains("carsamba") ||
                    norm.contains("persembe") ||
                    norm.contains("cumartesi") ||
                    SALI_REGEX.containsMatchIn(norm) ||
                    CUMA_REGEX.containsMatchIn(norm) ||
                    PAZAR_REGEX.containsMatchIn(norm)
        }

        /**
         * Akıllı grup öncelik sırası:
         * 10: Türkiye Ulusal
         * 20: Türkiye 4K / UHD / 8K
         * 21: Türkiye QHD / 2K
         * 22: Türkiye REÇ / REC / RAW / HEVC / H265 / REŞ / VIP
         * 23: Türkiye FHD / Full HD
         * 24: Türkiye HD / SD
         * 25: Türkiye Haber (Canlı TV kanallarının hemen ardından)
         * 30..36: Günlük Diziler (Pazartesi -> Salı -> Çarşamba -> Perşembe -> Cuma -> Cumartesi -> Pazar)
         * 40..48: Filmler & Platformlar (TR Sinema/Film -> Netflix -> Amazon/Prime -> MUBI -> Disney -> BluTV -> Exxen -> Tabii -> Gain/Diğer)
         * 49..55: Diğer Türkiye (Diziler, Spor, Belgesel, Çocuk, Müzik, Genel TR)
         * 60..62: Genel (TR etiketsiz) 4K / QHD / REÇ / RAW / HEVC
         * 90: Yabancı Gruplar
         */
        fun getGroupPriorityRank(groupTitle: String?): Int {
            if (groupTitle.isNullOrBlank()) return 95
            val norm = normalizeForMatch(groupTitle)
            val isTr = isTurkishPriorityGroup(groupTitle)

            // 1) Türkiye Ulusal en başta
            if (norm.contains("ulusal")) {
                return if (isTr || !norm.contains("avrupa")) 10 else 12
            }

            // 2) Günlük diziler (Pazartesi -> Pazar sırası kesin korunur)
            when {
                norm.contains("pazartesi") || Regex("""(?<![a-z])(pzt|ptesi|p\.tesi)(?![a-z])""").containsMatchIn(norm) -> return 30
                SALI_REGEX.containsMatchIn(norm) -> return 31
                norm.contains("carsamba") || Regex("""(?<![a-z])(cars|crs)(?![a-z])""").containsMatchIn(norm) -> return 32
                norm.contains("persembe") || Regex("""(?<![a-z])(pers|prs)(?![a-z])""").containsMatchIn(norm) -> return 33
                norm.contains("cumartesi") || Regex("""(?<![a-z])(cmts|ctesi|c\.tesi|cmt)(?![a-z])""").containsMatchIn(norm) -> return 35
                CUMA_REGEX.containsMatchIn(norm) -> return 34
                PAZAR_REGEX.containsMatchIn(norm) -> return 36
            }

            // 3) Kalite ve akış formatı tespiti
            val has4k = norm.contains("4k") || norm.contains("uhd") || norm.contains("8k") || norm.contains("ultra hd")
            val hasQhd = QHD_REGEX.containsMatchIn(norm)
            val hasRecRawHevc = RAW_HEVC_REGEX.containsMatchIn(norm) || norm.contains("hevc")
            val hasFhd = norm.contains("fhd") || norm.contains("full hd") || norm.contains("fullhd")
            val hasHd = HD_SD_REGEX.containsMatchIn(norm)

            if (isTr) {
                val isSpecializedCategory = norm.contains("sinema") || norm.contains("film") || norm.contains("vod") ||
                        norm.contains("dizi") || norm.contains("series") ||
                        norm.contains("spor") || norm.contains("bein") || norm.contains("mac") ||
                        norm.contains("belgesel") || norm.contains("cocuk") || norm.contains("cizgi") ||
                        norm.contains("muzik") || norm.contains("adult") || norm.contains("xxx") || norm.contains("+18") ||
                        norm.contains("netflix") || norm.contains("amazon") || norm.contains("prime") ||
                        norm.contains("mubi") || norm.contains("disney") || norm.contains("blutv") ||
                        norm.contains("blu tv") || norm.contains("exxen") || norm.contains("tabii") ||
                        norm.contains("gain") || norm.contains("puhutv") || norm.contains("apple") ||
                        norm.contains("hbo") || norm.contains("tod")

                return when {
                    !isSpecializedCategory && has4k -> 20
                    !isSpecializedCategory && hasQhd -> 21
                    !isSpecializedCategory && hasRecRawHevc -> 22
                    !isSpecializedCategory && hasFhd -> 23
                    !isSpecializedCategory && (hasHd || norm.contains("genel") || norm.contains("canli")) -> 24
                    norm.contains("haber") -> 25
                    norm.contains("netflix") -> 41
                    norm.contains("amazon") || norm.contains("prime") -> 42
                    norm.contains("mubi") -> 43
                    norm.contains("disney") -> 44
                    norm.contains("blutv") || norm.contains("blu tv") -> 45
                    norm.contains("exxen") -> 46
                    norm.contains("tabii") -> 47
                    norm.contains("gain") || norm.contains("puhutv") || norm.contains("apple") ||
                            norm.contains("hbo") || norm.contains("max") || norm.contains("tod") -> 48
                    norm.contains("sinema") || norm.contains("film") || norm.contains("vod") -> 40
                    norm.contains("dizi") || norm.contains("series") -> 49
                    norm.contains("spor") || norm.contains("bein") || norm.contains("mac") -> 50
                    norm.contains("belgesel") -> 51
                    norm.contains("cocuk") || norm.contains("cizgi") -> 52
                    norm.contains("muzik") -> 53
                    else -> 55
                }
            }

            // Genel (TR etiketsiz) kalite/format grupları
            if (has4k) return 60
            if (hasQhd) return 61
            if (hasRecRawHevc) return 62

            return 90
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        try {
            db.enableWriteAheadLogging()
            db.execSQL("PRAGMA synchronous = NORMAL")
            db.execSQL("PRAGMA temp_store = MEMORY")
            db.execSQL("PRAGMA cache_size = -16000")
        } catch (_: Exception) {}
    }

    override fun onCreate(db: SQLiteDatabase) {
        val createPlaylistTable = ("CREATE TABLE $TABLE_PLAYLISTS ("
                + "$COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "$COLUMN_NAME TEXT, "
                + "$COLUMN_TYPE TEXT, "
                + "$COLUMN_URL TEXT, "
                + "$COLUMN_IS_ACTIVE INTEGER, "
                + "exp_date TEXT DEFAULT '', "
                + "account_status TEXT DEFAULT '')")
        db.execSQL(createPlaylistTable)

        val createChannelTable = ("CREATE TABLE $TABLE_CHANNELS ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "playlist_id INTEGER, "
                + "title TEXT, "
                + "stream_url TEXT, "
                + "group_title TEXT, "
                + "logo_url TEXT, "
                + "content_type TEXT, "
                + "is_favorite INTEGER DEFAULT 0, "
                + "rating TEXT DEFAULT '', "
                + "last_modified INTEGER DEFAULT 0)")
        db.execSQL(createChannelTable)

        createPerformanceIndexes(db)
    }

    private fun createPerformanceIndexes(db: SQLiteDatabase) {
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_channels_group ON $TABLE_CHANNELS(playlist_id, content_type, group_title)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_channels_type_id ON $TABLE_CHANNELS(playlist_id, content_type, id DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_channels_type_mod ON $TABLE_CHANNELS(playlist_id, content_type, last_modified DESC, id DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_channels_url ON $TABLE_CHANNELS(playlist_id, stream_url)")
        } catch (_: Exception) {}
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 4) {
            try { db.execSQL("ALTER TABLE channels ADD COLUMN is_favorite INTEGER DEFAULT 0") } catch (e: Exception) {}
        }
        if (oldVersion < 6) {
            try { db.execSQL("CREATE INDEX IF NOT EXISTS idx_channels_group ON $TABLE_CHANNELS(playlist_id, content_type, group_title)") } catch (e: Exception) {}
        }
        if (oldVersion < 7) {
            try {
                db.execSQL("ALTER TABLE $TABLE_PLAYLISTS ADD COLUMN exp_date TEXT DEFAULT ''")
                db.execSQL("ALTER TABLE $TABLE_PLAYLISTS ADD COLUMN account_status TEXT DEFAULT ''")
            } catch (e: Exception) { e.printStackTrace() }
        }
        if (oldVersion < 8) {
            try {
                db.execSQL("ALTER TABLE $TABLE_CHANNELS ADD COLUMN rating TEXT DEFAULT ''")
            } catch (e: Exception) { e.printStackTrace() }
        }
        if (oldVersion < 9) {
            createPerformanceIndexes(db)
        }
        if (oldVersion < 10) {
            try {
                db.execSQL("ALTER TABLE $TABLE_CHANNELS ADD COLUMN last_modified INTEGER DEFAULT 0")
            } catch (_: Exception) {}
            createPerformanceIndexes(db)
        }
    }

    private fun readChannelFromCursor(cursor: Cursor, ratingIdx: Int, lastModIdx: Int = -1): Channel {
        val isFavInt = cursor.getInt(cursor.getColumnIndexOrThrow("is_favorite"))
        val resolvedLastModIdx = if (lastModIdx != -1) lastModIdx else cursor.getColumnIndex("last_modified")
        return Channel(
            id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
            playlistId = cursor.getLong(cursor.getColumnIndexOrThrow("playlist_id")),
            title = cursor.getString(cursor.getColumnIndexOrThrow("title")),
            streamUrl = cursor.getString(cursor.getColumnIndexOrThrow("stream_url")),
            groupTitle = cursor.getString(cursor.getColumnIndexOrThrow("group_title")),
            logoUrl = cursor.getString(cursor.getColumnIndexOrThrow("logo_url")),
            contentType = ContentType.valueOf(cursor.getString(cursor.getColumnIndexOrThrow("content_type"))),
            isFavorite = isFavInt == 1,
            rating = if (ratingIdx != -1) cursor.getString(ratingIdx) ?: "" else "",
            lastModified = if (resolvedLastModIdx != -1) cursor.getLong(resolvedLastModIdx) else 0L
        )
    }

    private fun extractNumericStreamId(url: String?): Long {
        if (url.isNullOrBlank()) return -1L
        if (url.contains("||STALKER_ID=")) {
            val stalkerId = url.substringAfter("||STALKER_ID=").substringBefore("||").trim()
            stalkerId.toLongOrNull()?.let { return it }
        }
        val lastSegment = url.substringAfterLast("/").substringBefore("?").substringBefore(".")
        return lastSegment.toLongOrNull() ?: -1L
    }

    fun insertPlaylist(playlist: Playlist): Long {
        val db = this.writableDatabase
        val values = ContentValues().apply {
            put(COLUMN_NAME, playlist.name)
            put(COLUMN_TYPE, playlist.type)
            put(COLUMN_URL, playlist.urlOrPath)
            put(COLUMN_IS_ACTIVE, playlist.isActive)
            put("exp_date", playlist.expDate)
            put("account_status", playlist.accountStatus)
        }
        return db.insert(TABLE_PLAYLISTS, null, values)
    }

    fun getAllPlaylists(): MutableList<Playlist> {
        val playlistList = mutableListOf<Playlist>()
        val db = this.readableDatabase
        val cursor = db.rawQuery("SELECT * FROM $TABLE_PLAYLISTS", null)

        if (cursor.moveToFirst()) {
            val expDateIndex = cursor.getColumnIndex("exp_date")
            val accountStatusIndex = cursor.getColumnIndex("account_status")

            do {
                playlistList.add(
                    Playlist(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_ID)),
                        name = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_NAME)),
                        type = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_TYPE)),
                        urlOrPath = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_URL)),
                        isActive = cursor.getInt(cursor.getColumnIndexOrThrow(COLUMN_IS_ACTIVE)),
                        expDate = if (expDateIndex != -1) cursor.getString(expDateIndex) ?: "" else "",
                        accountStatus = if (accountStatusIndex != -1) cursor.getString(accountStatusIndex) ?: "" else ""
                    )
                )
            } while (cursor.moveToNext())
        }
        cursor.close()
        return playlistList
    }

    fun updatePlaylist(playlist: Playlist): Int {
        val db = this.writableDatabase
        val values = ContentValues().apply {
            put(COLUMN_NAME, playlist.name)
            put(COLUMN_TYPE, playlist.type)
            put(COLUMN_URL, playlist.urlOrPath)
            put(COLUMN_IS_ACTIVE, playlist.isActive)
            put("exp_date", playlist.expDate)
            put("account_status", playlist.accountStatus)
        }
        return db.update(TABLE_PLAYLISTS, values, "$COLUMN_ID = ?", arrayOf(playlist.id.toString()))
    }

    fun deletePlaylist(id: Long): Int {
        val db = this.writableDatabase
        db.delete(TABLE_CHANNELS, "playlist_id = ?", arrayOf(id.toString()))
        return db.delete(TABLE_PLAYLISTS, "$COLUMN_ID = ?", arrayOf(id.toString()))
    }

    fun deleteChannelsByPlaylistId(playlistId: Long) {
        val db = this.writableDatabase
        db.delete(TABLE_CHANNELS, "playlist_id = ?", arrayOf(playlistId.toString()))
    }

    fun insertChannels(playlistId: Long, channels: List<Channel>) {
        val db = this.writableDatabase
        try {
            db.execSQL("DROP INDEX IF EXISTS idx_channels_group")
            db.execSQL("DROP INDEX IF EXISTS idx_channels_type_id")
            db.execSQL("DROP INDEX IF EXISTS idx_channels_type_mod")
            db.execSQL("DROP INDEX IF EXISTS idx_channels_url")
        } catch (e: Exception) {}

        // Akıllı grup sırasına göre (TR Ulusal -> TR 4K/UHD/RAW -> Pazartesi..Pazar -> Diğer TR -> Yabancı) kararlı sırala
        val rankCache = HashMap<String, Int>(256)
        val orderedChannels = channels.sortedBy { ch ->
            val grp = ch.groupTitle ?: "Genel"
            rankCache.getOrPut(grp) { getGroupPriorityRank(grp) }
        }

        db.beginTransaction()
        try {
            db.delete(TABLE_CHANNELS, "playlist_id = ?", arrayOf(playlistId.toString()))

            val sql = "INSERT INTO $TABLE_CHANNELS (playlist_id, title, stream_url, group_title, logo_url, content_type, is_favorite, rating, last_modified) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
            val statement = db.compileStatement(sql)
            val trLocale = Locale("tr", "TR")
            val regex724 = Regex("7\\s*[/\\\\.\\-]?\\s*24")
            val regex247 = Regex("24\\s*[/\\\\.\\-]?\\s*7")
            val cleanupRegex = Regex("[^a-z0-9ğüşıöç]")

            val groupLowerCache = HashMap<String, String>(256)
            val groupSeriesCache = HashMap<String, Boolean>(256)
            val groupLive24Cache = HashMap<String, Boolean>(256)

            for (channel in orderedChannels) {
                val rawGroup = channel.groupTitle?.takeIf { it.isNotBlank() } ?: "Genel"
                val groupLower = groupLowerCache.getOrPut(rawGroup) { rawGroup.lowercase(trLocale) }
                val rawUrl = channel.streamUrl ?: ""
                val isStalkerItem = rawUrl.contains("||STALKER_ID=")

                val enforcedType = if (isStalkerItem && (channel.contentType == ContentType.MOVIE || channel.contentType == ContentType.SERIES)) {
                    val isGroup247 = groupLive24Cache.getOrPut(rawGroup) {
                        groupLower.contains("724") || groupLower.contains("247") ||
                                ((groupLower.contains("24") || groupLower.contains("7")) &&
                                        (regex724.containsMatchIn(groupLower) || regex247.containsMatchIn(groupLower)))
                    }
                    if (isGroup247) ContentType.LIVE else channel.contentType
                } else {
                    val titleLower = (channel.title ?: "").lowercase(trLocale)
                    val urlLower = rawUrl.lowercase(trLocale)

                    val isGroupSeries = groupSeriesCache.getOrPut(rawGroup) {
                        groupLower.contains("dizi") || groupLower.contains("series") || groupLower.contains("sezon")
                    }
                    val isSeries = urlLower.contains("/series/") || isGroupSeries
                    val isMovieUrl = urlLower.contains("/movie/") || urlLower.contains("/vod/") ||
                            urlLower.endsWith(".mp4") || urlLower.endsWith(".mkv") || urlLower.endsWith(".avi") || urlLower.endsWith(".m4v")

                    val combinedText = "$titleLower $groupLower"
                    val maybeLiveKeyword = combinedText.contains("24") || combinedText.contains("bot") ||
                            combinedText.contains("live") || combinedText.contains("canl")

                    val isForcedLive = if (maybeLiveKeyword) {
                        val paddedText = " " + combinedText.replace(cleanupRegex, " ") + " "
                        paddedText.contains(" bot ") || paddedText.contains(" live ") ||
                                paddedText.contains(" canli ") || paddedText.contains(" canlı ") ||
                                paddedText.contains(" 24h ") || combinedText.contains("724") || combinedText.contains("247") ||
                                regex724.containsMatchIn(combinedText) || regex247.containsMatchIn(combinedText) ||
                                ((combinedText.contains("movie") || combinedText.contains("cinema")) && (combinedText.contains("24") || combinedText.contains("live")))
                    } else {
                        false
                    }

                    when {
                        isForcedLive -> ContentType.LIVE
                        isSeries -> ContentType.SERIES
                        isMovieUrl -> ContentType.MOVIE
                        channel.contentType == ContentType.SERIES -> ContentType.SERIES
                        channel.contentType == ContentType.MOVIE -> ContentType.MOVIE
                        else -> ContentType.LIVE
                    }
                }

                statement.bindLong(1, playlistId)
                statement.bindString(2, channel.title ?: "İsimsiz İçerik")
                statement.bindString(3, rawUrl)
                statement.bindString(4, rawGroup)
                statement.bindString(5, channel.logoUrl ?: "")
                statement.bindString(6, enforcedType.name)
                statement.bindLong(7, if (channel.isFavorite) 1L else 0L)
                statement.bindString(8, channel.rating)
                statement.bindLong(9, channel.lastModified)

                statement.executeInsert()
                statement.clearBindings()
            }
            db.setTransactionSuccessful()
            if (playlistId > 0L && channels.isNotEmpty()) {
                try {
                    appContext.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putLong("panel_last_updated_$playlistId", System.currentTimeMillis())
                        .apply()
                } catch (_: Exception) {}
            }
        } finally {
            db.endTransaction()
        }
        createPerformanceIndexes(db)
    }

    fun insertChannels(channels: List<Channel>) {
        if (channels.isNotEmpty()) insertChannels(channels[0].playlistId, channels)
    }

    fun toggleFavorite(channelId: Long, isFavorite: Boolean) {
        val db = this.writableDatabase
        val values = ContentValues().apply { put("is_favorite", if (isFavorite) 1 else 0) }
        db.update(TABLE_CHANNELS, values, "id = ?", arrayOf(channelId.toString()))
    }

    private data class LatestCandidate(
        val dbId: Long,
        val lastModified: Long,
        val serverId: Long
    )

    // ULTRA HIZLI ANA SAYFA SORGUSU: İndeksi (idx_channels_type_mod) doğrudan kullanır, 40.000 satır taramaz!
    fun getLatestAddedByType(
        playlistId: Long,
        contentType: ContentType,
        hiddenGroups: Set<String> = emptySet(),
        limit: Int = 20
    ): List<Channel> {
        val db = this.readableDatabase
        val result = ArrayList<Channel>(limit.coerceAtMost(300))
        // Gizli grupları atlamak için yeterli tamponla ama tüm tabloyu taramadan indeks üzerinden çek
        val sqlLimit = (limit * 2 + hiddenGroups.size * 15).coerceIn(limit, 600)

        val cursor = db.rawQuery(
            "SELECT * FROM $TABLE_CHANNELS WHERE playlist_id = ? AND content_type = ? ORDER BY last_modified DESC, id DESC LIMIT ?",
            arrayOf(playlistId.toString(), contentType.name, sqlLimit.toString())
        )
        if (cursor.moveToFirst()) {
            val ratingIdx = cursor.getColumnIndex("rating")
            val lastModIdx = cursor.getColumnIndex("last_modified")
            do {
                val ch = readChannelFromCursor(cursor, ratingIdx, lastModIdx)
                val grp = ch.groupTitle ?: "Genel"
                if (hiddenGroups.contains(grp)) continue
                result.add(ch)
                if (result.size >= limit) break
            } while (cursor.moveToNext())
        }
        cursor.close()
        return result
    }

    /**
     * Takip edilen dizileri tüm dizileri RAM'e çekmeden doğrudan SQLite LIKE sorgusuyla milisaniyelerde bulur.
     */
    fun getFollowedSeriesByNames(
        playlistId: Long,
        followedNames: Set<String>
    ): List<Channel> {
        if (playlistId <= 0L || followedNames.isEmpty()) return emptyList()
        val db = this.readableDatabase
        val result = ArrayList<Channel>(followedNames.size)
        val seenIds = HashSet<Long>()
        for (rawName in followedNames.take(30)) {
            val clean = rawName.trim()
            if (clean.isEmpty()) continue
            val cursor = db.rawQuery(
                "SELECT * FROM $TABLE_CHANNELS WHERE playlist_id = ? AND content_type = ? AND title LIKE ? ORDER BY last_modified DESC, id DESC LIMIT 3",
                arrayOf(playlistId.toString(), ContentType.SERIES.name, "$clean%")
            )
            if (cursor.moveToFirst()) {
                val ratingIdx = cursor.getColumnIndex("rating")
                val lastModIdx = cursor.getColumnIndex("last_modified")
                do {
                    val ch = readChannelFromCursor(cursor, ratingIdx, lastModIdx)
                    if (seenIds.add(ch.id)) result.add(ch)
                } while (cursor.moveToNext())
            }
            cursor.close()
        }
        return result
    }

    fun getChannelsByUrls(playlistId: Long, urls: List<String>): List<Channel> {
        if (urls.isEmpty()) return emptyList()
        val db = this.readableDatabase
        val uniqueUrls = urls.distinct().take(30)
        val placeholders = uniqueUrls.joinToString(",") { "?" }
        val args = arrayOf(playlistId.toString()) + uniqueUrls.toTypedArray()
        val byUrl = HashMap<String, Channel>()

        val cursor = db.rawQuery(
            "SELECT * FROM $TABLE_CHANNELS WHERE playlist_id = ? AND stream_url IN ($placeholders)",
            args
        )
        if (cursor.moveToFirst()) {
            val ratingIdx = cursor.getColumnIndex("rating")
            val lastModIdx = cursor.getColumnIndex("last_modified")
            do {
                val ch = readChannelFromCursor(cursor, ratingIdx, lastModIdx)
                byUrl[ch.streamUrl] = ch
            } while (cursor.moveToNext())
        }
        cursor.close()
        return uniqueUrls.mapNotNull { byUrl[it] }
    }

    fun getContinueWatchingChannels(playlistId: Long, resumeKeys: Set<String>, limit: Int = 20): List<Channel> {
        if (resumeKeys.isEmpty()) return emptyList()
        val db = this.readableDatabase
        val keys = resumeKeys.take(40)
        val placeholders = keys.joinToString(",") { "?" }
        val args = arrayOf(playlistId.toString(), ContentType.LIVE.name) + keys.toTypedArray() + keys.toTypedArray()
        val result = mutableListOf<Channel>()

        val cursor = db.rawQuery(
            "SELECT * FROM $TABLE_CHANNELS WHERE playlist_id = ? AND content_type != ? AND (title IN ($placeholders) OR stream_url IN ($placeholders)) LIMIT $limit",
            args
        )
        if (cursor.moveToFirst()) {
            val ratingIdx = cursor.getColumnIndex("rating")
            val lastModIdx = cursor.getColumnIndex("last_modified")
            do {
                result.add(readChannelFromCursor(cursor, ratingIdx, lastModIdx))
            } while (cursor.moveToNext())
        }
        cursor.close()
        return result.distinctBy { it.title }
    }

    fun getFavoriteChannels(playlistId: Long, pinnedTitles: Set<String>, limit: Int = 20): List<Channel> {
        val db = this.readableDatabase
        val result = mutableListOf<Channel>()
        val titles = pinnedTitles.take(40)

        val cursor = if (titles.isNotEmpty()) {
            val placeholders = titles.joinToString(",") { "?" }
            val args = arrayOf(playlistId.toString()) + titles.toTypedArray()
            db.rawQuery(
                "SELECT * FROM $TABLE_CHANNELS WHERE playlist_id = ? AND (is_favorite = 1 OR title IN ($placeholders)) LIMIT $limit",
                args
            )
        } else {
            db.rawQuery(
                "SELECT * FROM $TABLE_CHANNELS WHERE playlist_id = ? AND is_favorite = 1 LIMIT $limit",
                arrayOf(playlistId.toString())
            )
        }

        if (cursor.moveToFirst()) {
            val ratingIdx = cursor.getColumnIndex("rating")
            val lastModIdx = cursor.getColumnIndex("last_modified")
            do {
                result.add(readChannelFromCursor(cursor, ratingIdx, lastModIdx))
            } while (cursor.moveToNext())
        }
        cursor.close()
        return result
    }

    fun getCategoriesByType(playlistId: Long, contentType: ContentType): List<String> {
        val categories = mutableListOf<String>()
        val db = this.readableDatabase
        val cursor = db.rawQuery("SELECT DISTINCT group_title FROM $TABLE_CHANNELS WHERE playlist_id = ? AND content_type = ?", arrayOf(playlistId.toString(), contentType.name))
        if (cursor.moveToFirst()) {
            do {
                val group = cursor.getString(0)
                if (!group.isNullOrEmpty()) categories.add(group)
            } while (cursor.moveToNext())
        }
        cursor.close()
        return categories.sortedBy { getGroupPriorityRank(it) }
    }

    fun getFilteredCategoriesByType(context: Context, playlistId: Long, contentType: ContentType): List<String> {
        return getCategoriesByType(playlistId, contentType)
    }

    fun getChannelsByType(playlistId: Long, contentType: ContentType): List<Channel> {
        val channels = mutableListOf<Channel>()
        val db = this.readableDatabase
        val cursor = db.rawQuery("SELECT * FROM $TABLE_CHANNELS WHERE playlist_id = ? AND content_type = ?", arrayOf(playlistId.toString(), contentType.name))
        if (cursor.moveToFirst()) {
            val ratingIdx = cursor.getColumnIndex("rating")
            val lastModIdx = cursor.getColumnIndex("last_modified")
            do {
                channels.add(readChannelFromCursor(cursor, ratingIdx, lastModIdx))
            } while (cursor.moveToNext())
        }
        cursor.close()
        return channels
    }

    fun getFilteredChannelsByType(context: Context, playlistId: Long, contentType: ContentType): List<Channel> {
        return getChannelsByType(playlistId, contentType)
    }

    fun getSeriesEpisodesByTitleLike(playlistId: Long, baseTitle: String): List<Channel> {
        val channels = mutableListOf<Channel>()
        if (baseTitle.isBlank()) return channels
        val db = this.readableDatabase
        val cursor = db.rawQuery(
            "SELECT * FROM $TABLE_CHANNELS WHERE playlist_id = ? AND content_type != ? AND title LIKE ?",
            arrayOf(playlistId.toString(), ContentType.LIVE.name, "%$baseTitle%")
        )
        if (cursor.moveToFirst()) {
            val ratingIdx = cursor.getColumnIndex("rating")
            val lastModIdx = cursor.getColumnIndex("last_modified")
            do {
                channels.add(readChannelFromCursor(cursor, ratingIdx, lastModIdx))
            } while (cursor.moveToNext())
        }
        cursor.close()
        return channels
    }


    /**
     * Yedek kanal aramasını tüm canlı kanalları RAM'e yüklemeden doğrudan SQLite üzerinde milisaniyeler içinde yapar.
     */
    fun searchLiveCandidatesForBackup(
        playlistIds: List<Long>,
        likeTokens: List<String>,
        limit: Int = 180
    ): List<Channel> {
        if (playlistIds.isEmpty() || likeTokens.isEmpty()) return emptyList()
        val db = this.readableDatabase
        val channels = ArrayList<Channel>(32)
        val plPlaceholders = playlistIds.joinToString(",") { "?" }
        val likeClauses = likeTokens.joinToString(" AND ") { "title LIKE ?" }
        val args = ArrayList<String>(1 + playlistIds.size + likeTokens.size)
        args.add(ContentType.LIVE.name)
        playlistIds.forEach { args.add(it.toString()) }
        likeTokens.forEach { args.add("%$it%") }

        val sql = "SELECT * FROM $TABLE_CHANNELS WHERE content_type = ? AND playlist_id IN ($plPlaceholders) AND $likeClauses LIMIT $limit"
        val cursor = db.rawQuery(sql, args.toTypedArray())
        if (cursor.moveToFirst()) {
            val ratingIdx = cursor.getColumnIndex("rating")
            val lastModIdx = cursor.getColumnIndex("last_modified")
            do {
                channels.add(readChannelFromCursor(cursor, ratingIdx, lastModIdx))
            } while (cursor.moveToNext())
        }
        cursor.close()
        return channels
    }

    fun getChannelsByGroup(playlistId: Long, contentType: ContentType, groupTitle: String): List<Channel> {
        val channels = mutableListOf<Channel>()
        val db = this.readableDatabase
        val cursor = db.rawQuery("SELECT * FROM $TABLE_CHANNELS WHERE playlist_id = ? AND content_type = ? AND group_title = ?", arrayOf(playlistId.toString(), contentType.name, groupTitle))
        if (cursor.moveToFirst()) {
            val ratingIdx = cursor.getColumnIndex("rating")
            val lastModIdx = cursor.getColumnIndex("last_modified")
            do {
                channels.add(readChannelFromCursor(cursor, ratingIdx, lastModIdx))
            } while (cursor.moveToNext())
        }
        cursor.close()
        return channels
    }

    /**
     * Spor sayfası için tüm canlı kanalları RAM'e çekmeden doğrudan SQLite üzerinde
     * yalnızca spor kanallarını milisaniyeler içinde getirir.
     */
    fun getSportLiveChannels(playlistIds: List<Long>, limit: Int = 1200): List<Channel> {
        if (playlistIds.isEmpty()) return emptyList()
        val db = this.readableDatabase
        val plPlaceholders = playlistIds.joinToString(",") { "?" }
        val tokens = listOf(
            "spor", "sport", "bein", "ssport", "tivibu", "tabii", "exxen",
            "tv8,5", "tv8.5", "tv 8", "eurosport", "nba", "futbol", "mac", "tjk", "trt"
        )
        val likeClauses = tokens.joinToString(" OR ") { "(group_title LIKE ? OR title LIKE ?)" }
        val args = ArrayList<String>(1 + playlistIds.size + tokens.size * 2)
        args.add(ContentType.LIVE.name)
        playlistIds.forEach { args.add(it.toString()) }
        tokens.forEach { tok ->
            args.add("%$tok%")
            args.add("%$tok%")
        }
        val channels = ArrayList<Channel>(256)
        val sql = "SELECT * FROM $TABLE_CHANNELS WHERE content_type = ? AND playlist_id IN ($plPlaceholders) AND ($likeClauses) LIMIT $limit"
        val cursor = db.rawQuery(sql, args.toTypedArray())
        if (cursor.moveToFirst()) {
            val ratingIdx = cursor.getColumnIndex("rating")
            val lastModIdx = cursor.getColumnIndex("last_modified")
            do {
                channels.add(readChannelFromCursor(cursor, ratingIdx, lastModIdx))
            } while (cursor.moveToNext())
        }
        cursor.close()
        return channels
    }
}