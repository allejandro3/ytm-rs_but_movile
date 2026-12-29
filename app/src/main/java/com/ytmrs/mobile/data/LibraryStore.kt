package com.ytmrs.mobile.data

import android.content.Context
import org.json.JSONArray
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One account change made on the phone that YouTube has not confirmed yet. While there is no
 * connection (or Google fails), "Me gusta" and saving a playlist stay queued here and are sent
 * on the next sync, so the local mirror does not silently drift from the account.
 */
enum class LibraryOp {
    LIKE_SONG,
    UNLIKE_SONG,
    DISLIKE_SONG,
    SAVE_PLAYLIST,
    UNSAVE_PLAYLIST;

    /** Whether it is about a song's rating, which only one of its ops can decide. */
    val isRating: Boolean get() = this == LIKE_SONG || this == UNLIKE_SONG || this == DISLIKE_SONG
}

data class PendingLibraryOp(val id: String, val op: LibraryOp)

/**
 * Local library: liked songs, recently played songs, saved playlists and search history.
 * Everything is stored as small JSON arrays in SharedPreferences, so it survives process
 * death without pulling in a database or a serialization plugin.
 *
 * When there is a session the phone's mirror is filled from the account (see [LibrarySync]) and
 * the pending changes above are the ones the account has not seen yet.
 */
class LibraryStore(context: Context) {
    private val sp = context.getSharedPreferences("ytm_library", Context.MODE_PRIVATE)

    private val _liked = MutableStateFlow(readTracks("liked"))
    val liked: StateFlow<List<Track>> = _liked.asStateFlow()

    /** Songs marked "No me gusta": never also liked, and left out of autoplay. */
    private val _disliked = MutableStateFlow(readStrings("disliked").toSet())
    val disliked: StateFlow<Set<String>> = _disliked.asStateFlow()

    private val _recent = MutableStateFlow(readTracks("recent"))
    val recent: StateFlow<List<Track>> = _recent.asStateFlow()

    private val _playlists = MutableStateFlow(readCollections("playlists"))
    val playlists: StateFlow<List<Collection>> = _playlists.asStateFlow()

    private val _searches = MutableStateFlow(readStrings("searches"))
    val searches: StateFlow<List<String>> = _searches.asStateFlow()

    /** Account changes made on the phone that YouTube has not confirmed yet. */
    private val _pending = MutableStateFlow(readPending())
    val pending: StateFlow<List<PendingLibraryOp>> = _pending.asStateFlow()

    fun addPending(op: PendingLibraryOp) {
        // A second change to the same thing is its change: the latest intention wins.
        val next = _pending.value.filterNot { it.id == op.id && sameKind(it.op, op.op) } + op
        _pending.value = next
        writePending(next)
    }

    fun removePending(op: PendingLibraryOp) {
        val next = _pending.value.filterNot { it.id == op.id && it.op == op.op }
        _pending.value = next
        writePending(next)
    }

    /** The account took [op]: neither it nor an older change to the same thing is owed. */
    fun settlePending(op: PendingLibraryOp) {
        val next = _pending.value.filterNot { it.id == op.id && sameKind(it.op, op.op) }
        if (next.size == _pending.value.size) return
        _pending.value = next
        writePending(next)
    }

    fun clearPending() {
        _pending.value = emptyList()
        sp.edit().remove("pending").apply()
    }

    /** True when both ops act on the same thing, so a repeated one is not a new one. */
    private fun sameKind(a: LibraryOp, b: LibraryOp): Boolean = a.isRating == b.isRating

    private fun readPending(): List<PendingLibraryOp> = runCatching {
        val array = JSONArray(sp.getString("pending", "[]"))
        buildList {
            for (i in 0 until array.length()) {
                val raw = array.optString(i)
                val (op, id) = raw.split(':', limit = 2).let { parts ->
                    parts.getOrNull(0).orEmpty() to parts.getOrNull(1).orEmpty()
                }
                val parsed = LibraryOp.entries.firstOrNull { it.name == op && id.isNotBlank() }
                    ?: continue
                add(PendingLibraryOp(id, parsed))
            }
        }
    }.getOrDefault(emptyList())

    private fun writePending(ops: List<PendingLibraryOp>) {
        val array = JSONArray()
        ops.forEach { array.put("${it.op.name}:${it.id}") }
        sp.edit().putString("pending", array.toString()).apply()
    }

