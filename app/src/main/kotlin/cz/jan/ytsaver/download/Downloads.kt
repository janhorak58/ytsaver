package cz.jan.ytsaver.download

import android.content.Context
import android.util.Log
import androidx.core.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

enum class MediaKind { AUDIO, VIDEO }

data class DownloadJob(
    val id: String,
    val url: String,
    val kind: MediaKind,
    /** Known up front for search results, otherwise filled in once yt-dlp reports it. */
    val title: String? = null,
)

data class ActiveDownload(
    val job: DownloadJob,
    val title: String?,
    /** 0..100, or negative while unknown. */
    val percent: Float,
    val etaSeconds: Long,
    val phase: String,
)

enum class Outcome { SAVED, FAILED, CANCELLED }

data class FinishedDownload(
    val jobId: String,
    val title: String,
    val kind: MediaKind,
    val outcome: Outcome,
    /** Short Czech text for the list and the notification. */
    val message: String,
    /** The raw yt-dlp / exception text behind a failure, shown on demand. */
    val details: String? = null,
    /** The failure looks like an outdated yt-dlp; the UI offers an update. */
    val suggestUpdate: Boolean = false,
)

data class DownloadState(
    val active: ActiveDownload? = null,
    val queued: List<DownloadJob> = emptyList(),
    val finished: List<FinishedDownload> = emptyList(),
    /** Incremented after every file saved to MediaStore; the library refreshes on change. */
    val savedCount: Int = 0,
)

enum class CancelResult { NONE, QUEUED, ACTIVE }

/**
 * Download state shared by [DownloadService] and the UI. The queue (including the active job)
 * and the recent results are persisted to `filesDir/downloads.json`, so they survive process
 * death; an interrupted active job is restored at the head of the queue.
 */
object Downloads {
    private const val TAG = "Downloads"
    private const val MAX_FINISHED = 20

    private val _state = MutableStateFlow(DownloadState())
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    /** Guarded by this object's monitor (@Synchronized). */
    private var store: AtomicFile? = null

    /** Loads the persisted queue and results; call once from Application.onCreate. */
    @Synchronized
    fun init(context: Context) {
        if (store != null) return
        val file = AtomicFile(File(context.filesDir, "downloads.json"))
        store = file
        if (!file.baseFile.exists()) return
        try {
            val json = JSONObject(String(file.readFully(), Charsets.UTF_8))
            val jobs = json.optJSONArray("jobs").objects().map(::jobFromJson)
            val finished = json.optJSONArray("finished").objects().map(::finishedFromJson)
            _state.value = DownloadState(queued = jobs, finished = finished)
        } catch (e: Exception) {
            // A corrupt file must not keep the app from starting; the queue is simply lost.
            Log.e(TAG, "cannot read the persisted download queue", e)
        }
    }

    /** Ids of jobs that are queued or running; their temp dirs must be kept. */
    fun pendingIds(): Set<String> = state.value.let { s -> (listOfNotNull(s.active?.job) + s.queued).map { it.id }.toSet() }

    fun isActive(jobId: String): Boolean = state.value.active?.job?.id == jobId

    /** Adds a job unless the same URL and kind is already queued or running; null for a duplicate. */
    internal fun enqueue(url: String, kind: MediaKind, title: String?): DownloadJob? {
        val job = DownloadJob(UUID.randomUUID().toString(), url, kind, title)
        while (true) {
            val current = _state.value
            val duplicate = (listOfNotNull(current.active?.job) + current.queued).any { it.url == url && it.kind == kind }
            if (duplicate) return null
            if (_state.compareAndSet(current, current.copy(queued = current.queued + job))) break
        }
        persist()
        return job
    }

    /** Moves the first queued job to active; null when the queue is empty. */
    internal fun takeNext(): DownloadJob? {
        while (true) {
            val current = _state.value
            val job = current.queued.firstOrNull() ?: return null
            val next = current.copy(
                active = ActiveDownload(job, job.title, percent = -1f, etaSeconds = -1, phase = "Připravuji…"),
                queued = current.queued.drop(1),
            )
            if (_state.compareAndSet(current, next)) {
                persist()
                return job
            }
        }
    }

