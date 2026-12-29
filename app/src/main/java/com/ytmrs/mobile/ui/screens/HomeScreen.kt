package com.ytmrs.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.SearchKind
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.ui.components.CollectionCard
import com.ytmrs.mobile.ui.components.SectionHeader
import com.ytmrs.mobile.ui.components.TrackCard
import java.util.Calendar

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onSearch: (String?) -> Unit,
    onOpenCollection: (Collection) -> Unit,
    onOpenArtist: (String) -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onOpenSettings: () -> Unit,
    onLogin: () -> Unit,
) {
    val sections by viewModel.sections.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val account by viewModel.account.collectAsStateWithLifecycle()
    val guest by viewModel.guest.collectAsStateWithLifecycle()
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val greeting = when (hour) {
        in 5..11 -> "Buenos días"
        in 12..18 -> "Buenas tardes"
        else -> "Buenas noches"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding(),
        contentPadding = PaddingValues(top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Aeri Mobile",
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = { viewModel.refresh(force = true) }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Actualizar")
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Ajustes")
                }
            }
        }

        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clickable { onSearch(null) },
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Busca canciones, artistas o playlists",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (account == null && !guest) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                ) {
                    Row(
                        Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Tu inicio personalizado",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                "Inicia sesión para ver recomendaciones según lo que escuchas.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onLogin) { Text("Entrar") }
                    }
                }
            }
        }

        item {
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "Para ti" to "mix para ti",
                    "Chill" to "chill music",
                    "Fiesta" to "party hits",
                    "Foco" to "lofi study beats",
                    "Dormir" to "sleep music",
                    "Workout" to "workout music",
                ).forEach { (label, query) ->
                    SuggestionChip(
                        onClick = { onSearch(query) },
                        label = { Text(label) },
                    )
                }
            }
        }

        if (recent.isNotEmpty()) {
            val recentTracks = recent.take(12)
            item {
                SectionHeader(title = "Escuchado recientemente")
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(recentTracks, key = { "recent-${it.id}" }) { track ->
                        val index = recentTracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                        TrackCard(
                            track = track,
                            onClick = { onPlay(recentTracks, index) },
                        )
                    }
                }
            }
        }

        sections.forEach { section ->
            item(key = "header-${section.id}") {
                val action: (() -> Unit)? = section.kind?.let { kind ->
                    if (kind == SearchKind.SONGS) {
                        { onOpenArtist(section.title) }
                    } else {
                        { section.query?.let { onSearch(it) } }
                    }
                }
                SectionHeader(
                    title = section.title,
                    actionLabel = if (action != null) "Ver todo" else null,
                    onAction = action,
                )
            }
            item(key = "content-${section.id}") {
                when {
                    section.loading -> LoadingCards()
                    section.songs.isNotEmpty() -> LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(section.songs, key = { "${section.id}-${it.id}" }) { track ->
                            val index = section.songs.indexOf(track)
                            TrackCard(
                                track = track,
                                onClick = { onPlay(section.songs, index) },
                            )
                        }
                    }
                    section.collections.isNotEmpty() -> LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(section.collections, key = { "${section.id}-${it.url}" }) { collection ->
                            CollectionCard(
                                collection = collection,
                                onClick = { onOpenCollection(collection) },
                            )
                        }
                    }
                    section.error != null -> Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "No se pudo cargar esta fila.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.refresh(force = true) }) { Text("Reintentar") }
                    }
                    else -> Text(
                        text = "Sin resultados por ahora.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadingCards() {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        repeat(3) {
            Column(Modifier.width(150.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth(0.8f)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth(0.55f)
                        .height(10.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            }
        }
    }
}