    /** Overwrites the mirror with what the account says (or with the local-only leftovers). */
    fun replaceLiked(tracks: List<Track>) {
        val next = tracks.distinctBy { it.id }
        _liked.value = next
        writeTracks("liked", next)
    }

    /** Keeps the account's lists first, and the local ones the account has not got. */
    fun mergePlaylists(collections: List<Collection>) {
        val localOnly = _playlists.value.filterNot { local ->
            collections.any { it.url == local.url }
        }
        val next = (collections + localOnly).distinctBy { it.url }
        _playlists.value = next
        writeCollections("playlists", next)
    }

    /** Shows a renamed account playlist by its new name without waiting for a sync. */
    fun renamePlaylist(url: String, title: String) {
        val next = _playlists.value.map { if (it.url == url) it.copy(title = title) else it }
        _playlists.value = next
        writeCollections("playlists", next)
    }

    fun isDisliked(id: String): Boolean = id in _disliked.value

    fun setDisliked(id: String, disliked: Boolean) =
        replaceDisliked(if (disliked) _disliked.value + id else _disliked.value - id)

    fun replaceDisliked(ids: Set<String>) {
        if (ids == _disliked.value) return
        _disliked.value = ids
        sp.edit().putString("disliked", JSONArray(ids.toList()).toString()).apply()
    }

    fun isLiked(id: String): Boolean = _liked.value.any { it.id == id }

    fun toggleLiked(track: Track) {
        val current = _liked.value
        val next = if (current.any { it.id == track.id }) {
            current.filterNot { it.id == track.id }
        } else {
            listOf(track) + current
        }
        _liked.value = next
        writeTracks("liked", next)
    }

    fun addRecent(track: Track) {
        val next = (listOf(track) + _recent.value.filterNot { it.id == track.id }).take(60)
        _recent.value = next
        writeTracks("recent", next)
    }

    fun mergeRecent(tracks: List<Track>) {
        val next = (tracks + _recent.value).distinctBy { it.id }.take(60)
        _recent.value = next
        writeTracks("recent", next)
    }

    fun clearRecent() {
        _recent.value = emptyList()
        sp.edit().remove("recent").apply()
    }

    fun isPlaylistSaved(url: String): Boolean = _playlists.value.any { it.url == url }

    fun togglePlaylist(collection: Collection) {
        val current = _playlists.value
        val next = if (current.any { it.url == collection.url }) {
            current.filterNot { it.url == collection.url }
        } else {
            listOf(collection) + current
        }
        _playlists.value = next
        writeCollections("playlists", next)
    }

    fun addSearch(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val next = (listOf(q) + _searches.value.filterNot { it.equals(q, ignoreCase = true) }).take(12)
        _searches.value = next
        sp.edit().putString("searches", JSONArray(next).toString()).apply()
    }

    fun clearSearches() {
        _searches.value = emptyList()
        sp.edit().remove("searches").apply()
    }

    fun clearAll() {
        _liked.value = emptyList()
        _disliked.value = emptySet()
        _recent.value = emptyList()
        _playlists.value = emptyList()
        _searches.value = emptyList()
        clearPending()
        sp.edit().clear().apply()
    }

    private fun readTracks(key: String): List<Track> =
        runCatching { JSONArray(sp.getString(key, "[]")).toTrackList() }.getOrDefault(emptyList())

    private fun writeTracks(key: String, tracks: List<Track>) {
        val array = JSONArray()
        tracks.forEach { array.put(it.toJson()) }
        sp.edit().putString(key, array.toString()).apply()
    }

    private fun readCollections(key: String): List<Collection> =
        runCatching { JSONArray(sp.getString(key, "[]")).toCollectionList() }.getOrDefault(emptyList())

    private fun writeCollections(key: String, collections: List<Collection>) {
        val array = JSONArray()
        collections.forEach { array.put(it.toJson()) }
        sp.edit().putString(key, array.toString()).apply()
    }

    private fun readStrings(key: String): List<String> =
        runCatching {
            val array = JSONArray(sp.getString(key, "[]"))
            buildList { for (i in 0 until array.length()) add(array.optString(i)) }
        }.getOrDefault(emptyList())
}
