package cz.jan.ytsaver.player

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.library.LibraryItem

/** The queue entry for a library item; its media id is the content URI, which the saved queue stores. */
fun LibraryItem.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(uri.toString())
    .setUri(uri)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            // Shown by the media notification and lock screen (Media3 loads file:// URIs).
            .setArtworkUri(thumb?.let(Uri::fromFile))
            .setMediaType(
                if (kind == MediaKind.VIDEO) MediaMetadata.MEDIA_TYPE_VIDEO
                else MediaMetadata.MEDIA_TYPE_MUSIC,
            )
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build(),
    )
    .build()

/** Errors that retrying the same file cannot fix: it was deleted, access was revoked or it is corrupt. */
fun isUnplayableFile(errorCode: Int): Boolean = when (errorCode) {
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    in PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED..PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    -> true
    else -> false
}
