package cz.jan.ytsaver.download

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class MediaKind { AUDIO, VIDEO }

data class DownloadJob(val id: String, val url: String, val kind: MediaKind)

data class ActiveDownload(
    val job: DownloadJob,
    val title: String?,
    /** 0..100, or negative while unknown. */
    val percent: Float,
    val etaSeconds: Long,
    val phase: String,
)

data class FinishedDownload(
    val title: String,
    val kind: MediaKind,
    val success: Boolean,
    val message: String,
)

data class DownloadState(
    val active: ActiveDownload? = null,
    val queued: List<DownloadJob> = emptyList(),
    val finished: List<FinishedDownload> = emptyList(),
    /** Incremented after every file saved to MediaStore; the library refreshes on change. */
    val savedCount: Int = 0,
)

/** In-memory download state for this process, shared by [DownloadService] and the UI. */
object Downloads {
    private const val MAX_FINISHED = 10

    private val _state = MutableStateFlow(DownloadState())
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    internal fun enqueued(job: DownloadJob) = _state.update { it.copy(queued = it.queued + job) }

    internal fun started(job: DownloadJob) = _state.update {
        it.copy(
            active = ActiveDownload(job, title = null, percent = -1f, etaSeconds = -1, phase = "Připravuji…"),
            queued = it.queued - job,
        )
    }

    internal fun progress(transform: (ActiveDownload) -> ActiveDownload) = _state.update { s ->
        s.copy(active = s.active?.let(transform))
    }

    internal fun finished(item: FinishedDownload) = _state.update {
        it.copy(
            active = null,
            finished = (listOf(item) + it.finished).take(MAX_FINISHED),
            savedCount = if (item.success) it.savedCount + 1 else it.savedCount,
        )
    }
}
