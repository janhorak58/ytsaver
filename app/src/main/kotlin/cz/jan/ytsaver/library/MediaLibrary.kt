package cz.jan.ytsaver.library

import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.download.MediaStoreSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class LibraryItem(
    val id: Long,
    val uri: Uri,
    val title: String,
    val durationMs: Long,
    val kind: MediaKind,
    val dateModified: Long,
    /** Cached JPEG cover (embedded artwork or a video frame), once generated. */
    val thumb: File? = null,
)

/** Lists the files this app saved into Music/YouTube and Movies/YouTube, newest first. */
object MediaLibrary {
    private const val TAG = "MediaLibrary"
    private const val CHANGE_DEBOUNCE_MS = 500L

    /** One cover extraction at a time, even when refreshes overlap. */
    private val thumbnailDispatcher = Dispatchers.IO.limitedParallelism(1)

    /**
     * Lists both collections and [publish]es them right away, then extracts missing covers one
     * by one and publishes again after each new cover. [publish] runs on the caller's dispatcher.
     * Cancelling stops the cover pass between files.
     */
    suspend fun load(context: Context, publish: (audio: List<LibraryItem>, video: List<LibraryItem>) -> Unit) {
        var (audio, video) = withContext(Dispatchers.IO) {
            try {
                query(context, MediaKind.AUDIO) to query(context, MediaKind.VIDEO)
            } catch (e: Exception) {
                Log.w(TAG, "cannot list the library", e)
                null
            }
        } ?: return
        publish(audio, video)
        for (item in audio + video) {
            if (item.thumb != null) continue
            // withContext checks for cancellation before and after each file.
            val thumb = withContext(thumbnailDispatcher) { Thumbnails.ensure(context, item) } ?: continue
            val withThumb = { list: List<LibraryItem> -> list.map { if (it.id == item.id) it.copy(thumb = thumb) else it } }
            if (item.kind == MediaKind.AUDIO) audio = withThumb(audio) else video = withThumb(video)
            publish(audio, video)
        }
    }

    /**
     * Calls [onChange] on the main thread once audio or video files changed in MediaStore (added,
     * deleted or renamed by another app), debounced. Close the result to stop observing.
     */
    fun observe(context: Context, onChange: () -> Unit): AutoCloseable {
        val handler = Handler(Looper.getMainLooper())
        val notify = Runnable { onChange() }
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.removeCallbacks(notify)
                handler.postDelayed(notify, CHANGE_DEBOUNCE_MS)
            }
        }
        val resolver = context.contentResolver
        for (kind in MediaKind.entries) {
            resolver.registerContentObserver(MediaStoreSaver.collection(kind), true, observer)
        }
        return AutoCloseable {
            resolver.unregisterContentObserver(observer)
            handler.removeCallbacks(notify)
        }
    }

    fun query(context: Context, kind: MediaKind): List<LibraryItem> {
        val collection = MediaStoreSaver.collection(kind)
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.TITLE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        val args = arrayOf(MediaStoreSaver.relativePath(kind))
        val order = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
        val items = ArrayList<LibraryItem>()
        context.contentResolver.query(collection, projection, selection, args, order)?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val titleCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.TITLE)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val durationCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
            val modifiedCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val title = c.getString(titleCol)?.takeIf { it.isNotBlank() }
                    ?: c.getString(nameCol)?.substringBeforeLast('.')
                    ?: continue
                val item = LibraryItem(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    title = title,
                    durationMs = c.getLong(durationCol),
                    kind = kind,
                    dateModified = c.getLong(modifiedCol),
                )
                items += item.copy(thumb = Thumbnails.cached(context, item))
            }
        }
        return items
    }
}
