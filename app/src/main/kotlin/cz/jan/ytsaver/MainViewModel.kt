package cz.jan.ytsaver

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.SavedStateHandleSaveableApi
import androidx.lifecycle.viewmodel.compose.saveable
import android.widget.Toast
import cz.jan.ytsaver.download.DownloadService
import cz.jan.ytsaver.download.DownloadState
import cz.jan.ytsaver.download.Downloads
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.download.YtDlpStatus
import cz.jan.ytsaver.download.YtDlpUpdater
import cz.jan.ytsaver.library.LibraryItem
import cz.jan.ytsaver.library.MediaLibrary
import cz.jan.ytsaver.player.PlayerConnection
import cz.jan.ytsaver.search.DownloadTarget
import cz.jan.ytsaver.search.SearchResult
import cz.jan.ytsaver.search.YouTubeSearch
import cz.jan.ytsaver.update.AppUpdateStatus
import cz.jan.ytsaver.update.AppUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

// UI state that must survive process death lives in the SavedStateHandle.
@OptIn(SavedStateHandleSaveableApi::class)
class MainViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    var tab by handle.saveable { mutableIntStateOf(TAB_LIBRARY) }

    /** The full-screen player is shown over the tabs. */
    var showPlayer by handle.saveable { mutableStateOf(false) }

    var url by handle.saveable { mutableStateOf("") }
    var inputError by mutableStateOf<String?>(null)
        private set

    val downloads: StateFlow<DownloadState> = Downloads.state

    /** yt-dlp version and the result of the last (automatic or manual) update. */
    val ytDlp: StateFlow<YtDlpStatus> = YtDlpUpdater.state

    /** The app's own update from GitHub Releases. */
    val appUpdate: StateFlow<AppUpdateStatus> = AppUpdater.state
    val appVersion: String = AppUpdater.installedVersionName(app)

    var audio by mutableStateOf<List<LibraryItem>>(emptyList())
        private set
    var video by mutableStateOf<List<LibraryItem>>(emptyList())
        private set
    var refreshing by mutableStateOf(false)
        private set
    private var refreshJob: Job? = null
    /** Reloads the library when files change outside the app. */
    private val libraryObserver = MediaLibrary.observe(app) { refreshLibrary() }

    var searchMode by handle.saveable { mutableIntStateOf(SEARCH_NATIVE) }
    var query by handle.saveable { mutableStateOf("") }
    var searching by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set
    var results by mutableStateOf<List<SearchResult>>(emptyList())
        private set
    /** The query whose [results] are shown; null before the first search. */
    var searchedQuery by mutableStateOf<String?>(null)
        private set
    private var searchJob: Job? = null

    val player = PlayerConnection(app).also { it.connect() }

    init {
        // Initial load, then again after every saved download.
        viewModelScope.launch {
            Downloads.state.distinctUntilChangedBy { it.savedCount }.collect { refreshLibrary() }
        }
    }

    fun onSharedText(text: String) {
        url = extractUrl(text) ?: text.trim()
        inputError = null
        tab = TAB_DOWNLOAD
        showPlayer = false // otherwise the shared link lands behind the full player
    }

    fun download(kind: MediaKind) {
        val link = extractUrl(url)
        if (link == null) {
            inputError = "Vlož odkaz začínající http:// nebo https://"
            return
        }
        // Not a single video, or already queued: the reason shows under the link field.
        inputError = DownloadService.enqueue(getApplication(), link, kind)
    }

    fun enqueue(target: DownloadTarget, kind: MediaKind) {
        DownloadService.enqueue(getApplication(), target.url, kind, target.title)?.let { reason ->
            Toast.makeText(getApplication(), reason, Toast.LENGTH_SHORT).show()
        }
    }

    /** Cancels a queued or running download. */
    fun cancelDownload(jobId: String) = DownloadService.cancel(getApplication(), jobId)

    fun clearFinishedDownloads() = Downloads.clearFinished()

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        searchJob?.cancel()
        searching = true
        searchError = null
        searchJob = viewModelScope.launch {
            val app = getApplication<Application>()
            try {
                // Cancelling interrupts the blocked thread; youtubedl-android then destroys
                // the yt-dlp process instead of letting it run to completion.
                results = runInterruptible(Dispatchers.IO) { YouTubeSearch.search(app, q) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                results = emptyList()
                searchError = "Hledání selhalo: ${DownloadService.errorMessage(e)}"
            }
            searchedQuery = q
            searching = false
        }
    }

    fun cancelSearch() {
        searchJob?.cancel()
        searchJob = null
        searching = false
    }

    fun updateYtDlp() {
        if (!ytDlp.value.updating) YtDlpUpdater.updateAsync(getApplication())
    }

    fun checkAppUpdate() = AppUpdater.checkAsync(getApplication())

    fun installAppUpdate() = AppUpdater.installAsync(getApplication())

    /** Reloads the library, showing covers as they are extracted; [showIndicator] for pull-to-refresh. */
    fun refreshLibrary(showIndicator: Boolean = false) {
        refreshing = showIndicator
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            MediaLibrary.load(getApplication<Application>()) { a, v ->
                audio = a
                video = v
                refreshing = false
            }
            refreshing = false // also when listing failed
        }
    }

    override fun onCleared() {
        libraryObserver.close()
        player.release()
    }

    companion object {
        const val TAB_LIBRARY = 0
        const val TAB_SEARCH = 1
        const val TAB_DOWNLOAD = 2
        const val TAB_SETTINGS = 3
        const val SEARCH_NATIVE = 0
        const val SEARCH_BROWSER = 1
        private val URL = Regex("""https?://\S+""")

        fun extractUrl(text: String): String? = URL.find(text)?.value
    }
}
