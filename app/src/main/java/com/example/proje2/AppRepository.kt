package com.example.proje2

class AppRepository(private val dbHelper: DatabaseHelper) {

    fun getPlaylists(): List<Playlist> {
        return dbHelper.getAllPlaylists()
    }

    fun getCategories(playlistId: Long, contentType: ContentType): List<String> {
        return dbHelper.getCategoriesByType(playlistId, contentType)
    }

    fun getChannels(playlistId: Long, contentType: ContentType): List<Channel> {
        return dbHelper.getChannelsByType(playlistId, contentType)
    }

    fun getChannelsByGroup(playlistId: Long, contentType: ContentType, groupTitle: String): List<Channel> {
        return dbHelper.getChannelsByGroup(playlistId, contentType, groupTitle)
    }
}