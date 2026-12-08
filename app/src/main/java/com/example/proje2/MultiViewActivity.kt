package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MultiViewActivity : BaseActivity() {

    private data class ScreenSlot(
        val index: Int,
        val container: FrameLayout,
        val playerView: PlayerView,
        val txtLabel: TextView,
        val txtEmptyHint: TextView,
        var player: ExoPlayer? = null,
        var channelTitle: String = "",
        var streamUrl: String = ""
    )

    private val slots = mutableListOf<ScreenSlot>()
    private var activeAudioIndex: Int = 0
    private var focusColor: Int = Color.parseColor("#00E5FF")
    private var allLiveChannels: List<Channel> = emptyList()
    private var playlistId: Long = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val prefs = getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        focusColor = try { Color.parseColor(focusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        // 0 -> 2 Ekran, 1 -> 3 Ekran, 2 -> 4 Ekran (Varsayılan)
        val layoutMode = prefs.getInt("multiview_layout_mode", 2)
        playlistId = intent.getLongExtra("PLAYLIST_ID", -1L)
        val initialUrl = intent.getStringExtra("INITIAL_URL") ?: ""
        val initialTitle = intent.getStringExtra("INITIAL_TITLE") ?: ""

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        buildGridLayout(root, layoutMode)
        setContentView(root)

        loadLiveChannels()

        if (initialUrl.isNotEmpty() && slots.isNotEmpty()) {
            assignChannelToSlot(0, initialTitle.ifBlank { "Kanal 1" }, initialUrl)
        }

        slots.firstOrNull()?.container?.post {
            slots.first().container.requestFocus()
            setActiveAudioSlot(0)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun buildGridLayout(root: LinearLayout, layoutMode: Int) {
        when (layoutMode) {
            0 -> {
                // 2 Ekran (Yan Yana)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                row.addView(createSlotView(0), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) })
                row.addView(createSlotView(1), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                root.addView(row)
            }
            1 -> {
                // 3 Ekran (Sol 1 Büyük + Sağ 2 Alt Alta)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                row.addView(createSlotView(0), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.35f).apply { marginEnd = dp(4) })

                val rightCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                }
                rightCol.addView(createSlotView(1), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(4) })
                rightCol.addView(createSlotView(2), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

                row.addView(rightCol)
                root.addView(row)
            }
            else -> {
                // 4 Ekran (2x2)
                val topRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(4) }
                }
                topRow.addView(createSlotView(0), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) })
                topRow.addView(createSlotView(1), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

                val bottomRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                }
                bottomRow.addView(createSlotView(2), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) })
                bottomRow.addView(createSlotView(3), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

                root.addView(topRow)
                root.addView(bottomRow)
            }
        }
    }

    private fun createSlotView(index: Int): FrameLayout {
        val container = FrameLayout(this).apply {
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = buildSlotBorder(false)
        }

        val playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            useController = false
            setBackgroundColor(Color.parseColor("#0D0F18"))
            setShutterBackgroundColor(Color.parseColor("#0D0F18"))
        }

        val txtEmptyHint = TextView(this).apply {
            text = "+ Kanal Seç (Ekran ${index + 1})"
            textSize = 14f
            setTextColor(Color.parseColor("#9BA4B5"))
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }

        val txtLabel = TextView(this).apply {
            text = "Ekran ${index + 1}"
            textSize = 12f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#B3000000"))
            }
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                setMargins(dp(8), dp(8), dp(8), dp(8))
            }
        }

        container.addView(playerView)
        container.addView(txtEmptyHint)
        container.addView(txtLabel)

        val slot = ScreenSlot(index, container, playerView, txtLabel, txtEmptyHint)
        slots.add(slot)

        container.setOnFocusChangeListener { _, hasFocus ->
            container.background = buildSlotBorder(hasFocus)
            if (hasFocus) {
                setActiveAudioSlot(index)
            }
        }

        val openPicker = {
            setActiveAudioSlot(index)
            showChannelPickerDialog(index)
        }

        container.setOnClickListener { openPicker() }
        container.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                openPicker()
                true
            } else false
        }

        return container
    }

    private fun buildSlotBorder(isFocused: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(Color.parseColor("#0D0F18"))
            if (isFocused) {
                setStroke(dp(3), focusColor)
            } else {
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
        }
    }

    private fun setActiveAudioSlot(activeIndex: Int) {
        activeAudioIndex = activeIndex
        slots.forEach { slot ->
            val isSoundOn = (slot.index == activeIndex)
            slot.player?.volume = if (isSoundOn) 1f else 0f
            val soundIcon = if (isSoundOn) "🔊" else "🔇"
            val title = slot.channelTitle.ifBlank { "Ekran ${slot.index + 1}" }
            slot.txtLabel.text = "$soundIcon $title"
        }
    }

    private fun assignChannelToSlot(slotIndex: Int, title: String, streamUrl: String) {
        val slot = slots.getOrNull(slotIndex) ?: return
        val cleanTitle = TitleCleaner.clean(this, title)
        slot.channelTitle = cleanTitle
        slot.streamUrl = streamUrl
        slot.txtEmptyHint.visibility = View.GONE

        if (slot.player == null) {
            slot.player = ExoPlayer.Builder(this).build().also { exo ->
                slot.playerView.player = exo
            }
        }

        slot.player?.let { exo ->
            exo.stop()
            exo.setMediaItem(MediaItem.fromUri(Uri.parse(streamUrl)))
            exo.prepare()
            exo.playWhenReady = true
            exo.volume = if (slotIndex == activeAudioIndex) 1f else 0f
        }

        setActiveAudioSlot(activeAudioIndex)
    }

    private fun loadLiveChannels() {
        CoroutineScope(Dispatchers.IO).launch {
            val dbHelper = DatabaseHelper.getInstance(this@MultiViewActivity)
            val targetPlId = if (playlistId > 0L) {
                playlistId
            } else {
                dbHelper.getAllPlaylists().firstOrNull()?.id ?: -1L
            }
            if (targetPlId > 0L) {
                val channels = dbHelper.getFilteredChannelsByType(this@MultiViewActivity, targetPlId, ContentType.LIVE)
                withContext(Dispatchers.Main) {
                    allLiveChannels = channels
                }
            }
        }
    }

    private fun showChannelPickerDialog(slotIndex: Int) {
        if (allLiveChannels.isEmpty()) {
            Toast.makeText(this, "Canlı kanal listesi yükleniyor...", Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#F511131E"))
                setStroke(dp(2), focusColor)
            }
        }

        container.addView(TextView(this).apply {
            text = "📺 Ekran ${slotIndex + 1} İçin Kanal Seç"
            textSize = 17f
            setTextColor(focusColor)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        })

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.62).toInt()
            )
        }
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        allLiveChannels.take(150).forEach { ch ->
            val btn = TextView(this).apply {
                text = TitleCleaner.clean(this@MultiViewActivity, ch.title)
                textSize = 14f
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            ThemeHelper.setupFocusableButton(btn, this) {
                assignChannelToSlot(slotIndex, ch.title, ch.streamUrl)
                dialog.dismiss()
                slots.getOrNull(slotIndex)?.container?.requestFocus()
            }
            listContainer.addView(btn)
        }

        scrollView.addView(listContainer)
        container.addView(scrollView)

        dialog.setContentView(container)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.55).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    override fun onPause() {
        super.onPause()
        slots.forEach { it.player?.pause() }
    }

    override fun onResume() {
        super.onResume()
        slots.forEach { if (it.streamUrl.isNotEmpty()) it.player?.play() }
    }

    override fun onDestroy() {
        super.onDestroy()
        slots.forEach {
            it.player?.release()
            it.player = null
        }
    }
}