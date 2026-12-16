package cz.jan.ytsaver.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import cz.jan.ytsaver.MainViewModel
import cz.jan.ytsaver.R
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.formatMillis
import cz.jan.ytsaver.library.LibraryItem
import cz.jan.ytsaver.library.MediaAccess
import cz.jan.ytsaver.player.PlayerState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    vm: MainViewModel,
    playerState: PlayerState,
    onPlay: (items: List<LibraryItem>, index: Int) -> Unit,
    onPlayAll: (items: List<LibraryItem>) -> Unit,
) {
    // Saveable, and AppScreen keeps each tab's saveable state, so the filter and both scroll
    // positions survive tab switches and the full player.
    var filter by rememberSaveable { mutableStateOf(MediaKind.AUDIO) }
    val audioList = rememberLazyListState()
    val videoList = rememberLazyListState()
    val items = if (filter == MediaKind.AUDIO) vm.audio else vm.video

    val context = LocalContext.current
    var partialVideo by remember { mutableStateOf(MediaAccess.isPartialVideo(context)) }
    // Files can change while the app is away (deleted in a file manager, access changed in settings).
    LifecycleResumeEffect(Unit) {
        vm.refreshLibrary()
        partialVideo = MediaAccess.isPartialVideo(context)
        onPauseOrDispose { }
    }
    val pickVideos = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        partialVideo = MediaAccess.isPartialVideo(context)
        vm.refreshLibrary()
    }

    PullToRefreshBox(
        isRefreshing = vm.refreshing,
        onRefresh = { vm.refreshLibrary(showIndicator = true) },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), state = if (filter == MediaKind.AUDIO) audioList else videoList) {
            item { ScreenTitle("Knihovna") }
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillChip("Audio", filter == MediaKind.AUDIO) { filter = MediaKind.AUDIO }
                    PillChip("Video", filter == MediaKind.VIDEO) { filter = MediaKind.VIDEO }
                }
            }
            if (filter == MediaKind.VIDEO && partialVideo) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Aplikace vidí jen vybraná videa.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Spot.TextSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { pickVideos.launch(MediaAccess.videoPermissions()) },
                            colors = ButtonDefaults.textButtonColors(contentColor = Spot.Green),
                        ) {
                            Text("Vybrat další videa")
                        }
                    }
                }
            }
            item {
                PlayHeader(
                    count = items.size,
                    shuffle = playerState.shuffle,
                    onShuffle = { vm.player.setShuffle(!playerState.shuffle) },
                    onPlay = { onPlayAll(items) },
                    enabled = items.isNotEmpty(),
                )
            }
            if (items.isEmpty()) {
                item {
                    Text(
                        if (filter == MediaKind.AUDIO) "Zatím tu nic není. Stažené audio se ukládá do Music/YouTube."
                        else "Zatím tu nic není. Stažená videa se ukládají do Movies/YouTube.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Spot.TextSecondary,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            itemsIndexed(items, key = { _, it -> it.uri.toString() }) { index, item ->
                LibraryRow(
                    item = item,
                    current = item.uri.toString() == playerState.mediaId,
                    onClick = { onPlay(items, index) },
                )
            }
        }
    }
}

@Composable
private fun PlayHeader(count: Int, shuffle: Boolean, onShuffle: () -> Unit, onPlay: () -> Unit, enabled: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            when (count) {
                1 -> "1 položka"
                in 2..4 -> "$count položky"
                else -> "$count položek"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = Spot.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onShuffle) {
            Icon(
                painterResource(R.drawable.ic_shuffle),
                contentDescription = "Náhodné pořadí",
                tint = if (shuffle) Spot.Green else Spot.TextSecondary,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        IconButton(
            onClick = onPlay,
            enabled = enabled,
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(if (enabled) Spot.Green else Spot.SurfaceHigh),
        ) {
            Icon(
                painterResource(R.drawable.ic_play),
                contentDescription = "Přehrát vše",
                tint = Color.Black,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

@Composable
private fun LibraryRow(item: LibraryItem, current: Boolean, onClick: () -> Unit) {
    val thumb = rememberThumb(item.thumb, maxPx = 160)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(thumb, item.kind == MediaKind.VIDEO, Modifier.size(56.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (current) Spot.Green else Spot.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${if (item.kind == MediaKind.AUDIO) "Audio" else "Video"} · ${formatMillis(item.durationMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = Spot.TextSecondary,
            )
        }
    }
}
