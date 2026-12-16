package cz.jan.ytsaver.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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

@Composable
fun AppScreen(vm: MainViewModel) {
    val controller by vm.player.controller.collectAsStateWithLifecycle()
    val playerState by vm.player.state.collectAsStateWithLifecycle()
    var showPlayer by rememberSaveable { mutableStateOf(false) }
    val activeController = controller?.takeIf { playerState.mediaId != null }

    if (showPlayer && activeController != null) {
        BackHandler { showPlayer = false }
        PlayerScreen(activeController, playerState, onClose = { showPlayer = false })
        return
    }

    Scaffold(
        containerColor = Spot.Background,
        bottomBar = {
            Column {
                if (activeController != null) {
                    MiniPlayer(activeController, playerState, onOpen = { showPlayer = true })
                }
                NavigationBar(containerColor = Spot.Background) {
                    NavTab(vm, MainViewModel.TAB_LIBRARY, "Knihovna", painterResource(R.drawable.ic_library))
                    NavTab(vm, MainViewModel.TAB_DOWNLOAD, "Stáhnout", painterResource(R.drawable.ic_download))
                    NavTab(vm, MainViewModel.TAB_SETTINGS, "Nastavení", rememberVectorPainter(Icons.Filled.Settings))
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (vm.tab) {
                MainViewModel.TAB_LIBRARY -> LibraryScreen(
                    vm = vm,
                    playerState = playerState,
                    onPlay = { items, index ->
                        vm.player.play(items, index)
                        if (items[index].kind == MediaKind.VIDEO) showPlayer = true
                    },
                    onPlayAll = { items ->
                        vm.player.playAll(items, playerState.shuffle)
                        if (items.first().kind == MediaKind.VIDEO) showPlayer = true
                    },
                )
                MainViewModel.TAB_DOWNLOAD -> DownloadScreen(vm)
                else -> SettingsScreen(vm)
            }
        }
    }
}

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
