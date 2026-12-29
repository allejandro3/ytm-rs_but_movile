package com.ytmrs.mobile.data

import java.net.URI
import java.net.URLDecoder

/** What an address of YouTube Music or YouTube stands for, when the app can open it. */
sealed interface MusicLink {
    /** A song, perhaps as one of a playlist's ([list]). */
    data class Song(val id: String, val list: String?) : MusicLink
    data class Playlist(val id: String) : MusicLink
    data class Artist(val channelId: String) : MusicLink

    /** An album by its page, whose list of songs has to be asked for. */
    data class Album(val browseId: String) : MusicLink
}

private val LINK_ID = Regex("[A-Za-z0-9_-]{2,}")
private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

/** The first link in [text] the app can open, or null when there is none. */
fun parseMusicLink(text: String): MusicLink? =
    text.split(Regex("\\s+")).firstNotNullOfOrNull(::parseOne)

private fun parseOne(word: String): MusicLink? {
    if (!word.contains("youtu", ignoreCase = true)) return null
    val clean = word.trim('<', '>', '(', ')', '"', '\'', ',', '.', '!', ';')
    val uri = runCatching { URI(if ("://" in clean) clean else "https://$clean") }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
    val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
    val path = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
    val query = uri.rawQuery.orEmpty().split('&').filter { '=' in it }.associate {
        it.substringBefore('=') to
            runCatching { URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrDefault("")
    }
    val list = query["list"]?.takeIf(LINK_ID::matches)?.removePrefix("VL")
    fun song(id: String?) = id?.takeIf(VIDEO_ID::matches)?.let { MusicLink.Song(it, list) }
    if (host == "youtu.be") return song(path.firstOrNull())
    if (host != "youtube.com" && host != "music.youtube.com") return null
    return when (path.firstOrNull()) {
        "watch" -> song(query["v"]) ?: list?.let(MusicLink::Playlist)
        "playlist" -> list?.let(MusicLink::Playlist)
        "shorts", "live", "embed" -> song(path.getOrNull(1))
        "channel", "browse" -> path.getOrNull(1)?.takeIf(LINK_ID::matches)?.let { id ->
            when {
                id.startsWith("UC") -> MusicLink.Artist(id)
                id.startsWith("MPREb") -> MusicLink.Album(id)
                id.startsWith("VL") -> MusicLink.Playlist(id.removePrefix("VL"))
                else -> null
            }
        }
        else -> null
    }
}
