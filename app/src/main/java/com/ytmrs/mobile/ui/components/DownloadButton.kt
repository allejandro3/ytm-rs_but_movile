package com.ytmrs.mobile.ui.components

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ytmrs.mobile.data.DownloadProgress
import com.ytmrs.mobile.data.Track

/** Everything a song row needs to show and control its download. */
data class DownloadUi(
    val downloadedIds: Set<String> = emptySet(),
    val progress: Map<String, DownloadProgress> = emptyMap(),
)

@Composable
fun DownloadButton(
    track: Track,
    downloads: DownloadUi,
    onDownload: (Track) -> Unit,
    onRemove: (Track) -> Unit,
    modifier: Modifier = Modifier,
    onCancel: (Track) -> Unit = {},
) {
    val progress = downloads.progress[track.id]
    val downloading = progress?.phase == DownloadProgress.Phase.DOWNLOADING
    val failed = progress?.phase == DownloadProgress.Phase.FAILED
    val downloaded = track.id in downloads.downloadedIds

    // Live streams are endless: there is no file to store, so the button becomes a badge.
    if (track.isLive) {
        Text(
            text = str(R.string.live),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = modifier.padding(horizontal = 8.dp),
        )
        return
    }

    // While a download runs the button doubles as "cancel", so the user can always back out.
    IconButton(
        onClick = {
            when {
                downloading -> onCancel(track)
                downloaded -> onRemove(track)
                else -> onDownload(track)
            }
        },
        modifier = modifier.size(40.dp),
    ) {
        when {
            downloading -> Box(contentAlignment = Alignment.Center) {
                val percent = progress.percent
                Box(
                    Modifier.size(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (percent in 0..99) {
                        CircularProgressIndicator(
                            progress = { percent / 100f },
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        // Unknown length: YouTube sometimes answers without Content-Length.
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = str(R.string.cancel_download),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
            failed -> Icon(
                Icons.Rounded.ErrorOutline,
                contentDescription = str(R.string.retry_download),
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp),
            )
            downloaded -> Icon(
                Icons.Rounded.DownloadDone,
                contentDescription = str(R.string.downloaded_tap_to_delete),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(23.dp),
            )
            else -> Icon(
                Icons.Rounded.Download,
                contentDescription = str(R.string.download_for_offline_listening),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}