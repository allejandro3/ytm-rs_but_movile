package com.ytmrs.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ytmrs.mobile.playback.PlayerUiState

/**
 * The sleep timer button, with the minutes left when one is running.
 *
 * A fixed one (15/30/45/60 minutes), or "at the end of the song", which is the one to use
 * when the song already playing is the last one you want to hear.
 */
@Composable
fun SleepTimerButton(
    state: PlayerUiState,
    onStart: (Int) -> Unit,
    onEndOfSong: (Boolean) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val active = state.sleepTimerRemainingMinutes > 0 || state.sleepTimerEndOfSong
    Box(modifier) {
        IconButton(onClick = { open = true }) {
            Icon(
                imageVector = if (state.sleepTimerEndOfSong) Icons.Rounded.Bedtime else Icons.Rounded.Timer,
                contentDescription = when {
                    state.sleepTimerRemainingMinutes > 0 ->
                        "Timer: ${state.sleepTimerRemainingMinutes} minutes"
                    state.sleepTimerEndOfSong -> "Timer: at the end of the song"
                    else -> "Sleep timer"
                },
                tint = if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            // The minutes left, over the corner of the icon, so it is known without opening.
            if (state.sleepTimerRemainingMinutes > 0) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = "${state.sleepTimerRemainingMinutes}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                text = "Sleep in",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
            )
            listOf(15, 30, 45, 60).forEach { minutes ->
                DropdownMenuItem(
                    text = { Text("$minutes minutes") },
                    onClick = {
                        open = false
                        onStart(minutes)
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("At the end of the song") },
                leadingIcon = {
                    if (state.sleepTimerEndOfSong) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = null)
                    }
                },
                onClick = {
                    open = false
                    onEndOfSong(true)
                },
            )
            if (active) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Cancel the timer") },
                    onClick = {
                        open = false
                        onStop()
                    },
                )
            }
        }
    }
}

/**
 * The A-B loop button: the first tap marks A, the second marks B, and from then on the song
 * plays between the two marks. The label says where it is ("A" waiting for B, "A·B" looping).
 */
@Composable
fun AbRepeatButton(
    state: PlayerUiState,
    onMarkA: () -> Unit,
    onMarkB: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val looping = state.abRepeatStartMs != null && state.abRepeatEndMs != null
    val active = state.abRepeatStartMs != null || state.abRepeatEndMs != null
    Box(modifier) {
        IconButton(onClick = { open = true }) {
            Text(
                text = when {
                    looping -> "A·B"
                    state.abRepeatStartMs != null -> "A"
                    else -> "A-B"
                },
                color = if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                text = "Repeat a section",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
            )
            DropdownMenuItem(
                text = { Text("Mark A (where it starts)") },
                onClick = {
                    open = false
                    onMarkA()
                },
            )
            DropdownMenuItem(
                text = { Text("Mark B (where it ends)") },
                enabled = state.abRepeatStartMs != null,
                onClick = {
                    open = false
                    onMarkB()
                },
            )
            if (active) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Remove the section") },
                    onClick = {
                        open = false
                        onClear()
                    },
                )
            }
            HorizontalDivider()
            Text(
                text = if (looping) {
                    "Repeating between the two marks."
                } else {
                    "Mark A and then B on the song that is playing."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}