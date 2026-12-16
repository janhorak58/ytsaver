package cz.jan.ytsaver.ui

import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.jan.ytsaver.MainViewModel
import cz.jan.ytsaver.R
import cz.jan.ytsaver.download.ActiveDownload
import cz.jan.ytsaver.download.FinishedDownload
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.formatProgress

@Composable
fun DownloadScreen(vm: MainViewModel) {
    val state by vm.downloads.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle("Stáhnout")
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TextField(
                value = vm.url,
                onValueChange = { vm.url = it },
                placeholder = { Text("Odkaz na YouTube") },
                singleLine = true,
                isError = vm.inputError != null,
                supportingText = vm.inputError?.let { { Text(it) } },
                shape = MaterialTheme.shapes.medium,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Spot.SurfaceHigh,
                    unfocusedContainerColor = Spot.SurfaceHigh,
                    errorContainerColor = Spot.SurfaceHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    errorIndicatorColor = Color.Transparent,
                    cursorColor = Spot.Green,
                    focusedTextColor = Spot.TextPrimary,
                    unfocusedTextColor = Spot.TextPrimary,
                    focusedPlaceholderColor = Spot.TextSecondary,
                    unfocusedPlaceholderColor = Spot.TextSecondary,
                ),
                trailingIcon = {
                    TextButton(onClick = {
                        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
                        if (!text.isNullOrBlank()) vm.onSharedText(text.toString())
                    }) { Text("Vložit", color = Spot.Green) }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = { vm.download(MediaKind.AUDIO) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Spot.Green, contentColor = Color.Black),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Icon(painterResource(R.drawable.ic_music), contentDescription = null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Stáhnout audio")
            }
            OutlinedButton(
                onClick = { vm.download(MediaKind.VIDEO) },
                shape = CircleShape,
                border = BorderStroke(1.dp, Spot.TextSecondary),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Spot.TextPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Icon(painterResource(R.drawable.ic_movie), contentDescription = null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Stáhnout video")
            }

            StatusCard(state.active, state.queued.size)

            if (state.finished.isNotEmpty()) {
                Text(
                    "Hotovo v této relaci",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 8.dp),
                )
                state.finished.forEach { FinishedRow(it) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun StatusCard(active: ActiveDownload?, queued: Int) {
    Surface(color = Spot.Surface, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (active == null) {
                Text("Nic se nestahuje", style = MaterialTheme.typography.bodyMedium, color = Spot.TextSecondary)
            } else {
                Text(
                    active.title ?: active.job.url,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val progress = formatProgress(active.percent, active.etaSeconds)
                Text(
                    if (progress.isEmpty()) active.phase else "${active.phase} · $progress",
                    style = MaterialTheme.typography.bodySmall,
                    color = Spot.TextSecondary,
                )
                if (active.percent >= 0) {
                    LinearProgressIndicator(
                        progress = { (active.percent / 100f).coerceIn(0f, 1f) },
                        color = Spot.Green,
                        trackColor = Spot.Track,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(
                        color = Spot.Green,
                        trackColor = Spot.Track,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (queued > 0) {
                Text("Ve frontě: $queued", style = MaterialTheme.typography.bodySmall, color = Spot.TextSecondary)
            }
        }
    }
}

@Composable
private fun FinishedRow(item: FinishedDownload) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (item.success) Icons.Filled.Check else Icons.Filled.Warning,
            contentDescription = null,
            tint = if (item.success) Spot.Green else Spot.Error,
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "${if (item.kind == MediaKind.AUDIO) "Audio" else "Video"} · ${item.message}",
                style = MaterialTheme.typography.bodySmall,
                color = Spot.TextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
