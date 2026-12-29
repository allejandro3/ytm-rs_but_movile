package com.ytmrs.mobile.data

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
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
 * - [sync] reads the account's liked songs and its playlists and rewrites the phone's copy. First
 *   it sends the pending changes (the ones made signed out are among them), so a fresh account
 *   learns them and an un-like that failed before does not come back.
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
            // A like taken away here that the account has not confirmed is still in its list:
            // reading it back would undo the change.
            val takenAway = library.pending.value
                .filter { it.op == LibraryOp.UNLIKE_SONG || it.op == LibraryOp.DISLIKE_SONG }
                .map { it.id }
                .toSet()
            val accountLikes = repository.likedSongs()?.filterNot { it.id in takenAway }
            if (accountLikes != null) {
                // The account's list is what counts: a song missing from it was un-liked
                // somewhere else. Only a like made here that it has not confirmed is kept,
                // and only those are ever sent: nothing is liked by comparing lists.
                val unsent = library.pending.value
                    .filter { it.op == LibraryOp.LIKE_SONG }
                    .map { it.id }
                    .toSet()
                library.replaceLiked(library.liked.value.filter { it.id in unsent } + accountLikes)
                // Liked on another device since: that is the newer opinion.
                library.replaceDisliked(library.disliked.value - accountLikes.map { it.id }.toSet())
            }

            val accountPlaylists = repository.accountPlaylists()
            library.mergePlaylists(accountPlaylists)

            val accountHistory = repository.accountHistory()
            if (accountHistory.isNotEmpty()) {
                library.mergeRecent(accountHistory)
            }

            _syncedAt.value = System.currentTimeMillis()
            if (accountLikes.isNullOrEmpty() && accountPlaylists.isEmpty() && accountHistory.isEmpty()) {
                _error.value = str(R.string.the_account_library_could_not_be_read)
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
                    LibraryOp.DISLIKE_SONG -> repository.setTrackDisliked(op.id)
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
        if (liked) library.setDisliked(track.id, false)
        rate(track.id, likeOp(liked))
    }

    /**
     * Marks [track] "No me gusta", or takes the mark back. As on YouTube a song is one thing or
     * the other, so disliking a liked one takes it out of the liked songs.
     */
    suspend fun toggleDislike(track: Track) {
        val disliked = !library.isDisliked(track.id)
        library.setDisliked(track.id, disliked)
        if (disliked && library.isLiked(track.id)) library.toggleLiked(track)
        rate(track.id, if (disliked) LibraryOp.DISLIKE_SONG else LibraryOp.UNLIKE_SONG)
    }

    /** Sends a song's rating to the account, or queues it when there is none or it fails. */
    private suspend fun rate(id: String, op: LibraryOp) {
        val change = PendingLibraryOp(id, op)
        if (!session.signedIn) {
            library.addPending(change)
            return
        }
        val ok = if (op == LibraryOp.DISLIKE_SONG) {
            repository.setTrackDisliked(id)
        } else {
            repository.setTrackLiked(id, liked = op == LibraryOp.LIKE_SONG)
        }
        if (ok) {
            library.settlePending(change)
        } else {
            library.addPending(change)
            _error.value = str(R.string.the_account_has_not_confirmed_the_change)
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
            .onFailure { Log.d(LIBRARY_TAG, "Saving playlist failed: ${it.message}") }
            .getOrDefault(false)
        val op = PendingLibraryOp(playlistId, playlistOp(saved))
        if (ok) library.removePending(op) else {
            library.addPending(op)
            _error.value = str(R.string.the_account_has_not_confirmed_the_change)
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