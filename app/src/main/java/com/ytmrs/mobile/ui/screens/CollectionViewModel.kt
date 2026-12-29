package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.CollectionType
import com.ytmrs.mobile.data.PlaylistDetail
import com.ytmrs.mobile.data.localPlaylistIdOf
import com.ytmrs.mobile.data.playlistIdOfUrl
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class CollectionUiState(
    val loading: Boolean = false,
    val detail: PlaylistDetail? = null,
    val error: String? = null,
    /**
     * The id of one of this phone's own playlists, when that is what is open: its songs can
     * be taken out and the playlist itself renamed and deleted.
     */
    val localId: String? = null,
    /** That playlist also exists on the account, so deleting it goes there too. */
    val mirrored: Boolean = false,
) {
    /** One of the user's own, on the phone or on the account: its songs and name are theirs. */
    val editable: Boolean get() = localId != null || detail?.editable == true
}

class CollectionViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as YtmApp).repository
    private val library = (application as YtmApp).library
    private val librarySync = (application as YtmApp).librarySync
    private val playlists = (application as YtmApp).playlists

    private val _state = MutableStateFlow(CollectionUiState())
    val state: StateFlow<CollectionUiState> = _state.asStateFlow()

    val saved: StateFlow<List<Collection>> = library.playlists

    private var currentUrl: String? = null

    /** Follows the phone's playlist that is open; it must stop when another one opens. */
    private var following: Job? = null

    /** Edits reach the account in the order they were made: each one counts on the last. */
    private val edits = Mutex()

    /** What to say when the account does not take a change. */
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    fun load(url: String, force: Boolean = false) {
        if (!force && currentUrl == url && _state.value.detail != null) return
        currentUrl = url
        following?.cancel()
        _state.value = CollectionUiState(loading = true)
        val localId = localPlaylistIdOf(url)
        if (localId != null) {
            loadLocal(localId)
            return
        }
        val playlistId = playlistIdOfUrl(url)
        val matchingLocal = playlistId?.let { id ->
            playlists.playlists.value.firstOrNull { it.remoteId == id }
        }
        if (matchingLocal != null) {
            loadLocal(matchingLocal.id)
            return
        }
        viewModelScope.launch {
            runCatching { repository.playlist(url) }
                .onSuccess { detail ->
                    if (currentUrl == url) _state.value = CollectionUiState(detail = detail)
                }
                .onFailure { error ->
                    if (currentUrl == url) {
                        _state.value = CollectionUiState(
                            error = error.message ?: str(R.string.could_not_load_this_collection),
                        )
                    }
                }
        }
    }

    /**
     * Shows one of this phone's playlists and keeps following it: taking a song out changes
     * the playlist, and the screen open on it has to show that at once.
     */
    private fun loadLocal(id: String) {
        following = viewModelScope.launch {
            playlists.playlists.collect { list ->
                val playlist = list.firstOrNull { it.id == id } ?: run {
                    // Deleted while it was open: there is nothing left to show.
                    if (currentUrl != null) {
                        _state.value = CollectionUiState(error = str(R.string.this_playlist_no_longer_exists))
                    }
                    return@collect
                }
                if (currentUrl == null) return@collect
                _state.value = CollectionUiState(
                    detail = PlaylistDetail(
                        url = playlist.url,
                        title = playlist.name,
                        subtitle = str(R.string.my_playlist),
                        thumbnail = playlist.tracks.firstOrNull()?.thumbnail,
                        type = CollectionType.PLAYLIST,
                        tracks = playlist.tracks,
                    ),
                    localId = id,
                    mirrored = playlist.isMirrored,
                )
            }
        }
    }

    fun retry() {
        currentUrl?.let { load(it, force = true) }
    }

    fun clear() {
        currentUrl = null
        following?.cancel()
        _state.value = CollectionUiState()
    }

    /** Removes a non-existent or un-saved playlist from local storage or saved library. */
    fun removeFromLibrary() {
        val url = currentUrl ?: return
        val localId = localPlaylistIdOf(url)
        if (localId != null) {
            playlists.remove(localId)
        } else {
            val col = library.playlists.value.firstOrNull { it.url == url }
            if (col != null) {
                viewModelScope.launch {
                    librarySync.togglePlaylist(col)
                }
            } else {
                library.togglePlaylist(
                    Collection(
                        url = url,
                        title = _state.value.detail?.title ?: "Playlist",
                        subtitle = "",
                        thumbnail = null,
                        type = CollectionType.PLAYLIST,
                    ),
                )
            }
        }
        clear()
    }

    fun toggleSave() {
        val detail = _state.value.detail ?: return
        // One of this phone's own playlists is not saved anywhere: it is already here.
        if (_state.value.localId != null) return
        viewModelScope.launch {
            librarySync.togglePlaylist(
                Collection(
                    url = detail.url,
                    title = detail.title,
                    subtitle = detail.subtitle,
                    thumbnail = detail.thumbnail,
                    type = detail.type,
                    count = detail.tracks.size.toLong(),
                ),
            )
        }
    }

    /** Moves a song to [toIndex]: here at once, and on the account's copy afterwards. */
    fun moveTrack(fromIndex: Int, toIndex: Int) {
        val state = _state.value
        val detail = state.detail ?: return
        if (fromIndex !in detail.tracks.indices || toIndex !in detail.tracks.indices) return
        val track = detail.tracks[fromIndex]
        val moved = detail.tracks.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        if (state.localId != null) {
            playlists.moveSong(state.localId, fromIndex, toIndex)
            val remoteId = playlists.find(state.localId)?.remoteId ?: return
            val after = moved.drop(toIndex + 1).map { it.id }
            send { repository.moveInMirroredPlaylist(remoteId, track.id, after) }
        } else {
            val id = ownRemoteId() ?: return
            show(detail.copy(tracks = moved))
            // YouTube places a song before another one, or at the end when there is none.
            send { repository.moveInRemotePlaylist(id, track, moved.getOrNull(toIndex + 1)) }
        }
    }

    /** Takes one entry out of the account playlist that is open. */
    fun removeRemoteTrack(index: Int) {
        val detail = _state.value.detail ?: return
        val id = ownRemoteId() ?: return
        val track = detail.tracks.getOrNull(index) ?: return
        show(detail.copy(tracks = detail.tracks - track))
        send { repository.removeFromRemotePlaylist(id, listOf(track.id to track.setVideoId.orEmpty())) }
    }

    fun renameRemote(name: String) {
        val detail = _state.value.detail ?: return
        val id = ownRemoteId() ?: return
        show(detail.copy(title = name))
        send {
            repository.renameRemotePlaylist(id, name).also { ok ->
                if (ok) library.renamePlaylist(detail.url, name)
            }
        }
    }

    /** Deletes the account playlist that is open; it leaves the library once YouTube says so. */
    fun deleteRemote() {
        val detail = _state.value.detail ?: return
        val id = ownRemoteId() ?: return
        send {
            repository.deleteRemotePlaylist(id).also { ok ->
                if (ok) library.playlists.value.firstOrNull { it.url == detail.url }
                    ?.let(library::togglePlaylist)
            }
        }
    }

    /** The id of the open playlist when it is one of the account's own. */
    private fun ownRemoteId(): String? = _state.value.detail
        ?.takeIf { it.editable }
        ?.let { playlistIdOfUrl(it.url) }

    private fun show(detail: PlaylistDetail) {
        _state.value = _state.value.copy(detail = detail)
    }

    /**
     * Sends a change already shown on screen. When the account does not take it the playlist
     * is read again, so what is on screen is what the account really has.
     */
    private fun send(change: suspend () -> Boolean) {
        val url = currentUrl
        viewModelScope.launch {
            if (edits.withLock { change() }) return@launch
            _notices.emit(str(R.string.your_youtube_music_account_did_not_accep))
            if (url != null && currentUrl == url && _state.value.localId == null) {
                load(url, force = true)
            }
        }
    }
}