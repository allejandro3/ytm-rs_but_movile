package com.ytmrs.mobile.ui.components

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.widget.Toast
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Queue
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.playback.DownloadService
import kotlinx.coroutines.launch

/**
 * What a song row can do with the song: put it in the queue without stopping what is playing
 * (right after the current song or at the end), start its radio, or add it to a playlist.
 * Passed around as one value so every list that shows songs can offer them.
 */
data class TrackRowActions(
    val onPlayNext: (Track) -> Unit,
    val onEnqueue: (Track) -> Unit,
    val onStartRadio: (Track) -> Unit = {},
    val onAddToPlaylist: (Track) -> Unit = {},
    val onExportDownload: (Track) -> Unit = {},
)

/**
 * The "···" menu of a song in a list: the queue, its radio and the playlists, as the desktop
 * client does.
 */
@Composable
fun TrackQueueMenu(
    track: Track,
    actions: TrackRowActions,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val app = remember { context.applicationContext as YtmApp }
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current

    val likedTracks by app.library.liked.collectAsState(initial = emptyList())
    val isLiked = likedTracks.any { it.id == track.id }
    val dislikedIds by app.library.disliked.collectAsState()
    val isDisliked = track.id in dislikedIds

    val downloadedSongs by app.downloads.songs.collectAsState(initial = emptyList())
    val progressMap by app.downloads.progress.collectAsState(initial = emptyMap())
    val downloadsUi = remember(downloadedSongs, progressMap) {
        DownloadUi(
            downloadedIds = downloadedSongs.map { it.id }.toSet(),
            progress = progressMap,
        )
    }
    val progress = downloadsUi.progress[track.id]
    val isDownloaded = track.id in downloadsUi.downloadedIds
    val isDownloading = progress?.phase == com.ytmrs.mobile.data.DownloadProgress.Phase.DOWNLOADING

    val songUrl = remember(track) {
        if (track.url.isNotBlank() && track.url.startsWith("http")) {
            track.url
        } else {
            "https://www.youtube.com/watch?v=${track.id}"
        }
    }

    Box(modifier) {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                Icons.Rounded.MoreVert,
                contentDescription = str(R.string.options_for, track.title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(if (isLiked) str(R.string.remove_from_liked) else str(R.string.like)) },
                leadingIcon = {
                    Icon(
                        if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (isLiked) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                },
                onClick = {
                    open = false
                    scope.launch {
                        app.librarySync.toggleLike(track)
                    }
                },
            )
            DropdownMenuItem(
                text = { Text(if (isDisliked) str(R.string.remove_dislike) else str(R.string.dislike)) },
                leadingIcon = {
                    Icon(
                        if (isDisliked) Icons.Rounded.ThumbDown else Icons.Rounded.ThumbDownOffAlt,
                        contentDescription = null,
                        tint = if (isDisliked) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                },
                onClick = {
                    open = false
                    scope.launch { app.librarySync.toggleDislike(track) }
                },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        when {
                            isDownloading -> str(R.string.cancel_download)
                            isDownloaded -> str(R.string.delete_download)
                            else -> str(R.string.download)
                        }
                    )
                },
                leadingIcon = {
                    Icon(
                        when {
                            isDownloading -> Icons.Rounded.Close
                            isDownloaded -> Icons.Rounded.DownloadDone
                            else -> Icons.Rounded.Download
                        },
                        contentDescription = null,
                        tint = if (isDownloaded) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                },
                onClick = {
                    open = false
                    when {
                        isDownloading -> app.downloads.cancelDownload(track.id)
                        isDownloaded -> app.downloads.remove(track.id)
                        else -> DownloadService.start(context, listOf(track))
                    }
                },
            )
            DropdownMenuItem(
                text = { Text(str(R.string.play_next)) },
                leadingIcon = { Icon(Icons.Rounded.Queue, contentDescription = null) },
                onClick = {
                    open = false
                    actions.onPlayNext(track)
                },
            )
            DropdownMenuItem(
                text = { Text(str(R.string.add_to_queue)) },
                leadingIcon = { Icon(Icons.Rounded.QueueMusic, contentDescription = null) },
                onClick = {
                    open = false
                    actions.onEnqueue(track)
                },
            )
            DropdownMenuItem(
                text = { Text(str(R.string.start_radio)) },
                leadingIcon = { Icon(Icons.Rounded.Radio, contentDescription = null) },
                onClick = {
                    open = false
                    actions.onStartRadio(track)
                },
            )
            DropdownMenuItem(
                text = { Text(str(R.string.add_to_a_playlist)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null) },
                onClick = {
                    open = false
                    actions.onAddToPlaylist(track)
                },
            )
            DropdownMenuItem(
                text = { Text(str(R.string.copy_youtube_link)) },
                leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                onClick = {
                    open = false
                    clipboardManager.setText(AnnotatedString(songUrl))
                    Toast.makeText(context, str(R.string.link_copied_to_clipboard), Toast.LENGTH_SHORT).show()
                },
            )
            DropdownMenuItem(
                text = { Text(str(R.string.export_to_music)) },
                leadingIcon = { Icon(Icons.Rounded.FileDownload, contentDescription = null) },
                onClick = {
                    open = false
                    actions.onExportDownload(track)
                },
            )
        }
    }
}

