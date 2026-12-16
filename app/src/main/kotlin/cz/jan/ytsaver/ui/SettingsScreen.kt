package cz.jan.ytsaver.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cz.jan.ytsaver.MainViewModel

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val ytDlp by vm.ytDlp.collectAsState()
    val appUpdate by vm.appUpdate.collectAsState()
    // One check per process: on the first visit to Settings.
    LaunchedEffect(Unit) {
        val s = vm.appUpdate.value
        if (!s.busy && s.available == null && s.message == null) vm.checkAppUpdate()
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle("Nastavení")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Section("Aplikace") {
                Text("Verze: ${vm.appVersion}", style = MaterialTheme.typography.bodyLarge)
                val available = appUpdate.available
                val progress = appUpdate.progress
                GreenButton(
                    text = when {
                        progress != null -> "Stahuji… ${(progress * 100).toInt()} %"
                        appUpdate.checking -> "Hledám aktualizace…"
                        available != null ->
                            "Aktualizovat na ${available.version} (${available.size / 1_000_000} MB)"
                        else -> "Zkontrolovat aktualizace"
                    },
                    enabled = !appUpdate.busy,
                    onClick = if (available != null) vm::installAppUpdate else vm::checkAppUpdate,
                )
                appUpdate.message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (appUpdate.failed) Spot.Error else Spot.TextSecondary,
                    )
                }
            }
            Section("yt-dlp") {
                Text(
                    "Verze: ${ytDlp.version ?: "zjišťuji…"}",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "YouTube často mění web a starší yt-dlp pak přestane stahovat. " +
                        "Aplikace proto jednou denně sama hledá novou verzi a zkusí ji " +
                        "i ve chvíli, kdy stahování selže kvůli zastaralému yt-dlp.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Spot.TextSecondary,
                )
                GreenButton(
                    text = if (ytDlp.updating) "Aktualizuji…" else "Aktualizovat yt-dlp",
                    enabled = !ytDlp.updating,
                    onClick = vm::updateYtDlp,
                )
                ytDlp.message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ytDlp.failed) Spot.Error else Spot.TextSecondary,
                    )
                }
            }
            Section("Ukládání") {
                Text("Audio (M4A): Music/YouTube", style = MaterialTheme.typography.bodyMedium)
                Text("Video (MP4, H.264, max. 1080p): Movies/YouTube", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun GreenButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Spot.Green,
            contentColor = Color.Black,
            disabledContainerColor = Spot.SurfaceHigh,
            disabledContentColor = Spot.TextSecondary,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
    ) {
        Text(text)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Surface(color = Spot.Surface, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}
