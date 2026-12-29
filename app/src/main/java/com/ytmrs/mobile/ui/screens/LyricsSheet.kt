package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ytmrs.mobile.data.Lyrics
import com.ytmrs.mobile.data.LyricsUiState
import com.ytmrs.mobile.data.Track
import kotlin.math.abs

/**
 * The lyrics of the playing song, shown in place of the cover when it is swiped to the left.
 * Only the lyrics are drawn, directly over the player background, without a card around them.
 * When the source has timed lyrics the current line is lit and the list follows it; tapping
 * any line seeks there. Untimed lyrics are shown as plain text.
 */
@Composable
fun LyricsPanel(
    track: Track,
    state: LyricsUiState,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        when (state) {
            is LyricsUiState.Idle, is LyricsUiState.Loading -> LoadingLyrics()
            is LyricsUiState.Unavailable -> UnavailableLyrics(
                message = state.message,
                canRetry = !track.isLive,
                onRetry = onRetry,
            )
            is LyricsUiState.Ready -> ReadyLyrics(
                lyrics = state.lyrics,
                positionMs = positionMs,
                onSeek = onSeek,
            )
        }
    }
}

@Composable
private fun LoadingLyrics() {
    Box(
        Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text(
                str(R.string.searching_for_lyrics),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UnavailableLyrics(
    message: String,
    canRetry: Boolean,
    onRetry: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Rounded.Lyrics,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(42.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (canRetry) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRetry) { Text(str(R.string.retry)) }
        }
    }
}

@Composable
private fun ReadyLyrics(
    lyrics: Lyrics,
    positionMs: Long,
    onSeek: (Long) -> Unit,
) {
    when {
        lyrics.isSynced -> {
            SyncedLyrics(
                lyrics = lyrics,
                positionMs = positionMs,
                onSeek = onSeek,
                modifier = Modifier.fillMaxSize(),
            )
        }
        !lyrics.plain.isNullOrBlank() -> {
            SelectionContainer(modifier = Modifier.fillMaxSize()) {
                Text(
                    lyrics.plain.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge,
                    lineHeight = 26.sp,
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        }
        else -> {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    str(R.string.instrumental),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SyncedLyrics(
    lyrics: Lyrics,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val current = lyrics.indexAt(positionMs)
    LaunchedEffect(current) {
        if (current < 0) return@LaunchedEffect
        // Leave a couple of lines above the one being sung, so it sits comfortably on screen.
        val target = (current - 2).coerceAtLeast(0)
        if (abs(target - listState.firstVisibleItemIndex) > 6) {
            listState.scrollToItem(target)
        } else {
            listState.animateScrollToItem(target)
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        // Room above the first and below the last line, so the current one can stay centred.
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 72.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        itemsIndexed(lyrics.lines) { index, line ->
            val isCurrent = index == current
            Text(
                text = line.text,
                style = if (isCurrent) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.bodyLarge
                },
                color = when {
                    isCurrent -> MaterialTheme.colorScheme.primary
                    index < current -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSeek(line.timeMs) }
                    .padding(vertical = 2.dp),
            )
        }
    }
}
