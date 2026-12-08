package com.example.proje2

sealed class PanelItem {
    data class Header(
        val playlistId: Long,
        val name: String,
        var isExpanded: Boolean,
        var isHighlighted: Boolean = false // 🌟 İşlem yapılan paneli takip etmek için
    ) : PanelItem()

    data class Category(
        val playlistId: Long,
        val name: String,
        val count: Int = -1
    ) : PanelItem()
}
