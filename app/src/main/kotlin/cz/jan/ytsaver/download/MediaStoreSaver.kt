package cz.jan.ytsaver.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/** Copies a finished download into the shared Music/YouTube or Movies/YouTube collection. */
object MediaStoreSaver {
    const val SUBDIR = "YouTube"

    fun relativePath(kind: MediaKind): String = when (kind) {
        MediaKind.AUDIO -> "${Environment.DIRECTORY_MUSIC}/$SUBDIR/"
        MediaKind.VIDEO -> "${Environment.DIRECTORY_MOVIES}/$SUBDIR/"
    }

    fun collection(kind: MediaKind): Uri = when (kind) {
        MediaKind.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        MediaKind.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }

    fun save(context: Context, file: File, kind: MediaKind, title: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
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

    /** MediaStore rejects e.g. video/webm in the Audio collection, so map by target kind. */
    private fun mimeType(ext: String, kind: MediaKind): String = when (kind) {
        MediaKind.AUDIO -> when (ext.lowercase()) {
            "mp3" -> "audio/mpeg"
            "webm" -> "audio/webm"
            "opus", "ogg" -> "audio/ogg"
            else -> "audio/mp4"
        }
        MediaKind.VIDEO -> when (ext.lowercase()) {
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            else -> "video/mp4"
        }
    }
}
