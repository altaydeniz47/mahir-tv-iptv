package com.example.proje2

data class Playlist(
    var id: Long = 0,
    var name: String,
    var type: String,
    var urlOrPath: String,
    var isActive: Int,
    var expDate: String = "",
    var accountStatus: String = ""
)