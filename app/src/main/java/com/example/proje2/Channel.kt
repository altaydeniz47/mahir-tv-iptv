package com.example.proje2

enum class ContentType {
    LIVE, MOVIE, SERIES
}

data class Channel(
    val id: Long = 0,
    val playlistId: Long = 0,
    val number: Int = 0,
    val title: String,
    val streamUrl: String,
    val logo: String? = "",
    val groupTitle: String? = "",
    val contentType: ContentType = ContentType.LIVE,
    val logoUrl: String? = null,
    val seriesName: String? = null,
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    var isFavorite: Boolean = false,
    val rating: String = "",
    val lastModified: Long = 0L
)
