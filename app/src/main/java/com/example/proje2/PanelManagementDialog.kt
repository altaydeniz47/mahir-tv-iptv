package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class PanelManagementDialog(
    context: Context,
    private val onPlaylistChanged: () -> Unit
) : Dialog(context) {

    private lateinit var dbHelper: DatabaseHelper
    private var recyclerView: RecyclerView? = null
    private val playlistList = mutableListOf<Playlist>()
    private var adapter: PlaylistDialogAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.dialog_playlists)

        try {
            dbHelper = DatabaseHelper.getInstance(context)

            recyclerView = findViewById(R.id.recyclerDialogPlaylists)
            recyclerView?.apply {
                layoutManager = LinearLayoutManager(context)
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                isFocusable = true
            }

            val btnAddPlaylist = findViewById<Button>(R.id.btnAddPlaylistDialog)
            val btnClose = findViewById<Button>(R.id.btnCloseDialog)

            btnAddPlaylist?.isFocusable = true
            btnClose?.isFocusable = true

            btnClose?.setOnClickListener {
                dismiss()
            }

            btnAddPlaylist?.setOnClickListener {
                showAddInputDialog()
            }

            loadPlaylists()

            // 🌟 SİHİRLİ DOKUNUŞ: Dialog penceresini TV kumandasına tam uyumlu yaptık!
            this.makeDialogTvFriendly()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun loadPlaylists() {
        try {
            playlistList.clear()
            playlistList.addAll(dbHelper.getAllPlaylists())
            adapter = PlaylistDialogAdapter(playlistList) { clickedPlaylist ->
                Toast.makeText(context, "Seçilen: ${clickedPlaylist.name}", Toast.LENGTH_SHORT).show()
                onPlaylistChanged()
                dismiss()
            }
            recyclerView?.adapter = adapter
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun showAddInputDialog() {
        val builder = AlertDialog.Builder(context)
        builder.setTitle("Yeni Panel Ekle")

        val layout = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(50, 40, 50, 10)
        }

        val edtName = EditText(context).apply {
            hint = "Panel Adı"
            isFocusable = true
        }
        val edtUrl = EditText(context).apply {
            hint = "M3U / Xtream Adresi"
            isFocusable = true
        }

        layout.addView(edtName)
        layout.addView(edtUrl)
        builder.setView(layout)

        builder.setPositiveButton("Kaydet") { dialog, _ ->
            val name = edtName.text.toString().trim()
            val url = edtUrl.text.toString().trim()

            if (name.isNotEmpty() && url.isNotEmpty()) {
                val playlist = Playlist(
                    name = name,
                    type = "M3U",
                    urlOrPath = url,
                    isActive = 1
                )
                try {
                    dbHelper.insertPlaylist(playlist)
                    Toast.makeText(context, "Panel Başarıyla Eklendi!", Toast.LENGTH_SHORT).show()
                    loadPlaylists()
                    onPlaylistChanged()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                dialog.dismiss()
            } else {
                Toast.makeText(context, "Lütfen tüm alanları doldurun", Toast.LENGTH_SHORT).show()
            }
        }

        builder.setNegativeButton("İptal") { dialog, _ ->
            dialog.cancel()
        }

        // 🌟 SİHİRLİ DOKUNUŞ: Eklerken çıkan uyarı penceresi TV'ye uyumlu!
        val dialog = builder.create()
        dialog.makeAlertTvFriendly()
        dialog.show()
    }
}