    /** Progress updates are frequent and not persisted. */
    internal fun progress(jobId: String, transform: (ActiveDownload) -> ActiveDownload) = _state.update { s ->
        val active = s.active
        if (active != null && active.job.id == jobId) s.copy(active = transform(active)) else s
    }

    /** Records the real title of the active job, also in the persisted queue. */
    internal fun setTitle(jobId: String, title: String) {
        var changed = false
        _state.update { s ->
            val active = s.active
            if (active == null || active.job.id != jobId || active.job.title == title) return@update s
            changed = true
            s.copy(active = active.copy(job = active.job.copy(title = title), title = title))
        }
        if (changed) persist()
    }

    /**
     * Ends the active job with [item]. Returns false when [jobId] is no longer active, because
     * it was cancelled or timed out in the meantime.
     */
    internal fun finish(jobId: String, item: FinishedDownload): Boolean {
        while (true) {
            val current = _state.value
            if (current.active?.job?.id != jobId) return false
            val next = current.copy(
                active = null,
                finished = (listOf(item) + current.finished).take(MAX_FINISHED),
                savedCount = if (item.outcome == Outcome.SAVED) current.savedCount + 1 else current.savedCount,
            )
            if (_state.compareAndSet(current, next)) break
        }
        persist()
        return true
    }

    /** The recorded outcome of a job that already left the queue, if still in the result list. */
    fun outcomeOf(jobId: String): Outcome? = state.value.finished.firstOrNull { it.jobId == jobId }?.outcome

    /** Removes a queued job, or ends the active one as cancelled. The caller stops its process. */
    internal fun cancel(jobId: String): CancelResult {
        val current = _state.value
        current.queued.firstOrNull { it.id == jobId }?.let { job ->
            _state.update { it.copy(queued = it.queued - job) }
            persist()
            return CancelResult.QUEUED
        }
        val active = current.active?.takeIf { it.job.id == jobId } ?: return CancelResult.NONE
        val title = active.title ?: active.job.title ?: active.job.url
        val cancelled = finish(jobId, FinishedDownload(jobId, title, active.job.kind, Outcome.CANCELLED, "Zrušeno"))
        return if (cancelled) CancelResult.ACTIVE else CancelResult.NONE
    }

    fun clearFinished() {
        _state.update { it.copy(finished = emptyList()) }
        persist()
    }

    @Synchronized
    private fun persist() {
        val file = store ?: return
        // Serialize the latest state inside the lock, so the last write always wins.
        val s = _state.value
        val json = JSONObject()
            .put("jobs", JSONArray((listOfNotNull(s.active?.job) + s.queued).map(::jobToJson)))
            .put("finished", JSONArray(s.finished.map(::finishedToJson)))
        val out = try {
            file.startWrite()
        } catch (e: IOException) {
            Log.e(TAG, "cannot persist the download queue", e)
            return
        }
        try {
            out.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            Log.e(TAG, "cannot persist the download queue", e)
        }
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else List(length()) { getJSONObject(it) }

    private fun jobToJson(j: DownloadJob) = JSONObject()
        .put("id", j.id).put("url", j.url).put("kind", j.kind.name).putOpt("title", j.title)

    private fun jobFromJson(o: JSONObject) = DownloadJob(
        id = o.getString("id"),
        url = o.getString("url"),
        kind = MediaKind.valueOf(o.getString("kind")),
        title = o.optString("title").ifEmpty { null },
    )

    private fun finishedToJson(f: FinishedDownload) = JSONObject()
        .put("jobId", f.jobId).put("title", f.title).put("kind", f.kind.name).put("outcome", f.outcome.name)
        .put("message", f.message).putOpt("details", f.details).put("suggestUpdate", f.suggestUpdate)

    private fun finishedFromJson(o: JSONObject) = FinishedDownload(
        jobId = o.getString("jobId"),
        title = o.getString("title"),
        kind = MediaKind.valueOf(o.getString("kind")),
        outcome = Outcome.valueOf(o.getString("outcome")),
        message = o.getString("message"),
        details = o.optString("details").ifEmpty { null },
        suggestUpdate = o.optBoolean("suggestUpdate"),
    )
}
