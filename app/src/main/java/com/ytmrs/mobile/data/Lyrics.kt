package com.ytmrs.mobile.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** One line of a synced lyric: when it starts and what it says. */
data class LyricLine(val timeMs: Long, val text: String)

/**
 * A song's lyrics. [lines] is populated when the source has timed (LRC) lyrics; [plain] is the
 * untimed text used when there is no timing, and [instrumental] marks a track with no words.
 */
data class Lyrics(
    val lines: List<LyricLine>,
    val plain: String?,
    val instrumental: Boolean,
    val source: String,
) {
    val isSynced: Boolean get() = lines.isNotEmpty()

    /** Index of the line that should be lit at [positionMs], or -1 during the intro. */
    fun indexAt(positionMs: Long): Int {
        if (lines.isEmpty() || positionMs < lines.first().timeMs) return -1
        return lines.indexOfLast { it.timeMs <= positionMs }
    }
}

/** What the player screen knows about the current song's lyrics. */
sealed interface LyricsUiState {
    data object Idle : LyricsUiState
    data object Loading : LyricsUiState
    data class Ready(val lyrics: Lyrics) : LyricsUiState
    data class Unavailable(val message: String) : LyricsUiState
}

/**
 * Lyrics from [LRCLIB](https://lrclib.net), the same open database the desktop client uses as
 * one of its Better Lyrics sources. It returns LRC (timed) lyrics for most songs and plain text
 * for the rest, needs no account, and is queried by track/artist/duration rather than by video
 * id, so a song found in YouTube Music resolves even when its upload is not the album version.
 *
 * Results (including "not found") are cached in memory for the session: skipping back and forth
 * through a queue does not hammer the API, and a song without lyrics is only asked about once.
 */
