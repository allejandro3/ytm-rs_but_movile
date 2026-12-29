package com.ytmrs.mobile

import android.app.Application
import android.content.res.Configuration
import com.ytmrs.mobile.data.DownloadManager
import com.ytmrs.mobile.data.FeedCache
import com.ytmrs.mobile.data.InnerTube
import com.ytmrs.mobile.data.LibraryStore
import com.ytmrs.mobile.data.LibrarySync
import com.ytmrs.mobile.data.LocalProfileStore
import com.ytmrs.mobile.data.LoudnessStore
import com.ytmrs.mobile.data.MusicLink
import com.ytmrs.mobile.data.QueueStore
import com.ytmrs.mobile.data.SponsorBlock
import com.ytmrs.mobile.data.LyricsRepository
import com.ytmrs.mobile.data.MusicRepository
import com.ytmrs.mobile.data.NewPipeDownloader
import com.ytmrs.mobile.data.PlaylistStore
import com.ytmrs.mobile.data.Prefs
import com.ytmrs.mobile.data.SessionStore
import com.ytmrs.mobile.data.VisitorStore
import com.ytmrs.mobile.data.WebPlayerDecoder
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

class YtmApp : Application() {
    lateinit var repository: MusicRepository
        private set
    lateinit var session: SessionStore
        private set
    /** The anonymous browsing identity YouTube hands out; device-level, outlives sign-out. */
    lateinit var visitor: VisitorStore
        private set
    /** Whether the user chose the local, no-account profile. */
    lateinit var localProfile: LocalProfileStore
        private set
    lateinit var library: LibraryStore
        private set
    /** The playlists made in the app: their names and their songs, on the phone. */
    lateinit var playlists: PlaylistStore
        private set
    lateinit var prefs: Prefs
        private set
    lateinit var downloads: DownloadManager
        private set
    /** Lyrics come from LRCLIB and YouTube Music's own tab; no account is needed for them. */
    lateinit var lyrics: LyricsRepository
        private set
    /** The queue as it was left, for the next time. */
    val queueStore by lazy { QueueStore(File(filesDir, "queue.json")) }
    /** How loud each song is, for bringing them all to the same volume. */
    val loudness by lazy { LoudnessStore(this) }
    val sponsorBlock by lazy { SponsorBlock() }
    /** Keeps the phone's library and the account's one the same thing when signed in. */
    lateinit var librarySync: LibrarySync
        private set

    /** Lives as long as the process, only used to rotate the YouTube session cookies. */
    private val appScope = CoroutineScope(Job())
    private var sessionKeepAlive: Job? = null

    /**
     * Cookies shared into the app (the Android share sheet's "Share with…" from a browser
     * extension). The UI takes it, opens the login screen with it filled in, and clears it.
     */
    private val _sharedCookieText = MutableStateFlow<String?>(null)
    val sharedCookieText: StateFlow<String?> = _sharedCookieText.asStateFlow()

    /** A YouTube Music link opened or shared with the app, until the UI has opened it. */
    private val _link = MutableStateFlow<MusicLink?>(null)
    val link: StateFlow<MusicLink?> = _link.asStateFlow()

    fun offerLink(link: MusicLink) {
        _link.value = link
    }

    fun consumeLink() {
        _link.value = null
    }

    fun offerSharedCookieText(text: String) {
        _sharedCookieText.value = text
    }

    fun consumeSharedCookieText() {
        _sharedCookieText.value = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguage.refresh()
    }

    override fun onCreate() {
        super.onCreate()
        AppLanguage.init(this)
        session = SessionStore(this)
        visitor = VisitorStore(this)
        localProfile = LocalProfileStore(this)
        repository = MusicRepository(
            NewPipeDownloader(session),
            session,
            visitor,
            FeedCache(this),
            InnerTube(session, visitor, WebPlayerDecoder(this)).apply {
                onLoudness = { videoId, db -> loudness.put(videoId, db) }
            },
        )
        library = LibraryStore(this)
        playlists = PlaylistStore(this)
        prefs = Prefs(this)
        lyrics = LyricsRepository(
            directory = File(filesDir, "lyrics"),
            youtube = repository::youtubeLyricsBlocking,
            isKept = { id -> downloads.isDownloaded(id) },
        )
        downloads = DownloadManager(this, repository, prefs) { track -> lyrics.lyricsFor(track) }
        downloads.pruneMissingFiles()
        librarySync = LibrarySync(repository, session, library)
        startSessionKeepAlive()
        scheduleSessionRotation()
    }

    /**
     * The same rotation the foreground loop does, but from WorkManager: it runs while the
     * app is closed, so a session left alone for days is renewed instead of arriving stale
     * and being signed out on the first request. Only with a network, every few hours, and
     * with backoff when a rotation fails.
     */
    private fun scheduleSessionRotation() {
        val request = PeriodicWorkRequestBuilder<SessionRotationWorker>(6, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            SESSION_ROTATION_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    /**
     * Cookies from a stored session are refreshed periodically, the way the desktop client
     * rotates them. The first call happens right away, because an app that was not opened for
     * days may have left a very stale session behind.
     */
    private fun startSessionKeepAlive() {
        sessionKeepAlive?.cancel()
        sessionKeepAlive = appScope.launch {
            while (isActive) {
                repository.keepSessionAlive()
                repository.prepareAccountAudio()
                delay(SESSION_ROTATION_INTERVAL_MS)
            }
        }
    }

    /** Called after signing in, so the rotation loop sees the new session immediately. */
    fun onSignedIn() {
        startSessionKeepAlive()
    }

    private companion object {
        const val SESSION_ROTATION_INTERVAL_MS = 6L * 60 * 60 * 1000
        const val SESSION_ROTATION_WORK = "ytm-session-rotation"
    }
}
