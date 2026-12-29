package com.ytmrs.mobile.playback

import android.media.audiofx.LoudnessEnhancer
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.LoudnessStore
import com.ytmrs.mobile.data.SavedQueue
import com.ytmrs.mobile.data.SkipSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.pow

/**
 * What the desktop client does around a playing song, next to the player itself: bring every
 * song to the same volume, skip silences and the parts of a video that are not music, keep
 * the queue for the next time and, if asked to, tell the account what was heard.
 */
@UnstableApi
class PlaybackExtras(
    private val app: YtmApp,
    private val player: ExoPlayer,
    /** The effect that can turn a song up; made anew with every audio session. */
    private val booster: () -> LoudnessEnhancer?,
) {
    private val scope = MainScope()
    private val prefs = app.prefs

    private var segments: List<SkipSegment> = emptyList()
    /** Segments already jumped, or that the listener went back into on purpose. */
    private val passed = HashSet<SkipSegment>()
    private var segmentsJob: Job? = null
    private var saveJob: Job? = null
    private var reportedId: String? = null

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            reportedId = null
            applyVolume()
            loadSegments()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // The loudness of a song comes with its stream, so by now it is known.
            if (playbackState == Player.STATE_READY) applyVolume()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason != Player.DISCONTINUITY_REASON_SEEK) return
            segments.filterTo(passed) { newPosition.positionMs in it.startMs until it.endMs }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_IS_PLAYING_CHANGED,
                )
            ) {
                saveQueueSoon()
            }
        }
    }

    /** Puts back the queue of the last time, paused and without asking YouTube for anything. */
    fun restoreQueue() {
        val saved = app.queueStore.load() ?: return
        player.setMediaItems(saved.tracks.map { it.toMediaItem() }, saved.index, saved.positionMs)
    }

    fun start() {
        player.addListener(listener)
        scope.launch { prefs.skipSilence.collect { player.skipSilenceEnabled = it } }
        scope.launch { prefs.loudnessNormalization.collect { applyVolume() } }
        scope.launch { prefs.sponsorBlock.collect { loadSegments() } }
        scope.launch {
            var ticks = 0
            while (isActive) {
                delay(TICK_MS)
                if (!player.isPlaying) continue
                skipSegment()
                reportPlay()
                if (++ticks % SAVE_TICKS == 0) saveQueueSoon()
            }
        }
    }

    fun release() {
        player.removeListener(listener)
        scope.cancel()
        app.queueStore.save(snapshot())
    }

    // ---- Volume ----------------------------------------------------------------------------

    /**
     * Turns a loud song down with the player's own volume, and a quiet one up with the
     * effect, which limits the peaks. A song without a figure is left as it is.
     */
    fun applyVolume() {
        val db = player.currentMediaItem?.mediaId
            ?.takeIf { prefs.loudnessNormalization.value }
            ?.let(app.loudness::get)
            ?.let(LoudnessStore::correctionDb) ?: 0f
        player.volume = if (db < 0) 10f.pow(db / 20f) else 1f
        // Some devices have no such effect, or lose it while another app holds the audio.
        runCatching {
            booster()?.apply {
                if (db > 0) setTargetGain((db * 100).toInt())
                enabled = db > 0
            }
        }
    }

    // ---- SponsorBlock ----------------------------------------------------------------------

    private fun loadSegments() {
        segmentsJob?.cancel()
        segments = emptyList()
        passed.clear()
        val item = player.currentMediaItem?.toTrack() ?: return
        if (!prefs.sponsorBlock.value || item.isLive) return
        // A queue just put back is not playing: nothing is asked until it does.
        segmentsJob = scope.launch {
            while (!player.isPlaying) delay(TICK_MS)
            segments = app.sponsorBlock.segments(item.id)
        }
    }

    private fun skipSegment() {
        if (segments.isEmpty()) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: return
        val position = player.currentPosition
        val segment = segments.firstOrNull {
            it !in passed && position in it.startMs until it.endMs && it.fits(duration)
        } ?: return
        passed += segment
        when {
            segment.endMs < duration - 1_000 -> player.seekTo(segment.endMs)
            // It runs to the end: the song is over.
            player.repeatMode == Player.REPEAT_MODE_ONE -> player.seekTo(0)
            player.hasNextMediaItem() -> player.seekToNextMediaItem()
            else -> player.seekTo(duration)
        }
    }

    // ---- Queue -----------------------------------------------------------------------------

    private fun saveQueueSoon() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(500)
            val queue = snapshot()
            launch(Dispatchers.IO) { app.queueStore.save(queue) }
        }
    }

    private fun snapshot() = SavedQueue(
        tracks = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).toTrack() },
        index = player.currentMediaItemIndex,
        positionMs = player.currentPosition.coerceAtLeast(0L),
    )

    // ---- Account history -------------------------------------------------------------------

    /** Once a song has really been listened to: half a minute, or half of a short one. */
    private fun reportPlay() {
        if (!prefs.reportHistory.value || !app.session.signedIn) return
        val track = player.currentMediaItem?.toTrack() ?: return
        if (track.isLive || reportedId == track.id) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: return
        if (player.currentPosition < minOf(30_000L, duration / 2)) return
        reportedId = track.id
        scope.launch { app.repository.reportPlay(track.id) }
    }

    private companion object {
        const val TICK_MS = 300L
        /** About every ten seconds of music. */
        const val SAVE_TICKS = 33
    }
}
