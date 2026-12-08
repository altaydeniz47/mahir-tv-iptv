package com.example.proje2

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

class SportsActivity : BaseActivity() {

    private data class SportItem(val channel: Channel, val playlistId: Long, val panelName: String)
    private data class SportEvent(
        val item: SportItem,
        val entry: SportEpgEntry,
        val state: String = "",
        val leagueCode: String = "",
        val leagueName: String = "",
        val preferredKeywords: List<String> = emptyList()
    )

    companion object {
        private const val EPG_CACHE_TTL_MS = 15 * 60 * 1000L
        private const val CHANNEL_CACHE_TTL_MS = 5 * 60 * 1000L
        private val globalEpgCache = ConcurrentHashMap<String, Pair<Long, List<SportEpgEntry>>>()

        @Volatile private var cachedChannelsAtMs: Long = 0L
        @Volatile private var cachedTrItems: List<SportItem> = emptyList()
        @Volatile private var cachedPlaylistUrls: Map<Long, String> = emptyMap()
        @Volatile private var cachedPanelNames: Map<Long, String> = emptyMap()
        @Volatile private var cachedPanelCount: Int = 0

        @Volatile private var cachedEventsAtMs: Long = 0L
        @Volatile private var cachedEventsList: List<SportEvent> = emptyList()

        fun clearSportsEpgCache() {
            globalEpgCache.clear()
            cachedChannelsAtMs = 0L
            cachedEventsAtMs = 0L
            cachedEventsList = emptyList()
            SportsEpgProvider.clearCache()
        }
    }

    private lateinit var txtLiveCounterBanner: TextView
    private lateinit var txtStatus: TextView
    private lateinit var btnModeMatches: TextView
    private lateinit var btnModeResults: TextView
    private lateinit var btnModeNextWeek: TextView
    private lateinit var btnModeStandings: TextView
    private lateinit var btnFavTeam: TextView
    private lateinit var btnEpgShift: TextView
    private lateinit var btnRefresh: TextView
    private lateinit var layoutStandingsContainer: LinearLayout
    private lateinit var layoutResultsContainer: LinearLayout
    private lateinit var layoutNextWeekContainer: LinearLayout
    private var standingsMode = false
    private var resultsMode = false
    private var nextWeekMode = false
    private var selectedStandingsLeague = "tur.1"
    private var selectedMatchLeagueFilter = "ALL"
    private var favoriteTeamName: String = ""

    private lateinit var layoutMatchesContainer: LinearLayout
    private lateinit var layoutLeagueFilterRow: LinearLayout
    private lateinit var txtLiveHeader: TextView
    private lateinit var recyclerLiveMatches: RecyclerView
    private lateinit var txtUpcomingHeader: TextView
    private lateinit var recyclerUpcomingMatches: RecyclerView
    private lateinit var txtFinishedHeader: TextView
    private lateinit var recyclerFinishedMatches: RecyclerView
    private lateinit var txtNextWeekHeader: TextView
    private lateinit var recyclerNextWeekMatches: RecyclerView
    private lateinit var txtEmptyMatches: TextView
    private lateinit var liveAdapter: EventAdapter
    private lateinit var upcomingAdapter: EventAdapter
    private lateinit var finishedAdapter: EventAdapter
    private lateinit var nextWeekAdapter: EventAdapter

