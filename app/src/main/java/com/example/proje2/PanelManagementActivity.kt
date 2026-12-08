package com.example.proje2

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class PanelManagementActivity : AppCompatActivity() {

    private lateinit var recyclerPanels: RecyclerView
    private lateinit var playlistAdapter: PlaylistAdapter
    private var playlistList = mutableListOf<Playlist>()
    private lateinit var dbHelper: DatabaseHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_panel_management)

        dbHelper = DatabaseHelper.getInstance(this)
        recyclerPanels = findViewById(R.id.recyclerPanels)

        recyclerPanels.layoutManager = LinearLayoutManager(this)

        loadPlaylists()
    }

    fun loadPlaylists() {
        playlistList.clear()
        playlistList.addAll(dbHelper.getAllPlaylists())

        playlistAdapter = PlaylistAdapter(
            playlists = playlistList,
            onClick = { playlist ->
                // Panele tıklandığında doğrudan düzenleme (EditPlaylistDialog) penceresi açılır
                val editDialog = EditPlaylistDialog(this, playlist) {
                    loadPlaylists() // İşlem bitince listeyi otomatik yeniler
                }
                editDialog.show()
            }
        )

        recyclerPanels.adapter = playlistAdapter
    }
}