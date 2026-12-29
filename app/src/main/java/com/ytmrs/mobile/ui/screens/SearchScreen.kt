package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.CollectionType
import com.ytmrs.mobile.data.SearchKind
import com.ytmrs.mobile.data.SearchResult
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.ui.components.Artwork
import com.ytmrs.mobile.ui.components.DownloadButton
import com.ytmrs.mobile.ui.components.DownloadUi
import com.ytmrs.mobile.ui.components.EmptyState
import com.ytmrs.mobile.ui.components.ErrorState
import com.ytmrs.mobile.ui.components.LoadingState
import com.ytmrs.mobile.ui.components.TrackRowActions
import com.ytmrs.mobile.ui.components.TrackQueueMenu
import com.ytmrs.mobile.ui.components.TrackRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onPlay: (List<Track>, Int) -> Unit,
    onOpenCollection: (Collection) -> Unit,
    onOpenArtist: (SearchResult.Artist) -> Unit,
    focusRequest: Int = 0,
    downloads: DownloadUi = DownloadUi(),
    onDownload: (Track) -> Unit = {},
    onCancelDownload: (Track) -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
    actions: TrackRowActions = TrackRowActions({}, {}),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val searches by viewModel.searches.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val inputMethodManager = remember(view) {
        view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    }
    val hideKeyboard: () -> Unit = {
        keyboard?.hide()
        focusManager.clearFocus(force = true)
        inputMethodManager.hideSoftInputFromWindow(view.windowToken, 0)
    }

    LaunchedEffect(focusRequest) {
        if (focusRequest > 0) {
            try {
                focusRequester.requestFocus()
            } catch (_: IllegalStateException) {
                // The field may not be attached yet; focusing again is harmless.
            }
            keyboard?.show()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        TextField(
            value = state.query,
            onValueChange = viewModel::onQueryChange,
            placeholder = { Text(str(R.string.search_youtube_music)) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = viewModel::clear) {
                        Icon(Icons.Rounded.Close, contentDescription = str(R.string.clear))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(26.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    viewModel.search()
                    // The IME re-opens itself right after handling the search action, so hide
                    // it on the next beat instead of inside the action callback.
                    scope.launch {
                        delay(250)
                        hideKeyboard()
                    }
                },
            ),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .focusRequester(focusRequester),
        )

        if (!state.hasSearched && state.suggestions.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.suggestions) { suggestion ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                hideKeyboard()
                                viewModel.search(suggestion)
                            }
                            .padding(horizontal = 24.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(suggestion, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            return
        }

        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = state.kind == SearchKind.ALL,
                onClick = { viewModel.setKind(SearchKind.ALL) },
                label = { Text(str(R.string.all)) },
            )
            FilterChip(
                selected = state.kind == SearchKind.SONGS,
                onClick = { viewModel.setKind(SearchKind.SONGS) },
                label = { Text(str(R.string.songs)) },
            )
            FilterChip(
                selected = state.kind == SearchKind.ARTISTS,
                onClick = { viewModel.setKind(SearchKind.ARTISTS) },
                label = { Text(str(R.string.artists)) },
            )
            FilterChip(
                selected = state.kind == SearchKind.COLLECTIONS,
                onClick = { viewModel.setKind(SearchKind.COLLECTIONS) },
                label = { Text(str(R.string.albums_and_playlists)) },
            )
        }

        when {
            state.loading -> LoadingState(Modifier.weight(1f))
            state.error != null -> ErrorState(
                message = state.error ?: "Error",
                onRetry = { viewModel.search() },
                modifier = Modifier.weight(1f),
            )
            !state.hasSearched -> RecentSearches(
                searches = searches,
                onSearch = { viewModel.search(it) },
                modifier = Modifier.weight(1f),
            )
            state.results.isEmpty() -> EmptyState(
                icon = Icons.Rounded.SearchOff,
                title = str(R.string.no_results),
                message = str(R.string.try_another_song_artist_or_album_name),
                modifier = Modifier.weight(1f),
            )
            else -> SearchResults(
                results = state.results,
                onPlay = onPlay,
                onOpenCollection = onOpenCollection,
                onOpenArtist = onOpenArtist,
                modifier = Modifier.weight(1f),
                downloads = downloads,
                onDownload = onDownload,
                onCancelDownload = onCancelDownload,
                onRemoveDownload = onRemoveDownload,
                actions = actions,
            )
        }
    }
}

@Composable
private fun RecentSearches(
    searches: List<String>,
    onSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (searches.isEmpty()) {
        EmptyState(
            icon = Icons.Rounded.Search,
            title = str(R.string.find_your_music),
            message = str(R.string.find_songs_albums_artists_and_playlists),
            modifier = modifier,
        )
        return
    }
    LazyColumn(modifier, contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
        item {
            Text(
                str(R.string.recent_searches),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            )
        }
        items(searches) { query ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSearch(query) }
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(14.dp))
                Text(query, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun SearchResults(
    results: List<SearchResult>,
    onPlay: (List<Track>, Int) -> Unit,
    onOpenCollection: (Collection) -> Unit,
    onOpenArtist: (SearchResult.Artist) -> Unit,
    modifier: Modifier = Modifier,
    downloads: DownloadUi = DownloadUi(),
    onDownload: (Track) -> Unit = {},
    onCancelDownload: (Track) -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
    actions: TrackRowActions = TrackRowActions({}, {}),
) {
    val songs = results.filterIsInstance<SearchResult.Song>().map { it.track }
    LazyColumn(modifier, contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp)) {
        items(results) { result ->
            when (result) {
                is SearchResult.Song -> {
                    val index = songs.indexOfFirst { it.id == result.track.id }.coerceAtLeast(0)
                    TrackRow(
                        track = result.track,
                        onClick = { onPlay(songs, index) },
                        trailing = {
                            TrackQueueMenu(
                                track = result.track,
                                actions = actions,
                            )
                        },
                    )
                }
                is SearchResult.CollectionItem -> CollectionRow(
                    collection = result.collection,
                    onClick = { onOpenCollection(result.collection) },
                )
                is SearchResult.Artist -> Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenArtist(result) }
                        .padding(horizontal = 20.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(
                        url = result.thumbnail,
                        modifier = Modifier.size(52.dp),
                        cornerRadius = 26.dp,
                        contentDescription = result.name,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            result.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            str(R.string.artist),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        Icons.Rounded.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CollectionRow(
    collection: Collection,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            url = collection.thumbnail,
            modifier = Modifier.size(52.dp),
            cornerRadius = 6.dp,
            contentDescription = collection.title,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                collection.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append(
                        when (collection.type) {
                            CollectionType.ALBUM -> str(R.string.album_2)
                            CollectionType.MIX -> "Mix"
                            CollectionType.PLAYLIST -> "Playlist"
                        },
                    )
                    if (collection.subtitle.isNotBlank()) append(" · ${collection.subtitle}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            if (collection.type == CollectionType.ALBUM) Icons.Rounded.Album else Icons.AutoMirrored.Rounded.PlaylistPlay,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
