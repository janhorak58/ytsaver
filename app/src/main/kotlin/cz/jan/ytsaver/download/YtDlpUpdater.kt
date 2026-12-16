package cz.jan.ytsaver.download

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import cz.jan.ytsaver.YtSaverApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.text.DateFormat
import java.util.Date
import java.util.Locale

data class YtDlpStatus(
    /** yt-dlp version, null until known. */
    val version: String? = null,
    val updating: Boolean = false,
    /** Result of the last update or check, also after a restart; null before the first one. */
    val message: String? = null,
    val failed: Boolean = false,
)

/**
 * Keeps the yt-dlp binary current: automatically at most once per 24 h (stable channel), on
 * demand from Settings, and when a download fails like an outdated yt-dlp.
 *
 * The library replaces the binary in place, so a running yt-dlp would break: [lock] is held by
 * every update and by [DownloadService] while yt-dlp runs.
 */
object YtDlpUpdater {
    private const val TAG = "YtDlpUpdater"
    private const val PREFS = "ytdlp_update"
    private const val KEY_LAST_ATTEMPT = "last_attempt"
    private const val KEY_MESSAGE = "message"
    private const val KEY_FAILED = "failed"
    private const val KEY_BUNDLED_VERSION = "bundled_version"
    private const val KEY_BUNDLED_FOR = "bundled_for"
    private const val AUTO_INTERVAL_MS = 24 * 60 * 60 * 1000L
    private const val LATEST_URL = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"

    val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(YtDlpStatus())
    val state: StateFlow<YtDlpStatus> = _state.asStateFlow()

    /** Loads the last result and the current version; blocking, call off the main thread. */
    suspend fun init(context: Context) {
        val app = context.applicationContext
        val prefs = prefs(app)
        _state.update {
            it.copy(message = prefs.getString(KEY_MESSAGE, null), failed = prefs.getBoolean(KEY_FAILED, false))
        }
        val version = lock.withLock {
            YtSaverApp.ensureYtDlp(app)
            currentVersion(app)
        }
        _state.update { it.copy(version = version) }
    }

    /** Starts a background update if the last automatic attempt is older than 24 h. */
    fun autoUpdateAsync(context: Context) {
        val app = context.applicationContext
        if (!isDue(app)) return
        scope.launch { update(app, auto = true) }
    }

    /** Update requested by the user. */
    fun updateAsync(context: Context) {
        val app = context.applicationContext
        scope.launch { update(app, auto = false) }
    }

    /**
     * Checks GitHub and installs a newer stable yt-dlp. An automatic run is skipped (and
     * retried later) while yt-dlp is busy. Returns null when skipped or failed.
     */
    suspend fun update(context: Context, auto: Boolean): YoutubeDL.UpdateStatus? {
        val app = context.applicationContext
        if (auto) {
            if (!isDue(app) || !lock.tryLock()) return null
        } else {
            lock.lock()
        }
        _state.update { it.copy(updating = true) }
        try {
            prefs(app).edit { putLong(KEY_LAST_ATTEMPT, System.currentTimeMillis()) }
            val result = runCatching {
                YtSaverApp.ensureYtDlp(app)
                // The library reads GitHub without timeouts and holds the YoutubeDL monitor
                // meanwhile, which would block every download; check reachability first.
                val latest = latestStableTag()
                if (latest == YoutubeDL.getInstance().version(app)) YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE
                else YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
            }
            val version = currentVersion(app)
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.forLanguageTag("cs"))
                .format(Date())
            val prefix = if (auto) "Automatická kontrola $time" else "Kontrola $time"
            val message = result.fold(
                onSuccess = { status ->
                    if (status == YoutubeDL.UpdateStatus.DONE) "$prefix: aktualizováno na $version"
                    else "$prefix: yt-dlp je aktuální"
                },
                onFailure = { e ->
                    Log.w(TAG, "yt-dlp update failed", e)
                    "$prefix selhala: ${describeFailure(e)}"
                },
            )
            prefs(app).edit {
                putString(KEY_MESSAGE, message)
                putBoolean(KEY_FAILED, result.isFailure)
            }
            _state.update { YtDlpStatus(version = version, message = message, failed = result.isFailure) }
            return result.getOrNull()
        } finally {
            _state.update { it.copy(updating = false) }
            lock.unlock()
        }
    }

    private fun isDue(context: Context): Boolean =
        System.currentTimeMillis() - prefs(context).getLong(KEY_LAST_ATTEMPT, 0) >= AUTO_INTERVAL_MS

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The installed version; for the bundled yt-dlp (never updated) asks the binary once per install. */
    private fun currentVersion(app: Context): String? {
        YoutubeDL.getInstance().version(app)?.let { return it }
        val prefs = prefs(app)
        // The APK file is replaced on every install or update, so its time identifies the build.
        val installed = File(app.applicationInfo.sourceDir).lastModified()
        if (prefs.getLong(KEY_BUNDLED_FOR, -1) == installed) prefs.getString(KEY_BUNDLED_VERSION, null)?.let { return it }
        return try {
            val out = YoutubeDL.getInstance().execute(YoutubeDLRequest(emptyList<String>()).addOption("--version")).out.trim()
            out.lines().lastOrNull()?.trim()?.ifEmpty { null }?.also { v ->
                prefs.edit {
                    putString(KEY_BUNDLED_VERSION, v)
                    putLong(KEY_BUNDLED_FOR, installed)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "cannot read the bundled yt-dlp version", e)
            null
        }
    }

    private fun latestStableTag(): String {
        val conn = URL(LATEST_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP response code: $code")
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            return JSONObject(body).getString("tag_name")
        } finally {
            conn.disconnect()
        }
    }

    /** A short Czech reason for a failed GitHub request. */
    internal fun describeFailure(e: Throwable): String {
        val root = generateSequence(e) { it.cause }.last()
        val text = generateSequence(e) { it.cause }.mapNotNull { it.message }.joinToString(" ")
        return when {
            root is UnknownHostException || root is ConnectException || root is NoRouteToHostException ->
                "nejsi připojen k internetu"
            root is SocketTimeoutException -> "GitHub neodpovídá, zkus to později"
            "HTTP response code: 403" in text || "HTTP response code: 429" in text ->
                "GitHub dočasně omezil dotazy, zkus to za hodinu"
            else -> root.message ?: root.javaClass.simpleName
        }
    }
}
