package cz.jan.ytsaver.ui

import android.content.ClipboardManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.jan.ytsaver.MainViewModel
import cz.jan.ytsaver.R
import cz.jan.ytsaver.download.ActiveDownload
import cz.jan.ytsaver.download.DownloadJob
import cz.jan.ytsaver.download.FinishedDownload
import cz.jan.ytsaver.download.MediaKind
import cz.jan.ytsaver.download.Outcome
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
                        // Not coerceToText: for a content: URI item it reads the stream on the main thread.
                        val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                        val text = item?.text
                            ?: item?.uri?.takeIf { it.scheme == "http" || it.scheme == "https" }?.toString()
                        if (!text.isNullOrBlank()) vm.onSharedText(text.toString())
                    }) { Text("Vložit", color = Spot.Green) }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            DownloadButtons(vm::download)

            NotificationsBanner()

            StatusCard(state.active, state.queued, onCancel = vm::cancelDownload)

            if (state.finished.isNotEmpty()) {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Poslední stahování",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = vm::clearFinishedDownloads) { Text("Vymazat", color = Spot.TextSecondary) }
                }
                state.finished.forEach { item ->
                    key(item.jobId) { FinishedRow(item, onUpdateYtDlp = vm::updateYtDlp) }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Green "Stáhnout audio" pill above a white-outlined "Stáhnout video" pill. */
@Composable
fun DownloadButtons(onDownload: (MediaKind) -> Unit) {
    // Downloads are never blocked: a job queued during a yt-dlp update waits for it in the queue.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
            onClick = { onDownload(MediaKind.AUDIO) },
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
            onClick = { onDownload(MediaKind.VIDEO) },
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
    }
}

/**
 * Shown while notifications are off: progress and results then appear only in this screen.
 * Re-checked on every resume, so it disappears after the user enables them in Settings.
 */
@Composable
private fun NotificationsBanner() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose { }
    }
    if (enabled) return
    Surface(color = Spot.Surface, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Notifications, contentDescription = null, tint = Spot.TextSecondary)
            Spacer(Modifier.width(12.dp))
            Text(
                "Notifikace jsou vypnuté. Průběh a výsledek stahování uvidíš jen tady.",
                style = MaterialTheme.typography.bodySmall,
                color = Spot.TextSecondary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            }) { Text("Zapnout", color = Spot.Green) }
        }
    }
}

@Composable
private fun StatusCard(active: ActiveDownload?, queued: List<DownloadJob>, onCancel: (String) -> Unit) {
    Surface(color = Spot.Surface, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (active == null) {
                Text("Nic se nestahuje", style = MaterialTheme.typography.bodyMedium, color = Spot.TextSecondary)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        active.title ?: active.job.title ?: active.job.url,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onCancel(active.job.id) }) { Text("Zrušit", color = Spot.TextPrimary) }
                }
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
            if (queued.isNotEmpty()) {
                Text("Ve frontě: ${queued.size}", style = MaterialTheme.typography.bodySmall, color = Spot.TextSecondary)
                queued.forEach { job ->
                    key(job.id) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${if (job.kind == MediaKind.AUDIO) "Audio" else "Video"} · ${job.title ?: job.url}",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { onCancel(job.id) }) {
                                Icon(Icons.Filled.Close, contentDescription = "Odebrat z fronty", tint = Spot.TextSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One result; a failed one expands on tap to show yt-dlp's raw error for reporting. */
@Composable
private fun FinishedRow(item: FinishedDownload, onUpdateYtDlp: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val details = item.details
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (details != null) Modifier.clickable { expanded = !expanded } else Modifier),
    ) {
        Icon(
            when (item.outcome) {
                Outcome.SAVED -> Icons.Filled.Check
                Outcome.FAILED -> Icons.Filled.Warning
                Outcome.CANCELLED -> Icons.Filled.Close
            },
            contentDescription = null,
            tint = when (item.outcome) {
                Outcome.SAVED -> Spot.Green
                Outcome.FAILED -> Spot.Error
                Outcome.CANCELLED -> Spot.TextSecondary
            },
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "${if (item.kind == MediaKind.AUDIO) "Audio" else "Video"} · ${item.message}",
                style = MaterialTheme.typography.bodySmall,
                color = Spot.TextSecondary,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (expanded && details != null) {
                SelectionContainer {
                    Text(
                        details,
                        style = MaterialTheme.typography.bodySmall,
                        color = Spot.TextSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            if (item.suggestUpdate) {
                TextButton(onClick = onUpdateYtDlp) { Text("Aktualizovat yt-dlp", color = Spot.Green) }
            }
        }
        if (details != null) {
            Icon(
                Icons.Filled.Info,
                contentDescription = if (expanded) "Skrýt podrobnosti" else "Podrobnosti",
                tint = Spot.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
