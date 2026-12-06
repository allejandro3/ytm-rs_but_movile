package com.ytmrs.mobile.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import com.ytmrs.mobile.data.DownloadManager
import com.ytmrs.mobile.data.MusicRepository
import java.io.File
import java.io.IOException

/**
 * ExoPlayer receives playlist entries whose URI is `ytm://audio/<video id>`. When a song is
 * about to be opened, this factory swaps in the real source: the local file if the song was
 * downloaded, otherwise a fresh NewPipeExtractor URL. That keeps the queue native (next/
 * previous, notification controls and gapless playback all work) and makes offline playback
 * invisible to the rest of the app.
 */
@UnstableApi
class YtmDataSourceFactory(
    context: Context,
    private val repository: MusicRepository,
    private val downloads: DownloadManager,
) : DataSource.Factory {
    // DefaultDataSource reads file:// as well as http(s)://, which is what lets downloaded
    // songs and streaming songs share the same `ytm://audio/<id>` queue entries.
    private val http = DefaultHttpDataSource.Factory()
        .setUserAgent(USER_AGENT)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(20_000)
        .setReadTimeoutMs(35_000)

    private val upstream = DefaultDataSource.Factory(context, http)

    private val resolving = ResolvingDataSource.Factory(upstream) { dataSpec ->
        // Only our own `ytm://audio/<id>` entries need resolving. HLS playlists and segments
        // arrive here as normal http(s) URLs and must be left untouched.
        if (!dataSpec.uri.scheme.equals("ytm", ignoreCase = true)) {
            dataSpec
        } else {
            val videoId = dataSpec.uri.lastPathSegment
                ?: throw IOException("Falta el id del vídeo")
            val local: File? = downloads.fileFor(videoId)
            if (local != null) {
                dataSpec.withUri(Uri.fromFile(local))
            } else {
                dataSpec.withUri(Uri.parse(repository.resolveAudioUrlBlocking(videoId)))
            }
        }
    }

    override fun createDataSource(): DataSource = resolving.createDataSource()

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}