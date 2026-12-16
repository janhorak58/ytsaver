package cz.jan.ytsaver.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import cz.jan.ytsaver.download.YtDlpUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A published release of this app on GitHub. */
data class AppRelease(val version: String, val versionCode: Long, val apkUrl: String, val size: Long)

data class AppUpdateStatus(
    /** Installed version name. */
    val installed: String = "",
    val checking: Boolean = false,
    /** A newer release, null when none is known. */
    val available: AppRelease? = null,
    /** Download progress 0..1 while the APK downloads, null otherwise. */
    val progress: Float? = null,
    val message: String? = null,
    val failed: Boolean = false,
) {
    val busy: Boolean get() = checking || progress != null
}

/**
 * Updates the app itself from the latest GitHub release: downloads its `ytsaver.apk` into the
 * cache and hands it to the system installer, which asks the user to confirm (and, the first
 * time, to allow installs from this app). The installer rejects APKs signed with another key.
 */
object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val LATEST_URL = "https://api.github.com/repos/janhorak58/ytsaver/releases/latest"
    private const val APK_ASSET = "ytsaver.apk"
    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val DIR = "updates"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AppUpdateStatus())
    val state: StateFlow<AppUpdateStatus> = _state.asStateFlow()

    /** Looks for a newer release unless a check or download is running. */
    fun checkAsync(context: Context) {
        val app = context.applicationContext
        if (!tryStart { it.copy(checking = true, message = null, failed = false) }) return
        scope.launch {
            val installedCode = installedVersionCode(app)
            runCatching { fetchLatest() }
                .onSuccess { release ->
                    if (release != null && release.versionCode > installedCode) {
                        _state.update { it.copy(checking = false, available = release) }
                    } else {
                        File(app.cacheDir, DIR).deleteRecursively()
                        _state.update { it.copy(checking = false, available = null, message = "Máš nejnovější verzi") }
                    }
                }
                .onFailure { e ->
                    Log.w(TAG, "update check failed", e)
                    fail("Kontrola selhala: ${YtDlpUpdater.describeFailure(e)}")
                }
        }
    }

    /** Downloads [AppUpdateStatus.available] and opens the system installer. */
    fun installAsync(context: Context) {
        val app = context.applicationContext
        val release = _state.value.available ?: return
        if (!tryStart { it.copy(progress = 0f, message = null, failed = false) }) return
        scope.launch {
            runCatching {
                val apk = download(app, release)
                verify(app, apk, release)
                apk
            }
                .onSuccess { apk ->
                    _state.update { it.copy(progress = null, message = "Potvrď instalaci verze ${release.version}") }
                    openInstaller(app, apk)
                }
                .onFailure { e ->
                    Log.w(TAG, "update download failed", e)
                    fail(
                        if (e is InvalidApkException) e.message!!
                        else "Stažení selhalo: ${YtDlpUpdater.describeFailure(e)}",
                    )
                }
        }
    }

    fun installedVersionName(context: Context): String = packageInfo(context).versionName.orEmpty()

    private fun tryStart(transform: (AppUpdateStatus) -> AppUpdateStatus): Boolean {
        while (true) {
            val current = _state.value
            if (current.busy) return false
            if (_state.compareAndSet(current, transform(current))) return true
        }
    }

    private fun fail(message: String) =
        _state.update { it.copy(checking = false, progress = null, message = message, failed = true) }

    private fun fetchLatest(): AppRelease? {
        val conn = URL(LATEST_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP response code: $code")
            return parseRelease(conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
        } finally {
            conn.disconnect()
        }
    }

    private fun download(app: Context, release: AppRelease): File {
        val dir = File(app.cacheDir, DIR)
        val apk = File(dir, APK_ASSET)
        // Already downloaded (the installer was dismissed or blocked from the background): reuse it.
        if (release.size > 0 && apk.length() == release.size) return apk
        dir.deleteRecursively()
        dir.mkdirs()
        // GitHub redirects the asset URL to its CDN (HTTPS to HTTPS, followed automatically).
        val conn = URL(release.apkUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP response code: $code")
            val total = release.size.takeIf { it > 0 } ?: conn.contentLengthLong
            conn.inputStream.use { input ->
                apk.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        val percent = if (total > 0) (done * 100 / total).toInt() else 0
                        if (percent != lastPercent) {
                            lastPercent = percent
                            _state.update { it.copy(progress = percent / 100f) }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        if (release.size > 0 && apk.length() != release.size) {
            apk.delete()
            throw IOException("stažený soubor je neúplný, zkus to znovu")
        }
        return apk
    }

    /** Rejects an APK the installer would refuse anyway, with a clearer message. */
    private fun verify(app: Context, apk: File, release: AppRelease) {
        val archive = app.packageManager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
        val installed = packageInfo(app, PackageManager.GET_SIGNING_CERTIFICATES)
        val problem = when {
            archive == null -> "stažený soubor není platné APK"
            archive.packageName != app.packageName -> "APK patří jiné aplikaci"
            PackageInfoCompat.getLongVersionCode(archive) != release.versionCode ->
                // The installer would reject an older or equal versionCode with a vague error.
                "APK neodpovídá verzi ${release.version}"
            signers(archive) != signers(installed) -> "APK je podepsané jiným klíčem"
            else -> null
        }
        if (problem != null) {
            apk.delete()
            throw InvalidApkException("Aktualizaci nelze nainstalovat: $problem")
        }
    }

    private fun signers(info: PackageInfo): Set<String> =
        info.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()

    private fun openInstaller(app: Context, apk: File) {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(intent)
    }

    private fun installedVersionCode(context: Context): Long = PackageInfoCompat.getLongVersionCode(packageInfo(context))

    private fun packageInfo(context: Context, flags: Int = 0): PackageInfo =
        context.packageManager.getPackageInfo(context.packageName, flags)

    private class InvalidApkException(message: String) : Exception(message)
}

/** The latest release from the GitHub API response, null when it has no usable APK or version tag. */
internal fun parseRelease(json: String): AppRelease? {
    val release = JSONObject(json)
    if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
    val tag = release.optString("tag_name")
    val code = versionCodeOf(tag) ?: return null
    val assets = release.optJSONArray("assets") ?: return null
    for (i in 0 until assets.length()) {
        val asset = assets.getJSONObject(i)
        if (asset.optString("name") == "ytsaver.apk") {
            val url = asset.optString("browser_download_url").takeIf { it.startsWith("https://") } ?: return null
            return AppRelease(tag.removePrefix("v"), code, url, asset.optLong("size"))
        }
    }
    return null
}

/** `v1.2.3` → 10203, the same scheme as versionCode in app/build.gradle.kts; `v1.0` → 10000. */
internal fun versionCodeOf(tag: String): Long? {
    val (major, minor, patch) = Regex("""v?(\d+)\.(\d{1,2})(?:\.(\d{1,2}))?""").matchEntire(tag.trim())
        ?.destructured ?: return null
    return major.toLong() * 10_000 + minor.toLong() * 100 + (patch.toLongOrNull() ?: 0)
}
