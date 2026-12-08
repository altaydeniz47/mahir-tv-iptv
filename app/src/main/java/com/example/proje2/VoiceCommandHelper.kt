package com.example.proje2

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object VoiceCommandHelper {

    private fun norm(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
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
        return sb.toString().replace(Regex("[^a-z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()
    }

    /**
     * "TRT 1 aç", "ATV izle", "Spor sayfasını aç", "Ayarları aç" gibi sesli komutları algılar.
     * Eğer doğrudan bir komut çalıştırıldıysa true döndürür (arama kutusuna yazmaya gerek kalmaz).
     * Komut değilse (düz arama sorgusuysa) onNotACommand çağrılır.
     */
    fun handleVoiceCommandIfApplicable(
        activity: Activity,
        scope: CoroutineScope,
        spokenRaw: String,
        forceDirectLaunch: Boolean = false,
        onBeforeNavigate: (() -> Unit)? = null,
        onNotACommand: ((String) -> Unit)? = null
    ) {
        val cleaned = norm(spokenRaw)
        if (cleaned.isEmpty()) {
            onNotACommand?.invoke(spokenRaw)
            return
        }

        val lastPlId = activity.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .getLong("last_active_playlist_id", -1L)

        // 1) Doğrudan ekran / sayfa açma komutları
        fun goScreen(intent: Intent, toastMsg: String) {
            onBeforeNavigate?.invoke()
            Toast.makeText(activity, toastMsg, Toast.LENGTH_SHORT).show()
            activity.startActivity(intent)
        }

        val isNavVerb = cleaned.contains(" ac") || cleaned.contains(" git") || cleaned.contains(" goster") || forceDirectLaunch
        if (isNavVerb) {
            when {
                cleaned.contains("spor") || cleaned.contains("maclar") || cleaned.contains("fikstur") -> {
                    goScreen(Intent(activity, SportsActivity::class.java), "🎙️ Spor sayfası açılıyor...")
                    return
                }
                cleaned.contains("ayarlar") || cleaned.contains("ayar ") -> {
                    goScreen(Intent(activity, SettingsActivity::class.java), "🎙️ Ayarlar açılıyor...")
                    return
                }
                cleaned.contains("rehber") || cleaned.contains("epg") || cleaned.contains("yayin akisi") -> {
                    goScreen(Intent(activity, EpgGuideActivity::class.java).apply {
                        putExtra("PLAYLIST_ID", lastPlId)
                    }, "🎙️ TV Rehberi açılıyor...")
                    return
                }
                cleaned.contains("ana sayfa") || cleaned.contains("anasayfa") -> {
                    goScreen(Intent(activity, DashboardActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }, "🎙️ Ana sayfa açılıyor...")
                    return
                }
                cleaned == "canli tv" || cleaned == "canli tv ac" || cleaned == "televizyon ac" -> {
                    goScreen(Intent(activity, MainActivity::class.java).apply {
                        putExtra("SELECTED_TYPE", "LIVE")
                        if (lastPlId > 0L) putExtra("PLAYLIST_ID", lastPlId)
                    }, "🎙️ Canlı TV açılıyor...")
                    return
                }
                cleaned == "filmler" || cleaned == "filmleri ac" || cleaned == "film ac" -> {
                    goScreen(Intent(activity, MainActivity::class.java).apply {
                        putExtra("SELECTED_TYPE", "MOVIE")
                        if (lastPlId > 0L) putExtra("PLAYLIST_ID", lastPlId)
                    }, "🎙️ Filmler açılıyor...")
                    return
                }
                cleaned == "diziler" || cleaned == "dizileri ac" || cleaned == "dizi ac" -> {
                    goScreen(Intent(activity, MainActivity::class.java).apply {
                        putExtra("SELECTED_TYPE", "SERIES")
                        if (lastPlId > 0L) putExtra("PLAYLIST_ID", lastPlId)
                    }, "🎙️ Diziler açılıyor...")
                    return
                }
            }
        }

        // 2) "TRT 1 aç", "beIN Sports 1 izle", "Show TV oynat" gibi doğrudan kanal/içerik açma komutu mu?
        val actionSuffixes = listOf(" kanalini ac", " kanali ac", " ac", " izle", " oynat", " baslat", " getir", " gec")
        var matchedSuffix = false
        var query = cleaned
        for (suf in actionSuffixes) {
            if (query.endsWith(suf) && query.length > suf.length + 1) {
                query = query.removeSuffix(suf).trim()
                matchedSuffix = true
                break
            }
        }

        if (!matchedSuffix && !forceDirectLaunch) {
            onNotACommand?.invoke(spokenRaw)
            return
        }

        val targetQuery = query.trim()
        if (targetQuery.length < 2) {
            onNotACommand?.invoke(spokenRaw)
            return
        }

        Toast.makeText(activity, "🎙️ Aranıyor: $targetQuery...", Toast.LENGTH_SHORT).show()
        val appCtx = activity.applicationContext
        val kidsActive = DashboardActivity.isKidsModeEnabled(activity)

        scope.launch(Dispatchers.IO) {
            val db = DatabaseHelper.getInstance(appCtx)
            val prefs = appCtx.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val visiblePlaylists = db.getAllPlaylists()
                .filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }
            val orderedPlaylists = buildList {
                visiblePlaylists.firstOrNull { it.id == lastPlId }?.let { add(it) }
                visiblePlaylists.forEach { if (it.id != lastPlId) add(it) }
            }

            var bestChannel: Channel? = null
            var bestScore = Int.MAX_VALUE

            for (pl in orderedPlaylists) {
                // Önce canlı kanallar, sonra film ve diziler
                val candidates = db.getFilteredChannelsByType(appCtx, pl.id, ContentType.LIVE) +
                        db.getFilteredChannelsByType(appCtx, pl.id, ContentType.MOVIE) +
                        db.getFilteredChannelsByType(appCtx, pl.id, ContentType.SERIES)

                for (ch in candidates) {
                    if (kidsActive && !DashboardActivity.matchesKidsContent(appCtx, ch.groupTitle, ch.title)) continue
                    if (!prefs.getBoolean("channel_visible_${pl.id}_${ch.title}", true)) continue

                    val cleanTitle = norm(TitleCleaner.clean(appCtx, ch.title))
                    if (cleanTitle.isEmpty()) continue

                    val typePenalty = when (ch.contentType) {
                        ContentType.LIVE -> 0
                        ContentType.MOVIE -> 20
                        ContentType.SERIES -> 25
                    }
                    val matchScore = when {
                        cleanTitle == targetQuery -> 0
                        cleanTitle.startsWith("$targetQuery ") || cleanTitle.startsWith(targetQuery) -> 5
                        cleanTitle.contains(" $targetQuery ") || cleanTitle.endsWith(" $targetQuery") -> 10
                        cleanTitle.contains(targetQuery) -> 15
                        else -> continue
                    } + typePenalty + (cleanTitle.length / 8)

                    if (matchScore < bestScore) {
                        bestScore = matchScore
                        bestChannel = ch.copy(playlistId = pl.id)
                        if (bestScore == 0) break
                    }
                }
                if (bestScore == 0) break
            }

            withContext(Dispatchers.Main) {
                if (activity.isFinishing || activity.isDestroyed) return@withContext
                val found = bestChannel
                if (found != null) {
                    onBeforeNavigate?.invoke()
                    val displayTitle = TitleCleaner.clean(activity, found.title)
                    Toast.makeText(activity, "🎙️ Açılıyor: $displayTitle", Toast.LENGTH_SHORT).show()
                    if (found.contentType == ContentType.SERIES) {
                        activity.startActivity(Intent(activity, SeriesDetailActivity::class.java).apply {
                            putExtra("SERIES_NAME", found.title)
                            putExtra("SERIES_ID", found.streamUrl.substringAfterLast("/"))
                            putExtra("PLAYLIST_ID", found.playlistId)
                        })
                    } else {
                        activity.startActivity(Intent(activity, PlayerActivity::class.java).apply {
                            putExtra("url", found.streamUrl)
                            putExtra("VIDEO_ID", found.title)
                            putExtra("PLAYLIST_ID", found.playlistId)
                            putExtra("GROUP_NAME", found.groupTitle ?: "Genel")
                            putExtra("CONTENT_TYPE", found.contentType.name)
                        })
                    }
                } else {
                    Toast.makeText(activity, "🎙️ '$targetQuery' bulunamadı, aramaya yönlendiriliyor...", Toast.LENGTH_SHORT).show()
                    onNotACommand?.invoke(targetQuery)
                }
            }
        }
    }

    fun hasAudioPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Android TV'lerde harici Google Sesli Arama penceresi açılmadığında veya yanıt vermediğinde
     * kumanda mikrofonunu doğrudan uygulama içinde dinleyen dahili sesli arama penceresi.
     * Eğer cihazda SpeechRecognizer servisi yoksa veya başlatılamazsa onFallbackSystemIntent çağrılır.
     */
    fun showInAppVoiceDialog(
        activity: Activity,
        promptText: String,
        onSpokenResult: (String) -> Unit,
        onFallbackSystemIntent: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!hasAudioPermission(activity) || !SpeechRecognizer.isRecognitionAvailable(activity)) {
            onFallbackSystemIntent()
            return
        }

        val recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(activity)
        } catch (_: Exception) {
            onFallbackSystemIntent()
            return
        }

        val density = activity.resources.displayMetrics.density
        val focusColor = try {
            WallpaperThemeManager.getEffectiveFocusColor(activity)
        } catch (_: Exception) {
            Color.parseColor("#00E5FF")
        }
        val isLight = try {
            WallpaperThemeManager.isLightThemeActive(activity)
        } catch (_: Exception) {
            false
        }

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((28 * density).toInt(), (24 * density).toInt(), (28 * density).toInt(), (22 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f * density
                setColor(if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F5111420"))
                setStroke((3 * density).toInt().coerceAtLeast(3), focusColor)
            }
        }

        val txtMicIcon = TextView(activity).apply {
            text = "🎙️"
            textSize = 42f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (8 * density).toInt())
        }
        val txtTitle = TextView(activity).apply {
            text = "Dinliyorum..."
            setTextColor(focusColor)
            textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val txtLiveText = TextView(activity).apply {
            text = promptText
            setTextColor(if (isLight) Color.parseColor("#334155") else Color.parseColor("#D8E1EE"))
            textSize = 14.5f
            gravity = Gravity.CENTER
            setPadding(0, (10 * density).toInt(), 0, (18 * density).toInt())
        }

        val btnCancel = TextView(activity).apply {
            text = "✖ İptal"
            textSize = 14.5f
            setTextColor(if (isLight) Color.parseColor("#0F172A") else Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding((28 * density).toInt(), (10 * density).toInt(), (28 * density).toInt(), (10 * density).toInt())
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(if (isLight) Color.parseColor("#E2E8F0") else Color.parseColor("#242A3E"))
                setStroke((2 * density).toInt().coerceAtLeast(2), focusColor)
            }
        }

        container.addView(txtMicIcon)
        container.addView(txtTitle)
        container.addView(txtLiveText)
        container.addView(btnCancel)

        val dialog = AlertDialog.Builder(activity)
            .setView(container)
            .setCancelable(true)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        var isFinished = false
        fun cleanup() {
            if (isFinished) return
            isFinished = true
            try { recognizer.cancel() } catch (_: Exception) {}
            try { recognizer.destroy() } catch (_: Exception) {}
        }

        btnCancel.setOnClickListener {
            cleanup()
            try { dialog.dismiss() } catch (_: Exception) {}
        }
        btnCancel.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN &&
                (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_BACK)
            ) {
                cleanup()
                try { dialog.dismiss() } catch (_: Exception) {}
                true
            } else false
        }
        dialog.setOnDismissListener { cleanup() }

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                txtTitle.text = "🎙️ Konuşabilirsiniz..."
            }
            override fun onBeginningOfSpeech() {
                txtTitle.text = "🎙️ Ses algılanıyor..."
            }
            override fun onRmsChanged(rmsdB: Float) {
                val scale = (1.0f + ((rmsdB.coerceIn(0f, 10f)) / 40f)).coerceIn(1.0f, 1.25f)
                txtMicIcon.scaleX = scale
                txtMicIcon.scaleY = scale
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                txtTitle.text = "⏳ İşleniyor..."
                txtMicIcon.scaleX = 1.0f
                txtMicIcon.scaleY = 1.0f
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                if (!partial.isNullOrEmpty()) {
                    txtLiveText.text = "\"$partial\""
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onResults(results: Bundle?) {
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                cleanup()
                try { dialog.dismiss() } catch (_: Exception) {}
                if (!spoken.isNullOrEmpty()) {
                    onSpokenResult(spoken)
                } else {
                    Toast.makeText(activity, "🎙️ Ses anlaşılamadı, tekrar deneyin.", Toast.LENGTH_SHORT).show()
                }
            }
            override fun onError(error: Int) {
                cleanup()
                try { dialog.dismiss() } catch (_: Exception) {}
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        Toast.makeText(activity, "🎙️ Ses algılanamadı, tekrar deneyin.", Toast.LENGTH_SHORT).show()
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        Toast.makeText(activity, "🎙️ Mikrofon izni gerekli.", Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        // Servis hata verirse sistem sesli aramasını yedek olarak dene
                        onFallbackSystemIntent()
                    }
                }
            }
        })

        dialog.show()
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.52f).toInt().coerceAtLeast((320 * density).toInt()),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        btnCancel.post { btnCancel.requestFocus() }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, activity.packageName)
        }
        try {
            recognizer.startListening(intent)
        } catch (_: Exception) {
            cleanup()
            try { dialog.dismiss() } catch (_: Exception) {}
            onFallbackSystemIntent()
        }
    }
}
