package com.example.proje2

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditPlaylistDialog(
    context: Context,
    private val playlist: Playlist,
    private val onUpdated: () -> Unit
) : Dialog(context) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.dialog_edit_playlist)

        window?.setBackgroundDrawableResource(android.R.color.transparent)

        val edtName = findViewById<EditText>(R.id.edtEditPanelName)
        val edtUrl = findViewById<EditText>(R.id.edtEditPanelUrl)
        val edtEpg = findViewById<EditText>(R.id.edtEditEpgUrl)
        val btnRefresh = findViewById<Button>(R.id.btnRefreshChannels)
        val btnCategories = findViewById<Button>(R.id.btnManageCategories)
        val btnSave = findViewById<Button>(R.id.btnSaveEdit)
        val btnCancel = findViewById<Button>(R.id.btnCancelEdit)

        // Mevcut bilgileri kutucuklara doldur
        edtName.setText(playlist.name)
        edtUrl.setText(playlist.urlOrPath)

        // 1. Kanalları Sunucudan Yeniden Senkronize Etme / Güncelleme
        btnRefresh.setOnClickListener {
            Toast.makeText(context, "Kanallar sunucudan yeniden indiriliyor...", Toast.LENGTH_SHORT).show()
            val url = edtUrl.text.toString().trim()
            if (url.isNotEmpty()) {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val channels = M3uParser.parseFromUrl(url) { _, _, _, _ -> }

                        if (channels.isNotEmpty()) {
                            val dbHelper = DatabaseHelper.getInstance(context)
                            val channelsWithPlaylistId = channels.map { channel ->
                                channel.copy(playlistId = playlist.id)
                            }
                            dbHelper.insertChannels(channelsWithPlaylistId)

                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, "Kanallar başarıyla güncellendi!", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, "Liste boş döndü!", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Güncelleme başarısız oldu!", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        // 2. Kategorileri Gizleme / Yönetme Kısayolu
        btnCategories.setOnClickListener {
            Toast.makeText(context, "Kategori yönetimi yakında aktifleşecek", Toast.LENGTH_SHORT).show()
        }

        // 3. Kaydet / Güncelle Butonu
        btnSave.setOnClickListener {
            val newName = edtName.text.toString().trim()
            val newUrl = edtUrl.text.toString().trim()

            if (newName.isNotEmpty() && newUrl.isNotEmpty()) {
                val updatedPlaylist = Playlist(
                    id = playlist.id,
                    name = newName,
                    type = playlist.type,
                    urlOrPath = newUrl,
                    isActive = playlist.isActive
                )

                try {
                    val dbHelper = DatabaseHelper.getInstance(context)
                    dbHelper.updatePlaylist(updatedPlaylist)
                    Toast.makeText(context, "Panel bilgileri güncellendi!", Toast.LENGTH_SHORT).show()
                    onUpdated()
                    dismiss()
                } catch (e: Exception) {
                    e.printStackTrace()
                    Toast.makeText(context, "Güncelleme sırasında hata oluştu", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(context, "Lütfen zorunlu alanları doldurun", Toast.LENGTH_SHORT).show()
            }
        }

        btnCancel.setOnClickListener {
            dismiss()
        }
    }
}