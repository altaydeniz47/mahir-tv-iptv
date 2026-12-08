package com.example.proje2

import android.app.AlarmManager
import android.app.Dialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ProgramReminder(
    val id: String,
    val channelTitle: String,
    val streamUrl: String,
    val playlistId: Long,
    val groupName: String,
    val programTitle: String,
    val startTimeStr: String,
    val startTimestampSec: Long
)

class EpgGuideActivity : BaseActivity() {

    private var focusColor: Int = Color.parseColor("#00E5FF")
    private var playlistId: Long = -1L
    private var groupName: String = ""
    private var playlistUrl: String = ""
    private var timeShiftHours: Int = 0

    private lateinit var txtFocusedChannel: TextView
    private lateinit var txtFocusedProgram: TextView
    private lateinit var txtFocusedTime: TextView
    private lateinit var recyclerGuide: RecyclerView

    private val reminderHandler = Handler(Looper.getMainLooper())
    private var isAlarmDialogShowing = false
    private val reminderCheckRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                checkDueReminders()
                reminderHandler.postDelayed(this, 10_000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        focusColor = try { Color.parseColor(focusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }
        playlistId = intent.getLongExtra("PLAYLIST_ID", -1L)
        timeShiftHours = NotificationCenterManager.getPanelTimeShift(this, playlistId)
        groupName = intent.getStringExtra("GROUP_NAME") ?: ""

        val isLightEpg = WallpaperThemeManager.isLightThemeActive(this)
        val epgPrimary = WallpaperThemeManager.getPrimaryTextColor(this)
        val epgSecondary = WallpaperThemeManager.getSecondaryTextColor(this)
        val epgMuted = WallpaperThemeManager.getMutedTextColor(this)
        val epgSurface = if (isLightEpg) Color.parseColor("#E6FFFFFF") else Color.parseColor("#141824")
        val epgSubSurface = if (isLightEpg) Color.parseColor("#F1F5F9") else Color.parseColor("#131622")
        val epgLiveSurface = if (isLightEpg) Color.parseColor("#E0F2FE") else Color.parseColor("#1D2538")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (isLightEpg) Color.TRANSPARENT else Color.parseColor("#0B0D14"))
            setPadding(dp(16), dp(14), dp(16), dp(12))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val titleText = if (groupName.isNotBlank() && groupName != "Tüm Kanallar") {
            "📅 TV Rehberi • $groupName"
        } else {
            "📅 Yatay TV Rehberi"
        }

        val txtHeader = TextView(this).apply {
            text = titleText
            textSize = 20f
            setTextColor(epgPrimary)
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnReminders = TextView(this).apply {
            text = "⏰ Alarmlar (${loadReminders().size})"
            textSize = 12.5f
            setTextColor(epgPrimary)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(epgSurface)
                setStroke(dp(1), focusColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(12) }
            setOnFocusChangeListener { v, hasFocus ->
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(if (hasFocus) focusColor else epgSurface)
                    setStroke(dp(1), focusColor)
                }
                (v as TextView).setTextColor(if (hasFocus) Color.parseColor("#0B0D14") else epgPrimary)
            }
            setOnClickListener { showRemindersManagerDialog { text = "⏰ Alarmlar (${loadReminders().size})" } }
        }

        val txtClock = TextView(this).apply {
            text = SimpleDateFormat("dd MMM • HH:mm", Locale("tr", "TR")).format(Date())
            textSize = 15f
            setTextColor(focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }

        topBar.addView(txtHeader)
        topBar.addView(btnReminders)
        topBar.addView(txtClock)
        root.addView(topBar)

        val infoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(epgSurface)
                setStroke(dp(1), Color.argb(120, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val infoTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        txtFocusedChannel = TextView(this).apply {
            text = "Kanal Seçin"
            textSize = 16f
            setTextColor(if (isLightEpg) Color.parseColor("#0369A1") else focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        txtFocusedTime = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(epgSecondary)
        }

        infoTopRow.addView(txtFocusedChannel)
        infoTopRow.addView(txtFocusedTime)

        txtFocusedProgram = TextView(this).apply {
            text = "Sola giderek geçmiş yayınları (⏪) izleyebilir, sağa giderek gelecek programlara alarm kurabilirsiniz."
            textSize = 13.5f
            setTextColor(epgPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        }

        infoCard.addView(infoTopRow)
        infoCard.addView(txtFocusedProgram)
        root.addView(infoCard)

        recyclerGuide = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@EpgGuideActivity, LinearLayoutManager.VERTICAL, false)
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        root.addView(recyclerGuide)

        setContentView(root)
        loadGuideChannels()
    }

    override fun onResume() {
        super.onResume()
        reminderHandler.removeCallbacks(reminderCheckRunnable)
        reminderHandler.post(reminderCheckRunnable)
    }

    override fun onPause() {
        super.onPause()
        reminderHandler.removeCallbacks(reminderCheckRunnable)
    }

    private fun loadReminders(): MutableList<ProgramReminder> {
        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("epg_program_reminders_json", "[]") ?: "[]"
        val list = mutableListOf<ProgramReminder>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(
                    ProgramReminder(
                        id = obj.optString("id", ""),
                        channelTitle = obj.optString("channelTitle", ""),
                        streamUrl = obj.optString("streamUrl", ""),
                        playlistId = obj.optLong("playlistId", -1L),
                        groupName = obj.optString("groupName", ""),
                        programTitle = obj.optString("programTitle", ""),
                        startTimeStr = obj.optString("startTimeStr", ""),
                        startTimestampSec = obj.optLong("startTimestampSec", 0L)
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    private fun saveReminders(list: List<ProgramReminder>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("channelTitle", item.channelTitle)
                put("streamUrl", item.streamUrl)
                put("playlistId", item.playlistId)
                put("groupName", item.groupName)
                put("programTitle", item.programTitle)
                put("startTimeStr", item.startTimeStr)
                put("startTimestampSec", item.startTimestampSec)
            })
        }
        getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .edit().putString("epg_program_reminders_json", arr.toString()).apply()
    }

    private fun scheduleSystemProgramAlarm(rem: ProgramReminder) {
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val reqCode = rem.id.hashCode()
            val intent = Intent(this, SportsReminderReceiver::class.java).apply {
                putExtra("isProgramReminder", true)
                putExtra("autoSwitch", true)
                putExtra("title", rem.programTitle)
                putExtra("channel", rem.channelTitle)
                putExtra("streamUrl", rem.streamUrl)
                putExtra("playlistId", rem.playlistId)
                putExtra("groupName", rem.groupName)
                putExtra("startText", rem.startTimeStr)
                putExtra("reminderKey", rem.id)
                putExtra("id", reqCode)
            }
            val pi = PendingIntent.getBroadcast(
                this, reqCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val triggerAtMs = maxOf(System.currentTimeMillis() + 5000L, rem.startTimestampSec * 1000L)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        } catch (_: Exception) {}
    }

    private fun cancelSystemProgramAlarm(reminderId: String) {
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val reqCode = reminderId.hashCode()
            val intent = Intent(this, SportsReminderReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                this, reqCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            am.cancel(pi)
        } catch (_: Exception) {}
    }

    private fun toggleProgramReminder(channel: Channel, prog: EpgProgram) {
        val cleanChTitle = TitleCleaner.clean(this, channel.title)
        val id = "${channel.streamUrl}_${prog.startTimestampSec}_${prog.title}"
        val list = loadReminders()
        val existingIdx = list.indexOfFirst { it.id == id }
        if (existingIdx >= 0) {
            list.removeAt(existingIdx)
            saveReminders(list)
            cancelSystemProgramAlarm(id)
            Toast.makeText(this, "🔕 Program alarmı iptal edildi: ${prog.title}", Toast.LENGTH_SHORT).show()
        } else {
            val startSec = if (prog.startTimestampSec > 0L) prog.startTimestampSec else System.currentTimeMillis() / 1000L
            val newRem = ProgramReminder(
                id = id,
                channelTitle = cleanChTitle,
                streamUrl = channel.streamUrl,
                playlistId = if (channel.playlistId > 0L) channel.playlistId else playlistId,
                groupName = channel.groupTitle ?: groupName.ifBlank { "Genel" },
                programTitle = prog.title,
                startTimeStr = prog.startTime,
                startTimestampSec = startSec
            )
            list.add(newRem)
            saveReminders(list)
            scheduleSystemProgramAlarm(newRem)
            Toast.makeText(
                this,
                "⏰ Kuruldu! ${prog.startTime}'de '${prog.title}' başlayınca otomatik kanala geçilecek",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun checkDueReminders() {
        if (isAlarmDialogShowing) return
        val nowSec = System.currentTimeMillis() / 1000L
        val list = loadReminders()
        val due = list.firstOrNull { it.startTimestampSec > 0L && nowSec >= it.startTimestampSec } ?: return

        list.removeAll { it.id == due.id }
        saveReminders(list)

        isAlarmDialogShowing = true
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(22))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#F5111522"))
                setStroke(dp(3), focusColor)
            }
        }

        box.addView(TextView(this).apply {
            text = "⏰ Program Başlıyor!"
            textSize = 19f
            setTextColor(focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })

        box.addView(TextView(this).apply {
            text = "📺 ${due.channelTitle}\n▶ ${due.programTitle} (${due.startTimeStr})"
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(18))
        })

        val btnGo = TextView(this).apply {
            text = "▶ Kanala Geç"
            textSize = 15f
            setTextColor(Color.parseColor("#0B0D14"))
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isFocusable = true
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(focusColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener {
                dialog.dismiss()
                startActivity(Intent(this@EpgGuideActivity, PlayerActivity::class.java).apply {
                    putExtra("url", due.streamUrl)
                    putExtra("VIDEO_ID", due.channelTitle)
                    putExtra("PLAYLIST_ID", due.playlistId)
                    putExtra("GROUP_NAME", due.groupName)
                    putExtra("CONTENT_TYPE", "LIVE")
                })
            }
        }

        val btnDismiss = TextView(this).apply {
            text = "Kapat"
            textSize = 14f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isFocusable = true
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#1D2233"))
            }
            setOnClickListener { dialog.dismiss() }
        }

        box.addView(btnGo)
        box.addView(btnDismiss)
        dialog.setContentView(box)
        dialog.setOnDismissListener { isAlarmDialogShowing = false }
        dialog.window?.setLayout(
            if (resources.displayMetrics.widthPixels > 1000) 760 else (resources.displayMetrics.widthPixels * 0.85).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
        btnGo.requestFocus()
    }

    private fun showRemindersManagerDialog(onUpdated: () -> Unit) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(22))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#F5111522"))
                setStroke(dp(2), focusColor)
            }
        }

        box.addView(TextView(this).apply {
            text = "⏰ Kurulan Program Hatırlatıcıları"
            textSize = 18f
            setTextColor(focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(14))
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.45).toInt()
            )
        }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(inner)
        box.addView(scroll)

        fun rebuildList() {
            inner.removeAllViews()
            val cur = loadReminders()
            if (cur.isEmpty()) {
                inner.addView(TextView(this).apply {
                    text = "Henüz hatırlatıcı kurulmamış."
                    textSize = 14f
                    setTextColor(Color.LTGRAY)
                    setPadding(0, dp(8), 0, dp(8))
                })
            } else {
                cur.forEach { item ->
                    val rowBtn = TextView(this).apply {
                        text = "🗑️ ${item.startTimeStr} • ${item.channelTitle} — ${item.programTitle} (Silmek için bas)"
                        textSize = 13.5f
                        setTextColor(Color.WHITE)
                        setPadding(dp(12), dp(12), dp(12), dp(12))
                        isFocusable = true
                        isClickable = true
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(10).toFloat()
                            setColor(Color.parseColor("#1A2033"))
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                        setOnFocusChangeListener { v, hasFocus ->
                            v.background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = dp(10).toFloat()
                                setColor(if (hasFocus) Color.parseColor("#2A3554") else Color.parseColor("#1A2033"))
                                setStroke(if (hasFocus) dp(2) else dp(0), focusColor)
                            }
                        }
                        setOnClickListener {
                            val updated = loadReminders().filterNot { it.id == item.id }
                            saveReminders(updated)
                            cancelSystemProgramAlarm(item.id)
                            onUpdated()
                            rebuildList()
                        }
                    }
                    inner.addView(rowBtn)
                }
            }
        }

