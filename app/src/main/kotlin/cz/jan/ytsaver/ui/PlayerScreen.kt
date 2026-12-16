package cz.jan.ytsaver.ui

import android.graphics.Bitmap
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.palette.graphics.Palette
import cz.jan.ytsaver.R
import cz.jan.ytsaver.formatMillis
import cz.jan.ytsaver.player.PlayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Spotify-like bar above the bottom navigation: cover, title, play/pause, thin progress line. */
@Composable
fun MiniPlayer(player: Player, state: PlayerState, onOpen: () -> Unit) {
    val artwork = rememberPlayerArtwork(state, maxPx = 128)
    val position by rememberPosition(player)
    val fraction = if (state.durationMs > 0) (position.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
    Surface(
        color = Spot.SurfaceHigh,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArt(artwork, state.isVideo, Modifier.size(40.dp), placeholderSize = 20.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.title.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (state.isVideo) "Video" else "Audio",
                        style = MaterialTheme.typography.bodySmall,
                        color = Spot.TextSecondary,
                    )
                }
                IconButton(onClick = { playPause(player) }) {
                    Icon(
                        painterResource(if (state.showPlay) R.drawable.ic_play else R.drawable.ic_pause),
                        contentDescription = if (state.showPlay) "Přehrát" else "Pozastavit",
                        tint = Spot.TextPrimary,
                    )
                }
            }
            Box(
                Modifier
                    .padding(horizontal = 8.dp)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Spot.Track),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(Spot.Green),
                )
            }
        }
    }
}

