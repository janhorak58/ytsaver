package cz.jan.ytsaver.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.Log
import android.util.LruCache
import cz.jan.ytsaver.download.MediaKind
import java.io.File

/**
 * Cover images for library items: the embedded artwork (yt-dlp --embed-thumbnail) or, for
 * videos, a frame. Stored as small JPEGs in the cache so they can be shown in lists and handed
 * to Media3 as a file:// artworkUri (notification, lock screen) without re-reading the media.
 */
object Thumbnails {
    private const val TAG = "Thumbnails"
    private const val SIZE_PX = 512
    private const val VIDEO_FRAME_US = 5_000_000L

    private val bitmaps = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private fun dir(context: Context) = File(context.cacheDir, "thumbs").apply { mkdirs() }

    private fun base(item: LibraryItem) = "${item.kind.name.lowercase()}_${item.id}_${item.dateModified}"

    /** The cached thumbnail, without generating one. */
    fun cached(context: Context, item: LibraryItem): File? =
        File(dir(context), base(item) + ".jpg").takeIf { it.isFile }

    /** Returns the cached thumbnail, extracting it first if needed; null if the file has none. */
    fun ensure(context: Context, item: LibraryItem): File? {
        val file = File(dir(context), base(item) + ".jpg")
        if (file.isFile) return file
        val none = File(dir(context), base(item) + ".none")
        if (none.isFile) return null
        val bitmap = try {
            extract(context, item)
        } catch (e: Exception) {
            Log.w(TAG, "no thumbnail for ${item.uri}", e)
            null
        }
        if (bitmap == null) {
            none.createNewFile()
            return null
        }
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bitmap.recycle()
        tmp.renameTo(file)
        return file
    }

    private fun extract(context: Context, item: LibraryItem): Bitmap? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, item.uri)
            retriever.embeddedPicture?.let { return decodeScaled(it) }
            if (item.kind == MediaKind.VIDEO) {
                return retriever.getScaledFrameAtTime(
                    VIDEO_FRAME_US.coerceAtMost(item.durationMs * 1000 / 2),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    SIZE_PX, SIZE_PX,
                )
            }
            return null
        } finally {
            retriever.release()
        }
    }

    private fun decodeScaled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds, SIZE_PX) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    /** Decodes [file] to at most about [maxPx] on its longer side, memoised in memory. */
    fun load(file: File, maxPx: Int): Bitmap? {
        val key = "${file.path}@$maxPx"
        bitmaps.get(key)?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds, maxPx) }
        return BitmapFactory.decodeFile(file.path, opts)?.also { bitmaps.put(key, it) }
    }

    private fun sampleSize(bounds: BitmapFactory.Options, maxPx: Int): Int {
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxPx) sample *= 2
        return sample
    }
}
