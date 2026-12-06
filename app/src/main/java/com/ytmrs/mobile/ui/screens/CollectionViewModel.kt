package com.ytmrs.mobile.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.CollectionType
import com.ytmrs.mobile.data.PlaylistDetail
import com.ytmrs.mobile.data.localPlaylistIdOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
)

class CollectionViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as YtmApp).repository
    private val library = (application as YtmApp).library
    private val librarySync = (application as YtmApp).librarySync
    private val playlists = (application as YtmApp).playlists

    private val _state = MutableStateFlow(CollectionUiState())
    val state: StateFlow<CollectionUiState> = _state.asStateFlow()

    val saved: StateFlow<List<Collection>> = library.playlists

    private var currentUrl: String? = null

    fun load(url: String, force: Boolean = false) {
        if (!force && currentUrl == url && _state.value.detail != null) return
        currentUrl = url
        _state.value = CollectionUiState(loading = true)
        val localId = localPlaylistIdOf(url)
        if (localId != null) {
            loadLocal(localId)
            return
        }
        val playlistId = com.ytmrs.mobile.data.playlistIdOfUrl(url)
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
                            error = error.message ?: "No se pudo cargar esta colección.",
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
        viewModelScope.launch {
            playlists.playlists.collect { list ->
                val playlist = list.firstOrNull { it.id == id } ?: run {
                    // Deleted while it was open: there is nothing left to show.
                    if (currentUrl != null) {
                        _state.value = CollectionUiState(error = "Esta playlist ya no existe.")
                    }
                    return@collect
                }
                if (currentUrl == null) return@collect
                _state.value = CollectionUiState(
                    detail = PlaylistDetail(
                        url = playlist.url,
                        title = playlist.name,
                        subtitle = "Mi playlist",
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

    fun moveTrack(fromIndex: Int, toIndex: Int) {
        val detail = _state.value.detail ?: return
        if (fromIndex !in detail.tracks.indices || toIndex !in detail.tracks.indices) return
        val localId = _state.value.localId
        if (localId != null) {
            playlists.moveSong(localId, fromIndex, toIndex)
            val userPl = playlists.find(localId)
            val remoteId = userPl?.remoteId
            if (!remoteId.isNullOrBlank()) {
                val trackToMove = detail.tracks.getOrNull(fromIndex)
                val setVideoId = trackToMove?.setVideoId
                if (!setVideoId.isNullOrBlank()) {
                    val successorTrack = if (toIndex < detail.tracks.lastIndex) {
                        detail.tracks.getOrNull(toIndex + 1)
                    } else null
                    viewModelScope.launch {
                        repository.reorderRemotePlaylist(remoteId, setVideoId, successorTrack?.setVideoId)
                    }
                }
            }
        } else {
            val playlistId = repository.playlistIdOf(Collection(detail.url, detail.title, detail.subtitle, detail.thumbnail, detail.type))
            if (playlistId != null) {
                val trackToMove = detail.tracks.getOrNull(fromIndex)
                val setVideoId = trackToMove?.setVideoId
                if (!setVideoId.isNullOrBlank()) {
                    val successorTrack = if (toIndex < detail.tracks.lastIndex) {
                        detail.tracks.getOrNull(toIndex + 1)
                    } else null
                    val updatedTracks = detail.tracks.toMutableList().apply {
                        add(toIndex, removeAt(fromIndex))
                    }
                    _state.value = _state.value.copy(detail = detail.copy(tracks = updatedTracks))
                    viewModelScope.launch {
                        repository.reorderRemotePlaylist(playlistId, setVideoId, successorTrack?.setVideoId)
                    }
                }
            }
        }
    }
}