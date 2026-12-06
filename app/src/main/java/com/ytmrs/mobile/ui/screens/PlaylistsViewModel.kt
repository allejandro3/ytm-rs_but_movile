package com.ytmrs.mobile.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.SessionStore
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.UserPlaylist
import com.ytmrs.mobile.data.toCollection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the "add to playlist" picker shows. */
data class PlaylistPickerUi(
    /** This phone's own playlists, with whether the song is already in each one. */
    val mine: List<UserPlaylist> = emptyList(),
    /** The account's saved playlists, as the library shows them. */
    val remote: List<Collection> = emptyList(),
    /** Whether the account is being asked which of its playlists have the song. */
    val askingRemote: Boolean = false,
    /** The ids of the account's playlists that already have the song. */
    val holding: Set<String> = emptySet(),
    val signedIn: Boolean = false,
)

/**
 * The playlists of the app: the ones made on this phone, and the account's ones songs can be
 * added to.
 *
 * A change is made on the phone first and on the account afterwards. Signed out (or offline)
 * the account part simply does not happen: the playlist on the phone is the truth, and the
 * same change is sent when there is a session again. Nothing is ever made to wait silently.
 */
class PlaylistsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as YtmApp
    private val store = app.playlists
    private val repository = app.repository
    private val session: SessionStore = app.session

    val mine: StateFlow<List<UserPlaylist>> = store.playlists

    private val _picker = MutableStateFlow(PlaylistPickerUi())
    val picker: StateFlow<PlaylistPickerUi> = _picker.asStateFlow()

    /** Opens the picker for [tracks]: one song asks which playlists already have it. */
    fun openPicker(tracks: List<Track>) {
        val signedIn = session.signedIn
        _picker.value = PlaylistPickerUi(
            mine = store.playlists.value,
            remote = app.library.playlists.value,
            askingRemote = signedIn && tracks.size == 1,
            signedIn = signedIn,
        )
        if (!signedIn || tracks.isEmpty()) return
        if (tracks.size == 1) {
            viewModelScope.launch {
                val holding = repository.remotePlaylistsHolding(tracks.first().id)
                _picker.update { current ->
                    current.copy(askingRemote = false, holding = holding)
                }
            }
        }
    }

    fun dismissPicker() {
        _picker.value = PlaylistPickerUi()
    }

    /**
     * Makes a new playlist on the phone with [tracks] in it, and on the account when there
     * is a session. Returns the local playlist, ready to be shown as a snackbar.
     */
    fun create(tracks: List<Track>, name: String, onDone: (UserPlaylist) -> Unit = {}) {
        viewModelScope.launch {
            val remoteId = repository.createRemotePlaylist(name, tracks.map { it.id })
            val created = store.create(
                name = name,
                tracks = tracks,
                remoteId = remoteId,
            )
            // The account's own library is read again so the new playlist is in the account's
            // list too, and not only in this phone's.
            app.librarySync.sync()
            onDone(created)
        }
    }

    /** Adds [tracks] to one of this phone's playlists, and to the account's copy of it. */
    fun addTo(id: String, tracks: List<Track>, onDone: (Int) -> Unit = {}) {
        val added = store.addSongs(id, tracks)
        if (added == 0) {
            onDone(0)
            return
        }
        // DROP_DUPLICATE on YouTube's side: a song the list already has is not added twice,
        // so the whole batch can be sent as it is.
        viewModelScope.launch {
            store.find(id)?.remoteId?.let { remote ->
                repository.addToRemotePlaylist(remote, tracks.map { it.id })
            }
        }
        onDone(added)
    }

    /** Adds [tracks] to one of the account's playlists by its id. */
    fun addToRemote(remoteId: String, tracks: List<Track>, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val ok = repository.addToRemotePlaylist(remoteId, tracks.map { it.id })
            onDone(if (ok) tracks.size else 0)
        }
    }

    /** Renames one of this phone's playlists, and the account's copy of it. */
    fun rename(id: String, name: String) {
        store.rename(id, name)
        viewModelScope.launch {
            store.find(id)?.remoteId?.let { repository.renameRemotePlaylist(it, name) }
        }
    }

    /** Deletes one of this phone's playlists, and the account's copy of it. */
    fun delete(id: String) {
        val playlist = store.find(id) ?: return
        store.remove(id)
        viewModelScope.launch {
            playlist.remoteId?.let { repository.deleteRemotePlaylist(it) }
        }
    }

    /** Takes one song out of one of this phone's playlists, and out of the account's copy. */
    fun removeSong(id: String, videoId: String) {
        store.removeSong(id, videoId)
        viewModelScope.launch {
            store.find(id)?.remoteId?.let { remote ->
                repository.removeFromRemotePlaylist(remote, listOf(videoId to ""))
            }
        }
    }

    /** Reorders a song in one of this phone's playlists. */
    fun moveSong(id: String, from: Int, to: Int) {
        store.moveSong(id, from, to)
    }

    fun collectionOf(playlist: UserPlaylist): Collection = playlist.toCollection()
}