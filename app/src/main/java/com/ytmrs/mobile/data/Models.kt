package com.ytmrs.mobile.data

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * The songs a list shows once the content filter is applied. With the filter off nothing
 * changes; with it on, the songs YouTube marks as explicit are left out, so no list offers
 * one in the first place instead of skipping it at the moment of playing it.
 */
fun List<Track>.withoutExplicit(filter: Boolean): List<Track> =
    if (filter) filterNot { it.isExplicit } else this

/** A playable song. [id] is the YouTube video id. */
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val thumbnail: String?,
    val durationSeconds: Long,
    val url: String,
    /** Live streams are played through their HLS manifest and cannot be downloaded. */
    val isLive: Boolean = false,
    val isExplicit: Boolean = false,
    /** The song's entry in the playlist it was read from: what moving or removing it takes. */
    val setVideoId: String? = null,
    /** The channel of its artist, when the list said so, for opening the right page. */
    val artistId: String? = null,
) {
    /** The artist's name alone: a row may carry "Artist • Album" or "Artist • 3M views". */
    val artistName: String
        get() = artist.substringBefore(" • ").trim()

    val artistUrl: String?
        get() = artistId?.let { "https://www.youtube.com/channel/$it" }

    val durationLabel: String
        get() = formatDuration(durationSeconds)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("artist", artist)
        .put("thumbnail", thumbnail ?: JSONObject.NULL)
        .put("duration", durationSeconds)
        .put("url", url)
        .put("live", isLive)
        .put("explicit", isExplicit)
        .put("setVideoId", setVideoId ?: JSONObject.NULL)
        .put("artistId", artistId ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): Track = Track(
            id = o.optString("id"),
            title = o.optString("title"),
            artist = o.optString("artist"),
            thumbnail = o.optString("thumbnail").takeIf { it.isNotBlank() && it != "null" },
            durationSeconds = o.optLong("duration"),
            url = o.optString("url"),
            isLive = o.optBoolean("live", false),
            isExplicit = o.optBoolean("explicit", false),
            setVideoId = o.optString("setVideoId").takeIf { it.isNotBlank() && it != "null" },
            artistId = o.optString("artistId").takeIf { it.isNotBlank() && it != "null" },
        )
    }
}

enum class CollectionType { ALBUM, PLAYLIST, MIX }

/** An album, playlist or mix shown in search results and the library. */
data class Collection(
    val url: String,
    val title: String,
    val subtitle: String,
    val thumbnail: String?,
    val type: CollectionType,
    val count: Long? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("url", url)
        .put("title", title)
        .put("subtitle", subtitle)
        .put("thumbnail", thumbnail ?: JSONObject.NULL)
        .put("type", type.name)
        .put("count", count ?: 0L)

    companion object {
        fun fromJson(o: JSONObject): Collection = Collection(
            url = o.optString("url"),
            title = o.optString("title"),
            subtitle = o.optString("subtitle"),
            thumbnail = o.optString("thumbnail").takeIf { it.isNotBlank() && it != "null" },
            type = runCatching { CollectionType.valueOf(o.optString("type")) }.getOrDefault(CollectionType.PLAYLIST),
            count = o.optLong("count").takeIf { it > 0 },
        )
    }
}

data class PlaylistDetail(
    val url: String,
    val title: String,
    val subtitle: String,
    val thumbnail: String?,
    val type: CollectionType,
    val tracks: List<Track>,
    /** One of the account's own playlists: it can be renamed, reordered and deleted. */
    val editable: Boolean = false,
)

/** Full artist page built from a YouTube Music channel plus its albums and playlists. */
data class ArtistDetail(
    val name: String,
    val url: String,
    val avatar: String?,
    val banner: String?,
    val description: String,
    val subscriberCount: Long,
    val verified: Boolean,
    val tracks: List<Track>,
    val albums: List<Collection>,
    val playlists: List<Collection>,
) {
    val subscriberLabel: String?
        get() = formatSubscriberCount(subscriberCount)
}

fun formatSubscriberCount(count: Long): String? {
    if (count <= 0) return null
    return when {
        count >= 1_000_000 -> str(R.string.m_subscribers, compactDecimal(count / 1_000_000.0))
        count >= 1_000 -> str(R.string.k_subscribers, compactDecimal(count / 1_000.0))
        count == 1L -> str(R.string.n_1_subscriber)
        else -> str(R.string.subscribers, count)
    }
}

/** The decimal mark of the language the app is shown in. */
private fun compactDecimal(value: Double): String =
    String.format(java.util.Locale.forLanguageTag(str(R.string.language_tag)), "%.1f", value)

sealed interface SearchResult {
    data class Song(val track: Track) : SearchResult
    data class CollectionItem(val collection: Collection) : SearchResult
    data class Artist(
        val name: String,
        val url: String,
        val thumbnail: String?,
    ) : SearchResult
}

enum class SearchKind { ALL, SONGS, COLLECTIONS, ARTISTS }

fun songCountLabel(count: Int): String =
    if (count == 1) str(R.string.one_song) else str(R.string.song_count, count)

fun formatDuration(totalSeconds: Long): String {
    if (totalSeconds <= 0) return ""
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

fun videoIdFromUrl(url: String): String? {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
    uri.getQueryParameter("v")?.takeIf { it.isNotBlank() }?.let { return it }
    val segments = uri.pathSegments
    if (uri.host?.contains("youtu.be") == true && segments.isNotEmpty()) return segments[0]
    return null
}

fun playlistIdOfUrl(url: String): String? {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
    uri.getQueryParameter("list")?.takeIf { it.isNotBlank() }?.let { return it.removePrefix("VL") }
    if (url.contains("playlist?list=")) {
        return url.substringAfter("playlist?list=").substringBefore("&").removePrefix("VL")
    }
    return null
}

/**
 * Upgrades YouTube and Google content thumbnail URLs to a high resolution version (default 800px).
 */
fun getHighResThumbnailUrl(url: String?, targetSize: Int = 800): String? {
    if (url.isNullOrBlank()) return null
    var result = url

    if (result.contains("googleusercontent.com") || result.contains("ggpht.com")) {
        result = when {
            result.contains(Regex("=w\\d+-h\\d+")) -> result.replace(Regex("=w\\d+-h\\d+"), "=w$targetSize-h$targetSize")
            result.contains(Regex("=s\\d+")) -> result.replace(Regex("=s\\d+"), "=s$targetSize")
            result.contains(Regex("=w\\d+")) -> result.replace(Regex("=w\\d+"), "=w$targetSize")
            result.contains(Regex("=h\\d+")) -> result.replace(Regex("=h\\d+"), "=h$targetSize")
            !result.contains("=") -> "$result=w$targetSize-h$targetSize-l90-rj"
            else -> result
        }
    } else if (result.contains("i.ytimg.com") || result.contains("img.youtube.com")) {
        result = result
            .replace("/default.jpg", "/maxresdefault.jpg")
            .replace("/mqdefault.jpg", "/maxresdefault.jpg")
            .replace("/hqdefault.jpg", "/maxresdefault.jpg")
            .replace("/sddefault.jpg", "/maxresdefault.jpg")
    }
    return result
}

internal fun JSONArray.toTrackList(): List<Track> = buildList {
    for (i in 0 until length()) {
        optJSONObject(i)?.let { add(Track.fromJson(it)) }
    }
}

internal fun JSONArray.toCollectionList(): List<Collection> = buildList {
    for (i in 0 until length()) {
        optJSONObject(i)?.let { add(Collection.fromJson(it)) }
    }
}
