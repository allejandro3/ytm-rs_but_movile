package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ytmrs.mobile.data.ArtistDetail
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.ui.components.Artwork
import com.ytmrs.mobile.ui.components.CollectionCard
import com.ytmrs.mobile.ui.components.DownloadButton
import com.ytmrs.mobile.ui.components.DownloadUi
import com.ytmrs.mobile.ui.components.ErrorState
import com.ytmrs.mobile.ui.components.LoadingState
import com.ytmrs.mobile.ui.components.SectionHeader
import com.ytmrs.mobile.ui.components.TrackRowActions
import com.ytmrs.mobile.ui.components.TrackQueueMenu
import com.ytmrs.mobile.ui.components.TrackRow

@Composable
fun ArtistScreen(
    viewModel: ArtistViewModel,
    currentTrackId: String?,
    onBack: () -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onOpenCollection: (Collection) -> Unit,
    onOpenAlbum: (Collection) -> Unit = onOpenCollection,
    downloads: DownloadUi = DownloadUi(),
    onDownload: (Track) -> Unit = {},
    onCancelDownload: (Track) -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
    actions: TrackRowActions = TrackRowActions({}, {}),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val detail = state.detail

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = str(R.string.back))
            }
            Text(
                text = str(R.string.artist),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
        }

        when {
            state.loading -> LoadingState(Modifier.weight(1f))
            state.error != null -> ErrorState(
                message = state.error ?: "Error",
                onRetry = viewModel::retry,
                modifier = Modifier.weight(1f),
            )
            detail != null -> ArtistContent(
                detail = detail,
                currentTrackId = currentTrackId,
                onPlay = onPlay,
                onOpenCollection = onOpenCollection,
                onOpenAlbum = onOpenAlbum,
                modifier = Modifier.weight(1f),
                downloads = downloads,
                onDownload = onDownload,
                onCancelDownload = onCancelDownload,
                onRemoveDownload = onRemoveDownload,
            )
        }
    }
}

@Composable
private fun ArtistContent(
    detail: ArtistDetail,
    currentTrackId: String?,
    onPlay: (List<Track>, Int) -> Unit,
    onOpenCollection: (Collection) -> Unit,
    onOpenAlbum: (Collection) -> Unit,
    modifier: Modifier = Modifier,
    downloads: DownloadUi = DownloadUi(),
    onDownload: (Track) -> Unit = {},
    onCancelDownload: (Track) -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
    actions: TrackRowActions = TrackRowActions({}, {}),
) {
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 30.dp)) {
        item { ArtistHeader(detail = detail, onPlay = onPlay) }

        if (detail.tracks.isNotEmpty()) {
            item { SectionHeader(title = str(R.string.popular_songs)) }
            items(detail.tracks, key = { "artist-track-${it.id}" }) { track ->
                TrackRow(
                    track = track,
                    onClick = {
                        onPlay(
                            detail.tracks,
                            detail.tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0),
                        )
                    },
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
                                onCancel = onCancelDownload,
                            )
                        }
                    },
                )
            }
        }

        if (detail.albums.isNotEmpty()) {
            item { SectionHeader(title = str(R.string.albums)) }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(detail.albums, key = { "artist-album-${it.url}" }) { album ->
                        CollectionCard(
                            collection = album,
                            onClick = { onOpenAlbum(album) },
                        )
                    }
                }
            }
        }

        if (detail.playlists.isNotEmpty()) {
            item { SectionHeader(title = "Playlists") }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(detail.playlists, key = { "artist-playlist-${it.url}" }) { playlist ->
                        CollectionCard(
                            collection = playlist,
                            onClick = { onOpenCollection(playlist) },
                        )
                    }
                }
            }
        }

        if (detail.tracks.isEmpty() && detail.albums.isEmpty() && detail.playlists.isEmpty()) {
            item {
                Text(
                    text = str(R.string.there_is_no_content_available_for_this_a),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp, vertical = 28.dp),
                )
            }
        }
    }
}

@Composable
private fun ArtistHeader(
    detail: ArtistDetail,
    onPlay: (List<Track>, Int) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(176.dp),
        ) {
            ArtistBanner(detail.banner)
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp),
            ) {
                Artwork(
                    url = detail.avatar,
                    modifier = Modifier
                        .padding(3.dp)
                        .size(106.dp),
                    cornerRadius = 53.dp,
                    contentDescription = detail.name,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = detail.name,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.verified) {
                Spacer(Modifier.width(5.dp))
                Icon(
                    Icons.Rounded.Verified,
                    contentDescription = str(R.string.verified),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        detail.subscriberLabel?.let { label ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (detail.description.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = detail.description.trim(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 28.dp),
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = { onPlay(detail.tracks, 0) },
                enabled = detail.tracks.isNotEmpty(),
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(str(R.string.play))
            }
            OutlinedButton(
                onClick = { onPlay(detail.tracks.shuffled(), 0) },
                enabled = detail.tracks.isNotEmpty(),
            ) {
                Icon(Icons.Rounded.Shuffle, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(str(R.string.shuffle))
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun ArtistBanner(url: String?) {
    val context = LocalContext.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(150.dp)
            .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                        MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ),
            ),
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(url)
                    .crossfade(true)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.7f,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                            ),
                        ),
                    ),
            )
        }
    }
}
