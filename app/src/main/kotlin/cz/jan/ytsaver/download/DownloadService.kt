package cz.jan.ytsaver.download

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Foreground service (type dataSync) that runs queued yt-dlp downloads one after another and
 * copies each result into MediaStore. Stops itself once the queue is empty.
 */
class DownloadService : Service() {

    private class Queued(val job: DownloadJob, val startId: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Queued>(Channel.UNLIMITED)
    private lateinit var notifications: NotificationManager
    private var lastNotifyAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        scope.launch {
            for (item in queue) {
                process(item.job)
                // Only stops if no newer start request arrived in the meantime.
                stopSelf(item.startId)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must be called promptly after startForegroundService(), even for a bad intent.
        ServiceCompat.startForeground(
            this, PROGRESS_ID, progressNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        val url = intent?.getStringExtra(EXTRA_URL)
        val kind = intent?.getStringExtra(EXTRA_KIND)?.let { MediaKind.valueOf(it) }
        if (url == null || kind == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val job = DownloadJob(UUID.randomUUID().toString(), url, kind)
        Downloads.enqueued(job)
        queue.trySend(Queued(job, startId))
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        queue.close()
        scope.cancel()
        super.onDestroy()
    }

    private fun process(job: DownloadJob) {
        Downloads.started(job)
        refreshNotification(force = true)
        val dir = File(cacheDir, "downloads/${job.id}")
        var title: String? = null
        try {
            YtSaverApp.ensureYtDlp(this)
            dir.mkdirs()
            val failure = try {
                YoutubeDL.getInstance().execute(buildRequest(job, dir), job.id) { percent, eta, line ->
                    onOutput(percent, eta, line)
                }
                null
            } catch (e: YoutubeDLException) {
                e
            }
            // A failing post-processor (e.g. thumbnail embedding) still leaves a complete file.
            val file = findOutput(dir) ?: throw failure ?: IOException("yt-dlp nevytvořil žádný soubor")
            if (failure != null) Log.w(TAG, "yt-dlp reported an error, saving the finished file anyway", failure)
            val name = file.nameWithoutExtension
            title = name
            Downloads.progress { it.copy(title = name, phase = "Ukládám…", percent = 100f, etaSeconds = -1) }
            refreshNotification(force = true)
            MediaStoreSaver.save(this, file, job.kind, name)
            Downloads.finished(FinishedDownload(name, job.kind, success = true, message = "Uloženo"))
            notifyResult("Uloženo: $name", null)
        } catch (e: Exception) {
            Log.e(TAG, "download failed: ${job.url}", e)
            val message = errorMessage(e)
            Downloads.finished(FinishedDownload(title ?: job.url, job.kind, success = false, message = message))
            notifyResult("Chyba stahování", message)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun buildRequest(job: DownloadJob, dir: File) = YoutubeDLRequest(job.url).apply {
        addOption("--no-playlist")
        addOption("-o", File(dir, "%(title)s.%(ext)s").absolutePath)
        // Keep names within the 255-byte filesystem limit for long UTF-8/emoji titles.
        addOption("--trim-filenames", 100)
        when (job.kind) {
            MediaKind.AUDIO -> addOption("-f", "bestaudio[ext=m4a]/bestaudio")
            MediaKind.VIDEO -> {
                addOption("-f", "bv*[height<=1080][ext=mp4]+ba[ext=m4a]/b[height<=1080]")
                addOption("--merge-output-format", "mp4")
            }
        }
        // Cover art and tags for the library, notification and lock screen. The bundled Python
        // ships mutagen and the bundled FFmpeg converts the WebP thumbnail; only tags are
        // rewritten, the streams are not re-encoded. Unsupported containers (WebM fallback)
        // make yt-dlp exit with an error, but the finished file is still saved (see process()).
        addOption("--embed-thumbnail")
        addOption("--embed-metadata")
    }

    private fun onOutput(percent: Float, eta: Long, line: String) {
        var phaseChanged = false
        Downloads.progress { current ->
            val title = DESTINATION.find(line)?.let { m ->
                File(m.groupValues[1]).nameWithoutExtension.replace(FORMAT_SUFFIX, "")
            } ?: current.title
            val phase = when {
                line.startsWith("[Merger]") -> "Spojuji audio a video…"
                line.startsWith("[EmbedThumbnail]") || line.startsWith("[Metadata]") -> "Zapisuji metadata…"
                line.startsWith("[download]") && percent >= 0 -> "Stahuji"
                else -> current.phase
            }
            phaseChanged = phase != current.phase || title != current.title
            current.copy(title = title, percent = percent, etaSeconds = eta, phase = phase)
        }
        refreshNotification(force = phaseChanged)
    }

    private fun refreshNotification(force: Boolean) {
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
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun notifyResult(title: String, text: String?) {
        val notification = NotificationCompat.Builder(this, YtSaverApp.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .apply { if (text != null) setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)) }
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        notifications.notify(nextResultId++, notification)
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val TAG = "DownloadService"
        private const val EXTRA_URL = "url"
        private const val EXTRA_KIND = "kind"
        private const val PROGRESS_ID = 1
        private const val NOTIFY_INTERVAL_MS = 1000L
        private var nextResultId = 1000

        private val DESTINATION = Regex("""^\[download] Destination: (.+)$""")
        /** yt-dlp names separate video/audio streams "Title.f137.mp4" before merging. */
        private val FORMAT_SUFFIX = Regex("""\.f\d+$""")
        private val SKIPPED_EXTENSIONS = setOf("part", "ytdl", "temp", "jpg", "jpeg", "png", "webp")

        fun enqueue(context: Context, url: String, kind: MediaKind) {
            val intent = Intent(context, DownloadService::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_KIND, kind.name)
            ContextCompat.startForegroundService(context, intent)
        }

        /** The finished media file: no partial downloads, thumbnails or unmerged streams. */
        private fun findOutput(dir: File): File? = dir.listFiles().orEmpty()
            .filter { f ->
                f.isFile && f.length() > 0 &&
                    f.extension.lowercase() !in SKIPPED_EXTENSIONS &&
                    !FORMAT_SUFFIX.containsMatchIn(f.nameWithoutExtension) &&
                    !f.name.contains(".temp.")
            }
            .maxByOrNull { it.length() }

        private fun errorMessage(e: Throwable): String {
            val lines = e.message.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
            val line = lines.lastOrNull { it.startsWith("ERROR:") } ?: lines.lastOrNull() ?: e.javaClass.simpleName
            return line.removePrefix("ERROR:").trim().take(300)
        }
    }
}