class LyricsRepository {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val cache = object : LinkedHashMap<String, Lyrics?>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics?>?): Boolean =
            size > MAX_CACHE
    }

    /** Drops the cached answer for [trackId], so "Reintentar" really asks the source again. */
    fun forget(trackId: String) {
        synchronized(cache) { cache.remove(trackId) }
    }

    /** Returns the lyrics for [track], or null when the source has none. Never throws. */
    suspend fun lyricsFor(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        synchronized(cache) {
            if (cache.containsKey(track.id)) return@withContext cache[track.id]
        }
        if (track.isLive) {
            synchronized(cache) { cache[track.id] = null }
            return@withContext null
        }
        val fetched = runCatching { fetch(track) }
            .onFailure { Log.d(TAG, "LRCLIB falló para ${track.id}: ${it.message}") }
            .getOrNull()
        synchronized(cache) { cache[track.id] = fetched }
        fetched
    }

    /**
     * At most four requests, most-likely match first: exact canonical title, exact raw title,
     * then the same two through search (which tolerates small differences and picks the closest
     * duration). Keeping it short matters when the phone is offline or LRCLIB is slow.
     */
    private fun fetch(track: Track): Lyrics? {
        val titles = titleCandidates(track.title, track.artist)
        val artists = artistCandidates(track.artist)
        val duration = track.durationSeconds.takeIf { it >= 30 && it <= 7200 }
        val canonicalTitle = titles.firstOrNull() ?: track.title.trim()
        val rawTitle = track.title.trim()
        val primaryArtist = artists.firstOrNull() ?: track.artist.trim()
        val secondArtist = artists.getOrNull(1) ?: primaryArtist
        getExact(canonicalTitle, primaryArtist, duration)?.let { return it }
        if (rawTitle != canonicalTitle) {
            getExact(rawTitle, primaryArtist, duration)?.let { return it }
        }
        search(canonicalTitle, primaryArtist, duration)?.let { return it }
        if (rawTitle != canonicalTitle || secondArtist != primaryArtist) {
            search(rawTitle, secondArtist, duration)?.let { return it }
        }
        return null
    }

    private fun getExact(title: String, artist: String, duration: Long?): Lyrics? {
        val url = BASE.toHttpUrl().newBuilder()
            .addPathSegment("api")
            .addPathSegment("get")
            .addQueryParameter("track_name", title)
            .addQueryParameter("artist_name", artist)
            .apply { duration?.let { addQueryParameter("duration", it.toString()) } }
            .build()
        val body = requestText(url.toString()) ?: return null
        val item = runCatching { JSONObject(body) }.getOrNull() ?: return null
        return parseItem(item)
    }

    private fun search(title: String, artist: String, duration: Long?): Lyrics? {
        val url = BASE.toHttpUrl().newBuilder()
            .addPathSegment("api")
            .addPathSegment("search")
            .addQueryParameter("track_name", title)
            .addQueryParameter("artist_name", artist)
            .build()
        val body = requestText(url.toString()) ?: return null
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return null
        var best: JSONObject? = null
        var bestScore = Long.MAX_VALUE
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val hasSynced = item.stringOrNull("syncedLyrics") != null
            val hasPlain = item.stringOrNull("plainLyrics") != null
            if (!hasSynced && !hasPlain && !item.optBoolean("instrumental")) continue
            // Timed lyrics win over plain text; among equals, the closest duration wins.
            val diff = duration?.let { requested ->
                val actual = item.optDouble("duration", requested.toDouble())
                abs(actual - requested).toLong()
            } ?: 0L
            val score = (if (hasSynced) 0L else 1_000_000L) + diff
            if (score < bestScore) {
                bestScore = score
                best = item
            }
        }
        return best?.let(::parseItem)
    }

    private fun requestText(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.d(TAG, "LRCLIB ${response.code}")
                    return@use null
                }
                response.body?.string()
            }
        }.getOrNull()
    }

    private fun parseItem(item: JSONObject): Lyrics? {
        val instrumental = item.optBoolean("instrumental", false)
        val plain = item.stringOrNull("plainLyrics")
        val synced = item.stringOrNull("syncedLyrics")?.let(::parseLrc).orEmpty()
        if (synced.isEmpty() && plain == null && !instrumental) return null
        return Lyrics(
            lines = synced,
            plain = plain,
            instrumental = instrumental,
            source = "LRCLIB",
        )
    }

    /**
     * Parses standard LRC. A line can carry several timestamps (the chorus repeats by listing
     * them together), and enhanced LRC adds `<mm:ss.xx>` word tags inside the text; the word
     * tags are dropped because the app highlights whole lines. Empty timed lines are ignored.
     */
    private fun parseLrc(raw: String): List<LyricLine> {
        val offsetMs = OFFSET_TAG.find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val result = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { rawLine ->
            val tags = TIME_TAG.findAll(rawLine).toList()
            if (tags.isEmpty()) return@forEach
            val text = WORD_TAG
                .replace(rawLine.substring(tags.last().range.last + 1), "")
                .trim()
            if (text.isEmpty()) return@forEach
            for (tag in tags) {
                val minutes = tag.groupValues[1].toLongOrNull() ?: continue
                val seconds = tag.groupValues[2].toLongOrNull() ?: continue
                val fraction = when (val digits = tag.groupValues[3]) {
                    "" -> 0L
                    else -> when (digits.length) {
                        1 -> digits.toLong() * 100
                        2 -> digits.toLong() * 10
                        else -> digits.take(3).toLong()
                    }
                }
                val timeMs = ((minutes * 60 + seconds) * 1000 + fraction - offsetMs)
                    .coerceAtLeast(0L)
                result.add(LyricLine(timeMs, text))
            }
        }
        return result.sortedBy { it.timeMs }
    }

    private fun JSONObject.stringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name).trim().takeIf { it.isNotEmpty() }

    /**
     * The song title as stored, plus the forms LRCLIB expects: YouTube Music often titles a row
     * "Artist - Song (Official Video)", while the database stores just "Song". The canonical
     * form is tried first so the common case is a single request.
     */
    private fun titleCandidates(rawTitle: String, rawArtist: String): List<String> {
        val title = rawTitle.trim()
        val primaryArtist = artistCandidates(rawArtist).firstOrNull().orEmpty()
        val withoutArtist = if (
            primaryArtist.isNotEmpty() &&
            title.startsWith(primaryArtist, ignoreCase = true)
        ) {
            title.substring(primaryArtist.length).trimStart(' ', '-', '–', '—', ':', '|')
        } else {
            title
        }
        val candidates = mutableListOf<String>()
        fun add(value: String) {
            // "Song (feat. X)" loses its "feat." tail and would keep a dangling "(".
            val clean = value.trim().trimEnd(' ', '(', '[', '-', '–', '—').trim()
            if (clean.isNotEmpty() && clean !in candidates) candidates.add(clean)
        }
        add(FEATURING.replace(NOISE_SUFFIX.replace(withoutArtist, ""), "").trim())
        add(NOISE_SUFFIX.replace(withoutArtist, "").trim())
        add(withoutArtist)
        add(NOISE_SUFFIX.replace(title, "").trim())
        add(title)
        return candidates
    }

    /** The full artist credit, plus its first name for "A & B" / "A • B" credits. */
    private fun artistCandidates(raw: String): List<String> {
        val artist = raw.trim().removeSuffix(" - Topic").trim()
        val first = ARTIST_SPLIT.split(artist).firstOrNull()?.trim().orEmpty()
        return listOf(artist, first)
            .filter { it.isNotBlank() }
            .distinct()
    }

    private companion object {
        const val TAG = "YtmLyrics"
        const val BASE = "https://lrclib.net"
        const val MAX_CACHE = 120
        val USER_AGENT = "ytm-rs-mobile/0.1.0 (Android; lyrics)"
        val TIME_TAG = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
        val WORD_TAG = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")
        val OFFSET_TAG = Regex("\\[offset:\\s*([+-]?\\d+)]", RegexOption.IGNORE_CASE)
        val NOISE_SUFFIX = Regex(
            "\\s*[\\[(][^)\\]]*(?:official|video|audio|lyric|visuali[sz]er|remaster|deluxe|edition)" +
                "[^)\\]]*[)\\]]",
            RegexOption.IGNORE_CASE,
        )
        val FEATURING = Regex(
            "\\s+(?:feat\\.?|ft\\.?|featuring)\\s+.*$",
            RegexOption.IGNORE_CASE,
        )
        val ARTIST_SPLIT = Regex(
            "\\s*(?:•|&|/|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b)\\s*",
            RegexOption.IGNORE_CASE,
        )
    }
}
