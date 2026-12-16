package cz.jan.ytsaver.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import cz.jan.ytsaver.R
import cz.jan.ytsaver.library.Thumbnails
import cz.jan.ytsaver.player.PlayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Bold screen heading with Spotify-like spacing. */
@Composable
fun ScreenTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineMedium,
        color = Spot.TextPrimary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 16.dp),
    )
}

/** Spotify-style pill toggle: green when selected, #282828 otherwise. */
@Composable
fun PillChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        shape = CircleShape,
        border = null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Spot.SurfaceHigh,
            labelColor = Spot.TextPrimary,
            selectedContainerColor = Spot.Green,
            selectedLabelColor = Color.Black,
        ),
    )
}

/** Loads a cached cover file off the main thread. */
@Composable
fun rememberThumb(file: File?, maxPx: Int): Bitmap? {
    val bitmap by produceState<Bitmap?>(null, file, maxPx) {
        value = file?.let { withContext(Dispatchers.IO) { Thumbnails.load(it, maxPx) } }
    }
    return bitmap
}

/** Cover of the current player item: the cached thumbnail, else the art embedded in the file. */
@Composable
fun rememberPlayerArtwork(state: PlayerState, maxPx: Int): Bitmap? {
    val file = state.artworkUri?.takeIf { it.scheme == "file" }?.path?.let(::File)
    val fromFile = rememberThumb(file, maxPx)
    val data = state.artworkData
    val fromData by produceState<Bitmap?>(null, data) {
        value = data?.let { withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(it, 0, it.size) } }
    }
    return fromFile ?: fromData
}

/** Square cover with a music-note / film placeholder on #282828. */
@Composable
fun CoverArt(
    bitmap: Bitmap?,
    isVideo: Boolean,
    modifier: Modifier,
    shape: Shape = MaterialTheme.shapes.extraSmall,
    placeholderSize: Dp = 24.dp,
) {
    Box(
        modifier
            .clip(shape)
            .background(Spot.SurfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            val image = remember(bitmap) { bitmap.asImageBitmap() }
            Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(
                painterResource(if (isVideo) R.drawable.ic_movie else R.drawable.ic_music),
                contentDescription = null,
                tint = Spot.TextSecondary,
                modifier = Modifier.size(placeholderSize),
            )
        }
    }
}

/** Current playback position, polled while composed. */
@Composable
fun rememberPosition(player: Player, intervalMs: Long = 500): State<Long> {
    val position = remember(player) { mutableLongStateOf(player.currentPosition) }
    LaunchedEffect(player) {
        while (true) {
            position.longValue = player.currentPosition
            delay(intervalMs)
        }
    }
    return position
}
