package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.ExploreFeed
import com.ytmrs.mobile.data.FeedSection
import com.ytmrs.mobile.data.Mood
import com.ytmrs.mobile.data.SearchResult
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.withoutExplicit
import com.ytmrs.mobile.ui.components.Artwork
import com.ytmrs.mobile.ui.components.CollectionCard
import com.ytmrs.mobile.ui.components.ErrorState
import com.ytmrs.mobile.ui.components.LoadingState
import com.ytmrs.mobile.ui.components.SectionHeader
import com.ytmrs.mobile.ui.components.TrackCard
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExploreUiState(
    val feed: ExploreFeed? = null,
    val error: String? = null,
    /** The mood or genre open, when one is, and its lists once they are in. */
    val mood: Mood? = null,
    val moodSections: List<FeedSection>? = null,
    val moodError: String? = null,
)

class ExploreViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as YtmApp
    private val _state = MutableStateFlow(ExploreUiState())
    val state: StateFlow<ExploreUiState> = _state.asStateFlow()

    private var loading: Job? = null
    private var moodJob: Job? = null

    /** Asked when the tab is first opened, not with the app: most days nobody goes there. */
    fun load(force: Boolean = false) {
        if (loading?.isActive == true || (!force && _state.value.feed != null)) return
        _state.update { it.copy(error = null) }
        loading = viewModelScope.launch {
            runCatching { app.repository.explore() }
                .onSuccess { feed -> _state.update { it.copy(feed = feed) } }
                .onFailure {
                    _state.update { it.copy(error = str(R.string.could_not_load_explore_check_your_connec)) }
                }
        }
    }

    fun openMood(mood: Mood) {
        moodJob?.cancel()
        _state.update { it.copy(mood = mood, moodSections = null, moodError = null) }
        moodJob = viewModelScope.launch {
            runCatching { app.repository.mood(mood.params) }
                .onSuccess { sections ->
                    val filter = app.prefs.filterExplicit.value
                    val shown = sections.map { it.copy(songs = it.songs.withoutExplicit(filter)) }
                    _state.update {
                        if (it.mood != mood) it else it.copy(moodSections = shown)
                    }
                }
                .onFailure {
                    _state.update {
                        if (it.mood != mood) it else it.copy(moodError = str(R.string.could_not_load, mood.title))
                    }
                }
        }
    }

    fun closeMood() {
        moodJob?.cancel()
        _state.update { it.copy(mood = null, moodSections = null, moodError = null) }
    }
}

/** New albums, the country's charts, and the moods and genres of YouTube Music. */
@Composable
fun ExploreScreen(
    viewModel: ExploreViewModel,
    onOpenCollection: (Collection) -> Unit,
    onOpenArtist: (SearchResult.Artist) -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.load() }

    val mood = state.mood
    if (mood != null) {
        BackHandler { viewModel.closeMood() }
        MoodPage(mood, state, viewModel, onOpenCollection, onPlay)
        return
    }

    val feed = state.feed
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Text(
            str(R.string.explore),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 6.dp),
        )
        when {
            feed != null -> LazyColumn(
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (feed.albums.isNotEmpty()) {
                    collectionsRow(str(R.string.new_albums_and_singles), feed.albums, onOpenCollection)
                }
                feed.moods.forEach { group ->
                    item(key = "h-${group.title}") { SectionHeader(title = group.title) }
                    item(key = "g-${group.title}") { MoodGrid(group.moods, viewModel::openMood) }
                }
                feedSections(feed.charts, onOpenCollection, onPlay)
                if (feed.artists.isNotEmpty()) {
                    item { SectionHeader(title = str(R.string.top_artists)) }
                    item { ArtistsRow(feed.artists, onOpenArtist) }
                }
            }
            state.error != null -> ErrorState(
                message = state.error.orEmpty(),
                onRetry = { viewModel.load(force = true) },
            )
            else -> LoadingState()
        }
    }
}

@Composable
private fun MoodPage(
    mood: Mood,
    state: ExploreUiState,
    viewModel: ExploreViewModel,
    onOpenCollection: (Collection) -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = viewModel::closeMood) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = str(R.string.back))
            }
            Text(mood.title, style = MaterialTheme.typography.titleLarge)
        }
        val sections = state.moodSections
        when {
            state.moodError != null -> ErrorState(
                message = state.moodError,
                onRetry = { viewModel.openMood(mood) },
            )
            sections == null -> LoadingState()
            sections.isEmpty() -> ErrorState(
                message = str(R.string.youtube_music_has_nothing_here_right_now),
                onRetry = { viewModel.openMood(mood) },
            )
            else -> LazyColumn(
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) { feedSections(sections, onOpenCollection, onPlay) }
        }
    }
}

private fun LazyListScope.feedSections(
    sections: List<FeedSection>,
    onOpenCollection: (Collection) -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
) {
    sections.forEach { section ->
        if (section.songs.isNotEmpty()) {
            item { SectionHeader(title = section.title) }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(section.songs, key = { it.id }) { track ->
                        TrackCard(
                            track = track,
                            onClick = { onPlay(section.songs, section.songs.indexOf(track)) },
                        )
                    }
                }
            }
        }
        if (section.collections.isNotEmpty()) {
            collectionsRow(section.title, section.collections, onOpenCollection)
        }
    }
}

private fun LazyListScope.collectionsRow(
    title: String,
    collections: List<Collection>,
    onOpenCollection: (Collection) -> Unit,
) {
    item { SectionHeader(title = title) }
    item {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(collections, key = { it.url }) { collection ->
                CollectionCard(collection = collection, onClick = { onOpenCollection(collection) })
            }
        }
    }
}

/** The moods in three rows that scroll together, each with the stripe of its color. */
@Composable
private fun MoodGrid(moods: List<Mood>, onOpen: (Mood) -> Unit) {
    LazyHorizontalGrid(
        rows = GridCells.Fixed(3),
        modifier = Modifier
            .fillMaxWidth()
            .height(168.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(moods, key = { it.params }) { mood ->
            Row(
                Modifier
                    .width(170.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onOpen(mood) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(6.dp)
                        .fillMaxHeight()
                        .background(Color(mood.color)),
                )
                Text(
                    mood.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun ArtistsRow(
    artists: List<SearchResult.Artist>,
    onOpen: (SearchResult.Artist) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(artists, key = { it.url }) { artist ->
            Column(
                Modifier
                    .width(110.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onOpen(artist) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Artwork(
                    url = artist.thumbnail,
                    modifier = Modifier.size(110.dp),
                    cornerRadius = 55.dp,
                    contentDescription = artist.name,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    artist.name,
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