    private val autoRefreshHandler = Handler(Looper.getMainLooper())
    private val autoRefreshRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed && !standingsMode && scanFinished && fixturesFinished) {
                silentRefreshLiveScores()
            }
            autoRefreshHandler.postDelayed(this, 60_000L)
        }
    }

    private var themeFocusColor: Int = Color.parseColor("#00E5FF")
    private var themeStrokeWidth: Int = 5

    private var trItems: List<SportItem> = emptyList()
    private var playlistUrls: Map<Long, String> = emptyMap()
    private var panelNames: Map<Long, String> = emptyMap()
    private var panelCount = 0

    // Arka plan işlerinde oluşan beklenmeyen hatalar uygulamayı kapatmasın diye güvenlik kalkanı
    private val epgScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO +
                CoroutineExceptionHandler { _, e ->
                    e.printStackTrace()
                    writeErrorReport(applicationContext, "YAKALANDI (arka plan)", e)
                }
    )
    private val epgSemaphore = Semaphore(4)

    private val events = mutableListOf<SportEvent>()
    private val eventsByKey = LinkedHashMap<String, SportEvent>()
    private val eventKeys = HashSet<String>()
    private var trItemsNormalized: List<Pair<String, SportItem>> = emptyList()
    private var cachedRemMin: Int = 15
    private val nonAlnumRegex = Regex("[^a-z0-9]")
    private val scoreStripRegex = Regex("\\d+\\s*-\\s*\\d+")
    private val fmtHmCached = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val fmtFullDayCached = SimpleDateFormat("d MMM EEEE HH:mm", Locale("tr", "TR"))
    private var lastRenderedEventsCount = -1
    private var scanJob: Job? = null
    private var fixturesJob: Job? = null
    private var renderJob: Job? = null
    private var scanGen = 0
    private var scanned = 0
    private var scanTotal = 0
    private var scanFinished = true
    private var fixturesFinished = true
    private var renderPending = false
    private var hasAppliedInitialCardFocus = false
    private val uiHandler = Handler(Looper.getMainLooper())

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun norm(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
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
        return sb.toString()
    }

    private fun titleKey(s: String): String = nonAlnumRegex.replace(norm(s), "")

    private fun eventKeyOf(rawTitle: String, startSec: Long): String =
        titleKey(scoreStripRegex.replace(rawTitle, "-")) + "|" + (startSec / 900L)

    private fun rebuildTrItemsIndex() {
        trItemsNormalized = trItems.map { norm(it.channel.title) to it }
    }

    private val foreignRegex = Regex(
        "(^|[\\s|\\[(\\-_/])(ar|fr|uk|gb|de|es|it|pt|us|usa|ca|nl|pl|ru|gr|ro|bg|rs|al|az|ir|ex|br|latino|arab|arabic|france|germany|italy|spain|portugal|english)([\\s|:\\])\\-_/]|$)"
    )
    private val trPrefixRegex = Regex(
        "(^|[\\s|\\[(\\-_/])(tr|tur)([\\s|:\\])\\-_/]|$)"
    )
    private val trKeywords = listOf(
        "turk", "turkiye", "turkey", "trt", "ulusal", "bein", "s sport", "ssport",
        "smart spor", "tivibu", "a spor", "aspor", "tabii spor", "exxen spor", "tv8,5", "tv8.5", "tv 8,5",
        "tjk", "nefes", "fb tv", "gs tv", "bjk tv", "sports tv", "ht spor", "cbcsport"
    )

    private val priorityTrChannels = listOf(
        "bein sports 1", "bein sports 2", "bein sports 3", "bein sports 4", "bein sports 5",
        "bein sports max 1", "bein sports max 2", "bein sports max",
        "s sport 1", "s sport 2", "s sport plus", "s sport",
        "tivibu spor 1", "tivibu spor 2", "tivibu spor 3", "tivibu spor 4", "tivibu spor",
        "trt spor", "trt spor yildiz", "tabii spor", "exxen spor", "a spor", "ht spor", "tv8,5", "tv8.5", "eurosport"
    )

    private val nonMatchBlacklist = listOf(
        "haber", "bulten", "ozet", "ozeti", "tekrar", "tekrari", "bant", "banttan",
        "studyo", "yorum", "analiz", "gundem", "program", "magazin", "roportaj",
        "basin toplantisi", "belgesel", "klip", "tanitim", "fragman", "skor", "taktik",
        "degerlendirme", "inceleme", "sohbet", "konuk", "antrenman", "idman", "transfer",
        "arsiv", "nostalji", "en iyiler", "highlights", "review", "preview", "magazine",
        "news", "studio", "talk", "show", "replay", "rerun", "encore", "best of", "top 10",
        "report", "countdown", "geri sayim", "mac sonu", "mac onu", "mac oncesi", "mac sonrasi",
        "ilk yari", "ikinci yari", "devre arasi", "90+", "spor gecesi", "spor ajansi",
        "sabah sporu", "aksam sporu", "son sayfa", "takim oyunu", "transfer raporu",
        "yuzde yuz", "stadyum", "avrupa'dan futbol", "avrupadan futbol", "teknik analiz",
        "hakem", "trio", "goller", "mac ozeti", "genis ozet"
    ).map { norm(it) }

    private val replayTagRegex = Regex("""(?i)([(\[]\s*(t|r|b|tekrar|bant|ozet)\s*[)\]]|\btekrar\b|\bbanttan\b)""")

    private val turkishLeagueTeams = listOf(
        "galatasaray", "fenerbahce", "besiktas", "trabzonspor", "basaksehir", "kasimpasa",
        "rizespor", "caykur rize", "samsunspor", "goztepe", "eyupspor", "konyaspor",
        "antalyaspor", "alanyaspor", "gaziantep", "kayserispor", "sivasspor", "hatayspor",
        "bodrum", "adana demir", "amedspor", "kocaelispor", "karagumruk", "genclerbirligi",
        "ankaragucu", "sakaryaspor", "boluspor", "bandirmaspor", "erzurumspor", "pendikspor",
        "umraniyespor", "manisa", "corum", "igdir", "esrokspor", "esenler erok", "bursaspor",
        "batman petrol", "super lig", "1. lig", "trendyol"
    )

    private val matchSeparatorRegex = Regex("""(?i)\S+\s*(?:-|–|—|\bvs\.?\b|\bv\.?\b|\bx\b)\s*\S+""")

    private val competitionKeywords = listOf(
        "maci", "derbi", "grand prix", "siralama turlari", "yaris", "super lig", "1. lig",
        "sampiyonlar ligi", "avrupa ligi", "konferans ligi", "euroleague", "nba",
        "turkiye kupasi", "final", "yari final", "ceyrek final", "eleme", "ufc", "wimbledon", "roland garros"
    )

    private fun isTurkishTeamTitle(normalizedTitle: String): Boolean {
        return turkishLeagueTeams.any { normalizedTitle.contains(it) }
    }

    private fun isLikelyMidnightReplayForTurkishLeague(entry: SportEpgEntry, normalizedTitle: String): Boolean {
        if (!isTurkishTeamTitle(normalizedTitle)) return false
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Europe/Istanbul")).apply {
            timeInMillis = entry.startSec * 1000L
        }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val minutesOfDay = hour * 60 + minute
        return minutesOfDay >= 23 * 60 + 15 || minutesOfDay < 11 * 60 + 30
    }

    private fun isStrictMatchEvent(entry: SportEpgEntry): Boolean {
        val rawTitle = entry.title.trim()
        if (rawTitle.length < 4) return false

        val rawDesc = entry.description.trim()
        if (replayTagRegex.containsMatchIn(rawTitle) || replayTagRegex.containsMatchIn(rawDesc)) {
            return false
        }

        val normalizedTitle = norm(rawTitle)
        val normalizedDesc = norm(rawDesc)
        if (nonMatchBlacklist.any { normalizedTitle.contains(it) }) return false
        if (normalizedDesc.isNotEmpty() &&
            (normalizedDesc.contains("tekrar") || normalizedDesc.contains("banttan") ||
                    normalizedDesc.contains("bant yayin") || normalizedDesc.contains("ozet") ||
                    normalizedDesc.contains("replay"))
        ) {
            return false
        }

        if (entry.stopSec > entry.startSec) {
            val durationMin = (entry.stopSec - entry.startSec) / 60L
            if (durationMin < 45L || durationMin > 260L) return false
        }

        if (isLikelyMidnightReplayForTurkishLeague(entry, normalizedTitle)) {
            return false
        }

        if (matchSeparatorRegex.containsMatchIn(rawTitle)) return true
        if (competitionKeywords.any { normalizedTitle.contains(it) }) return true
        return false
    }

    private fun isTurkish(ch: Channel): Boolean {
        val grp = norm(ch.groupTitle ?: "")
        val ttl = norm(ch.title)
        if (foreignRegex.containsMatchIn(grp) || foreignRegex.containsMatchIn(ttl)) return false
        if (trPrefixRegex.containsMatchIn(grp) || trPrefixRegex.containsMatchIn(ttl)) return true
        val text = "$grp $ttl"
        return trKeywords.any { text.contains(it) }
    }

    private fun channelScanPriority(ch: Channel): Int {
        val ttl = norm(ch.title)
        val idx = priorityTrChannels.indexOfFirst { ttl.contains(it) }
        return if (idx != -1) idx else 100
    }

    private fun eventTurkeyPriority(ev: SportEvent): Int {
        val codeRank = LiveFootballFixtureProvider.leaguePriorityRank(ev.leagueCode, ev.leagueName)
        if (codeRank < 10) return codeRank
        val normText = norm("${ev.leagueName} ${ev.entry.description} ${ev.entry.title}")
        return when {
            normText.contains("super lig") || normText.contains("trendyol super") -> 0
            normText.contains("1. lig") || normText.contains("trendyol 1") || normText.contains("turkiye kupasi") -> 1
            isTurkishTeamTitle(normText) -> 1
            normText.contains("sampiyonlar ligi") || normText.contains("avrupa ligi") || normText.contains("konferans ligi") -> 2
            else -> 10
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readTheme()
        val prefsInit = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        favoriteTeamName = prefsInit.getString("sports_favorite_team", "")?.trim().orEmpty()
        cachedRemMin = prefsInit.getInt("notif_match_reminder_min", 15).coerceIn(1, 120)

        val isLightSp = WallpaperThemeManager.isLightThemeActive(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (isLightSp) Color.parseColor("#F1F5F9") else Color.parseColor("#0D111C"))
            clipChildren = true
            clipToPadding = true
        }

        val topHeaderContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(14), dp(24), dp(10))
            setBackgroundColor(if (isLightSp) Color.parseColor("#EBF8FAFC") else Color.parseColor("#E80D111C"))
            elevation = dp(16).toFloat()
            translationZ = dp(16).toFloat()
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val topHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val title = TextView(this).apply {
            text = "⚽ TÜRKİYE SPOR VE MAÇ REHBERİ"
            setTextColor(themeFocusColor)
            textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        txtLiveCounterBanner = TextView(this).apply {
            text = "🔴 CANLI: 0 MAÇ  •  📅 BU HAFTA: 0 MAÇ"
            setTextColor(Color.WHITE)
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#CC2A121A"))
                setStroke(2, Color.parseColor("#FF5252"))
            }
        }
        topHeaderRow.addView(title)
        topHeaderRow.addView(txtLiveCounterBanner)

        txtStatus = TextView(this).apply {
            text = "⏳ Türkiye öncelikli maçlar ve yayınlar hazırlanıyor..."
            setTextColor(if (isLightSp) Color.parseColor("#1E293B") else Color.parseColor("#B8C2D4"))
            textSize = 12.5f
            setPadding(0, dp(4), 0, dp(6))
        }

        val chipScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
            clipChildren = false
            clipToPadding = false
        }

        btnModeMatches = makeChip("🇹🇷 Maçlar") {
            if (nextWeekMode || standingsMode || resultsMode) {
                nextWeekMode = false
                standingsMode = false
                resultsMode = false
                selectedMatchLeagueFilter = "ALL"
                hasAppliedInitialCardFocus = false
                updateChips()
                refreshContent(true)
            }
        }
        btnModeNextWeek = makeChip("🗓️ Gelecek Hafta") {
            if (!nextWeekMode) {
                nextWeekMode = true
                standingsMode = false
                resultsMode = false
                hasAppliedInitialCardFocus = false
                updateChips()
                refreshContent(true)
            }
        }
        btnModeResults = makeChip("✅ Sonuçlar") {
            if (!resultsMode) {
                resultsMode = true
                nextWeekMode = false
                standingsMode = false
                hasAppliedInitialCardFocus = false
                updateChips()
                refreshContent(true)
            }
        }
        btnModeStandings = makeChip("🏆 Puan Durumu") {
            if (!standingsMode) {
                standingsMode = true
                nextWeekMode = false
                resultsMode = false
                updateChips()
                refreshContent(true)
            }
        }
        btnFavTeam = makeChip(if (favoriteTeamName.isNotBlank()) "⭐ $favoriteTeamName" else "⭐ Favori Takım") {
            showFavoriteTeamDialog()
        }
        btnEpgShift = makeChip("🕒 Saat Ayarı") {
            showQuickPanelTimeShiftDialog()
        }
        btnRefresh = makeChip("🔄 Yenile") {
            clearSportsEpgCache()
            events.clear()
            eventsByKey.clear()
            eventKeys.clear()
            Toast.makeText(this, "🔄 Spor verileri yenileniyor...", Toast.LENGTH_SHORT).show()
            if (standingsMode) {
                loadAndRenderStandings(selectedStandingsLeague, forceRefresh = true)
            } else {
                loadSportsChannels(forceDbReload = true)
            }
        }
        chipRow.addView(btnModeMatches)
        chipRow.addView(btnModeNextWeek)
        chipRow.addView(btnModeResults)
        chipRow.addView(btnModeStandings)
        chipRow.addView(btnFavTeam)
        chipRow.addView(btnEpgShift)
        chipRow.addView(btnRefresh)
        chipScroll.addView(chipRow)
        updateChips()

        topHeaderContainer.addView(topHeaderRow)
        topHeaderContainer.addView(txtStatus)
        topHeaderContainer.addView(chipScroll)

        val headerDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(2))
            setBackgroundColor(Color.argb(95, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)))
        }

        layoutMatchesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val leagueFilterScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        layoutLeagueFilterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), dp(2), dp(2), dp(4))
        }
        leagueFilterScroll.addView(layoutLeagueFilterRow)
        leagueFilterScroll.visibility = View.GONE
        layoutMatchesContainer.addView(leagueFilterScroll)

        txtLiveHeader = TextView(this).apply {
            text = "🔴 Şu An Canlı Oynanan Maçlar (0)"
            setTextColor(if (isLightSp) Color.parseColor("#C62828") else Color.parseColor("#FF6E6E"))
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(6), 0, dp(4))
            visibility = View.GONE
        }

        liveAdapter = EventAdapter(sectionMode = 1)
        recyclerLiveMatches = RecyclerView(this).apply {
            id = View.generateViewId()
            layoutManager = LinearLayoutManager(this@SportsActivity, LinearLayoutManager.HORIZONTAL, false).apply {
                initialPrefetchItemCount = 6
            }
            itemAnimator = null
            clipChildren = false
            clipToPadding = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            setPadding(dp(4), dp(8), dp(4), dp(12))
            adapter = liveAdapter
            visibility = View.GONE
        }

        txtUpcomingHeader = TextView(this).apply {
            text = "📅 Yaklaşan Maçlar — Bu Hafta (0)"
            setTextColor(themeFocusColor)
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(10), 0, dp(4))
            visibility = View.GONE
        }

        upcomingAdapter = EventAdapter(sectionMode = 0)
        recyclerUpcomingMatches = RecyclerView(this).apply {
            id = View.generateViewId()
            layoutManager = LinearLayoutManager(this@SportsActivity, LinearLayoutManager.HORIZONTAL, false).apply {
                initialPrefetchItemCount = 6
            }
            itemAnimator = null
            clipChildren = false
            clipToPadding = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            setPadding(dp(4), dp(8), dp(4), dp(12))
            adapter = upcomingAdapter
            visibility = View.GONE
        }

        txtEmptyMatches = TextView(this).apply {
            text = ""
            setTextColor(if (isLightSp) Color.parseColor("#1E293B") else Color.parseColor("#B8C2D4"))
            textSize = 14f
            setPadding(dp(4), dp(16), dp(4), dp(8))
            visibility = View.GONE
        }

        txtFinishedHeader = TextView(this).apply {
            text = "✅ Sonuçlar — Tamamlanan Maçlar (0)"
            setTextColor(if (isLightSp) Color.parseColor("#15803D") else Color.parseColor("#81C784"))
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(10), 0, dp(4))
            visibility = View.GONE
        }

        finishedAdapter = EventAdapter(sectionMode = 2)
        recyclerFinishedMatches = RecyclerView(this).apply {
            id = View.generateViewId()
            layoutManager = LinearLayoutManager(this@SportsActivity, LinearLayoutManager.HORIZONTAL, false).apply {
                initialPrefetchItemCount = 6
            }
            itemAnimator = null
            clipChildren = false
            clipToPadding = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            setPadding(dp(4), dp(8), dp(4), dp(12))
            adapter = finishedAdapter
            visibility = View.GONE
        }

        txtNextWeekHeader = TextView(this).apply {
            text = "🗓️ Gelecek Hafta Oynanacak Maçlar (0)"
            setTextColor(themeFocusColor)
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(10), 0, dp(4))
            visibility = View.GONE
        }

        nextWeekAdapter = EventAdapter(sectionMode = 0)
        recyclerNextWeekMatches = RecyclerView(this).apply {
            id = View.generateViewId()
            layoutManager = LinearLayoutManager(this@SportsActivity, LinearLayoutManager.HORIZONTAL, false).apply {
                initialPrefetchItemCount = 6
            }
            itemAnimator = null
            clipChildren = false
            clipToPadding = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            setPadding(dp(4), dp(8), dp(4), dp(12))
            adapter = nextWeekAdapter
            visibility = View.GONE
        }

        layoutMatchesContainer.addView(txtLiveHeader)
        layoutMatchesContainer.addView(recyclerLiveMatches)
        layoutMatchesContainer.addView(txtUpcomingHeader)
        layoutMatchesContainer.addView(recyclerUpcomingMatches)
        layoutMatchesContainer.addView(txtEmptyMatches)

        layoutNextWeekContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            visibility = View.GONE
            addView(txtNextWeekHeader)
            addView(recyclerNextWeekMatches)
        }

        layoutResultsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            visibility = View.GONE
            addView(txtFinishedHeader)
            addView(recyclerFinishedMatches)
        }

        layoutStandingsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            visibility = View.GONE
        }

        val contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(18))
            clipChildren = false
            clipToPadding = false
            addView(layoutMatchesContainer)
            addView(layoutNextWeekContainer)
            addView(layoutResultsContainer)
            addView(layoutStandingsContainer)
        }

        val scroll = ScrollView(this).apply {
            clipChildren = true
            clipToPadding = true
            elevation = 0f
            translationZ = 0f
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            addView(contentHost)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        root.addView(topHeaderContainer)
        root.addView(headerDivider)
        root.addView(scroll)
        setContentView(root)
        WallpaperThemeManager.applyBackground(this)

        // RAM önbelleğinde güncel maçlar varsa 0 ms'de ekrana bas
        val nowOpenMs = System.currentTimeMillis()
        if (cachedEventsList.isNotEmpty() && (nowOpenMs - cachedEventsAtMs) < CHANNEL_CACHE_TTL_MS) {
            trItems = cachedTrItems
            rebuildTrItemsIndex()
            playlistUrls = cachedPlaylistUrls
            panelNames = cachedPanelNames
            panelCount = cachedPanelCount
            events.clear()
            eventsByKey.clear()
            eventKeys.clear()
            events.addAll(cachedEventsList)
            cachedEventsList.forEach { ev ->
                val k = eventKeyOf(ev.entry.title, ev.entry.startSec)
                eventKeys.add(k)
                eventsByKey[k] = ev
            }
            scanFinished = true
            fixturesFinished = true
            renderEvents(forceFocusIfNone = true)
            try { silentRefreshLiveScores() } catch (e: Throwable) { e.printStackTrace() }
        } else {
            // Veritabanı taramasını beklemeden canlı fikstürleri (Süper Lig, 1. Lig, Avrupa) aynı anda başlat
            prefetchFixturesImmediately()
        }

        btnModeMatches.post {
            if (!isFinishing && !isDestroyed) {
                try {
                    btnModeMatches.requestFocus()
                    if (events.isEmpty()) {
                        loadSportsChannels(forceDbReload = false)
                    }
                } catch (e: Throwable) {
                    e.printStackTrace()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        readTheme()
        cachedRemMin = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .getInt("notif_match_reminder_min", 15).coerceIn(1, 120)
        WallpaperThemeManager.applyBackground(this)
        val isLightSp = WallpaperThemeManager.isLightThemeActive(this)
        txtStatus.setTextColor(if (isLightSp) Color.parseColor("#1E293B") else Color.parseColor("#B8C2D4"))
        txtEmptyMatches.setTextColor(if (isLightSp) Color.parseColor("#1E293B") else Color.parseColor("#B8C2D4"))
        updateChips()
        autoRefreshHandler.removeCallbacks(autoRefreshRunnable)
        autoRefreshHandler.postDelayed(autoRefreshRunnable, 60_000L)
        if (!standingsMode) {
            if (events.isNotEmpty() && scanFinished) {
                renderEvents(forceFocusIfNone = false)
            } else if (events.isEmpty() && scanFinished && fixturesFinished) {
                prefetchFixturesImmediately()
                loadSportsChannels(forceDbReload = false)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        autoRefreshHandler.removeCallbacks(autoRefreshRunnable)
        uiHandler.removeCallbacksAndMessages(null)
        renderPending = false
        if (isFinishing) {
            scanGen++
            scanJob?.cancel()
            fixturesJob?.cancel()
            renderJob?.cancel()
        }
    }

    override fun onStop() {
        super.onStop()
        scanGen++
        scanJob?.cancel()
        fixturesJob?.cancel()
        renderJob?.cancel()
        scanFinished = true
        fixturesFinished = true
        uiHandler.removeCallbacksAndMessages(null)
        renderPending = false
    }

    override fun onDestroy() {
        super.onDestroy()
        autoRefreshHandler.removeCallbacksAndMessages(null)
        uiHandler.removeCallbacksAndMessages(null)
        scanJob?.cancel()
        fixturesJob?.cancel()
        renderJob?.cancel()
        epgScope.cancel()
    }

    // ── Spor sayfasından tek tıkla panel EPG saat kaydırması düzeltme (Açık/Koyu Tema uyumlu) ──
    private fun showQuickPanelTimeShiftDialog() {
        val entries = panelNames.entries.toList()
        if (entries.isEmpty()) {
            Toast.makeText(this, "Kayıtlı panel bulunamadı", Toast.LENGTH_SHORT).show()
            return
        }
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val dialogBg = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F5121524")
        val subTextColor = if (isLight) Color.parseColor("#334155") else Color.parseColor("#B8C2D4")
        val rowTextColor = if (isLight) Color.parseColor("#0F172A") else Color.WHITE

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(dialogBg)
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }
        container.addView(TextView(this).apply {
            text = "🕒 Panel EPG Saat Kaydırması"
            setTextColor(themeFocusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
        })
        container.addView(TextView(this).apply {
            text = "Bir maç bitmiş olduğu halde canlı görünüyorsa o panelin saatini -2 veya -3 Saat geriye alabilirsiniz:"
            setTextColor(subTextColor)
            textSize = 12.5f
            setPadding(0, 0, 0, dp(14))
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.48).toInt()
            )
        }
        val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listLayout)
        container.addView(scroll)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        entries.forEach { (plId, name) ->
            val shift = NotificationCenterManager.getPanelTimeShift(this, plId)
            val row = TextView(this).apply {
                text = "📡 $name   •   ${NotificationCenterManager.formatTimeShiftLabel(shift)}"
                textSize = 14.5f
                setTextColor(rowTextColor)
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                background = cardBackground(false)
                setOnFocusChangeListener { v, hasFocus ->
                    v.background = cardBackground(hasFocus)
                    (v as TextView).setTextColor(if (hasFocus && !isLight) Color.WHITE else rowTextColor)
                }
                val openPicker = {
                    dialog.dismiss()
                    showShiftPickerForSinglePanel(plId, name)
                }
                setOnClickListener { openPicker() }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        openPicker(); true
                    } else false
                }
            }
            listLayout.addView(row)
        }

        val btnClose = TextView(this).apply {
            text = "✔ Kapat"
            textSize = 14.5f
            setTextColor(rowTextColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            background = cardBackground(false)
            setOnFocusChangeListener { v, hasFocus ->
                v.background = cardBackground(hasFocus)
                (v as TextView).setTextColor(if (hasFocus && !isLight) Color.WHITE else rowTextColor)
            }
            setOnClickListener { dialog.dismiss() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    dialog.dismiss(); true
                } else false
            }
        }
        container.addView(btnClose)
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.70).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showShiftPickerForSinglePanel(playlistId: Long, panelName: String) {
        val current = NotificationCenterManager.getPanelTimeShift(this, playlistId)
        val values = (-12..12).toList()
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val dialogBg = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F5121524")
        val rowTextColor = if (isLight) Color.parseColor("#0F172A") else Color.WHITE

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(18))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(dialogBg)
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }
        container.addView(TextView(this).apply {
            text = "🕒 $panelName — EPG Saat Kaydırması"
            setTextColor(themeFocusColor)
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.52).toInt()
            )
        }
        val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listLayout)
        container.addView(scroll)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        values.forEach { h ->
            val label = NotificationCenterManager.formatTimeShiftLabel(h)
            val btn = TextView(this).apply {
                text = if (h == current) "✅ $label" else "      $label"
                textSize = 14.5f
                setTextColor(rowTextColor)
                setTypeface(null, if (h == current) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                background = cardBackground(false)
                setOnFocusChangeListener { v, hasFocus ->
                    v.background = cardBackground(hasFocus)
                    (v as TextView).setTextColor(if (hasFocus && !isLight) Color.WHITE else rowTextColor)
                }
                val applyChoice = {
                    NotificationCenterManager.setPanelTimeShift(this@SportsActivity, playlistId, h)
                    Toast.makeText(this@SportsActivity, "✅ $panelName: $label uygulandı, yenileniyor...", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    refreshContent(false)
                }
                setOnClickListener { applyChoice() }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        applyChoice(); true
                    } else false
                }
            }
            listLayout.addView(btn)
            if (h == current) btn.post { btn.requestFocus() }
        }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.58).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun makeChip(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            id = View.generateViewId()
            text = label
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) }
            setOnClickListener { onClick() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick()
                    true
                } else false
            }
            setOnFocusChangeListener { _, _ -> updateChips() }
        }
    }

    private fun styleChip(chip: TextView, selected: Boolean) {
        val focused = chip.hasFocus()
        val isLightC = WallpaperThemeManager.isLightThemeActive(this)
        chip.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(if (selected) themeFocusColor else if (isLightC) Color.WHITE else Color.parseColor("#CC1A1A26"))
            setStroke(
                if (focused) themeStrokeWidth else 2,
                if (focused) (if (isLightC) themeFocusColor else Color.WHITE) else if (isLightC) Color.parseColor("#330F172A") else Color.parseColor("#38FFFFFF")
            )
        }
        chip.setTextColor(if (selected) readableOn(themeFocusColor) else if (isLightC) Color.parseColor("#0F172A") else Color.WHITE)
    }

    private fun readableOn(color: Int): Int =
        if (ColorUtils.calculateLuminance(color) > 0.5) Color.BLACK else Color.WHITE

    private fun updateChips() {
        styleChip(btnModeMatches, !nextWeekMode && !standingsMode && !resultsMode)
        styleChip(btnModeNextWeek, nextWeekMode)
        styleChip(btnModeResults, resultsMode)
        styleChip(btnModeStandings, standingsMode)
        styleChip(btnFavTeam, favoriteTeamName.isNotBlank())
        styleChip(btnEpgShift, false)
        styleChip(btnRefresh, false)
    }

    private fun readTheme() {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val colorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        themeFocusColor = try { Color.parseColor(colorStr) } catch (_: Exception) { Color.parseColor("#00E5FF") }
        themeStrokeWidth = when (prefs.getInt("focus_border_thickness", 1)) {
            0 -> 2
            1 -> 5
            2 -> 8
            else -> 5
        }
    }

    private fun cardBackground(focused: Boolean) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(14).toFloat()
        val isLightSp = WallpaperThemeManager.isLightThemeActive(this@SportsActivity)
        if (focused) {
            setColor(
                Color.argb(
                    if (isLightSp) 85 else 115,
                    Color.red(themeFocusColor),
                    Color.green(themeFocusColor),
                    Color.blue(themeFocusColor)
                )
            )
            setStroke(themeStrokeWidth, if (isLightSp) themeFocusColor else Color.WHITE)
        } else {
            setColor(if (isLightSp) Color.parseColor("#FFFFFF") else WallpaperThemeManager.getCardFillColor(this@SportsActivity, false))
            setStroke(2, if (isLightSp) Color.parseColor("#330F172A") else Color.argb(95, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)))
        }
    }

    private fun loadSportsChannels(forceDbReload: Boolean) {
        val nowMs = System.currentTimeMillis()
        if (!forceDbReload && cachedTrItems.isNotEmpty() && (nowMs - cachedChannelsAtMs) < CHANNEL_CACHE_TTL_MS) {
            trItems = cachedTrItems
            rebuildTrItemsIndex()
            playlistUrls = cachedPlaylistUrls
            panelNames = cachedPanelNames
            panelCount = cachedPanelCount
            refreshContent(true)
            return
        }

        epgScope.launch {
            try {
                val appCtx = applicationContext
                val prefs = appCtx.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                val allPrefs = prefs.all
                val keywords = (prefs.getString(
                    "sports_keywords",
                    "spor,sport,bein,ssport,s sport,smart spor,tivibu spor,trt spor,a spor,tabii spor,exxen spor,ht spor,tv8,5,tv8.5,eurosport,nba,futbol,football,match,uefa,formula,tenis"
                ) ?: "")
                    .split(",")
                    .map { norm(it.trim()) }
                    .filter { it.isNotEmpty() }

                val dbHelper = DatabaseHelper.getInstance(appCtx)
                val visiblePlaylists = dbHelper.getAllPlaylists()
                    .filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }

                val urls = visiblePlaylists.associate { it.id to (it.urlOrPath ?: "") }
                val names = visiblePlaylists.associate { it.id to (prefs.getString("panel_alias_${it.id}", it.name) ?: it.name) }
                val visibleIds = visiblePlaylists.map { it.id }

                val hiddenGroupsByPanel = HashMap<Long, Set<String>>()
                for (plId in visibleIds) {
                    val prefix = "group_visible_${plId}_"
                    hiddenGroupsByPanel[plId] = allPrefs.entries
                        .filter { it.key.startsWith(prefix) && it.value == false }
                        .map { it.key.removePrefix(prefix) }
                        .toSet()
                }

                val candidateChannels = dbHelper.getSportLiveChannels(visibleIds)
                val collected = ArrayList<SportItem>(candidateChannels.size)
                for (ch in candidateChannels) {
                    val plId = ch.playlistId
                    val grp = ch.groupTitle ?: "Genel"
                    if (hiddenGroupsByPanel[plId]?.contains(grp) == true) continue
                    if (allPrefs["channel_visible_${plId}_${ch.title}"] == false) continue
                    val text = norm("$grp ${ch.title}")
                    if (keywords.any { text.contains(it) } && isTurkish(ch)) {
                        collected.add(SportItem(ch, plId, names[plId] ?: "Panel"))
                    }
                }

                cachedTrItems = collected
                cachedPlaylistUrls = urls
                cachedPanelNames = names
                cachedPanelCount = visiblePlaylists.size
                cachedChannelsAtMs = System.currentTimeMillis()

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    trItems = collected
                    rebuildTrItemsIndex()
                    playlistUrls = urls
                    panelNames = names
                    panelCount = visiblePlaylists.size
                    refreshContent(true)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun refreshContent(focusFirstCard: Boolean) {
        if (standingsMode) {
            scanJob?.cancel()
            scanGen++
            layoutMatchesContainer.visibility = View.GONE
            layoutNextWeekContainer.visibility = View.GONE
            layoutResultsContainer.visibility = View.GONE
            layoutStandingsContainer.visibility = View.VISIBLE
            loadAndRenderStandings(selectedStandingsLeague, forceRefresh = false)
        } else if (resultsMode) {
            layoutMatchesContainer.visibility = View.GONE
            layoutNextWeekContainer.visibility = View.GONE
            layoutStandingsContainer.visibility = View.GONE
            layoutResultsContainer.visibility = View.VISIBLE
            if (events.isEmpty()) {
                startScan()
            } else {
                lastRenderedEventsCount = -1
                renderEvents(forceFocusIfNone = focusFirstCard)
            }
        } else if (nextWeekMode) {
            layoutMatchesContainer.visibility = View.GONE
            layoutResultsContainer.visibility = View.GONE
            layoutStandingsContainer.visibility = View.GONE
            layoutNextWeekContainer.visibility = View.VISIBLE
            if (events.isEmpty()) {
                startScan()
            } else {
                lastRenderedEventsCount = -1
                renderEvents(forceFocusIfNone = focusFirstCard)
            }
        } else {
            layoutNextWeekContainer.visibility = View.GONE
            layoutStandingsContainer.visibility = View.GONE
            layoutResultsContainer.visibility = View.GONE
            layoutMatchesContainer.visibility = View.VISIBLE
            if (events.isEmpty()) {
                startScan()
            } else {
                lastRenderedEventsCount = -1
                renderEvents(forceFocusIfNone = focusFirstCard)
            }
        }
    }

    private fun getStandingsLeagues(): List<Pair<String, String>> {
        val supported = LeagueStandingsProvider.supportedLeagues
        val superLigCode = supported.firstOrNull {
            it.first.equals("tur.1", true) || norm(it.second).contains("super lig")
        }?.first ?: "tur.1"
        val birLigCode = supported.firstOrNull {
            it.first.equals("tur.2", true) || norm(it.second).contains("1. lig") || norm(it.second).contains("1.lig")
        }?.first ?: "tur.2"
        val uclCode = supported.firstOrNull {
            it.first.equals("uefa.champions", true) || norm(it.second).contains("sampiyonlar") || norm(it.second).contains("champions")
        }?.first ?: "uefa.champions"

        return listOf(
            superLigCode to "🇹🇷 Trendyol Süper Lig",
            birLigCode to "🇹🇷 Trendyol 1. Lig",
            uclCode to "🏆 Şampiyonlar Ligi"
        )
    }

    private fun loadAndRenderStandings(leagueCode: String, forceRefresh: Boolean) {
        val allowedLeagues = getStandingsLeagues()
        val resolvedCode = if (allowedLeagues.any { it.first == leagueCode }) leagueCode else allowedLeagues.first().first
        selectedStandingsLeague = resolvedCode
        val leagueTitle = allowedLeagues.firstOrNull { it.first == resolvedCode }?.second ?: "Puan Durumu"
        txtStatus.text = "⏳ $leagueTitle puan durumu yükleniyor..."
        layoutStandingsContainer.removeAllViews()
        val isLight = WallpaperThemeManager.isLightThemeActive(this)

        val leagueBar = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val leagueRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        var selectedBtn: TextView? = null
        allowedLeagues.forEach { (code, name) ->
            val isSel = (code == leagueCode)
            val btn = makeChip(name) {
                if (selectedStandingsLeague != code) {
                    loadAndRenderStandings(code, forceRefresh = false)
                }
            }
            styleChip(btn, isSel)
            btn.setOnFocusChangeListener { _, _ -> styleChip(btn, selectedStandingsLeague == code) }
            leagueRow.addView(btn)
            if (isSel) selectedBtn = btn
        }
        leagueBar.addView(leagueRow)
        layoutStandingsContainer.addView(leagueBar)

        val tableContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(if (isLight) Color.parseColor("#E6F8FAFC") else Color.parseColor("#CC141724"))
                setStroke(2, if (isLight) Color.parseColor("#330F172A") else Color.argb(95, Color.red(themeFocusColor), Color.green(themeFocusColor), Color.blue(themeFocusColor)))
            }
        }
        val loadingTxt = TextView(this).apply {
            text = "⏳ $leagueTitle tablosu getiriliyor..."
            setTextColor(if (isLight) Color.parseColor("#334155") else Color.parseColor("#B8C2D4"))
            textSize = 14f
            setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        tableContainer.addView(loadingTxt)
        layoutStandingsContainer.addView(tableContainer)

        epgScope.launch {
            val rows = try {
                LeagueStandingsProvider.fetchStandings(resolvedCode, forceRefresh)
            } catch (_: Exception) {
                emptyList()
            }
            withContext(Dispatchers.Main) {
                if (!standingsMode || selectedStandingsLeague != resolvedCode || isFinishing || isDestroyed) return@withContext
                tableContainer.removeAllViews()
                if (rows.isEmpty()) {
                    txtStatus.text = "$leagueTitle puan durumu şu an alınamadı."
                    tableContainer.addView(TextView(this@SportsActivity).apply {
                        text = "Puan durumu bilgisi alınamadı. Lütfen daha sonra '🔄 Yenile' ile tekrar deneyin."
                        setTextColor(if (isLight) Color.parseColor("#334155") else Color.parseColor("#B8C2D4"))
                        textSize = 14f
                        setPadding(dp(8), dp(12), dp(8), dp(12))
                    })
                    return@withContext
                }

                txtStatus.text = "🏆 $leagueTitle  •  ${rows.size} Takım"

                fun buildRow(
                    cRank: String,
                    cTeam: String,
                    cO: String,
                    cG: String,
                    cB: String,
                    cM: String,
                    cAv: String,
                    cP: String,
                    isHeader: Boolean,
                    rankNum: Int
                ): LinearLayout {
                    val rowLayout = LinearLayout(this@SportsActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(4) }
                        isFocusable = !isHeader
                        isFocusableInTouchMode = false
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(8).toFloat()
                            if (isLight) {
                                setColor(
                                    when {
                                        isHeader -> Color.parseColor("#E2E8F0")
                                        rankNum == 1 -> Color.parseColor("#FEF9C3")
                                        rankNum in 2..4 -> Color.parseColor("#E0F2FE")
                                        else -> Color.WHITE
                                    }
                                )
                            } else {
                                setColor(
                                    when {
                                        isHeader -> Color.parseColor("#242B3E")
                                        rankNum == 1 -> Color.parseColor("#2A2E1A")
                                        rankNum in 2..4 -> Color.parseColor("#182635")
                                        else -> Color.parseColor("#181C2A")
                                    }
                                )
                            }
                        }
                    }

                    if (!isHeader) {
                        val normalBg = rowLayout.background
                        rowLayout.setOnFocusChangeListener { v, hasFocus ->
                            v.background = if (hasFocus) cardBackground(true) else normalBg
                        }
                    }

                    fun addCell(textStr: String, weight: Float, colorInt: Int, bold: Boolean, alignCenter: Boolean = true) {
                        rowLayout.addView(TextView(this@SportsActivity).apply {
                            text = textStr
                            setTextColor(colorInt)
                            textSize = if (isHeader) 12.5f else 13.5f
                            setTypeface(null, if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                            gravity = if (alignCenter) Gravity.CENTER else (Gravity.START or Gravity.CENTER_VERTICAL)
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
                        })
                    }

                    val rankColor = when {
                        isHeader -> themeFocusColor
                        rankNum == 1 -> if (isLight) Color.parseColor("#B45309") else Color.parseColor("#FFD54F")
                        rankNum in 2..4 -> if (isLight) Color.parseColor("#0284C7") else Color.parseColor("#4FC3F7")
                        else -> if (isLight) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")
                    }
                    val mainTxt = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
                    val subTxt = if (isLight) Color.parseColor("#475569") else Color.parseColor("#CBD5E1")

                    addCell(cRank, 0.7f, rankColor, true)
                    addCell(cTeam, 4.2f, if (isHeader) themeFocusColor else mainTxt, isHeader || rankNum <= 4, alignCenter = false)
                    addCell(cO, 0.8f, if (isHeader) themeFocusColor else subTxt, isHeader)
                    addCell(cG, 0.8f, if (isHeader) themeFocusColor else if (isLight) Color.parseColor("#15803D") else Color.parseColor("#81C784"), isHeader)
                    addCell(cB, 0.8f, if (isHeader) themeFocusColor else if (isLight) Color.parseColor("#B45309") else Color.parseColor("#FFD54F"), isHeader)
                    addCell(cM, 0.8f, if (isHeader) themeFocusColor else if (isLight) Color.parseColor("#DC2626") else Color.parseColor("#E57373"), isHeader)
                    addCell(cAv, 0.9f, if (isHeader) themeFocusColor else subTxt, isHeader)
                    addCell(cP, 1.0f, if (isHeader) themeFocusColor else mainTxt, true)
                    return rowLayout
                }

                tableContainer.addView(buildRow("#", "TAKIM", "O", "G", "B", "M", "AV", "P", isHeader = true, rankNum = 0))
                rows.forEach { r ->
                    val avStr = if (r.goalDiff > 0) "+${r.goalDiff}" else "${r.goalDiff}"
                    val isFavRow = isFavoriteTeamMatch(r.teamName)
                    val displayTeam = if (isFavRow) "⭐ ${r.teamName}" else r.teamName
                    val rowView = buildRow(
                        "${r.rank}",
                        displayTeam,
                        "${r.played}",
                        "${r.wins}",
                        "${r.draws}",
                        "${r.losses}",
                        avStr,
                        "${r.points}",
                        isHeader = false,
                        rankNum = if (isFavRow) 1 else r.rank
                    )
                    if (isFavRow) {
                        rowView.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(8).toFloat()
                            setColor(if (isLight) Color.parseColor("#FEF3C7") else Color.parseColor("#3A3214"))
                            setStroke(2, Color.parseColor("#F59E0B"))
                        }
                    }
                    tableContainer.addView(rowView)
                }
                selectedBtn?.post { selectedBtn?.requestFocus() }
            }
        }
    }

    private fun epgKey(item: SportItem): String {
        val shift = NotificationCenterManager.getPanelTimeShift(this, item.playlistId)
        return "${item.playlistId}|${shift}|${item.channel.streamUrl}"
    }

    private fun endOf(e: SportEpgEntry): Long =
        if (e.stopSec > e.startSec) e.stopSec else e.startSec + 2 * 3600L

    private fun getCachedEpg(key: String): List<SportEpgEntry>? {
        val entry = globalEpgCache[key] ?: return null
        return if (System.currentTimeMillis() - entry.first < EPG_CACHE_TTL_MS) entry.second else null
    }

    private fun prefetchFixturesImmediately() {
        val gen = scanGen
        fixturesFinished = false
        fixturesJob?.cancel()
        fixturesJob = epgScope.launch {
            val fixtures = try {
                withTimeoutOrNull(4500L) {
                    LiveFootballFixtureProvider.fetchLiveAndUpcoming2Days(forceRefresh = false)
                } ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
            withContext(Dispatchers.Main) {
                if (gen != scanGen || isFinishing || isDestroyed) return@withContext
                fixturesFinished = true
                if (addLiveFixtures(fixtures)) {
                    saveEventsToCache()
                    if (!standingsMode) {
                        lastRenderedEventsCount = -1
                        renderEvents(forceFocusIfNone = !hasAppliedInitialCardFocus)
                    }
                }
            }
        }
    }

    private fun rebindDummyChannelsToRealItems() {
        if (trItems.isEmpty() || events.isEmpty()) return
        if (trItemsNormalized.size != trItems.size) rebuildTrItemsIndex()
        var changed = false
        for (i in events.indices) {
            val ev = events[i]
            if (ev.item.playlistId == -1L && ev.preferredKeywords.isNotEmpty()) {
                for (kw in ev.preferredKeywords) {
                    val found = trItemsNormalized.firstOrNull { it.first.contains(kw) }?.second
                    if (found != null) {
                        val updated = ev.copy(item = found)
                        events[i] = updated
                        eventsByKey[eventKeyOf(updated.entry.title, updated.entry.startSec)] = updated
                        changed = true
                        break
                    }
                }
            }
        }
        if (changed) {
            saveEventsToCache()
            lastRenderedEventsCount = -1
        }
    }

    private fun saveEventsToCache() {
        if (events.isNotEmpty()) {
            cachedEventsList = events.toList()
            cachedEventsAtMs = System.currentTimeMillis()
        }
    }

    private fun startScan() {
        scanJob?.cancel()
        renderJob?.cancel()
        scanGen++
        val gen = scanGen
        lastRenderedEventsCount = -1
        rebindDummyChannelsToRealItems()
        if (events.isEmpty()) {
            txtStatus.text = "⏳ Türkiye öncelikli maçlar hazırlanıyor..."
        }

        // Eğer ilk açılış fikstür isteği henüz tamamlanmadıysa veya boşsa şimdi çek
        if (fixturesFinished && events.isEmpty()) {
            fixturesFinished = false
            fixturesJob?.cancel()
            fixturesJob = epgScope.launch {
                val fixtures = try {
                    withTimeoutOrNull(4500L) {
                        LiveFootballFixtureProvider.fetchLiveAndUpcoming2Days(forceRefresh = false)
                    } ?: emptyList()
                } catch (_: Exception) {
                    emptyList()
                }
                withContext(Dispatchers.Main) {
                    if (gen != scanGen || isFinishing || isDestroyed) return@withContext
                    fixturesFinished = true
                    if (addLiveFixtures(fixtures)) {
                        saveEventsToCache()
                    }
                    scheduleRender()
                }
            }
        }

        val itemsSnapshot = trItems
        val urlsSnapshot = playlistUrls
        val appCtx = applicationContext

        scanJob = epgScope.launch {
            val seen = HashMap<String, Int>()
            // Sadece en öncelikli 10 Türk spor kanalını tara (beIN Sports 1-4, S Sport, TRT Spor vb.)
            val candidates = itemsSnapshot
                .sortedBy { channelScanPriority(it.channel) }
                .filter {
                    val k = titleKey(it.channel.title)
                    val c = seen[k] ?: 0
                    seen[k] = c + 1
                    c < 1
                }
                .take(10)

            val cachedPairs = mutableListOf<Pair<SportItem, List<SportEpgEntry>>>()
            val uncached = mutableListOf<SportItem>()
            for (item in candidates) {
                val shift = NotificationCenterManager.getPanelTimeShift(appCtx, item.playlistId)
                val key = "${item.playlistId}|${shift}|${item.channel.streamUrl}"
                val cached = getCachedEpg(key)
                if (cached != null) {
                    cachedPairs.add(item to cached)
                } else {
                    uncached.add(item)
                }
            }

            withContext(Dispatchers.Main) {
                if (gen != scanGen || isFinishing || isDestroyed) return@withContext
                scanTotal = candidates.size
                scanned = cachedPairs.size
                for ((item, cachedEntries) in cachedPairs) {
                    addEvents(item, cachedEntries)
                }
                if (uncached.isEmpty()) {
                    scanFinished = true
                    saveEventsToCache()
                    renderEvents(forceFocusIfNone = true)
                    return@withContext
                }
                scanFinished = false
                if (events.isNotEmpty()) {
                    saveEventsToCache()
                    renderEvents(forceFocusIfNone = !hasAppliedInitialCardFocus)
                } else {
                    txtStatus.text = "⏳ Türkiye öncelikli maçlar taranıyor... $scanned/$scanTotal"
                }
            }

            if (uncached.isEmpty()) return@launch

            for (item in uncached) {
                launch {
                    val shift = NotificationCenterManager.getPanelTimeShift(appCtx, item.playlistId)
                    val key = "${item.playlistId}|${shift}|${item.channel.streamUrl}"
                    val url = urlsSnapshot[item.playlistId] ?: ""
                    val entries: List<SportEpgEntry> = if (url.isBlank() || item.channel.streamUrl.isBlank()) {
                        emptyList()
                    } else {
                        try {
                            epgSemaphore.withPermit {
                                withTimeoutOrNull(3500L) {
                                    SportsEpgProvider.load(
                                        playlistUrl = url,
                                        channel = item.channel,
                                        timeShiftHours = shift,
                                        context = appCtx,
                                        playlistId = item.playlistId,
                                        allowHeavyXmltvFallback = false
                                    )
                                } ?: emptyList()
                            }
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    globalEpgCache[key] = System.currentTimeMillis() to entries

                    withContext(Dispatchers.Main) {
                        if (gen != scanGen || isFinishing || isDestroyed) return@withContext
                        scanned++
                        val addedAny = addEvents(item, entries)
                        if (scanned >= scanTotal) scanFinished = true
                        if (addedAny || scanFinished) {
                            saveEventsToCache()
                            scheduleRender()
                        } else {
                            updateEventStatus()
                        }
                    }
                }
            }
        }
    }

    private fun findBestChannelForFixture(fixture: LiveFootballFixture, fallbackIdx: Int): SportItem? {
        if (trItems.isEmpty()) {
            val dummyCh = Channel(
                id = 0L,
                playlistId = -1L,
                title = fixture.preferredChannelKeywords.firstOrNull()?.uppercase(Locale("tr", "TR")) ?: "Spor Kanalı",
                streamUrl = "",
                groupTitle = "Spor"
            )
            return SportItem(dummyCh, -1L, "Canlı Fikstür")
        }
        if (trItemsNormalized.size != trItems.size) rebuildTrItemsIndex()
        for (kw in fixture.preferredChannelKeywords) {
            val found = trItemsNormalized.firstOrNull { it.first.contains(kw) }?.second
            if (found != null) return found
        }
        return trItems[fallbackIdx % trItems.size]
    }

    private fun addLiveFixtures(fixtures: List<LiveFootballFixture>): Boolean {
        if (fixtures.isEmpty()) return false
        var added = false
        fixtures.forEachIndexed { idx, fx ->
            val matchedChannel = findBestChannelForFixture(fx, idx) ?: return@forEachIndexed
            val baseMatchTitle = "${fx.homeTeam} - ${fx.awayTeam}"
            val displayTitle = when (fx.state) {
                "in" -> {
                    val clockPart = if (fx.displayClock.isNotBlank()) " (${fx.displayClock})" else ""
                    "${fx.homeTeam} ${fx.homeScore} - ${fx.awayScore} ${fx.awayTeam}$clockPart"
                }
                "post" -> "${fx.homeTeam} ${fx.homeScore} - ${fx.awayScore} ${fx.awayTeam}"
                else -> baseMatchTitle
            }
            val startTxt = synchronized(fmtHmCached) { fmtHmCached.format(Date(fx.startSec * 1000L)) }
            val entry = SportEpgEntry(
                title = displayTitle,
                startText = startTxt,
                startSec = fx.startSec,
                stopSec = fx.stopSec,
                description = fx.leagueName
            )
            val key = titleKey(baseMatchTitle) + "|" + (fx.startSec / 900L)
            val newEv = SportEvent(matchedChannel, entry, fx.state, fx.leagueCode, fx.leagueName, fx.preferredChannelKeywords)
            val prev = eventsByKey.put(key, newEv)
            eventKeys.add(key)
            if (prev == null || prev.entry.title != newEv.entry.title || prev.state != newEv.state) {
                added = true
            }
        }
        if (added) {
            events.clear()
            events.addAll(eventsByKey.values)
        }
        return added
    }

    private fun addEvents(item: SportItem, entries: List<SportEpgEntry>): Boolean {
        if (entries.isEmpty()) return false
        val now = System.currentTimeMillis() / 1000L
        val maxWindowSec = now + 48 * 3600L

        val earliestStartByTitle = HashMap<String, Long>()
        for (e in entries) {
            if (e.startSec <= 0L) continue
            val tk = titleKey(e.title)
            val prev = earliestStartByTitle[tk]
            if (prev == null || e.startSec < prev) {
                earliestStartByTitle[tk] = e.startSec
            }
        }

        var added = false
        for (e in entries) {
            if (e.startSec <= 0L) continue
            if (endOf(e) <= now || e.startSec > maxWindowSec) continue
            if (!isStrictMatchEvent(e)) continue

            val tk = titleKey(e.title)
            val earliest = earliestStartByTitle[tk] ?: e.startSec
            if (e.startSec - earliest > 1800L) continue

            val key = tk + "|" + (e.startSec / 900L)
            if (!eventsByKey.containsKey(key)) {
                val newEv = SportEvent(item, e)
                eventsByKey[key] = newEv
                eventKeys.add(key)
                events.add(newEv)
                added = true
            }
        }
        return added
    }

    private fun scheduleRender() {
        updateEventStatus()
        if (renderPending && !scanFinished) return
        renderPending = true
        uiHandler.postDelayed({
            renderPending = false
            if (!standingsMode && !isFinishing && !isDestroyed) {
                renderEvents(forceFocusIfNone = !hasAppliedInitialCardFocus)
            }
        }, if (scanFinished) 0L else 150L)
    }

    private fun updateEventStatus() {
        val now = System.currentTimeMillis() / 1000L
        val weekBoundary = now + 3L * 24L * 3600L
        val liveCount = events.count { it.state == "in" || (it.state != "post" && it.entry.startSec <= now && endOf(it.entry) > now) }
        val thisWeekUpcoming = events.count { it.state != "post" && it.state != "in" && it.entry.startSec > now && it.entry.startSec <= weekBoundary }

        txtLiveCounterBanner.text = "🔴 CANLI: $liveCount MAÇ  •  📅 BU HAFTA: $thisWeekUpcoming MAÇ"
        txtLiveCounterBanner.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(if (liveCount > 0) Color.parseColor("#CC3B1018") else Color.parseColor("#CC161C2B"))
            setStroke(2, if (liveCount > 0) Color.parseColor("#FF5252") else themeFocusColor)
        }

        val allDone = scanFinished && fixturesFinished
        txtStatus.text = if (!allDone) {
            "⏳ Türkiye öncelikli maçlar taranıyor ($scanned/$scanTotal) · $liveCount canlı, $thisWeekUpcoming yaklaşan"
        } else if (events.isEmpty()) {
            val dbg = LiveFootballFixtureProvider.lastDebugInfo
            "Şu an canlı veya yaklaşan maç bulunamadı." + if (dbg.isNotBlank()) " ($dbg)" else ""
        } else {
            "✅ Türkiye öncelikli sıralandı  •  $panelCount panel tarandı  •  Saat farkı varsa '🕒 Saat Ayarı' ile düzeltebilirsiniz"
        }
    }

    private fun isFavoriteTeamMatch(text: String): Boolean {
        if (favoriteTeamName.isBlank()) return false
        return norm(text).contains(norm(favoriteTeamName))
    }

    private fun showFavoriteTeamDialog() {
        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val dialogBg = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F5121524")
        val titleColor = if (isLight) Color.parseColor("#B45309") else Color.parseColor("#FFD54F")
        val subColor = if (isLight) Color.parseColor("#334155") else Color.parseColor("#B8C2D4")
        val rowTextColor = if (isLight) Color.parseColor("#0F172A") else Color.WHITE

        val teams = listOf(
            "🚫 Favori Takımı Kaldır",
            "Galatasaray", "Fenerbahçe", "Beşiktaş", "Trabzonspor",
            "Amedspor", "Batman Petrolspor", "Bursaspor", "Samsunspor",
            "Göztepe", "Başakşehir", "Konyaspor", "Antalyaspor",
            "Real Madrid", "Barcelona", "Liverpool", "Manchester City", "Arsenal", "Bayern Munich"
        )
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(dialogBg)
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }
        container.addView(TextView(this).apply {
            text = "⭐ Favori Takımını Seç"
            setTextColor(titleColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
        })
        container.addView(TextView(this).apply {
            text = "Seçtiğin takımın maçları en başta ve altın çerçeveyle vurgulanır."
            setTextColor(subColor)
            textSize = 12.5f
            setPadding(0, 0, 0, dp(12))
        })
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.52).toInt()
            )
        }
        val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listLayout)
        container.addView(scroll)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        teams.forEachIndexed { idx, team ->
            val isCur = idx > 0 && norm(team) == norm(favoriteTeamName)
            val btn = TextView(this).apply {
                text = if (isCur) "✅ ⭐ $team" else if (idx == 0) team else "      $team"
                textSize = 14.5f
                setTextColor(rowTextColor)
                setTypeface(null, if (isCur) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                background = cardBackground(false)
                setOnFocusChangeListener { v, hasFocus ->
                    v.background = cardBackground(hasFocus)
                    (v as TextView).setTextColor(if (hasFocus && !isLight) Color.WHITE else rowTextColor)
                }
                val pick = {
                    favoriteTeamName = if (idx == 0) "" else team
                    getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
                        .edit().putString("sports_favorite_team", favoriteTeamName).apply()
                    btnFavTeam.text = if (favoriteTeamName.isNotBlank()) "⭐ $favoriteTeamName" else "⭐ Favori Takım"
                    updateChips()
                    dialog.dismiss()
                    if (standingsMode) {
                        loadAndRenderStandings(selectedStandingsLeague, forceRefresh = false)
                    } else {
                        lastRenderedEventsCount = -1
                        renderEvents(forceFocusIfNone = false)
                    }
                    Toast.makeText(
                        this@SportsActivity,
                        if (favoriteTeamName.isNotBlank()) "⭐ Favori takım: $favoriteTeamName" else "Favori takım kaldırıldı",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                setOnClickListener { pick() }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        pick(); true
                    } else false
                }
            }
            listLayout.addView(btn)
            if (isCur) btn.post { btn.requestFocus() }
        }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.58).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun silentRefreshLiveScores() {
        val gen = scanGen
        epgScope.launch {
            val fresh = try {
                LiveFootballFixtureProvider.fetchLiveAndUpcoming2Days(forceRefresh = true)
            } catch (_: Exception) {
                emptyList()
            }
            if (fresh.isEmpty()) return@launch
            withContext(Dispatchers.Main) {
                if (gen != scanGen || isFinishing || isDestroyed || standingsMode) return@withContext
                if (addLiveFixtures(fresh)) {
                    lastRenderedEventsCount = -1
                    renderEvents(forceFocusIfNone = false)
                }
            }
        }
    }

    private fun openChannelOrPicker(ev: SportEvent) {
        val matched = mutableListOf<SportItem>()
        if (ev.preferredKeywords.isNotEmpty()) {
            for (kw in ev.preferredKeywords) {
                trItems.filter { norm(it.channel.title).contains(kw) }.forEach { candidate ->
                    if (matched.none { it.channel.streamUrl == candidate.channel.streamUrl }) {
                        matched.add(candidate)
                    }
                }
                if (matched.size >= 12) break
            }
        }
        if (matched.isEmpty() && ev.item.channel.streamUrl.isNotBlank()) {
            matched.add(ev.item)
        }
        if (matched.isEmpty()) {
            Toast.makeText(this, "Panellerinizde bu maç için eşleşen canlı kanal bulunamadı.", Toast.LENGTH_SHORT).show()
            return
        }
        if (matched.size == 1) {
            openChannel(matched.first())
            return
        }

        val isLight = WallpaperThemeManager.isLightThemeActive(this)
        val dialogBg = if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F5121524")
        val rowTextColor = if (isLight) Color.parseColor("#0F172A") else Color.WHITE

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(dialogBg)
                setStroke(themeStrokeWidth, themeFocusColor)
            }
        }
        container.addView(TextView(this).apply {
            text = "📺 Yayın Kanalı / Panel Seçin"
            setTextColor(themeFocusColor)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(4))
        })
        container.addView(TextView(this).apply {
            text = ev.entry.title
            setTextColor(rowTextColor)
            textSize = 13.5f
            setPadding(0, 0, 0, dp(12))
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.50).toInt()
            )
        }
        val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listLayout)
        container.addView(scroll)

        val dialog = AlertDialog.Builder(this).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        matched.take(15).forEachIndexed { idx, item ->
            val btn = TextView(this).apply {
                text = "▶ ${item.channel.title}   •   📡 ${item.panelName}"
                textSize = 14f
                setTextColor(rowTextColor)
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                background = cardBackground(false)
                setOnFocusChangeListener { v, hasFocus ->
                    v.background = cardBackground(hasFocus)
                    (v as TextView).setTextColor(if (hasFocus && !isLight) Color.WHITE else rowTextColor)
                }
                val go = {
                    dialog.dismiss()
                    openChannel(item)
                }
                setOnClickListener { go() }
                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                        go(); true
                    } else false
                }
            }
            listLayout.addView(btn)
            if (idx == 0) btn.post { btn.requestFocus() }
        }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.72).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun renderEvents(forceFocusIfNone: Boolean) {
        val snapshot = events.toList()
        val filterSnapshot = selectedMatchLeagueFilter
        val now = System.currentTimeMillis() / 1000L
        val weekBoundary = now + 3L * 24L * 3600L

        updateEventStatus()
        if (snapshot.size == lastRenderedEventsCount && !scanFinished && !fixturesFinished) return

        renderJob?.cancel()
        renderJob = epgScope.launch(Dispatchers.Default) {
            try {
                val filteredEvents = if (filterSnapshot == "ALL") {
                    snapshot
                } else {
                    snapshot.filter {
                        it.leagueName.equals(filterSnapshot, ignoreCase = true) ||
                                it.entry.description.equals(filterSnapshot, ignoreCase = true)
                    }
                }

                // Türkiye ligleri ve favori takım her zaman en başta sıralanır (arka planda, UI kilitlenmez)
                val live = filteredEvents.filter { it.state == "in" || (it.state != "post" && it.entry.startSec <= now && endOf(it.entry) > now) }
                    .sortedWith(
                        compareByDescending<SportEvent> { isFavoriteTeamMatch(it.entry.title) }
                            .thenBy { eventTurkeyPriority(it) }
                            .thenBy { endOf(it.entry) }
                    )

                val upcomingThisWeek = filteredEvents.filter { it.state != "post" && it.state != "in" && it.entry.startSec > now && it.entry.startSec <= weekBoundary }
                    .sortedWith(
                        compareByDescending<SportEvent> { isFavoriteTeamMatch(it.entry.title) }
                            .thenBy { eventTurkeyPriority(it) }
                            .thenBy { it.entry.startSec }
                    )

                val upcomingNextWeek = filteredEvents.filter { it.state != "post" && it.state != "in" && it.entry.startSec > weekBoundary }
                    .sortedWith(
                        compareByDescending<SportEvent> { isFavoriteTeamMatch(it.entry.title) }
                            .thenBy { eventTurkeyPriority(it) }
                            .thenBy { it.entry.startSec }
                    )

                val finished = filteredEvents.filter { it.state == "post" }
                    .sortedWith(
                        compareByDescending<SportEvent> { isFavoriteTeamMatch(it.entry.title) }
                            .thenBy { eventTurkeyPriority(it) }
                            .thenByDescending { it.entry.startSec }
                    )

                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed || standingsMode) return@withContext
                    try {
                        renderEventsApplyUI(filteredEvents.size, live, upcomingThisWeek, upcomingNextWeek, finished, forceFocusIfNone)
                    } catch (e: Throwable) {
                        e.printStackTrace()
                        writeErrorReport(applicationContext, "YAKALANDI (liste çizimi)", e)
                        try { txtStatus.text = "⚠️ Liste çizilirken bir sorun oluştu. '🔄 Yenile' ile tekrar deneyin." } catch (_: Throwable) {}
                    }
                }
            } catch (e: Throwable) {
                e.printStackTrace()
            }
        }
    }

    private fun renderEventsApplyUI(
        filteredSize: Int,
        live: List<SportEvent>,
        upcomingThisWeek: List<SportEvent>,
        upcomingNextWeek: List<SportEvent>,
        finished: List<SportEvent>,
        forceFocusIfNone: Boolean
    ) {
        updateEventStatus()
        lastRenderedEventsCount = filteredSize

        if (live.isNotEmpty()) {
            txtLiveHeader.text = "🔴 Şu An Canlı Oynanan Maçlar (${live.size})"
            txtLiveHeader.visibility = View.VISIBLE
            recyclerLiveMatches.visibility = View.VISIBLE
            liveAdapter.submit(live)
        } else {
            txtLiveHeader.visibility = View.GONE
            recyclerLiveMatches.visibility = View.GONE
            liveAdapter.submit(emptyList())
        }

        if (upcomingThisWeek.isNotEmpty()) {
            txtUpcomingHeader.text = "📅 Yaklaşan Maçlar — Önümüzdeki 3 Gün (${upcomingThisWeek.size})"
            txtUpcomingHeader.visibility = View.VISIBLE
            recyclerUpcomingMatches.visibility = View.VISIBLE
            upcomingAdapter.submit(upcomingThisWeek)
        } else {
            txtUpcomingHeader.visibility = View.GONE
            recyclerUpcomingMatches.visibility = View.GONE
            upcomingAdapter.submit(emptyList())
        }

        if (upcomingNextWeek.isNotEmpty()) {
            txtNextWeekHeader.text = "🗓️ Gelecek Hafta Oynanacak Maçlar (${upcomingNextWeek.size})"
            txtNextWeekHeader.visibility = View.VISIBLE
            recyclerNextWeekMatches.visibility = View.VISIBLE
            nextWeekAdapter.submit(upcomingNextWeek)
        } else {
            txtNextWeekHeader.text = if (nextWeekMode) "Gelecek hafta için henüz açıklanmış fikstür bulunamadı." else ""
            txtNextWeekHeader.visibility = if (nextWeekMode) View.VISIBLE else View.GONE
            recyclerNextWeekMatches.visibility = View.GONE
            nextWeekAdapter.submit(emptyList())
        }

        if (finished.isNotEmpty()) {
            txtFinishedHeader.text = "✅ Sonuçlar — Dün ve Bugün Tamamlanan Maçlar (${finished.size})"
            txtFinishedHeader.visibility = View.VISIBLE
            recyclerFinishedMatches.visibility = View.VISIBLE
            finishedAdapter.submit(finished)
        } else {
            txtFinishedHeader.text = if (resultsMode) "Son 24 saatte tamamlanan maç sonucu bulunamadı." else ""
            txtFinishedHeader.visibility = if (resultsMode) View.VISIBLE else View.GONE
            recyclerFinishedMatches.visibility = View.GONE
            finishedAdapter.submit(emptyList())
        }

        if (filteredSize == 0 && scanFinished && fixturesFinished) {
            txtEmptyMatches.text = "Şu an canlı veya bu hafta oynanacak Türkiye/Avrupa maçı bulunamadı.\nÜstten '🗓️ Gelecek Hafta' veya '✅ Sonuçlar' sekmelerini kontrol edebilirsiniz."
            txtEmptyMatches.visibility = View.VISIBLE
        } else {
            txtEmptyMatches.visibility = View.GONE
        }

        val firstRowId = when {
            resultsMode && finished.isNotEmpty() -> recyclerFinishedMatches.id
            nextWeekMode && upcomingNextWeek.isNotEmpty() -> recyclerNextWeekMatches.id
            live.isNotEmpty() -> recyclerLiveMatches.id
            upcomingThisWeek.isNotEmpty() -> recyclerUpcomingMatches.id
            else -> View.NO_ID
        }
        btnModeMatches.nextFocusDownId = firstRowId
        btnModeNextWeek.nextFocusDownId = firstRowId
        btnModeResults.nextFocusDownId = firstRowId
        btnEpgShift.nextFocusDownId = firstRowId
        btnRefresh.nextFocusDownId = firstRowId

        if (forceFocusIfNone && !hasAppliedInitialCardFocus) {
            val targetRow = when {
                resultsMode && finished.isNotEmpty() -> recyclerFinishedMatches
                nextWeekMode && upcomingNextWeek.isNotEmpty() -> recyclerNextWeekMatches
                !resultsMode && !nextWeekMode && live.isNotEmpty() -> recyclerLiveMatches
                !resultsMode && !nextWeekMode && upcomingThisWeek.isNotEmpty() -> recyclerUpcomingMatches
                else -> null
            }
            if (targetRow != null) {
                hasAppliedInitialCardFocus = true
                targetRow.post {
                    targetRow.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                        ?: targetRow.getChildAt(0)?.requestFocus()
                }
            }
        }
    }

    private fun fmtDuration(sec: Long): String {
        val totalMin = (sec / 60L).coerceAtLeast(1L)
        val days = totalMin / (24L * 60L)
        val hours = (totalMin % (24L * 60L)) / 60L
        val mins = totalMin % 60L
        return when {
            days > 0L && hours > 0L -> "$days gün $hours sa"
            days > 0L -> "$days gün"
            hours > 0L && mins > 0L -> "$hours sa $mins dk"
            hours > 0L -> "$hours sa"
            else -> "$mins dk"
        }
    }

    private fun dayLabel(startSec: Long): String {
        fun dayStart(ms: Long): Long = Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val startMs = startSec * 1000L
        val diffDays = Math.round((dayStart(startMs) - dayStart(System.currentTimeMillis())) / 86400000.0)
        val time = synchronized(fmtHmCached) { fmtHmCached.format(Date(startMs)) }
        return when (diffDays) {
            -1L -> "Dün $time"
            0L -> "Bugün $time"
            1L -> "Yarın $time"
            else -> synchronized(fmtFullDayCached) { fmtFullDayCached.format(Date(startMs)) }
        }
    }

    private fun reminderKey(e: SportEvent) = "${e.entry.startSec}|${titleKey(e.entry.title)}"

    private fun isReminderSet(e: SportEvent): Boolean {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        return prefs.getStringSet("sports_reminders", emptySet())?.contains(reminderKey(e)) == true
    }

    private fun toggleReminder(e: SportEvent) {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val set = HashSet(prefs.getStringSet("sports_reminders", emptySet()) ?: emptySet())
        val key = reminderKey(e)
        val reqCode = key.hashCode()

        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, SportsReminderReceiver::class.java).apply {
            putExtra("title", e.entry.title)
            putExtra("channel", e.item.channel.title)
            putExtra("panelName", e.item.panelName)
            putExtra("streamUrl", e.item.channel.streamUrl)
            putExtra("playlistId", e.item.playlistId)
            putExtra("groupName", e.item.channel.groupTitle ?: "Spor")
            putExtra("startText", e.entry.startText)
            putExtra("reminderKey", key)
            putExtra("id", reqCode)
        }
        val pi = PendingIntent.getBroadcast(
            this, reqCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        if (set.contains(key)) {
            am.cancel(pi)
            set.remove(key)
            prefs.edit().putStringSet("sports_reminders", set).apply()
            NotificationCenterManager.removeScheduledSportReminder(this, key)
            Toast.makeText(this, "🔕 Hatırlatıcı kaldırıldı", Toast.LENGTH_SHORT).show()
            return
        }

        val remMin = prefs.getInt("notif_match_reminder_min", 15).coerceIn(1, 120)
        intent.putExtra("reminderMin", remMin)
        val triggerAt = maxOf(System.currentTimeMillis() + 5000L, e.entry.startSec * 1000L - remMin * 60 * 1000L)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        set.add(key)
        prefs.edit().putStringSet("sports_reminders", set).apply()

        NotificationCenterManager.saveScheduledSportReminder(
            this,
            ScheduledSportReminder(
                key = key,
                matchTitle = e.entry.title,
                channelTitle = e.item.channel.title,
                panelName = e.item.panelName,
                streamUrl = e.item.channel.streamUrl,
                playlistId = e.item.playlistId,
                groupName = e.item.channel.groupTitle ?: "Spor",
                startSec = e.entry.startSec,
                startText = e.entry.startText,
                triggerAtMs = triggerAt,
                notifiedInApp = false
            )
        )

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, "android.permission.POST_NOTIFICATIONS")
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf("android.permission.POST_NOTIFICATIONS"), 2001)
        }
        Toast.makeText(this, "🔔 Hatırlatıcı kuruldu: Maçtan $remMin dk önce ana sayfada bildirim vereceğim", Toast.LENGTH_LONG).show()
    }

    private fun openChannel(item: SportItem) {
        val channel = item.channel
        if (channel.streamUrl.isBlank()) {
            Toast.makeText(this, "Bu kanal için yayın bağlantısı bulunamadı.", Toast.LENGTH_SHORT).show()
            return
        }
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .edit().putLong("last_active_playlist_id", item.playlistId).apply()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("url", channel.streamUrl)
            putExtra("VIDEO_ID", channel.title)
            putExtra("PLAYLIST_ID", item.playlistId)
            putExtra("GROUP_NAME", channel.groupTitle ?: "Spor")
            putExtra("CONTENT_TYPE", channel.contentType.name)
        })
    }

    private inner class EventAdapter(
        private val sectionMode: Int // 0 = upcoming, 1 = live, 2 = finished
    ) : RecyclerView.Adapter<EventAdapter.VH>() {

        private val items = mutableListOf<SportEvent>()

        fun submit(newItems: List<SportEvent>) {
            if (items.size == newItems.size && items.indices.all {
                    items[it].entry.title == newItems[it].entry.title &&
                            items[it].entry.startSec == newItems[it].entry.startSec &&
                            items[it].state == newItems[it].state
                }) return
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        inner class VH(
            val card: LinearLayout,
            val tag: TextView,
            val title: TextView,
            val countdown: TextView,
            val progressBar: ProgressBar,
            val panelInfo: TextView,
            val channelInfo: TextView,
            val action: TextView
        ) : RecyclerView.ViewHolder(card)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                isFocusableInTouchMode = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = RecyclerView.LayoutParams(dp(295), dp(210)).apply { rightMargin = dp(12) }
                background = cardBackground(false)
            }
            val tag = TextView(ctx).apply {
                textSize = 11.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
            }
            val title = TextView(ctx).apply {
                setTextColor(Color.WHITE)
                textSize = 14.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            }
            val countdown = TextView(ctx).apply {
                textSize = 11.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            }
            val progressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply {
                    topMargin = dp(4)
                }
                progressTintList = ColorStateList.valueOf(Color.parseColor("#FF5252"))
                progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#33FFFFFF"))
                visibility = View.GONE
            }
            val panelInfo = TextView(ctx).apply {
                setTextColor(Color.parseColor("#80DEEA"))
                textSize = 11.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(5), 0, 0)
            }
            val channelInfo = TextView(ctx).apply {
                setTextColor(Color.parseColor("#D0D8E8"))
                textSize = 11.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            }
            val spacer = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
            }
            val action = TextView(ctx).apply {
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            card.addView(tag)
            card.addView(title)
            card.addView(countdown)
            card.addView(progressBar)
            card.addView(panelInfo)
            card.addView(channelInfo)
            card.addView(spacer)
            card.addView(action)

            card.setOnFocusChangeListener { v, hasFocus ->
                v.background = cardBackground(hasFocus)
                v.animate().scaleX(if (hasFocus) 1.04f else 1f)
                    .scaleY(if (hasFocus) 1.04f else 1f).setDuration(100).start()
            }
            return VH(card, tag, title, countdown, progressBar, panelInfo, channelInfo, action)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val ev = items[position]
            val now = System.currentTimeMillis() / 1000L

            val isFav = isFavoriteTeamMatch(ev.entry.title)
            val isLightEv = WallpaperThemeManager.isLightThemeActive(this@SportsActivity)
            holder.title.setTextColor(WallpaperThemeManager.getPrimaryTextColor(this@SportsActivity))
            holder.panelInfo.setTextColor(if (isLightEv) Color.parseColor("#0277BD") else Color.parseColor("#80DEEA"))
            holder.channelInfo.setTextColor(WallpaperThemeManager.getSecondaryTextColor(this@SportsActivity))
            holder.title.text = if (isFav) "⭐ ${ev.entry.title}" else ev.entry.title
            holder.panelInfo.text = if (ev.leagueName.isNotBlank()) "🏆 ${ev.leagueName}" else "📡 Panel: ${ev.item.panelName}"
            holder.channelInfo.text = "📺 ${ev.item.channel.title} (${ev.item.panelName})"

            if (isFav && !holder.card.hasFocus()) {
                holder.card.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14).toFloat()
                    setColor(if (isLightEv) Color.parseColor("#FEF3C7") else Color.parseColor("#CC262212"))
                    setStroke(3, Color.parseColor("#F59E0B"))
                }
            } else if (!holder.card.hasFocus()) {
                holder.card.background = cardBackground(false)
            }

            when (sectionMode) {
                1 -> {
                    val endSec = endOf(ev.entry)
                    val totalSec = (endSec - ev.entry.startSec).coerceAtLeast(1L)
                    val elapsedSec = (now - ev.entry.startSec).coerceIn(0L, totalSec)
                    val pct = ((elapsedSec * 100L) / totalSec).toInt().coerceIn(0, 100)

                    holder.tag.text = "🔴 CANLI OYNANIYOR"
                    holder.tag.setTextColor(if (isLightEv) Color.parseColor("#C62828") else Color.parseColor("#FF6E6E"))
                    holder.countdown.text = "⏱️ Bitişine ${fmtDuration(endSec - now)} kaldı"
                    holder.countdown.setTextColor(if (isLightEv) Color.parseColor("#B45309") else Color.parseColor("#FFD54F"))
                    holder.progressBar.progress = pct
                    holder.progressBar.visibility = View.VISIBLE
                }
                2 -> {
                    holder.tag.text = "✅ MAÇ SONUCU (BİTTİ)"
                    holder.tag.setTextColor(if (isLightEv) Color.parseColor("#15803D") else Color.parseColor("#81C784"))
                    holder.countdown.text = "📅 ${dayLabel(ev.entry.startSec)}"
                    holder.countdown.setTextColor(if (isLightEv) Color.parseColor("#334155") else Color.parseColor("#B8C2D4"))
                    holder.progressBar.visibility = View.GONE
                }
                else -> {
                    val diffSec = (ev.entry.startSec - now).coerceAtLeast(60L)
                    holder.tag.text = "📅 ${dayLabel(ev.entry.startSec)}"
                    holder.tag.setTextColor(if (isLightEv) Color.parseColor("#1D4ED8") else Color.parseColor("#8AB4F8"))
                    holder.countdown.text = "⏳ Başlamasına ${fmtDuration(diffSec)} kaldı"
                    holder.countdown.setTextColor(if (isLightEv) Color.parseColor("#B45309") else Color.parseColor("#FFB74D"))
                    holder.progressBar.visibility = View.GONE
                }
            }

            val reminded = sectionMode == 0 && isReminderSet(ev)
            val remMin = cachedRemMin
            val actionText = when {
                sectionMode == 1 -> "▶ Kanala Git / Panel Seç"
                sectionMode == 2 -> "📺 Kanalı Aç"
                reminded -> "✓ Hatırlatıcı Kuruldu ($remMin dk önce)"
                else -> "🔔 Hatırlat ($remMin dk önce)"
            }
            val btnColor = when {
                sectionMode == 2 -> if (isLightEv) Color.parseColor("#475569") else Color.parseColor("#37474F")
                reminded -> Color.parseColor("#4CAF50")
                else -> themeFocusColor
            }
            holder.action.text = actionText
            holder.action.setTextColor(readableOn(btnColor))
            holder.action.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(btnColor)
            }

            val clickAction = {
                if (sectionMode == 1 || sectionMode == 2) {
                    openChannelOrPicker(ev)
                } else {
                    toggleReminder(ev)
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
                }
            }
            holder.card.setOnClickListener { clickAction() }
            holder.card.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    clickAction()
                    true
                } else false
            }
        }

        override fun getItemCount(): Int = items.size
    }
}