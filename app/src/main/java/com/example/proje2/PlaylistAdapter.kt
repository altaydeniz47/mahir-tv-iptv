package com.example.proje2

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PlaylistAdapter(
    private val playlists: MutableList<Playlist>,
    private val onClick: (Playlist) -> Unit
) : RecyclerView.Adapter<PlaylistAdapter.PlaylistViewHolder>() {

    class PlaylistViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val txtName: TextView = itemView.findViewById(R.id.txtPlaylistName)
        val txtUrl: TextView = itemView.findViewById(R.id.txtPlaylistUrl)
        val txtStatus: TextView = itemView.findViewById(R.id.txtPlaylistStatus)
        val txtExp: TextView = itemView.findViewById(R.id.txtPlaylistExp)
        val txtLastUpdated: TextView? = itemView.findViewById(R.id.txtPlaylistLastUpdated)
        val txtEpgLastUpdated: TextView? = itemView.findViewById(R.id.txtPlaylistEpgLastUpdated)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlaylistViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_playlist, parent, false)
        return PlaylistViewHolder(view)
    }

    // 🌟 OYNATMA LİSTELERİ İÇİN IŞILTILI (NEON) CAM EFEKTİ
    private fun applyFocusStyle(view: View, txtName: TextView, txtUrl: TextView, isHighlighted: Boolean) {
        val prefs = view.context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val isLight = WallpaperThemeManager.isLightThemeActive(view.context)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        if (isHighlighted) {
            val startColor = Color.argb(if (isLight) 110 else 120, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
            val endColor = Color.argb(if (isLight) 35 else 15, Color.red(focusColor), Color.green(focusColor), Color.blue(focusColor))
            val bgShape = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(startColor, endColor)).apply {
                cornerRadius = 16f
                setStroke(3, focusColor)
            }
            view.background = bgShape
            txtName.setTextColor(if (isLight) Color.parseColor("#0B1120") else Color.WHITE)
            txtName.setShadowLayer(if (isLight) 0f else 4f, 0f, 0f, Color.BLACK)
            txtUrl.setTextColor(if (isLight) Color.parseColor("#1E293B") else Color.parseColor("#EAEAEA"))
        } else {
            val bgShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(if (isLight) Color.parseColor("#EBF1F7") else Color.parseColor("#1E1E2F"))
                setStroke(if (isLight) 2 else 0, if (isLight) Color.parseColor("#330F172A") else Color.TRANSPARENT)
            }
            view.background = bgShape
            txtName.setTextColor(if (isLight) Color.parseColor("#0F172A") else Color.WHITE)
            txtName.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            txtUrl.setTextColor(if (isLight) Color.parseColor("#475569") else Color.LTGRAY)
        }
    }

    override fun onBindViewHolder(holder: PlaylistViewHolder, position: Int) {
        val playlist = playlists[position]

        val prefs = holder.itemView.context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val alias = prefs.getString("panel_alias_${playlist.id}", playlist.name) ?: playlist.name
        holder.txtName.text = alias
        holder.txtUrl.text = playlist.urlOrPath.substringBefore("?")

        val lastUpdatedMs = prefs.getLong("panel_last_updated_${playlist.id}", 0L)
        if (lastUpdatedMs > 0L) {
            val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("tr", "TR"))
            holder.txtLastUpdated?.text = "🔄 Güncelleme: ${fmt.format(Date(lastUpdatedMs))}"
            holder.txtLastUpdated?.setTextColor(Color.parseColor("#80DEEA"))
        } else {
            holder.txtLastUpdated?.text = "🔄 Güncelleme: Henüz yapılmadı"
            holder.txtLastUpdated?.setTextColor(Color.parseColor("#90A4AE"))
        }

        val epgLastUpdatedMs = prefs.getLong("panel_epg_last_updated_${playlist.id}", 0L)
        if (epgLastUpdatedMs > 0L) {
            val fmtEpg = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("tr", "TR"))
            holder.txtEpgLastUpdated?.text = "📅 EPG Güncelleme: ${fmtEpg.format(Date(epgLastUpdatedMs))}"
            holder.txtEpgLastUpdated?.setTextColor(Color.parseColor("#A5D6A7"))
        } else {
            holder.txtEpgLastUpdated?.text = "📅 EPG Güncelleme: Henüz yapılmadı"
            holder.txtEpgLastUpdated?.setTextColor(Color.parseColor("#90A4AE"))
        }

        holder.itemView.tag = playlist.id
        if (playlist.accountStatus.isNotEmpty()) {
            updateUI(holder, playlist.accountStatus, playlist.expDate, null)
        } else {
            holder.txtStatus.text = "● Sorgulanıyor..."
            holder.txtStatus.setTextColor(Color.parseColor("#FF9800"))

            val bgShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(Color.parseColor("#20FF9800"))
            }
            holder.txtStatus.background = bgShape
            holder.txtExp.text = ""
        }

        // Xtream panellerde anlık aktif bağlantı sayısını (active_cons / max_connections) canlı sorgula
        val isStalker = playlist.urlOrPath.trim().startsWith("stalker://", ignoreCase = true) ||
                playlist.type.equals("STALKER", ignoreCase = true)
        if (!isStalker) {
            CoroutineScope(Dispatchers.IO).launch {
                val accInfo = XtreamApiClient().fetchAccountInfo(playlist.urlOrPath)
                if (accInfo != null) {
                    playlist.accountStatus = accInfo.status
                    playlist.expDate = accInfo.expDate
                    try {
                        DatabaseHelper.getInstance(holder.itemView.context).updatePlaylist(playlist)
                    } catch (_: Exception) {}
                    withContext(Dispatchers.Main) {
                        if (holder.itemView.tag == playlist.id) {
                            updateUI(holder, accInfo.status, accInfo.expDate, accInfo)
                        }
                    }
                } else if (playlist.accountStatus.isEmpty()) {
                    val info = XtreamHelper.fetchUserInfo(playlist.urlOrPath)
                    withContext(Dispatchers.Main) {
                        if (holder.itemView.tag != playlist.id) return@withContext
                        if (info != null) {
                            playlist.accountStatus = info.first
                            playlist.expDate = info.second
                            DatabaseHelper.getInstance(holder.itemView.context).updatePlaylist(playlist)
                            updateUI(holder, playlist.accountStatus, playlist.expDate, null)
                        } else {
                            playlist.accountStatus = "Bilinmiyor"
                            playlist.expDate = "Yerel veya M3U"
                            updateUI(holder, playlist.accountStatus, playlist.expDate, null)
                        }
                    }
                }
            }
        }

        holder.itemView.isFocusable = true
        holder.itemView.isFocusableInTouchMode = false
        holder.itemView.isClickable = true

        applyFocusStyle(holder.itemView, holder.txtName, holder.txtUrl, false)

        holder.itemView.setOnFocusChangeListener { v, hasFocus ->
            applyFocusStyle(v, holder.txtName, holder.txtUrl, hasFocus)
        }

        holder.itemView.setOnTouchListener { v, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> applyFocusStyle(v, holder.txtName, holder.txtUrl, true)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> applyFocusStyle(v, holder.txtName, holder.txtUrl, v.hasFocus())
            }
            false
        }

        if (WallpaperThemeManager.isLightThemeActive(holder.itemView.context)) {
            holder.txtExp.setTextColor(Color.parseColor("#334155"))
            holder.txtLastUpdated?.setTextColor(Color.parseColor("#047857"))
            holder.txtEpgLastUpdated?.setTextColor(Color.parseColor("#0369A1"))
        }

        holder.itemView.setOnClickListener { onClick(playlist) }
        holder.itemView.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                onClick(playlist)
                true
            } else false
        }
    }

    private fun updateUI(holder: PlaylistViewHolder, status: String, expDate: String, accInfo: XtreamAccountInfo? = null) {
        val bgShape = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f }
        if (accInfo != null && accInfo.activeCons > 1) {
            holder.txtStatus.text = "⚠️ ${accInfo.activeCons}/${accInfo.maxConnections} Cihaz Aktif!"
            holder.txtStatus.setTextColor(Color.parseColor("#FF5252"))
            bgShape.setColor(Color.parseColor("#33FF5252"))
        } else if (status.equals("Active", true)) {
            holder.txtStatus.text = if (accInfo != null) "● Aktif (${accInfo.activeCons}/${accInfo.maxConnections})" else "● Aktif"
            holder.txtStatus.setTextColor(Color.parseColor("#4CAF50"))
            bgShape.setColor(Color.parseColor("#204CAF50"))
        } else if (status.equals("Bilinmiyor", true)) {
            holder.txtStatus.text = "● Durum Bilinmiyor"
            holder.txtStatus.setTextColor(Color.parseColor("#AAAAAA"))
            bgShape.setColor(Color.parseColor("#20AAAAAA"))
        } else {
            holder.txtStatus.text = "● Pasif / Süresi Doldu"
            holder.txtStatus.setTextColor(Color.parseColor("#FF5252"))
            bgShape.setColor(Color.parseColor("#20FF5252"))
        }
        holder.txtStatus.background = bgShape

        val expPart = if (expDate.isNotEmpty()) "Son: $expDate" else ""
        val connPart = if (accInfo != null) {
            if (accInfo.activeCons > 1) "⚠️ Başka cihaz izliyor (${accInfo.activeCons}/${accInfo.maxConnections})"
            else "👥 Aktif: ${accInfo.activeCons}/${accInfo.maxConnections}"
        } else ""
        holder.txtExp.text = listOf(expPart, connPart).filter { it.isNotEmpty() }.joinToString("  •  ")
        if (accInfo != null && accInfo.activeCons > 1) {
            holder.txtExp.setTextColor(Color.parseColor("#FF8A65"))
        } else if (WallpaperThemeManager.isLightThemeActive(holder.itemView.context)) {
            holder.txtExp.setTextColor(Color.parseColor("#334155"))
        } else {
            holder.txtExp.setTextColor(Color.parseColor("#B0BEC5"))
        }
    }
    override fun getItemCount() = playlists.size
}