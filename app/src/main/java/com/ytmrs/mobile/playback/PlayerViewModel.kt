package com.ytmrs.mobile.playback

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.LyricsResult
import com.ytmrs.mobile.data.LyricsUiState
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.withoutExplicit
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.UnknownHostException

data class PlayerUiState(
    val connected: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val current: Track? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val error: String? = null,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerRemainingMinutes: Int = 0,
    val sleepTimerEndOfSong: Boolean = false,
    val abRepeatStartMs: Long? = null,
    val abRepeatEndMs: Long? = null,
    val equalizerEnabled: Boolean = false,
    val equalizerPreset: Int = 0,
    val loudnessNormalization: Boolean = false,
    val filterExplicit: Boolean = false,
)

class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val library = (application as YtmApp).library
    private val librarySync = (application as YtmApp).librarySync
    private val lyricsRepository = (application as YtmApp).lyrics
    private val repository = (application as YtmApp).repository
    private val prefs = (application as YtmApp).prefs
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _lyrics = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val lyrics: StateFlow<LyricsUiState> = _lyrics.asStateFlow()

    val liked: StateFlow<List<Track>> = library.liked
    val disliked: StateFlow<Set<String>> = library.disliked

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    /** The song the current lyrics (or "no lyrics") belong to, so refreshes don't refetch. */
    private var lyricsTrackId: String? = null

    /** The last change to the queue, for the snackbar: what to say and whether Undo brings it back. */
    private val _queueEdit = MutableStateFlow<QueueEdit?>(null)
    val queueEdit: StateFlow<QueueEdit?> = _queueEdit.asStateFlow()

    /** What the queue was before an undo-able change, so Undo can put it back exactly. */
    private var queueBefore: QueueSnapshot? = null

    /** Autoplay: the queue keeps playing similar songs after the last one. */
    val autoplay: StateFlow<Boolean> = prefs.autoplay

    /**
     * The presets this device's equalizer has, by name, in its own order. Empty until a song
     * plays (the effect is created with the audio session) or when the device has none.
     */
    val equalizerPresets: StateFlow<List<String>> = PlaybackService.equalizerPresets

    /** True from the moment a radio is asked for until it is answered. */
    private var radioPending = false
    private var radioJob: Job? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    Player.EVENT_REPEAT_MODE_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED,
                )
            ) {
                refresh()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val track = mediaItem?.toTrack()
            // A and B belong to the song they were marked on: carrying them over would loop
            // the next song between two moments of a different one.
            _state.update { it.copy(abRepeatStartMs = null, abRepeatEndMs = null) }
            if (track != null) {
                if (prefs.filterExplicit.value && track.isExplicit) {
                    // Skipped, so it is not part of what this account has heard.
                    controller?.seekToNextMediaItem()
                } else {
                    library.addRecent(track)
                }
            }
            if (_state.value.sleepTimerEndOfSong) {
                controller?.pause()
                stopSleepTimer()
            }
            if (_state.value.error != null) clearError()
            refresh()
            topUp()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) topUp()
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update {
                it.copy(
                    error = playbackErrorMessage(error),
                    isBuffering = false,
                )
            }
        }
    }

    private fun playbackErrorMessage(error: PlaybackException): String {
        val causes = generateSequence(error as Throwable?) { it.cause }
        if (causes.any { it is UnknownHostException }) {
            return str(R.string.offline_only_downloaded_songs_can_play)
        }
        val messages = causes
            .mapNotNull { it.message?.takeIf { message -> message.isNotBlank() } }
            .toList()
        val friendly = messages.lastOrNull { message ->
            FRIENDLY_ERRORS.any { message.contains(str(it)) }
        }
        return friendly ?: messages.lastOrNull() ?: str(R.string.could_not_play_this_song)
    }

    init {
        connect()
        viewModelScope.launch {
            while (isActive) {
                val player = controller
                if (player != null && player.isPlaying) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = durationOf(player)
                    _state.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = dur,
                            isPlaying = true,
                            isBuffering = player.playbackState == Player.STATE_BUFFERING,
                        )
                    }

                    val start = _state.value.abRepeatStartMs
                    val end = _state.value.abRepeatEndMs
                    if (start != null && end != null && end > start && pos >= end) {
                        player.seekTo(start)
                    }
                }
                delay(500)
            }
        }
    }

    private fun connect() {
        val token = SessionToken(
            getApplication(),
            ComponentName(getApplication(), PlaybackService::class.java),
        )
        val future = MediaController.Builder(getApplication(), token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching {
                    val player = future.get()
                    controller = player
                    player.addListener(listener)
                    player.playbackParameters = PlaybackParameters(prefs.playbackSpeed.value)
                    _state.update { it.copy(connected = true) }
                    refresh()
                }
            },
            ContextCompat.getMainExecutor(getApplication()),
        )
    }

    fun playTracks(tracks: List<Track>, startIndex: Int = 0) {
        val player = controller ?: return
        if (tracks.isEmpty()) return
        val index = startIndex.coerceIn(0, tracks.lastIndex)
        // A radio on its way belongs to the queue this one replaces.
        radioJob?.cancel()
        radioPending = false
        player.setMediaItems(tracks.map { it.toMediaItem() }, index, 0L)
        player.prepare()
        player.play()
        library.addRecent(tracks[index])
        refresh()
        topUp()
    }

    fun togglePlayPause() {
        val player = controller ?: return
        if (player.isPlaying) player.pause() else player.resume()
    }

    /** Plays, also a queue just put back from the last time or stopped by an error. */
    private fun Player.resume() {
        if (playbackState == Player.STATE_IDLE) prepare()
        play()
    }

    fun next() {
        val player = controller ?: return
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.resume()
        }
    }

    fun previous() {
        val player = controller ?: return
        if (player.currentPosition > 3_000L) {
            player.seekTo(0L)
        } else if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
            player.resume()
        } else {
            player.seekTo(0L)
        }
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
    }

    fun toggleShuffle() {
        val player = controller ?: return
        player.shuffleModeEnabled = !player.shuffleModeEnabled
        refresh()
    }

    fun cycleRepeat() {
        val player = controller ?: return
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        refresh()
    }

    fun playQueueIndex(index: Int) {
        val player = controller ?: return
        if (index in 0 until player.mediaItemCount) {
            player.seekToDefaultPosition(index)
            player.resume()
            refresh()
        }
    }

    // ---------------------------------------------------------------- queue editing

    /** Plays [track] right after the one playing. With nothing playing it starts now. */
    fun playNext(track: Track) {
        val player = controller ?: return
        val playing = player.currentMediaItem != null
        val at = if (playing) player.currentMediaItemIndex + 1 else 0
        player.addMediaItem(at.coerceIn(0, player.mediaItemCount), track.toMediaItem())
        if (!playing) {
            player.prepare()
            player.seekToDefaultPosition(at)
            player.play()
            library.addRecent(track)
        }
        announceQueueEdit(str(R.string.will_play_next), canUndo = false)
    }

    /** Adds [track] at the end of the queue. With nothing playing it starts now. */
    fun enqueue(track: Track) {
        val player = controller ?: return
        val playing = player.currentMediaItem != null
        player.addMediaItem(track.toMediaItem())
        if (!playing) {
            player.prepare()
            player.seekToDefaultPosition(player.mediaItemCount - 1)
            player.play()
            library.addRecent(track)
        }
        announceQueueEdit(str(R.string.added_to_the_queue), canUndo = false)
    }

    /**
     * Takes the song at [index] out of the queue. The one playing is never taken out: there
     * would be nothing to put back in its place. The change can be undone with [undoLastQueueChange].
     */
    fun removeFromQueue(index: Int) {
        val player = controller ?: return
        if (index !in 0 until player.mediaItemCount) return
        if (index == player.currentMediaItemIndex) return
        val before = queueSnapshot()
        player.removeMediaItem(index)
        announceQueueEdit(str(R.string.removed_from_the_queue), before, canUndo = true)
    }

    /** Keeps only the song playing: what already played and what was to come goes. */
    fun clearQueue() {
        val player = controller ?: return
        val count = player.mediaItemCount
        if (count == 0) return
        val current = player.currentMediaItemIndex
        val onlyCurrent = current in 0 until count && count == 1
        if (onlyCurrent) return
        val before = queueSnapshot()
        when {
            current == C.INDEX_UNSET -> player.clearMediaItems()
            else -> {
                if (current > 0) player.removeMediaItems(0, current)
                // Removing the songs above moved the current one to the top.
                if (player.mediaItemCount > 1) player.removeMediaItems(1, player.mediaItemCount)
            }
        }
        announceQueueEdit(str(R.string.queue_cleared), before, canUndo = true)
    }

    /**
     * Moves the song at [from] to the gap [gap] between songs, both counted before the move
     * (0 is above the first), as YouTube Music's own queue does: a song already played can
     * come back after the one playing, and one to come can go before it. The song playing
     * goes on playing wherever it ends up.
     */
    fun moveInQueue(from: Int, gap: Int) {
        val player = controller ?: return
        val count = player.mediaItemCount
        if (from !in 0 until count || gap !in 0..count || gap == from || gap == from + 1) return
        val to = if (gap > from) gap - 1 else gap
        player.moveMediaItem(from, to)
    }

    /** Puts the queue back as it was before the last change, still playing the same song. */
    fun undoLastQueueChange() {
        val player = controller ?: return
        val before = queueBefore ?: return
        queueBefore = null
        _queueEdit.value = null
        player.setMediaItems(before.items, before.index, before.positionMs)
        player.prepare()
        player.play()
        refresh()
    }

    /** Reads the queue edit out once the snackbar has shown it. */
    fun consumeQueueEdit() {
        if (_queueEdit.value != null) _queueEdit.value = null
    }

    private fun announceQueueEdit(message: String, before: QueueSnapshot? = null, canUndo: Boolean = false) {
        // A change that is not the one just made (adding a song, for instance) leaves the
        // previous queue behind: Undo would put back a queue that no longer exists.
        queueBefore = if (canUndo) before else null
        _queueEdit.value = QueueEdit(message, canUndo = queueBefore != null)
    }

    private fun queueSnapshot(): QueueSnapshot {
        val player = controller ?: return QueueSnapshot(emptyList(), 0, 0L)
        val items = buildList {
            for (i in 0 until player.mediaItemCount) add(player.getMediaItemAt(i))
        }
        val index = player.currentMediaItemIndex
        return QueueSnapshot(
            items = items,
            index = if (index in items.indices) index else 0,
            positionMs = player.currentPosition.coerceAtLeast(0L),
        )
    }

    /** Likes here and, when there is a session, on the account too (queued if it fails). */
    fun toggleLike(track: Track) {
        viewModelScope.launch { librarySync.toggleLike(track) }
    }

    /** "No me gusta", or taking it back, the same way. */
    fun toggleDislike(track: Track) {
        viewModelScope.launch { librarySync.toggleDislike(track) }
    }

    // ---------------------------------------------------------------- radio and autoplay

    /** Turns autoplay on and off. The queue sheet and Settings both show it. */
    fun setAutoplay(value: Boolean) = prefs.setAutoplay(value)

    /**
     * Plays [track] and then YouTube Music's radio for it, in place of what was queued. It is
     * what a song's "Empezar radio" does in the desktop client: the song it was asked for
     * plays first, and the radio follows it. Asking for the song already playing changes
     * nothing: it goes on playing and only the radio replaces what was to come.
     */
    fun startRadio(track: Track) {
        val player = controller ?: return
        // A radio for another song is on its way: it is for the queue this one replaces.
        radioJob?.cancel()
        radioPending = false
        if (player.currentMediaItem?.mediaId == track.id) {
            // The seed goes on playing: what already played and what was to come goes.
            val before = queueSnapshot()
            val current = player.currentMediaItemIndex
            if (current > 0) player.removeMediaItems(0, current)
            if (player.mediaItemCount > 1) player.removeMediaItems(1, player.mediaItemCount)
            announceQueueEdit(str(R.string.queue_cleared), before, canUndo = true)
        } else {
            player.setMediaItems(listOf(track.toMediaItem()), 0, 0L)
            player.prepare()
            player.play()
            library.addRecent(track)
        }
        askRadio(track)
    }

    /**
     * Autoplay: asked when the queue is at its end so the next song is already there when it
     * runs out, instead of the music stopping first and then answering. The radio of the song
     * playing is the one that follows it; with "Repetir todo" it makes no sense, because the
     * queue never ends.
     */
    private fun topUp() {
        val player = controller ?: return
        if (!autoplay.value) return
        if (radioPending) return
        if (player.repeatMode == Player.REPEAT_MODE_ALL) return
        if (player.mediaItemCount == 0) return
        if (player.currentMediaItemIndex + 1 < player.mediaItemCount) return
        val current = player.currentMediaItem?.toTrack() ?: return
        askRadio(current)
    }

    /** Asks YouTube Music for the radio of [track], unless one is already on its way. */
    private fun askRadio(track: Track) {
        if (radioPending) return
        radioPending = true
        radioJob = viewModelScope.launch {
            val songs = runCatching { repository.radioOf(track) }.getOrDefault(emptyList())
            radioPending = false
            appendRadio(songs, track.id)
        }
    }

    /** Puts the radio's songs at the end of the queue, and plays the first if it ran out. */
    private fun appendRadio(songs: List<Track>, seed: String) {
        val player = controller ?: return
        // Read before adding anything: the queue running out is what the radio is answering.
        val ended = player.playbackState == Player.STATE_ENDED
        val queued = buildList {
            for (i in 0 until player.mediaItemCount) add(player.getMediaItemAt(i).mediaId)
        }
        val fresh = songs.withoutExplicit(prefs.filterExplicit.value)
            .filterNot { it.id == seed || it.id in queued || library.isDisliked(it.id) }
        if (fresh.isEmpty()) {
            refresh()
            return
        }
        player.addMediaItems(fresh.map { it.toMediaItem() })
        // The queue had already run out: the radio is what plays next. Seeking to the first
        // new song rather than calling play() is what keeps the finished one from starting
        // over, which is what a player left at STATE_ENDED does.
        if (ended) {
            player.seekToDefaultPosition(player.currentMediaItemIndex + 1)
            player.play()
        }
        refresh()
    }

    fun clearError() = _state.update { it.copy(error = null) }

    private fun refresh() {
        val player = controller ?: return
        val track = player.currentMediaItem?.toTrack()
        _state.update {
            it.copy(
                connected = true,
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                current = track,
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = durationOf(player),
                shuffle = player.shuffleModeEnabled,
                repeatMode = player.repeatMode,
                queue = buildList {
                    for (i in 0 until player.mediaItemCount) {
                        player.getMediaItemAt(i).toTrack()?.let(::add)
                    }
                },
                index = player.currentMediaItemIndex,
                playbackSpeed = prefs.playbackSpeed.value,
                equalizerEnabled = prefs.equalizerEnabled.value,
                equalizerPreset = prefs.equalizerPreset.value,
                loudnessNormalization = prefs.loudnessNormalization.value,
                filterExplicit = prefs.filterExplicit.value,
            )
        }
        syncLyrics(track)
    }

    // ---------------------------------------------------------------- audio & timer features

    private var sleepTimerJob: Job? = null

    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _state.update { it.copy(sleepTimerRemainingMinutes = 0, sleepTimerEndOfSong = false) }
            return
        }
        _state.update { it.copy(sleepTimerRemainingMinutes = minutes, sleepTimerEndOfSong = false) }
        sleepTimerJob = viewModelScope.launch {
            var remaining = minutes
            while (remaining > 0 && isActive) {
                delay(60_000L)
                remaining--
                _state.update { it.copy(sleepTimerRemainingMinutes = remaining) }
            }
            if (isActive) {
                controller?.pause()
                stopSleepTimer()
            }
        }
    }

    fun setSleepTimerEndOfSong(enabled: Boolean) {
        sleepTimerJob?.cancel()
        _state.update { it.copy(sleepTimerRemainingMinutes = 0, sleepTimerEndOfSong = enabled) }
    }

    fun stopSleepTimer() {
        sleepTimerJob?.cancel()
        _state.update { it.copy(sleepTimerRemainingMinutes = 0, sleepTimerEndOfSong = false) }
    }

    fun setAbRepeatA() {
        val pos = controller?.currentPosition ?: return
        _state.update { it.copy(abRepeatStartMs = pos) }
    }

    fun setAbRepeatB() {
        val pos = controller?.currentPosition ?: return
        val start = _state.value.abRepeatStartMs
        if (start != null && pos > start) {
            _state.update { it.copy(abRepeatEndMs = pos) }
        }
    }

    fun clearAbRepeat() {
        _state.update { it.copy(abRepeatStartMs = null, abRepeatEndMs = null) }
    }

    fun setPlaybackSpeed(speed: Float) {
        prefs.setPlaybackSpeed(speed)
        controller?.playbackParameters = PlaybackParameters(speed)
        _state.update { it.copy(playbackSpeed = speed) }
    }

    fun setEqualizerEnabled(enabled: Boolean) {
        prefs.setEqualizerEnabled(enabled)
        PlaybackService.setEqualizerEnabled(enabled)
        _state.update { it.copy(equalizerEnabled = enabled) }
    }

    fun setEqualizerPreset(preset: Int) {
        prefs.setEqualizerPreset(preset)
        PlaybackService.setEqualizerPreset(preset.toShort())
        _state.update { it.copy(equalizerPreset = preset) }
    }

    /** Asks the device's equalizer for its preset names again (after the first song). */
    fun refreshEqualizerPresets() = PlaybackService.readEqualizerPresets()

    fun setLoudnessNormalization(enabled: Boolean) {
        prefs.setLoudnessNormalization(enabled)
        _state.update { it.copy(loudnessNormalization = enabled) }
    }

    fun setFilterExplicit(enabled: Boolean) {
        prefs.setFilterExplicit(enabled)
        _state.update { it.copy(filterExplicit = enabled) }
    }

    /**
     * Loads the lyrics for [track] once per song. The player calls [refresh] on every state
     * change, so the id guard is what keeps it from refetching on pause, seek or buffer.
     */
    private fun syncLyrics(track: Track?) {
        val id = track?.id
        if (id == lyricsTrackId) return
        lyricsTrackId = id
        if (track == null) {
            _lyrics.value = LyricsUiState.Idle
            return
        }
        if (track.isLive) {
            _lyrics.value = LyricsUiState.Unavailable(str(R.string.live_streams_have_no_lyrics))
            return
        }
        _lyrics.value = LyricsUiState.Loading
        viewModelScope.launch {
            val result = lyricsRepository.lyricsFor(track)
            // The user may have skipped to another song while the request was in flight.
            if (lyricsTrackId != track.id) return@launch
            _lyrics.value = when (result) {
                is LyricsResult.Found -> LyricsUiState.Ready(result.lyrics)
                LyricsResult.None ->
                    LyricsUiState.Unavailable(str(R.string.we_couldn_t_find_the_lyrics_for_this_son))
                LyricsResult.Failed -> LyricsUiState.Unavailable(
                    str(R.string.could_not_search_for_the_lyrics_check_yo),
                )
            }
        }
    }

    /** Asks again after a network failure or a source that had nothing at the time. */
    fun retryLyrics() {
        val track = _state.value.current ?: return
        lyricsRepository.forget(track.id)
        lyricsTrackId = null
        syncLyrics(track)
    }

    private fun durationOf(player: Player): Long {
        // Live streams report their DVR window, which is not a real length: no seek bar.
        if (player.currentMediaItem?.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8) {
            return 0L
        }
        val duration = player.duration
        if (duration != C.TIME_UNSET && duration > 0) return duration
        val metadataDuration = player.currentMediaItem?.mediaMetadata?.durationMs ?: C.TIME_UNSET
        return if (metadataDuration != C.TIME_UNSET && metadataDuration > 0) metadataDuration else 0L
    }

    override fun onCleared() {
        controller?.release()
        controller = null
        controllerFuture = null
        super.onCleared()
    }

    private companion object {
        /** The messages written for the user, preferred over what the libraries say. */
        val FRIENDLY_ERRORS = listOf(
            R.string.age_restricted_content_sign_in_in_settin,
            R.string.this_song_is_age_restricted_and_youtube,
            R.string.this_video_is_private_and_can_t_be_playe,
            R.string.this_video_is_not_available_in_your_coun,
            R.string.this_video_is_no_longer_available_on_you,
            R.string.this_live_stream_can_t_be_played_right_n,
            R.string.this_live_stream_has_ended_or_can_t_be_p,
            R.string.this_song_has_no_playable_audio,
            R.string.youtube_requires_you_to_sign_in_to_liste,
            R.string.youtube_does_not_provide_this_song_witho,
            R.string.youtube_has_temporarily_limited_playback_2,
            R.string.youtube_has_temporarily_limited_playback,
        )
    }
}

