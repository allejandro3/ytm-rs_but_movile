package com.ytmrs.mobile.data

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** How exporting a downloaded song to the shared Music folder went. */
enum class ExportResult {
    /** The copy is now in Music/YTM. */
    EXPORTED,

    /** It was already there: nothing was written again. */
    ALREADY_THERE,

    /** It could not be written (no permission, no space, no file). */
    FAILED,
}

/** A song that lives on the phone and plays without a connection. */
data class DownloadEntry(
    val id: String,
    val title: String,
    val artist: String,
    val durationSeconds: Long,
    val sizeBytes: Long,
    val downloadedAt: Long,
    /** Local JPEG copy of the artwork, so it loads offline too. */
    val artworkPath: String?,
) {
    /** Track built so the queue, the library and the notification behave normally. */
    fun toTrack(): Track = Track(
        id = id,
        title = title,
        artist = artist,
        thumbnail = artworkPath?.let { "file://$it" },
        durationSeconds = durationSeconds,
        url = "https://music.youtube.com/watch?v=$id",
    )

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("artist", artist)
        .put("duration", durationSeconds)
        .put("size", sizeBytes)
        .put("at", downloadedAt)
        .put("artwork", artworkPath ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): DownloadEntry = DownloadEntry(
            id = o.optString("id"),
            title = o.optString("title"),
            artist = o.optString("artist"),
            durationSeconds = o.optLong("duration"),
            sizeBytes = o.optLong("size"),
            downloadedAt = o.optLong("at"),
            artworkPath = o.optString("artwork").takeIf { it.isNotBlank() && it != "null" },
        )
    }
}

/** Live download progress, keyed by video id. Not persisted: partial downloads restart. */
data class DownloadProgress(
    val percent: Int = -1,
    val phase: Phase = Phase.DOWNLOADING,
) {
    enum class Phase { DOWNLOADING, FAILED }
}

/**
 * Downloads songs as M4A into the app's private storage and remembers them across restarts.
 *
 * The queue keeps using `ytm://audio/<videoId>`, so nothing else in the app changes:
 * [com.ytmrs.mobile.playback.YtmDataSourceFactory] checks the local file first and only
 * asks NewPipeExtractor for a stream URL when the song was not downloaded.
 */
