package com.ytmrs.mobile.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The queue as it was left: its songs, which one was on and where it was. */
data class SavedQueue(val tracks: List<Track>, val index: Int, val positionMs: Long)

/** Keeps the queue on the phone, so closing the app does not lose it. */
class QueueStore(private val file: File) {
    /** Replaces what was kept. An empty queue leaves nothing behind. */
    @Synchronized
    fun save(queue: SavedQueue) {
        if (queue.tracks.isEmpty()) {
            file.delete()
            return
        }
        // A radio left on for days: the songs around the current one are what matters.
        val from = (queue.index - MAX_SONGS / 2).coerceIn(0, (queue.tracks.size - MAX_SONGS).coerceAtLeast(0))
        val kept = queue.tracks.drop(from).take(MAX_SONGS)
        val json = JSONObject()
            .put("index", queue.index - from)
            .put("position", queue.positionMs)
            .put("tracks", JSONArray().apply { kept.forEach { put(it.toJson()) } })
        runCatching {
            // Written aside and moved, so being closed halfway does not leave half a queue.
            val fresh = File(file.path + ".new")
            fresh.writeText(json.toString())
            if (!fresh.renameTo(file)) {
                file.delete()
                fresh.renameTo(file)
            }
        }.onFailure { Log.d("YtmQueue", "No se pudo guardar la cola: ${it.message}") }
    }

    @Synchronized
    fun load(): SavedQueue? = runCatching {
        val json = JSONObject(file.readText())
        val tracks = json.getJSONArray("tracks").toTrackList().filter { it.id.isNotBlank() }
        if (tracks.isEmpty()) return null
        SavedQueue(
            tracks = tracks,
            index = json.optInt("index").coerceIn(tracks.indices),
            positionMs = json.optLong("position").coerceAtLeast(0L),
        )
    }.getOrNull()

    private companion object {
        const val MAX_SONGS = 400
    }
}

/**
 * How loud YouTube measured each song, in dB over its own target (positive is louder). It
 * comes with the stream, and is kept so a downloaded or cached song has it too.
 */
class LoudnessStore(context: Context) {
    private val sp = context.getSharedPreferences("ytm_loudness", Context.MODE_PRIVATE)

    fun get(videoId: String): Float? =
        if (sp.contains(videoId)) sp.getFloat(videoId, 0f) else null

    fun put(videoId: String, loudnessDb: Float) {
        if (get(videoId) == loudnessDb) return
        val edit = sp.edit()
        if (sp.all.size > MAX_SONGS) edit.clear()
        edit.putFloat(videoId, loudnessDb).apply()
    }

    companion object {
        private const val MAX_SONGS = 3_000

        /** Past this a quiet song would only be flattened by the limiter. */
        private const val MAX_BOOST_DB = 6f

        /** What brings a song to the common level: down as much as needed, up only a little. */
        fun correctionDb(loudnessDb: Float): Float = (-loudnessDb).coerceIn(-30f, MAX_BOOST_DB)
    }
}
