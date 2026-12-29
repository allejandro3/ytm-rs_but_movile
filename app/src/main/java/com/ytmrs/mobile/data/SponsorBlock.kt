package com.ytmrs.mobile.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** A stretch of a video to skip. [videoSeconds] is the length it was marked on, 0 if unknown. */
data class SkipSegment(val startMs: Long, val endMs: Long, val videoSeconds: Double) {
    /**
     * Whether it was marked on a cut this long. On a longer or shorter upload of the same
     * video it would skip the wrong part.
     */
    fun fits(durationMs: Long): Boolean =
        videoSeconds <= 0 || abs(videoSeconds - durationMs / 1000.0) < 3
}

/**
 * [SponsorBlock](https://sponsor.ajay.app): the parts of music videos its community marked as
 * not music (talking, skits, what comes before the song) or as sponsor breaks. Album songs
 * have none. It is asked by the first four digits of a hash of the video id, as its own
 * extension does, so the server never learns which song is playing.
 */
class SponsorBlock(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
) {
    private val cache = object : LinkedHashMap<String, List<SkipSegment>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SkipSegment>>?) =
            size > 100
    }

    /** What to skip in [videoId], in order. Empty when there is nothing or it did not answer. */
    suspend fun segments(videoId: String): List<SkipSegment> = withContext(Dispatchers.IO) {
        synchronized(cache) { cache[videoId] }?.let { return@withContext it }
        try {
            fetch(videoId).also { synchronized(cache) { cache[videoId] = it } }
        } catch (error: IOException) {
            Log.d("YtmSponsor", "Sin respuesta: ${error.message}")
            emptyList()
        }
    }

    private fun fetch(videoId: String): List<SkipSegment> {
        val prefix = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
            .take(2).joinToString("") { "%02x".format(it) }
        val url = "https://sponsor.ajay.app/api/skipSegments/$prefix".toHttpUrl().newBuilder()
            .addQueryParameter("categories", """["music_offtopic","sponsor","selfpromo","interaction"]""")
            .addQueryParameter("actionType", "skip")
            .build()
        val text = client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            // No video with that prefix has any.
            if (response.code == 404) return emptyList()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body?.string().orEmpty()
        }
        val videos = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val rows = (0 until videos.length()).mapNotNull { videos.optJSONObject(it) }
            .firstOrNull { it.optString("videoID") == videoId }
            ?.optJSONArray("segments") ?: return emptyList()
        return (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            .filter { it.optString("actionType") == "skip" }
            .mapNotNull { row ->
                val range = row.optJSONArray("segment") ?: return@mapNotNull null
                val start = range.optDouble(0, 0.0)
                val end = range.optDouble(1, 0.0)
                if (end <= start + 0.5) return@mapNotNull null
                SkipSegment(
                    (start * 1000).toLong(),
                    (end * 1000).toLong(),
                    row.optDouble("videoDuration", 0.0),
                )
            }
            .sortedBy { it.startMs }
    }
}
