package cz.jan.ytsaver.download

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.IOException

/** Copies a finished download into the shared Music/YouTube or Movies/YouTube collection. */
object MediaStoreSaver {
    private const val TAG = "MediaStoreSaver"
    const val SUBDIR = "YouTube"
    /** Room for " (12)" from MediaStore's duplicate renaming and the extension within 255 bytes. */
    private const val MAX_NAME_BYTES = 120
    private val ILLEGAL_CHARS = Regex("""[\\/:*?"<>|\p{Cntrl}]+""")

    fun relativePath(kind: MediaKind): String = when (kind) {
        MediaKind.AUDIO -> "${Environment.DIRECTORY_MUSIC}/$SUBDIR/"
        MediaKind.VIDEO -> "${Environment.DIRECTORY_MOVIES}/$SUBDIR/"
    }

    fun collection(kind: MediaKind): Uri = when (kind) {
        MediaKind.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        MediaKind.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }

    /**
     * A file name from a video title: characters that file systems reject replaced, cut on a
     * code point boundary to at most 120 UTF-8 bytes, plus ".[ext]".
     */
    fun displayName(title: String, ext: String): String {
        val clean = title.replace(ILLEGAL_CHARS, " ").replace(Regex("""\s+"""), " ").trim().trim('.', ' ')
        val sb = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < clean.length) {
            val cp = clean.codePointAt(i)
            val size = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (bytes + size > MAX_NAME_BYTES) break
            sb.appendCodePoint(cp)
            bytes += size
            i += Character.charCount(cp)
        }
        val base = sb.toString().trim().trimEnd('.').ifEmpty { "YouTube" }
        return "$base.$ext"
    }

    fun save(context: Context, file: File, kind: MediaKind, title: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName(title, file.extension))
            put(MediaStore.MediaColumns.TITLE, title)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType(file.extension, kind))
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath(kind))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection(kind), values)
            ?: throw IOException("MediaStore odmítl vytvořit soubor")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("Nelze zapisovat do $uri")
            out.use { o -> file.inputStream().use { it.copyTo(o) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /**
     * Deletes half-written rows (IS_PENDING=1) left in our folders when the process died during
     * [save]. Must not run while a save is in progress.
     */
    fun deleteOrphanedPending(context: Context) {
        val resolver = context.contentResolver
        for (kind in MediaKind.entries) {
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=?"
            val args = arrayOf(relativePath(kind))
            val (uri, cursor) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val query = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                }
                collection(kind) to resolver.query(collection(kind), arrayOf(MediaStore.MediaColumns._ID), query, null)
            } else {
                @Suppress("DEPRECATION")
                val pendingUri = MediaStore.setIncludePending(collection(kind))
                pendingUri to resolver.query(
                    pendingUri, arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.IS_PENDING}=1 AND $selection", args, null,
                )
            }
            val ids = cursor?.use { c -> List(c.count) { c.moveToPosition(it); c.getLong(0) } }.orEmpty()
            for (id in ids) {
                try {
                    resolver.delete(ContentUris.withAppendedId(uri, id), null, null)
                } catch (e: SecurityException) {
                    // A pending row of another app in the same folder; not ours to delete.
                    Log.w(TAG, "cannot delete pending row $id", e)
                }
            }
            if (ids.isNotEmpty()) Log.i(TAG, "deleted ${ids.size} orphaned pending ${kind.name.lowercase()} rows")
        }
    }

    /** MediaStore rejects e.g. video/webm in the Audio collection, so map by target kind. */
    private fun mimeType(ext: String, kind: MediaKind): String = when (kind) {
        MediaKind.AUDIO -> when (ext.lowercase()) {
            "mp3" -> "audio/mpeg"
            "webm" -> "audio/webm"
            "opus", "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "aac" -> "audio/aac"
            else -> "audio/mp4"
        }
        MediaKind.VIDEO -> when (ext.lowercase()) {
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            else -> "video/mp4"
        }
    }
}
