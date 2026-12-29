package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytmrs.mobile.data.Prefs

/** The switches of Playback the playback service follows by itself. */
@Composable
fun PlaybackSettings(prefs: Prefs, signedIn: Boolean) {
    val skipSilence by prefs.skipSilence.collectAsStateWithLifecycle()
    val sponsorBlock by prefs.sponsorBlock.collectAsStateWithLifecycle()
    val reportHistory by prefs.reportHistory.collectAsStateWithLifecycle()

    SwitchRow(
        title = str(R.string.skip_silence),
        subtitle = str(R.string.skips_silent_parts_within_and_at_the_end),
        checked = skipSilence,
        onChange = prefs::setSkipSilence,
    )
    SwitchRow(
        title = str(R.string.skip_non_music_parts),
        subtitle = str(R.string.in_music_videos_skips_talking_skits_and),
        checked = sponsorBlock,
        onChange = prefs::setSponsorBlock,
    )
    if (signedIn) {
        SwitchRow(
            title = str(R.string.save_to_your_youtube_history),
            subtitle = str(R.string.what_you_listen_to_here_will_appear_in_y),
            checked = reportHistory,
            onChange = prefs::setReportHistory,
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
