package cz.jan.ytsaver.player

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.library.MediaLibrary

/** A saved queue rebuilt from the current library, ready to hand to the player. */
@OptIn(UnstableApi::class)
class RestoredQueue(
    val items: MediaItemsWithStartPosition,
    val shuffle: Boolean,
    @Player.RepeatMode val repeatMode: Int,
)

/**
 * Persists the playback queue (content URIs), the current item, position and modes, so a
 * killed process can resume where it stopped: from the app, a headset or the notification.
 */
@OptIn(UnstableApi::class)
class QueueStore(context: Context) {
    private val prefs = context.getSharedPreferences("playback_queue", Context.MODE_PRIVATE)

    fun hasQueue(): Boolean = !prefs.getString(KEY_URIS, null).isNullOrEmpty()

    /** Saves the player's state; the URI list only when [includeQueue], as it rarely changes. */
    fun save(player: Player, includeQueue: Boolean) {
        prefs.edit {
            if (includeQueue) {
                putString(
                    KEY_URIS,
                    (0 until player.mediaItemCount).joinToString("\n") { player.getMediaItemAt(it).mediaId },
                )
            }
            putInt(KEY_INDEX, player.currentMediaItemIndex)
            putLong(KEY_POSITION, player.currentPosition.coerceAtLeast(0))
            putBoolean(KEY_SHUFFLE, player.shuffleModeEnabled)
            putInt(KEY_REPEAT, player.repeatMode)
        }
    }

    /**
     * The saved queue, keeping only files that are still in the library (and with current titles
     * and covers). If the saved current item is gone, playback starts at the next surviving one.
     * Null when nothing playable is saved.
     */
    @WorkerThread
    fun load(context: Context): RestoredQueue? {
        val uris = prefs.getString(KEY_URIS, null)?.takeIf { it.isNotEmpty() }?.split('\n') ?: return null
        val savedIndex = prefs.getInt(KEY_INDEX, 0)
        val library = try {
            MediaKind.entries.flatMap { MediaLibrary.query(context, it) }.associateBy { it.uri.toString() }
        } catch (e: Exception) {
            Log.w(TAG, "cannot read the library", e)
            return null
        }
        val items = uris.mapIndexedNotNull { i, uri -> library[uri]?.let { i to it } }
        if (items.isEmpty()) return null
        val start = items.indexOfFirst { (i, _) -> i >= savedIndex }.takeIf { it >= 0 } ?: 0
        val position = if (items[start].first == savedIndex) prefs.getLong(KEY_POSITION, 0) else 0
        return RestoredQueue(
            items = MediaItemsWithStartPosition(items.map { it.second.toMediaItem() }, start, position),
            shuffle = prefs.getBoolean(KEY_SHUFFLE, false),
            repeatMode = prefs.getInt(KEY_REPEAT, Player.REPEAT_MODE_OFF),
        )
    }

    private companion object {
        const val TAG = "QueueStore"
        const val KEY_URIS = "uris"
        const val KEY_INDEX = "index"
        const val KEY_POSITION = "position"
        const val KEY_SHUFFLE = "shuffle"
        const val KEY_REPEAT = "repeat"
    }
}
