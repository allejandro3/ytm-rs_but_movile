package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.Account
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.SearchKind
import com.ytmrs.mobile.data.SearchResult
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.withoutExplicit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

/**
 * One row of the home screen. Rows that come from YouTube Music's own feed carry both songs
 * and albums/playlists; the fallback rows (used offline) only fill one of them through a search.
 */
data class HomeSection(
    val id: String,
    val title: String,
    val query: String? = null,
    val kind: SearchKind? = null,
    val songs: List<Track> = emptyList(),
    val collections: List<Collection> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as YtmApp
    private val repository = app.repository
    private val library = app.library
    private val prefs = app.prefs

    /** Null when signed out; the home banner and the settings account row read this. */
    val account: StateFlow<Account?> = app.session.account

    /** True when the user chose the local profile instead of a Google account. */
    val guest: StateFlow<Boolean> = app.localProfile.active

    private val _sections = MutableStateFlow(initialSections())
    val sections: StateFlow<List<HomeSection>> = _sections.asStateFlow()

    val recent: StateFlow<List<Track>> = library.recent

    private var generation = 0

    init {
        refresh()
    }

    /**
     * Loads the real YouTube Music home feed through InnerTube. When the user is signed in the
     * cookies make that feed personal; when signed out it is YouTube Music's anonymous feed.
     * Only if the request fails (offline, blocked) do we fall back to popular-artist searches.
     *
     * [force] also skips the five-minute in-memory copy: after a login, a sign-out, a channel
     * switch or a tap on Actualizar, replaying the previous identity's feed is not acceptable.
     */
    fun refresh(force: Boolean = false) {
        val run = ++generation
        _sections.value = initialSections()
        viewModelScope.launch {
            val feed = runCatching { repository.homeFeed(force) }.getOrNull()
            if (run != generation) return@launch
            if (!feed.isNullOrEmpty()) {
                _sections.value = feed.mapIndexed { index, section ->
                    HomeSection(
                        id = "feed-$index",
                        title = section.title,
                        songs = section.songs.withoutExplicit(prefs.filterExplicit.value),
                        collections = section.collections,
                        loading = false,
                    )
                }
                return@launch
            }
            loadFallback(run)
        }
    }

    private suspend fun loadFallback(run: Int) {
        val fresh = initialSections()
        _sections.value = fresh
        supervisorScope {
            fresh.forEach { section ->
                launch {
                    val query = section.query ?: return@launch
                    val kind = section.kind ?: return@launch
                    val result = runCatching { repository.search(query, kind) }
                    if (run != generation) return@launch
                    result.onSuccess { items ->
                        val songs = if (kind == SearchKind.SONGS) {
                            homeSongs(items)
                        } else {
                            emptyList()
                        }
                        val collections = if (kind == SearchKind.COLLECTIONS) {
                            items.filterIsInstance<SearchResult.CollectionItem>()
                                .map { it.collection }
                                .take(24)
                        } else {
                            emptyList()
                        }
                        updateSection(section.id) {
                            it.copy(
                                songs = songs,
                                collections = collections,
                                loading = false,
                                error = null,
                            )
                        }
                    }.onFailure { error ->
                        updateSection(section.id) {
                            it.copy(loading = false, error = error.message ?: str(R.string.network_error))
                        }
                    }
                }
            }
        }
    }

    private fun updateSection(id: String, transform: (HomeSection) -> HomeSection) {
        _sections.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private fun homeSongs(items: List<SearchResult>): List<Track> {
        val all = items.filterIsInstance<SearchResult.Song>().map { it.track }
        val clean = all.filter { track ->
            track.durationSeconds in 40..900 &&
                EXCLUDED_WORDS.none { word -> track.title.contains(word, ignoreCase = true) }
        }
        return (if (clean.size >= 6) clean else all.filter { it.durationSeconds in 30..1_800 })
            .withoutExplicit(prefs.filterExplicit.value)
            .take(24)
    }

    private fun initialSections(): List<HomeSection> {
        // Offline fallback: artist searches reliably return individual songs on YouTube Music,
        // while mood queries ("party hits", "lofi beats") mostly return hour-long mixes. Rotate
        // the artist pool by day so the fallback still changes without a server-side feed.
        val day = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
        val artists = ARTIST_POOL.shuffled(java.util.Random(day.toLong())).take(5)
        val songSections = artists.mapIndexed { index, artist ->
            HomeSection("artist-$index", artist, artist, SearchKind.SONGS)
        }
        return songSections + listOf(
            HomeSection("albums", str(R.string.albums_and_playlists), "best albums 2026", SearchKind.COLLECTIONS),
            HomeSection("discover", str(R.string.discover_something_new), "new music 2026", SearchKind.COLLECTIONS),
        )
    }

    companion object {
        private val ARTIST_POOL = listOf(
            "The Weeknd",
            "Bad Bunny",
            "Taylor Swift",
            "Dua Lipa",
            "Bruno Mars",
            "Billie Eilish",
            "Coldplay",
            "Ed Sheeran",
            "Adele",
            "SZA",
            "Karol G",
            "Daddy Yankee",
            "J Balvin",
            "Nirvana",
            "Bon Jovi",
            "Sabrina Carpenter",
            "Benson Boone",
            "Ariana Grande",
            "Rihanna",
            "Imagine Dragons",
        )

        private val EXCLUDED_WORDS = listOf(
            "full album",
            "greatest hits",
            "compilation",
            "playlist",
            "1 hour",
            "2 hours",
            "3 hours",
            "10 hours",
            "concierto completo",
            "full speech",
            "interview",
            "podcast",
        )
    }
}
