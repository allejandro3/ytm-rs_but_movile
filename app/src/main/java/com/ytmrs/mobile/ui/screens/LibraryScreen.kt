package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.CollectionType
import com.ytmrs.mobile.data.DownloadEntry
import com.ytmrs.mobile.data.SearchResult
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.UserPlaylist
import com.ytmrs.mobile.data.formatBytes
import com.ytmrs.mobile.data.songCountLabel
import com.ytmrs.mobile.data.toCollection
import com.ytmrs.mobile.ui.components.Artwork
import com.ytmrs.mobile.ui.components.DownloadButton
import com.ytmrs.mobile.ui.components.DownloadUi
import com.ytmrs.mobile.ui.components.EmptyState
import com.ytmrs.mobile.ui.components.ErrorState
import com.ytmrs.mobile.ui.components.LoadingState
import com.ytmrs.mobile.ui.components.TrackRowActions
import com.ytmrs.mobile.ui.components.TrackQueueMenu
import com.ytmrs.mobile.ui.components.TrackRow

private enum class LibraryTab(private val labelRes: Int?) {
    LIKED(R.string.liked),
    RECENT(R.string.recent),
    DOWNLOADS(R.string.downloads),
    PLAYLISTS(null),
    ALBUMS(R.string.albums),
    ARTISTS(R.string.artists),
    ;

