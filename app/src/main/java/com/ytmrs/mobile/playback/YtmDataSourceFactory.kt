package com.ytmrs.mobile.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.ytmrs.mobile.data.AudioClient
import com.ytmrs.mobile.data.DownloadManager
import com.ytmrs.mobile.data.MusicRepository
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * ExoPlayer receives playlist entries whose URI is `ytm://audio/<video id>`. When a song is
 * about to be opened, this factory swaps in the real source: the local file if the song was
 * downloaded, otherwise a freshly resolved stream. That keeps the queue native (next/
 * previous, notification controls and gapless playback all work) and makes offline playback
 * invisible to the rest of the app.
 *
 * Each resolved stream is opened with the User-Agent of the client that asked YouTube for
 * it — googlevideo ties URLs to that client and answers 403 to any other. Media3's
 * `DefaultHttpDataSource` would overwrite a per-request User-Agent with the factory's own,
 * so the factory's is left null and every request carries its header in the [DataSpec]
 * instead, HLS playlists and segments included.
 *
 * Streaming songs (the `ytm://` ones) also go through a [SimpleCache], so the head of a
 * song prefetched in the background (see [prefetch]) is already there when its turn comes —
 * the desktop client's staged next track, in Android terms. Local files and HLS playlists
 * bypass the cache: a cached live manifest would go stale.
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
        .setUserAgent(null)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(20_000)
        .setReadTimeoutMs(35_000)

    private val plain = DefaultDataSource.Factory(context, http)

    /** The User-Agent of the stream most recently resolved, for its HLS segments. */
    @Volatile
    private var lastUserAgent: String = AudioClient.NEWPIPE

    private val resolving = ResolvingDataSource.Factory(plain) { dataSpec ->
        if (!dataSpec.uri.scheme.equals("ytm", ignoreCase = true)) {
            // An HLS playlist or segment of a stream already resolved: it goes out with
            // that stream's User-Agent unless the request already carries one.
            val headers = dataSpec.httpRequestHeaders
            if (headers.keys.any { it.equals("User-Agent", ignoreCase = true) }) {
                dataSpec
            } else {
                dataSpec.withAdditionalHeaders(mapOf("User-Agent" to lastUserAgent))
            }
        } else {
            val videoId = dataSpec.uri.lastPathSegment
                ?: throw IOException("Falta el id del vídeo")
            val local: File? = downloads.fileFor(videoId)
            if (local != null) {
                dataSpec.withUri(Uri.fromFile(local))
            } else {
                val resolved = repository.resolveResolvedAudioBlocking(videoId)
                lastUserAgent = resolved.userAgent
                dataSpec
                    .withUri(Uri.parse(resolved.url))
                    .withAdditionalHeaders(resolved.headers())
            }
        }
    }

    private val cache = SimpleCache(
        File(context.cacheDir, "media_cache"),
        LeastRecentlyUsedCacheEvictor(CACHE_MAX_BYTES),
    )

    private val cached = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(resolving)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    override fun createDataSource(): DataSource = SwitchingDataSource()

    /**
     * Picks, per request, the cached source for a streaming song and the plain one for
     * everything else (a downloaded file, an HLS playlist or segment). Deciding needs the
     * resolved stream — a live manifest must not be cached — so a `ytm://` request is
     * resolved here first; the resolver upstream then finds it in the repository's cache.
     */
    private inner class SwitchingDataSource : DataSource {
        private var delegate: DataSource? = null
        private var listener: TransferListener? = null

        override fun addTransferListener(transferListener: TransferListener) {
            listener = transferListener
            delegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val uri = dataSpec.uri
            val videoId = uri.lastPathSegment
            val resolved = if (uri.scheme.equals("ytm", ignoreCase = true) && videoId != null) {
                runCatching { repository.resolveResolvedAudioBlocking(videoId) }.getOrNull()
            } else {
                null
            }
            val useCache = uri.scheme.equals("ytm", ignoreCase = true) &&
                resolved != null &&
                resolved.mimeType != AudioClient.HLS_MIME &&
                videoId != null &&
                downloads.fileFor(videoId) == null
            val chosen = if (useCache) cached.createDataSource() else resolving.createDataSource()
            listener?.let { chosen.addTransferListener(it) }
            delegate = chosen
            return chosen.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate?.read(buffer, offset, length) ?: -1

        override fun close() {
            delegate?.close()
            delegate = null
        }

        override fun getUri(): Uri? = delegate?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            delegate?.responseHeaders ?: emptyMap()
    }

    // ---- Prefetch: the next song, resolved and with its head downloaded -------------------

    private val prefetchExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ytm-prefetch").apply { isDaemon = true }
    }
    private val headExecutor = Executors.newFixedThreadPool(HEAD_WORKERS) { runnable ->
        Thread(runnable, "ytm-prefetch-head").apply { isDaemon = true }
    }

    /** The song a prefetch is for right now; asking for another one supersedes it. */
    private val prefetching = AtomicReference<String?>(null)

    /**
     * Resolves [videoId] and downloads the first blocks of its stream into the cache, in the
     * background: what the desktop client stages while the current song plays, so the wait
     * for YouTube (Premium check, bot check, TV ads) and the first buffering happen then
     * instead of at the change of song. Asking for another song supersedes this one.
     */
    fun prefetch(videoId: String) {
        if (videoId.isBlank()) return
        if (downloads.fileFor(videoId) != null) return
        if (!prefetching.compareAndSet(null, videoId)) {
            if (prefetching.get() == videoId) return
            prefetching.set(videoId)
        }
        prefetchExecutor.execute {
            try {
                if (prefetching.get() != videoId) return@execute
                val resolved = runCatching { repository.resolveResolvedAudioBlocking(videoId) }
                    .onFailure { Log.d(TAG, "Prefetch de $videoId: ${it.message}") }
                    .getOrNull() ?: return@execute
                if (resolved.mimeType == AudioClient.HLS_MIME) return@execute
                if (prefetching.get() != videoId) return@execute
                fetchHead(videoId)
            } finally {
                prefetching.compareAndSet(videoId, null)
            }
        }
    }

    /** The first [HEAD_BYTES] of the song, in [HEAD_WORKERS] parallel ranges, into the cache. */
    private fun fetchHead(videoId: String) {
        val futures = (0 until HEAD_WORKERS).map { worker ->
            headExecutor.submit(Runnable { fetchRange(videoId, worker * BLOCK_BYTES, BLOCK_BYTES) })
        }
        futures.forEach { future -> runCatching { future.get() } }
    }

    private fun fetchRange(videoId: String, start: Int, length: Int) {
        val source = createDataSource()
        try {
            val spec = DataSpec.Builder()
                .setUri(Uri.parse("ytm://audio/$videoId"))
                .setPosition(start.toLong())
                .setLength(length.toLong())
                .build()
            source.open(spec)
            val buffer = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0) {
                val read = source.read(buffer, 0, minOf(buffer.size, remaining))
                if (read < 0) break
                remaining -= read
            }
        } catch (error: Exception) {
            Log.d(TAG, "Prefetch de $videoId (${start}B): ${error.message}")
        } finally {
            runCatching { source.close() }
        }
    }

    /** Stops background work and releases the cache; the service owns this factory. */
    fun release() {
        prefetchExecutor.shutdownNow()
        headExecutor.shutdownNow()
        runCatching { cache.release() }
    }

    companion object {
        const val USER_AGENT = AudioClient.NEWPIPE

        private const val TAG = "YtmPrefetch"
        /** The streaming cache's ceiling: weeks of song heads, not whole albums. */
        private const val CACHE_MAX_BYTES = 200L * 1024 * 1024
        /** How much of the next song is downloaded ahead of time (~2 MB). */
        private const val BLOCK_BYTES = 512 * 1024
        private const val HEAD_WORKERS = 4
    }
}
