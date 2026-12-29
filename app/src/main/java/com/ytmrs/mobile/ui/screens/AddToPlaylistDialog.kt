package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.songCountLabel
import com.ytmrs.mobile.ui.components.Artwork

/** The id a playlist address of the account holds. */
private fun playlistIdOf(url: String): String? =
    Regex("[?&]list=([^&]+)").find(url)?.groupValues?.get(1)

/**
 * "Add to a playlist": this phone's own playlists first, then the account's ones, with a
 * tick on the ones that already have the song, and a box to make a new playlist at once.
 *
 * Signed out, the account's part is not shown at all: only the phone's playlists are offered,
 * because making a playlist needs no account.
 */
@Composable
fun AddToPlaylistDialog(
    tracks: List<Track>,
    picker: PlaylistPickerUi,
    onAdd: (String) -> Unit,
    onAddRemote: (String) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val song = tracks.firstOrNull()
    var newName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(str(R.string.add_to_a_playlist)) },
        text = {
            Column {
                if (song != null) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                if (picker.askingRemote) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = str(R.string.searching_your_playlists),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    if (picker.mine.isNotEmpty()) {
                        item {
                            PickerLabel(str(R.string.my_playlists))
                        }
                        items(picker.mine, key = { it.id }) { playlist ->
                            val holds = song != null && playlist.tracks.any { it.id == song.id }
                            PlaylistRow(
                                title = playlist.name,
                                subtitle = songCountLabel(playlist.tracks.size) +
                                    if (playlist.isMirrored) str(R.string.in_your_account) else "",
                                thumbnail = playlist.tracks.firstOrNull()?.thumbnail,
                                holds = holds,
                                onClick = {
                                    if (!holds) onAdd(playlist.id)
                                    onDismiss()
                                },
                            )
                        }
                    }
                    if (picker.remote.isNotEmpty()) {
                        item { PickerLabel(str(R.string.from_your_account)) }
                        items(picker.remote, key = { it.url }) { collection ->
                            val holds = song != null &&
                                playlistIdOf(collection.url) in picker.holding
                            PlaylistRow(
                                title = collection.title,
                                subtitle = collection.subtitle,
                                thumbnail = collection.thumbnail,
                                holds = holds,
                                onClick = {
                                    if (!holds) {
                                        playlistIdOf(collection.url)?.let(onAddRemote)
                                    }
                                    onDismiss()
                                },
                            )
                        }
                    }
                    if (picker.mine.isEmpty() && picker.remote.isEmpty()) {
                        item {
                            Text(
                                text = str(R.string.you_don_t_have_any_playlist_yet_create_o),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    item { Spacer(Modifier.height(6.dp)) }
                    item {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text(str(R.string.playlist_name)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (newName.isNotBlank()) {
                        onCreate(newName.trim())
                        onDismiss()
                    }
                },
                enabled = newName.isNotBlank(),
            ) {
                Icon(Icons.Rounded.PlaylistAdd, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(str(R.string.create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(str(R.string.cancel)) }
        },
    )
}

/** One playlist of the picker, with a tick when the song is already in it. */
@Composable
private fun PlaylistRow(
    title: String,
    subtitle: String,
    thumbnail: String?,
    holds: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            url = thumbnail,
            modifier = Modifier.size(44.dp),
            cornerRadius = 6.dp,
            contentDescription = title,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (holds) {
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Rounded.Check,
                contentDescription = str(R.string.already_in_the_playlist),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** The heading of each group of playlists in the picker. */
@Composable
private fun PickerLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 6.dp),
    )
}