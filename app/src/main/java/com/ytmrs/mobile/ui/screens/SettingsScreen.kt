package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ytmrs.mobile.data.Account
import com.ytmrs.mobile.BuildConfig
import com.ytmrs.mobile.data.AccountChannel
import com.ytmrs.mobile.data.Prefs
import com.ytmrs.mobile.ui.theme.AccentOptions

@Composable
fun SettingsScreen(
    account: Account?,
    guest: Boolean,
    channelsUi: ChannelsUi,
    themeMode: String,
    accent: String,
    autoplay: Boolean,
    playbackSpeed: Float,
    equalizerEnabled: Boolean,
    equalizerPreset: Int,
    equalizerPresets: List<String> = emptyList(),
    loudnessNormalization: Boolean,
    filterExplicit: Boolean,
    onThemeMode: (String) -> Unit,
    onAccent: (String) -> Unit,
    onAutoplay: (Boolean) -> Unit,
    onPlaybackSpeed: (Float) -> Unit,
    onEqualizerEnabled: (Boolean) -> Unit,
    onEqualizerPreset: (Int) -> Unit,
    onLoudnessNormalization: (Boolean) -> Unit,
    onFilterExplicit: (Boolean) -> Unit,
    exportDownloads: Boolean,
    onExportDownloads: (Boolean) -> Unit,
    prefs: Prefs,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onGuestLogin: () -> Unit,
    onGuestLogout: () -> Unit,
    onLogout: () -> Unit,
    onLoadChannels: () -> Unit,
    onSelectChannel: (AccountChannel) -> Unit,
    onSelectAuthUser: (Int) -> Unit,
    onClearSearches: () -> Unit,
    onClearAll: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    var showChannels by remember { mutableStateOf(false) }

    // The channel list is only worth asking YouTube for when the dialog is actually open.
    LaunchedEffect(showChannels) {
        if (showChannels) onLoadChannels()
    }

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
            Text(str(R.string.settings), style = MaterialTheme.typography.titleLarge)
        }

        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                SettingsSection(str(R.string.account_2))
                if (account == null && guest) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(str(R.string.guest), style = MaterialTheme.typography.titleSmall)
                            Text(
                                str(R.string.local_profile_everything_is_stored_on_th),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    SettingsAction(
                        title = str(R.string.sign_in_with_google),
                        subtitle = str(R.string.personalized_home_and_content_that_requi_2),
                        onClick = onLogin,
                    )
                    SettingsAction(
                        title = str(R.string.leave_guest_mode),
                        subtitle = str(R.string.goes_back_to_having_no_profile_the_libra),
                        onClick = onGuestLogout,
                    )
                } else if (account == null) {
                    SettingsAction(
                        title = str(R.string.sign_in_with_google),
                        subtitle = str(R.string.personalized_home_and_content_that_requi),
                        onClick = onLogin,
                    )
                    SettingsAction(
                        title = str(R.string.continue_as_guest),
                        subtitle = str(R.string.no_account_the_library_and_home_are_stor),
                        onClick = onGuestLogin,
                    )
                } else {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!account.avatar.isNullOrBlank()) {
                            AsyncImage(
                                model = account.avatar,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape),
                            )
                        } else {
                            Box(
                                Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(account.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (channelsUi.actingAsBrand) {
                                    str(R.string.signed_in_brand_channel)
                                } else {
                                    str(R.string.signed_in)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onLogout) { Text(str(R.string.sign_out)) }
                    }
                    SettingsAction(
                        title = str(R.string.youtube_music_channel),
                        subtitle = str(R.string.your_own_channel_and_the_brand_channels),
                        onClick = { showChannels = true },
                    )
                }
            }

            item {
                SettingsSection(str(R.string.appearance))
                Text(
                    str(R.string.theme),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("system" to str(R.string.system), "dark" to str(R.string.dark), "light" to str(R.string.light)).forEach { (value, label) ->
                        FilterChip(
                            selected = themeMode == value,
                            onClick = { onThemeMode(value) },
                            label = { Text(label) },
                        )
                    }
                }
                Spacer(Modifier.size(14.dp))
                Text(
                    str(R.string.accent_color),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AccentOptions.forEach { option ->
                        val selected = accent.equals(option.hex, ignoreCase = true)
                        val color = runCatching { Color(android.graphics.Color.parseColor(option.hex)) }
                            .getOrDefault(MaterialTheme.colorScheme.primary)
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(color)
                                .then(
                                    if (selected) {
                                        Modifier.border(3.dp, MaterialTheme.colorScheme.onBackground, CircleShape)
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { onAccent(option.hex) },
                        )
                    }
                }
            }
            item {
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection(str(R.string.playback))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            str(R.string.automatically_play_similar_songs),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            str(R.string.when_the_queue_reaches_its_last_song_you),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = autoplay, onCheckedChange = onAutoplay)
                }
                PlaybackSettings(prefs = prefs, signedIn = account != null)
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection("Audio")
                Text(
                    str(R.string.playback_speed),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0.5f to "0.5x", 0.75f to "0.75x", 1.0f to "Normal", 1.25f to "1.25x", 1.5f to "1.5x", 2.0f to "2.0x").forEach { (value, label) ->
                        FilterChip(
                            selected = playbackSpeed == value,
                            onClick = { onPlaybackSpeed(value) },
                            label = { Text(label) },
                        )
                    }
                }
                Spacer(Modifier.size(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(str(R.string.equalizer), style = MaterialTheme.typography.titleSmall)
                        Text(str(R.string.enable_audio_equalizer_effects), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = equalizerEnabled, onCheckedChange = onEqualizerEnabled)
                }
                if (equalizerEnabled) {
                    // The presets are this device's own, read from the equalizer itself. A
                    // device with none says so instead of showing buttons that do nothing.
                    if (equalizerPresets.isEmpty()) {
                        Text(
                            text = str(R.string.this_device_has_no_equalizer_presets_the),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                    } else {
                        Text(
                            str(R.string.equalizer_preset),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                        Row(
                            Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            equalizerPresets.forEachIndexed { index, name ->
                                FilterChip(
                                    selected = equalizerPreset == index,
                                    onClick = { onEqualizerPreset(index) },
                                    label = { Text(name) },
                                )
                            }
                        }
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(str(R.string.volume_normalization), style = MaterialTheme.typography.titleSmall)
                        Text(str(R.string.evens_out_song_volume_based_on_youtube_s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = loudnessNormalization, onCheckedChange = onLoudnessNormalization)
                }
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection(str(R.string.content))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(str(R.string.filter_explicit_content), style = MaterialTheme.typography.titleSmall)
                        Text(str(R.string.removes_songs_marked_as_explicit_from_li), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = filterExplicit, onCheckedChange = onFilterExplicit)
                }
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection(str(R.string.downloads))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(str(R.string.save_a_copy_to_music), style = MaterialTheme.typography.titleSmall)
                        Text(str(R.string.each_new_download_is_also_copied_to_musi), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = exportDownloads, onCheckedChange = onExportDownloads)
                }
            }

            item {
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection(str(R.string.data))
                SettingsAction(
                    title = str(R.string.clear_recent_searches),
                    subtitle = str(R.string.deletes_the_search_history),
                    onClick = onClearSearches,
                )
                SettingsAction(
                    title = str(R.string.clear_local_library),
                    subtitle = str(R.string.liked_songs_recents_saved_playlists_and),
                    onClick = { confirmClear = true },
                )
            }

            item {
                HorizontalDivider()
                SettingsSection(str(R.string.about))
                SettingsInfo("Aeri Mobile", str(R.string.version, BuildConfig.VERSION_NAME))
                SettingsInfo(
                    str(R.string.music_engine),
                    str(R.string.newpipeextractor_gpl_3_0_youtube_music_s),
                )
                SettingsInfo(
                    str(R.string.inspired_by_aeri),
                    str(R.string.grapedjuice_s_youtube_music_desktop_clie),
                )
                SettingsInfo(
                    str(R.string.notice),
                    str(R.string.this_app_is_not_affiliated_with_youtube),
                )
                Spacer(Modifier.size(18.dp))
                Text(
                    str(R.string.made_with_care_to_listen_to_music_withou),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(str(R.string.clear_the_local_library)) },
            text = { Text(str(R.string.your_liked_songs_recent_songs_saved_play)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAll()
                        confirmClear = false
                    },
                ) { Text(str(R.string.clear)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(str(R.string.cancel)) }
            },
        )
    }

    if (showChannels) {
        AlertDialog(
            onDismissRequest = { showChannels = false },
            title = { Text(str(R.string.account_channels)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (channelsUi.loading) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        Text(
                            str(R.string.looking_up_your_account_s_channels),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    channelsUi.error?.let { error ->
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onLoadChannels) { Text(str(R.string.retry)) }
                    }
                    channelsUi.channels.forEach { channel ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelectChannel(channel) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = channel.selected,
                                onClick = { onSelectChannel(channel) },
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(channel.name, style = MaterialTheme.typography.titleSmall)
                                val detail = buildString {
                                    if (channel.isBrand) append(str(R.string.brand_channel))
                                    channel.handle?.let {
                                        if (isNotEmpty()) append(" · ")
                                        append(it)
                                    }
                                }
                                if (detail.isNotBlank()) {
                                    Text(
                                        detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    if (channelsUi.channels.isNotEmpty() || !channelsUi.loading) {
                        Spacer(Modifier.height(18.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(14.dp))
                        Text(
                            str(R.string.google_sign_in),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            str(R.string.if_you_are_signed_in_to_more_than_one_go),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            (0..3).forEach { index ->
                                FilterChip(
                                    selected = channelsUi.authUser == index,
                                    onClick = { onSelectAuthUser(index) },
                                    label = { Text(str(R.string.account, index + 1)) },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showChannels = false }) { Text(str(R.string.done)) }
            },
        )
    }
}

@Composable
private fun SettingsSection(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 6.dp),
    )
}

@Composable
private fun SettingsAction(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsInfo(title: String, body: String) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 9.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.width(2.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
