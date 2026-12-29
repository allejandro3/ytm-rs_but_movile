package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import com.ytmrs.mobile.data.LyricsUiState
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.getHighResThumbnailUrl
import com.ytmrs.mobile.data.songCountLabel
import com.ytmrs.mobile.data.formatDuration
import com.ytmrs.mobile.playback.PlayerUiState
import com.ytmrs.mobile.ui.components.Artwork
import com.ytmrs.mobile.ui.components.DownloadButton
import com.ytmrs.mobile.ui.components.DownloadUi
import com.ytmrs.mobile.ui.components.QueueDragHandle
import com.ytmrs.mobile.ui.components.QueueRowMenu
import com.ytmrs.mobile.ui.components.TrackRow

@Composable
fun PlayerScreen(
    state: PlayerUiState,
    isLiked: Boolean,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenQueue: () -> Unit,
    isDisliked: Boolean = false,
    onToggleDislike: () -> Unit = {},
    /** Opens the page of the song's artist. */
    onOpenArtist: (Track) -> Unit = {},
    onDismissError: () -> Unit,
    lyrics: LyricsUiState = LyricsUiState.Idle,
    lyricsVisible: Boolean = false,
    onToggleLyrics: () -> Unit = {},
    onRetryLyrics: () -> Unit = {},
    onStartSleepTimer: (Int) -> Unit = {},
    onSleepTimerEndOfSong: (Boolean) -> Unit = {},
    onStopSleepTimer: () -> Unit = {},
    onAbRepeatA: () -> Unit = {},
    onAbRepeatB: () -> Unit = {},
    onAbRepeatClear: () -> Unit = {},
    downloads: DownloadUi = DownloadUi(),
    onDownload: (Track) -> Unit = {},
    onCancelDownload: (Track) -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
) {
    val track = state.current ?: return
    val background = MaterialTheme.colorScheme.background
    val highResThumbnail = remember(track.thumbnail) { getHighResThumbnailUrl(track.thumbnail, 1024) }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
    Box(
        Modifier
            .fillMaxSize()
            .background(background),
    ) {
        if (highResThumbnail != null || track.thumbnail != null) {
            AsyncImage(
                model = highResThumbnail ?: track.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(80.dp),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            background.copy(alpha = 0.55f),
                            background.copy(alpha = 0.9f),
                            background,
                        ),
                    ),
                ),
        )

        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
        ) {
            val artSize = minOf(maxWidth * 0.9f, maxHeight * 0.4f, 390.dp)
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = str(R.string.close_player),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "REPRODUCIENDO",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "YouTube Music",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    IconButton(onClick = onToggleLyrics) {
                        Icon(
                            Icons.Rounded.Lyrics,
                            contentDescription = if (lyricsVisible) str(R.string.show_cover) else str(R.string.lyrics),
                            tint = if (lyricsVisible) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                LocalContentColor.current
                            },
                        )
                    }
                    IconButton(onClick = onOpenQueue) {
                        Icon(Icons.Rounded.QueueMusic, contentDescription = str(R.string.queue))
                    }
                }

                Spacer(Modifier.weight(0.4f))
                // The cover and the lyrics share the same square: swiping the cover to the
                // left (or tapping the lyrics button) turns the page to the lyrics, and
                // swiping the lyrics to the right brings the cover back.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .pointerInput(track.id, lyricsVisible) {
                            var dragTotal = 0f
                            val threshold = 64.dp.toPx()
                            detectHorizontalDragGestures(
                                onDragStart = { dragTotal = 0f },
                                onHorizontalDrag = { _, delta -> dragTotal += delta },
                                onDragEnd = {
                                    if (!lyricsVisible && dragTotal < -threshold) {
                                        onToggleLyrics()
                                    } else if (lyricsVisible && dragTotal > threshold) {
                                        onToggleLyrics()
                                    }
                                    dragTotal = 0f
                                },
                                onDragCancel = { dragTotal = 0f },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = lyricsVisible,
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                        transitionSpec = {
                            if (targetState) {
                                (slideInHorizontally { it } + fadeIn()) togetherWith
                                    (slideOutHorizontally { -it } + fadeOut())
                            } else {
                                (slideInHorizontally { -it } + fadeIn()) togetherWith
                                    (slideOutHorizontally { it } + fadeOut())
                            }
                        },
                        label = "cover-lyrics",
                    ) { showLyrics ->
                        if (showLyrics) {
                            LyricsPanel(
                                track = track,
                                state = lyrics,
                                positionMs = state.positionMs,
                                onSeek = onSeek,
                                onRetry = onRetryLyrics,
                            )
                        } else {
                            Artwork(
                                url = highResThumbnail ?: track.thumbnail,
                                modifier = Modifier
                                    .size(artSize)
                                    .shadow(30.dp, RoundedCornerShape(18.dp)),
                                cornerRadius = 18.dp,
                                contentDescription = track.title,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(26.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            track.title,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            track.artist,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(
                                    // "YouTube Music" stands for a song without a known artist.
                                    enabled = track.artistId != null ||
                                        track.artistName != "YouTube Music",
                                    onClickLabel = str(R.string.view_artist),
                                    onClick = { onOpenArtist(track) },
                                )
                                .padding(vertical = 4.dp),
                        )
                    }
                    val context = LocalContext.current
                    val clipboardManager = LocalClipboardManager.current
                    val songUrl = remember(track) {
                        if (track.url.isNotBlank() && track.url.startsWith("http")) {
                            track.url
                        } else {
                            "https://www.youtube.com/watch?v=${track.id}"
                        }
                    }
                    // Four buttons share the row with the title: a little narrower each, so
                    // the name of the song still fits.
                    val button = Modifier.size(40.dp)
                    IconButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(songUrl))
                            Toast.makeText(context, str(R.string.link_copied_to_clipboard), Toast.LENGTH_SHORT).show()
                        },
                        modifier = button,
                    ) {
                        Icon(
                            Icons.Rounded.Share,
                            contentDescription = str(R.string.copy_youtube_link),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onToggleDislike, modifier = button) {
                        Icon(
                            if (isDisliked) Icons.Rounded.ThumbDown else Icons.Rounded.ThumbDownOffAlt,
                            contentDescription = if (isDisliked) str(R.string.remove_dislike) else str(R.string.dislike),
                            tint = if (isDisliked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onToggleLike, modifier = button) {
                        Icon(
                            if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = str(R.string.like),
                            tint = if (isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DownloadButton(
                        track = track,
                        downloads = downloads,
                        onDownload = onDownload,
                        onRemove = onRemoveDownload,
                        onCancel = onCancelDownload,
                        modifier = if (track.isLive) Modifier else button,
                    )
                }

                Spacer(Modifier.height(8.dp))

                if (track.isLive) {
                    // Live HLS has no seekable length, so the progress slider is replaced by
                    // a plain "on air" indicator.
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(9.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            str(R.string.live_streaming_now),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else {
                    var dragging by remember { mutableStateOf(false) }
                    var dragValue by remember { mutableFloatStateOf(0f) }
                    val duration = state.durationMs.coerceAtLeast(1L)
                    val shown = if (dragging) dragValue else state.positionMs.toFloat()
                    Slider(
                        value = shown.coerceIn(0f, duration.toFloat()),
                        onValueChange = {
                            dragging = true
                            dragValue = it
                        },
                        onValueChangeFinished = {
                            onSeek(dragValue.toLong())
                            dragging = false
                        },
                        valueRange = 0f..duration.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            formatDuration((if (dragging) dragValue.toLong() else state.positionMs) / 1000L),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            formatDuration(state.durationMs / 1000L),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onToggleShuffle) {
                        Icon(
                            Icons.Rounded.Shuffle,
                            contentDescription = str(R.string.shuffle),
                            tint = if (state.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onPrevious) {
                        Icon(
                            Icons.Rounded.SkipPrevious,
                            contentDescription = str(R.string.previous),
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    FilledIconButton(
                        onClick = onTogglePlay,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier.size(70.dp),
                    ) {
                        if (state.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 3.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (state.isPlaying) str(R.string.pause) else str(R.string.play),
                                modifier = Modifier.size(38.dp),
                            )
                        }
                    }
                    IconButton(onClick = onNext) {
                        Icon(
                            Icons.Rounded.SkipNext,
                            contentDescription = str(R.string.next),
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    IconButton(onClick = onCycleRepeat) {
                        Icon(
                            if (state.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE) {
                                Icons.Rounded.RepeatOne
                            } else {
                                Icons.Rounded.Repeat
                            },
                            contentDescription = str(R.string.repeat),
                            tint = if (state.repeatMode != androidx.media3.common.Player.REPEAT_MODE_OFF) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                Spacer(Modifier.weight(0.5f))

                AnimatedVisibility(visible = state.error != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                state.error.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onDismissError) { Text(str(R.string.close)) }
                        }
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (state.queue.isNotEmpty()) {
                            str(R.string.of_2, state.index + 1, state.queue.size)
                        } else {
                            ""
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    // Sleep timer and A-B loop: they belong to the song that is playing, so
                    // they sit next to the queue, not among the playback buttons.
                    SleepTimerButton(
                        state = state,
                        onStart = onStartSleepTimer,
                        onEndOfSong = onSleepTimerEndOfSong,
                        onStop = onStopSleepTimer,
                    )
                    AbRepeatButton(
                        state = state,
                        onMarkA = onAbRepeatA,
                        onMarkB = onAbRepeatB,
                        onClear = onAbRepeatClear,
                    )
                    IconButton(onClick = onOpenQueue) {
                        Icon(Icons.Rounded.QueueMusic, contentDescription = str(R.string.playback_queue))
                    }
                }
            }
        }
    }
    }
}

/**
 * The queue: what is playing, what already played (dimmed) and what is to come. Not a
 * read-only list: a row plays next by its grip or its menu, moves up and down, and goes out
 * of the queue (and back, with Undo).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onPlayNext: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClear: () -> Unit,
    autoplay: Boolean = true,
    onToggleAutoplay: (Boolean) -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Local copy of queue to provide instant synchronous updates during drag reordering
    var localQueue by remember { mutableStateOf(state.queue) }
    var dragging by remember { mutableStateOf<Int?>(null) }
    var floating by remember { mutableStateOf<Int?>(null) }
    var draggingTrack by remember { mutableStateOf<Track?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var lifting by remember { mutableStateOf(false) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var lastFloatingOffset by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(state.queue, dragging, floating) {
        if (dragging == null && floating == null) {
            localQueue = state.queue
        }
    }

    // The floating copy grows a little while it is held, as if it had been picked up.
    val lift by animateFloatAsState(
        targetValue = if (lifting) 1.02f else 1f,
        animationSpec = tween(durationMillis = 140),
        label = "row-lift",
    )
    val edgePx = with(LocalDensity.current) { 44.dp.toPx() }

    // Item keys for the reorder animation. A queue can hold the same song twice, so the
    // occurrence number is part of the key to keep it unique.
    val keyedQueue = remember(localQueue) {
        val seen = HashMap<String, Int>()
        localQueue.map { track ->
            val occurrence = (seen[track.id] ?: 0) + 1
            seen[track.id] = occurrence
            "${track.id}#$occurrence" to track
        }
    }

    // A row dragged to an edge of the list keeps scrolling while the finger stays there.
    LaunchedEffect(dragging) {
        if (dragging == null) return@LaunchedEffect
        while (isActive) {
            val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == dragging }
            val height = info?.size ?: 0
            val top = (info?.offset ?: 0) + dragOffset
            val viewport = listState.layoutInfo.viewportSize.height
            when {
                top + height > viewport - edgePx -> listState.scrollBy(14f)
                top < edgePx -> listState.scrollBy(-14f)
            }
            delay(16)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    str(R.string.playback_queue),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                if (state.queue.isNotEmpty() && (state.queue.size > 1 || state.index < 0)) {
                    IconButton(onClick = onClear) {
                        Icon(
                            Icons.Rounded.DeleteSweep,
                            contentDescription = str(R.string.clear_queue),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                text = songCountLabel(state.queue.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
            // Autoplay, as in the desktop client's queue: similar songs keep the queue from
            // running out instead of the music just stopping.
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = str(R.string.automatically_play_similar_songs),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = autoplay,
                    onCheckedChange = onToggleAutoplay,
                )
            }
            if (state.queue.isEmpty()) {
                Text(
                    text = str(R.string.the_queue_is_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                )
                return@Column
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    // Keys let the rows slide into their new places when the queue is
                    // reordered, and keep the gesture on the row being dragged.
                    itemsIndexed(keyedQueue, key = { _, item -> item.first }) { index, item ->
                        val track = item.second
                        val isCurrent = track.id == state.current?.id
                        val isFloating = floating == index
                        TrackRow(
                            track = track,
                            onClick = {
                                if (isCurrent) onTogglePlay() else onSelect(index)
                            },
                            isCurrent = isCurrent,
                            modifier = Modifier
                                .then(
                                    if (dragging != index) {
                                        Modifier.animateItem(
                                            fadeInSpec = null,
                                            placementSpec = tween(
                                                durationMillis = 200,
                                                easing = FastOutSlowInEasing,
                                            ),
                                            fadeOutSpec = null,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .alpha(
                                    when {
                                        isFloating -> 0f
                                        state.current != null && track.id != state.current.id &&
                                                index < localQueue.indexOfFirst { it.id == state.current.id } -> 0.55f
                                        else -> 1f
                                    },
                                )
                                .then(
                                    if (isCurrent && !isFloating) {
                                        Modifier.background(
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                                        )
                                    } else {
                                        Modifier
                                    },
                                ),
                            leading = {
                                QueueDragHandle(
                                    onStart = {
                                        settleJob?.cancel()
                                        settleJob = null
                                        dragging = index
                                        floating = index
                                        draggingTrack = track
                                        dragOffset = 0f
                                        lifting = true
                                    },
                                    onDrag = { delta ->
                                        val from = dragging ?: return@QueueDragHandle
                                        val info = listState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.index == from }
                                            ?: return@QueueDragHandle
                                        dragOffset += delta
                                        val slots = (dragOffset / info.size).roundToInt()
                                        val step = when {
                                            slots > 0 -> 1
                                            slots < 0 -> -1
                                            else -> 0
                                        }
                                        if (step != 0) {
                                            val to = (from + step).coerceIn(0, localQueue.lastIndex)
                                            if (to != from) {
                                                val updated = localQueue.toMutableList()
                                                val movedItem = updated.removeAt(from)
                                                updated.add(to, movedItem)
                                                localQueue = updated

                                                onMove(from, if (step > 0) to + 1 else to)
                                                dragging = to
                                                floating = to
                                                dragOffset -= step * info.size
                                            }
                                        }
                                    },
                                    onStop = {
                                        val start = dragOffset
                                        dragging = null
                                        lifting = false
                                        settleJob?.cancel()
                                        settleJob = scope.launch {
                                            if (start != 0f) {
                                                animate(
                                                    initialValue = start,
                                                    targetValue = 0f,
                                                    animationSpec = tween(160),
                                                ) { value, _ ->
                                                    dragOffset = value
                                                }
                                            }
                                            floating = null
                                            draggingTrack = null
                                            dragOffset = 0f
                                            localQueue = state.queue
                                        }
                                    },
                                )
                            },
                            trailing = {
                                QueueRowMenu(
                                    index = index,
                                    isCurrent = isCurrent,
                                    canMoveUp = index > 0,
                                    canMoveDown = index < localQueue.lastIndex,
                                    onPlayNext = onPlayNext,
                                    onMove = onMove,
                                    onRemove = onRemove,
                                    track = track,
                                )
                            },
                        )
                    }
                }

                // The song under the finger, floating over the rest of the queue with its
                // own shadow: it is always seen above the other songs, never below them.
                val floatingTrack = draggingTrack
                val floatingInfo = floating?.let { index ->
                    listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                }
                if (floatingInfo != null) {
                    lastFloatingOffset = floatingInfo.offset.toFloat()
                }

                if (floatingTrack != null && floating != null) {
                    val currentTop = lastFloatingOffset + dragOffset
                    TrackRow(
                        track = floatingTrack,
                        onClick = {},
                        modifier = Modifier
                            .offset { IntOffset(0, currentTop.roundToInt()) }
                            .zIndex(10f)
                            .graphicsLayer {
                                val scale = lift
                                scaleX = scale
                                scaleY = scale
                            }
                            .shadow(14.dp, RoundedCornerShape(0.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        leading = {
                            Box(
                                Modifier
                                    .size(40.dp)
                                    .padding(11.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.DragIndicator,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                        trailing = { Spacer(Modifier.width(34.dp)) },
                    )
                }
            }
        }
    }
}
