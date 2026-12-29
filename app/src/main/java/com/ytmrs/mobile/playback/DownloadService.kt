package com.ytmrs.mobile.playback

import com.ytmrs.mobile.str
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ytmrs.mobile.MainActivity
import com.ytmrs.mobile.R
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray

/**
 * Downloads songs as a foreground service so the work survives the screen being off and the
 * user leaving the app, and so the progress and a cancel button live in the notification shade.
 *
 * The queue itself stays in [com.ytmrs.mobile.data.DownloadManager], which the in-app rows are
 * already bound to: the service only owns the notification and the lifetime of the work.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    private var watcher: Job? = null
    private val lock = Any()
    private val queue = ArrayDeque<Track>()
    @Volatile
    private var current: Track? = null
    @Volatile
    private var finished = false
    @Volatile
    private var started = false
    private var batchTotal = 0
    private var batchDone = 0

    private val notificationManager by lazy {
        getSystemService(NotificationManager::class.java)
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification(0, 0, 0, null))
        watcher = scope.launch {
            while (isActive) {
                delay(700)
                updateOrFinish()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelEverything()
            return START_NOT_STICKY
        }
        val incoming = intent?.let(::readTracks).orEmpty().filterNot { it.isLive }
        if (incoming.isEmpty()) {
            finishNow()
            return START_NOT_STICKY
        }
        // Ignore songs that are already queued or running, so tapping twice does not download
        // the same track twice or inflate the progress counter.
        if (finished) {
            // A new batch arrived while the previous one was closing: revive the notification
            // instead of downloading silently with no progress and never stopping.
            finished = false
            batchTotal = 0
            batchDone = 0
            startForeground(NOTIFICATION_ID, buildNotification(0, 0, 0, null))
        }
        val fresh = synchronized(lock) {
            val known = HashSet<String>().apply {
                queue.mapTo(this) { it.id }
                current?.let { add(it.id) }
            }
            incoming.filterNot { it.id in known }.also { list ->
                if (list.isNotEmpty()) {
                    queue.addAll(list)
                    batchTotal += list.size
                }
            }
        }
        if (fresh.isEmpty()) {
            if (!started) finishNow()
            return START_NOT_STICKY
        }
        started = true
        if (worker?.isActive != true) {
            worker = scope.launch {
                while (isActive) {
                    val next = synchronized(lock) { queue.removeFirstOrNull() } ?: break
                    current = next
                    downloads.download(next)
                    current = null
                    synchronized(lock) { batchDone++ }
                }
                finishNow()
            }
        }
        updateOrFinish()
        return START_NOT_STICKY
    }

    private val downloads
        get() = (application as YtmApp).downloads

    /** Rebuilds the progress notification, or closes it once nothing is left to do. */
    private fun updateOrFinish() {
        if (finished || !started) return
        val progress = downloads.progress.value
        val (remaining, active, currentActive) = synchronized(lock) {
            val running = current?.let { downloads.isDownloading(it.id) } == true
            val pending = queue.size + if (running) 1 else 0
            Triple(pending, if (running) current else queue.firstOrNull(), running)
        }
        val (done, total) = synchronized(lock) { batchDone to batchTotal }
        if (remaining == 0 && done >= total) {
            finishNow()
            return
        }
        val activePercent = active?.let { progress[it.id]?.percent } ?: -1
        val safeTotal = total.coerceAtLeast(done + remaining)
        val percent = when {
            safeTotal <= 0 -> 0
            currentActive && activePercent in 0..99 ->
                ((done * 100) + activePercent) / safeTotal
            else -> (done * 100) / safeTotal
        }
        notificationManager.notify(
            NOTIFICATION_ID,
            buildNotification(percent, done, safeTotal, active?.title),
        )
    }

    private fun buildNotification(
        percent: Int,
        done: Int,
        total: Int,
        activeTitle: String?,
    ): android.app.Notification {
        val text = buildString {
            if (activeTitle != null) append(activeTitle) else append(str(R.string.preparing))
            if (total > 1) append(str(R.string.of, done, total))
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(str(R.string.downloading_music))
            .setContentText(text)
            .setProgress(100, percent.coerceIn(0, 100), percent < 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openAppIntent())
            .addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_stat_download,
                    str(R.string.cancel),
                    cancelIntent(),
                ).build(),
            )
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        1,
        Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelIntent(): PendingIntent = PendingIntent.getService(
        this,
        2,
        Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelEverything() {
        val (queuedIds, tracks) = synchronized(lock) {
            val ids = queue.map { it.id }
            val all = ArrayList(queue)
            current?.let { all.add(it) }
            queue.clear()
            ids to all
        }
        downloads.cancelAll(tracks)
        val job = worker
        worker = null
        scope.launch {
            // Wait for the running download to unwind so its own cancel cleanup runs first,
            // then drop the flags of the songs that never started.
            job?.cancelAndJoin()
            downloads.forgetCancelFlags(queuedIds)
            finishNow()
        }
    }

    private fun finishNow() {
        if (finished) return
        finished = true
        watcher?.cancel()
        watcher = null
        worker?.cancel()
        worker = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        notificationManager.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            str(R.string.downloads),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = str(R.string.progress_of_the_songs_being_downloaded_f)
            setShowBadge(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun readTracks(intent: Intent): List<Track> {
        val json = intent.getStringExtra(EXTRA_TRACKS) ?: return emptyList()
        return runCatching {
            val array = JSONArray(json)
            buildList { for (i in 0 until array.length()) add(Track.fromJson(array.getJSONObject(i))) }
        }.getOrDefault(emptyList())
    }

    override fun onBind(intent: Intent?) = null

    override fun onDestroy() {
        watcher?.cancel()
        worker?.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "ytm_downloads"
        private const val NOTIFICATION_ID = 4711
        private const val EXTRA_TRACKS = "tracks"
        private const val ACTION_CANCEL = "com.ytmrs.mobile.CANCEL_DOWNLOADS"

        /** Queues [tracks] for offline download, showing progress in the notification. */
        fun start(context: Context, tracks: List<Track>) {
            if (tracks.isEmpty()) return
            val array = JSONArray()
            tracks.forEach { array.put(it.toJson()) }
            val intent = Intent(context, DownloadService::class.java)
                .putExtra(EXTRA_TRACKS, array.toString())
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DownloadService::class.java))
        }
    }
}