package com.hexreviewer.hexeditor.bookmarks

import java.awt.Color
import java.util.UUID

data class HexBookmark(
    var id: String = UUID.randomUUID().toString(),
    var offset: Long = 0L,
    var length: Long = 1L,
    var name: String = "Bookmark",
    var comment: String = "",
    var colorHex: String = DEFAULT_COLORS[0].second,
    var createdAt: Long = System.currentTimeMillis()
) {
    fun awtColor(): Color = runCatching { Color.decode(colorHex) }.getOrElse { Color(0x35, 0x74, 0xF0) }

    companion object {
        val DEFAULT_COLORS: List<Pair<String, String>> = listOf(
            "Blue" to "#3574F0",
            "Green" to "#208A3C",
            "Amber" to "#D9822B",
            "Red" to "#E0534A",
            "Purple" to "#9E62F5",
            "Teal" to "#1F9E9C"
        )
    }
}