/** Vertical drag amount, in pixels, of a queue row grabbed by its handle. */
typealias QueueDragDelta = (Float) -> Unit

/**
 * The grip on the left of a queue row. It only starts a drag after a long press, so a
 * normal scroll through the list is never mistaken for reordering.
 */
@Composable
fun QueueDragHandle(
    onStart: () -> Unit,
    onDrag: QueueDragDelta,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The row can change places while it is being dragged, so the gesture always calls the
    // callbacks of the latest composition (with the current row and index).
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnStop by rememberUpdatedState(onStop)
    Box(
        modifier
            .size(40.dp)
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { currentOnStart() },
                    // The drag goes on even when the finger leaves the 40dp grip.
                    onDrag = { change, amount ->
                        change.consume()
                        currentOnDrag(amount.y)
                    },
                    onDragEnd = { currentOnStop() },
                    onDragCancel = { currentOnStop() },
                )
            }
            .padding(11.dp),
    ) {
        Icon(
            Icons.Rounded.DragIndicator,
            contentDescription = str(R.string.long_press_to_reorder),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * The "···" menu of a queue row: where it plays next, its place in the queue and, when it
 * is not the song playing, taking it out.
 */
@Composable
fun QueueRowMenu(
    index: Int,
    isCurrent: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onPlayNext: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
    track: Track? = null,
) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    Box(modifier) {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                Icons.Rounded.MoreVert,
                contentDescription = str(R.string.queue_options),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(str(R.string.play_next)) },
                leadingIcon = { Icon(Icons.Rounded.Queue, contentDescription = null) },
                onClick = {
                    open = false
                    onPlayNext(index)
                },
            )
            DropdownMenuItem(
                text = { Text(str(R.string.move_up)) },
                leadingIcon = { Icon(Icons.Rounded.ArrowUpward, contentDescription = null) },
                enabled = canMoveUp,
                onClick = {
                    open = false
                    onMove(index, index - 1)
                },
            )
            DropdownMenuItem(
                text = { Text(str(R.string.move_down)) },
                leadingIcon = { Icon(Icons.Rounded.ArrowDownward, contentDescription = null) },
                enabled = canMoveDown,
                onClick = {
                    open = false
                    onMove(index, index + 2)
                },
            )
            if (track != null) {
                val songUrl = remember(track) {
                    if (track.url.isNotBlank() && track.url.startsWith("http")) {
                        track.url
                    } else {
                        "https://www.youtube.com/watch?v=${track.id}"
                    }
                }
                DropdownMenuItem(
                    text = { Text(str(R.string.copy_youtube_link)) },
                    leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                    onClick = {
                        open = false
                        clipboardManager.setText(AnnotatedString(songUrl))
                        Toast.makeText(context, str(R.string.link_copied_to_clipboard), Toast.LENGTH_SHORT).show()
                    },
                )
            }
            if (!isCurrent) {
                DropdownMenuItem(
                    text = { Text(str(R.string.remove_from_queue)) },
                    leadingIcon = { Icon(Icons.Rounded.Close, contentDescription = null) },
                    onClick = {
                        open = false
                        onRemove(index)
                    },
                )
            }
        }
    }
}