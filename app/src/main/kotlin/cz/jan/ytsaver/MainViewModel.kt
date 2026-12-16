package cz.jan.ytsaver

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.youtubedl_android.YoutubeDL
import cz.jan.ytsaver.download.DownloadService
import cz.jan.ytsaver.download.DownloadState
import cz.jan.ytsaver.download.Downloads
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.library.LibraryItem
import cz.jan.ytsaver.library.MediaLibrary
import cz.jan.ytsaver.library.Thumbnails
import cz.jan.ytsaver.player.PlayerConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {
    var tab by mutableIntStateOf(TAB_LIBRARY)

    var url by mutableStateOf("")
    var inputError by mutableStateOf<String?>(null)
        private set

    val downloads: StateFlow<DownloadState> = Downloads.state

    var ytDlpVersion by mutableStateOf<String?>(null)
        private set
    var updating by mutableStateOf(false)
        private set
    var updateMessage by mutableStateOf<String?>(null)
        private set

    var audio by mutableStateOf<List<LibraryItem>>(emptyList())
        private set
    var video by mutableStateOf<List<LibraryItem>>(emptyList())
        private set
    var refreshing by mutableStateOf(false)
        private set
    private var refreshJob: Job? = null

    val player = PlayerConnection(app).also { it.connect() }

    init {
        viewModelScope.launch {
            ytDlpVersion = withContext(Dispatchers.IO) { YoutubeDL.getInstance().version(app) }
        }
        // Initial load, then again after every saved download.
        viewModelScope.launch {
            Downloads.state.distinctUntilChangedBy { it.savedCount }.collect { refreshLibrary() }
        }
    }

    fun onSharedText(text: String) {
        url = extractUrl(text) ?: text.trim()
        inputError = null
        tab = TAB_DOWNLOAD
    }

    fun download(kind: MediaKind) {
        val link = extractUrl(url)
        if (link == null) {
            inputError = "Vlož odkaz začínající http:// nebo https://"
            return
        }
        inputError = null
        DownloadService.enqueue(getApplication(), link, kind)
    }

    fun updateYtDlp() {
        if (updating) return
        updating = true
        updateMessage = null
        viewModelScope.launch {
            val app = getApplication<Application>()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    YtSaverApp.ensureYtDlp(app)
                    YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
                }
            }
            val version = withContext(Dispatchers.IO) { YoutubeDL.getInstance().version(app) }
            ytDlpVersion = version
            updateMessage = result.fold(
                onSuccess = { status ->
                    if (status == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE) "yt-dlp je aktuální ($version)"
                    else "yt-dlp aktualizováno na $version"
                },
                onFailure = { "Aktualizace selhala: ${it.message ?: it.javaClass.simpleName}" },
            )
            updating = false
        }
    }

    fun refreshLibrary() {
        refreshing = true
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val (a, v) = withContext(Dispatchers.IO) {
                MediaLibrary.query(app, MediaKind.AUDIO) to MediaLibrary.query(app, MediaKind.VIDEO)
            }
            audio = a
            video = v
            refreshing = false
            // Then extract covers that are not cached yet (new downloads) and show them.
            if ((a + v).any { it.thumb == null }) {
                val withThumbs = withContext(Dispatchers.IO) {
                    a.map { it.copy(thumb = Thumbnails.ensure(app, it)) } to
                        v.map { it.copy(thumb = Thumbnails.ensure(app, it)) }
                }
                audio = withThumbs.first
                video = withThumbs.second
            }
        }
    }

    override fun onCleared() {
        player.release()
    }

    companion object {
        const val TAB_LIBRARY = 0
        const val TAB_DOWNLOAD = 1
        const val TAB_SETTINGS = 2
        private val URL = Regex("""https?://\S+""")

        fun extractUrl(text: String): String? = URL.find(text)?.value
    }
}
