package cz.jan.ytsaver

import java.util.Locale

/** "m:ss" or "h:mm:ss". */
fun formatSeconds(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
    else String.format(Locale.ROOT, "%d:%02d", m, sec)
}

fun formatMillis(ms: Long): String = formatSeconds(ms / 1000)

/** "45,3 % · zbývá 1:23" from yt-dlp progress (negative values mean unknown). */
fun formatProgress(percent: Float, etaSeconds: Long): String = buildString {
    if (percent >= 0) append(String.format(Locale.forLanguageTag("cs"), "%.1f %%", percent))
    if (etaSeconds > 0) {
        if (isNotEmpty()) append(" · ")
        append("zbývá ").append(formatSeconds(etaSeconds))
    }
}
