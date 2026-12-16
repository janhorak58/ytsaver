package cz.jan.ytsaver.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import cz.jan.ytsaver.MainViewModel
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.formatSeconds
import cz.jan.ytsaver.search.DownloadTarget
import cz.jan.ytsaver.search.SearchResult

/** "Hledat" tab: native yt-dlp search or the m.youtube.com browser, switched by pills. */
@Composable
fun SearchScreen(vm: MainViewModel, browser: BrowserState, onPick: (DownloadTarget) -> Unit) {
    // Keeps the result list scroll position while the YouTube pill is shown.
    val modeStates = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PillChip("Vyhledávání", vm.searchMode == MainViewModel.SEARCH_NATIVE) {
                vm.searchMode = MainViewModel.SEARCH_NATIVE
            }
            PillChip("YouTube", vm.searchMode == MainViewModel.SEARCH_BROWSER) {
                vm.searchMode = MainViewModel.SEARCH_BROWSER
            }
            if (vm.searchMode == MainViewModel.SEARCH_BROWSER) {
                Spacer(Modifier.weight(1f))
                IconButton(onClick = browser::reload) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Obnovit stránku", tint = Spot.TextSecondary)
                }
            }
        }
        modeStates.SaveableStateProvider(vm.searchMode) {
            if (vm.searchMode == MainViewModel.SEARCH_NATIVE) {
                NativeSearch(vm, onPick)
            } else {
                YouTubeBrowser(browser, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun NativeSearch(vm: MainViewModel, onPick: (DownloadTarget) -> Unit) {
    val focusManager = LocalFocusManager.current
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(8.dp))
        TextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            placeholder = { Text("Co chceš poslouchat?") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = if (vm.query.isNotEmpty()) {
                { IconButton(onClick = { vm.query = "" }) { Icon(Icons.Filled.Clear, contentDescription = "Smazat") } }
            } else {
                null
            },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                focusManager.clearFocus()
                vm.search()
            }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.White,
                unfocusedContainerColor = Color.White,
                focusedTextColor = Color.Black,
                unfocusedTextColor = Color.Black,
                focusedPlaceholderColor = Spot.Track,
                unfocusedPlaceholderColor = Spot.Track,
                focusedLeadingIconColor = Color.Black,
                unfocusedLeadingIconColor = Color.Black,
                focusedTrailingIconColor = Color.Black,
                unfocusedTrailingIconColor = Color.Black,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = Color.Black,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(8.dp))
        when {
            vm.searching -> Column(
                Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(
                    color = Spot.Green,
                    modifier = Modifier.semantics {
                        contentDescription = "Hledám"
                        liveRegion = LiveRegionMode.Polite
                    },
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = vm::cancelSearch) { Text("Zrušit", color = Spot.TextSecondary) }
            }
            vm.searchError != null -> Message(vm.searchError.orEmpty(), Spot.Error)
            vm.results.isEmpty() -> Message(
                if (vm.searchedQuery == null) "Najdi video na YouTube a stáhni ho jako audio nebo video."
                else "Pro „${vm.searchedQuery}“ nic nenalezeno.",
                Spot.TextSecondary,
            )
            else -> {
                // Saved per pill and tab (see the SaveableStateHolders), so the scroll position
                // survives switching away; a new search starts at the top.
                val listState = rememberLazyListState()
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    item(key = "count") {
                        Text(
                            "Výsledky: ${vm.results.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Spot.TextSecondary,
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    items(vm.results, key = { it.id }) { result ->
                        ResultRow(result) {
                            onPick(DownloadTarget(result.url, result.title, result.thumbnail))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier
            .padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun ResultRow(result: SearchResult, onClick: () -> Unit) {
    // Running and scheduled live streams never finish downloading: shown, but not pickable.
    val downloadable = result.downloadable
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = downloadable, onClickLabel = "Vybrat ke stažení", onClick = onClick)
            .alpha(if (downloadable) 1f else 0.6f)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(128.dp)
                .aspectRatio(16f / 9f)
                .clip(MaterialTheme.shapes.extraSmall)
                .background(Spot.SurfaceHigh),
        ) {
            AsyncImage(
                model = result.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            val badge = when {
                result.isLive -> "ŽIVĚ"
                result.isUpcoming -> "PLÁNOVÁNO"
                else -> result.durationSeconds?.let(::formatSeconds)
            }
            badge?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(
                            if (result.isLive) Spot.Error else Color.Black.copy(alpha = 0.8f),
                            MaterialTheme.shapes.extraSmall,
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                result.title,
                style = MaterialTheme.typography.bodyLarge,
                color = Spot.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            result.channel?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Spot.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!downloadable) {
                Text(
                    "Živé přenosy nelze stáhnout",
                    style = MaterialTheme.typography.bodySmall,
                    color = Spot.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Audio/Video choice for a picked video; both enqueue into DownloadService. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadSheet(target: DownloadTarget, onDismiss: () -> Unit, onDownload: (MediaKind) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Spot.SurfaceHigh,
        contentColor = Spot.TextPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = Spot.TextSecondary) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            target.thumbnail?.let {
                AsyncImage(
                    model = it,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(MaterialTheme.shapes.small)
                        .background(Spot.Surface),
                )
            }
            Text(
                target.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            DownloadButtons(onDownload)
        }
    }
}
