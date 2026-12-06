package com.ytmrs.mobile.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The last home feed that loaded, saved as JSON in the app's private storage.
 *
 * YouTube Music's home feed is built server-side and there is no way to ask for it offline,
 * so without this a guest (or a signed-in user) opening the app with no connection fell back
 * to generic artist searches. Keeping the parsed feed on disk means the Inicio the user saw
 * last time is still there, which is what makes the guest mode feel like a local profile
 * instead of a degraded anonymous mode.
 */
class FeedCache(context: Context) {
    private val file = File(context.filesDir, FEED_FILE)

    /** Saves [sections], replacing the previous feed atomically. */
    fun save(sections: List<FeedSection>) {
        if (sections.isEmpty()) return
        try {
            val array = JSONArray()
            for (section in sections) {
                array.put(
                    JSONObject()
                        .put("title", section.title)
                        .put("songs", JSONArray().apply {
                            section.songs.forEach { put(it.toJson()) }
                        })
                        .put("collections", JSONArray().apply {
                            section.collections.forEach { put(it.toJson()) }
                        }),
                )
            }
            val root = JSONObject()
                .put("savedAt", System.currentTimeMillis())
                .put("sections", array)
            // Write to a sibling first: a half-written file must never replace a good feed.
            val temp = File(file.parentFile, "$FEED_FILE.tmp")
            temp.writeText(root.toString())
            if (!temp.renameTo(file)) {
                file.writeText(root.toString())
                temp.delete()
            }
        } catch (_: Exception) {
            // Best effort: a feed that cannot be written must never break loading.
        }
    }

    /** The stored feed, or null when there is none or it cannot be read. */
    fun load(): List<FeedSection>? = runCatching {
        if (!file.exists()) return null
        val sectionsJson = JSONObject(file.readText()).optJSONArray("sections") ?: return null
        val sections = mutableListOf<FeedSection>()
        for (i in 0 until sectionsJson.length()) {
            val section = sectionsJson.optJSONObject(i) ?: continue
            sections += FeedSection(
                title = section.optString("title"),
                songs = tracks(section.optJSONArray("songs")),
                collections = collections(section.optJSONArray("collections")),
            )
        }
        sections.takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun clear() {
        try {
            file.delete()
        } catch (_: Exception) {
            // Best effort.
        }
    }

    private fun tracks(array: JSONArray?): List<Track> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let(Track::fromJson)
        }
    }

    private fun collections(array: JSONArray?): List<Collection> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let(Collection::fromJson)
        }
    }

    private companion object {
        const val FEED_FILE = "home_feed.json"
    }
}
