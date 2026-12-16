package cz.jan.ytsaver.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import cz.jan.ytsaver.library.LibraryItem
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlayerState(
    val mediaId: String? = null,
    val title: String? = null,
    val isVideo: Boolean = false,
    /**
     * Show ▶ rather than ⏸: paused, stopped or ended. While buffering or during a brief audio
     * focus loss playback is still on, so ⏸ stays and pausing works.
     */
    val showPlay: Boolean = true,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val shuffle: Boolean = false,
    @Player.RepeatMode val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val durationMs: Long = 0,
    /** Cached cover file (file:// URI) set when the item was queued. */
    val artworkUri: Uri? = null,
    /** Cover the player extracted from the file itself (embedded M4A thumbnail), if any. */
    val artworkData: ByteArray? = null,
)

/** UI-side MediaController connection to [PlaybackService]. */
class PlayerConnection(context: Context) {
    private val appContext = context.applicationContext
    private var future: ListenableFuture<MediaController>? = null

    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller.asStateFlow()

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Playback errors as Czech messages for a snackbar. */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    /**
     * Video is decoded only while the activity is started and the full player shows it; otherwise
     * the video track is off and a video plays as audio.
     */
    private var activityStarted = false
    private var videoShown = false

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish(player)

        override fun onPlayerError(error: PlaybackException) {
            val title = _controller.value?.currentMediaItem?.mediaMetadata?.title
            _errors.tryEmit(
                when {
                    // PlaybackService has already skipped to the next item.
                    !isUnplayableFile(error.errorCode) -> "Přehrávání selhalo (${error.errorCodeName})"
                    title != null -> "„$title“ nejde přehrát (soubor chybí nebo je poškozený), přeskočeno"
                    else -> "Soubor nejde přehrát (chybí nebo je poškozený), přeskočeno"
                },
            )
        }
    }

    fun connect() {
        if (future != null) return
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val f = MediaController.Builder(appContext, token).buildAsync()
        future = f
        f.addListener({
            if (future !== f) return@addListener // released before it connected
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            c.addListener(listener)
            applyVideoEnabled(c)
            _controller.value = c
            publish(c)
        }, ContextCompat.getMainExecutor(appContext))
    }

    fun release() {
        future?.let { MediaController.releaseFuture(it) }
        future = null
        _controller.value = null
        _state.value = PlayerState()
    }

    /** Called by the activity: video may be decoded only between onStart and onStop. */
    fun setVideoEnabled(enabled: Boolean) {
        activityStarted = enabled
        _controller.value?.let(::applyVideoEnabled)
    }

    /** Called by the full player while its video surface is on screen. */
    fun setVideoShown(shown: Boolean) {
        videoShown = shown
        _controller.value?.let(::applyVideoEnabled)
    }

    /**
     * Plays [items] starting at [index]; the whole list becomes the queue. False when the
     * controller is not connected yet, so nothing was started.
     */
    fun play(items: List<LibraryItem>, index: Int): Boolean {
        val c = _controller.value ?: return false
        if (index !in items.indices) return false
        c.setMediaItems(items.map { it.toMediaItem() }, index, C.TIME_UNSET)
        c.prepare()
        c.play()
        return true
    }

    /** Plays the whole list from the top, or from a random item with shuffle on. */
    fun playAll(items: List<LibraryItem>, shuffle: Boolean): Boolean {
        val c = _controller.value ?: return false
        if (items.isEmpty()) return false
        c.shuffleModeEnabled = shuffle
        return play(items, if (shuffle) items.indices.random() else 0)
    }

    fun setShuffle(enabled: Boolean) {
        _controller.value?.shuffleModeEnabled = enabled
    }

    private fun applyVideoEnabled(c: MediaController) {
        val enabled = activityStarted && videoShown
        val params = c.trackSelectionParameters
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) == !enabled) return
        c.trackSelectionParameters = params.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled)
            .build()
    }

    @OptIn(UnstableApi::class)
    private fun publish(p: Player) {
        val item = p.currentMediaItem
        _state.value = PlayerState(
            mediaId = item?.mediaId,
            title = (p.mediaMetadata.title ?: item?.mediaMetadata?.title)?.toString(),
            isVideo = item?.mediaMetadata?.mediaType == MediaMetadata.MEDIA_TYPE_VIDEO,
            showPlay = Util.shouldShowPlayButton(p, /* playIfSuppressed = */ false),
            hasNext = p.hasNextMediaItem(),
            hasPrevious = p.hasPreviousMediaItem(),
            shuffle = p.shuffleModeEnabled,
            repeatMode = p.repeatMode,
            durationMs = p.duration.takeIf { it != C.TIME_UNSET } ?: 0,
            artworkUri = item?.mediaMetadata?.artworkUri ?: p.mediaMetadata.artworkUri,
            artworkData = p.mediaMetadata.artworkData,
        )
    }
}
