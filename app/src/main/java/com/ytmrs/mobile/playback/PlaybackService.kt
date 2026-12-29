package com.ytmrs.mobile.playback

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.ytmrs.mobile.MainActivity
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.NeedsAccountException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@UnstableApi
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var dataSourceFactory: YtmDataSourceFactory? = null
    private var extras: PlaybackExtras? = null

    companion object {
        var equalizer: Equalizer? = null
            private set
        var loudnessEnhancer: LoudnessEnhancer? = null
            private set

        /**
         * The names of the presets this device's equalizer actually has. It is read from the
         * effect, not made up: every device ships its own set, and a good many ship none at
         * all, in which case offering preset buttons would be offering buttons that do
         * nothing. Empty until a song plays, because the effect is created with the audio
         * session.
         */
        private val _equalizerPresets = MutableStateFlow<List<String>>(emptyList())
        val equalizerPresets: StateFlow<List<String>> = _equalizerPresets.asStateFlow()

        fun equalizerPresetCount(): Int = equalizer?.numberOfPresets?.toInt() ?: 0

        fun setEqualizerEnabled(enabled: Boolean) {
            runCatching { equalizer?.enabled = enabled }
        }

        fun setEqualizerPreset(preset: Short) {
            runCatching {
                val eq = equalizer ?: return
                if (preset in 0 until eq.numberOfPresets) {
                    eq.usePreset(preset)
                }
            }
        }

        fun equalizerPresetName(preset: Int): String? =
            runCatching {
                val eq = equalizer ?: return null
                if (preset in 0 until eq.numberOfPresets) eq.getPresetName(preset.toShort()) else null
            }.getOrNull()


        /** Called back with the preset names, so the settings row can list them. */
        fun readEqualizerPresets() {
            val eq = equalizer ?: run {
                _equalizerPresets.value = emptyList()
                return
            }
            val count = eq.numberOfPresets.toInt()
            val names = (0 until count).mapNotNull { index ->
                runCatching { eq.getPresetName(index.toShort()) }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
            }
            _equalizerPresets.value = names
        }
    }

    override fun onCreate() {
        super.onCreate()

        val app = application as YtmApp
        val dataSourceFactory = YtmDataSourceFactory(this, app.repository, app.downloads)
        this.dataSourceFactory = dataSourceFactory
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(
                object : DefaultLoadErrorHandlingPolicy() {
                    // A refusal is an answer, not a bad connection: it is not asked again.
                    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
                        if (generateSequence<Throwable>(info.exception) { it.cause }
                                .any { it is NeedsAccountException }
                        ) {
                            C.TIME_UNSET
                        } else {
                            super.getRetryDelayMsFor(info)
                        }
                },
            )

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        // Before anything listens to the player: a queue put back is not a song starting.
        val extras = PlaybackExtras(app, player) { loudnessEnhancer }
        extras.restoreQueue()
        this.extras = extras

        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                    initAudioEffects(audioSessionId, app)
                }
            }

            // The next song is resolved and its head downloaded while this one plays, so
            // neither YouTube's waits nor the first buffering land on the change of song.
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                prefetchNext(player, dataSourceFactory)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    prefetchNext(player, dataSourceFactory)
                }
            }
        })

        extras.start()

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                    },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()
    }

    /** Asks for the song after the current one to be staged in the background. */
    private fun prefetchNext(player: Player, factory: YtmDataSourceFactory?) {
        val target = factory ?: return
        val index = player.nextMediaItemIndex
        if (index == C.INDEX_UNSET || index < 0 || index >= player.mediaItemCount) return
        val videoId = player.getMediaItemAt(index).mediaId
        if (videoId.isNotBlank()) target.prefetch(videoId)
    }

    private fun initAudioEffects(sessionId: Int, app: YtmApp) {
        runCatching {
            equalizer?.release()
            equalizer = Equalizer(0, sessionId).apply {
                enabled = app.prefs.equalizerEnabled.value
                val presetCount = numberOfPresets
                val savedPreset = app.prefs.equalizerPreset.value.toShort()
                if (savedPreset in 0 until presetCount) {
                    usePreset(savedPreset)
                }
            }
            // The presets are this device's: the settings row lists what there is, and
            // nothing when the device has none.
            readEqualizerPresets()

            loudnessEnhancer?.release()
            loudnessEnhancer = LoudnessEnhancer(sessionId)
        }
        extras?.applyVolume()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        extras?.release()
        extras = null
        dataSourceFactory?.release()
        dataSourceFactory = null
        equalizer?.release()
        equalizer = null
        loudnessEnhancer?.release()
        loudnessEnhancer = null

        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
