package com.ytmrs.mobile.ui.screens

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

/** The switches of Reproducción the playback service follows by itself. */
@Composable
fun PlaybackSettings(prefs: Prefs, signedIn: Boolean) {
    val skipSilence by prefs.skipSilence.collectAsStateWithLifecycle()
    val sponsorBlock by prefs.sponsorBlock.collectAsStateWithLifecycle()
    val reportHistory by prefs.reportHistory.collectAsStateWithLifecycle()

    SwitchRow(
        title = "Saltar silencios",
        subtitle = "Pasa por alto los silencios dentro y al final de las canciones.",
        checked = skipSilence,
        onChange = prefs::setSkipSilence,
    )
    SwitchRow(
        title = "Saltar lo que no es música",
        subtitle = "En vídeos musicales, salta conversaciones, escenas y patrocinios según los " +
            "marca la comunidad de SponsorBlock. No se le dice qué canción suena.",
        checked = sponsorBlock,
        onChange = prefs::setSponsorBlock,
    )
    if (signedIn) {
        SwitchRow(
            title = "Guardar en tu historial de YouTube",
            subtitle = "Lo que escuches aquí aparecerá en el historial de tu cuenta y contará " +
                "para sus recomendaciones.",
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
