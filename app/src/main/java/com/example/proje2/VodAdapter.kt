package com.example.proje2

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DecodeFormat
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import com.bumptech.glide.request.RequestOptions
import java.util.Locale

class VodAdapter(
    private val vodList: List<Channel>,
    private val onVodClick: (Channel) -> Unit,
    private val onVodFocus: (Channel) -> Unit,
    private val defaultPlaylistId: Long = -1L
) : RecyclerView.Adapter<VodAdapter.VodViewHolder>() {

    companion object {
        private val TR_LOCALE = Locale("tr", "TR")
        private val EXPLICIT_IMDB_REGEX = Regex("(?i)\\bimdb\\s*[:\\-]?\\s*(10(?:[.,]0)?|[1-9](?:[.,][0-9])?)\\b")
        private val AUDIO_CLEAN_REGEX = Regex("(?i)\\b(?:dd\\+?|ac3|eac3|dts|aac|dolby|atmos|audio)?\\s*(?:2\\.0|5\\.1|7\\.1)\\s*(?:ch)?\\b")
        private val GENERIC_IMDB_REGEX = Regex("(?<![0-9.,])([1-9][.,][0-9])(?![0-9.,])")
        private val DUBLAJ_REGEX = Regex("\\b(tr\\s*dub|türkçe\\s*dub|turkce\\s*dub|dub)\\b")
        private val ALTYAZI_REGEX = Regex("\\b(tr\\s*alt|türkçe\\s*alt|turkce\\s*alt|tr\\s*sub|eng\\s*sub|sub)\\b")

        private val GLIDE_HEADERS: LazyHeaders = LazyHeaders.Builder()
            .addHeader("User-Agent", "Mozilla/5.0")
            .build()

        // Kart boyutuna özel optimize edilmiş, düşük RAM tüketimli Glide ayarları
        private val POSTER_REQUEST_OPTIONS: RequestOptions = RequestOptions()
            .override(220, 330)
            .format(DecodeFormat.PREFER_RGB_565)
            .diskCacheStrategy(DiskCacheStrategy.ALL)
            .dontAnimate()
            .placeholder(android.R.color.transparent)
            .error(android.R.color.transparent)

        private val COLOR_DEFAULT_BG = Color.parseColor("#181824")
        private val COLOR_DEFAULT_STROKE = Color.parseColor("#333344")
        private val COLOR_IMDB_TEXT = Color.parseColor("#121212")
        private val COLOR_IMDB_BG = Color.parseColor("#EBF5C518")
        private val COLOR_IMDB_STROKE = Color.parseColor("#99FFFFFF")
        private val COLOR_BADGE_STROKE = Color.parseColor("#66FFFFFF")
        private val COLOR_DUAL_BG = Color.parseColor("#D97B1FA2")
        private val COLOR_DUBLAJ_BG = Color.parseColor("#D9E65100")
        private val COLOR_ALTYAZI_BG = Color.parseColor("#D90277BD")
    }

    private data class CachedMeta(
        val cleanName: String,
        val imdbScore: String?,
        val audioType: Int // 0 = yok, 1 = DUAL, 2 = DUBLAJ, 3 = ALTYAZI
    )

    private var selectedPosition = -1
    private var lastFocusUptimeMs = 0L

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long {
        val ch = vodList[position]
        return if (ch.id > 0L) ch.id else ((ch.playlistId * 31L + (ch.streamUrl?.hashCode() ?: 0)) * 31L + ch.title.hashCode())
    }

    // Tema ve tercihler her kartta değil, adaptör başına yalnızca 1 kez okunur
    private var cachedPrefs: SharedPreferences? = null
    private var cachedFocusColor: Int = Color.parseColor("#00E5FF")
    private var cachedStrokeWidth: Int = 6
    private var cachedStartColor: Int = 0
    private var cachedEndColor: Int = 0
    private var cachedIsLight: Boolean = false
    private var cachedIsPhone: Boolean = false
    private var isThemeInitialized: Boolean = false

    // Tekrar kaydırmada regex ve metin temizliği sıfırlanır
    private val metaCache = HashMap<Int, CachedMeta>(64)

    class VodViewHolder(
        itemView: View,
        val focusShape: GradientDrawable,
        val defaultShape: GradientDrawable
    ) : RecyclerView.ViewHolder(itemView) {
        val txtTitle: TextView = itemView.findViewById(R.id.txtVodName)
        val imgPoster: ImageView? = itemView.findViewById(R.id.imgVodPoster)
        val txtAudioBadge: TextView? = itemView.findViewById(R.id.txtAudioBadge)
        val txtImdbBadge: TextView? = itemView.findViewById(R.id.txtImdbBadge)
        var lastLoadedLogoUrl: String? = null
    }

    private fun ensureThemeLoaded(context: Context): SharedPreferences {
        val prefs = cachedPrefs ?: context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE).also {
            cachedPrefs = it
        }
        if (!isThemeInitialized) {
            cachedIsLight = WallpaperThemeManager.isLightThemeActive(context)
            cachedFocusColor = WallpaperThemeManager.getEffectiveFocusColor(context)
            val thicknessIndex = prefs.getInt("focus_border_thickness", 1)
            cachedStrokeWidth = when (thicknessIndex) {
                0 -> 3
                1 -> 6
                2 -> 10
                else -> 6
            }
            cachedStartColor = Color.argb(220, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor))
            cachedEndColor = Color.argb(60, Color.red(cachedFocusColor), Color.green(cachedFocusColor), Color.blue(cachedFocusColor))

            val pm = context.packageManager
            val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager
            val isTvUiMode = uiModeManager?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
            val isTvFeature = pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) ||
                    pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEVISION) ||
                    !pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
            val isLargeScreen = context.resources.configuration.smallestScreenWidthDp >= 540
            cachedIsPhone = !(isTvUiMode || isTvFeature || isLargeScreen)

            isThemeInitialized = true
        }
        return prefs
    }

    private fun cleanEncoding(input: String?): String {
        if (input.isNullOrBlank()) return ""
        // Bozuk UTF-8 karakteri yoksa 14 kez replace çalıştırmadan anında döndür
        if (input.indexOf('Ã') == -1 && input.indexOf('Å') == -1 && input.indexOf('Ä') == -1 && input.indexOf('â') == -1) {
            return input
        }
        return try {
            input.replace("â€™", "'").replace("â€œ", "\"").replace("â€", "\"")
                .replace("Ãœ", "Ü").replace("Ã¼", "ü").replace("ÅŸ", "ş")
                .replace("Åž", "Ş").replace("Ä°", "İ").replace("Ä±", "ı")
                .replace("Ã–", "Ö").replace("Ã¶", "ö").replace("Ã‡", "Ç")
                .replace("Ã§", "ç").replace("ÄŸ", "ğ").replace("Äž", "Ğ")
        } catch (_: Exception) {
            input
        }
    }

    private fun extractImdbScore(cleanedTitle: String): String? {
        if (cleanedTitle.isBlank()) return null

        val explicitMatch = EXPLICIT_IMDB_REGEX.find(cleanedTitle)
        if (explicitMatch != null) {
            val scoreVal = explicitMatch.groupValues[1].replace(",", ".").toDoubleOrNull()
            if (scoreVal != null && scoreVal in 1.0..10.0) {
                return String.format(Locale.US, "%.1f", scoreVal)
            }
        }

        val withoutAudio = AUDIO_CLEAN_REGEX.replace(cleanedTitle, " ")
        val genericMatch = GENERIC_IMDB_REGEX.find(withoutAudio)
        if (genericMatch != null) {
            val scoreVal = genericMatch.groupValues[1].replace(",", ".").toDoubleOrNull()
            if (scoreVal != null && scoreVal in 1.0..9.9) {
                return String.format(Locale.US, "%.1f", scoreVal)
            }
        }

        return null
    }

    private fun computeMeta(position: Int, vod: Channel): CachedMeta {
        metaCache[position]?.let { return it }

        val cleanName = cleanEncoding(vod.title)
        val dbRating = vod.rating.trim().replace(",", ".").toDoubleOrNull()
        val imdbScore = if (dbRating != null && dbRating > 0.0 && dbRating <= 10.0) {
            String.format(Locale.US, "%.1f", dbRating)
        } else {
            extractImdbScore(cleanName)
        }

        val cleanGroup = cleanEncoding(vod.groupTitle)
        val combined = "$cleanName $cleanGroup".lowercase(TR_LOCALE)
        val isDual = combined.contains("dual") ||
                (combined.contains("dublaj") && (combined.contains("altyazı") || combined.contains("altyazi")))
        val isDublaj = !isDual && (combined.contains("dublaj") || DUBLAJ_REGEX.containsMatchIn(combined))
        val isAltyazi = !isDual && !isDublaj && (
                combined.contains("altyazı") ||
                        combined.contains("altyazi") ||
                        ALTYAZI_REGEX.containsMatchIn(combined)
                )

        val audioType = when {
            isDual -> 1
            isDublaj -> 2
            isAltyazi -> 3
            else -> 0
        }

        val meta = CachedMeta(cleanName, imdbScore, audioType)
        metaCache[position] = meta
        return meta
    }

    private fun bindImdbBadge(badgeView: TextView?, score: String?) {
        if (badgeView == null) return
        if (score != null) {
            badgeView.text = "⭐ $score"
            if (badgeView.tag != "IMDB_STYLED") {
                badgeView.setTextColor(COLOR_IMDB_TEXT)
                badgeView.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f
                    setColor(COLOR_IMDB_BG)
                    setStroke(1, COLOR_IMDB_STROKE)
                }
                badgeView.tag = "IMDB_STYLED"
            }
            if (badgeView.visibility != View.VISIBLE) badgeView.visibility = View.VISIBLE
        } else {
            if (badgeView.visibility != View.GONE) badgeView.visibility = View.GONE
        }
    }

    private fun bindAudioBadge(badgeView: TextView?, audioType: Int) {
        if (badgeView == null) return
        when (audioType) {
            1 -> {
                badgeView.text = "🔊 DUAL"
                if (badgeView.tag != 1) {
                    badgeView.background = createBadgeDrawable(COLOR_DUAL_BG)
                    badgeView.tag = 1
                }
                if (badgeView.visibility != View.VISIBLE) badgeView.visibility = View.VISIBLE
            }
            2 -> {
                badgeView.text = "🇹🇷 DUBLAJ"
                if (badgeView.tag != 2) {
                    badgeView.background = createBadgeDrawable(COLOR_DUBLAJ_BG)
                    badgeView.tag = 2
                }
                if (badgeView.visibility != View.VISIBLE) badgeView.visibility = View.VISIBLE
            }
            3 -> {
                badgeView.text = "💬 ALTYAZI"
                if (badgeView.tag != 3) {
                    badgeView.background = createBadgeDrawable(COLOR_ALTYAZI_BG)
                    badgeView.tag = 3
                }
                if (badgeView.visibility != View.VISIBLE) badgeView.visibility = View.VISIBLE
            }
            else -> {
                if (badgeView.visibility != View.GONE) badgeView.visibility = View.GONE
            }
        }
    }

    private fun createBadgeDrawable(bgColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f
            setColor(bgColor)
            setStroke(1, COLOR_BADGE_STROKE)
        }
    }

    private fun applyCardFocusVisual(holder: VodViewHolder, hasFocus: Boolean, animate: Boolean) {
        holder.itemView.animate().cancel()
        if (hasFocus) {
            holder.itemView.background = holder.focusShape
            if (animate) {
                holder.itemView.animate().scaleX(1.05f).scaleY(1.05f).setDuration(70).start()
            } else {
                holder.itemView.scaleX = 1.05f
                holder.itemView.scaleY = 1.05f
            }
            holder.txtTitle.setTextColor(Color.WHITE)
            holder.txtTitle.setShadowLayer(4f, 0f, 0f, Color.BLACK)
        } else {
            holder.itemView.background = holder.defaultShape
            if (animate) {
                holder.itemView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(70).start()
            } else {
                holder.itemView.scaleX = 1.0f
                holder.itemView.scaleY = 1.0f
            }
            holder.txtTitle.setTextColor(if (cachedIsLight) Color.parseColor("#0F172A") else Color.LTGRAY)
            holder.txtTitle.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VodViewHolder {
        ensureThemeLoaded(parent.context)
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_vod, parent, false)
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        view.isClickable = true
        view.isLongClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }

        val focusShape = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(cachedStartColor, cachedEndColor)
        ).apply {
            cornerRadius = 16f
            setStroke(cachedStrokeWidth, cachedFocusColor)
        }

        val defaultShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f
            setColor(if (cachedIsLight) Color.parseColor("#E6FFFFFF") else COLOR_DEFAULT_BG)
            setStroke(1, if (cachedIsLight) Color.parseColor("#330F172A") else COLOR_DEFAULT_STROKE)
        }

        val holder = VodViewHolder(view, focusShape, defaultShape)
        // Telefon ve TV'de film/dizi isimlerinin noktasız ve tam okunması için orantılı boyut
        holder.txtTitle.textSize = if (cachedIsPhone) 10.5f else 11.5f
        holder.txtTitle.maxLines = 3
        holder.txtTitle.minLines = 2
        return holder
    }

    override fun onBindViewHolder(holder: VodViewHolder, position: Int) {
        val vod = vodList[position]
        val context = holder.itemView.context
        val prefs = ensureThemeLoaded(context)
        val targetPlId = if (vod.playlistId > 0L) vod.playlistId else defaultPlaylistId
        val pinKey = "channel_pinned_${targetPlId}_${vod.title}"
        val isPinned = prefs.getBoolean(pinKey, false)

        val meta = computeMeta(position, vod)
        holder.txtTitle.text = if (isPinned) "⭐ ${meta.cleanName}" else meta.cleanName
        bindAudioBadge(holder.txtAudioBadge, meta.audioType)
        bindImdbBadge(holder.txtImdbBadge, meta.imdbScore)

        val isCurrentlySelected = (position == selectedPosition)
        holder.itemView.isSelected = isCurrentlySelected

        // İlk çizimde animasyon çalıştırmadan anında yerleştir (hızlı kaydırmada takılmayı önler)
        applyCardFocusVisual(holder, isCurrentlySelected || holder.itemView.hasFocus(), animate = false)

        holder.itemView.setOnClickListener {
            val boundPos = holder.bindingAdapterPosition
            if (boundPos == RecyclerView.NO_POSITION) return@setOnClickListener
            val oldPos = selectedPosition
            selectedPosition = boundPos
            if (oldPos != -1 && oldPos != selectedPosition) {
                notifyItemChanged(oldPos)
            }
            notifyItemChanged(selectedPosition)
            onVodClick(vod)
        }

        holder.itemView.setOnLongClickListener {
            val newState = !prefs.getBoolean(pinKey, false)
            prefs.edit().putBoolean(pinKey, newState).apply()
            Toast.makeText(
                context,
                if (newState) "⭐ Listeme eklendi: ${meta.cleanName}" else "☆ Listemden çıkarıldı: ${meta.cleanName}",
                Toast.LENGTH_SHORT
            ).show()
            val boundPos = holder.bindingAdapterPosition
            if (boundPos != RecyclerView.NO_POSITION) {
                notifyItemChanged(boundPos)
            }
            true
        }

        holder.itemView.setOnFocusChangeListener { _, hasFocus ->
            val nowMs = SystemClock.uptimeMillis()
            val isFastHold = (nowMs - lastFocusUptimeMs) < 180L
            if (hasFocus) {
                lastFocusUptimeMs = nowMs
                val boundPos = holder.bindingAdapterPosition
                if (boundPos != RecyclerView.NO_POSITION) {
                    selectedPosition = boundPos
                    onVodFocus(vod)
                }
            }
            applyCardFocusVisual(holder, hasFocus, animate = !isFastHold)
        }

        val logoUrl = (vod.logo?.takeIf { it.isNotBlank() } ?: vod.logoUrl)?.trim()?.replace(" ", "%20")

        val imgPoster = holder.imgPoster
        if (imgPoster != null) {
            if (!logoUrl.isNullOrEmpty()) {
                if (holder.lastLoadedLogoUrl != logoUrl) {
                    holder.lastLoadedLogoUrl = logoUrl
                    val glideUrl = GlideUrl(logoUrl, GLIDE_HEADERS)
                    Glide.with(context)
                        .load(glideUrl)
                        .apply(POSTER_REQUEST_OPTIONS)
                        .thumbnail(0.25f)
                        .into(imgPoster)
                }
            } else {
                holder.lastLoadedLogoUrl = null
                Glide.with(context).clear(imgPoster)
                imgPoster.setImageDrawable(null)
            }
        }
    }

    override fun onViewRecycled(holder: VodViewHolder) {
        super.onViewRecycled(holder)
        holder.lastLoadedLogoUrl = null
        holder.itemView.animate().cancel()
        if (holder.imgPoster != null) {
            Glide.with(holder.itemView.context).clear(holder.imgPoster)
        }
    }

    override fun getItemCount(): Int = vodList.size
}
