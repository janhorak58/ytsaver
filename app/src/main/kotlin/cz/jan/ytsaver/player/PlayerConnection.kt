package cz.jan.ytsaver.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.library.LibraryItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlayerState(
    val mediaId: String? = null,
    val title: String? = null,
    val isVideo: Boolean = false,
    val isPlaying: Boolean = false,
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

    /** Video decoding is switched off while the app is in the background; audio keeps playing. */
    private var videoEnabled = true

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish(player)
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

    fun setVideoEnabled(enabled: Boolean) {
        videoEnabled = enabled
        _controller.value?.let(::applyVideoEnabled)
    }

    /** Plays [items] starting at [index]; the whole list becomes the queue. */
    fun play(items: List<LibraryItem>, index: Int) {
        val c = _controller.value ?: return
        c.setMediaItems(items.map(::toMediaItem), index, C.TIME_UNSET)
        c.prepare()
        c.play()
    }

    /** Plays the whole list from the top, or from a random item with shuffle on. */
    fun playAll(items: List<LibraryItem>, shuffle: Boolean) {
        val c = _controller.value ?: return
        if (items.isEmpty()) return
        c.shuffleModeEnabled = shuffle
        play(items, if (shuffle) items.indices.random() else 0)
    }

    fun setShuffle(enabled: Boolean) {
        _controller.value?.shuffleModeEnabled = enabled
    }

    private fun applyVideoEnabled(c: MediaController) {
        val params = c.trackSelectionParameters
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) == !videoEnabled) return
        c.trackSelectionParameters = params.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !videoEnabled)
            .build()
    }

    private fun publish(p: Player) {
        val item = p.currentMediaItem
        _state.value = PlayerState(
            mediaId = item?.mediaId,
            title = (p.mediaMetadata.title ?: item?.mediaMetadata?.title)?.toString(),
            isVideo = item?.mediaMetadata?.mediaType == MediaMetadata.MEDIA_TYPE_VIDEO,
            isPlaying = p.isPlaying,
            hasNext = p.hasNextMediaItem(),
            hasPrevious = p.hasPreviousMediaItem(),
            shuffle = p.shuffleModeEnabled,
            repeatMode = p.repeatMode,
            durationMs = p.duration.takeIf { it != C.TIME_UNSET } ?: 0,
            artworkUri = item?.mediaMetadata?.artworkUri ?: p.mediaMetadata.artworkUri,
            artworkData = p.mediaMetadata.artworkData,
        )
    }

    private fun toMediaItem(item: LibraryItem): MediaItem = MediaItem.Builder()
        .setMediaId(item.uri.toString())
        .setUri(item.uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(item.title)
                // Shown by the media notification and lock screen (Media3 loads file:// URIs).
                .setArtworkUri(item.thumb?.let(Uri::fromFile))
                .setMediaType(
                    if (item.kind == MediaKind.VIDEO) MediaMetadata.MEDIA_TYPE_VIDEO
                    else MediaMetadata.MEDIA_TYPE_MUSIC,
                )
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .build(),
        )
        .build()
}