        rebuildList()

        val btnClose = TextView(this).apply {
            text = "Kapat"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isFocusable = true
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#22283A"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
            setOnClickListener { dialog.dismiss() }
        }
        box.addView(btnClose)

        dialog.setContentView(box)
        dialog.window?.setLayout(
            if (resources.displayMetrics.widthPixels > 1000) 820 else (resources.displayMetrics.widthPixels * 0.88).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun onProgramCardSelected(channel: Channel, prog: EpgProgram?, isCurrentProgram: Boolean) {
        if (prog == null || isCurrentProgram) {
            openChannelPlayer(channel)
            return
        }

        val nowSec = System.currentTimeMillis() / 1000L
        val isPast = prog.stopTimestampSec > 0L && prog.stopTimestampSec <= nowSec
        val isUpcoming = prog.startTimestampSec > nowSec

        val cleanChTitle = TitleCleaner.clean(this, channel.title)

        if (isPast) {
            if (!prog.hasArchive) {
                Toast.makeText(this, "Bu kanalda geçmiş yayın (Catch-Up) desteklenmiyor.", Toast.LENGTH_SHORT).show()
                return
            }
            val catchUpUrl = XtreamApiClient().buildCatchUpUrl(
                fullUrl = playlistUrl,
                streamUrl = channel.streamUrl,
                startTimestampSec = prog.startTimestampSec,
                stopTimestampSec = prog.stopTimestampSec
            )
            if (!catchUpUrl.isNullOrBlank()) {
                Toast.makeText(this, "⏪ Geçmiş yayın açılıyor: ${prog.title}", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("url", catchUpUrl)
                    putExtra("VIDEO_ID", "$cleanChTitle (${prog.title})")
                    putExtra("PLAYLIST_ID", if (channel.playlistId > 0L) channel.playlistId else playlistId)
                    putExtra("GROUP_NAME", channel.groupTitle ?: groupName.ifBlank { "Genel" })
                    putExtra("CONTENT_TYPE", "MOVIE")
                })
            } else {
                Toast.makeText(this, "Geçmiş yayın adresi oluşturulamadı.", Toast.LENGTH_SHORT).show()
            }
            return
        }

        if (isUpcoming) {
            toggleProgramReminder(channel, prog)
            return
        }

        openChannelPlayer(channel)
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun loadGuideChannels() {
        CoroutineScope(Dispatchers.IO).launch {
            val dbHelper = DatabaseHelper.getInstance(this@EpgGuideActivity)
            val playlists = dbHelper.getAllPlaylists()
            if (playlistId == -1L && playlists.isNotEmpty()) {
                playlistId = playlists.firstOrNull { it.isActive == 1 }?.id ?: playlists.first().id
            }
            playlistUrl = playlists.firstOrNull { it.id == playlistId }?.urlOrPath ?: ""

            val channels = if (playlistId > 0L) {
                if (groupName.isNotBlank() && groupName != "Tüm Kanallar" && groupName != "⭐ Favoriler") {
                    dbHelper.getChannelsByGroup(playlistId, ContentType.LIVE, groupName)
                } else {
                    dbHelper.getFilteredChannelsByType(this@EpgGuideActivity, playlistId, ContentType.LIVE)
                }
            } else {
                emptyList()
            }

            withContext(Dispatchers.Main) {
                recyclerGuide.adapter = EpgRowAdapter(channels.take(150))
            }
        }
    }

    private fun openChannelPlayer(channel: Channel) {
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("url", channel.streamUrl)
            putExtra("VIDEO_ID", channel.title)
            putExtra("PLAYLIST_ID", if (channel.playlistId > 0L) channel.playlistId else playlistId)
            putExtra("GROUP_NAME", channel.groupTitle ?: groupName.ifBlank { "Genel" })
            putExtra("CONTENT_TYPE", "LIVE")
        })
    }

    inner class EpgRowAdapter(private val channels: List<Channel>) :
        RecyclerView.Adapter<EpgRowAdapter.RowViewHolder>() {

        private val rowJobs = mutableMapOf<Int, Job>()

        inner class RowViewHolder(
            val rowRoot: LinearLayout,
            val channelBox: LinearLayout,
            val imgLogo: ImageView,
            val txtChannelName: TextView,
            val hScroll: HorizontalScrollView,
            val programsContainer: LinearLayout
        ) : RecyclerView.ViewHolder(rowRoot)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowViewHolder {
            val rowRoot = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(68)
                ).apply { bottomMargin = dp(6) }
            }

            val channelBox = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(6), dp(10), dp(6))
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(dp(190), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    marginEnd = dp(8)
                }
            }

            val imgLogo = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    marginEnd = dp(8)
                }
            }

            val txtChannelName = TextView(parent.context).apply {
                textSize = 13.5f
                setTextColor(WallpaperThemeManager.getPrimaryTextColor(parent.context))
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            channelBox.addView(imgLogo)
            channelBox.addView(txtChannelName)

            val hScroll = HorizontalScrollView(parent.context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            }

            val programsContainer = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }

            hScroll.addView(programsContainer)
            rowRoot.addView(channelBox)
            rowRoot.addView(hScroll)

            return RowViewHolder(rowRoot, channelBox, imgLogo, txtChannelName, hScroll, programsContainer)
        }

        override fun onBindViewHolder(holder: RowViewHolder, position: Int) {
            val channel = channels[position]
            val cleanName = TitleCleaner.clean(this@EpgGuideActivity, channel.title)
            holder.txtChannelName.text = "${position + 1}. $cleanName"

            val logoUrl = if (!channel.logo.isNullOrEmpty()) channel.logo else channel.logoUrl
            if (!logoUrl.isNullOrEmpty()) {
                holder.imgLogo.visibility = View.VISIBLE
                Glide.with(this@EpgGuideActivity)
                    .load(logoUrl)
                    .placeholder(android.R.drawable.ic_menu_gallery)
                    .into(holder.imgLogo)
            } else {
                holder.imgLogo.visibility = View.GONE
            }

            fun styleChannelBox(focused: Boolean) {
                val isLightRow = WallpaperThemeManager.isLightThemeActive(this@EpgGuideActivity)
                val surfCol = if (isLightRow) Color.parseColor("#E6FFFFFF") else Color.parseColor("#141824")
                holder.channelBox.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(if (focused) Color.argb(110, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)) else surfCol)
                    setStroke(if (focused) dp(2) else dp(1), if (focused) focusColor else if (isLightRow) Color.parseColor("#330F172A") else Color.parseColor("#2A3045"))
                }
            }

            styleChannelBox(false)
            holder.channelBox.setOnFocusChangeListener { _, hasFocus ->
                styleChannelBox(hasFocus)
                if (hasFocus) {
                    txtFocusedChannel.text = cleanName
                    txtFocusedTime.text = "Canlı TV"
                    txtFocusedProgram.text = "İzlemek için OK tuşuna basın veya sağa kaydırarak yayın akışını inceleyin."
                }
            }
            holder.channelBox.setOnClickListener { openChannelPlayer(channel) }
            holder.channelBox.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    openChannelPlayer(channel)
                    true
                } else false
            }

            holder.programsContainer.removeAllViews()
            rowJobs[position]?.cancel()

            val loadingBox = createProgramCard(
                title = "⏳ Yayın akışı yükleniyor...",
                timeRange = "",
                isCurrent = false,
                widthDp = 240,
                onFocus = {},
                onClick = { openChannelPlayer(channel) }
            )
            holder.programsContainer.addView(loadingBox)

            val targetPlIdForEpg = if (channel.playlistId > 0L) channel.playlistId else playlistId
            val epgPrefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            val hasPanelCustomEpg = targetPlIdForEpg > 0L && (
                    !epgPrefs.getString("panel_epg_file_$targetPlIdForEpg", "").isNullOrBlank() ||
                            !epgPrefs.getString("panel_epg_url_$targetPlIdForEpg", "").isNullOrBlank()
                    )
            if (!hasPanelCustomEpg && (playlistUrl.isBlank() || channel.streamUrl.isBlank())) {
                holder.programsContainer.removeAllViews()
                holder.programsContainer.addView(
                    createProgramCard(
                        title = "Yayın akışı bilgisi yok",
                        timeRange = "",
                        isCurrent = false,
                        widthDp = 240,
                        onFocus = {
                            txtFocusedChannel.text = cleanName
                            txtFocusedTime.text = ""
                            txtFocusedProgram.text = "Bu kanal için EPG bilgisi bulunamadı."
                        },
                        onClick = { openChannelPlayer(channel) }
                    )
                )
                return
            }

            rowJobs[position] = CoroutineScope(Dispatchers.IO).launch {
                val programs = XtreamApiClient().getPanelEpgForChannel(
                    context = this@EpgGuideActivity,
                    playlistId = targetPlIdForEpg,
                    playlistUrl = playlistUrl,
                    channelTitle = channel.title,
                    streamUrl = channel.streamUrl,
                    timeShiftHours = NotificationCenterManager.getPanelTimeShift(this@EpgGuideActivity, targetPlIdForEpg),
                    fullWithArchive = true
                )
                withContext(Dispatchers.Main) {
                    if (holder.bindingAdapterPosition != position) return@withContext
                    holder.programsContainer.removeAllViews()

                    if (programs.isEmpty()) {
                        holder.programsContainer.addView(
                            createProgramCard(
                                title = "Yayın akışı bulunamadı",
                                timeRange = "",
                                isCurrent = false,
                                widthDp = 240,
                                onFocus = {
                                    txtFocusedChannel.text = cleanName
                                    txtFocusedTime.text = ""
                                    txtFocusedProgram.text = "Bu kanal için yayın akışı bilgisi bulunamadı."
                                },
                                onClick = { openChannelPlayer(channel) }
                            )
                        )
                    } else {
                        val nowSec = System.currentTimeMillis() / 1000L
                        var currentCardView: View? = null
                        val timelineHours = epgPrefs.getInt("epg_timeline_hours", 3).coerceIn(2, 4)
                        val showArchiveBadge = epgPrefs.getBoolean("epg_show_archive_badge", true)
                        val progBarStyle = epgPrefs.getInt("epg_progress_bar_style", 0)
                        val baseCardWidthDp = when (timelineHours) {
                            2 -> 300
                            4 -> 175
                            else -> 225
                        }
                        val liveCardWidthDp = when (timelineHours) {
                            2 -> 340
                            4 -> 205
                            else -> 260
                        }

                        programs.forEach { prog ->
                            val isNow = prog.startTimestampSec in 1L..nowSec &&
                                    (prog.stopTimestampSec == 0L || nowSec < prog.stopTimestampSec)
                            val isPast = !isNow && prog.stopTimestampSec > 0L && prog.stopTimestampSec <= nowSec
                            val isUpcoming = !isNow && prog.startTimestampSec > nowSec

                            val range = if (prog.startTime.isNotEmpty() && prog.endTime.isNotEmpty()) {
                                "${prog.startTime} - ${prog.endTime}"
                            } else prog.startTime

                            val prefix = when {
                                isNow -> "▶ "
                                isPast && prog.hasArchive -> if (showArchiveBadge) "⏪ " else ""
                                isPast -> "🕘 "
                                isUpcoming -> "⏰ "
                                else -> ""
                            }

                            val progressPercent = if (isNow && prog.startTimestampSec > 0L && prog.stopTimestampSec > prog.startTimestampSec) {
                                (((nowSec - prog.startTimestampSec).toFloat() / (prog.stopTimestampSec - prog.startTimestampSec).toFloat()) * 100f)
                                    .toInt().coerceIn(0, 100)
                            } else -1

                            val card = createProgramCard(
                                title = "$prefix${prog.title}",
                                timeRange = range,
                                isCurrent = isNow,
                                widthDp = if (isNow) liveCardWidthDp else baseCardWidthDp,
                                progressPercent = progressPercent,
                                progressBarStyle = progBarStyle,
                                onFocus = {
                                    txtFocusedChannel.text = cleanName
                                    txtFocusedTime.text = range
                                    txtFocusedProgram.text = when {
                                        isNow -> "${prog.title}  •  OK: Canlı İzle"
                                        isPast && prog.hasArchive -> "${prog.title}  •  OK: Geçmiş Yayını İzle (Arşiv Var)"
                                        isPast -> "${prog.title}  •  (Arşiv Desteklenmiyor)"
                                        isUpcoming -> "${prog.title}  •  OK: Hatırlatıcı Kur / İptal"
                                        else -> prog.title
                                    }
                                },
                                onClick = { onProgramCardSelected(channel, prog, isNow) }
                            )
                            if (isNow && currentCardView == null) {
                                currentCardView = card
                            }
                            holder.programsContainer.addView(card)
                        }

                        // Satırı otomatik olarak şu anki (Canlı) programa kaydır; sola gidince geçmiş programlar görünür
                        currentCardView?.let { liveView ->
                            holder.hScroll.post {
                                holder.hScroll.scrollTo((liveView.left - dp(8)).coerceAtLeast(0), 0)
                            }
                        }
                    }
                }
            }
        }

        private fun createProgramCard(
            title: String,
            timeRange: String,
            isCurrent: Boolean,
            widthDp: Int,
            progressPercent: Int = -1,
            progressBarStyle: Int = 0,
            onFocus: () -> Unit,
            onClick: () -> Unit
        ): LinearLayout {
            val card = LinearLayout(this@EpgGuideActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(dp(widthDp), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    marginEnd = dp(6)
                }
            }

            val isLightCard = WallpaperThemeManager.isLightThemeActive(this@EpgGuideActivity)
            val cardPrimary = WallpaperThemeManager.getPrimaryTextColor(this@EpgGuideActivity)
            val cardSecondary = WallpaperThemeManager.getSecondaryTextColor(this@EpgGuideActivity)
            val cardMuted = WallpaperThemeManager.getMutedTextColor(this@EpgGuideActivity)
            val liveSurf = if (isLightCard) Color.parseColor("#E0F2FE") else Color.parseColor("#1D2538")
            val subSurf = if (isLightCard) Color.parseColor("#F1F5F9") else Color.parseColor("#131622")

            val tvTime = TextView(this@EpgGuideActivity).apply {
                text = timeRange
                textSize = 11f
                setTextColor(if (isCurrent) (if (isLightCard) Color.parseColor("#0369A1") else focusColor) else cardMuted)
                maxLines = 1
                visibility = if (timeRange.isBlank()) View.GONE else View.VISIBLE
            }

            val tvTitle = TextView(this@EpgGuideActivity).apply {
                text = title
                textSize = 13f
                setTextColor(if (isCurrent) cardPrimary else cardSecondary)
                setTypeface(null, if (isCurrent) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            card.addView(tvTime)
            card.addView(tvTitle)

            if (isCurrent && progressPercent >= 0 && progressBarStyle != 2) {
                val progBar = ProgressBar(this@EpgGuideActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(if (progressBarStyle == 1) 7 else 3)
                    ).apply { topMargin = dp(4) }
                    max = 100
                    progress = progressPercent
                    progressTintList = ColorStateList.valueOf(focusColor)
                    progressBackgroundTintList = ColorStateList.valueOf(if (isLightCard) Color.parseColor("#260F172A") else Color.parseColor("#33FFFFFF"))
                }
                card.addView(progBar)
            }

            fun styleCard(focused: Boolean) {
                val baseBg = if (isCurrent) liveSurf else subSurf
                card.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(if (focused) Color.argb(120, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)) else baseBg)
                    setStroke(
                        if (focused) dp(2) else dp(1),
                        if (focused) focusColor else if (isCurrent) Color.argb(110, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor)) else (if (isLightCard) Color.parseColor("#260F172A") else Color.parseColor("#24293B"))
                    )
                }
            }

            styleCard(false)
            card.setOnFocusChangeListener { _, hasFocus ->
                styleCard(hasFocus)
                if (hasFocus) onFocus()
            }
            card.setOnClickListener { onClick() }
            card.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick()
                    true
                } else false
            }

            return card
        }

        override fun onViewRecycled(holder: RowViewHolder) {
            super.onViewRecycled(holder)
            rowJobs[holder.bindingAdapterPosition]?.cancel()
        }

        override fun getItemCount(): Int = channels.size
    }
}