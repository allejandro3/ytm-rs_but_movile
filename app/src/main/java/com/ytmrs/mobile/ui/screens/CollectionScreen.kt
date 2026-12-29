package com.ytmrs.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytmrs.mobile.data.CollectionType
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.songCountLabel
import com.ytmrs.mobile.ui.components.Artwork
import com.ytmrs.mobile.ui.components.DownloadButton
import com.ytmrs.mobile.ui.components.DownloadUi
import com.ytmrs.mobile.ui.components.ErrorState
import com.ytmrs.mobile.ui.components.LoadingState
import com.ytmrs.mobile.ui.components.TrackRowActions
import com.ytmrs.mobile.ui.components.TrackQueueMenu
import com.ytmrs.mobile.ui.components.TrackRow

@Composable
fun CollectionScreen(
    viewModel: CollectionViewModel,
    currentTrackId: String?,
    downloads: DownloadUi,
    onBack: () -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onDownload: (Track) -> Unit,
    onCancelDownload: (Track) -> Unit,
    onRemoveDownload: (Track) -> Unit,
    onDownloadAll: (List<Track>) -> Unit,
    onCancelAll: (List<Track>) -> Unit,
    onRemoveAll: (List<Track>) -> Unit,
    actions: TrackRowActions = TrackRowActions({}, {}),
    onRename: (String) -> Unit = {},
    onDelete: () -> Unit = {},
    onRemoveSong: (Int) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val detail = state.detail
    val isSaved = detail != null && saved.any { it.url == detail.url }
    // The user's own playlists, the phone's and the account's, can be renamed and deleted;
    // anybody else's cannot, so those two dialogs only ever open for theirs.
    var renaming by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }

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
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Volver")
            }
            Text(
                text = when {
                    state.editable -> "Mi playlist"
                    detail?.type == CollectionType.ALBUM -> "Álbum"
                    detail?.type == CollectionType.MIX -> "Mix"
                    else -> "Playlist"
                },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (detail != null) {
                val tracks = detail.tracks

                // Live streams have no finite file: they are excluded from batch downloads.
                val downloadable = tracks.filterNot { it.isLive }
                val downloading = downloadable.count {
                    downloads.progress[it.id]?.phase == com.ytmrs.mobile.data.DownloadProgress.Phase.DOWNLOADING
                }
                val downloaded = downloadable.count { it.id in downloads.downloadedIds }
                if (downloadable.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            when {
                                downloading > 0 -> onCancelAll(downloadable)
                                downloaded == downloadable.size -> onRemoveAll(downloadable)
                                else -> onDownloadAll(downloadable)
                            }
                        },
                    ) {
                        Icon(
                            when {
                                downloading > 0 -> Icons.Rounded.Close
                                downloaded == downloadable.size -> Icons.Rounded.DownloadDone
                                else -> Icons.Rounded.Download
                            },
                            contentDescription = when {
                                downloading > 0 -> "Cancelar descargas"
                                downloaded == downloadable.size -> "Eliminar descargas"
                                downloaded > 0 -> "Descargar las canciones que faltan"
                                else -> "Descargar para escuchar sin conexión"
                            },
                            tint = when {
                                downloading > 0 -> MaterialTheme.colorScheme.error
                                downloaded == downloadable.size -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                if (state.editable) {
                    IconButton(onClick = { renaming = true }) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = "Editar playlist",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { confirmingDelete = true }) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = "Eliminar playlist",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    IconButton(onClick = viewModel::toggleSave) {
                        Icon(
                            if (isSaved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            contentDescription = if (isSaved) "Quitar de la biblioteca" else "Guardar",
                            tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // One of the user's own playlists: renaming it and deleting it live here.
        if (state.editable) {
            if (renaming && detail != null) {
                var name by remember(detail.title) { mutableStateOf(detail.title) }
                AlertDialog(
                    onDismissRequest = { renaming = false },
                    title = { Text("Editar playlist") },
                    text = {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Nombre de la playlist") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                onRename(name.trim())
                                renaming = false
                            },
                            enabled = name.isNotBlank(),
                        ) { Text("Guardar") }
                    },
                    dismissButton = {
                        TextButton(onClick = { renaming = false }) { Text("Cancelar") }
                    },
                )
            }
            if (confirmingDelete) {
                AlertDialog(
                    onDismissRequest = { confirmingDelete = false },
                    title = { Text("¿Eliminar playlist?") },
                    text = {
                        Text(
                            "\"${detail?.title.orEmpty()}\" " + when {
                                state.localId == null ->
                                    "se borrará de tu cuenta de YouTube Music. No se puede deshacer."
                                state.mirrored -> "se eliminará de este teléfono. También se " +
                                    "borrará de tu cuenta de YouTube Music."
                                else -> "se eliminará de este teléfono."
                            },
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                confirmingDelete = false
                                onDelete()
                            },
                        ) { Text("Eliminar") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmingDelete = false }) { Text("Cancelar") }
                    },
                )
            }
        }

        when {
            state.loading -> LoadingState(Modifier.weight(1f))
            state.error != null -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = state.error ?: "Error al cargar la playlist.",
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(20.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                viewModel.removeFromLibrary()
                                onBack()
                            },
                        ) {
                            Text("Quitar de la biblioteca")
                        }
                        OutlinedButton(onClick = onBack) {
                            Text("Volver")
                        }
                    }
                }
            }
            detail != null -> LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 30.dp),
            ) {
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Artwork(
                            url = detail.thumbnail,
                            modifier = Modifier
                                .widthIn(max = 220.dp)
                                .size(210.dp),
                            cornerRadius = 16.dp,
                            contentDescription = detail.title,
                        )
                        Spacer(Modifier.height(18.dp))
                        Text(
                            text = detail.title,
                            style = MaterialTheme.typography.headlineMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = detail.subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = songCountLabel(detail.tracks.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(onClick = { onPlay(detail.tracks, 0) }) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Reproducir")
                            }
                            OutlinedButton(
                                onClick = { onPlay(detail.tracks.shuffled(), 0) },
                            ) {
                                Icon(Icons.Rounded.Shuffle, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Aleatorio")
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
                // A playlist can hold the same song twice: its occurrence keeps the key unique.
                val seen = HashMap<String, Int>()
                val rows = detail.tracks.map { track ->
                    val occurrence = seen.merge(track.id, 1, Int::plus)
                    "${track.id}#$occurrence" to track
                }
                itemsIndexed(rows, key = { _, row -> row.first }) { index, (_, track) ->
                    TrackRow(
                        track = track,
                        onClick = {
                            onPlay(
                                detail.tracks,
                                index,
                            )
                        },
                        isCurrent = currentTrackId == track.id,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (state.editable) {
                                    if (index > 0) {
                                        IconButton(onClick = { viewModel.moveTrack(index, index - 1) }) {
                                            Icon(
                                                Icons.Rounded.ArrowUpward,
                                                contentDescription = "Mover arriba",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                    if (index < detail.tracks.lastIndex) {
                                        IconButton(onClick = { viewModel.moveTrack(index, index + 1) }) {
                                            Icon(
                                                Icons.Rounded.ArrowDownward,
                                                contentDescription = "Mover abajo",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                    IconButton(onClick = { onRemoveSong(index) }) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "Quitar de la playlist",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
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
        }
    }
}
