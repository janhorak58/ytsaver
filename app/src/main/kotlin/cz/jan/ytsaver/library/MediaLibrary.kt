package cz.jan.ytsaver.library

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.download.MediaStoreSaver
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
