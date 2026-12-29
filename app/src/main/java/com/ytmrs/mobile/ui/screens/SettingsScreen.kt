package com.ytmrs.mobile.ui.screens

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
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }

        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                SettingsSection("Account")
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
                            Text("Guest", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Local profile · everything is stored on this phone",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    SettingsAction(
                        title = "Sign in with Google",
                        subtitle = "Personalized Home and content that requires an account.",
                        onClick = onLogin,
                    )
                    SettingsAction(
                        title = "Leave guest mode",
                        subtitle = "Goes back to having no profile. The library and downloads are kept.",
                        onClick = onGuestLogout,
                    )
                } else if (account == null) {
                    SettingsAction(
                        title = "Sign in with Google",
                        subtitle = "Personalized Home and content that requires an account. You paste the browser session.",
                        onClick = onLogin,
                    )
                    SettingsAction(
                        title = "Continue as guest",
                        subtitle = "No account: the library and Home are stored only on this phone.",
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
                                    "Signed in · brand channel"
                                } else {
                                    "Signed in"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onLogout) { Text("Sign out") }
                    }
                    SettingsAction(
                        title = "YouTube Music channel",
                        subtitle = "Your own channel and the brand channels of your Google account.",
                        onClick = { showChannels = true },
                    )
                }
            }

            item {
                SettingsSection("Appearance")
                Text(
                    "Theme",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("system" to "System", "dark" to "Dark", "light" to "Light").forEach { (value, label) ->
                        FilterChip(
                            selected = themeMode == value,
                            onClick = { onThemeMode(value) },
                            label = { Text(label) },
                        )
                    }
                }
                Spacer(Modifier.size(14.dp))
                Text(
                    "Accent color",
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
                SettingsSection("Playback")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Automatically play similar songs",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "When the queue reaches its last song, YouTube Music radio " +
                                "keeps adding similar songs instead of stopping.",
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
                    "Playback speed",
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
                        Text("Equalizer", style = MaterialTheme.typography.titleSmall)
                        Text("Enable audio equalizer effects.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = equalizerEnabled, onCheckedChange = onEqualizerEnabled)
                }
                if (equalizerEnabled) {
                    // The presets are this device's own, read from the equalizer itself. A
                    // device with none says so instead of showing buttons that do nothing.
                    if (equalizerPresets.isEmpty()) {
                        Text(
                            text = "This device has no equalizer presets. " +
                                "They will show up here once a song starts playing, if it has any.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                    } else {
                        Text(
                            "Equalizer preset",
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
                        Text("Volume normalization", style = MaterialTheme.typography.titleSmall)
                        Text("Evens out song volume based on YouTube's measurement of each one.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = loudnessNormalization, onCheckedChange = onLoudnessNormalization)
                }
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection("Content")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Filter explicit content", style = MaterialTheme.typography.titleSmall)
                        Text("Removes songs marked as explicit from lists and radio.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = filterExplicit, onCheckedChange = onFilterExplicit)
                }
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection("Downloads")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Save a copy to Music", style = MaterialTheme.typography.titleSmall)
                        Text("Each new download is also copied to Music/Aeri: other players can see it and it stays if you uninstall the app. It takes twice the space.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = exportDownloads, onCheckedChange = onExportDownloads)
                }
            }

            item {
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection("Data")
                SettingsAction(
                    title = "Clear recent searches",
                    subtitle = "Deletes the search history.",
                    onClick = onClearSearches,
                )
                SettingsAction(
                    title = "Clear local library",
                    subtitle = "Liked songs, recents, saved playlists and downloads.",
                    onClick = { confirmClear = true },
                )
            }

            item {
                HorizontalDivider()
                SettingsSection("About")
                SettingsInfo("Aeri Mobile", "Version ${BuildConfig.VERSION_NAME}")
                SettingsInfo(
                    "Music engine",
                    "NewPipeExtractor (GPL-3.0). YouTube Music search, albums, playlists and audio.",
                )
                SettingsInfo(
                    "Inspired by Aeri",
                    "grapedjuice's YouTube Music desktop client (formerly ytm-rs), " +
                        "also GPL-3.0. This is a separate app, not an official version of it.",
                )
                SettingsInfo(
                    "Notice",
                    "This app is not affiliated with YouTube or Google. It uses public YouTube Music data. Signing in is optional and is only stored on this device.",
                )
                Spacer(Modifier.size(18.dp))
                Text(
                    "Made with care to listen to music without a browser in the background.",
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
            title = { Text("Clear the local library?") },
            text = { Text("Your liked songs, recent songs, saved playlists and downloaded songs will be deleted from this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAll()
                        confirmClear = false
                    },
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            },
        )
    }

    if (showChannels) {
        AlertDialog(
            onDismissRequest = { showChannels = false },
            title = { Text("Account channels") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (channelsUi.loading) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Looking up your account's channels…",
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
                        TextButton(onClick = onLoadChannels) { Text("Retry") }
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
                                    if (channel.isBrand) append("Brand channel")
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
                            "Google sign-in",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "If you are signed in to more than one Google account, choose which " +
                                "one the app acts as.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            (0..3).forEach { index ->
                                FilterChip(
                                    selected = channelsUi.authUser == index,
                                    onClick = { onSelectAuthUser(index) },
                                    label = { Text("Account ${index + 1}") },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showChannels = false }) { Text("Done") }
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
