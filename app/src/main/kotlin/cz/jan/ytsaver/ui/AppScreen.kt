package cz.jan.ytsaver.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.jan.ytsaver.MainViewModel
import cz.jan.ytsaver.R
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.search.DownloadTarget
import kotlinx.coroutines.launch

@Composable
fun AppScreen(vm: MainViewModel) {
    val controller by vm.player.controller.collectAsStateWithLifecycle()
    val playerState by vm.player.state.collectAsStateWithLifecycle()
    val activeController = controller?.takeIf { playerState.mediaId != null }

    // Hoisted above the full-player branch so the WebView survives tab and screen switches.
    val activity = checkNotNull(LocalActivity.current)
    val browser = rememberSaveable(saver = BrowserState.saver(activity)) { BrowserState(activity) }
    DisposableEffect(browser) { onDispose { browser.destroy() } }
    var sheetTarget by rememberSaveable(stateSaver = DownloadTargetSaver) { mutableStateOf<DownloadTarget?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // Keeps each tab's saveable state (e.g. the result list scroll) while another one is shown.
    val tabStates = rememberSaveableStateHolder()

    // The queue ended or was cleared: don't pop the full player up again with the next item.
    LaunchedEffect(playerState.mediaId) {
        if (playerState.mediaId == null) vm.showPlayer = false
    }
    // A skipped missing or broken file: tell the user and drop it from the library.
    LaunchedEffect(vm.player) {
        vm.player.errors.collect { message ->
            vm.refreshLibrary()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(message)
            }
        }
    }

    if (vm.showPlayer && activeController != null) {
        BackHandler { vm.showPlayer = false }
        PlayerScreen(
            activeController, playerState,
            onVideoShown = vm.player::setVideoShown,
            onClose = { vm.showPlayer = false },
        )
        return
    }

    Scaffold(
        containerColor = Spot.Background,
        snackbarHost = {
            SnackbarHost(snackbar) {
                Snackbar(it, containerColor = Spot.TextPrimary, contentColor = Color.Black)
            }
        },
        floatingActionButton = {
            val onVideoPage = vm.tab == MainViewModel.TAB_SEARCH &&
                vm.searchMode == MainViewModel.SEARCH_BROWSER &&
                browser.videoId != null
            if (onVideoPage) {
                FloatingActionButton(
                    onClick = { sheetTarget = browser.currentTarget() },
                    shape = CircleShape,
                    containerColor = Spot.Green,
                    contentColor = Color.Black,
                ) {
                    Icon(painterResource(R.drawable.ic_download), contentDescription = "Stáhnout toto video")
                }
            }
        },
        bottomBar = {
            Column {
                if (activeController != null) {
                    // NavigationBar insets itself; the MiniPlayer above it must avoid a side
                    // navigation bar or cutout in landscape too.
                    Box(
                        Modifier.windowInsetsPadding(
                            WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
                        ),
                    ) {
                        MiniPlayer(activeController, playerState, onOpen = { vm.showPlayer = true })
                    }
                }
                NavigationBar(containerColor = Spot.Background) {
                    NavTab(vm, MainViewModel.TAB_LIBRARY, "Knihovna", painterResource(R.drawable.ic_library))
                    NavTab(vm, MainViewModel.TAB_SEARCH, "Hledat", rememberVectorPainter(Icons.Filled.Search))
                    NavTab(vm, MainViewModel.TAB_DOWNLOAD, "Stáhnout", painterResource(R.drawable.ic_download))
                    NavTab(vm, MainViewModel.TAB_SETTINGS, "Nastavení", rememberVectorPainter(Icons.Filled.Settings))
                }
            }
        },
    ) { padding ->
        // Edge-to-edge: the window no longer resizes for the keyboard, so pad for it here.
        Box(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
        ) {
            tabStates.SaveableStateProvider(vm.tab) {
                when (vm.tab) {
                    MainViewModel.TAB_LIBRARY -> LibraryScreen(
                        vm = vm,
                        playerState = playerState,
                        onPlay = { items, index ->
                            if (vm.player.play(items, index) && items[index].kind == MediaKind.VIDEO) {
                                vm.showPlayer = true
                            }
                        },
                        onPlayAll = { items ->
                            if (vm.player.playAll(items, playerState.shuffle) && items.first().kind == MediaKind.VIDEO) {
                                vm.showPlayer = true
                            }
                        },
                    )
                    MainViewModel.TAB_SEARCH -> SearchScreen(vm, browser, onPick = { sheetTarget = it })
                    MainViewModel.TAB_DOWNLOAD -> DownloadScreen(vm)
                    else -> SettingsScreen(vm)
                }
            }
        }
    }

    sheetTarget?.let { target ->
        DownloadSheet(
            target = target,
            onDismiss = { sheetTarget = null },
            onDownload = { kind ->
                vm.enqueue(target, kind)
                sheetTarget = null
                scope.launch {
                    // Replace the previous confirmation instead of queueing one per video.
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar("Přidáno do fronty")
                }
            },
        )
    }
}

private val DownloadTargetSaver = Saver<DownloadTarget?, List<String?>>(
    save = { target -> target?.let { listOf(it.url, it.title, it.thumbnail) } },
    restore = { DownloadTarget(url = it[0] as String, title = it[1] as String, thumbnail = it[2]) },
)

@Composable
private fun androidx.compose.foundation.layout.RowScope.NavTab(
    vm: MainViewModel,
    tab: Int,
    label: String,
    icon: Painter,
) {
    NavigationBarItem(
        selected = vm.tab == tab,
        onClick = { vm.tab = tab },
        icon = { Icon(icon, contentDescription = null) },
        label = { Text(label) },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = Spot.TextPrimary,
            selectedTextColor = Spot.TextPrimary,
            unselectedIconColor = Spot.TextSecondary,
            unselectedTextColor = Spot.TextSecondary,
            indicatorColor = Color.Transparent,
        ),
    )
}