class DownloadManager(
    private val context: Context,
    private val repository: MusicRepository,
    private val prefs: Prefs,
    /** Asks for a song's lyrics so they are kept on the phone with it. */
    private val saveLyrics: suspend (Track) -> Unit = {},
) {
    private val directory = File(context.filesDir, "downloads").apply { mkdirs() }
    private val sp = context.getSharedPreferences("ytm_downloads", Context.MODE_PRIVATE)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** Album-sized batches are run by [com.ytmrs.mobile.playback.DownloadService]. */
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val cancelledIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val _songs = MutableStateFlow(readEntries())
    val songs: StateFlow<List<DownloadEntry>> = _songs.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = _progress.asStateFlow()

    private val _totalBytes = MutableStateFlow(computeTotalBytes())
    val totalBytes: StateFlow<Long> = _totalBytes.asStateFlow()

    fun fileFor(id: String): File? {
        val file = File(directory, "$id.m4a")
        return file.takeIf { it.isFile() && it.length() > 0 }
    }

    fun metadataFor(id: String): DownloadEntry? = _songs.value.firstOrNull { it.id == id }

    fun isDownloaded(id: String): Boolean =
        fileFor(id) != null && _songs.value.any { it.id == id }

    fun progressOf(id: String): DownloadProgress? = _progress.value[id]

    /**
     * Downloads [track] to private storage. Safe to call for a downloaded song: it is a no-op.
     * The temporary `.part` file is renamed into place, so interrupted downloads never show up
     * as playable.
     */
    suspend fun download(track: Track) = withContext(Dispatchers.IO) {
        // A live stream has no finite file to keep: its HLS manifest is only valid live.
        if (track.isLive) return@withContext
        if (isDownloaded(track.id)) return@withContext
        if (_progress.value[track.id]?.phase == DownloadProgress.Phase.DOWNLOADING) return@withContext
        // A cancel that arrived while this song was still queued in an album batch: bail out
        // before touching the network or publishing a progress row that would never go away.
        if (cancelCleanup(track.id)) {
            discardFiles(track.id)
            return@withContext
        }
        val partial = File(directory, "${track.id}.part")
        partial.delete()
        _progress.update { it + (track.id to DownloadProgress()) }
        runCatching {
            val resolved = repository.resolveDownloadAudioBlocking(track.id)
            if (resolved.mimeType == AudioClient.HLS_MIME) {
                throw IOException(str(R.string.this_live_stream_can_t_be_downloaded))
            }
            val request = Request.Builder()
                .url(resolved.url)
                .header("User-Agent", resolved.userAgent)
                .build()
            val call = client.newCall(request)
            activeCalls[track.id] = call
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val body = response.body ?: throw IOException("Empty response")
                    val length = body.contentLength().takeIf { it > 0 }
                    var readTotal = 0L
                    var lastPercent = 0
                    partial.outputStream().use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                // isActive catches coroutine cancellation; the call itself is
                                // cancelled below, because a blocking read ignores the coroutine.
                                if (!isActive || wasCancelled(track.id)) throw IOException("Cancelled")
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                readTotal += read
                                val percent = if (length != null) {
                                    ((readTotal * 100) / length).toInt().coerceIn(0, 100)
                                } else {
                                    -1
                                }
                                if (percent >= lastPercent + 5) {
                                    lastPercent = percent
                                    publishProgress(track.id, percent)
                                }
                            }
                            output.flush()
                        }
                    }
                }
            } finally {
                activeCalls.remove(track.id)
            }
            val finalFile = File(directory, "${track.id}.m4a")
            if (!partial.renameTo(finalFile)) {
                partial.copyTo(finalFile, overwrite = true)
                partial.delete()
            }
            writeM4aTags(finalFile, track.title, track.artist)
            publishProgress(track.id, 100)
            val artwork = saveArtwork(track.thumbnail, track.id)
            add(
                DownloadEntry(
                    id = track.id,
                    title = track.title,
                    artist = track.artist,
                    durationSeconds = track.durationSeconds,
                    sizeBytes = finalFile.length(),
                    downloadedAt = System.currentTimeMillis(),
                    artworkPath = artwork?.absolutePath,
                ),
            )
            _totalBytes.value = computeTotalBytes()
        }
            .onSuccess {
                // A cancel that lands after the last chunk still has to leave nothing behind.
                if (cancelCleanup(track.id)) {
                    discardFiles(track.id)
                } else {
                    _progress.update { it - track.id }
                    finishDownload(track)
                }
            }
            .onFailure { error ->
                Log.d(LIBRARY_TAG, "Download of ${track.id} failed: $error")
                activeCalls.remove(track.id)
                if (cancelCleanup(track.id)) {
                    discardFiles(track.id)
                } else {
                    _progress.update { it + (track.id to DownloadProgress(0, DownloadProgress.Phase.FAILED)) }
                }
            }
    }

    /** What goes with a song once it is saved. None of it can undo the download. */
    private suspend fun finishDownload(track: Track) {
        if (prefs.exportDownloads.value && canExport()) {
            metadataFor(track.id)?.let { exportToPublicMusic(context, it) }
        }
        saveLyrics(track)
    }

    /** Whether the Music folder can be written to now: only Android 8 and 9 ask for permission. */
    fun canExport(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED

    private fun wasCancelled(id: String) = cancelledIds.contains(id)

    /** Removes the cancel flag and returns true when it was the reason for giving up. */
    private fun cancelCleanup(id: String): Boolean {
        val wasCancelled = cancelledIds.remove(id)
        if (wasCancelled) _progress.update { it - id }
        return wasCancelled
    }

    private fun discardFiles(id: String) {
        File(directory, "$id.m4a").delete()
        File(directory, "$id.jpg").delete()
        File(directory, "$id.part").delete()
    }

    /**
     * Cancels the running call for [id] and deletes the partial file, so the song goes back to
     * "not downloaded" immediately. The download loop notices on its next read and bails out.
     */
    fun cancelDownload(id: String) {
        if (!cancelledIds.add(id)) return
        activeCalls.remove(id)?.cancel()
        File(directory, "$id.part").delete()
        _progress.update { it - id }
    }

    fun cancelAll(tracks: List<Track>) {
        tracks.forEach { cancelDownload(it.id) }
    }

    /**
     * Forgets the cancel flag of songs that were queued but never started, so a later manual
     * download of one of them is not swallowed by the leftover flag.
     */
    fun forgetCancelFlags(ids: List<String>) {
        ids.forEach { id ->
            if (_progress.value[id]?.phase != DownloadProgress.Phase.DOWNLOADING) {
                cancelledIds.remove(id)
            }
        }
    }

    fun removeAll(tracks: List<Track>) {
        tracks.forEach { remove(it.id) }
    }

    fun isDownloading(id: String): Boolean =
        _progress.value[id]?.phase == DownloadProgress.Phase.DOWNLOADING

    fun remove(id: String) {
        File(directory, "$id.m4a").delete()
        File(directory, "$id.jpg").delete()
        File(directory, "$id.part").delete()
        _songs.update { current -> current.filterNot { it.id == id } }
        writeEntries(_songs.value)
        _progress.update { it - id }
        _totalBytes.value = computeTotalBytes()
    }

    /** Removes songs whose file disappeared (storage cleanup, backup restore, ...). */
    fun pruneMissingFiles() {
        val existing = _songs.value.filter { fileFor(it.id) != null }
        if (existing.size != _songs.value.size) {
            _songs.value = existing
            writeEntries(existing)
        }
        _totalBytes.value = computeTotalBytes()
    }

    /**
     * Copies a downloaded song to the shared Music folder, so any player on the phone sees it.
     *
     * From Android 10 the app asks MediaStore for the file, which needs no permission. On
     * Android 8 and 9 the file is written straight into the folder, and that one needs
     * WRITE_EXTERNAL_STORAGE, which the caller asks for (see the picker in YtmRoot).
     *
     * A song already there is [ExportResult.ALREADY_THERE], not a second copy with "(1)" in
     * its name: exporting twice is something people do by accident.
     */
    fun exportToPublicMusic(context: Context, entry: DownloadEntry): ExportResult {
        val srcFile = fileFor(entry.id) ?: return ExportResult.FAILED
        val displayName = exportFileName(entry.artist, entry.title)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                if (alreadyInMusic(context, displayName)) return ExportResult.ALREADY_THERE
                val contentValues = ContentValues().apply {
                    put(MediaStore.Audio.Media.TITLE, entry.title)
                    put(MediaStore.Audio.Media.ARTIST, entry.artist)
                    put(MediaStore.Audio.Media.ALBUM, "YouTube Music")
                    put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Aeri")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, contentValues)
                    ?: return ExportResult.FAILED
                resolver.openOutputStream(uri)?.use { out ->
                    srcFile.inputStream().use { input -> input.copyTo(out) }
                }
                contentValues.clear()
                contentValues.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)
                ExportResult.EXPORTED
            } else {
                val music = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                val musicDir = File(music, "Aeri")
                musicDir.mkdirs()
                val destFile = File(musicDir, displayName)
                // Before the app was renamed they went to Music/YTM.
                if (listOf(destFile, File(music, "YTM/$displayName")).any { it.length() > 0 }) {
                    return ExportResult.ALREADY_THERE
                }
                srcFile.copyTo(destFile, overwrite = true)
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(destFile.absolutePath),
                    arrayOf("audio/mp4"),
                    null,
                )
                ExportResult.EXPORTED
            }
        }.getOrDefault(ExportResult.FAILED)
    }

    /** Whether the shared Music folder already holds a file with this name. */
    private fun alreadyInMusic(context: Context, displayName: String): Boolean = runCatching {
        val resolver = context.contentResolver
        val selection = "${MediaStore.Audio.Media.DISPLAY_NAME} = ?"
        val args = arrayOf(displayName)
        resolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID),
            selection,
            args,
            null,
        )?.use { cursor -> cursor.count > 0 } ?: false
    }.getOrDefault(false)

    /**
     * Writes the title and the artist into the M4A the way every player reads them.
     *
     * MP4 metadata goes in a `udta` atom **inside** `moov`, and that `udta` holds a `meta`
     * with its `hdlr` and the `ilst` of tags. Appending it at the end of the file (or leaving
     * out the `hdlr`) leaves most players, and the media scanner, reading the file with no
     * artist at all. So the file is rewritten with the `udta` inserted in its place, any
     * older one taken out, and `moov`'s own size updated to fit.
     */
    private fun writeM4aTags(file: File, title: String, artist: String) {
        runCatching {
            val bytes = file.readBytes()
            // ftyp first: an MP4 that does not start like that is not one.
            if (bytes.size < 16) return@runCatching
            val atoms = atomsOf(bytes, 0, bytes.size)
            if (atoms.isEmpty() || atoms.first().name != "ftyp") return@runCatching
            val moov = atoms.firstOrNull { it.name == "moov" } ?: return@runCatching
            val children = atomsOf(bytes, moov.offset + 8, moov.size - 8)
            val udta = buildUdta(title, artist)
            val out = java.io.ByteArrayOutputStream(bytes.size + udta.size + 16)
            for (atom in atoms) {
                if (atom.offset == moov.offset) {
                    val body = children.filterNot { it.name == "udta" }
                    out.write(int32ToBytes(8 + body.sumOf { it.size } + udta.size))
                    out.write("moov".toByteArray(Charsets.ISO_8859_1))
                    for (child in body) {
                        out.write(bytes, child.offset, child.size)
                    }
                    out.write(udta)
                } else {
                    out.write(bytes, atom.offset, atom.size)
                }
            }
            file.writeBytes(out.toByteArray())
        }.onFailure { Log.d(LIBRARY_TAG, "Tagging ${file.name} failed: ${it.message}") }
    }

    /** One MP4 atom: its four-letter name and where it sits. */
    private data class M4aAtom(val name: String, val offset: Int, val size: Int)

    /** The atoms of [bytes] between [start] and [end], well sized. */
    private fun atomsOf(bytes: ByteArray, start: Int, end: Int): List<M4aAtom> {
        val out = mutableListOf<M4aAtom>()
        var at = start
        while (at + 8 <= end) {
            val size = readInt32(bytes, at)
            val name = String(bytes, at + 4, 4, Charsets.ISO_8859_1)
            // A size of 1 means "the real one follows in 8 bytes", 0 means "to the end";
            // neither is used by these files, and walking on them would not be honest.
            if (size < 8 || at + size > end) break
            out.add(M4aAtom(name, at, size))
            at += size
        }
        return out
    }

    /** Big-endian: that is how MP4 writes its sizes. */
    private fun readInt32(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or
            ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or
            (bytes[at + 3].toInt() and 0xFF)

    /** The `udta` with the title and the artist, as iTunes reads them. */
    private fun buildUdta(title: String, artist: String): ByteArray {
        val items = java.io.ByteArrayOutputStream()
        items.write(metadataItem("©nam", title))
        items.write(metadataItem("©ART", artist))
        val ilst = atom("ilst", items.toByteArray())

        // meta is a full box: a four-byte version/flags, then the handler, then the tags.
        val hdlrContent = int32ToBytes(0) +           // version and flags
            int32ToBytes(0) +                         // pre_defined
            "mdir".toByteArray(Charsets.ISO_8859_1) + // handler_type
            ByteArray(12) +                           // reserved
            "appl\u0000".toByteArray(Charsets.ISO_8859_1) // its name
        val hdlr = atom("hdlr", hdlrContent)
        val metaContent = int32ToBytes(0) + hdlr + ilst
        return atom("udta", atom("meta", metaContent))
    }

    /**
     * An MP4 atom around its content. Every size comes from the content, so there is no
     * arithmetic that can disagree with the bytes actually written.
     */
    private fun atom(name: String, content: ByteArray): ByteArray =
        int32ToBytes(8 + content.size) +
            name.toByteArray(Charsets.ISO_8859_1) +
            content

    /** One tag of the `ilst`: its four-letter name and the `data` atom with its text. */
    private fun metadataItem(name: String, text: String): ByteArray {
        val payload = text.toByteArray(Charsets.UTF_8)
        // data: type indicator (1 = UTF-8), locale, then the text itself.
        val dataContent = int32ToBytes(1) + int32ToBytes(0) + payload
        return atom(name, atom("data", dataContent))
    }

    private fun int32ToBytes(value: Int): ByteArray = byteArrayOf(
        (value shr 24).toByte(),
        (value shr 16).toByte(),
        (value shr 8).toByte(),
        value.toByte(),
    )

    private fun saveArtwork(url: String?, id: String): File? {
        if (url.isNullOrBlank()) return null
        val existing = File(directory, "$id.jpg")
        if (existing.isFile() && existing.length() > 0) return existing
        return runCatching {
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                existing.outputStream().use { output ->
                    body.byteStream().copyTo(output, DEFAULT_BUFFER_SIZE)
                }
            }
            existing.takeIf { it.length() > 0 }
        }.getOrNull()
    }

    private fun add(entry: DownloadEntry) {
        if (_songs.value.any { it.id == entry.id }) return
        _songs.update { current -> listOf(entry) + current }
        writeEntries(_songs.value)
    }

    private fun publishProgress(id: String, percent: Int) {
        _progress.update { current ->
            if (current[id]?.phase == DownloadProgress.Phase.FAILED) current else current + (id to DownloadProgress(percent))
        }
    }

    private fun computeTotalBytes(): Long =
        directory.listFiles()?.filter { it.isFile && it.name.endsWith(".m4a") }?.sumOf { it.length() } ?: 0L

    private fun readEntries(): List<DownloadEntry> = runCatching {
        val array = JSONArray(sp.getString("songs", "[]"))
        buildList { for (i in 0 until array.length()) add(DownloadEntry.fromJson(array.getJSONObject(i))) }
    }.getOrDefault(emptyList())

    private fun writeEntries(entries: List<DownloadEntry>) {
        val array = JSONArray()
        entries.forEach { array.put(it.toJson()) }
        sp.edit().putString("songs", array.toString()).apply()
    }

    companion object {
        /** Where the download and tag logs go, the same place as the library's. */
        const val LIBRARY_TAG = "YtmLibrary"

        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}

/** "Artist - Song.m4a" without what a file name cannot hold ("AC/DC" is not a folder). */
fun exportFileName(artist: String, title: String): String =
    "$artist - $title".replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(120) + ".m4a"

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val mb = bytes / 1_000_000.0
    return if (mb < 1) {
        "${(bytes / 1_000)} KB"
    } else {
        "%.1f MB".format(mb)
    }
}