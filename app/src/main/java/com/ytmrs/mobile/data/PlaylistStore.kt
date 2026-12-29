package com.ytmrs.mobile.data

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A playlist made in the app: its own name, its songs, and the YouTube Music playlist it is
 * mirrored in when there is an account.
 *
 * Lists of the account are [Collection]s read from YouTube and cannot be edited here: they
 * are other people's or YouTube's own. This is what the user creates, and it lives on the
 * phone so it also works signed out and without a connection.
 */
data class UserPlaylist(
    val id: String,
    val name: String,
    val tracks: List<Track>,
    val createdAt: Long,
    /** The YouTube Music playlist this one is mirrored in, when there is a session. */
    val remoteId: String? = null,
) {
    /** Addresses a local playlist the same way [Collection.url] addresses a YouTube one. */
    val url: String get() = "myplaylist://$id"

    val isMirrored: Boolean get() = !remoteId.isNullOrBlank()

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("at", createdAt)
        .put("remote", remoteId ?: JSONObject.NULL)
        .put(
            "tracks",
            JSONArray().apply { tracks.forEach { put(it.toJson()) } },
        )

    companion object {
        fun fromJson(o: JSONObject): UserPlaylist? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val remote = o.optString("remote").takeIf { it.isNotBlank() && it != "null" }
            return UserPlaylist(
                id = id,
                name = o.optString("name").ifBlank { str(R.string.my_playlist) },
                tracks = o.optJSONArray("tracks")?.toTrackList().orEmpty(),
                createdAt = o.optLong("at"),
                remoteId = remote,
            )
        }
    }
}

/** A local playlist as a row of the library: same [Collection] the rest of the app shows. */
fun UserPlaylist.toCollection(): Collection = Collection(
    url = url,
    title = name,
    subtitle = str(R.string.my_playlist),
    thumbnail = tracks.firstOrNull()?.thumbnail,
    type = CollectionType.PLAYLIST,
    count = tracks.size.toLong(),
)

/** Whether [url] addresses one of this phone's own playlists. */
fun isLocalPlaylistUrl(url: String): Boolean = url.startsWith("myplaylist://")

/** The id a `myplaylist://` address holds, or null when it is not one of ours. */
fun localPlaylistIdOf(url: String): String? =
    url.takeIf(::isLocalPlaylistUrl)?.removePrefix("myplaylist://")?.takeIf { it.isNotBlank() }

/**
 * The playlists made in the app: their names and their songs, in SharedPreferences as small
 * JSON like the rest of the app's local data, so they survive a restart without a database.
 *
 * Every change is local first: the account is told afterwards (see
 * [com.ytmrs.mobile.data.PlaylistSync]), and a change that fails offline is sent again on the
 * next sync, never lost.
 */
class PlaylistStore(context: Context) {
    private val sp = context.getSharedPreferences("ytm_playlists", Context.MODE_PRIVATE)

    private val _playlists = MutableStateFlow(readPlaylists())
    val playlists: StateFlow<List<UserPlaylist>> = _playlists.asStateFlow()

    fun find(id: String): UserPlaylist? = _playlists.value.firstOrNull { it.id == id }

    fun urlOf(id: String): String? = find(id)?.url

    fun holds(id: String, videoId: String): Boolean =
        find(id)?.tracks?.any { it.id == videoId } == true

    /** Creates the playlist on the phone and returns it. [remoteId] is filled once YouTube's. */
    fun create(name: String, tracks: List<Track> = emptyList(), remoteId: String? = null): UserPlaylist {
        val playlist = UserPlaylist(
            id = "pl-${System.currentTimeMillis()}-${(Math.random() * 1000).toInt()}",
            name = name.ifBlank { str(R.string.my_playlist) },
            tracks = tracks,
            createdAt = System.currentTimeMillis(),
            remoteId = remoteId,
        )
        _playlists.update { listOf(playlist) + it }
        write()
        return playlist
    }

    fun rename(id: String, name: String) = edit(id) { it.copy(name = name.ifBlank { str(R.string.my_playlist) }) }

    fun remove(id: String) {
        _playlists.update { current -> current.filterNot { it.id == id } }
        write()
    }

    /** Adds [tracks] that are not already in it, and says how many went in. */
    fun addSongs(id: String, tracks: List<Track>): Int {
        val playlist = find(id) ?: return 0
        val have = playlist.tracks.map { it.id }.toSet()
        val fresh = tracks.filterNot { it.id in have }.distinctBy { it.id }
        if (fresh.isEmpty()) return 0
        edit(id) { it.copy(tracks = it.tracks + fresh) }
        return fresh.size
    }

    fun removeSong(id: String, videoId: String) =
        edit(id) { it.copy(tracks = it.tracks.filterNot { track -> track.id == videoId }) }

    /** Moves a song to [to] (0 is the first), as the queue does. */
    fun moveSong(id: String, from: Int, to: Int) = edit(id) { playlist ->
        if (from !in playlist.tracks.indices || to !in playlist.tracks.indices) return@edit playlist
        val tracks = playlist.tracks.toMutableList()
        tracks.add(to, tracks.removeAt(from))
        playlist.copy(tracks = tracks)
    }

    /** Records the YouTube playlist this one is mirrored in. */
    fun setRemoteId(id: String, remoteId: String?) = edit(id) { it.copy(remoteId = remoteId) }

    private fun edit(id: String, block: (UserPlaylist) -> UserPlaylist) {
        _playlists.update { current ->
            current.map { if (it.id == id) block(it) else it }
        }
        write()
    }

    private fun write() {
        val array = JSONArray()
        _playlists.value.forEach { array.put(it.toJson()) }
        sp.edit().putString("playlists", array.toString()).apply()
    }

    private fun readPlaylists(): List<UserPlaylist> = runCatching {
        val array = JSONArray(sp.getString("playlists", "[]"))
        buildList {
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { add(UserPlaylist.fromJson(it) ?: return@let) }
            }
        }
    }.getOrDefault(emptyList())
}