fun Track.toMediaItem(): MediaItem {
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setArtworkUri(thumbnail?.let(Uri::parse))
        // What a MediaItem has no field for, so a song comes back from the queue as it went in.
        .setExtras(
            Bundle().apply {
                putBoolean(EXTRA_EXPLICIT, isExplicit)
                putString(EXTRA_ARTIST_ID, artistId)
            },
        )
    // MediaMetadata rejects C.TIME_UNSET on some Media3 versions, so only set a real length.
    // Live streams have no fixed length; the feed reports their 1-hour DVR window instead.
    if (durationSeconds > 0 && !isLive) metadata.setDurationMs(durationSeconds * 1000L)
    val builder = MediaItem.Builder()
        .setMediaId(id)
        .setUri("ytm://audio/$id")
        .setMediaMetadata(metadata.build())
    // Live streams are served as HLS: the MIME type tells DefaultMediaSourceFactory to use
    // HlsMediaSource, whose manifest and segments are then resolved by our data source.
    if (isLive) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
    return builder.build()
}

fun MediaItem.toTrack(): Track? {
    if (mediaId.isBlank()) return null
    val metadata = mediaMetadata
    val durationMs = metadata.durationMs ?: C.TIME_UNSET
    return Track(
        id = mediaId,
        title = metadata.title?.toString().orEmpty().ifBlank { str(R.string.unknown_song) },
        artist = metadata.artist?.toString().orEmpty().ifBlank { "YouTube Music" },
        thumbnail = metadata.artworkUri?.toString(),
        durationSeconds = if (durationMs != C.TIME_UNSET && durationMs > 0) {
            durationMs / 1000L
        } else {
            0L
        },
        url = "https://music.youtube.com/watch?v=$mediaId",
        isLive = localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8,
        isExplicit = metadata.extras?.getBoolean(EXTRA_EXPLICIT) == true,
        artistId = metadata.extras?.getString(EXTRA_ARTIST_ID),
    )
}

private const val EXTRA_EXPLICIT = "ytm_explicit"
private const val EXTRA_ARTIST_ID = "ytm_artist_id"

/** A change to the queue the user just made: what to say and whether Undo brings it back. */
data class QueueEdit(val message: String, val canUndo: Boolean)

/**
 * The queue as it was before a removal or a clear, so Undo can rebuild it and go on playing
 * the same song from where it was.
 */
data class QueueSnapshot(
    val items: List<MediaItem>,
    val index: Int,
    val positionMs: Long,
)
