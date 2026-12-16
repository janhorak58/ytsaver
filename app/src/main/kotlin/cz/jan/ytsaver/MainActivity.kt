package cz.jan.ytsaver

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import cz.jan.ytsaver.library.MediaAccess
import cz.jan.ytsaver.ui.AppScreen
import cz.jan.ytsaver.ui.YtSaverTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            vm.refreshLibrary()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        // A recreated activity (rotation, process death) gets the original intent again, and a
        // relaunch from Recents replays the last share: handle a share only on a fresh launch.
        if (savedInstanceState == null) {
            if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) handleShare(intent)
            requestMissingPermissions()
        }
        setContent {
            YtSaverTheme {
                AppScreen(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    // A share from another app's task creates a second MainActivity, and both control the
    // same session player: count started instances so that one stopping instance doesn't
    // turn off video for the other one in front.
    override fun onStart() {
        super.onStart()
        startedCount++
        vm.player.setVideoEnabled(true)
    }

    override fun onStop() {
        // A playing video continues as audio only while the app is in the background.
        if (--startedCount == 0 && !isChangingConfigurations) vm.player.setVideoEnabled(false)
        super.onStop()
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        intent.getStringExtra(Intent.EXTRA_TEXT)?.let(vm::onSharedText)
    }

    private fun requestMissingPermissions() {
        val missing = MediaAccess.missingAtLaunch(this)
        if (missing.isNotEmpty()) permissionLauncher.launch(missing)
    }

    private companion object {
        /** MainActivity instances between onStart and onStop; main thread only. */
        var startedCount = 0
    }
}
