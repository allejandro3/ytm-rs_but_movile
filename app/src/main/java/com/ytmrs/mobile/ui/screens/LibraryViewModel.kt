package com.ytmrs.mobile.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.DownloadEntry
import com.ytmrs.mobile.data.DownloadProgress
import com.ytmrs.mobile.data.SearchResult
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.UserPlaylist
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val library = (application as YtmApp).library
    private val downloads = (application as YtmApp).downloads
    private val librarySync = (application as YtmApp).librarySync
    private val playlistsStore = (application as YtmApp).playlists
    private val repository = (application as YtmApp).repository

    val liked: StateFlow<List<Track>> = library.liked
    val recent: StateFlow<List<Track>> = library.recent
    val playlists: StateFlow<List<Collection>> = library.playlists
    /** The playlists made in this app: created here and, with an account, mirrored on it. */
    val myPlaylists: StateFlow<List<UserPlaylist>> = playlistsStore.playlists
    val searches: StateFlow<List<String>> = library.searches

    /** The account's albums and artists, read when their tab is opened. Null until then. */
    private val _albums = MutableStateFlow<Result<List<Collection>>?>(null)
    val albums: StateFlow<Result<List<Collection>>?> = _albums.asStateFlow()
    private val _artists = MutableStateFlow<Result<List<SearchResult.Artist>>?>(null)
    val artists: StateFlow<Result<List<SearchResult.Artist>>?> = _artists.asStateFlow()

    fun loadAlbums(force: Boolean = false) = loadTab(_albums, force) { repository.accountAlbums() }

    fun loadArtists(force: Boolean = false) = loadTab(_artists, force) { repository.accountArtists() }

    private fun <T> loadTab(
        into: MutableStateFlow<Result<List<T>>?>,
        force: Boolean,
        read: suspend () -> List<T>,
    ) {
        if (!signedIn) {
            into.value = Result.success(emptyList())
            return
        }
        // An empty or failed answer is asked again; a list already read waits for the button.
        if (!force && !into.value?.getOrNull().isNullOrEmpty()) return
        into.value = null
        viewModelScope.launch { into.value = runCatching { read() } }
    }

    /** What belonged to the account that was signed in, so another one does not see it. */
    fun onSessionChanged() {
        _albums.value = null
        _artists.value = null
    }

    /** True when the library is being read from the account. */
    val syncing: StateFlow<Boolean> = librarySync.syncing
    val syncError: StateFlow<String?> = librarySync.error
    val syncedAt: StateFlow<Long> = librarySync.syncedAt
    val signedIn: Boolean get() = librarySync.signedIn

    val downloaded: StateFlow<List<DownloadEntry>> = downloads.songs
    val downloadProgress: StateFlow<Map<String, DownloadProgress>> = downloads.progress
    val downloadBytes: StateFlow<Long> = downloads.totalBytes

    init {
        // The account's library is read once per opening, so the phone's copy (the one the
        // library lists show) is not a month old. A guest or a signed-out user is skipped.
        if (signedIn) sync()
    }

    /** Reads the account's Me gusta and playlists into the phone's copy. */
    fun sync() {
        if (!signedIn) return
        viewModelScope.launch { librarySync.sync() }
    }

    /** Toggles Me gusta here and, when there is a session, on the account too. */
    fun toggleLiked(track: Track) {
        viewModelScope.launch { librarySync.toggleLike(track) }
    }

    fun togglePlaylist(collection: Collection) {
        viewModelScope.launch { librarySync.togglePlaylist(collection) }
    }

    fun clearRecent() = library.clearRecent()
    fun clearSearches() = library.clearSearches()
    fun clearAll() {
        library.clearAll()
        downloads.songs.value.forEach { downloads.remove(it.id) }
    }

    fun removeDownload(id: String) = downloads.remove(id)
}