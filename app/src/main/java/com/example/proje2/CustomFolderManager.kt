package com.example.proje2

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class CustomFolderEntry(
    val playlistId: Long,
    val title: String,
    val streamUrl: String,
    val groupTitle: String,
    val logoUrl: String,
    val contentType: String,
    val panelName: String
)

data class CustomFolder(
    val name: String,
    val items: MutableList<CustomFolderEntry>
)

object CustomFolderManager {

    private const val PREF_KEY_FOLDERS = "custom_folders_json_v1"

    fun getFolders(context: Context): MutableList<CustomFolder> {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString(PREF_KEY_FOLDERS, "") ?: ""
        if (raw.isBlank()) return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val result = mutableListOf<CustomFolder>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                if (name.isEmpty()) continue
                val itemsArr = obj.optJSONArray("items") ?: JSONArray()
                val items = mutableListOf<CustomFolderEntry>()
                for (j in 0 until itemsArr.length()) {
                    val itemObj = itemsArr.optJSONObject(j) ?: continue
                    val streamUrl = itemObj.optString("streamUrl", "").trim()
                    if (streamUrl.isEmpty()) continue
                    items.add(
                        CustomFolderEntry(
                            playlistId = itemObj.optLong("playlistId", -1L),
                            title = itemObj.optString("title", "Kanal"),
                            streamUrl = streamUrl,
                            groupTitle = itemObj.optString("groupTitle", "Özel Klasör"),
                            logoUrl = itemObj.optString("logoUrl", ""),
                            contentType = itemObj.optString("contentType", "LIVE"),
                            panelName = itemObj.optString("panelName", "")
                        )
                    )
                }
                result.add(CustomFolder(name, items))
            }
            result
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun saveFolders(context: Context, folders: List<CustomFolder>) {
        val arr = JSONArray()
        folders.forEach { folder ->
            val obj = JSONObject()
            obj.put("name", folder.name)
            val itemsArr = JSONArray()
            folder.items.forEach { entry ->
                itemsArr.put(JSONObject().apply {
                    put("playlistId", entry.playlistId)
                    put("title", entry.title)
                    put("streamUrl", entry.streamUrl)
                    put("groupTitle", entry.groupTitle)
                    put("logoUrl", entry.logoUrl)
                    put("contentType", entry.contentType)
                    put("panelName", entry.panelName)
                })
            }
            obj.put("items", itemsArr)
            arr.put(obj)
        }
        context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_KEY_FOLDERS, arr.toString())
            .apply()
    }

    fun createFolder(context: Context, rawName: String): Boolean {
        val name = rawName.trim()
        if (name.isEmpty()) return false
        val folders = getFolders(context)
        if (folders.any { it.name.equals(name, ignoreCase = true) }) return false
        folders.add(CustomFolder(name, mutableListOf()))
        saveFolders(context, folders)
        return true
    }

    fun deleteFolder(context: Context, folderName: String) {
        val folders = getFolders(context)
        folders.removeAll { it.name.equals(folderName, ignoreCase = true) }
        saveFolders(context, folders)
    }

    fun isChannelInFolder(context: Context, folderName: String, streamUrl: String): Boolean {
        val folders = getFolders(context)
        val folder = folders.firstOrNull { it.name.equals(folderName, ignoreCase = true) } ?: return false
        return folder.items.any { it.streamUrl == streamUrl }
    }

    fun toggleChannelInFolder(context: Context, folderName: String, channel: Channel, panelName: String): Boolean {
        val folders = getFolders(context)
        val folder = folders.firstOrNull { it.name.equals(folderName, ignoreCase = true) } ?: return false
        val existingIdx = folder.items.indexOfFirst { it.streamUrl == channel.streamUrl }
        return if (existingIdx >= 0) {
            folder.items.removeAt(existingIdx)
            saveFolders(context, folders)
            false
        } else {
            folder.items.add(
                CustomFolderEntry(
                    playlistId = channel.playlistId,
                    title = channel.title,
                    streamUrl = channel.streamUrl,
                    groupTitle = channel.groupTitle ?: folderName,
                    logoUrl = channel.logo?.takeIf { it.isNotBlank() } ?: channel.logoUrl ?: "",
                    contentType = channel.contentType.name,
                    panelName = panelName
                )
            )
            saveFolders(context, folders)
            true
        }
    }

    fun removeEntryFromFolder(context: Context, folderName: String, streamUrl: String) {
        val folders = getFolders(context)
        val folder = folders.firstOrNull { it.name.equals(folderName, ignoreCase = true) } ?: return
        folder.items.removeAll { it.streamUrl == streamUrl }
        saveFolders(context, folders)
    }

    private fun entryToChannel(entry: CustomFolderEntry): Channel {
        val ct = try { ContentType.valueOf(entry.contentType) } catch (_: Exception) { ContentType.LIVE }
        return Channel(
            id = 0L,
            playlistId = entry.playlistId,
            title = entry.title,
            streamUrl = entry.streamUrl,
            groupTitle = entry.groupTitle.ifBlank { "Özel Klasör" },
            logoUrl = entry.logoUrl.ifBlank { null },
            contentType = ct,
            isFavorite = true,
            logo = entry.logoUrl
        )
    }

    private fun applyDialogStyle(context: Context, container: LinearLayout) {
        val isLight = WallpaperThemeManager.isLightThemeActive(context)
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(context)
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val strokeW = when (prefs.getInt("focus_border_thickness", 1)) { 0 -> 2; 1 -> 4; 2 -> 7; else -> 4 }
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(if (isLight) Color.parseColor("#F7F8FAFC") else Color.parseColor("#F212121E"))
            setStroke(strokeW, focusColor)
        }
    }

    /**
     * Kanal menüsünden (uzun basma) seçilen kanalı özel klasöre ekleme / çıkarma penceresi
     */
    fun showAddToFolderDialog(context: Context, channel: Channel, panelNameFallback: String = "") {
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(context)
        val isLight = WallpaperThemeManager.isLightThemeActive(context)
        val subTxtColor = if (isLight) Color.parseColor("#334155") else Color.LTGRAY

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 36)
            clipChildren = false
            clipToPadding = false
        }
        applyDialogStyle(context, container)

        container.addView(TextView(context).apply {
            text = "📁 Özel Klasöre Ekle / Çıkar"
            setTextColor(focusColor)
            textSize = 18.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 6)
        })

        container.addView(TextView(context).apply {
            text = TitleCleaner.clean(context, channel.title)
            setTextColor(subTxtColor)
            textSize = 13.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, 16)
        })

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (context.resources.displayMetrics.heightPixels * 0.48).toInt()
            )
            clipChildren = true
            clipToPadding = true
        }
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 6, 12, 6)
            clipChildren = false
            clipToPadding = false
        }
        scrollView.addView(listContainer)
        container.addView(scrollView)

        val dialog = AlertDialog.Builder(context).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        var resolvedPanelName = panelNameFallback
        if (resolvedPanelName.isBlank() && channel.playlistId > 0L) {
            val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
            resolvedPanelName = prefs.getString("panel_alias_${channel.playlistId}", "") ?: ""
            if (resolvedPanelName.isBlank()) {
                resolvedPanelName = try {
                    DatabaseHelper.getInstance(context).getAllPlaylists()
                        .firstOrNull { it.id == channel.playlistId }?.name ?: "Panel"
                } catch (_: Exception) { "Panel" }
            }
        }

        fun renderFolders() {
            listContainer.removeAllViews()
            val folders = getFolders(context)

            val btnNew = TextView(context).apply {
                text = "➕ Yeni Özel Klasör Oluştur"
                textSize = 15f
                setPadding(24, 20, 24, 20)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
            }
            ThemeHelper.setupFocusableButton(btnNew, context) {
                ThemeHelper.showThemedInputDialog(
                    context,
                    "📁 Yeni Özel Klasör",
                    "Örn: Sağlam 4K, Maçlarım, Ulusal..."
                ) { newName ->
                    if (newName.isNotBlank()) {
                        if (createFolder(context, newName)) {
                            toggleChannelInFolder(context, newName, channel, resolvedPanelName)
                            Toast.makeText(context, "✅ '$newName' oluşturuldu ve kanal eklendi", Toast.LENGTH_SHORT).show()
                            renderFolders()
                        } else {
                            Toast.makeText(context, "⚠️ Bu isimde bir klasör zaten var", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            listContainer.addView(btnNew)

            if (folders.isEmpty()) {
                listContainer.addView(TextView(context).apply {
                    text = "Henüz özel klasörünüz yok.\nYukarıdan yeni bir klasör oluşturup farklı panellerdeki çalışan kanallarınızı tek yerde toplayabilirsiniz."
                    setTextColor(subTxtColor)
                    textSize = 13.5f
                    setPadding(16, 14, 16, 14)
                })
            } else {
                folders.forEach { folder ->
                    val inside = folder.items.any { it.streamUrl == channel.streamUrl }
                    val rowBtn = TextView(context).apply {
                        text = "${if (inside) "✅" else "⬜"}  📁 ${folder.name}  (${folder.items.size} kanal)"
                        textSize = 15f
                        setPadding(24, 20, 24, 20)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 10 }
                    }
                    ThemeHelper.setupFocusableButton(rowBtn, context) {
                        val added = toggleChannelInFolder(context, folder.name, channel, resolvedPanelName)
                        Toast.makeText(
                            context,
                            if (added) "✅ '${folder.name}' klasörüne eklendi" else "🗑️ '${folder.name}' klasöründen çıkarıldı",
                            Toast.LENGTH_SHORT
                        ).show()
                        renderFolders()
                    }
                    listContainer.addView(rowBtn)
                }
            }
        }

        renderFolders()

        val btnClose = TextView(context).apply {
            text = "✔ Kapat"
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(24, 18, 24, 18)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
        }
        ThemeHelper.setupFocusableButton(btnClose, context) { dialog.dismiss() }
        container.addView(btnClose)

        dialog.show()
        dialog.window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.72).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    /**
     * Hem Ana Sayfa (DashboardActivity) hem de Canlı TV/VOD (MainActivity) için ortak
     * "Listem (Tüm Paneller) & Özel Klasörlerim" penceresi
     */
    fun showMyListAndFoldersDialog(
        context: Context,
        kidsActive: Boolean,
        activePlaylistId: Long,
        onOpenChannel: (Channel, Long) -> Unit
    ) {
        val prefs = context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColor = WallpaperThemeManager.getEffectiveFocusColor(context)
        val isLight = WallpaperThemeManager.isLightThemeActive(context)
        val subTxtColor = if (isLight) Color.parseColor("#334155") else Color.LTGRAY

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 34, 40, 34)
            clipChildren = false
            clipToPadding = false
        }
        applyDialogStyle(context, container)

        val txtTitle = TextView(context).apply {
            text = if (kidsActive) "🧸 Çocuk Listesi" else "⭐ Listem & Özel Klasörlerim"
            setTextColor(focusColor)
            textSize = 19.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 14)
        }
        container.addView(txtTitle)

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (context.resources.displayMetrics.heightPixels * 0.62).toInt()
            )
            clipChildren = true
            clipToPadding = true
        }
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 6, 12, 6)
            clipChildren = false
            clipToPadding = false
        }
        listContainer.addView(TextView(context).apply {
            text = "⏳ Tüm panellerdeki listeniz yükleniyor..."
            setTextColor(subTxtColor)
            textSize = 15f
            setPadding(16, 20, 16, 20)
        })
        scrollView.addView(listContainer)
        container.addView(scrollView)

        val dialog = AlertDialog.Builder(context).setView(container).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnClose = TextView(context).apply {
            text = "✔ Kapat"
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(24, 18, 24, 18)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
        }
        ThemeHelper.setupFocusableButton(btnClose, context) { dialog.dismiss() }
        container.addView(btnClose)

        dialog.show()
        dialog.window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.78).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        var loadedFavorites: List<Pair<Channel, String>> = emptyList()

        fun showFolderContents(folderName: String) {
            listContainer.removeAllViews()
            txtTitle.text = "📁 $folderName"

            val btnBack = TextView(context).apply {
                text = "⬅️ Geri Dön (Listem & Klasörler)"
                textSize = 14.5f
                setPadding(22, 18, 22, 18)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
            }
            ThemeHelper.setupFocusableButton(btnBack, context) {
                txtTitle.text = if (kidsActive) "🧸 Çocuk Listesi" else "⭐ Listem & Özel Klasörlerim"
                showMyListAndFoldersDialog(context, kidsActive, activePlaylistId, onOpenChannel)
                dialog.dismiss()
            }
            listContainer.addView(btnBack)

            val folder = getFolders(context).firstOrNull { it.name.equals(folderName, ignoreCase = true) }
            val entries = folder?.items.orEmpty()

            if (entries.isEmpty()) {
                listContainer.addView(TextView(context).apply {
                    text = "Bu klasörde henüz kanal yok.\nCanlı TV'de herhangi bir kanalın üzerine uzun basıp '📁 Özel Klasöre Ekle' seçeneğiyle ekleyebilirsiniz."
                    setTextColor(subTxtColor)
                    textSize = 14f
                    setPadding(16, 18, 16, 18)
                })
            } else {
                entries.forEach { entry ->
                    val typeIcon = when (entry.contentType) {
                        "MOVIE" -> "🎬"
                        "SERIES" -> "🍿"
                        else -> "📺"
                    }
                    val panelSuffix = if (entry.panelName.isNotBlank()) "  •  📡 ${entry.panelName}" else ""
                    val rowBtn = TextView(context).apply {
                        text = "$typeIcon  ${TitleCleaner.clean(context, entry.title)}$panelSuffix"
                        textSize = 14.5f
                        setPadding(22, 18, 22, 18)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 10 }
                    }
                    ThemeHelper.setupFocusableButton(rowBtn, context) {
                        dialog.dismiss()
                        onOpenChannel(entryToChannel(entry), entry.playlistId)
                    }
                    rowBtn.setOnLongClickListener {
                        ThemeHelper.showThemedConfirmDialog(
                            context,
                            "🗑️ Klasörden Çıkar",
                            "'${entry.title}' kanalını '$folderName' klasöründen çıkarmak istiyor musunuz?",
                            "Evet, Çıkar",
                            isDangerous = true
                        ) {
                            removeEntryFromFolder(context, folderName, entry.streamUrl)
                            Toast.makeText(context, "🗑️ Klasörden çıkarıldı", Toast.LENGTH_SHORT).show()
                            showFolderContents(folderName)
                        }
                        true
                    }
                    listContainer.addView(rowBtn)
                }
            }

            val btnDeleteFolder = TextView(context).apply {
                text = "🗑️ Bu Klasörü Sil"
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(22, 16, 22, 16)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 10 }
            }
            ThemeHelper.setupFocusableButton(btnDeleteFolder, context) {
                ThemeHelper.showThemedConfirmDialog(
                    context,
                    "⚠️ Klasörü Sil",
                    "'$folderName' klasörünü silmek istediğinize emin misiniz?",
                    "Evet, Sil",
                    isDangerous = true
                ) {
                    deleteFolder(context, folderName)
                    Toast.makeText(context, "🗑️ '$folderName' silindi", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    showMyListAndFoldersDialog(context, kidsActive, activePlaylistId, onOpenChannel)
                }
            }
            listContainer.addView(btnDeleteFolder)
            btnBack.post { btnBack.requestFocus() }
        }

        fun renderMainView() {
            listContainer.removeAllViews()

            // 1) ÖZEL KLASÖRLERİM BÖLÜMÜ
            if (!kidsActive) {
                listContainer.addView(TextView(context).apply {
                    text = "📁 Özel Klasörlerim (Tüm Panellerden)"
                    setTextColor(focusColor)
                    textSize = 14.5f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setPadding(6, 4, 6, 10)
                })

                val folders = getFolders(context)
                val btnCreate = TextView(context).apply {
                    text = "➕ Yeni Özel Klasör Oluştur"
                    textSize = 14.5f
                    setPadding(22, 18, 22, 18)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 10 }
                }
                ThemeHelper.setupFocusableButton(btnCreate, context) {
                    ThemeHelper.showThemedInputDialog(
                        context,
                        "📁 Yeni Özel Klasör",
                        "Örn: Sağlam 4K, Maç Kanalları..."
                    ) { newName ->
                        if (newName.isNotBlank()) {
                            if (createFolder(context, newName)) {
                                Toast.makeText(context, "✅ '$newName' klasörü oluşturuldu", Toast.LENGTH_SHORT).show()
                                renderMainView()
                            } else {
                                Toast.makeText(context, "⚠️ Bu isimde bir klasör zaten var", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                listContainer.addView(btnCreate)

                folders.forEach { folder ->
                    val folderBtn = TextView(context).apply {
                        text = "📁  ${folder.name}  (${folder.items.size} kanal)"
                        textSize = 15f
                        setPadding(22, 18, 22, 18)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 10 }
                    }
                    ThemeHelper.setupFocusableButton(folderBtn, context) {
                        showFolderContents(folder.name)
                    }
                    listContainer.addView(folderBtn)
                }
            }

            // 2) TÜM PANELLERDEKİ FAVORİLERİM
            listContainer.addView(TextView(context).apply {
                text = "⭐ Tüm Panellerdeki Favorilerim (${loadedFavorites.size})"
                setTextColor(focusColor)
                textSize = 14.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(6, 14, 6, 10)
            })

            if (loadedFavorites.isEmpty()) {
                listContainer.addView(TextView(context).apply {
                    text = "Favori listenizde henüz içerik bulunmuyor.\nCanlı kanallara, film veya dizi afişlerine uzun basarak ekleyebilirsiniz."
                    setTextColor(subTxtColor)
                    textSize = 14f
                    setPadding(16, 14, 16, 14)
                })
            } else {
                loadedFavorites.forEach { (item, panelName) ->
                    val typeIcon = when (item.contentType) {
                        ContentType.LIVE -> "📺"
                        ContentType.MOVIE -> "🎬"
                        ContentType.SERIES -> "🍿"
                    }
                    val panelSuffix = if (panelName.isNotBlank()) "  •  📡 $panelName" else ""
                    val rowBtn = TextView(context).apply {
                        text = "$typeIcon  ${TitleCleaner.clean(context, item.title)}$panelSuffix"
                        textSize = 14.5f
                        setPadding(22, 18, 22, 18)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 10 }
                    }
                    ThemeHelper.setupFocusableButton(rowBtn, context) {
                        dialog.dismiss()
                        onOpenChannel(item, item.playlistId)
                    }
                    listContainer.addView(rowBtn)
                }
            }
        }

        CoroutineScope(Dispatchers.IO).launch {
            val dbHelper = DatabaseHelper.getInstance(context)
            val visiblePlaylists = dbHelper.getAllPlaylists()
                .filter { !prefs.getBoolean("panel_hidden_${it.id}", false) }
            val orderedPanels = buildList {
                visiblePlaylists.firstOrNull { it.id == activePlaylistId }?.let { add(it) }
                visiblePlaylists.forEach { if (it.id != activePlaylistId) add(it) }
            }
            val allPrefsSnap = prefs.all
            val collected = mutableListOf<Pair<Channel, String>>()
            val seenKeys = HashSet<String>()

            for (pl in orderedPanels) {
                val panelAlias = prefs.getString("panel_alias_${pl.id}", pl.name) ?: pl.name
                val pinnedTitles = allPrefsSnap.keys
                    .filter { it.startsWith("channel_pinned_${pl.id}_") && allPrefsSnap[it] == true }
                    .map { it.removePrefix("channel_pinned_${pl.id}_") }
                    .toSet()
                if (pinnedTitles.isEmpty()) continue
                dbHelper.getFavoriteChannels(pl.id, pinnedTitles, 200)
                    .filter {
                        pinnedTitles.contains(it.title) &&
                                (!kidsActive || DashboardActivity.matchesKidsContent(context, it.groupTitle, it.title))
                    }
                    .forEach { ch ->
                        val dedupKey = "${pl.id}|${ch.contentType.name}|${ch.title.lowercase(Locale("tr", "TR")).trim()}"
                        if (seenKeys.add(dedupKey)) {
                            collected.add(ch.copy(playlistId = pl.id) to panelAlias)
                        }
                    }
            }

            withContext(Dispatchers.Main) {
                if (dialog.isShowing) {
                    loadedFavorites = collected
                    renderMainView()
                }
            }
        }
    }
}
