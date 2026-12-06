package com.ytmrs.mobile.data

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Keeps the phone's library and the account's library the same thing.
 *
 * The phone keeps its own copy (that is what still works offline and for guests), and this
 * class is what moves changes between the two:
 *
 * - A like, an un-like or saving a playlist is applied on the phone at once, so the UI never
 *   waits for the network; if there is a session the change is also sent, and if that fails it
 *   is remembered in [MusicRepository]'s pending list and sent again on the next sync.
 * - [sync] reads the account's Me gusta and its playlists and rewrites the phone's copy. First
 *   it sends the pending changes, so an un-like that failed before does not come back, then it
 *   pushes the songs liked on the phone while signed out, so a fresh account learns them.
 *
 * Everything here runs on the IO dispatcher through [MusicRepository]; this class only holds
 * state, so calling it twice in a row (login and the library tab opening) is harmless.
 */
class LibrarySync(
    private val repository: MusicRepository,
    private val session: SessionStore,
    private val library: LibraryStore,
) {
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    /** Last description of what the network said, cleared at the start of every attempt. */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _syncedAt = MutableStateFlow(0L)
    val syncedAt: StateFlow<Long> = _syncedAt.asStateFlow()

    val pending: StateFlow<List<PendingLibraryOp>> = library.pending

    /** Whether the phone's copy comes from an account (the banner the library shows). */
    val signedIn: Boolean get() = session.signedIn

    /**
     * Reads the account library into the phone's copy. Returns false when there is nothing to
     * read (signed out) or YouTube does not answer, in which case [error] says why.
     */
    suspend fun sync(): Boolean {
        if (!session.signedIn) {
            _error.value = null
            return false
        }
        _syncing.value = true
        _error.value = null
        try {
            pushPending()
            val accountLikes = repository.librarySongs()
            val localLikes = library.liked.value
            val accountIds = accountLikes.map { it.first.id }.toSet()
            // Liked on the phone while signed out (or while Google was failing): tell the
            // account about them, and keep them on the phone whether or not it answers.
            val localOnly = localLikes.filterNot { it.id in accountIds }
            localOnly.forEach { track ->
                val ok = repository.setTrackLiked(track.id, liked = true)
                if (!ok) library.addPending(
                    PendingLibraryOp(track.id, LibraryOp.LIKE_SONG),
                )
            }
            library.replaceLiked(accountLikes.map { it.first } + localOnly)

            val accountPlaylists = repository.accountPlaylists()
            library.mergePlaylists(accountPlaylists)

            val accountHistory = repository.accountHistory()
            if (accountHistory.isNotEmpty()) {
                library.mergeRecent(accountHistory)
            }

            _syncedAt.value = System.currentTimeMillis()
            if (accountLikes.isEmpty() && accountPlaylists.isEmpty() && accountHistory.isEmpty()) {
                _error.value = "No se ha podido leer la biblioteca de la cuenta."
                return false
            }
            return true
        } finally {
            _syncing.value = false
        }
    }

    /** Sends every change the phone has not confirmed, and forgets the ones that went through. */
    private suspend fun pushPending() {
        val queued = library.pending.value
        if (queued.isEmpty()) return
        queued.forEach { op ->
            val ok = runCatching {
                when (op.op) {
                    LibraryOp.LIKE_SONG -> repository.setTrackLiked(op.id, liked = true)
                    LibraryOp.UNLIKE_SONG -> repository.setTrackLiked(op.id, liked = false)
                    LibraryOp.SAVE_PLAYLIST -> repository.setPlaylistSaved(op.id, saved = true)
                    LibraryOp.UNSAVE_PLAYLIST -> repository.setPlaylistSaved(op.id, saved = false)
                }
            }.getOrDefault(false)
            if (ok) library.removePending(op)
        }
    }

    /**
     * Likes or un-likes [track] on the phone at once, and on the account when there is one.
     * The phone copy keeps the change even if YouTube does not answer: it is queued and sent on
     * the next sync instead of being silently undone.
     */
    suspend fun toggleLike(track: Track) {
        val wasLiked = library.isLiked(track.id)
        val liked = !wasLiked
        library.toggleLiked(track)
        if (!session.signedIn) {
            library.addPending(PendingLibraryOp(track.id, likeOp(liked)))
            return
        }
        val ok = runCatching { repository.setTrackLiked(track.id, liked) }
            .onFailure { Log.d(LIBRARY_TAG, "Me gusta falló: ${it.message}") }
            .getOrDefault(false)
        if (ok) {
            library.removePending(PendingLibraryOp(track.id, likeOp(liked)))
        } else {
            library.addPending(PendingLibraryOp(track.id, likeOp(liked)))
            _error.value = "La cuenta no ha confirmado el cambio; se reintentará al sincronizar."
        }
    }

    /** Saves or un-saves [collection] the same way, using its playlist id. */
    suspend fun togglePlaylist(collection: Collection) {
        val wasSaved = library.isPlaylistSaved(collection.url)
        val saved = !wasSaved
        library.togglePlaylist(collection)
        val playlistId = repository.playlistIdOf(collection)
        if (!session.signedIn || playlistId.isNullOrBlank()) {
            if (playlistId != null) {
                library.addPending(PendingLibraryOp(playlistId, playlistOp(saved)))
            }
            return
        }
        val ok = runCatching { repository.setPlaylistSaved(playlistId, saved) }
            .onFailure { Log.d(LIBRARY_TAG, "Guardar playlist falló: ${it.message}") }
            .getOrDefault(false)
        val op = PendingLibraryOp(playlistId, playlistOp(saved))
        if (ok) library.removePending(op) else {
            library.addPending(op)
            _error.value = "La cuenta no ha confirmado el cambio; se reintentará al sincronizar."
        }
    }

    private fun likeOp(liked: Boolean) =
        if (liked) LibraryOp.LIKE_SONG else LibraryOp.UNLIKE_SONG

    private fun playlistOp(saved: Boolean) =
        if (saved) LibraryOp.SAVE_PLAYLIST else LibraryOp.UNSAVE_PLAYLIST

    /**
     * Resets the sync state when the identity changes. The queued changes are kept: a like or
     * an unlike the account did not confirm still belongs to the song, and if the session is
     * renewed the account must be told again or the account's own list would undo it.
     */
    fun onSessionChanged() {
        _syncedAt.value = 0
        _error.value = null
    }

    private companion object {
        const val LIBRARY_TAG = "YtmLibrary"
    }
}