    val label: String get() = labelRes?.let { str(it) } ?: "Playlists"
}

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    currentTrackId: String?,
    downloads: DownloadUi,
    onPlay: (List<Track>, Int) -> Unit,
    onDownload: (Track) -> Unit,
    onCancelDownload: (Track) -> Unit,
    onRemoveDownload: (Track) -> Unit,
    onOpenCollection: (Collection) -> Unit,
    onOpenSettings: () -> Unit,
    actions: TrackRowActions = TrackRowActions({}, {}),
    onExportAll: (List<DownloadEntry>) -> Unit = {},
    onOpenArtist: (SearchResult.Artist) -> Unit = {},
) {
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val artists by viewModel.artists.collectAsStateWithLifecycle()
    val liked by viewModel.liked.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val myPlaylists by viewModel.myPlaylists.collectAsStateWithLifecycle()
    val downloaded by viewModel.downloaded.collectAsStateWithLifecycle()
    val downloadBytes by viewModel.downloadBytes.collectAsStateWithLifecycle()
    val syncing by viewModel.syncing.collectAsStateWithLifecycle()
    val syncedAt by viewModel.syncedAt.collectAsStateWithLifecycle()
    val syncError by viewModel.syncError.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(LibraryTab.LIKED) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                str(R.string.your_library),
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.weight(1f),
            )
            // With a session the phone's copy follows the account: say when it was last read
            // and let the user ask for it again. Signed out, there is nothing to ask.
            if (syncing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
            } else if (viewModel.signedIn) {
                IconButton(onClick = viewModel::sync) {
                    Icon(Icons.Rounded.Sync, contentDescription = str(R.string.sync_with_account))
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = str(R.string.settings))
            }
        }

        val syncNote = when {
            viewModel.signedIn && syncing -> str(R.string.syncing_with_your_account)
            viewModel.signedIn && syncedAt > 0L ->
                str(R.string.synced_with_account, syncHour(syncedAt))
            viewModel.signedIn ->
                str(R.string.tap_sync_to_bring_in_your_account_s_like)
            else -> str(R.string.no_account_your_library_stays_on_the_pho)
        }
        Text(
            syncNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
        )
        if (syncError != null) {
            Text(
                syncError.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
        }

        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryTab.entries.forEach { item ->
                FilterChip(
                    selected = tab == item,
                    onClick = { tab = item },
                    label = { Text(item.label) },
                )
            }
        }

        LaunchedEffect(tab, viewModel.signedIn) {
            when (tab) {
                LibraryTab.ALBUMS -> viewModel.loadAlbums()
                LibraryTab.ARTISTS -> viewModel.loadArtists()
                else -> Unit
            }
        }

        when (tab) {
            LibraryTab.ALBUMS -> AccountList(
                result = albums,
                signedIn = viewModel.signedIn,
                emptyTitle = str(R.string.no_saved_albums),
                onRetry = { viewModel.loadAlbums(force = true) },
                modifier = Modifier.weight(1f),
                key = { it.url },
            ) { album ->
                AccountRow(album.title, album.subtitle, album.thumbnail, round = false) {
                    onOpenCollection(album)
                }
            }
            LibraryTab.ARTISTS -> AccountList(
                result = artists,
                signedIn = viewModel.signedIn,
                emptyTitle = str(R.string.no_artists),
                onRetry = { viewModel.loadArtists(force = true) },
                modifier = Modifier.weight(1f),
                key = { it.url },
            ) { artist ->
                AccountRow(artist.name, str(R.string.artist), artist.thumbnail, round = true) {
                    onOpenArtist(artist)
                }
            }
            LibraryTab.LIKED -> TrackList(
                tracks = liked,
                likedIds = liked.map { it.id }.toSet(),
                currentTrackId = currentTrackId,
                emptyTitle = str(R.string.you_haven_t_liked_anything_yet),
                emptyMessage = str(R.string.tap_the_heart_in_the_player_to_save_song),
                onPlay = onPlay,
                onToggleLike = viewModel::toggleLiked,
                modifier = Modifier.weight(1f),
                downloads = downloads,
                onDownload = onDownload,
                onCancel = onCancelDownload,
                onRemoveDownload = onRemoveDownload,
                actions = actions,
            )
            LibraryTab.RECENT -> TrackList(
                tracks = recent,
                likedIds = liked.map { it.id }.toSet(),
                currentTrackId = currentTrackId,
                emptyTitle = str(R.string.no_history_yet),
                emptyMessage = str(R.string.the_songs_you_play_will_show_up_here),
                onPlay = onPlay,
                onToggleLike = viewModel::toggleLiked,
                modifier = Modifier.weight(1f),
                onClear = viewModel::clearRecent,
                downloads = downloads,
                onDownload = onDownload,
                onCancel = onCancelDownload,
                onRemoveDownload = onRemoveDownload,
                actions = actions,
            )
            LibraryTab.DOWNLOADS -> DownloadedSongs(
                songs = downloaded,
                totalBytes = downloadBytes,
                currentTrackId = currentTrackId,
                onPlay = onPlay,
                onRemove = onRemoveDownload,
                modifier = Modifier.weight(1f),
                actions = actions,
                onExportAll = onExportAll,
            )
            LibraryTab.PLAYLISTS -> SavedPlaylists(
                playlists = playlists,
                mine = myPlaylists,
                onOpenCollection = onOpenCollection,
                onTogglePlaylist = viewModel::togglePlaylist,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TrackList(
    tracks: List<Track>,
    likedIds: Set<String>,
    currentTrackId: String?,
    emptyTitle: String,
    emptyMessage: String,
    onPlay: (List<Track>, Int) -> Unit,
    onToggleLike: (Track) -> Unit,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
    downloads: DownloadUi = DownloadUi(),
    onDownload: (Track) -> Unit = {},
    onCancel: (Track) -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
    actions: TrackRowActions = TrackRowActions({}, {}),
) {
    if (tracks.isEmpty()) {
        EmptyState(
            icon = Icons.Rounded.LibraryMusic,
            title = emptyTitle,
            message = emptyMessage,
            modifier = modifier,
        )
        return
    }
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = songCountLabel(tracks.size),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (onClear != null) {
                    Text(
                        str(R.string.clear),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable(onClick = onClear)
                            .padding(8.dp),
                    )
                }
                FilledTonalIconButton(onClick = { onPlay(tracks, 0) }) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = str(R.string.play_all))
                }
            }
        }
        items(tracks, key = { it.id }) { track ->
            TrackRow(
                track = track,
                onClick = { onPlay(tracks, tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)) },
                isCurrent = currentTrackId == track.id,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TrackQueueMenu(
                            track = track,
                            actions = actions,
                        )
                        DownloadButton(
                            track = track,
                            downloads = downloads,
                            onDownload = onDownload,
                            onRemove = onRemoveDownload,
                            onCancel = onCancel,
                        )
                        IconButton(onClick = { onToggleLike(track) }) {
                            Icon(
                                if (track.id in likedIds) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = str(R.string.liked),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun DownloadedSongs(
    songs: List<DownloadEntry>,
    totalBytes: Long,
    currentTrackId: String?,
    onPlay: (List<Track>, Int) -> Unit,
    onRemove: (Track) -> Unit,
    modifier: Modifier = Modifier,
    actions: TrackRowActions = TrackRowActions({}, {}),
    onExportAll: (List<DownloadEntry>) -> Unit = {},
) {
    val tracks = songs.map { it.toTrack() }
    if (songs.isEmpty()) {
        EmptyState(
            icon = Icons.Rounded.Download,
            title = str(R.string.no_downloads),
            message = str(R.string.tap_the_download_arrow_next_to_any_song),
            modifier = modifier,
        )
        return
    }
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = str(R.string.on_this_device, formatBytes(totalBytes)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                IconButton(onClick = { onExportAll(songs) }) {
                    Icon(
                        Icons.Rounded.FileDownload,
                        contentDescription = str(R.string.export_all_to_music),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalIconButton(onClick = { onPlay(tracks, 0) }) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = str(R.string.play_all))
                }
            }
        }
        items(songs, key = { it.id }) { entry ->
            val track = entry.toTrack()
            TrackRow(
                track = track,
                onClick = { onPlay(tracks, songs.indexOfFirst { it.id == entry.id }.coerceAtLeast(0)) },
                isCurrent = currentTrackId == entry.id,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TrackQueueMenu(
                            track = track,
                            actions = actions,
                        )
                        IconButton(onClick = { onRemove(track) }) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = str(R.string.delete_download),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        }
    }
}

/**
 * The playlists tab: the ones made in this app first (the only ones there are when nobody is
 * signed in), then the playlists saved from the account.
 */
@Composable
private fun SavedPlaylists(
    playlists: List<Collection>,
    mine: List<UserPlaylist>,
    onOpenCollection: (Collection) -> Unit,
    onTogglePlaylist: (Collection) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (playlists.isEmpty() && mine.isEmpty()) {
        EmptyState(
            icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
            title = str(R.string.no_playlists),
            message = str(R.string.create_one_from_the_menu_of_any_song_or),
            modifier = modifier,
        )
        return
    }
    LazyColumn(modifier, contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp)) {
        if (mine.isNotEmpty()) {
            item {
                Text(
                    text = str(R.string.my_playlists),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            items(mine, key = { it.id }) { playlist ->
                val collection = playlist.toCollection()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenCollection(collection) }
                        .padding(horizontal = 20.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(
                        url = collection.thumbnail,
                        modifier = Modifier.size(54.dp),
                        cornerRadius = 7.dp,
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
                            songCountLabel(playlist.tracks.size) +
                                if (playlist.isMirrored) str(R.string.in_your_account) else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Rounded.PlaylistAdd,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (playlists.isNotEmpty()) {
            item {
                Text(
                    text = str(R.string.saved_from_your_account),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
        items(playlists, key = { it.url }) { collection ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onOpenCollection(collection) }
                    .padding(horizontal = 20.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(
                    url = collection.thumbnail,
                    modifier = Modifier.size(54.dp),
                    cornerRadius = 7.dp,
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
                        when (collection.type) {
                            CollectionType.ALBUM -> str(R.string.album_2)
                            CollectionType.MIX -> "Mix"
                            CollectionType.PLAYLIST -> "Playlist"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { onTogglePlaylist(collection) }) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = str(R.string.remove_from_library),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/** A list that is only on the account: loading, unread, empty or there. */
@Composable
private fun <T> AccountList(
    result: Result<List<T>>?,
    signedIn: Boolean,
    emptyTitle: String,
    onRetry: () -> Unit,
    modifier: Modifier,
    key: (T) -> Any,
    row: @Composable (T) -> Unit,
) {
    val list = result?.getOrNull()
    when {
        !signedIn -> EmptyState(
            icon = Icons.Rounded.LibraryMusic,
            title = emptyTitle,
            message = str(R.string.sign_in_in_settings_to_see_those_from_yo),
            modifier = modifier,
        )
        result == null -> LoadingState(modifier)
        list == null -> ErrorState(
            message = str(R.string.could_not_read_from_your_account),
            onRetry = onRetry,
            modifier = modifier,
        )
        list.isEmpty() -> EmptyState(
            icon = Icons.Rounded.LibraryMusic,
            title = emptyTitle,
            message = str(R.string.what_you_save_in_youtube_music_will_show),
            modifier = modifier,
        )
        else -> LazyColumn(modifier, contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp)) {
            items(list, key = key) { row(it) }
        }
    }
}

@Composable
private fun AccountRow(
    title: String,
    subtitle: String,
    thumbnail: String?,
    round: Boolean,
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
            url = thumbnail,
            modifier = Modifier.size(54.dp),
            cornerRadius = if (round) 27.dp else 7.dp,
            contentDescription = title,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** "14:32" of the moment [millis] refers to, for the "Sincronizado a las" note. */
private fun syncHour(millis: Long): String {
    val calendar = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val hour = "%02d".format(calendar.get(java.util.Calendar.HOUR_OF_DAY))
    val minute = "%02d".format(calendar.get(java.util.Calendar.MINUTE))
    return "$hour:$minute"
}