/** [onVideoShown] reports whether the video surface is on screen, so video is decoded only then. */
@Composable
fun PlayerScreen(player: Player, state: PlayerState, onVideoShown: (Boolean) -> Unit, onClose: () -> Unit) {
    val artwork = rememberPlayerArtwork(state, maxPx = 1024)
    val tint = rememberArtworkColor(artwork)
    val top by animateColorAsState(tint, tween(600), label = "gradient")

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(0f to top, 0.75f to Spot.Background)),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Filled.KeyboardArrowDown,
                        contentDescription = "Zavřít přehrávač",
                        tint = Spot.TextPrimary,
                        modifier = Modifier.size(32.dp),
                    )
                }
                Text(
                    "Přehrává se",
                    style = MaterialTheme.typography.labelLarge,
                    color = Spot.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                if (state.isVideo) {
                    VideoSurface(
                        onVideoShown,
                        player,
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(MaterialTheme.shapes.small),
                    )
                } else {
                    CoverArt(
                        artwork,
                        isVideo = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f),
                        shape = MaterialTheme.shapes.small,
                        placeholderSize = 120.dp,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                state.title.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                color = Spot.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (state.isVideo) "Video" else "Audio",
                style = MaterialTheme.typography.bodyMedium,
                color = Spot.TextSecondary,
            )
            Spacer(Modifier.height(16.dp))
            SeekBar(player, state.durationMs)
            Controls(player, state)
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** A dark colour from the cover for the background gradient; neutral grey without one. */
@Composable
private fun rememberArtworkColor(artwork: Bitmap?): Color {
    val color by produceState(Spot.SurfaceHigh, artwork) {
        value = artwork?.let { bmp ->
            withContext(Dispatchers.Default) {
                val palette = Palette.from(bmp).maximumColorCount(16).generate()
                val swatch = palette.darkVibrantSwatch ?: palette.dominantSwatch ?: palette.darkMutedSwatch
                swatch?.let { Color(it.rgb) }
            }
        } ?: Spot.SurfaceHigh
    }
    return color
}

@Composable
private fun SeekBar(player: Player, durationMs: Long) {
    val position by rememberPosition(player)
    var dragging by remember { mutableStateOf<Float?>(null) }
    // The seek target, shown until the position poll has caught up with it.
    var pendingSeek by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(pendingSeek) {
        if (pendingSeek != null) {
            delay(SEEK_SETTLE_MS)
            pendingSeek = null
        }
    }
    val max = durationMs.coerceAtLeast(1).toFloat()
    val shown = dragging ?: pendingSeek
    Slider(
        value = shown ?: position.toFloat().coerceIn(0f, max),
        onValueChange = { dragging = it },
        onValueChangeFinished = {
            dragging?.let {
                player.seekTo(it.toLong())
                pendingSeek = it
            }
            dragging = null
        },
        valueRange = 0f..max,
        enabled = durationMs > 0,
        colors = SliderDefaults.colors(
            thumbColor = Spot.TextPrimary,
            activeTrackColor = Spot.Green,
            inactiveTrackColor = Spot.Track,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatMillis(shown?.toLong() ?: position), style = MaterialTheme.typography.bodySmall, color = Spot.TextSecondary)
        Text(formatMillis(durationMs), style = MaterialTheme.typography.bodySmall, color = Spot.TextSecondary)
    }
}

@Composable
private fun Controls(player: Player, state: PlayerState) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { player.shuffleModeEnabled = !state.shuffle }) {
            Icon(
                painterResource(R.drawable.ic_shuffle),
                contentDescription = "Náhodně",
                tint = if (state.shuffle) Spot.Green else Spot.TextPrimary,
            )
        }
        IconButton(onClick = { player.seekToPrevious() }, modifier = Modifier.size(56.dp)) {
            Icon(
                painterResource(R.drawable.ic_skip_previous),
                contentDescription = "Předchozí",
                tint = Spot.TextPrimary,
                modifier = Modifier.size(40.dp),
            )
        }
        IconButton(
            onClick = { playPause(player) },
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(Spot.TextPrimary),
        ) {
            Icon(
                painterResource(if (state.showPlay) R.drawable.ic_play else R.drawable.ic_pause),
                contentDescription = if (state.showPlay) "Přehrát" else "Pozastavit",
                tint = Color.Black,
                modifier = Modifier.size(40.dp),
            )
        }
        IconButton(onClick = { player.seekToNext() }, enabled = state.hasNext, modifier = Modifier.size(56.dp)) {
            Icon(
                painterResource(R.drawable.ic_skip_next),
                contentDescription = "Další",
                tint = if (state.hasNext) Spot.TextPrimary else Spot.Track,
                modifier = Modifier.size(40.dp),
            )
        }
        IconButton(onClick = {
            player.repeatMode = when (state.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }) {
            Icon(
                painterResource(if (state.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat),
                contentDescription = "Opakovat",
                tint = if (state.repeatMode == Player.REPEAT_MODE_OFF) Spot.TextPrimary else Spot.Green,
            )
        }
    }
}

/** Matches the shown button: pauses while buffering too, prepares or restarts when needed. */
@OptIn(UnstableApi::class)
private fun playPause(player: Player) {
    Util.handlePlayPauseButtonAction(player, /* playIfSuppressed = */ false)
}

/** Long enough for [rememberPosition]'s 500 ms poll to report the new position. */
private const val SEEK_SETTLE_MS = 600L

/**
 * Renders video only while the activity is started; on ON_STOP the surface is detached and
 * the session player keeps playing the audio in [cz.jan.ytsaver.player.PlaybackService].
 * While composed it reports [onVideoShown] true, so the video track is decoded only here and
 * not behind the mini player.
 */
@OptIn(UnstableApi::class)
@Composable
private fun VideoSurface(onVideoShown: (Boolean) -> Unit, player: Player, modifier: Modifier) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(Unit) {
        onVideoShown(true)
        onDispose {
            // A recreated activity shows the surface again right away: no off/on blip.
            if (activity?.isChangingConfigurations != true) onVideoShown(false)
        }
    }
    val view = remember {
        PlayerView(context).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(android.graphics.Color.BLACK)
        }
    }
    DisposableEffect(player, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.player = player
                Lifecycle.Event.ON_STOP -> view.player = null
                else -> Unit
            }
        }
        // addObserver replays ON_START if the lifecycle is already started.
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view.player = null
        }
    }
    AndroidView(factory = { view }, modifier = modifier.background(Color.Black))
}
