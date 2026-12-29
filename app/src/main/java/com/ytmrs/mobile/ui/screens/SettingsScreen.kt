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
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Volver")
            }
            Text("Ajustes", style = MaterialTheme.typography.titleLarge)
        }

        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                SettingsSection("Cuenta")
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
                            Text("Invitado", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Perfil local · todo se guarda en este teléfono",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    SettingsAction(
                        title = "Iniciar sesión con Google",
                        subtitle = "Inicio personalizado y contenido que necesita cuenta.",
                        onClick = onLogin,
                    )
                    SettingsAction(
                        title = "Salir del modo invitado",
                        subtitle = "Vuelve al estado sin perfil. La biblioteca y las descargas se conservan.",
                        onClick = onGuestLogout,
                    )
                } else if (account == null) {
                    SettingsAction(
                        title = "Iniciar sesión con Google",
                        subtitle = "Inicio personalizado y contenido que necesita cuenta. Se pega la sesión del navegador.",
                        onClick = onLogin,
                    )
                    SettingsAction(
                        title = "Entrar como invitado",
                        subtitle = "Sin cuenta: la biblioteca y el Inicio se guardan solo en este teléfono.",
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
                                    "Sesión iniciada · canal de marca"
                                } else {
                                    "Sesión iniciada"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onLogout) { Text("Salir") }
                    }
                    SettingsAction(
                        title = "Canal de YouTube Music",
                        subtitle = "Tu canal propio y los canales de marca de tu cuenta de Google.",
                        onClick = { showChannels = true },
                    )
                }
            }

            item {
                SettingsSection("Apariencia")
                Text(
                    "Tema",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("system" to "Sistema", "dark" to "Oscuro", "light" to "Claro").forEach { (value, label) ->
                        FilterChip(
                            selected = themeMode == value,
                            onClick = { onThemeMode(value) },
                            label = { Text(label) },
                        )
                    }
                }
                Spacer(Modifier.size(14.dp))
                Text(
                    "Color de acento",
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
                SettingsSection("Reproducción")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Reproducir canciones similares automáticamente",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "Al llegar a la última canción de la cola, la radio de YouTube Music " +
                                "sigue añadiendo canciones parecidas en lugar de parar.",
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
                    "Velocidad de reproducción",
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
                        Text("Ecualizador", style = MaterialTheme.typography.titleSmall)
                        Text("Activar efectos de ecualización de audio.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = equalizerEnabled, onCheckedChange = onEqualizerEnabled)
                }
                if (equalizerEnabled) {
                    // The presets are this device's own, read from the equalizer itself. A
                    // device with none says so instead of showing buttons that do nothing.
                    if (equalizerPresets.isEmpty()) {
                        Text(
                            text = "Este dispositivo no tiene preajustes de ecualizador. " +
                                "Aparecerán aquí cuando empiece a sonar una canción, si los tiene.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                    } else {
                        Text(
                            "Preajuste del ecualizador",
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
                        Text("Normalización de volumen", style = MaterialTheme.typography.titleSmall)
                        Text("Iguala el volumen de las canciones según lo que YouTube mide de cada una.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = loudnessNormalization, onCheckedChange = onLoudnessNormalization)
                }
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection("Contenido")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Filtrar contenido explícito", style = MaterialTheme.typography.titleSmall)
                        Text("Saca de las listas y de la radio las canciones marcadas como explícitas.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = filterExplicit, onCheckedChange = onFilterExplicit)
                }
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection("Descargas")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Guardar copia en Música", style = MaterialTheme.typography.titleSmall)
                        Text("Cada descarga nueva se copia también en Música/Aeri: la ven otros reproductores y sigue ahí si desinstalas la app. Ocupa el doble.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = exportDownloads, onCheckedChange = onExportDownloads)
                }
            }

            item {
                Spacer(Modifier.size(10.dp))
                HorizontalDivider()
                SettingsSection("Datos")
                SettingsAction(
                    title = "Borrar búsquedas recientes",
                    subtitle = "Elimina el historial del buscador.",
                    onClick = onClearSearches,
                )
                SettingsAction(
                    title = "Borrar biblioteca local",
                    subtitle = "Me gusta, recientes, playlists guardadas y descargas.",
                    onClick = { confirmClear = true },
                )
            }

            item {
                HorizontalDivider()
                SettingsSection("Acerca de")
                SettingsInfo("Aeri Mobile", "Versión ${BuildConfig.VERSION_NAME}")
                SettingsInfo(
                    "Motor de música",
                    "NewPipeExtractor (GPL-3.0). Búsqueda, álbumes, playlists y audio de YouTube Music.",
                )
                SettingsInfo(
                    "Inspirado en Aeri",
                    "El cliente de escritorio de YouTube Music de grapedjuice (antes ytm-rs), " +
                        "también GPL-3.0. Esta es una app aparte, no una versión oficial suya.",
                )
                SettingsInfo(
                    "Aviso",
                    "Esta app no está afiliada a YouTube ni a Google. Usa datos públicos de YouTube Music. El inicio de sesión es opcional y solo se guarda en este dispositivo.",
                )
                Spacer(Modifier.size(18.dp))
                Text(
                    "Hecho con cariño para escuchar música sin un navegador de fondo.",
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
            title = { Text("¿Borrar la biblioteca local?") },
            text = { Text("Se eliminarán en este dispositivo tus Me gusta, canciones recientes, playlists guardadas y canciones descargadas.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAll()
                        confirmClear = false
                    },
                ) { Text("Borrar") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancelar") }
            },
        )
    }

    if (showChannels) {
        AlertDialog(
            onDismissRequest = { showChannels = false },
            title = { Text("Canales de la cuenta") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (channelsUi.loading) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Consultando los canales de tu cuenta…",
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
                        TextButton(onClick = onLoadChannels) { Text("Reintentar") }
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
                                    if (channel.isBrand) append("Canal de marca")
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
                            "Inicio de sesión de Google",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "Si has iniciado sesión con más de una cuenta de Google, elige con " +
                                "cuál actúa la app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            (0..3).forEach { index ->
                                FilterChip(
                                    selected = channelsUi.authUser == index,
                                    onClick = { onSelectAuthUser(index) },
                                    label = { Text("Cuenta ${index + 1}") },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showChannels = false }) { Text("Hecho") }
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
