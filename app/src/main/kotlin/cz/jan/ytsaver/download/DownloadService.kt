package cz.jan.ytsaver.download

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import cz.jan.ytsaver.MainActivity
import cz.jan.ytsaver.R
import cz.jan.ytsaver.YtSaverApp
import cz.jan.ytsaver.formatProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Foreground service (type dataSync) that runs the jobs queued in [Downloads] one after another
 * and copies each result into MediaStore. Stops itself once the queue is empty.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Wakes the worker after a start request; conflated because it only means "look again". */
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var worker: Job? = null
    @Volatile private var lastStartId = 0
    /** Set once the service is stopping; no progress notification may be posted after that. */
    @Volatile private var stopped = false
    private lateinit var notifications: NotificationManager
    private var lastNotifyAt = 0L
    /**
     * The start id current when YouTube blocked the IP address, else 0. The rest of the queue
     * then waits instead of failing too, unless a newer start request (a new download) arrives.
     */
    @Volatile private var blockedStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        notifications = getSystemService(NotificationManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL) {
            // Sent by the notification action with startService(); no foreground start needed.
            intent.getStringExtra(EXTRA_JOB_ID)?.let { cancel(this, it) }
            if (worker == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        // Must be called promptly after startForegroundService().
        ServiceCompat.startForeground(
            this, PROGRESS_ID, progressNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (worker == null) worker = scope.launch { runQueue() }
        wake.trySend(Unit)
        // The queue is persisted and resumed from the app, so the system need not restart us.
        return START_NOT_STICKY
    }

    /**
     * Android 15+ allows a dataSync service 6 h per 24 h in the background and crashes the app
     * if it does not stop within seconds after this call.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "foreground service time limit reached")
        stopped = true
        Downloads.state.value.active?.let { active ->
            val failed = FinishedDownload(
                active.job.id, active.title ?: active.job.title ?: active.job.url, active.job.kind, Outcome.FAILED,
                message = "Android omezuje stahování na pozadí na 6 hodin denně. Otevři aplikaci a stáhni to znovu.",
                details = "Foreground service timeout (dataSync)",
            )
            if (Downloads.finish(active.job.id, failed)) {
                killJob(this, active.job.id)
                val rest = Downloads.state.value.queued.size
                notifyResult(
                    active.job.id, "Stahování přerušeno",
                    failed.message + if (rest > 0) " Zbývající fronta ($rest) bude pokračovat po otevření aplikace." else "",
                )
            }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopped = true
        running = false
        scope.cancel()
        notifications.cancel(PROGRESS_ID)
        super.onDestroy()
    }

    private suspend fun runQueue() {
        // Before the first job and never during a save, so no live temp dir or row is touched.
        cleanupLeftovers(this)
        while (true) {
            currentCoroutineContext().ensureActive()
            if (stopped) return
            // Read the start id before looking at the queue: a request that adds a job after
            // the check has a newer id, so stopSelfResult() then keeps the service alive.
            val startId = lastStartId
            if (blockedStartId != 0) {
                val blockedAt = blockedStartId
                blockedStartId = 0
                if (stopSelfResult(blockedAt)) return
            }
            val job = Downloads.takeNext()
            if (job == null) {
                if (stopSelfResult(startId)) return
                wake.receive()
                continue
            }
            process(job)
            // YouTube's advice: a pause between downloads keeps a queue under its rate limit.
            if (blockedStartId == 0 && Downloads.state.value.queued.isNotEmpty()) delay(PAUSE_BETWEEN_JOBS_MS)
        }
    }

    private suspend fun process(job: DownloadJob) {
        refreshNotification(force = true)
        val dir = jobDir(this, job.id)
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ytsaver:download")
            .apply { setReferenceCounted(false) }
        val wifiLock = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(wifiLockMode(), "ytsaver:download")
            .apply { setReferenceCounted(false) }
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
        wifiLock.acquire()
        try {
            download(job, dir)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(job, DownloadErrors.classify(e), e)
        } finally {
            wifiLock.release()
            wakeLock.release()
            // A killed process skips this, which keeps the .part for --continue on resume.
            dir.deleteRecursively()
        }
    }

    private suspend fun download(job: DownloadJob, dir: File) {
        dir.mkdirs()
        var updated = false
        var networkRetries = 0
        while (true) {
            val attempt = runYtDlp(job, dir)
            if (!Downloads.isActive(job.id)) return // cancelled or timed out meanwhile
            val file = findOutput(dir, job.kind)
            if (file != null) {
                // A failing post-processor (e.g. thumbnail embedding) still leaves a complete file.
                attempt.failure?.let { Log.w(TAG, "yt-dlp reported an error, saving the finished file anyway", it) }
                save(job, dir, file)
                return
            }
            if (attempt.filtered) {
                fail(job, DownloadFailure(FailureCategory.LIVE, DownloadErrors.LIVE_MESSAGE, "does not pass filter (live)"), null)
                return
            }
            val error = attempt.failure ?: IOException("yt-dlp nevytvořil žádný soubor")
            val failure = DownloadErrors.classify(error)
            when {
                failure.category == FailureCategory.OUTDATED && !updated -> {
                    updated = true
                    setPhase(job, "Aktualizuji yt-dlp…")
                    if (YtDlpUpdater.update(this, auto = false) == YoutubeDL.UpdateStatus.DONE) continue
                }
                failure.category == FailureCategory.NETWORK && networkRetries < MAX_NETWORK_RETRIES -> {
                    networkRetries++
                    setPhase(job, "Čekám na připojení…")
                    if (awaitNetwork(job)) {
                        delay(NETWORK_RETRY_DELAY_MS * networkRetries)
                        if (Downloads.isActive(job.id)) continue
                        return
                    }
                }
            }
            fail(job, failure, error)
            return
        }
    }

    private class Attempt(val failure: Exception?, val filtered: Boolean)

    private suspend fun runYtDlp(job: DownloadJob, dir: File): Attempt {
        val filtered = AtomicBoolean(false)
        val killed = AtomicBoolean(false)
        // An update replaces the yt-dlp binary in place; never run yt-dlp during one.
        if (!YtDlpUpdater.lock.tryLock()) {
            setPhase(job, "Čekám na aktualizaci yt-dlp…")
            YtDlpUpdater.lock.lock()
        }
        try {
            YtSaverApp.ensureYtDlp(this)
            if (!Downloads.isActive(job.id)) return Attempt(null, false)
            setPhase(job, "Připravuji…")
            YoutubeDL.getInstance().execute(buildRequest(job, dir), job.id) { percent, eta, line ->
                if (!Downloads.isActive(job.id)) {
                    // Cancelled before the process was registered; stop it now.
                    if (killed.compareAndSet(false, true)) killJob(this, job.id)
                    return@execute
                }
                if (FILTERED in line) filtered.set(true)
                onOutput(job, dir, percent, eta, line)
            }
            return Attempt(null, filtered.get())
        } catch (e: YoutubeDL.CanceledException) {
            return Attempt(null, false)
        } catch (e: YoutubeDLException) {
            return Attempt(e, filtered.get())
        } finally {
            YtDlpUpdater.lock.unlock()
        }
    }

    private fun save(job: DownloadJob, dir: File, file: File) {
        val title = readTitle(dir) ?: job.title ?: "YouTube ${job.id.take(8)}"
        Downloads.setTitle(job.id, title)
        Downloads.progress(job.id) { it.copy(title = title, phase = "Ukládám…", percent = 100f, etaSeconds = -1) }
        refreshNotification(force = true)
        val uri = MediaStoreSaver.save(this, file, job.kind, title)
        val recorded = Downloads.finish(job.id, FinishedDownload(job.id, title, job.kind, Outcome.SAVED, "Uloženo"))
        if (recorded) {
            notifyResult(job.id, "Uloženo: $title", null)
        } else if (Downloads.outcomeOf(job.id) == Outcome.CANCELLED) {
            // Cancelled while copying: honour it rather than leave a file the user did not want.
            contentResolver.delete(uri, null, null)
        }
    }

    private fun fail(job: DownloadJob, failure: DownloadFailure, error: Throwable?) {
        if (error != null) Log.e(TAG, "download failed: ${job.url}", error)
        val active = Downloads.state.value.active?.takeIf { it.job.id == job.id }
        val title = active?.title ?: job.title ?: job.url
        val item = FinishedDownload(
            job.id, title, job.kind, Outcome.FAILED, failure.message, failure.details,
            suggestUpdate = failure.category == FailureCategory.OUTDATED,
        )
        if (!Downloads.finish(job.id, item)) return
        var text = failure.message
        if (failure.category == FailureCategory.BOT_CHECK) {
            blockedStartId = lastStartId
            blockedUntil = SystemClock.elapsedRealtime() + BLOCK_COOLDOWN_MS
            val rest = Downloads.state.value.queued.size
            if (rest > 0) text += " Fronta ($rest) čeká, pokračuje dalším stažením nebo po otevření aplikace za 15 min."
        }
        notifyResult(job.id, "Chyba stahování: $title", text)
    }

    /** Waits up to [NETWORK_WAIT_MS] for a default network; false on timeout or cancel. */
    private suspend fun awaitNetwork(job: DownloadJob): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val available = CompletableDeferred<Unit>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) available.complete(Unit)
            }
        }
        cm.registerDefaultNetworkCallback(callback)
        try {
            val deadline = SystemClock.elapsedRealtime() + NETWORK_WAIT_MS
            // Polls so that a cancel or the FGS timeout ends the wait promptly.
            while (!available.isCompleted && Downloads.isActive(job.id) && SystemClock.elapsedRealtime() < deadline) {
                delay(1000)
            }
            return available.isCompleted && Downloads.isActive(job.id)
        } finally {
            cm.unregisterNetworkCallback(callback)
        }
    }

    private fun buildRequest(job: DownloadJob, dir: File) = YoutubeDLRequest(job.url).apply {
        // --no-playlist only helps for watch?v=…&list=… links; VideoUrl rejects pure playlist
        // and channel links, and --playlist-items caps anything else to one entry.
        addOption("--no-playlist")
        addOption("--playlist-items", "1")
        // Live streams never finish and upcoming ones cannot be fetched; yt-dlp skips them.
        addOption("--match-filter", "!is_live & live_status!=is_upcoming")
        // A fixed name: yt-dlp's --trim-filenames cuts the whole path and mangles titles with
        // dots. The real title goes to a side file and becomes the MediaStore name.
        addOption("-o", File(dir, "$OUTPUT_NAME.%(ext)s").absolutePath)
        // --print-to-file takes two arguments, which addOption cannot express.
        addCommands(listOf("--print-to-file", "%(title)j", File(dir, TITLE_FILE).absolutePath))
        // Ride out network drops with backoff instead of failing within a second.
        addOption("--retries", 15)
        addOption("--fragment-retries", 15)
        addOption("--retry-sleep", "http:exp=1:30")
        addOption("--retry-sleep", "fragment:exp=1:30")
        addOption("--socket-timeout", 30)
        when (job.kind) {
            MediaKind.AUDIO -> addOption("-f", "bestaudio[ext=m4a]/bestaudio")
            MediaKind.VIDEO -> {
                // Sort instead of filtering: "res" compares the short side, so vertical videos
                // and Shorts also get 1080p, and H.264 plays everywhere (AV1 often does not).
                addOption("-f", "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/b")
                addOption("-S", "res:1080,vcodec:h264,acodec:aac")
                addOption("--merge-output-format", "mp4")
            }
        }
        // Cover art and tags for the library, notification and lock screen. The bundled Python
        // ships mutagen and the bundled FFmpeg converts the WebP thumbnail; only tags are
        // rewritten, the streams are not re-encoded. Unsupported containers (WebM fallback)
        // make yt-dlp exit with an error, but the finished file is still saved (see download()).
        addOption("--embed-thumbnail")
        addOption("--embed-metadata")
    }

    private fun onOutput(job: DownloadJob, dir: File, percent: Float, eta: Long, line: String) {
        if (line.startsWith("[download] Destination:") && Downloads.state.value.active?.title == null) {
            readTitle(dir)?.let { Downloads.setTitle(job.id, it) }
        }
        var phaseChanged = false
        Downloads.progress(job.id) { current ->
            val phase = when {
                line.startsWith("[Merger]") -> "Spojuji audio a video…"
                line.startsWith("[EmbedThumbnail]") || line.startsWith("[Metadata]") -> "Zapisuji metadata…"
                line.startsWith("[download]") && percent >= 0 -> "Stahuji"
                else -> current.phase
            }
            phaseChanged = phase != current.phase
            current.copy(percent = percent, etaSeconds = eta, phase = phase)
        }
        refreshNotification(force = phaseChanged)
    }

    private fun setPhase(job: DownloadJob, phase: String) {
        Downloads.progress(job.id) { it.copy(phase = phase, percent = -1f, etaSeconds = -1) }
        refreshNotification(force = true)
    }

    @Synchronized
    private fun refreshNotification(force: Boolean) {
        if (stopped) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotifyAt < NOTIFY_INTERVAL_MS) return
        lastNotifyAt = now
        notifications.notify(PROGRESS_ID, progressNotification())
    }

    private fun progressNotification(): Notification {
        val state = Downloads.state.value
        val active = state.active
        val text = buildString {
            if (active != null) {
                append(active.phase)
                val progress = formatProgress(active.percent, active.etaSeconds)
                if (progress.isNotEmpty()) append(" · ").append(progress)
            } else {
                append("Připravuji…")
            }
            if (state.queued.isNotEmpty()) append(" · ve frontě ${state.queued.size}")
        }
        val percent = active?.percent ?: -1f
        return NotificationCompat.Builder(this, YtSaverApp.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(active?.title ?: "Stahuji…")
            .setContentText(text)
            .setProgress(100, percent.toInt().coerceIn(0, 100), percent < 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .apply { if (active != null) addAction(0, "Zrušit", cancelIntent(active.job.id)) }
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun notifyResult(jobId: String, title: String, text: String?) {
        val notification = NotificationCompat.Builder(this, YtSaverApp.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .apply { if (text != null) setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)) }
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        // Tagged by job, so results of earlier processes are not overwritten.
        notifications.notify(jobId, RESULT_ID, notification)
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelIntent(jobId: String): PendingIntent = PendingIntent.getService(
        this, 1,
        Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_JOB_ID, jobId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val TAG = "DownloadService"
        private const val ACTION_CANCEL = "cz.jan.ytsaver.action.CANCEL"
        private const val EXTRA_JOB_ID = "jobId"
        private const val PROGRESS_ID = 1
        private const val RESULT_ID = 2
        private const val NOTIFY_INTERVAL_MS = 1000L
        private const val WAKE_LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1000L
        private const val MAX_NETWORK_RETRIES = 3
        private const val NETWORK_WAIT_MS = 10 * 60 * 1000L
        private const val NETWORK_RETRY_DELAY_MS = 5_000L
        private const val PAUSE_BETWEEN_JOBS_MS = 5_000L
        private const val BLOCK_COOLDOWN_MS = 15 * 60 * 1000L
        private const val OUTPUT_NAME = "media"
        private const val TITLE_FILE = "title.txt"
        private const val FILTERED = "does not pass filter"
        private const val DUPLICATE_MESSAGE = "Tohle už se stahuje nebo čeká ve frontě"

        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov")
        private val AUDIO_EXTENSIONS = setOf("m4a", "mp4", "mp3", "opus", "ogg", "webm", "aac", "flac")

        /** True between onCreate and onDestroy of the service in this process. */
        @Volatile var running = false
            private set

        /** elapsedRealtime before which the queue is not resumed automatically after a block. */
        @Volatile private var blockedUntil = 0L

        /** Guarded by the companion's monitor (@Synchronized). */
        private var cleanedUp = false

        /**
         * Queues a download unless it is not a single video or is already queued. Returns null
         * on success, otherwise a Czech message for the user.
         */
        fun enqueue(context: Context, url: String, kind: MediaKind, title: String? = null): String? {
            VideoUrl.rejectReason(url)?.let { return it }
            Downloads.enqueue(url, kind, title) ?: return DUPLICATE_MESSAGE
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            return null
        }

        /**
         * Restarts the worker for jobs left over from a killed process or a stopped service.
         * Call only while the app is in the foreground.
         */
        fun resumePending(context: Context) {
            if (running || Downloads.state.value.queued.isEmpty() || SystemClock.elapsedRealtime() < blockedUntil) return
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        }

        /** Removes a queued job, or stops the running one including its FFmpeg children. */
        fun cancel(context: Context, jobId: String) {
            when (Downloads.cancel(jobId)) {
                CancelResult.ACTIVE -> killJob(context, jobId)
                // A job resumed after process death may already have a partial download.
                CancelResult.QUEUED -> jobDir(context, jobId).let { dir -> thread(name = "ytsaver-cancel") { dir.deleteRecursively() } }
                CancelResult.NONE -> Unit
            }
        }

        /** Runs off the calling thread: destroyProcessById spawns a shell and waits for it. */
        private fun killJob(context: Context, jobId: String) {
            val dir = jobDir(context, jobId)
            thread(name = "ytsaver-cancel") {
                // Removes the process from the library's map first, so execute() throws
                // CanceledException instead of reporting an exit code.
                YoutubeDL.getInstance().destroyProcessById(jobId)
                // The library's child cleanup passes the job id to pstree instead of a pid and
                // kills nothing, so an FFmpeg merge would keep running. Our processes are the
                // only ones visible in /proc, and both yt-dlp and FFmpeg name paths in the job dir.
                killProcessesUsing(dir)
            }
        }

        private fun killProcessesUsing(dir: File) {
            val needle = dir.absolutePath + "/"
            val self = android.os.Process.myPid()
            File("/proc").listFiles().orEmpty().forEach { proc ->
                val pid = proc.name.toIntOrNull() ?: return@forEach
                if (pid == self) return@forEach
                val cmdline = try {
                    File(proc, "cmdline").readText().replace('\u0000', ' ')
                } catch (e: IOException) {
                    return@forEach // exited meanwhile
                }
                if (needle in cmdline) {
                    Log.i(TAG, "killing leftover process $pid")
                    android.os.Process.killProcess(pid)
                }
            }
        }

        fun jobDir(context: Context, jobId: String) = File(context.cacheDir, "downloads/$jobId")

        /**
         * Once per process: deletes temp dirs of jobs that are no longer queued and MediaStore
         * rows left pending by a process killed during a save.
         */
        @Synchronized
        fun cleanupLeftovers(context: Context) {
            if (cleanedUp) return
            File(context.cacheDir, "downloads").listFiles().orEmpty().forEach { dir ->
                if (dir.name !in Downloads.pendingIds()) dir.deleteRecursively()
            }
            try {
                MediaStoreSaver.deleteOrphanedPending(context)
            } catch (e: Exception) {
                Log.e(TAG, "cannot clean up pending MediaStore rows", e)
            }
            cleanedUp = true
        }

        private fun wifiLockMode(): Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF

        /** The title yt-dlp wrote via --print-to-file (JSON string, last line wins). */
        private fun readTitle(dir: File): String? {
            val line = File(dir, TITLE_FILE).takeIf { it.isFile }?.readLines()?.lastOrNull { it.isNotBlank() } ?: return null
            return try {
                JSONArray("[$line]").getString(0).trim().ifEmpty { null }
            } catch (e: org.json.JSONException) {
                line.trim().ifEmpty { null }
            }
        }

        /**
         * The finished media file `media.<ext>`; skips partial downloads (`media.mp4.part`),
         * unmerged streams (`media.f137.mp4`, `media.f140-1.m4a`), temp files and thumbnails.
         * For video only video containers count, so a failed merge is never saved as a video.
         */
        internal fun findOutput(dir: File, kind: MediaKind): File? {
            val allowed = if (kind == MediaKind.VIDEO) VIDEO_EXTENSIONS else AUDIO_EXTENSIONS
            return dir.listFiles().orEmpty().firstOrNull { f ->
                f.isFile && f.length() > 0 && f.nameWithoutExtension == OUTPUT_NAME && f.extension.lowercase() in allowed
            }
        }

        /** A Czech message for a yt-dlp or other failure, for notifications and the UI. */
        fun errorMessage(e: Throwable): String = DownloadErrors.userMessage(e)
    }
}
